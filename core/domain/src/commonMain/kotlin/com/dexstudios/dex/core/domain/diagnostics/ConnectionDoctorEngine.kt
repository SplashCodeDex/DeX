package com.dexstudios.dex.core.domain.diagnostics

enum class DiagnosticPlatform {
    WINDOWS,
    MACOS,
    ANDROID,
    IOS,
}

enum class DiagnosticCheckId {
    WINDOWS_FIREWALL_RULES,
    WINDOWS_NETWORK_PROFILE,
    VPN_ROUTING,
    UDP_MULTICAST_DISCOVERY,
    MACOS_LOCAL_NETWORK_PERMISSION,
    MACOS_APPLICATION_FIREWALL,
    ANDROID_NEARBY_WIFI_PERMISSION,
    ANDROID_WIFI_CONNECTED,
    ANDROID_BATTERY_SETTINGS,
}

enum class DiagnosticSeverity {
    PASS,
    WARNING,
    FAIL,
    SKIPPED,
}

/** UI action hint wired to platform settings / deep links (Play-Store-safe standard screens only). */
enum class FixActionType {
    NONE,
    OPEN_WINDOWS_FIREWALL,
    SWITCH_NETWORK_PRIVATE,
    CHECK_VPN_SPLIT_TUNNEL,
    OPEN_MACOS_LOCAL_NETWORK,
    OPEN_MACOS_FIREWALL,
    REQUEST_NEARBY_WIFI_PERMISSION,
    OPEN_WIFI_SETTINGS,
    OPEN_ANDROID_BATTERY_SETTINGS,
    RETRY_DISCOVERY,
}

data class DiagnosticCheckResult(
    val id: DiagnosticCheckId,
    val title: String,
    val severity: DiagnosticSeverity,
    val summary: String,
    val fixSteps: List<String> = emptyList(),
    val fixAction: FixActionType = FixActionType.NONE,
    val technicalDetail: String? = null,
)

data class ConnectionDoctorReport(val platform: DiagnosticPlatform, val generatedAtMillis: Long, val checks: List<DiagnosticCheckResult>) {
    val overallSeverity: DiagnosticSeverity
        get() = when {
            checks.any { it.severity == DiagnosticSeverity.FAIL } -> DiagnosticSeverity.FAIL
            checks.any { it.severity == DiagnosticSeverity.WARNING } -> DiagnosticSeverity.WARNING
            checks.any { it.severity == DiagnosticSeverity.PASS } -> DiagnosticSeverity.PASS
            else -> DiagnosticSeverity.SKIPPED
        }

    val hasBlockingIssues: Boolean
        get() = overallSeverity == DiagnosticSeverity.FAIL

    val actionableChecks: List<DiagnosticCheckResult>
        get() = checks
            .filter { it.severity == DiagnosticSeverity.FAIL || it.severity == DiagnosticSeverity.WARNING }
            .sortedBy { if (it.severity == DiagnosticSeverity.FAIL) 0 else 1 }
}

/**
 * Raw probe readings gathered by platform adapters (`dex-win-bridge`, `dex-mac-bridge`,
 * or Android `ConnectivityManager` / `PowerManager`). Nullable fields indicate probes that
 * are not applicable or unavailable on the current platform.
 */
data class EnvironmentProbeSnapshot(
    val platform: DiagnosticPlatform,
    val firewallAllowsTcp48424: Boolean? = null,
    val firewallAllowsUdp48423: Boolean? = null,
    val isPublicNetworkProfile: Boolean? = null,
    val activeVpnInterfaces: List<String> = emptyList(),
    val udpMulticastLoopbackOk: Boolean? = null,
    val macOsLocalNetworkGranted: Boolean? = null,
    val macOsFirewallBlockingInbound: Boolean? = null,
    val androidNearbyWifiGranted: Boolean? = null,
    val androidWifiConnected: Boolean? = null,
    val androidBatteryRestricted: Boolean? = null,
)

/** Platform probe port supplying live OS network/firewall/permission observations. */
fun interface EnvironmentProbePort {
    suspend fun collectSnapshot(): EnvironmentProbeSnapshot
}

/**
 * Connection Doctor diagnostic engine (Phase 1): converts raw platform probes into
 * structured, plain-English diagnostics and step-by-step fixes for Windows, macOS, and
 * Android without relying on any Play-Store-banned APIs.
 */
class ConnectionDoctorEngine(private val probe: EnvironmentProbePort, private val nowMillis: () -> Long) {
    suspend fun runDiagnostics(): ConnectionDoctorReport = evaluate(probe.collectSnapshot())

    fun evaluate(snapshot: EnvironmentProbeSnapshot): ConnectionDoctorReport {
        val checks = mutableListOf<DiagnosticCheckResult>()

        when (snapshot.platform) {
            DiagnosticPlatform.WINDOWS -> {
                checks.add(evaluateWindowsFirewall(snapshot))
                checks.add(evaluateWindowsNetworkProfile(snapshot))
                checks.add(evaluateVpnRouting(snapshot))
                checks.add(evaluateUdpMulticast(snapshot))
            }

            DiagnosticPlatform.MACOS -> {
                checks.add(evaluateMacOsLocalNetwork(snapshot))
                checks.add(evaluateMacOsFirewall(snapshot))
                checks.add(evaluateVpnRouting(snapshot))
                checks.add(evaluateUdpMulticast(snapshot))
            }

            DiagnosticPlatform.ANDROID -> {
                checks.add(evaluateAndroidWifi(snapshot))
                checks.add(evaluateAndroidNearbyWifi(snapshot))
                checks.add(evaluateAndroidBattery(snapshot))
                checks.add(evaluateVpnRouting(snapshot))
                checks.add(evaluateUdpMulticast(snapshot))
            }

            DiagnosticPlatform.IOS -> {
                checks.add(evaluateVpnRouting(snapshot))
                checks.add(evaluateUdpMulticast(snapshot))
            }
        }

        return ConnectionDoctorReport(
            platform = snapshot.platform,
            generatedAtMillis = nowMillis(),
            checks = checks,
        )
    }

    private fun evaluateWindowsFirewall(snapshot: EnvironmentProbeSnapshot): DiagnosticCheckResult {
        val tcpOk = snapshot.firewallAllowsTcp48424
        val udpOk = snapshot.firewallAllowsUdp48423
        if (tcpOk == null && udpOk == null) {
            return DiagnosticCheckResult(
                id = DiagnosticCheckId.WINDOWS_FIREWALL_RULES,
                title = "Windows Firewall",
                severity = DiagnosticSeverity.SKIPPED,
                summary = "Could not inspect Windows Firewall rules.",
            )
        }
        if (tcpOk == true && udpOk == true) {
            return DiagnosticCheckResult(
                id = DiagnosticCheckId.WINDOWS_FIREWALL_RULES,
                title = "Windows Firewall",
                severity = DiagnosticSeverity.PASS,
                summary = "Inbound rules allow DeX on TCP 48424 and UDP 48423.",
            )
        }
        val missingPorts = buildList {
            if (tcpOk != true) add("TCP 48424 (HTTPS/WebSocket)")
            if (udpOk != true) add("UDP 48423 (QUIC fast transfer)")
        }
        val severity = if (tcpOk != true) DiagnosticSeverity.FAIL else DiagnosticSeverity.WARNING
        return DiagnosticCheckResult(
            id = DiagnosticCheckId.WINDOWS_FIREWALL_RULES,
            title = "Windows Firewall",
            severity = severity,
            summary = "Windows Firewall is blocking ${missingPorts.joinToString(" and ")}.",
            fixSteps = listOf(
                "Open Windows Defender Firewall -> Allow an app through Windows Defender Firewall.",
                "Enable DeX on Private networks (and allow inbound TCP 48424 and UDP 48423).",
                "Restart DeX and click Retry Discovery.",
            ),
            fixAction = FixActionType.OPEN_WINDOWS_FIREWALL,
            technicalDetail = "tcp48424=$tcpOk, udp48423=$udpOk",
        )
    }

    private fun evaluateWindowsNetworkProfile(snapshot: EnvironmentProbeSnapshot): DiagnosticCheckResult {
        val isPublic = snapshot.isPublicNetworkProfile
            ?: return DiagnosticCheckResult(
                id = DiagnosticCheckId.WINDOWS_NETWORK_PROFILE,
                title = "Windows Network Profile",
                severity = DiagnosticSeverity.SKIPPED,
                summary = "Network profile category could not be determined.",
            )
        return if (!isPublic) {
            DiagnosticCheckResult(
                id = DiagnosticCheckId.WINDOWS_NETWORK_PROFILE,
                title = "Windows Network Profile",
                severity = DiagnosticSeverity.PASS,
                summary = "Current network is set to Private/Domain, allowing local peer discovery.",
            )
        } else {
            DiagnosticCheckResult(
                id = DiagnosticCheckId.WINDOWS_NETWORK_PROFILE,
                title = "Windows Network Profile",
                severity = DiagnosticSeverity.WARNING,
                summary = "Your Wi-Fi or Ethernet connection is marked as a Public network, which blocks peer discovery.",
                fixSteps = listOf(
                    "Open Windows Settings -> Network & internet -> select your active Wi-Fi or Ethernet network.",
                    "Change Network profile type from Public to Private (on trusted home/office networks).",
                ),
                fixAction = FixActionType.SWITCH_NETWORK_PRIVATE,
                technicalDetail = "profile=Public",
            )
        }
    }

    private fun evaluateMacOsLocalNetwork(snapshot: EnvironmentProbeSnapshot): DiagnosticCheckResult = when (snapshot.macOsLocalNetworkGranted) {
        true -> DiagnosticCheckResult(
            id = DiagnosticCheckId.MACOS_LOCAL_NETWORK_PERMISSION,
            title = "macOS Local Network Access",
            severity = DiagnosticSeverity.PASS,
            summary = "DeX has permission to discover devices on your local network.",
        )

        false -> DiagnosticCheckResult(
            id = DiagnosticCheckId.MACOS_LOCAL_NETWORK_PERMISSION,
            title = "macOS Local Network Access",
            severity = DiagnosticSeverity.FAIL,
            summary = "macOS is blocking DeX from accessing your local network.",
            fixSteps = listOf(
                "Open System Settings -> Privacy & Security -> Local Network.",
                "Turn ON the switch next to DeX and relaunch the app.",
            ),
            fixAction = FixActionType.OPEN_MACOS_LOCAL_NETWORK,
        )

        null -> DiagnosticCheckResult(
            id = DiagnosticCheckId.MACOS_LOCAL_NETWORK_PERMISSION,
            title = "macOS Local Network Access",
            severity = DiagnosticSeverity.SKIPPED,
            summary = "Local Network permission status could not be checked.",
        )
    }

    private fun evaluateMacOsFirewall(snapshot: EnvironmentProbeSnapshot): DiagnosticCheckResult = when (snapshot.macOsFirewallBlockingInbound) {
        false -> DiagnosticCheckResult(
            id = DiagnosticCheckId.MACOS_APPLICATION_FIREWALL,
            title = "macOS Application Firewall",
            severity = DiagnosticSeverity.PASS,
            summary = "macOS Firewall permits incoming connections for DeX.",
        )

        true -> DiagnosticCheckResult(
            id = DiagnosticCheckId.MACOS_APPLICATION_FIREWALL,
            title = "macOS Application Firewall",
            severity = DiagnosticSeverity.FAIL,
            summary = "macOS Application Firewall is blocking incoming connections to DeX.",
            fixSteps = listOf(
                "Open System Settings -> Network -> Firewall -> Options.",
                "Set DeX to 'Allow incoming connections' and disable 'Block all incoming connections'.",
            ),
            fixAction = FixActionType.OPEN_MACOS_FIREWALL,
        )

        null -> DiagnosticCheckResult(
            id = DiagnosticCheckId.MACOS_APPLICATION_FIREWALL,
            title = "macOS Application Firewall",
            severity = DiagnosticSeverity.SKIPPED,
            summary = "macOS Firewall status could not be checked.",
        )
    }

    private fun evaluateAndroidWifi(snapshot: EnvironmentProbeSnapshot): DiagnosticCheckResult = when (snapshot.androidWifiConnected) {
        true -> DiagnosticCheckResult(
            id = DiagnosticCheckId.ANDROID_WIFI_CONNECTED,
            title = "Wi-Fi Connection",
            severity = DiagnosticSeverity.PASS,
            summary = "Phone is connected to Wi-Fi for fast local transfers.",
        )

        false -> DiagnosticCheckResult(
            id = DiagnosticCheckId.ANDROID_WIFI_CONNECTED,
            title = "Wi-Fi Connection",
            severity = DiagnosticSeverity.FAIL,
            summary = "Phone is not connected to Wi-Fi, so local LAN discovery is unavailable.",
            fixSteps = listOf(
                "Connect your phone to the same Wi-Fi network as your PC.",
                "If you are away from home, Pro users can transfer over DeX Cloud Relay.",
            ),
            fixAction = FixActionType.OPEN_WIFI_SETTINGS,
        )

        null -> DiagnosticCheckResult(
            id = DiagnosticCheckId.ANDROID_WIFI_CONNECTED,
            title = "Wi-Fi Connection",
            severity = DiagnosticSeverity.SKIPPED,
            summary = "Wi-Fi connectivity status unavailable.",
        )
    }

    private fun evaluateAndroidNearbyWifi(snapshot: EnvironmentProbeSnapshot): DiagnosticCheckResult = when (snapshot.androidNearbyWifiGranted) {
        true -> DiagnosticCheckResult(
            id = DiagnosticCheckId.ANDROID_NEARBY_WIFI_PERMISSION,
            title = "Nearby Wi-Fi Devices Permission",
            severity = DiagnosticSeverity.PASS,
            summary = "Nearby Wi-Fi Devices permission is granted.",
        )

        false -> DiagnosticCheckResult(
            id = DiagnosticCheckId.ANDROID_NEARBY_WIFI_PERMISSION,
            title = "Nearby Wi-Fi Devices Permission",
            severity = DiagnosticSeverity.FAIL,
            summary = "DeX needs the Nearby Wi-Fi Devices permission to discover peers on Android 13+.",
            fixSteps = listOf(
                "Tap Grant Permission to allow Nearby Wi-Fi Devices for DeX.",
                "DeX never uses this permission for GPS location tracking.",
            ),
            fixAction = FixActionType.REQUEST_NEARBY_WIFI_PERMISSION,
        )

        null -> DiagnosticCheckResult(
            id = DiagnosticCheckId.ANDROID_NEARBY_WIFI_PERMISSION,
            title = "Nearby Wi-Fi Devices Permission",
            severity = DiagnosticSeverity.SKIPPED,
            summary = "Nearby Wi-Fi Devices permission is not required on this Android version.",
        )
    }

    private fun evaluateAndroidBattery(snapshot: EnvironmentProbeSnapshot): DiagnosticCheckResult = when (snapshot.androidBatteryRestricted) {
        false -> DiagnosticCheckResult(
            id = DiagnosticCheckId.ANDROID_BATTERY_SETTINGS,
            title = "Background Battery Usage",
            severity = DiagnosticSeverity.PASS,
            summary = "Android battery settings allow DeX to stay connected in the background.",
        )

        true -> DiagnosticCheckResult(
            id = DiagnosticCheckId.ANDROID_BATTERY_SETTINGS,
            title = "Background Battery Usage",
            severity = DiagnosticSeverity.WARNING,
            summary = "Strict Android battery restrictions may pause clipboard sync, notifications, and background transfers.",
            fixSteps = listOf(
                "Open Android App Info -> App battery usage (standard Android Battery Settings).",
                "Select Unrestricted or Allow background usage for DeX.",
            ),
            fixAction = FixActionType.OPEN_ANDROID_BATTERY_SETTINGS,
        )

        null -> DiagnosticCheckResult(
            id = DiagnosticCheckId.ANDROID_BATTERY_SETTINGS,
            title = "Background Battery Usage",
            severity = DiagnosticSeverity.SKIPPED,
            summary = "Battery restriction status unavailable.",
        )
    }

    private fun evaluateVpnRouting(snapshot: EnvironmentProbeSnapshot): DiagnosticCheckResult {
        val vpns = snapshot.activeVpnInterfaces.map { it.trim() }.filter { it.isNotEmpty() }
        return if (vpns.isEmpty()) {
            DiagnosticCheckResult(
                id = DiagnosticCheckId.VPN_ROUTING,
                title = "VPN Routing",
                severity = DiagnosticSeverity.PASS,
                summary = "No active VPN tunnel detected interfering with LAN traffic.",
            )
        } else {
            DiagnosticCheckResult(
                id = DiagnosticCheckId.VPN_ROUTING,
                title = "VPN Routing",
                severity = DiagnosticSeverity.WARNING,
                summary = "Active VPN detected (${vpns.joinToString(", ")}), which can hide local LAN devices.",
                fixSteps = listOf(
                    "Enable 'Allow local network / LAN access' or split-tunneling in your VPN app.",
                    "Or pause the VPN briefly while pairing on local Wi-Fi.",
                ),
                fixAction = FixActionType.CHECK_VPN_SPLIT_TUNNEL,
                technicalDetail = "interfaces=${vpns.joinToString(",")}",
            )
        }
    }

    private fun evaluateUdpMulticast(snapshot: EnvironmentProbeSnapshot): DiagnosticCheckResult = when (snapshot.udpMulticastLoopbackOk) {
        true -> DiagnosticCheckResult(
            id = DiagnosticCheckId.UDP_MULTICAST_DISCOVERY,
            title = "Local Network Discovery (UDP Multicast)",
            severity = DiagnosticSeverity.PASS,
            summary = "UDP multicast / mDNS discovery packets are flowing normally.",
        )

        false -> DiagnosticCheckResult(
            id = DiagnosticCheckId.UDP_MULTICAST_DISCOVERY,
            title = "Local Network Discovery (UDP Multicast)",
            severity = DiagnosticSeverity.FAIL,
            summary = "UDP multicast discovery failed. Your Wi-Fi router or guest network may have AP Isolation enabled.",
            fixSteps = listOf(
                "Make sure both devices are on the main Wi-Fi network (not a Guest Wi-Fi with AP/Client Isolation).",
                "Check that your router allows mDNS / multicast traffic between wireless and wired clients.",
                "Retry Discovery or connect directly via QR code.",
            ),
            fixAction = FixActionType.RETRY_DISCOVERY,
        )

        null -> DiagnosticCheckResult(
            id = DiagnosticCheckId.UDP_MULTICAST_DISCOVERY,
            title = "Local Network Discovery (UDP Multicast)",
            severity = DiagnosticSeverity.SKIPPED,
            summary = "UDP multicast probe was not executed.",
        )
    }
}
