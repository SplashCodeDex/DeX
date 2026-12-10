package com.dexstudios.dex.platform

import co.touchlab.kermit.Logger
import com.dexstudios.dex.auth.AuthState
import com.dexstudios.dex.core.data.NativeBridgeBindings
import com.dexstudios.dex.core.data.RotatingBleBeacon
import com.dexstudios.dex.core.data.WalkAwayProximityMode
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.entitlement.GatedFeature
import com.dexstudios.dex.core.network.DeviceConfig
import com.dexstudios.dex.core.network.server.WebSocketConnectionManager
import com.dexstudios.dex.core.network.services.BatteryMonitorService
import com.dexstudios.dex.core.network.services.MediaContinuityService
import com.dexstudios.dex.core.network.services.NotificationMirrorService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Coordinates background desktop continuity loops with deterministic startup & teardown:
 * 1. Laptop battery telemetry reporting via [BatteryMonitorService] (desktop towers without
 *    a battery are automatically skipped).
 * 2. Pro rotating BLE proximity beacon via [RotatingBleBeacon] + [NativeBridgeBindings]
 *    when walk-away notification hiding is enabled in [NotificationMirrorService.prefs].
 * 3. Lightweight PC Now Playing media state publishing via [MediaContinuityService] while
 *    trusted peers are connected.
 */
class DesktopContinuityCoordinator(
    private val scope: CoroutineScope,
    private val deviceConfig: DeviceConfig,
    private val featureGate: FeatureGate,
    private val batteryMonitorService: BatteryMonitorService,
    private val notificationMirrorService: NotificationMirrorService,
    private val mediaContinuityService: MediaContinuityService,
    private val startBleBeaconFn: (ByteArray, Long, Long) -> String? = { secret, epoch, win ->
        NativeBridgeBindings.startBleBeacon(secret, epoch, win)
    },
    private val stopBleBeaconFn: () -> Boolean = { NativeBridgeBindings.stopBleBeacon() },
    private val nowSeconds: () -> Long = { System.currentTimeMillis() / 1000L },
    private val batteryIntervalMs: Long = BATTERY_REPORT_INTERVAL_MS,
    private val mediaPollIntervalMs: Long = MEDIA_POLL_INTERVAL_MS,
) {
    private var batteryJob: Job? = null
    private var blePolicyJob: Job? = null
    private var bleRotateJob: Job? = null
    private var mediaPollJob: Job? = null

    private val _activeBleBeaconUuid = MutableStateFlow<String?>(null)
    val activeBleBeaconUuid: StateFlow<String?> = _activeBleBeaconUuid.asStateFlow()

    @Volatile
    private var started = false

    fun start() {
        if (started) return
        started = true
        startBatteryTelemetryLoop()
        startBleBeaconPolicyObserver()
        startDesktopMediaPollLoop()
    }

    fun stop() {
        started = false
        batteryJob?.cancel()
        batteryJob = null
        blePolicyJob?.cancel()
        blePolicyJob = null
        bleRotateJob?.cancel()
        bleRotateJob = null
        mediaPollJob?.cancel()
        mediaPollJob = null
        stopBeaconInternal()
    }

    /** Evaluates current entitlement + walk-away prefs and starts/updates or stops the rotating BLE beacon. */
    fun refreshBleBeaconNow(): String? {
        val prefs = notificationMirrorService.prefs.value
        val shouldAdvertise = featureGate.isAllowed(GatedFeature.WALK_AWAY_NOTIFICATION_HIDE) &&
            prefs.walkAwayEnabled &&
            prefs.walkAwayMode == WalkAwayProximityMode.BLE_WITH_LAN_FALLBACK

        if (!shouldAdvertise) {
            stopBeaconInternal()
            return null
        }

        val secret = deriveBeaconSecret() ?: run {
            stopBeaconInternal()
            return null
        }
        val uuid = runCatching {
            startBleBeaconFn(secret, nowSeconds(), RotatingBleBeacon.DEFAULT_ROTATION_WINDOW_SECS)
        }.getOrNull()
        _activeBleBeaconUuid.value = uuid
        if (uuid != null) {
            Logger.i("[DesktopContinuity] Rotating BLE proximity beacon active: $uuid")
        }
        return uuid
    }

    private fun startBatteryTelemetryLoop() {
        batteryJob?.cancel()
        batteryJob = scope.launch {
            while (isActive) {
                runCatching {
                    if (WebSocketConnectionManager.trustedFingerprints().isNotEmpty()) {
                        batteryMonitorService.pushLocalTelemetry()
                    }
                }.onFailure {
                    Logger.w("[DesktopContinuity] Battery telemetry push failed: ${it.message}")
                }
                delay(batteryIntervalMs)
            }
        }
    }

    private fun startBleBeaconPolicyObserver() {
        blePolicyJob?.cancel()
        blePolicyJob = scope.launch {
            combine(
                featureGate.entitlementFlow,
                notificationMirrorService.prefs,
                AuthState.pairedTokens,
            ) { _, _, _ -> Unit }.collect {
                val activeUuid = refreshBleBeaconNow()
                if (activeUuid != null) {
                    ensureBleRotationLoop()
                } else {
                    bleRotateJob?.cancel()
                    bleRotateJob = null
                }
            }
        }
    }

    private fun ensureBleRotationLoop() {
        if (bleRotateJob?.isActive == true) return
        bleRotateJob = scope.launch {
            val rotationDelayMs = (RotatingBleBeacon.DEFAULT_ROTATION_WINDOW_SECS * 1000L).coerceAtLeast(10_000L)
            while (isActive) {
                delay(rotationDelayMs)
                if (refreshBleBeaconNow() == null) break
            }
        }
    }

    private fun startDesktopMediaPollLoop() {
        mediaPollJob?.cancel()
        mediaPollJob = scope.launch {
            var lastPublishedSignature: String? = null
            while (isActive) {
                if (WebSocketConnectionManager.trustedFingerprints().isNotEmpty()) {
                    runCatching {
                        val current = mediaContinuityService.localStateProvider?.invoke()
                            ?: NativeBridgeBindings.getDesktopMediaState()?.let { snap ->
                                val sig = "${snap.sessionId}|${snap.title}|${snap.artist}|${snap.status}|${snap.positionMs / 5000L}|${snap.volumePct}"
                                if (sig != lastPublishedSignature) {
                                    lastPublishedSignature = sig
                                    mediaContinuityService.pollAndPublishLocalMediaState()
                                }
                                null
                            }
                        if (current != null) {
                            val sig = "${current.sessionId}|${current.title}|${current.playbackState}|${current.positionMs / 5000L}"
                            if (sig != lastPublishedSignature) {
                                lastPublishedSignature = sig
                                mediaContinuityService.publishLocalMediaState(current)
                            }
                        }
                    }
                }
                delay(mediaPollIntervalMs)
            }
        }
    }

    private fun deriveBeaconSecret(): ByteArray? {
        val pairedToken = AuthState.pairedTokens.value.values.firstOrNull { it.isNotBlank() }
        if (!pairedToken.isNullOrBlank()) return pairedToken.encodeToByteArray()
        val googleSub = deviceConfig.googleSub.takeIf { it.isNotBlank() }
        if (googleSub != null) return googleSub.encodeToByteArray()
        val fp = deviceConfig.fingerprint.takeIf { it.isNotBlank() } ?: return null
        return fp.encodeToByteArray()
    }

    private fun stopBeaconInternal() {
        if (_activeBleBeaconUuid.value != null) {
            runCatching { stopBleBeaconFn() }
            _activeBleBeaconUuid.value = null
        }
    }

    companion object {
        const val BATTERY_REPORT_INTERVAL_MS = 60_000L
        const val MEDIA_POLL_INTERVAL_MS = 5_000L
    }
}
