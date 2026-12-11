package com.dexstudios.dex.core.network

import android.os.Build
import com.dexstudios.dex.core.domain.diagnostics.DiagnosticPlatform
import com.dexstudios.dex.core.domain.diagnostics.EnvironmentProbePort
import com.dexstudios.dex.core.domain.diagnostics.EnvironmentProbeSnapshot
import com.dexstudios.dex.core.domain.queue.FileIntegrityChecker
import com.dexstudios.dex.core.domain.queue.FileIntegritySnapshot
import com.dexstudios.dex.core.protocol.Capabilities
import com.dexstudios.dex.core.protocol.FieldNames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.NetworkInterface

actual fun getPlatformDeviceName(): String = Build.MODEL ?: "Android Device"
actual fun getPlatformDeviceModel(): String = Build.MODEL ?: "Android"
actual fun getPlatformDeviceType(): String = "mobile"

actual fun localAdvertisedCapabilities(): Set<String> = Capabilities.ALL - Capabilities.PEER_PC_TO_PC

actual fun localDeviceRole(): String = FieldNames.ROLE_PHONE

actual fun localPlatformName(): String = "android"

actual fun createPlatformFileIntegrityChecker(): FileIntegrityChecker = FileIntegrityChecker { payloadRef ->
    val file = File(payloadRef)
    if (!file.exists() || !file.isFile) {
        FileIntegritySnapshot(exists = false)
    } else {
        FileIntegritySnapshot(
            exists = true,
            mtimeMillis = file.lastModified(),
            byteSize = file.length(),
        )
    }
}

actual fun createPlatformEnvironmentProbe(): EnvironmentProbePort = AndroidEnvironmentProbePort()

/**
 * Play-Store-safe Android [EnvironmentProbePort]. App-layer hooks (Wi-Fi state via
 * `ConnectivityManager`, `NEARBY_WIFI_DEVICES` runtime check, and standard `PowerManager`
 * battery-restriction check) can be attached at runtime without requesting any banned permissions.
 */
class AndroidEnvironmentProbePort(
    var wifiConnectedProvider: (() -> Boolean?)? = null,
    var nearbyWifiGrantedProvider: (() -> Boolean?)? = null,
    var batteryRestrictedProvider: (() -> Boolean?)? = null,
    var udpMulticastProbeProvider: (() -> Boolean?)? = null,
) : EnvironmentProbePort {
    override suspend fun collectSnapshot(): EnvironmentProbeSnapshot = withContext(Dispatchers.IO) {
        val vpns = runCatching {
            val found = mutableListOf<String>()
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces != null && ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val name = iface.name.orEmpty().lowercase()
                if (name.startsWith("tun") || name.startsWith("wg") || name.startsWith("ppp") || name.contains("vpn")) {
                    found.add(iface.name)
                }
            }
            found
        }.getOrDefault(emptyList())

        EnvironmentProbeSnapshot(
            platform = DiagnosticPlatform.ANDROID,
            activeVpnInterfaces = vpns,
            udpMulticastLoopbackOk = udpMulticastProbeProvider?.invoke(),
            androidWifiConnected = wifiConnectedProvider?.invoke(),
            androidNearbyWifiGranted = nearbyWifiGrantedProvider?.invoke(),
            androidBatteryRestricted = batteryRestrictedProvider?.invoke(),
        )
    }
}
