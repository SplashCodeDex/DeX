package com.dexstudios.dex.proximity

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.dexstudios.dex.core.data.RotatingBleBeacon
import com.dexstudios.dex.core.data.WalkAwayProximityMode
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.entitlement.GatedFeature
import com.dexstudios.dex.core.domain.notifications.ProximityReason
import com.dexstudios.dex.core.domain.notifications.ProximityState
import com.dexstudios.dex.core.network.services.NotificationMirrorService
import com.dexstudios.dex.core.protocol.MessageTypes
import com.dexstudios.dex.core.protocol.ProtocolEnvelope
import com.dexstudios.dex.core.protocol.ProximityStatePayload
import com.dexstudios.dex.network.WebSocketClientService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import timber.log.Timber
import kotlin.time.Duration.Companion.seconds

/** One emitted proximity transition ready to serialize as `proximity-state`. */
data class ProximityTransition(val state: ProximityState, val reason: ProximityReason, val timestampMs: Long) {
    fun toPayload(): ProximityStatePayload = ProximityStatePayload(
        state = state.wireValue,
        reason = reason.wireValue,
        timestampMs = timestampMs,
    )
}

/**
 * Pure, deterministic state machine for Walk-Away Proximity (Phase 5):
 * - Verifies rotating 128-bit BLE service UUIDs via [RotatingBleBeacon.verifyServiceUuid]
 *   (byte-for-byte compatible with Windows `dex-win-bridge` & macOS `dex-mac-bridge`).
 * - Applies RSSI hysteresis (`nearRssiThreshold = -78 dBm`, `awayRssiThreshold = -86 dBm`)
 *   and beacon-loss timeout (`15s`) so walking away transitions `near -> away` cleanly.
 * - Falls back seamlessly to **On the same network (LAN)** when BLE is disabled, unpermitted,
 *   or configured in [WalkAwayProximityMode.LAN_ONLY].
 */
class ProximityStateMachine(
    private val nearRssiThresholdDbm: Int = DEFAULT_NEAR_RSSI_DBM,
    private val awayRssiThresholdDbm: Int = DEFAULT_AWAY_RSSI_DBM,
    private val awayTimeoutMs: Long = DEFAULT_AWAY_TIMEOUT_MS,
) {
    private var currentState: ProximityState = ProximityState.UNKNOWN
    private var currentReason: ProximityReason = ProximityReason.BLE
    private var lastMatchedBeaconMs: Long = 0L
    private var lastStrongBeaconMs: Long = 0L
    private var hasEverSeenBeacon: Boolean = false

    val state: ProximityState get() = currentState
    val reason: ProximityReason get() = currentReason

    /**
     * Evaluates a single BLE scan advertisement against the paired PC's shared [secret].
     * Returns a [ProximityTransition] ONLY when state changes.
     */
    fun onBleAdvertisement(secret: ByteArray, advertisedServiceUuids: Collection<String>, rssi: Int, nowMs: Long): ProximityTransition? {
        if (secret.isEmpty() || advertisedServiceUuids.isEmpty()) return null
        val epochSecs = (nowMs / 1000L).coerceAtLeast(0L)
        val matched = advertisedServiceUuids.any { uuid ->
            RotatingBleBeacon.verifyServiceUuid(secret, uuid, epochSecs)
        }
        if (!matched) return null

        hasEverSeenBeacon = true
        lastMatchedBeaconMs = nowMs

        val nextState = when {
            rssi >= nearRssiThresholdDbm -> {
                lastStrongBeaconMs = nowMs
                ProximityState.NEAR
            }

            rssi <= awayRssiThresholdDbm -> {
                if (lastStrongBeaconMs == 0L || nowMs - lastStrongBeaconMs >= awayTimeoutMs / 2) {
                    ProximityState.AWAY
                } else {
                    currentState
                }
            }

            else -> {
                // Inside hysteresis band: preserve current state (or mark NEAR if previously UNKNOWN).
                if (currentState == ProximityState.UNKNOWN) {
                    lastStrongBeaconMs = nowMs
                    ProximityState.NEAR
                } else {
                    currentState
                }
            }
        }
        return commitIfChanged(nextState, ProximityReason.BLE, nowMs)
    }

    /**
     * Periodic evaluation tick handling BLE beacon timeout and automatic LAN fallback.
     * Returns a [ProximityTransition] ONLY when state changes.
     */
    fun evaluateTick(mode: WalkAwayProximityMode, bleAvailable: Boolean, isConnectedViaLan: Boolean, isConnectedViaWan: Boolean, nowMs: Long): ProximityTransition? {
        if (mode == WalkAwayProximityMode.OFF) {
            return commitIfChanged(ProximityState.UNKNOWN, ProximityReason.LAN, nowMs)
        }

        val useBle = mode == WalkAwayProximityMode.BLE_WITH_LAN_FALLBACK && bleAvailable
        if (useBle) {
            if (hasEverSeenBeacon) {
                val elapsed = nowMs - lastMatchedBeaconMs
                if (elapsed >= awayTimeoutMs) {
                    return commitIfChanged(ProximityState.AWAY, ProximityReason.TIMEOUT, nowMs)
                }
                return null
            }
            // BLE_WITH_LAN_FALLBACK while waiting for a PC without Bluetooth hardware: fall back to LAN state.
        }

        // Automatic "On the same network (LAN)" fallback
        val lanState = when {
            isConnectedViaLan -> ProximityState.NEAR
            isConnectedViaWan -> ProximityState.AWAY
            else -> ProximityState.UNKNOWN
        }
        return commitIfChanged(lanState, ProximityReason.LAN, nowMs)
    }

    fun reset() {
        currentState = ProximityState.UNKNOWN
        currentReason = ProximityReason.BLE
        lastMatchedBeaconMs = 0L
        lastStrongBeaconMs = 0L
        hasEverSeenBeacon = false
    }

    private fun commitIfChanged(nextState: ProximityState, nextReason: ProximityReason, nowMs: Long): ProximityTransition? {
        if (nextState == currentState && nextReason == currentReason) return null
        val stateChanged = nextState != currentState
        currentState = nextState
        currentReason = nextReason
        return if (stateChanged) ProximityTransition(nextState, nextReason, nowMs) else null
    }

    companion object {
        const val DEFAULT_NEAR_RSSI_DBM = -78
        const val DEFAULT_AWAY_RSSI_DBM = -86
        const val DEFAULT_AWAY_TIMEOUT_MS = 15_000L
    }
}

/**
 * Play-Store-safe BLE Walk-Away Proximity monitor (Phase 5, Pro feature):
 * - Declares `BLUETOOTH_SCAN` with `android:usesPermissionFlags="neverForLocation"` (zero GPS).
 * - Scans for paired PC's rotating BLE beacon ([RotatingBleBeacon]) and automatically falls back
 *   to **On the same network (LAN)** when Bluetooth is off or unavailable.
 * - Sends `proximity-state` (`near` / `away` / `unknown`) over trusted WS when Pro walk-away
 *   hiding is enabled.
 */
class BleProximityMonitor(
    private val context: Context,
    private val webSocketClientService: WebSocketClientService,
    private val notificationMirrorService: NotificationMirrorService,
    private val featureGate: FeatureGate,
    private val secretProvider: () -> ByteArray? = { webSocketClientService.currentSessionSecretBytes() },
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateLock = Any()
    private val stateMachine = ProximityStateMachine()

    private val _proximityState = MutableStateFlow(ProximityState.UNKNOWN)
    val proximityState: StateFlow<ProximityState> = _proximityState.asStateFlow()

    private val _proximityReason = MutableStateFlow(ProximityReason.LAN)
    val proximityReason: StateFlow<ProximityReason> = _proximityReason.asStateFlow()

    private var tickJob: Job? = null
    private var scanner: BluetoothLeScanner? = null
    private var isScanning = false

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult?) {
            val r = result ?: return
            val secret = secretProvider() ?: return
            val uuids = r.scanRecord?.serviceUuids?.map { it.uuid.toString() }.orEmpty()
            if (uuids.isEmpty()) return
            val transition = synchronized(stateLock) {
                stateMachine.onBleAdvertisement(secret, uuids, r.rssi, nowMillis())
            }
            if (transition != null) {
                emitTransition(transition)
            }
        }
    }

    fun start() {
        if (tickJob != null) return
        tickJob = scope.launch {
            while (isActive) {
                val prefs = notificationMirrorService.prefs.value
                val proAllowed = featureGate.isAllowed(GatedFeature.WALK_AWAY_NOTIFICATION_HIDE)
                val shouldRun = proAllowed && prefs.walkAwayEnabled && prefs.walkAwayMode != WalkAwayProximityMode.OFF

                if (!shouldRun) {
                    stopBleScanIfRunning()
                    val wasAway = synchronized(stateLock) {
                        val prev = _proximityState.value
                        stateMachine.reset()
                        prev == ProximityState.AWAY
                    }
                    if (wasAway) {
                        emitTransition(ProximityTransition(ProximityState.UNKNOWN, ProximityReason.LAN, nowMillis()))
                    } else {
                        _proximityState.value = ProximityState.UNKNOWN
                    }
                } else {
                    val bleReady = canUseBleScan() && prefs.walkAwayMode != WalkAwayProximityMode.LAN_ONLY
                    if (bleReady && !isScanning) {
                        startBleScan()
                    } else if (!bleReady && isScanning) {
                        stopBleScanIfRunning()
                    }

                    val connected = webSocketClientService.isSessionTrusted
                    val viaWan = webSocketClientService.isConnectedViaWan
                    val transition = synchronized(stateLock) {
                        stateMachine.evaluateTick(
                            mode = prefs.walkAwayMode,
                            bleAvailable = bleReady && isScanning,
                            isConnectedViaLan = connected && !viaWan,
                            isConnectedViaWan = connected && viaWan,
                            nowMs = nowMillis(),
                        )
                    }
                    if (transition != null) {
                        emitTransition(transition)
                    }
                }
                delay(5.seconds)
            }
        }
    }

    fun stop() {
        tickJob?.cancel()
        tickJob = null
        stopBleScanIfRunning()
        synchronized(stateLock) { stateMachine.reset() }
        _proximityState.value = ProximityState.UNKNOWN
    }

    fun hasBleScanPermission(): Boolean = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.BLUETOOTH_SCAN,
    ) == PackageManager.PERMISSION_GRANTED

    private fun canUseBleScan(): Boolean {
        if (!hasBleScanPermission()) return false
        val mgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return false
        val adapter = mgr.adapter ?: return false
        return adapter.isEnabled && adapter.bluetoothLeScanner != null
    }

    @SuppressLint("MissingPermission")
    private fun startBleScan() {
        if (!hasBleScanPermission()) return
        runCatching {
            val mgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return
            val leScanner = mgr.adapter?.bluetoothLeScanner ?: return
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER)
                .build()
            leScanner.startScan(emptyList(), settings, scanCallback)
            scanner = leScanner
            isScanning = true
            Timber.i("BleProximityMonitor: started low-power rotating BLE beacon scan")
        }.onFailure {
            Timber.w(it, "BleProximityMonitor: BLE scan unavailable, falling back to LAN")
            isScanning = false
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopBleScanIfRunning() {
        if (!isScanning) return
        runCatching {
            if (hasBleScanPermission()) {
                scanner?.stopScan(scanCallback)
            }
        }
        scanner = null
        isScanning = false
    }

    private fun emitTransition(transition: ProximityTransition) {
        _proximityState.value = transition.state
        _proximityReason.value = transition.reason
        if (!webSocketClientService.isSessionTrusted) return
        if (!featureGate.isAllowed(GatedFeature.WALK_AWAY_NOTIFICATION_HIDE)) return
        val frame = ProtocolEnvelope.envelopeOfPayload(MessageTypes.PROXIMITY_STATE, transition.toPayload())
        webSocketClientService.sendTrustedMessage(frame)
        Timber.i("BleProximityMonitor: sent proximity-state=%s (reason=%s)", transition.state.wireValue, transition.reason.wireValue)
    }
}
