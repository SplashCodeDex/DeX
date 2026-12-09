//! Portable diagnostic report model and go/no-go verdict classifier for `dex-call-probe`.
//!
//! Kept platform-neutral so `cargo test` verifies verdict classification, CLI argument
//! parsing, and log-path resolution on Linux CI as well as Windows hardware runs.

use serde::{Deserialize, Serialize};
use std::path::{Path, PathBuf};

/// CLI options for `dex-call-probe`.
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct ProbeOptions {
    /// Keep watching `PhoneLineWatcher` / `PhoneCall` events after registration succeeds.
    pub watch: bool,
    /// Unregister this app from all discovered Bluetooth phone transport devices and exit.
    pub unregister: bool,
    /// Emit raw JSON report in addition to the human-readable summary.
    pub json: bool,
    /// Do not pause waiting for Enter on exit (for scripted / CI runs).
    pub no_pause: bool,
}

impl ProbeOptions {
    pub fn parse<I, S>(args: I) -> Self
    where
        I: IntoIterator<Item = S>,
        S: AsRef<str>,
    {
        let mut opts = Self::default();
        for arg in args {
            match arg.as_ref() {
                "--watch" | "-w" => opts.watch = true,
                "--unregister" | "-u" => opts.unregister = true,
                "--json" => opts.json = true,
                "--no-pause" => opts.no_pause = true,
                _ => {}
            }
        }
        opts
    }
}

/// Overall go/no-go verdict for native Windows HFP call audio integration.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum ProbeVerdict {
    /// Full MSIX identity + `RequestAccessAsync == Allowed` + `RegisterApp()` flipped
    /// `IsRegistered` to `true` AND `ConnectAsync()` succeeded on at least one phone.
    GoHfpReady,
    /// `RegisterApp()` flipped `IsRegistered` to `true`, so OS registration works for
    /// our MSIX package, though the phone was not actively connected over HFP right now.
    GoRegisteredNotConnected,
    /// Process ran without MSIX package identity; must be installed & launched via MSIX.
    NeedsMsixIdentity,
    /// No paired Bluetooth phone transport devices were enumerated by Windows.
    NoPairedPhoneFound,
    /// `RequestAccessAsync()` returned `DeniedBySystem` or `DeniedByUser`.
    BlockedAccessDenied,
    /// `RegisterApp()` returned without error (or failed) and `IsRegistered` stayed `false`.
    /// Matches the known Windows 11 third-party HFP registration restriction.
    NoGoRegisterRejected,
}

/// Per-device diagnostic record captured from `PhoneLineTransportDevice`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct DeviceProbeResult {
    pub device_name: String,
    pub device_id_redacted: String,
    pub transport: String,
    pub request_access: String,
    pub is_registered_before: Option<bool>,
    pub register_app_result: String,
    pub is_registered_after: Option<bool>,
    pub connect_result: Option<String>,
    pub connect_succeeded: Option<bool>,
    pub audio_routing_status: Option<String>,
    pub in_band_ringing: Option<bool>,
}

/// Complete probe execution report.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ProbeReport {
    pub package_full_name: Option<String>,
    pub has_msix_identity: bool,
    pub enumerated_device_count: usize,
    pub devices: Vec<DeviceProbeResult>,
    pub phone_line_count: Option<usize>,
    pub phone_store_error: Option<String>,
    pub verdict: ProbeVerdict,
    pub verdict_reason: String,
}

impl ProbeReport {
    /// Derives the authoritative go/no-go verdict from the collected probe measurements.
    pub fn evaluate_verdict(
        has_msix_identity: bool,
        devices: &[DeviceProbeResult],
    ) -> (ProbeVerdict, String) {
        if !has_msix_identity {
            return (
                ProbeVerdict::NeedsMsixIdentity,
                "Process has no MSIX package identity. Install via Pack-CallProbe.ps1 and launch the packaged app.".to_string(),
            );
        }

        if devices.is_empty() {
            return (
                ProbeVerdict::NoPairedPhoneFound,
                "No PhoneLineTransportDevice found. Pair your phone via Windows Bluetooth settings with Calls enabled, then re-run.".to_string(),
            );
        }

        if devices
            .iter()
            .any(|d| d.is_registered_after == Some(true) && d.connect_succeeded == Some(true))
        {
            return (
                ProbeVerdict::GoHfpReady,
                "GO: RegisterApp() succeeded (IsRegistered=true) and HFP ConnectAsync() connected. Native Windows Bluetooth HFP audio is viable!".to_string(),
            );
        }

        if devices.iter().any(|d| d.is_registered_after == Some(true)) {
            return (
                ProbeVerdict::GoRegisteredNotConnected,
                "GO (partial): RegisterApp() succeeded (IsRegistered=true), but ConnectAsync() did not connect yet. Ensure phone Bluetooth is in range with Calls enabled and re-run with --watch.".to_string(),
            );
        }

        if devices.iter().all(|d| d.request_access.contains("Denied")) {
            return (
                ProbeVerdict::BlockedAccessDenied,
                "NO-GO (access denied): RequestAccessAsync() denied access. Verify rescap:phoneLineTransportManagement in AppxManifest.xml and Windows privacy permissions.".to_string(),
            );
        }

        (
            ProbeVerdict::NoGoRegisterRejected,
            "NO-GO: RequestAccessAsync() allowed access, but RegisterApp() left IsRegistered=false. Windows 11 rejected third-party HFP registration on this build.".to_string(),
        )
    }

    /// Formats a compact, copy-pasteable summary block for sharing back in chat.
    pub fn format_summary(&self) -> String {
        let mut out = String::new();
        out.push_str("=== DEX WINDOWS BLUETOOTH HFP PROBE REPORT ===\n");
        out.push_str(&format!(
            "MSIX Identity : {}\n",
            self.package_full_name
                .as_deref()
                .unwrap_or("<NONE - UNPACKAGED>")
        ));
        out.push_str(&format!(
            "BT Phone Count: {}\n",
            self.enumerated_device_count
        ));
        for (idx, d) in self.devices.iter().enumerate() {
            out.push_str(&format!(
                "\n[Device #{}] {} (transport={}, id={})\n",
                idx + 1,
                d.device_name,
                d.transport,
                d.device_id_redacted
            ));
            out.push_str(&format!("  RequestAccessAsync : {}\n", d.request_access));
            out.push_str(&format!(
                "  IsRegistered before: {:?}\n",
                d.is_registered_before
            ));
            out.push_str(&format!(
                "  RegisterApp()      : {}\n",
                d.register_app_result
            ));
            out.push_str(&format!(
                "  IsRegistered after : {:?}\n",
                d.is_registered_after
            ));
            if let Some(ref conn) = d.connect_result {
                out.push_str(&format!("  ConnectAsync()     : {conn}\n"));
            }
            if let Some(ref routing) = d.audio_routing_status {
                out.push_str(&format!("  AudioRoutingStatus : {routing}\n"));
            }
            if let Some(ibr) = d.in_band_ringing {
                out.push_str(&format!("  InBandRinging      : {ibr}\n"));
            }
        }
        if let Some(count) = self.phone_line_count {
            out.push_str(&format!("\nPhoneLineWatcher lines: {count}\n"));
        }
        if let Some(ref err) = self.phone_store_error {
            out.push_str(&format!("PhoneCallStore error  : {err}\n"));
        }
        out.push_str(&format!("\nVERDICT: {:?}\n", self.verdict));
        out.push_str(&format!("REASON : {}\n", self.verdict_reason));
        out.push_str("==============================================\n");
        out
    }

    /// Serializes the full structured report as indented JSON.
    pub fn to_json_pretty(&self) -> Result<String, serde_json::Error> {
        serde_json::to_string_pretty(self)
    }
}

/// Redacts long Windows PnP/Bluetooth device IDs so logs stay safe to paste publicly
/// while preserving enough suffix to distinguish multiple paired phones.
pub fn redact_device_id(raw: &str) -> String {
    let trimmed = raw.trim();
    if trimmed.len() <= 16 {
        return "***".to_string();
    }
    let prefix: String = trimmed.chars().take(8).collect();
    let suffix: String = trimmed
        .chars()
        .rev()
        .take(6)
        .collect::<String>()
        .chars()
        .rev()
        .collect();
    format!("{prefix}...{suffix}")
}

/// Resolves a writable log file path for MSIX-packaged or unpackaged runs.
pub fn probe_log_path() -> PathBuf {
    if let Ok(local_app_data) = std::env::var("LOCALAPPDATA")
        && !local_app_data.trim().is_empty()
    {
        return Path::new(&local_app_data)
            .join("DeX")
            .join("logs")
            .join("call-probe.log");
    }
    std::env::temp_dir().join("dex-call-probe.log")
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample_device(
        access: &str,
        reg_after: Option<bool>,
        conn_ok: Option<bool>,
    ) -> DeviceProbeResult {
        DeviceProbeResult {
            device_name: "Pixel 9 Pro".to_string(),
            device_id_redacted: "\\\\?\\BTH#...a1b2c3".to_string(),
            transport: "Bluetooth".to_string(),
            request_access: access.to_string(),
            is_registered_before: Some(false),
            register_app_result: "OK".to_string(),
            is_registered_after: reg_after,
            connect_result: conn_ok.map(|b| b.to_string()),
            connect_succeeded: conn_ok,
            audio_routing_status: Some("CanRouteToLocalDevice".to_string()),
            in_band_ringing: Some(true),
        }
    }

    #[test]
    fn verdict_requires_msix_identity_first() {
        let (verdict, _) = ProbeReport::evaluate_verdict(false, &[]);
        assert_eq!(verdict, ProbeVerdict::NeedsMsixIdentity);
    }

    #[test]
    fn verdict_reports_no_paired_phone() {
        let (verdict, _) = ProbeReport::evaluate_verdict(true, &[]);
        assert_eq!(verdict, ProbeVerdict::NoPairedPhoneFound);
    }

    #[test]
    fn verdict_go_when_registered_and_connected() {
        let dev = sample_device("Allowed", Some(true), Some(true));
        let (verdict, _) = ProbeReport::evaluate_verdict(true, &[dev]);
        assert_eq!(verdict, ProbeVerdict::GoHfpReady);
    }

    #[test]
    fn verdict_partial_go_when_registered_but_not_connected() {
        let dev = sample_device("Allowed", Some(true), Some(false));
        let (verdict, _) = ProbeReport::evaluate_verdict(true, &[dev]);
        assert_eq!(verdict, ProbeVerdict::GoRegisteredNotConnected);
    }

    #[test]
    fn verdict_blocked_when_all_devices_denied() {
        let dev = sample_device("DeniedBySystem", Some(false), Some(false));
        let (verdict, _) = ProbeReport::evaluate_verdict(true, &[dev]);
        assert_eq!(verdict, ProbeVerdict::BlockedAccessDenied);
    }

    #[test]
    fn verdict_no_go_when_allowed_but_register_stays_false() {
        let dev = sample_device("Allowed", Some(false), Some(false));
        let (verdict, _) = ProbeReport::evaluate_verdict(true, &[dev]);
        assert_eq!(verdict, ProbeVerdict::NoGoRegisterRejected);
    }

    #[test]
    fn cli_options_parse_flags() {
        let opts = ProbeOptions::parse(["--watch", "--json", "--no-pause"]);
        assert!(opts.watch);
        assert!(opts.json);
        assert!(opts.no_pause);
        assert!(!opts.unregister);

        let unreg = ProbeOptions::parse(["-u"]);
        assert!(unreg.unregister);
    }

    #[test]
    fn redact_device_id_masks_middle_preserving_prefix_and_suffix() {
        let id =
            r"\\?\BTHENUM#{0000111f-0000-1000-8000-00805f9b34fb}_LOCALMFG#7&123456&0&AABBCCDDEEFF";
        let redacted = redact_device_id(id);
        assert!(redacted.starts_with(r"\\?\BTHE"));
        assert!(redacted.ends_with("DDEEFF"));
        assert!(redacted.contains("..."));
        assert!(!redacted.contains("123456"));
    }

    #[test]
    fn format_summary_contains_verdict_and_device_fields() {
        let dev = sample_device("Allowed", Some(true), Some(true));
        let (verdict, reason) = ProbeReport::evaluate_verdict(true, std::slice::from_ref(&dev));
        let report = ProbeReport {
            package_full_name: Some("CodeDeX.DeXCallProbe_0.1.0.0_x64__abc".to_string()),
            has_msix_identity: true,
            enumerated_device_count: 1,
            devices: vec![dev],
            phone_line_count: Some(1),
            phone_store_error: None,
            verdict,
            verdict_reason: reason,
        };
        let text = report.format_summary();
        assert!(text.contains("GoHfpReady"));
        assert!(text.contains("Pixel 9 Pro"));
        assert!(text.contains("IsRegistered after : Some(true)"));
    }
}
