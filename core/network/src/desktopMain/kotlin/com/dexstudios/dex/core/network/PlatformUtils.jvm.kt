package com.dexstudios.dex.core.network

import com.dexstudios.dex.core.data.NativeBridgeBindings
import com.dexstudios.dex.core.domain.diagnostics.DiagnosticPlatform
import com.dexstudios.dex.core.domain.diagnostics.EnvironmentProbePort
import com.dexstudios.dex.core.domain.diagnostics.EnvironmentProbeSnapshot
import com.dexstudios.dex.core.domain.queue.FileIntegrityChecker
import com.dexstudios.dex.core.domain.queue.FileIntegritySnapshot
import com.dexstudios.dex.core.protocol.Capabilities
import com.dexstudios.dex.core.protocol.FieldNames
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface

actual fun getPlatformDeviceName(): String = runCatching { InetAddress.getLocalHost().hostName }.getOrNull() ?: "Desktop PC"
actual fun getPlatformDeviceModel(): String = System.getProperty("os.name") ?: "Desktop PC"
actual fun getPlatformDeviceType(): String = "desktop"

actual fun localAdvertisedCapabilities(): Set<String> = Capabilities.ALL

actual fun localDeviceRole(): String = if (NativeBridgeBindings.queryHostBattery().hasBattery) {
    FieldNames.ROLE_LAPTOP
} else {
    FieldNames.ROLE_DESKTOP
}

actual fun localPlatformName(): String {
    val os = System.getProperty("os.name", "").lowercase()
    return when {
        os.contains("win") -> "windows"
        os.contains("mac") || os.contains("darwin") -> "macos"
        else -> "linux"
    }
}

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

actual fun createPlatformEnvironmentProbe(): EnvironmentProbePort = DesktopEnvironmentProbePort()

/**
 * Desktop [EnvironmentProbePort] backed by `dex-win-bridge` / `dex-mac-bridge` when available,
 * with clean pure-JVM VPN interface and UDP multicast loopback probes as fallback.
 */
class DesktopEnvironmentProbePort(
    private val osNameProvider: () -> String = { System.getProperty("os.name", "") },
    private val nativeReportProvider: () -> com.dexstudios.dex.core.data.NativeDoctorReportDto? = {
        NativeBridgeBindings.runHostConnectionDoctor()
    },
    private val vpnDetector: () -> List<String> = ::detectJvmVpnInterfaces,
    private val udpLoopbackProbe: () -> Boolean = ::probeJvmUdpLoopback,
) : EnvironmentProbePort {

    override suspend fun collectSnapshot(): EnvironmentProbeSnapshot {
        val os = osNameProvider().lowercase()
        val platform = when {
            os.contains("mac") || os.contains("darwin") -> DiagnosticPlatform.MACOS
            else -> DiagnosticPlatform.WINDOWS
        }

        val nativeReport = runCatching { nativeReportProvider() }.getOrNull()
        val nativeChecks = nativeReport?.checks.orEmpty().associateBy { it.id.lowercase() }

        var tcp48424Ok: Boolean? = null
        var udp48423Ok: Boolean? = null
        var isPublicProfile: Boolean? = null
        var macLocalNetGranted: Boolean? = null
        var macFirewallBlocking: Boolean? = null
        var udpMulticastOk: Boolean? = null
        val vpnList = LinkedHashSet<String>()

        // Map native Windows / macOS bridge checks when present
        nativeChecks["firewall_rules"]?.let { chk ->
            when (chk.severity.lowercase()) {
                "pass" -> {
                    tcp48424Ok = true
                    udp48423Ok = true
                }

                "warn" -> {
                    tcp48424Ok = true
                    udp48423Ok = false
                }

                else -> {
                    tcp48424Ok = false
                    udp48423Ok = false
                }
            }
        }
        nativeChecks["network_profile"]?.let { chk ->
            isPublicProfile = chk.severity.lowercase() != "pass"
        }
        nativeChecks["macos_local_network"]?.let { chk ->
            macLocalNetGranted = chk.severity.lowercase() == "pass"
        }
        nativeChecks["macos_firewall"]?.let { chk ->
            macFirewallBlocking = chk.severity.lowercase() == "fail"
        }
        nativeChecks["udp_multicast"]?.let { chk ->
            udpMulticastOk = chk.severity.lowercase() == "pass"
        }
        nativeChecks["vpn_adapters"]?.let { chk ->
            if (chk.severity.lowercase() != "pass" && chk.details.isNotBlank()) {
                vpnList.add(chk.details)
            }
        }

        if (vpnList.isEmpty()) {
            vpnList.addAll(runCatching { vpnDetector() }.getOrDefault(emptyList()))
        }
        if (udpMulticastOk == null) {
            udpMulticastOk = runCatching { udpLoopbackProbe() }.getOrDefault(false)
        }

        return EnvironmentProbeSnapshot(
            platform = platform,
            firewallAllowsTcp48424 = tcp48424Ok,
            firewallAllowsUdp48423 = udp48423Ok,
            isPublicNetworkProfile = isPublicProfile,
            activeVpnInterfaces = vpnList.toList(),
            udpMulticastLoopbackOk = udpMulticastOk,
            macOsLocalNetworkGranted = macLocalNetGranted,
            macOsFirewallBlockingInbound = macFirewallBlocking,
        )
    }

    companion object {
        private val VPN_KEYWORDS = listOf(
            "wireguard",
            "wintun",
            "openvpn",
            "tap-windows",
            "tailscale",
            "zerotier",
            "nordlynx",
            "mullvad",
            "protonvpn",
            "anyconnect",
            "globalprotect",
            "warp",
            "utun",
            "wg0",
            "tun0",
        )

        fun detectJvmVpnInterfaces(): List<String> = runCatching {
            val found = mutableListOf<String>()
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val combined = "${iface.name.orEmpty()} ${iface.displayName.orEmpty()}".lowercase()
                if (VPN_KEYWORDS.any { combined.contains(it) }) {
                    found.add(iface.name.ifBlank { iface.displayName ?: "vpn" })
                }
            }
            found
        }.getOrDefault(emptyList())

        fun probeJvmUdpLoopback(): Boolean = runCatching {
            DatagramSocket(0, InetAddress.getLoopbackAddress()).use { receiver ->
                receiver.soTimeout = 500
                val payload = "dex-doctor-ping".toByteArray(Charsets.UTF_8)
                DatagramSocket().use { sender ->
                    sender.send(DatagramPacket(payload, payload.size, InetAddress.getLoopbackAddress(), receiver.localPort))
                }
                val recvBuf = ByteArray(64)
                val packet = DatagramPacket(recvBuf, recvBuf.size)
                receiver.receive(packet)
                String(packet.data, 0, packet.length, Charsets.UTF_8) == "dex-doctor-ping"
            }
        }.getOrDefault(false)
    }
}
