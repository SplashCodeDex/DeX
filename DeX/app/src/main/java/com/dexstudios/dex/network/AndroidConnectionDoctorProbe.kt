package com.dexstudios.dex.network

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.dexstudios.dex.core.network.AndroidEnvironmentProbePort
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.MulticastSocket

/**
 * Play-Store-safe Android Connection Doctor probe attachment & settings intent builders.
 *
 * CRITICAL PLAY STORE COMPLIANCE:
 * - Battery guidance opens ONLY the standard Android settings list
 *   ([Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS]) or App Info
 *   ([Settings.ACTION_APPLICATION_DETAILS_SETTINGS]) — NEVER
 *   `Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`!
 */
object AndroidConnectionDoctorProbe {

    fun attachTo(context: Context, probePort: AndroidEnvironmentProbePort) {
        val appContext = context.applicationContext
        probePort.wifiConnectedProvider = { isWifiConnected(appContext) }
        probePort.nearbyWifiGrantedProvider = { isNearbyWifiGranted(appContext) }
        probePort.batteryRestrictedProvider = { isBatteryRestricted(appContext) }
        probePort.udpMulticastProbeProvider = { probeUdpMulticastLoopback() }
    }

    fun isWifiConnected(context: Context): Boolean = runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }.getOrDefault(false)

    fun isNearbyWifiGranted(context: Context): Boolean = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.NEARBY_WIFI_DEVICES,
    ) == PackageManager.PERMISSION_GRANTED

    /** Read-only check for background battery restriction (requires zero manifest permissions). */
    fun isBatteryRestricted(context: Context): Boolean = runCatching {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        if (am != null && am.isBackgroundRestricted) return true
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (pm != null) !pm.isIgnoringBatteryOptimizations(context.packageName) else false
    }.getOrDefault(false)

    /** Lightweight local UDP multicast loopback probe on DeX's multicast group. */
    fun probeUdpMulticastLoopback(): Boolean = runCatching {
        val group = InetAddress.getByName(NetConfig.MULTICAST_GROUP)
        MulticastSocket(0).use { socket ->
            socket.soTimeout = 400
            @Suppress("DEPRECATION")
            socket.joinGroup(group)
            val payload = "dex-doctor-ping".encodeToByteArray()
            val packet = DatagramPacket(payload, payload.size, group, socket.localPort)
            socket.send(packet)
            @Suppress("DEPRECATION")
            socket.leaveGroup(group)
        }
        true
    }.getOrDefault(false)

    internal const val STANDARD_BATTERY_SETTINGS_ACTION = Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS

    /**
     * Play-Store-safe standard Android Battery Settings list intent.
     * NEVER uses `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`.
     */
    fun buildStandardBatterySettingsIntent(): Intent = Intent(STANDARD_BATTERY_SETTINGS_ACTION).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun buildAppInfoSettingsIntent(context: Context): Intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.fromParts("package", context.packageName, null)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun buildWifiSettingsIntent(): Intent = Intent(Settings.ACTION_WIFI_SETTINGS).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
