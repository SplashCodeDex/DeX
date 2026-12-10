//! Connection Doctor probes for DeX Desktop:
//! - Windows Firewall inbound rules (`TCP 48424`, `UDP 48423`)
//! - Windows Network Profile (`Private` vs `Public` vs `Domain`)
//! - Active VPN / virtual tunnel adapter heuristics
//! - Live UDP multicast loopback reachability test

use std::net::{Ipv4Addr, SocketAddrV4, UdpSocket};
use std::time::Duration;

use serde::{Deserialize, Serialize};

pub const DEX_TCP_PORT: u16 = 48424;
pub const DEX_QUIC_UDP_PORT: u16 = 48423;
pub const DEX_MDNS_PORT: u16 = 5353;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum CheckSeverity {
    Pass,
    Warn,
    Fail,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum NetworkProfile {
    Private,
    Domain,
    Public,
    Unknown,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct AdapterInfo {
    pub name: String,
    pub description: String,
    pub is_up: bool,
    pub ipv4_addrs: Vec<String>,
    pub is_vpn_or_tunnel: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct DiagnosticCheck {
    pub id: String,
    pub title: String,
    pub severity: CheckSeverity,
    pub details: String,
    pub fix_hint: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ConnectionDoctorReport {
    pub platform: String,
    pub overall_ok: bool,
    pub checks: Vec<DiagnosticCheck>,
}

/// Identifies common VPN / virtual tunnel adapters that frequently intercept LAN/mDNS traffic.
pub fn is_vpn_adapter_name(name: &str, description: &str) -> bool {
    let combined = format!("{} {}", name.to_lowercase(), description.to_lowercase());
    [
        "wireguard",
        "wintun",
        "openvpn",
        "tap-windows",
        "tailscale",
        "zerotier",
        "nordlynx",
        "mullvad",
        "protonvpn",
        "cisco anyconnect",
        "globalprotect",
        "cloudflare warp",
        "expressvpn",
        "surfshark",
        "utun",
        "wg0",
        "tun0",
    ]
    .iter()
    .any(|kw| combined.contains(kw))
}

pub fn evaluate_firewall(tcp_48424_allowed: bool, udp_48423_allowed: bool) -> DiagnosticCheck {
    match (tcp_48424_allowed, udp_48423_allowed) {
        (true, true) => DiagnosticCheck {
            id: "firewall_rules".into(),
            title: "Windows Firewall Rules".into(),
            severity: CheckSeverity::Pass,
            details: format!(
                "Inbound rules permit DeX TCP {DEX_TCP_PORT} and QUIC UDP {DEX_QUIC_UDP_PORT}."
            ),
            fix_hint: String::new(),
        },
        (true, false) => DiagnosticCheck {
            id: "firewall_rules".into(),
            title: "Windows Firewall Rules".into(),
            severity: CheckSeverity::Warn,
            details: format!(
                "TCP {DEX_TCP_PORT} is allowed, but QUIC UDP {DEX_QUIC_UDP_PORT} is blocked (transfers will fall back to HTTPS/TCP)."
            ),
            fix_hint: format!(
                "Allow inbound UDP port {DEX_QUIC_UDP_PORT} for DeX in Windows Defender Firewall."
            ),
        },
        _ => DiagnosticCheck {
            id: "firewall_rules".into(),
            title: "Windows Firewall Rules".into(),
            severity: CheckSeverity::Fail,
            details: format!(
                "Inbound traffic on TCP {DEX_TCP_PORT} / UDP {DEX_QUIC_UDP_PORT} is blocked by firewall policy."
            ),
            fix_hint: format!(
                "Open Windows Security -> Firewall & network protection -> Allow DeX on Private networks (TCP {DEX_TCP_PORT}, UDP {DEX_QUIC_UDP_PORT})."
            ),
        },
    }
}

pub fn evaluate_network_profile(profile: NetworkProfile) -> DiagnosticCheck {
    match profile {
        NetworkProfile::Private | NetworkProfile::Domain => DiagnosticCheck {
            id: "network_profile".into(),
            title: "Network Profile".into(),
            severity: CheckSeverity::Pass,
            details: format!("Connected network profile is {profile:?} (LAN discovery permitted)."),
            fix_hint: String::new(),
        },
        NetworkProfile::Public => DiagnosticCheck {
            id: "network_profile".into(),
            title: "Network Profile".into(),
            severity: CheckSeverity::Fail,
            details: "Active network is set to Public, which blocks inbound LAN discovery and transfers on Windows.".into(),
            fix_hint: "Open Windows Settings -> Network & internet -> Properties and switch Network profile type to Private.".into(),
        },
        NetworkProfile::Unknown => DiagnosticCheck {
            id: "network_profile".into(),
            title: "Network Profile".into(),
            severity: CheckSeverity::Warn,
            details: "Could not determine Windows network profile category.".into(),
            fix_hint: "Ensure your Wi-Fi or Ethernet connection is active and marked Private.".into(),
        },
    }
}

pub fn evaluate_adapters(adapters: &[AdapterInfo]) -> DiagnosticCheck {
    let active_vpns: Vec<&str> = adapters
        .iter()
        .filter(|a| a.is_up && (a.is_vpn_or_tunnel || is_vpn_adapter_name(&a.name, &a.description)))
        .map(|a| a.name.as_str())
        .collect();

    if active_vpns.is_empty() {
        DiagnosticCheck {
            id: "vpn_routing".into(),
            title: "VPN & Tunnel Interfaces".into(),
            severity: CheckSeverity::Pass,
            details: "No active VPN tunnel interfaces detected blocking local LAN routes.".into(),
            fix_hint: String::new(),
        }
    } else {
        DiagnosticCheck {
            id: "vpn_routing".into(),
            title: "VPN & Tunnel Interfaces".into(),
            severity: CheckSeverity::Warn,
            details: format!(
                "Active VPN adapter(s) detected: {}. Full-tunnel VPNs can isolate phones on your home Wi-Fi.",
                active_vpns.join(", ")
            ),
            fix_hint: "Enable 'Allow local network / LAN access' (split tunneling) in your VPN client settings.".into(),
        }
    }
}

/// Performs a live local UDP multicast loopback probe on an administrative multicast group.
pub fn probe_udp_multicast_loopback() -> DiagnosticCheck {
    let group = Ipv4Addr::new(239, 255, 77, 88);
    let result = (|| -> std::io::Result<()> {
        let rx = UdpSocket::bind(SocketAddrV4::new(Ipv4Addr::UNSPECIFIED, 0))?;
        let port = rx.local_addr()?.port();
        rx.set_read_timeout(Some(Duration::from_millis(250)))?;
        rx.set_multicast_loop_v4(true)?;
        rx.join_multicast_v4(&group, &Ipv4Addr::LOCALHOST)?;

        let tx = UdpSocket::bind(SocketAddrV4::new(Ipv4Addr::LOCALHOST, 0))?;
        tx.set_multicast_loop_v4(true)?;
        let token = b"dex-doctor-mcast-probe";
        tx.send_to(token, SocketAddrV4::new(group, port))?;

        let mut buf = [0u8; 64];
        let (n, _) = rx.recv_from(&mut buf)?;
        if &buf[..n] != token {
            return Err(std::io::Error::other("unexpected multicast payload"));
        }
        Ok(())
    })();

    match result {
        Ok(()) => DiagnosticCheck {
            id: "udp_multicast".into(),
            title: "UDP Multicast Discovery".into(),
            severity: CheckSeverity::Pass,
            details: "Local UDP multicast send/receive loopback succeeded.".into(),
            fix_hint: String::new(),
        },
        Err(err) => DiagnosticCheck {
            id: "udp_multicast".into(),
            title: "UDP Multicast Discovery".into(),
            severity: CheckSeverity::Warn,
            details: format!(
                "UDP multicast loopback probe failed ({err}); mDNS peer discovery may require QR/IP pairing."
            ),
            fix_hint: "Check router AP isolation / IGMP multicast settings or pair via QR code."
                .into(),
        },
    }
}

/// Parses Windows `netsh advfirewall firewall show rule name=all dir=in` output per rule block,
/// returning `(tcp_48424_allowed, udp_48423_allowed)` only for enabled inbound `Allow` rules.
pub fn parse_netsh_firewall_rules(output: &str) -> (bool, bool) {
    let mut tcp_allowed = false;
    let mut udp_allowed = false;

    let mut enabled = false;
    let mut dir_in = false;
    let mut action_allow = false;
    let mut protocol = String::new();
    let mut local_port = String::new();
    let mut in_rule = false;

    let flush_rule = |in_rule: bool,
                      enabled: bool,
                      dir_in: bool,
                      action_allow: bool,
                      protocol: &str,
                      local_port: &str,
                      tcp_allowed: &mut bool,
                      udp_allowed: &mut bool| {
        if !in_rule || !enabled || !dir_in || !action_allow {
            return;
        }
        let proto = protocol.trim().to_ascii_lowercase();
        let is_tcp = proto == "tcp" || proto == "any";
        let is_udp = proto == "udp" || proto == "any";
        if is_tcp && port_spec_matches(local_port, DEX_TCP_PORT) {
            *tcp_allowed = true;
        }
        if is_udp && port_spec_matches(local_port, DEX_QUIC_UDP_PORT) {
            *udp_allowed = true;
        }
    };

    for raw_line in output.lines() {
        let line = raw_line.trim();
        if line.is_empty() {
            continue;
        }
        let Some((key, val)) = line.split_once(':') else {
            continue;
        };
        let key_norm = key.trim().to_ascii_lowercase();
        let val_norm = val.trim();
        match key_norm.as_str() {
            "rule name" => {
                flush_rule(
                    in_rule,
                    enabled,
                    dir_in,
                    action_allow,
                    &protocol,
                    &local_port,
                    &mut tcp_allowed,
                    &mut udp_allowed,
                );
                in_rule = true;
                enabled = false;
                dir_in = false;
                action_allow = false;
                protocol.clear();
                local_port.clear();
            }
            "enabled" => enabled = val_norm.eq_ignore_ascii_case("yes"),
            "direction" => dir_in = val_norm.eq_ignore_ascii_case("in"),
            "action" => action_allow = val_norm.eq_ignore_ascii_case("allow"),
            "protocol" => protocol = val_norm.to_string(),
            "localport" => local_port = val_norm.to_string(),
            _ => {}
        }
    }
    flush_rule(
        in_rule,
        enabled,
        dir_in,
        action_allow,
        &protocol,
        &local_port,
        &mut tcp_allowed,
        &mut udp_allowed,
    );

    (tcp_allowed, udp_allowed)
}

fn port_spec_matches(spec: &str, target: u16) -> bool {
    let trimmed = spec.trim();
    if trimmed.eq_ignore_ascii_case("any") {
        return true;
    }
    for token in trimmed.split(',') {
        let tok = token.trim();
        if let Some((start_s, end_s)) = tok.split_once('-') {
            if let (Ok(start), Ok(end)) =
                (start_s.trim().parse::<u16>(), end_s.trim().parse::<u16>())
                && (start..=end).contains(&target)
            {
                return true;
            }
        } else if tok.parse::<u16>().is_ok_and(|p| p == target) {
            return true;
        }
    }
    false
}

/// Parses Windows `ipconfig /all` output into structured [`AdapterInfo`] records for VPN detection.
pub fn parse_windows_ipconfig_adapters(output: &str) -> Vec<AdapterInfo> {
    let mut adapters = Vec::new();
    let mut current: Option<AdapterInfo> = None;

    for raw_line in output.lines() {
        let trimmed = raw_line.trim();
        if trimmed.is_empty() {
            continue;
        }
        // Top-level adapter section headers start at column 0 and end with ':'.
        if !raw_line.starts_with(' ') && !raw_line.starts_with('\t') && trimmed.ends_with(':') {
            if let Some(mut prev) = current.take() {
                prev.is_vpn_or_tunnel = is_vpn_adapter_name(&prev.name, &prev.description);
                adapters.push(prev);
            }
            let header = trimmed.trim_end_matches(':');
            let name = header
                .split_once("adapter ")
                .map(|(_, rest)| rest.trim())
                .unwrap_or(header)
                .to_string();
            current = Some(AdapterInfo {
                name,
                description: String::new(),
                is_up: true,
                ipv4_addrs: Vec::new(),
                is_vpn_or_tunnel: false,
            });
            continue;
        }

        let Some(ref mut adapter) = current else {
            continue;
        };
        if let Some((lhs, rhs)) = trimmed.split_once(':') {
            let key = lhs.trim_end_matches(['.', ' ']).to_ascii_lowercase();
            let val = rhs.trim();
            if key == "description" {
                adapter.description = val.to_string();
            } else if key == "media state" {
                if val.to_ascii_lowercase().contains("disconnected") {
                    adapter.is_up = false;
                }
            } else if key.starts_with("ipv4 address") {
                let ip = val.split('(').next().unwrap_or(val).trim().to_string();
                if !ip.is_empty() {
                    adapter.ipv4_addrs.push(ip);
                }
            }
        }
    }

    if let Some(mut last) = current.take() {
        last.is_vpn_or_tunnel = is_vpn_adapter_name(&last.name, &last.description);
        adapters.push(last);
    }
    adapters
}

#[cfg(target_os = "windows")]
fn detect_windows_network_profile() -> NetworkProfile {
    use windows::Win32::Networking::NetworkListManager::{
        INetwork, INetworkListManager, NLM_ENUM_NETWORK_CONNECTED,
        NLM_NETWORK_CATEGORY_DOMAIN_NETWORK, NLM_NETWORK_CATEGORY_PRIVATE,
        NLM_NETWORK_CATEGORY_PUBLIC, NetworkListManager,
    };
    use windows::Win32::System::Com::{
        CLSCTX_ALL, COINIT_MULTITHREADED, CoCreateInstance, CoInitializeEx, CoUninitialize,
    };

    // SAFETY: Standard MTA COM query against Windows `NetworkListManager` using explicit `Next()`.
    unsafe {
        let init = CoInitializeEx(None, COINIT_MULTITHREADED).is_ok();
        let profile = (|| -> windows::core::Result<NetworkProfile> {
            let mgr: INetworkListManager = CoCreateInstance(&NetworkListManager, None, CLSCTX_ALL)?;
            let networks = mgr.GetNetworks(NLM_ENUM_NETWORK_CONNECTED)?;
            let mut found = NetworkProfile::Unknown;
            loop {
                let mut batch: [Option<INetwork>; 1] = [None];
                let mut fetched: u32 = 0;
                if networks.Next(&mut batch, Some(&mut fetched)).is_err() || fetched == 0 {
                    break;
                }
                let Some(net) = batch[0].take() else {
                    break;
                };
                let cat = net.GetCategory()?;
                if cat == NLM_NETWORK_CATEGORY_PRIVATE {
                    return Ok(NetworkProfile::Private);
                } else if cat == NLM_NETWORK_CATEGORY_DOMAIN_NETWORK {
                    found = NetworkProfile::Domain;
                } else if cat == NLM_NETWORK_CATEGORY_PUBLIC && found == NetworkProfile::Unknown {
                    found = NetworkProfile::Public;
                }
            }
            Ok(found)
        })()
        .unwrap_or(NetworkProfile::Unknown);
        if init {
            CoUninitialize();
        }
        profile
    }
}

#[cfg(target_os = "windows")]
fn probe_windows_firewall() -> DiagnosticCheck {
    use std::process::Command;

    let (tcp_ok, udp_ok) = Command::new("netsh")
        .args([
            "advfirewall",
            "firewall",
            "show",
            "rule",
            "name=all",
            "dir=in",
        ])
        .output()
        .ok()
        .map(|out| parse_netsh_firewall_rules(&String::from_utf8_lossy(&out.stdout)))
        .unwrap_or((false, false));

    evaluate_firewall(tcp_ok, udp_ok)
}

#[cfg(target_os = "windows")]
fn read_windows_adapters() -> Vec<AdapterInfo> {
    use std::process::Command;

    Command::new("ipconfig")
        .arg("/all")
        .output()
        .ok()
        .map(|out| parse_windows_ipconfig_adapters(&String::from_utf8_lossy(&out.stdout)))
        .unwrap_or_default()
}

#[cfg(not(target_os = "windows"))]
fn read_linux_adapters() -> Vec<AdapterInfo> {
    let Ok(entries) = std::fs::read_dir("/sys/class/net") else {
        return Vec::new();
    };
    entries
        .flatten()
        .filter_map(|e| {
            let name = e.file_name().to_str()?.to_string();
            let operstate = std::fs::read_to_string(e.path().join("operstate")).unwrap_or_default();
            let is_up = operstate.trim().eq_ignore_ascii_case("up")
                || operstate.trim().eq_ignore_ascii_case("unknown");
            let is_vpn = is_vpn_adapter_name(&name, "");
            Some(AdapterInfo {
                name,
                description: String::new(),
                is_up,
                ipv4_addrs: Vec::new(),
                is_vpn_or_tunnel: is_vpn,
            })
        })
        .collect()
}

/// Runs the complete Connection Doctor diagnostic suite for the host platform.
pub fn run_connection_doctor() -> ConnectionDoctorReport {
    #[cfg(target_os = "windows")]
    let (platform, checks) = {
        let profile = detect_windows_network_profile();
        let fw = probe_windows_firewall();
        let prof_chk = evaluate_network_profile(profile);
        let adapters = read_windows_adapters();
        let vpn_chk = evaluate_adapters(&adapters);
        let mcast_chk = probe_udp_multicast_loopback();
        (
            "windows".to_string(),
            vec![fw, prof_chk, vpn_chk, mcast_chk],
        )
    };

    #[cfg(not(target_os = "windows"))]
    let (platform, checks) = {
        let adapters = read_linux_adapters();
        let vpn_chk = evaluate_adapters(&adapters);
        let mcast_chk = probe_udp_multicast_loopback();
        (std::env::consts::OS.to_string(), vec![vpn_chk, mcast_chk])
    };

    let overall_ok = !checks.iter().any(|c| c.severity == CheckSeverity::Fail);
    ConnectionDoctorReport {
        platform,
        overall_ok,
        checks,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn evaluates_firewall_network_profile_and_vpn_heuristics() {
        assert_eq!(evaluate_firewall(true, true).severity, CheckSeverity::Pass);
        assert_eq!(evaluate_firewall(true, false).severity, CheckSeverity::Warn);
        assert_eq!(
            evaluate_firewall(false, false).severity,
            CheckSeverity::Fail
        );

        assert_eq!(
            evaluate_network_profile(NetworkProfile::Private).severity,
            CheckSeverity::Pass
        );
        assert_eq!(
            evaluate_network_profile(NetworkProfile::Public).severity,
            CheckSeverity::Fail
        );

        assert!(is_vpn_adapter_name("wg0", "WireGuard Tunnel"));
        assert!(is_vpn_adapter_name("Ethernet 2", "Wintun Userspace Tunnel"));
        assert!(!is_vpn_adapter_name("Wi-Fi", "Intel Wi-Fi 6E AX211"));

        let vpn_check = evaluate_adapters(&[AdapterInfo {
            name: "Tailscale".into(),
            description: "WireGuard Tunnel".into(),
            is_up: true,
            ipv4_addrs: vec!["100.64.0.2".into()],
            is_vpn_or_tunnel: false,
        }]);
        assert_eq!(vpn_check.severity, CheckSeverity::Warn);
        assert!(vpn_check.details.contains("Tailscale"));
    }

    #[test]
    fn live_connection_doctor_report_runs_cleanly() {
        let report = run_connection_doctor();
        assert!(!report.checks.is_empty());
        assert!(report.checks.iter().any(|c| c.id == "udp_multicast"));
    }

    #[test]
    fn netsh_parser_respects_rule_boundaries_enabled_and_action() {
        // Disabled or Block rules on 48424/48423 MUST NOT count as allowed.
        let blocked_and_disabled = r#"
Rule Name:                            DeX Block TCP
----------------------------------------------------------------------
Enabled:                              Yes
Direction:                            In
Action:                               Block
Protocol:                             TCP
LocalPort:                            48424

Rule Name:                            DeX Disabled UDP
----------------------------------------------------------------------
Enabled:                              No
Direction:                            In
Action:                               Allow
Protocol:                             UDP
LocalPort:                            48423
"#;
        assert_eq!(
            parse_netsh_firewall_rules(blocked_and_disabled),
            (false, false)
        );

        // Enabled inbound Allow rules (single port + port range) match cleanly.
        let allowed = r#"
Rule Name:                            DeX Inbound TCP
----------------------------------------------------------------------
Enabled:                              Yes
Direction:                            In
Action:                               Allow
Protocol:                             TCP
LocalPort:                            48420-48430

Rule Name:                            DeX Inbound QUIC
----------------------------------------------------------------------
Enabled:                              Yes
Direction:                            In
Action:                               Allow
Protocol:                             UDP
LocalPort:                            5353, 48423
"#;
        assert_eq!(parse_netsh_firewall_rules(allowed), (true, true));
    }

    #[test]
    fn ipconfig_parser_extracts_active_vpn_and_ignores_disconnected_tunnels() {
        let sample = r#"
Windows IP Configuration

Wireless LAN adapter Wi-Fi:
   Description . . . . . . . . . . . : Intel(R) Wi-Fi 6E AX211 160MHz
   IPv4 Address. . . . . . . . . . . : 192.168.1.42(Preferred)

Unknown adapter Tailscale:
   Description . . . . . . . . . . . : Tailscale Tunnel
   IPv4 Address. . . . . . . . . . . : 100.64.10.2(Preferred)

Ethernet adapter OpenVPN TAP:
   Media State . . . . . . . . . . . : Media disconnected
   Description . . . . . . . . . . . : TAP-Windows Adapter V9
"#;
        let adapters = parse_windows_ipconfig_adapters(sample);
        assert_eq!(adapters.len(), 3);
        assert_eq!(adapters[0].name, "Wi-Fi");
        assert!(!adapters[0].is_vpn_or_tunnel);
        assert_eq!(adapters[0].ipv4_addrs, vec!["192.168.1.42"]);

        assert_eq!(adapters[1].name, "Tailscale");
        assert!(adapters[1].is_up);
        assert!(adapters[1].is_vpn_or_tunnel);

        assert_eq!(adapters[2].name, "OpenVPN TAP");
        assert!(!adapters[2].is_up);
        assert!(adapters[2].is_vpn_or_tunnel);

        // evaluate_adapters should flag only the active Tailscale VPN, not disconnected TAP.
        let chk = evaluate_adapters(&adapters);
        assert_eq!(chk.severity, CheckSeverity::Warn);
        assert!(chk.details.contains("Tailscale"));
        assert!(!chk.details.contains("OpenVPN TAP"));
    }
}
