//! Native Windows OS bridge for DeX Desktop with cross-platform testable abstractions.
//!
//! Modules:
//! - [`clipboard`]: Win32 clipboard reader/writer, DIB->PNG conversion, privacy flags, foreground app.
//! - [`smtc`]: Windows System Media Transport Controls ("Now Playing") state & command bridge.
//! - [`ble`]: HMAC-SHA256 rotating BLE proximity beacon payload & Windows advertiser wrapper.
//! - [`capture`]: `Windows.Graphics.Capture` window enumerator & frame/audio bridge interface.
//! - [`doctor`]: Connection Doctor probes (Firewall, Network Profile, VPN adapters, UDP multicast).
//! - [`battery`]: Laptop battery telemetry via `GetSystemPowerStatus`.
//! - [`ffi`] & [`jni_bridge`]: C-ABI (`dex_win_*`) and JNI (`NativeWinBridge`) entry points.

pub mod battery;
pub mod ble;
pub mod capture;
pub mod clipboard;
pub mod doctor;
pub mod ffi;
pub mod jni_bridge;
pub mod smtc;
