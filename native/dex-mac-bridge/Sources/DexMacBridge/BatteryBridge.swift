import Foundation
#if os(macOS)
import IOKit.ps
#endif

/// Matches `dex-win-bridge` `BatteryStatus` JSON schema identically.
public struct MacBatteryStatus: Codable, Equatable {
    public let hasBattery: Bool
    public let percentage: UInt8?
    public let isCharging: Bool
    public let acOnline: Bool
    public let batterySaver: Bool

    enum CodingKeys: String, CodingKey {
        case hasBattery = "has_battery"
        case percentage
        case isCharging = "is_charging"
        case acOnline = "ac_online"
        case batterySaver = "battery_saver"
    }
}

public enum MacBatteryBridge {
    public static func queryStatus() -> MacBatteryStatus {
        #if os(macOS)
        let lowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
        guard let snapshot = IOPSCopyPowerSourcesInfo()?.takeRetainedValue(),
              let list = IOPSCopyPowerSourcesList(snapshot)?.takeRetainedValue() as? [CFTypeRef]
        else {
            return MacBatteryStatus(
                hasBattery: false,
                percentage: nil,
                isCharging: false,
                acOnline: true,
                batterySaver: lowPower
            )
        }

        for ps in list {
            guard let desc = IOPSGetPowerSourceDescription(snapshot, ps)?.takeUnretainedValue() as? [String: Any] else {
                continue
            }
            let psType = desc[kIOPSTypeKey as String] as? String
            if psType != kIOPSInternalBatteryType as String {
                continue
            }
            let cur = desc[kIOPSCurrentCapacityKey as String] as? Int ?? 0
            let maxCap = desc[kIOPSMaxCapacityKey as String] as? Int ?? 100
            let pctVal = maxCap > 0 ? min(100, max(0, (cur * 100) / maxCap)) : 0
            let isCharging = desc[kIOPSIsChargingKey as String] as? Bool ?? false
            let powerState = desc[kIOPSPowerSourceStateKey as String] as? String
            let acOnline = (powerState == kIOPSACPowerValue as String)

            return MacBatteryStatus(
                hasBattery: true,
                percentage: UInt8(pctVal),
                isCharging: isCharging,
                acOnline: acOnline,
                batterySaver: lowPower
            )
        }

        return MacBatteryStatus(
            hasBattery: false,
            percentage: nil,
            isCharging: false,
            acOnline: true,
            batterySaver: lowPower
        )
        #else
        return MacBatteryStatus(
            hasBattery: false,
            percentage: nil,
            isCharging: false,
            acOnline: true,
            batterySaver: false
        )
        #endif
    }
}
