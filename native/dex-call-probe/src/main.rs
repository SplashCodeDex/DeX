#[cfg(windows)]
use std::fs::{self, OpenOptions};
#[cfg(windows)]
use std::io::{self, BufRead, Write};

use dex_call_probe::ProbeOptions;
#[cfg(windows)]
use dex_call_probe::probe_log_path;

#[cfg(windows)]
fn write_log(content: &str) {
    let path = probe_log_path();
    if let Some(parent) = path.parent() {
        let _ = fs::create_dir_all(parent);
    }
    if let Ok(mut file) = OpenOptions::new().create(true).truncate(true).open(&path) {
        let _ = file.write_all(content.as_bytes());
        eprintln!("[dex-call-probe] Saved report to {}", path.display());
    }
}

#[cfg(windows)]
mod win_probe {
    use std::sync::{Arc, Mutex};
    use std::time::Duration;

    use dex_call_probe::{
        DeviceProbeResult, ProbeOptions, ProbeReport, ProbeVerdict, redact_device_id,
    };
    use windows::ApplicationModel::Calls::{
        PhoneCallManager, PhoneLine, PhoneLineTransport, PhoneLineTransportDevice,
        PhoneLineWatcher, PhoneLineWatcherEventArgs, TransportDeviceAudioRoutingStatus,
    };
    use windows::Devices::Enumeration::{DeviceAccessStatus, DeviceInformation};
    use windows::Foundation::TypedEventHandler;
    use windows::Win32::Foundation::{APPMODEL_ERROR_NO_PACKAGE, ERROR_INSUFFICIENT_BUFFER};
    use windows::Win32::Storage::Packaging::Appx::GetCurrentPackageFullName;
    use windows::Win32::System::Com::{COINIT_MULTITHREADED, CoInitializeEx, CoUninitialize};
    use windows::core::PWSTR;

    fn current_package_full_name() -> Option<String> {
        let mut len: u32 = 0;
        // SAFETY: First call queries required UTF-16 buffer length with null pointer.
        let rc = unsafe { GetCurrentPackageFullName(&mut len, PWSTR::null()) };
        if rc == APPMODEL_ERROR_NO_PACKAGE || rc != ERROR_INSUFFICIENT_BUFFER || len == 0 {
            return None;
        }
        let mut buf = vec![0u16; len as usize];
        // SAFETY: Buffer has `len` UTF-16 code units as reported by the prior call.
        let rc = unsafe { GetCurrentPackageFullName(&mut len, PWSTR(buf.as_mut_ptr())) };
        if rc.is_err() {
            return None;
        }
        let trimmed = buf
            .iter()
            .position(|&c| c == 0)
            .map(|end| &buf[..end])
            .unwrap_or(&buf);
        Some(String::from_utf16_lossy(trimmed))
    }

    fn fmt_access_status(status: DeviceAccessStatus) -> String {
        match status {
            DeviceAccessStatus::Allowed => "Allowed".to_string(),
            DeviceAccessStatus::DeniedByUser => "DeniedByUser".to_string(),
            DeviceAccessStatus::DeniedBySystem => "DeniedBySystem".to_string(),
            DeviceAccessStatus::Unspecified => "Unspecified".to_string(),
            other => format!("Unknown({})", other.0),
        }
    }

    fn fmt_transport(t: PhoneLineTransport) -> String {
        match t {
            PhoneLineTransport::Bluetooth => "Bluetooth".to_string(),
            PhoneLineTransport::Cellular => "Cellular".to_string(),
            PhoneLineTransport::VoipApp => "VoipApp".to_string(),
            other => format!("Other({})", other.0),
        }
    }

    fn fmt_routing_status(status: TransportDeviceAudioRoutingStatus) -> String {
        match status {
            TransportDeviceAudioRoutingStatus::CanRouteToLocalDevice => {
                "CanRouteToLocalDevice".to_string()
            }
            TransportDeviceAudioRoutingStatus::CannotRouteToLocalDevice => {
                "CannotRouteToLocalDevice".to_string()
            }
            TransportDeviceAudioRoutingStatus::Unknown => "Unknown".to_string(),
            other => format!("Other({})", other.0),
        }
    }

    fn fmt_err(err: &windows::core::Error) -> String {
        format!("ERR 0x{:08X}: {}", err.code().0 as u32, err.message())
    }

    pub fn run(opts: &ProbeOptions) -> ProbeReport {
        // SAFETY: Headless WinRT calls using blocking `.get()` MUST initialize COM as MTA
        // (`COINIT_MULTITHREADED`) — STA without a message pump deadlocks on `.get()`.
        let com_ok = unsafe { CoInitializeEx(None, COINIT_MULTITHREADED).is_ok() };

        let report = run_inner(opts);

        if com_ok {
            // SAFETY: Paired with successful CoInitializeEx on the same thread.
            unsafe { CoUninitialize() };
        }

        report
    }

    fn run_inner(opts: &ProbeOptions) -> ProbeReport {
        let package_full_name = current_package_full_name();
        let has_msix_identity = package_full_name.is_some();

        let selector = match PhoneLineTransportDevice::GetDeviceSelector() {
            Ok(s) => s,
            Err(e) => {
                return ProbeReport {
                    package_full_name,
                    has_msix_identity,
                    enumerated_device_count: 0,
                    devices: vec![],
                    phone_line_count: None,
                    phone_store_error: Some(format!("GetDeviceSelector failed: {}", fmt_err(&e))),
                    verdict: if has_msix_identity {
                        ProbeVerdict::NoPairedPhoneFound
                    } else {
                        ProbeVerdict::NeedsMsixIdentity
                    },
                    verdict_reason: format!("Failed to query device selector: {}", fmt_err(&e)),
                };
            }
        };

        let found_infos =
            match DeviceInformation::FindAllAsyncAqsFilter(&selector).and_then(|op| op.get()) {
                Ok(list) => list,
                Err(e) => {
                    return ProbeReport {
                        package_full_name,
                        has_msix_identity,
                        enumerated_device_count: 0,
                        devices: vec![],
                        phone_line_count: None,
                        phone_store_error: Some(format!("FindAllAsync failed: {}", fmt_err(&e))),
                        verdict: if has_msix_identity {
                            ProbeVerdict::NoPairedPhoneFound
                        } else {
                            ProbeVerdict::NeedsMsixIdentity
                        },
                        verdict_reason: format!("Device enumeration failed: {}", fmt_err(&e)),
                    };
                }
            };

        let count = found_infos.Size().unwrap_or(0) as usize;
        let mut results = Vec::with_capacity(count);

        for idx in 0..count {
            let Ok(info) = found_infos.GetAt(idx as u32) else {
                continue;
            };
            let device_name = info
                .Name()
                .map(|s| s.to_string())
                .unwrap_or_else(|_| "<Unnamed>".to_string());
            let raw_id = match info.Id() {
                Ok(id) => id,
                Err(_) => continue,
            };
            let device_id_redacted = redact_device_id(&raw_id.to_string());

            let transport_device = match PhoneLineTransportDevice::FromId(&raw_id) {
                Ok(dev) => dev,
                Err(e) => {
                    results.push(DeviceProbeResult {
                        device_name,
                        device_id_redacted,
                        transport: "Unknown".to_string(),
                        request_access: format!("FromId {}", fmt_err(&e)),
                        is_registered_before: None,
                        register_app_result: "Skipped".to_string(),
                        is_registered_after: None,
                        connect_result: None,
                        connect_succeeded: None,
                        audio_routing_status: None,
                        in_band_ringing: None,
                    });
                    continue;
                }
            };

            let transport = transport_device
                .Transport()
                .map(fmt_transport)
                .unwrap_or_else(|e| fmt_err(&e));

            let request_access = match transport_device
                .RequestAccessAsync()
                .and_then(|op| op.get())
            {
                Ok(status) => fmt_access_status(status),
                Err(e) => fmt_err(&e),
            };

            let is_registered_before = transport_device.IsRegistered().ok();

            if opts.unregister {
                let unreg = match transport_device.UnregisterApp() {
                    Ok(()) => "UnregisterApp() OK".to_string(),
                    Err(e) => format!("UnregisterApp() {}", fmt_err(&e)),
                };
                let after = transport_device.IsRegistered().ok();
                results.push(DeviceProbeResult {
                    device_name,
                    device_id_redacted,
                    transport,
                    request_access,
                    is_registered_before,
                    register_app_result: unreg,
                    is_registered_after: after,
                    connect_result: None,
                    connect_succeeded: None,
                    audio_routing_status: transport_device
                        .AudioRoutingStatus()
                        .ok()
                        .map(fmt_routing_status),
                    in_band_ringing: transport_device.InBandRingingEnabled().ok(),
                });
                continue;
            }

            let register_app_result = match transport_device.RegisterApp() {
                Ok(()) => "OK".to_string(),
                Err(e) => fmt_err(&e),
            };

            let is_registered_after = transport_device.IsRegistered().ok();

            let (connect_result, connect_succeeded) =
                match transport_device.ConnectAsync().and_then(|op| op.get()) {
                    Ok(connected) => (Some(connected.to_string()), Some(connected)),
                    Err(e) => (Some(fmt_err(&e)), Some(false)),
                };

            let audio_routing_status = transport_device
                .AudioRoutingStatus()
                .ok()
                .map(fmt_routing_status);
            let in_band_ringing = transport_device.InBandRingingEnabled().ok();

            results.push(DeviceProbeResult {
                device_name,
                device_id_redacted,
                transport,
                request_access,
                is_registered_before,
                register_app_result,
                is_registered_after,
                connect_result,
                connect_succeeded,
                audio_routing_status,
                in_band_ringing,
            });
        }

        let (phone_line_count, phone_store_error) = inspect_phone_lines(opts.watch);

        let (verdict, verdict_reason) = ProbeReport::evaluate_verdict(has_msix_identity, &results);

        ProbeReport {
            package_full_name,
            has_msix_identity,
            enumerated_device_count: count,
            devices: results,
            phone_line_count,
            phone_store_error,
            verdict,
            verdict_reason,
        }
    }

    fn inspect_phone_lines(watch: bool) -> (Option<usize>, Option<String>) {
        let store = match PhoneCallManager::RequestStoreAsync().and_then(|op| op.get()) {
            Ok(s) => s,
            Err(e) => return (None, Some(fmt_err(&e))),
        };

        let watcher = match store.RequestLineWatcher() {
            Ok(w) => w,
            Err(e) => return (None, Some(fmt_err(&e))),
        };

        let line_ids = Arc::new(Mutex::new(Vec::<windows::core::GUID>::new()));
        let enum_done = Arc::new(std::sync::atomic::AtomicBool::new(false));

        let ids_cb = Arc::clone(&line_ids);
        let added_handler = TypedEventHandler::<PhoneLineWatcher, PhoneLineWatcherEventArgs>::new(
            move |_sender, args| {
                if let Some(a) = args
                    && let Ok(line_id) = a.LineId()
                    && let Ok(mut guard) = ids_cb.lock()
                {
                    guard.push(line_id);
                }
                Ok(())
            },
        );
        let _ = watcher.LineAdded(&added_handler);

        let done_cb = Arc::clone(&enum_done);
        let completed_handler =
            TypedEventHandler::<PhoneLineWatcher, windows::core::IInspectable>::new(
                move |_sender, _args| {
                    done_cb.store(true, std::sync::atomic::Ordering::SeqCst);
                    Ok(())
                },
            );
        let _ = watcher.EnumerationCompleted(&completed_handler);

        if let Err(e) = watcher.Start() {
            return (
                None,
                Some(format!("PhoneLineWatcher.Start {}", fmt_err(&e))),
            );
        }

        // Wait up to 3 seconds for initial PhoneLine enumeration to finish.
        for _ in 0..30 {
            if enum_done.load(std::sync::atomic::Ordering::SeqCst) {
                break;
            }
            std::thread::sleep(Duration::from_millis(100));
        }

        let collected_ids = line_ids.lock().map(|g| g.clone()).unwrap_or_default();
        for id in &collected_ids {
            if let Ok(line) = PhoneLine::FromIdAsync(*id).and_then(|op| op.get()) {
                let name = line
                    .DisplayName()
                    .map(|s| s.to_string())
                    .unwrap_or_default();
                let transport = line
                    .Transport()
                    .map(fmt_transport)
                    .unwrap_or_else(|_| "?".to_string());
                let can_dial = line.CanDial().unwrap_or(false);
                eprintln!(
                    "[dex-call-probe] PhoneLine: name={name:?}, transport={transport}, canDial={can_dial}"
                );
            }
        }

        if watch {
            eprintln!(
                "[dex-call-probe] --watch active: place a test call to your phone now (Ctrl+C to stop)..."
            );
            // Keep the watcher alive while observing live Bluetooth line updates.
            loop {
                std::thread::sleep(Duration::from_secs(1));
            }
        }

        let _ = watcher.Stop();
        (Some(collected_ids.len()), None)
    }
}

fn main() {
    let opts = ProbeOptions::parse(std::env::args().skip(1));

    #[cfg(windows)]
    {
        let report = win_probe::run(&opts);
        let summary = report.format_summary();
        println!("{summary}");
        if opts.json
            && let Ok(json) = report.to_json_pretty()
        {
            println!("{json}");
        }
        let mut log_body = summary;
        if let Ok(json) = report.to_json_pretty() {
            log_body.push_str("\n--- JSON ---\n");
            log_body.push_str(&json);
            log_body.push('\n');
        }
        write_log(&log_body);

        if !opts.no_pause {
            print!("Press Enter to close...");
            let _ = io::stdout().flush();
            let mut line = String::new();
            let _ = io::stdin().lock().read_line(&mut line);
        }
    }

    #[cfg(not(windows))]
    {
        let _ = opts;
        eprintln!(
            "dex-call-probe requires Windows 10/11 with Bluetooth hardware (WinRT Windows.ApplicationModel.Calls)."
        );
        eprintln!(
            "Run `Pack-CallProbe.ps1` on your Windows PC, or run `cargo test` here to verify the portable core."
        );
    }
}
