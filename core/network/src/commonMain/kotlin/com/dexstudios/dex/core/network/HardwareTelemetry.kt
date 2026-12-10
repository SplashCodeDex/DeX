package com.dexstudios.dex.core.network

import com.dexstudios.dex.core.protocol.FieldNames

/**
 * Dedicated, centralized hardware telemetry abstraction for retrieving device state
 * (extended in Phase 4 for two-way laptop & phone battery alerts).
 */
interface HardwareTelemetry {
    /** Current battery percentage (`0..100`), or `-1` when unavailable / desktop tower. */
    fun getBatteryLevel(): Int

    /** Current WiFi network: (SSID, RSSI dBm). SSID is null and RSSI -127 when not connected. */
    fun getWifiInfo(): Pair<String?, Int>

    /** Whether the battery is actively charging, or null when unknown / no battery. */
    fun isCharging(): Boolean? = null

    /** False for desktop towers with no battery (silently skipped by battery alert rules). */
    fun hasBattery(): Boolean = getBatteryLevel() in 0..100

    /** Canonical device role (`phone`, `tablet`, `laptop`, `desktop`, `watch`). */
    fun deviceRole(): String = if (getPlatformDeviceType().equals("desktop", ignoreCase = true)) {
        if (hasBattery()) FieldNames.ROLE_LAPTOP else FieldNames.ROLE_DESKTOP
    } else {
        FieldNames.ROLE_PHONE
    }

    companion object {
        const val RSSI_INVALID = -127
    }
}
