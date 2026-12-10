package com.dexstudios.dex.core.network

import com.dexstudios.dex.core.data.NativeBridgeBindings
import com.dexstudios.dex.core.protocol.FieldNames

/**
 * Desktop hardware telemetry backed by [NativeBridgeBindings.queryHostBattery]
 * (Windows `GetSystemPowerStatus`, macOS `IOKit.ps`, or Linux `/sys/class/power_supply`).
 *
 * Correctly identifies desktop towers (`hasBattery = false`) so phone alerts are never fired
 * for battery-less desktops.
 */
class JvmHardwareTelemetry : HardwareTelemetry {
    override fun getBatteryLevel(): Int {
        val snap = NativeBridgeBindings.queryHostBattery()
        if (!snap.hasBattery) return -1
        return snap.percentage?.takeIf { it in 0..100 } ?: -1
    }

    override fun getWifiInfo(): Pair<String?, Int> = null to HardwareTelemetry.RSSI_INVALID

    override fun isCharging(): Boolean? {
        val snap = NativeBridgeBindings.queryHostBattery()
        return if (snap.hasBattery) snap.isCharging else null
    }

    override fun hasBattery(): Boolean = NativeBridgeBindings.queryHostBattery().hasBattery

    override fun deviceRole(): String = if (hasBattery()) FieldNames.ROLE_LAPTOP else FieldNames.ROLE_DESKTOP
}
