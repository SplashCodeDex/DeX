package com.dexstudios.dex.core.domain.diagnostics

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConnectionDoctorEngineTest {

    @Test
    fun `windows diagnostics flag firewall public wifi vpn and multicast with actionable fixes`() = runTest {
        val engine = ConnectionDoctorEngine(
            probe = {
                EnvironmentProbeSnapshot(
                    platform = DiagnosticPlatform.WINDOWS,
                    firewallAllowsTcp48424 = false,
                    firewallAllowsUdp48423 = false,
                    isPublicNetworkProfile = true,
                    activeVpnInterfaces = listOf("WireGuard Tunnel"),
                    udpMulticastLoopbackOk = false,
                )
            },
            nowMillis = { 123_456L },
        )

        val report = engine.runDiagnostics()

        assertEquals(DiagnosticPlatform.WINDOWS, report.platform)
        assertEquals(DiagnosticSeverity.FAIL, report.overallSeverity)
        assertTrue(report.hasBlockingIssues)
        assertEquals(4, report.actionableChecks.size)

        // Blocking FAIL checks sort before WARNING checks.
        assertEquals(DiagnosticSeverity.FAIL, report.actionableChecks[0].severity)
        assertEquals(DiagnosticSeverity.FAIL, report.actionableChecks[1].severity)

        val fw = report.checks.first { it.id == DiagnosticCheckId.WINDOWS_FIREWALL_RULES }
        assertEquals(FixActionType.OPEN_WINDOWS_FIREWALL, fw.fixAction)
        assertTrue(fw.summary.contains("48424"))
        assertTrue(fw.fixSteps.isNotEmpty())

        val profile = report.checks.first { it.id == DiagnosticCheckId.WINDOWS_NETWORK_PROFILE }
        assertEquals(DiagnosticSeverity.WARNING, profile.severity)
        assertEquals(FixActionType.SWITCH_NETWORK_PRIVATE, profile.fixAction)

        val vpn = report.checks.first { it.id == DiagnosticCheckId.VPN_ROUTING }
        assertEquals(DiagnosticSeverity.WARNING, vpn.severity)
        assertTrue(vpn.summary.contains("WireGuard Tunnel"))
    }

    @Test
    fun `macos diagnostics detect local network permission and application firewall`() = runTest {
        val engine = ConnectionDoctorEngine(
            probe = {
                EnvironmentProbeSnapshot(
                    platform = DiagnosticPlatform.MACOS,
                    macOsLocalNetworkGranted = false,
                    macOsFirewallBlockingInbound = true,
                    udpMulticastLoopbackOk = true,
                )
            },
            nowMillis = { 500L },
        )

        val report = engine.runDiagnostics()

        assertEquals(DiagnosticSeverity.FAIL, report.overallSeverity)
        val localNet = report.checks.first { it.id == DiagnosticCheckId.MACOS_LOCAL_NETWORK_PERMISSION }
        assertEquals(DiagnosticSeverity.FAIL, localNet.severity)
        assertEquals(FixActionType.OPEN_MACOS_LOCAL_NETWORK, localNet.fixAction)

        val fw = report.checks.first { it.id == DiagnosticCheckId.MACOS_APPLICATION_FIREWALL }
        assertEquals(DiagnosticSeverity.FAIL, fw.severity)
        assertEquals(FixActionType.OPEN_MACOS_FIREWALL, fw.fixAction)
    }

    @Test
    fun `android diagnostics guide users to standard battery settings and nearby wifi`() = runTest {
        val engine = ConnectionDoctorEngine(
            probe = {
                EnvironmentProbeSnapshot(
                    platform = DiagnosticPlatform.ANDROID,
                    androidWifiConnected = true,
                    androidNearbyWifiGranted = false,
                    androidBatteryRestricted = true,
                    udpMulticastLoopbackOk = true,
                )
            },
            nowMillis = { 900L },
        )

        val report = engine.runDiagnostics()

        assertTrue(report.hasBlockingIssues)
        val nearby = report.checks.first { it.id == DiagnosticCheckId.ANDROID_NEARBY_WIFI_PERMISSION }
        assertEquals(DiagnosticSeverity.FAIL, nearby.severity)
        assertEquals(FixActionType.REQUEST_NEARBY_WIFI_PERMISSION, nearby.fixAction)

        val battery = report.checks.first { it.id == DiagnosticCheckId.ANDROID_BATTERY_SETTINGS }
        assertEquals(DiagnosticSeverity.WARNING, battery.severity)
        assertEquals(FixActionType.OPEN_ANDROID_BATTERY_SETTINGS, battery.fixAction)
        assertTrue(battery.fixSteps.any { it.contains("Battery Settings", ignoreCase = true) })
    }

    @Test
    fun `healthy environment reports overall pass with zero actionable checks`() = runTest {
        val engine = ConnectionDoctorEngine(
            probe = {
                EnvironmentProbeSnapshot(
                    platform = DiagnosticPlatform.WINDOWS,
                    firewallAllowsTcp48424 = true,
                    firewallAllowsUdp48423 = true,
                    isPublicNetworkProfile = false,
                    activeVpnInterfaces = emptyList(),
                    udpMulticastLoopbackOk = true,
                )
            },
            nowMillis = { 1_000L },
        )

        val report = engine.runDiagnostics()
        assertEquals(DiagnosticSeverity.PASS, report.overallSeverity)
        assertFalse(report.hasBlockingIssues)
        assertTrue(report.actionableChecks.isEmpty())
    }
}
