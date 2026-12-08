#![cfg_attr(windows, windows_subsystem = "windows")]

use std::fs::OpenOptions;
use std::io::Write;
use std::net::{IpAddr, Ipv4Addr, SocketAddr};
use std::process::Command;

use dex_share_target::{LOOPBACK_PORT, post_share_target, resolve_fallback_launch};

fn log_error(message: &str) {
    if let Ok(mut file) = OpenOptions::new()
        .create(true)
        .append(true)
        .open("crash.log")
    {
        let _ = writeln!(file, "{message}");
    }
}

fn send_to_compose(files: &[String]) {
    let addr = SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), LOOPBACK_PORT);
    match post_share_target(addr, files) {
        Ok(status) if (200..300).contains(&status) => {}
        Ok(status) => log_error(&format!("DeX loopback share-target returned HTTP {status}")),
        Err(e) => log_error(&format!("Failed to forward files to DeX Desktop: {e}")),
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
    use windows::Win32::System::Com::{COINIT_APARTMENTTHREADED, CoInitializeEx, CoUninitialize};
    use windows::core::Interface;

    // SAFETY: Standard STA COM/WinRT initialization paired with CoUninitialize before return.
    let com_initialized = unsafe { CoInitializeEx(None, COINIT_APARTMENTTHREADED).is_ok() };

    let handled = (|| -> windows::core::Result<bool> {
        let activated = AppInstance::GetActivatedEventArgs()?;
        if activated.Kind()? != ActivationKind::ShareTarget {
            return Ok(false);
        }

        let share_args: ShareTargetActivatedEventArgs = activated.cast()?;
        let share_operation = share_args.ShareOperation()?;
        let data = share_operation.Data()?;
        let items = data.GetStorageItemsAsync()?.get()?;

        let mut file_paths = Vec::new();
        for item in items {
            if let Ok(path) = item.Path() {
                let s = path.to_string();
                if !s.is_empty() {
                    file_paths.push(s);
                }
            }
        }

        if !file_paths.is_empty() {
            send_to_compose(&file_paths);
        }

        let _ = share_operation.ReportCompleted();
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
        send_to_compose(&args);
        return true;
    }
    false
}

fn main() {
    if !handle_windows_share_target() {
        launch_desktop_fallback();
    }
}
