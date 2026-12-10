package com.dexstudios.dex.network

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.os.BatteryManager
import com.dexstudios.dex.core.network.HardwareTelemetry
import com.dexstudios.dex.core.protocol.FieldNames

/**
 * Android implementation of shared [HardwareTelemetry] reporting battery level,
 * active charging state, phone/tablet role, and Wi-Fi SSID/RSSI for Phase 4 two-way
 * battery alerts and live device telemetry.
 */
class AndroidHardwareTelemetry(private val context: Context) : HardwareTelemetry {

    override fun getBatteryLevel(): Int {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val cap = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        if (cap in 0..100) return cap

        val intent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull() ?: return -1
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        return if (level >= 0 && scale > 0) ((level * 100) / scale).coerceIn(0, 100) else -1
    }

    override fun isCharging(): Boolean {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        if (bm != null && bm.isCharging) return true

        val intent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull() ?: return false
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        return status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
    }

    override fun hasBattery(): Boolean = true

    override fun deviceRole(): String = if (context.resources.configuration.smallestScreenWidthDp >= 600) {
        FieldNames.ROLE_TABLET
    } else {
        FieldNames.ROLE_PHONE
    }

    override fun getWifiInfo(): Pair<String?, Int> {
        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: return null to HardwareTelemetry.RSSI_INVALID

        @Suppress("DEPRECATION")
        val info = wifiManager.connectionInfo ?: return null to HardwareTelemetry.RSSI_INVALID
        val ssid = info.ssid?.trim()?.trim('"')?.takeIf { it.isNotBlank() && it != "<unknown ssid>" }
        return ssid to info.rssi
    }
}
