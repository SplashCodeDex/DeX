package com.dexstudios.dex.window.components

import com.dexstudios.dex.core.domain.diagnostics.ConnectionDoctorReport
import com.dexstudios.dex.core.domain.diagnostics.DiagnosticSeverity
import com.dexstudios.dex.core.domain.diagnostics.FixActionType
import com.dexstudios.dex.core.network.DiscoveryEngine
import com.dexstudios.dex.core.network.services.ConnectionDoctorService
import com.dexstudios.dex.platform.DesktopEnvironment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Aggregated diagnostic counts for Connection Doctor summary chips. */
data class DoctorReportCounts(
    val passed: Int,
    val warnings: Int,
    val failed: Int,
    val skipped: Int,
)

/**
 * Pure Kotlin controller for the interactive Connection Doctor panel/dialog (Deliverable 9).
 */
class ConnectionDoctorController(
    private val doctorService: ConnectionDoctorService,
    private val discoveryEngine: DiscoveryEngine? = null,
    private val systemFixLauncher: (FixActionType) -> Boolean = ::defaultDesktopFixLauncher,
) {
    val latestReport: StateFlow<ConnectionDoctorReport?> get() = doctorService.latestReport
    val isRunning: StateFlow<Boolean> get() = doctorService.isRunning

    private val _lastActionFeedback = MutableStateFlow<String?>(null)
    val lastActionFeedback: StateFlow<String?> = _lastActionFeedback.asStateFlow()

    suspend fun runDiagnostics(): ConnectionDoctorReport {
        _lastActionFeedback.value = null
        return doctorService.runDiagnostics()
    }

    fun summarizeCounts(report: ConnectionDoctorReport?): DoctorReportCounts {
        if (report == null) return DoctorReportCounts(0, 0, 0, 0)
        return DoctorReportCounts(
            passed = report.checks.count { it.severity == DiagnosticSeverity.PASS },
            warnings = report.checks.count { it.severity == DiagnosticSeverity.WARNING },
            failed = report.checks.count { it.severity == DiagnosticSeverity.FAIL },
            skipped = report.checks.count { it.severity == DiagnosticSeverity.SKIPPED },
        )
    }

    fun labelForFixAction(action: FixActionType): String? = when (action) {
        FixActionType.NONE -> null
        FixActionType.OPEN_WINDOWS_FIREWALL -> "Open Windows Firewall"
        FixActionType.SWITCH_NETWORK_PRIVATE -> "Open Network Settings"
        FixActionType.CHECK_VPN_SPLIT_TUNNEL -> "Retry After VPN Check"
        FixActionType.OPEN_MACOS_LOCAL_NETWORK -> "Open Local Network Settings"
        FixActionType.OPEN_MACOS_FIREWALL -> "Open macOS Firewall"
        FixActionType.RETRY_DISCOVERY -> "Retry Discovery"
        FixActionType.REQUEST_NEARBY_WIFI_PERMISSION,
        FixActionType.OPEN_WIFI_SETTINGS,
        FixActionType.OPEN_ANDROID_BATTERY_SETTINGS,
        -> null
    }

    suspend fun performFixAction(action: FixActionType): Boolean = when (action) {
        FixActionType.RETRY_DISCOVERY, FixActionType.CHECK_VPN_SPLIT_TUNNEL -> {
            runCatching {
                discoveryEngine?.stopDiscovery()
                discoveryEngine?.startDiscovery()
            }
            runDiagnostics()
            _lastActionFeedback.value = "Discovery restarted and diagnostics refreshed"
            true
        }

        FixActionType.NONE -> false

        else -> {
            val ok = runCatching { systemFixLauncher(action) }.getOrDefault(false)
            _lastActionFeedback.value = if (ok) "Opened system settings" else "Follow the numbered steps above in System Settings"
            ok
        }
    }

    companion object {
        private fun defaultDesktopFixLauncher(action: FixActionType): Boolean = runCatching {
            when (action) {
                FixActionType.OPEN_WINDOWS_FIREWALL -> if (DesktopEnvironment.isWindows) {
                    ProcessBuilder("cmd", "/c", "start", "firewall.cpl").start()
                    true
                } else {
                    false
                }

                FixActionType.SWITCH_NETWORK_PRIVATE -> if (DesktopEnvironment.isWindows) {
                    ProcessBuilder("cmd", "/c", "start", "ms-settings:network-status").start()
                    true
                } else {
                    false
                }

                FixActionType.OPEN_MACOS_LOCAL_NETWORK -> if (DesktopEnvironment.isMacOS) {
                    ProcessBuilder("open", "x-apple.systempreferences:com.apple.preference.security?Privacy_LocalNetwork").start()
                    true
                } else {
                    false
                }

                FixActionType.OPEN_MACOS_FIREWALL -> if (DesktopEnvironment.isMacOS) {
                    ProcessBuilder("open", "x-apple.systempreferences:com.apple.preference.security?Firewall").start()
                    true
                } else {
                    false
                }

                else -> false
            }
        }.getOrDefault(false)
    }
}
