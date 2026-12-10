package com.dexstudios.dex.core.network.services

import com.dexstudios.dex.core.domain.diagnostics.ConnectionDoctorEngine
import com.dexstudios.dex.core.domain.diagnostics.ConnectionDoctorReport
import com.dexstudios.dex.core.domain.diagnostics.EnvironmentProbePort
import com.dexstudios.dex.core.network.HashUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Connection Doctor service (Phase 1): runs platform-appropriate, Play-Store-safe
 * network/firewall/permission probes via [EnvironmentProbePort] and exposes structured
 * [ConnectionDoctorReport] snapshots for desktop & Android UI.
 */
class ConnectionDoctorService(probe: EnvironmentProbePort, nowMillis: () -> Long = { HashUtils.currentTimeMillis() }) {
    val engine: ConnectionDoctorEngine = ConnectionDoctorEngine(
        probe = probe,
        nowMillis = nowMillis,
    )

    private val _latestReport = MutableStateFlow<ConnectionDoctorReport?>(null)
    val latestReport: StateFlow<ConnectionDoctorReport?> = _latestReport.asStateFlow()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    suspend fun runDiagnostics(): ConnectionDoctorReport {
        _isRunning.value = true
        return try {
            val report = engine.runDiagnostics()
            _latestReport.value = report
            report
        } finally {
            _isRunning.value = false
        }
    }
}
