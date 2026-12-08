#![cfg_attr(windows, windows_subsystem = "windows")]

use std::fs::{self, OpenOptions};
use std::io::Write;
use std::net::{IpAddr, Ipv4Addr, SocketAddr};
use std::process::Command;
use std::time::Duration;

use dex_share_target::{
    LOOPBACK_PORT, post_share_target_with_retry, resolve_fallback_launch, writable_log_path,
};

fn log_error(message: &str) {
    let path = writable_log_path();
    if let Some(parent) = path.parent() {
        let _ = fs::create_dir_all(parent);
    }
    if let Ok(mut file) = OpenOptions::new().create(true).append(true).open(path) {
        let _ = writeln!(file, "{message}");
    }
}

fn send_to_compose(files: &[String]) -> Result<(), String> {
    let addr = SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), LOOPBACK_PORT);
    match post_share_target_with_retry(
        addr,
        files,
        24,
        Duration::from_millis(250),
        launch_desktop_fallback,
    ) {
        Ok(status) if (200..300).contains(&status) => Ok(()),
        Ok(status) => {
            let msg = format!("DeX loopback share-target returned HTTP {status}");
            log_error(&msg);
            Err(msg)
        }
        Err(e) => {
            let msg = format!("Failed to forward files to DeX Desktop: {e}");
            log_error(&msg);
            Err(msg)
        }
    }
}

fn launch_desktop_fallback() {
    let Ok(exe) = std::env::current_exe() else {
        return;
    };
    let Some(exe_dir) = exe.parent() else {
        return;
    };
    if let Some((target, args)) = resolve_fallback_launch(exe_dir) {
        let mut cmd = Command::new(&target);
        cmd.args(args);
        if let Some(work_dir) = target.parent() {
            cmd.current_dir(work_dir);
        }
        let _ = cmd.spawn();
    }
}

#[cfg(windows)]
fn handle_windows_share_target() -> bool {
    use windows::ApplicationModel::Activation::{ActivationKind, ShareTargetActivatedEventArgs};
    use windows::ApplicationModel::AppInstance;
    use windows::ApplicationModel::DataTransfer::StandardDataFormats;
    use windows::Win32::System::Com::{COINIT_MULTITHREADED, CoInitializeEx, CoUninitialize};
    use windows::core::{HSTRING, Interface};

    // SAFETY: Headless WinRT threads calling blocking `IAsyncOperation::get()` MUST use
    // MTA (`COINIT_MULTITHREADED`) — STA without a message pump deadlocks on `.get()`.
    let com_initialized = unsafe { CoInitializeEx(None, COINIT_MULTITHREADED).is_ok() };

    let handled = (|| -> windows::core::Result<bool> {
        let activated = AppInstance::GetActivatedEventArgs()?;
        if activated.Kind()? != ActivationKind::ShareTarget {
            return Ok(false);
        }

        let share_args: ShareTargetActivatedEventArgs = activated.cast()?;
        let share_operation = share_args.ShareOperation()?;
        let data = share_operation.Data()?;

        let mut file_paths = Vec::new();
        if data.Contains(&StandardDataFormats::StorageItems()?)? {
            let items = data.GetStorageItemsAsync()?.get()?;
            for item in items {
                if let Ok(path) = item.Path() {
                    let s = path.to_string();
                    if !s.is_empty() {
                        file_paths.push(s);
                    }
                }
            }
        }

        if file_paths.is_empty() {
            let _ = share_operation.ReportCompleted();
            return Ok(true);
        }

        match send_to_compose(&file_paths) {
            Ok(()) => {
                let _ = share_operation.ReportCompleted();
            }
            Err(err) => {
                let _ = share_operation.ReportError(&HSTRING::from(err));
            }
        }
        Ok(true)
    })();

    if com_initialized {
        // SAFETY: Paired with the successful CoInitializeEx call above on the same thread.
        unsafe { CoUninitialize() };
    }

    match handled {
        Ok(was_share) => was_share,
        Err(e) => {
            log_error(&format!("WinRT ShareTarget activation error: {e}"));
            false
        }
    }
}

#[cfg(not(windows))]
fn handle_windows_share_target() -> bool {
    let args: Vec<String> = std::env::args().skip(1).collect();
    if !args.is_empty() {
        let _ = send_to_compose(&args);
        return true;
    }
    false
}

fn main() {
    if !handle_windows_share_target() {
        launch_desktop_fallback();
    }
}
