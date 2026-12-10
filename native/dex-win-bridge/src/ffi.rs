//! C-ABI (`extern "C"`) entry points for `dex-win-bridge`.

use std::ffi::{CStr, CString, c_char};
use std::sync::{Mutex, OnceLock};

use crate::battery::query_battery_status;
use crate::ble::{BleAdvertiser, DEFAULT_ROTATION_WINDOW_SECS, build_beacon_payload};
use crate::capture::{CaptureBackend, CaptureSessionConfig};
use crate::clipboard::ClipboardBackend;
use crate::doctor::run_connection_doctor;
use crate::smtc::{MediaCommand, SmtcBackend};

fn to_c_string(s: String) -> *mut c_char {
    CString::new(s)
        .map(CString::into_raw)
        .unwrap_or(std::ptr::null_mut())
}

fn ble_singleton() -> &'static Mutex<Box<dyn BleAdvertiser>> {
    static ADV: OnceLock<Mutex<Box<dyn BleAdvertiser>>> = OnceLock::new();
    ADV.get_or_init(|| {
        #[cfg(target_os = "windows")]
        let b: Box<dyn BleAdvertiser> = Box::new(crate::ble::WindowsBleAdvertiser::new());
        #[cfg(not(target_os = "windows"))]
        let b: Box<dyn BleAdvertiser> = Box::new(crate::ble::MockBleAdvertiser::default());
        Mutex::new(b)
    })
}

fn clipboard_singleton() -> &'static Mutex<Box<dyn ClipboardBackend>> {
    static CLIP: OnceLock<Mutex<Box<dyn ClipboardBackend>>> = OnceLock::new();
    CLIP.get_or_init(|| {
        #[cfg(target_os = "windows")]
        let b: Box<dyn ClipboardBackend> = Box::new(crate::clipboard::WindowsClipboardBackend);
        #[cfg(not(target_os = "windows"))]
        let b: Box<dyn ClipboardBackend> =
            Box::new(crate::clipboard::MockClipboardBackend::default());
        Mutex::new(b)
    })
}

fn smtc_singleton() -> &'static Mutex<Box<dyn SmtcBackend>> {
    static SMTC: OnceLock<Mutex<Box<dyn SmtcBackend>>> = OnceLock::new();
    SMTC.get_or_init(|| {
        #[cfg(target_os = "windows")]
        let b: Box<dyn SmtcBackend> = Box::new(crate::smtc::WindowsSmtcBackend);
        #[cfg(not(target_os = "windows"))]
        let b: Box<dyn SmtcBackend> = Box::new(crate::smtc::MockSmtcBackend::default());
        Mutex::new(b)
    })
}

fn capture_singleton() -> &'static Mutex<Box<dyn CaptureBackend>> {
    static CAP: OnceLock<Mutex<Box<dyn CaptureBackend>>> = OnceLock::new();
    CAP.get_or_init(|| {
        #[cfg(target_os = "windows")]
        let b: Box<dyn CaptureBackend> = Box::new(crate::capture::WindowsCaptureBackend::default());
        #[cfg(not(target_os = "windows"))]
        let b: Box<dyn CaptureBackend> = Box::new(crate::capture::MockCaptureBackend::default());
        Mutex::new(b)
    })
}

pub(crate) fn battery_status_json_internal() -> String {
    serde_json::to_string(&query_battery_status()).unwrap_or_else(|_| "{}".to_string())
}

pub(crate) fn doctor_report_json_internal() -> String {
    serde_json::to_string(&run_connection_doctor()).unwrap_or_else(|_| "{}".to_string())
}

pub(crate) fn ble_payload_json_internal(
    secret: &[u8],
    epoch_secs: u64,
    window_secs: u64,
) -> String {
    let w = if window_secs == 0 {
        DEFAULT_ROTATION_WINDOW_SECS
    } else {
        window_secs
    };
    let payload = build_beacon_payload(secret, epoch_secs, w);
    serde_json::to_string(&payload).unwrap_or_else(|_| "{}".to_string())
}

pub(crate) fn ble_start_internal(
    secret: &[u8],
    epoch_secs: u64,
    window_secs: u64,
) -> Option<String> {
    let w = if window_secs == 0 {
        DEFAULT_ROTATION_WINDOW_SECS
    } else {
        window_secs
    };
    let payload = build_beacon_payload(secret, epoch_secs, w);
    ble_singleton()
        .lock()
        .expect("ble mutex poisoned")
        .start(&payload)
        .ok()
        .map(|()| payload.service_uuid)
}

pub(crate) fn ble_stop_internal() -> bool {
    ble_singleton()
        .lock()
        .expect("ble mutex poisoned")
        .stop()
        .is_ok()
}

pub(crate) fn clipboard_read_json_internal() -> Option<String> {
    let snap = clipboard_singleton()
        .lock()
        .expect("clipboard mutex poisoned")
        .read_snapshot()
        .ok()?;
    serde_json::to_string(&snap).ok()
}

pub(crate) fn clipboard_write_text_internal(text: &str) -> bool {
    clipboard_singleton()
        .lock()
        .expect("clipboard mutex poisoned")
        .write_text(text)
        .is_ok()
}

pub(crate) fn clipboard_write_png_internal(png: &[u8]) -> bool {
    clipboard_singleton()
        .lock()
        .expect("clipboard mutex poisoned")
        .write_png(png)
        .is_ok()
}

pub(crate) fn smtc_state_json_internal() -> Option<String> {
    let session = smtc_singleton()
        .lock()
        .expect("smtc mutex poisoned")
        .current_session()
        .ok()?;
    serde_json::to_string(&session).ok()
}

pub(crate) fn smtc_command_json_internal(cmd_json: &str) -> bool {
    let Ok(cmd) = serde_json::from_str::<MediaCommand>(cmd_json) else {
        return false;
    };
    smtc_singleton()
        .lock()
        .expect("smtc mutex poisoned")
        .send_command(cmd)
        .unwrap_or(false)
}

pub(crate) fn capture_list_windows_json_internal() -> Option<String> {
    let list = capture_singleton()
        .lock()
        .expect("capture mutex poisoned")
        .list_windows()
        .ok()?;
    serde_json::to_string(&list).ok()
}

pub(crate) fn capture_start_json_internal(cfg_json: &str) -> bool {
    let Ok(cfg) = serde_json::from_str::<CaptureSessionConfig>(cfg_json) else {
        return false;
    };
    capture_singleton()
        .lock()
        .expect("capture mutex poisoned")
        .start(cfg)
        .is_ok()
}

pub(crate) fn capture_stop_internal() -> bool {
    capture_singleton()
        .lock()
        .expect("capture mutex poisoned")
        .stop()
        .is_ok()
}

/// Frees a UTF-8 C string returned by any `dex_win_*` function.
///
/// # Safety
/// `ptr` must be null or previously returned by `dex_win_*`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn dex_win_free_string(ptr: *mut c_char) {
    if !ptr.is_null() {
        // SAFETY: Allocated via `CString::into_raw`.
        unsafe { drop(CString::from_raw(ptr)) };
    }
}

/// Liveness check returning `1`.
#[unsafe(no_mangle)]
pub extern "C" fn dex_win_ping() -> i32 {
    1
}

/// Returns host battery telemetry serialized as JSON.
#[unsafe(no_mangle)]
pub extern "C" fn dex_win_battery_status_json() -> *mut c_char {
    to_c_string(battery_status_json_internal())
}

/// Runs Connection Doctor probes and returns the full JSON report.
#[unsafe(no_mangle)]
pub extern "C" fn dex_win_connection_doctor_json() -> *mut c_char {
    to_c_string(doctor_report_json_internal())
}

/// Builds a rotating BLE proximity beacon payload JSON from `shared_secret`.
///
/// # Safety
/// `secret` must point to `secret_len` readable bytes.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn dex_win_ble_build_payload_json(
    secret: *const u8,
    secret_len: usize,
    epoch_secs: u64,
    window_secs: u64,
) -> *mut c_char {
    if secret.is_null() || secret_len == 0 {
        return std::ptr::null_mut();
    }
    // SAFETY: Caller guarantees valid slice of `secret_len` bytes.
    let slice = unsafe { std::slice::from_raw_parts(secret, secret_len) };
    to_c_string(ble_payload_json_internal(slice, epoch_secs, window_secs))
}

/// Starts advertising the rotating BLE beacon and returns the active UUID string (or null on failure).
///
/// # Safety
/// `secret` must point to `secret_len` readable bytes.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn dex_win_ble_start_beacon(
    secret: *const u8,
    secret_len: usize,
    epoch_secs: u64,
    window_secs: u64,
) -> *mut c_char {
    if secret.is_null() || secret_len == 0 {
        return std::ptr::null_mut();
    }
    // SAFETY: Caller guarantees valid slice of `secret_len` bytes.
    let slice = unsafe { std::slice::from_raw_parts(secret, secret_len) };
    ble_start_internal(slice, epoch_secs, window_secs)
        .map(to_c_string)
        .unwrap_or(std::ptr::null_mut())
}

/// Stops active BLE proximity advertising.
#[unsafe(no_mangle)]
pub extern "C" fn dex_win_ble_stop_beacon() -> i32 {
    i32::from(ble_stop_internal())
}

/// Reads current clipboard snapshot (including privacy flags & foreground app) as JSON.
#[unsafe(no_mangle)]
pub extern "C" fn dex_win_clipboard_read_json() -> *mut c_char {
    clipboard_read_json_internal()
        .map(to_c_string)
        .unwrap_or(std::ptr::null_mut())
}

/// Writes UTF-8 text to the system clipboard.
///
/// # Safety
/// `text_utf8` must be a valid NUL-terminated UTF-8 string.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn dex_win_clipboard_write_text(text_utf8: *const c_char) -> i32 {
    if text_utf8.is_null() {
        return 0;
    }
    // SAFETY: Validated by caller.
    let Ok(text) = unsafe { CStr::from_ptr(text_utf8) }.to_str() else {
        return 0;
    };
    i32::from(clipboard_write_text_internal(text))
}

/// Returns current SMTC media session state as JSON (`null` JSON if no session).
#[unsafe(no_mangle)]
pub extern "C" fn dex_win_smtc_state_json() -> *mut c_char {
    smtc_state_json_internal()
        .map(to_c_string)
        .unwrap_or(std::ptr::null_mut())
}

/// Dispatches a JSON-encoded [`MediaCommand`] to Windows SMTC.
///
/// # Safety
/// `cmd_json` must be valid NUL-terminated UTF-8 JSON.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn dex_win_smtc_send_command(cmd_json: *const c_char) -> i32 {
    if cmd_json.is_null() {
        return 0;
    }
    // SAFETY: Validated by caller.
    let Ok(s) = unsafe { CStr::from_ptr(cmd_json) }.to_str() else {
        return 0;
    };
    i32::from(smtc_command_json_internal(s))
}

/// Lists capturable desktop windows as JSON for *Play on Phone*.
#[unsafe(no_mangle)]
pub extern "C" fn dex_win_capture_list_windows_json() -> *mut c_char {
    capture_list_windows_json_internal()
        .map(to_c_string)
        .unwrap_or(std::ptr::null_mut())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn c_abi_battery_ble_doctor_and_smtc_roundtrip() {
        assert_eq!(dex_win_ping(), 1);
        unsafe {
            let bat_ptr = dex_win_battery_status_json();
            assert!(!bat_ptr.is_null());
            let bat = CStr::from_ptr(bat_ptr).to_str().unwrap().to_string();
            dex_win_free_string(bat_ptr);
            assert!(bat.contains("has_battery"));

            let secret = b"dex-paired-session-shared-secret-32b!";
            let ble_ptr =
                dex_win_ble_build_payload_json(secret.as_ptr(), secret.len(), 1_770_000_000, 900);
            assert!(!ble_ptr.is_null());
            let ble = CStr::from_ptr(ble_ptr).to_str().unwrap().to_string();
            dex_win_free_string(ble_ptr);
            assert!(ble.contains("5fff015e-d9b8-46fd-a060-f6a012459b5c"));

            let doc_ptr = dex_win_connection_doctor_json();
            assert!(!doc_ptr.is_null());
            let doc = CStr::from_ptr(doc_ptr).to_str().unwrap().to_string();
            dex_win_free_string(doc_ptr);
            assert!(doc.contains("udp_multicast"));

            let cmd = CString::new(r#"{"action":"pause"}"#).unwrap();
            assert_eq!(dex_win_smtc_send_command(cmd.as_ptr()), 1);
        }
    }
}
