//! Laptop battery telemetry via Windows `GetSystemPowerStatus` (and Linux `/sys/class/power_supply`
//! fallback for portable tests). Correctly identifies desktop towers (`has_battery = false`) so
//! phone alerts are skipped when a PC has no battery.

use serde::{Deserialize, Serialize};

/// Normalized host battery status matching DeX's extended `telemetry` payload.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct BatteryStatus {
    pub has_battery: bool,
    pub percentage: Option<u8>,
    pub is_charging: bool,
    pub ac_online: bool,
    pub battery_saver: bool,
}

impl Default for BatteryStatus {
    fn default() -> Self {
        Self {
            has_battery: false,
            percentage: None,
            is_charging: false,
            ac_online: true,
            battery_saver: false,
        }
    }
}

/// Pure decoder for Win32 `SYSTEM_POWER_STATUS` fields (unit-testable on every OS).
pub fn parse_system_power_status(
    ac_line_status: u8,
    battery_flag: u8,
    battery_life_percent: u8,
    system_status_flag: u8,
) -> BatteryStatus {
    const BATTERY_FLAG_CHARGING: u8 = 0x08;
    const BATTERY_FLAG_NO_BATTERY: u8 = 0x80;
    const BATTERY_FLAG_UNKNOWN: u8 = 0xFF;

    let has_battery =
        (battery_flag & BATTERY_FLAG_NO_BATTERY) == 0 && battery_flag != BATTERY_FLAG_UNKNOWN;
    let ac_online = ac_line_status == 1;
    let percentage = if has_battery && battery_life_percent <= 100 {
        Some(battery_life_percent)
    } else {
        None
    };
    let is_charging = has_battery
        && ((battery_flag & BATTERY_FLAG_CHARGING) != 0
            || (ac_online && percentage.is_some_and(|p| p < 100)));
    let battery_saver = (system_status_flag & 0x01) != 0;

    BatteryStatus {
        has_battery,
        percentage,
        is_charging,
        ac_online,
        battery_saver,
    }
}

/// Queries live system battery status from Windows `GetSystemPowerStatus`.
#[cfg(target_os = "windows")]
pub fn query_battery_status() -> BatteryStatus {
    use windows::Win32::System::Power::{GetSystemPowerStatus, SYSTEM_POWER_STATUS};

    let mut status = SYSTEM_POWER_STATUS::default();
    // SAFETY: `status` is a valid mutable POD struct passed to Win32 `GetSystemPowerStatus`.
    if unsafe { GetSystemPowerStatus(&mut status) }.is_ok() {
        parse_system_power_status(
            status.ACLineStatus,
            status.BatteryFlag,
            status.BatteryLifePercent,
            status.SystemStatusFlag,
        )
    } else {
        BatteryStatus::default()
    }
}

/// Non-Windows fallback reading `/sys/class/power_supply` when available, otherwise desktop AC.
#[cfg(not(target_os = "windows"))]
pub fn query_battery_status() -> BatteryStatus {
    let Ok(entries) = std::fs::read_dir("/sys/class/power_supply") else {
        return BatteryStatus::default();
    };
    for entry in entries.flatten() {
        let p = entry.path();
        let kind = std::fs::read_to_string(p.join("type")).unwrap_or_default();
        if kind.trim().eq_ignore_ascii_case("Battery") {
            let cap = std::fs::read_to_string(p.join("capacity"))
                .ok()
                .and_then(|s| s.trim().parse::<u8>().ok())
                .filter(|&v| v <= 100);
            let st = std::fs::read_to_string(p.join("status")).unwrap_or_default();
            let st_trim = st.trim();
            let is_charging = st_trim.eq_ignore_ascii_case("Charging");
            let ac_online = is_charging || st_trim.eq_ignore_ascii_case("Full");
            return BatteryStatus {
                has_battery: true,
                percentage: cap,
                is_charging,
                ac_online,
                battery_saver: false,
            };
        }
    }
    BatteryStatus::default()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn decodes_desktop_tower_charging_discharging_and_saver() {
        // Desktop tower without battery (`BatteryFlag = 128`, `LifePercent = 255`)
        let desktop = parse_system_power_status(1, 128, 255, 0);
        assert!(!desktop.has_battery);
        assert_eq!(desktop.percentage, None);
        assert!(!desktop.is_charging);
        assert!(desktop.ac_online);

        // Laptop discharging at 18% with battery saver enabled
        let low = parse_system_power_status(0, 2, 18, 1);
        assert!(low.has_battery);
        assert_eq!(low.percentage, Some(18));
        assert!(!low.is_charging);
        assert!(!low.ac_online);
        assert!(low.battery_saver);

        // Laptop plugged in & charging at 64%
        let charging = parse_system_power_status(1, 9, 64, 0);
        assert!(charging.has_battery);
        assert_eq!(charging.percentage, Some(64));
        assert!(charging.is_charging);
        assert!(charging.ac_online);

        // Laptop full at 100% on AC without active charging flag
        let full = parse_system_power_status(1, 1, 100, 0);
        assert!(full.has_battery);
        assert_eq!(full.percentage, Some(100));
        assert!(!full.is_charging);
        assert!(full.ac_online);
    }
}
