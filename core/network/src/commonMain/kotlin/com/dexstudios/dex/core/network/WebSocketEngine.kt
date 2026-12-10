package com.dexstudios.dex.core.network

import com.dexstudios.dex.auth.AuthState
import com.dexstudios.dex.core.domain.capability.CapabilityRegistry
import com.dexstudios.dex.core.network.services.BatteryMonitorService
import com.dexstudios.dex.core.network.services.MediaContinuityService
import com.dexstudios.dex.core.network.services.MultiDeviceDecision
import com.dexstudios.dex.core.network.services.MultiDevicePolicy
import com.dexstudios.dex.core.network.services.NotificationMirrorService
import com.dexstudios.dex.core.network.services.OfflineQueueCoordinator
import com.dexstudios.dex.core.network.services.PeerDeviceRole
import com.dexstudios.dex.core.protocol.Capabilities
import com.dexstudios.dex.core.protocol.FieldNames
import com.dexstudios.dex.core.protocol.HelloCapsPayload
import com.dexstudios.dex.core.protocol.MessageTypes
import com.dexstudios.dex.core.protocol.ProtocolEnvelope
import com.dexstudios.dex.core.protocol.TelemetryPayload
import io.ktor.client.*
import io.ktor.client.engine.cio.*
import io.ktor.client.plugins.websocket.*
import io.ktor.client.request.*
import io.ktor.websocket.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.serialization.json.put
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Builds the JSON telemetry payload for the peer.
 * Returns null when there is nothing to report (no battery, no wifi).
 */
internal fun buildTelemetryPayload(battery: Int, ssid: String?, rssi: Int): String? {
    if ((battery < 0 && ssid == null && rssi == HardwareTelemetry.RSSI_INVALID)) return null
    return ProtocolEnvelope.envelopeOf(MessageTypes.TELEMETRY) {
        if (battery >= 0) put(FieldNames.BATTERY, battery)
        if (ssid != null) put(FieldNames.WIFI_SSID, ssid)
        if (rssi != HardwareTelemetry.RSSI_INVALID) put(FieldNames.WIFI_RSSI, rssi)
    }
}

/**
 * Builds the extended Phase 4 two-way `telemetry` payload carrying `isCharging`, `hasBattery`,
 * `deviceRole`, and user thresholds when available. Returns null for desktop towers with no
 * battery and no Wi-Fi metadata.
 */
internal fun buildExtendedTelemetryPayload(hardwareTelemetry: HardwareTelemetry, batteryMonitorService: BatteryMonitorService? = null): String? {
    batteryMonitorService?.buildLocalTelemetryPayload()?.let { payload ->
        return ProtocolEnvelope.envelopeOfPayload(MessageTypes.TELEMETRY, payload)
    }
    val hasBat = hardwareTelemetry.hasBattery()
    val level = hardwareTelemetry.getBatteryLevel().takeIf { hasBat && it in 0..100 }
    val charging = if (hasBat) hardwareTelemetry.isCharging() else false
    val (ssid, rssi) = hardwareTelemetry.getWifiInfo()
    val effectiveRssi = rssi.takeIf { it != HardwareTelemetry.RSSI_INVALID }
    if (!hasBat && ssid == null && effectiveRssi == null) return null
    return ProtocolEnvelope.envelopeOfPayload(
        MessageTypes.TELEMETRY,
        TelemetryPayload(
            battery = level,
            isCharging = charging,
            hasBattery = hasBat,
            deviceRole = hardwareTelemetry.deviceRole(),
            wifiSsid = ssid,
            wifiRssi = effectiveRssi,
        ),
    )
}

class WebSocketEngine(
    private val client: HttpClient,
    private val deviceConfig: DeviceConfig,
    private val discoveryEngine: DiscoveryEngine,
    private val messageHandler: MessageHandler,
    private val hardwareTelemetry: HardwareTelemetry,
    private val mirrorEngine: IMirrorEngine,
    private val capabilityRegistry: CapabilityRegistry? = null,
    private val offlineQueueCoordinator: OfflineQueueCoordinator? = null,
    private val batteryMonitorService: BatteryMonitorService? = null,
    private val mediaContinuityService: MediaContinuityService? = null,
    private val notificationMirrorService: NotificationMirrorService? = null,
    private val multiDevicePolicy: MultiDevicePolicy? = null,
) {
    private var activeSession: DefaultClientWebSocketSession? = null
    private var _connectedFingerprint: String? = null
    private var _connectedAlias: String? = null

    @Volatile
    private var _isSessionTrusted: Boolean = false
    private val helloCapsSentForSession = AtomicBoolean(false)

    /** Fingerprint of the peer the socket is currently connected to. */
    val connectedFingerprint: String? get() = _connectedFingerprint

    /** Alias of the peer the socket is currently connected to. */
    val connectedAlias: String? get() = _connectedAlias

    /**
     * True ONLY when the active client WebSocket session has proven trust (paired token,
     * matching same-account credential, PIN pairing `pair-accepted`, or server HMAC-verified
     * `trust-check`). Cleared on disconnect, stop, and unpair/distrust.
     */
    val isSessionTrusted: Boolean get() = _isSessionTrusted

    /** The peer address the current socket is connected to (LAN IP or public address). */
    @Volatile
    var connectedIp: String? = null

    /** The peer port the current socket is connected to. */
    @Volatile
    var connectedPort: Int = DeXPorts.HTTPS

    @Volatile
    private var connectedViaWan = false

    private var serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @Volatile
    var isRunning = false

    /** Reconnect to a known PC without waiting for a new discovery event. */
    fun ensureConnected() {
        if (!isRunning || activeSession != null) return
        serviceScope.launch {
            PcMemory.ip()?.let { discoveryEngine.sendManualDiscovery(it) }
            findTargetPc(discoveryEngine.devices.value.values)?.let { connectToPC(it) }
        }
    }

    fun start() {
        if (isRunning) return
        isRunning = true

        messageHandler.onSendMessage = { sendMessage(it) }
        messageHandler.peerFingerprintProvider = { _connectedFingerprint }
        messageHandler.peerAliasProvider = { _connectedAlias }
        messageHandler.isPeerTrustedProvider = { _isSessionTrusted }
        messageHandler.onSessionTrusted = { trustedFp ->
            onClientSessionBecameTrusted(trustedFp)
        }
        messageHandler.onSessionDistrusted = { fp ->
            if (_connectedFingerprint == fp) {
                _isSessionTrusted = false
                helloCapsSentForSession.set(false)
            }
        }
        mirrorEngine.textSender = { sendMessage(it) }
        mirrorEngine.frameSender = { sendBinary(it) }

        serviceScope.launch {
            discoveryEngine.devices.collectLatest { devices ->
                val pcDevice = findTargetPc(devices.values)
                if (pcDevice != null && activeSession == null) {
                    connectToPC(pcDevice)
                } else if (pcDevice != null && connectedViaWan && !pcDevice.viaWan &&
                    pcDevice.info.fingerprint == _connectedFingerprint
                ) {
                    activeSession?.close(CloseReason(CloseReason.Codes.NORMAL, "Switching to LAN"))
                    activeSession = null
                    connectedViaWan = false
                    connectToPC(pcDevice)
                }
            }
        }

        serviceScope.launch {
            while (isActive) {
                delay(1.minutes)
                if (isRunning && activeSession != null && _isSessionTrusted) {
                    sendMessage(ProtocolEnvelope.envelopeOf(MessageTypes.DEVICE_ROSTER))
                    sendTelemetry()
                }
            }
        }
    }

    /**
     * Explicit peer connection entry point supporting PC-to-PC (Windows/macOS <-> Windows/macOS)
     * and Phone-to-Phone parity with [MultiDevicePolicy] entitlement enforcement.
     */
    fun connectToPeer(peer: DiscoveredDevice, onConnected: (() -> Unit)? = null): MultiDeviceDecision {
        val policy = multiDevicePolicy
        if (policy != null) {
            val localRole = PeerDeviceRole.fromWire(getPlatformDeviceType(), localDeviceRole())
            val remoteRole = PeerDeviceRole.fromWire(peer.info.deviceType)
            val decision = policy.canConnectPeer(
                localRole = localRole,
                remoteRole = remoteRole,
                currentPairedFingerprints = AuthState.pairedFingerprints.value,
                targetFingerprint = peer.info.fingerprint,
            )
            if (decision is MultiDeviceDecision.UpgradeRequired) {
                return decision
            }
        }
        if (activeSession != null && _connectedFingerprint != peer.info.fingerprint) {
            serviceScope.launch {
                activeSession?.close(CloseReason(CloseReason.Codes.NORMAL, "Switching peer"))
                activeSession = null
                connectToPC(peer, onConnected)
            }
        } else if (activeSession == null) {
            connectToPC(peer, onConnected)
        } else {
            onConnected?.invoke()
        }
        return MultiDeviceDecision.Allowed
    }

    fun sendTelemetry() {
        val payload = buildExtendedTelemetryPayload(hardwareTelemetry, batteryMonitorService) ?: return
        sendMessage(payload)
    }

    /** Sends this device's canonical `hello-caps` advertisement over the active trusted socket. */
    fun sendHelloCaps() {
        val role = localDeviceRole()
        val platform = localPlatformName()
        val payload = capabilityRegistry?.buildLocalHelloPayload(deviceRole = role, platform = platform)
            ?: HelloCapsPayload(
                capabilities = localAdvertisedCapabilities().sorted(),
                protocolVersion = Capabilities.CURRENT_PROTOCOL_VERSION,
                deviceRole = role,
                platform = platform,
            )
        sendMessage(ProtocolEnvelope.envelopeOfPayload(MessageTypes.HELLO_CAPS, payload))
    }

    private fun onClientSessionBecameTrusted(peerFingerprint: String) {
        if (peerFingerprint.isBlank() || _connectedFingerprint != peerFingerprint) return
        _isSessionTrusted = true
        if (helloCapsSentForSession.compareAndSet(false, true)) {
            sendHelloCaps()
            sendMessage(ProtocolEnvelope.envelopeOf(MessageTypes.DEVICE_ROSTER))
            sendTelemetry()
        }
        val viaWan = connectedViaWan
        serviceScope.launch {
            runCatching {
                offlineQueueCoordinator?.onPeerConnected(peerFingerprint, viaWan = viaWan)
            }
        }
    }

    private suspend fun findTargetPc(devices: Collection<DiscoveredDevice>): DiscoveredDevice? {
        val selfFp = deviceConfig.fingerprint
        val localRole = PeerDeviceRole.fromWire(getPlatformDeviceType(), localDeviceRole())
        val candidates = devices.filter { dev ->
            if (dev.info.fingerprint.isBlank() || dev.info.fingerprint == selfFp) return@filter false
            if (!dev.info.deviceType.equals("desktop", ignoreCase = true)) return@filter false
            val policy = multiDevicePolicy ?: return@filter true
            policy.canConnectPeer(
                localRole = localRole,
                remoteRole = PeerDeviceRole.fromWire(dev.info.deviceType),
                currentPairedFingerprints = AuthState.pairedFingerprints.value,
                targetFingerprint = dev.info.fingerprint,
            ) is MultiDeviceDecision.Allowed
        }
        val lastFingerprint = PcMemory.fingerprint()
        if (lastFingerprint != null) {
            candidates.firstOrNull { it.info.fingerprint == lastFingerprint }?.let { return it }
        }
        candidates.firstOrNull { AuthState.pairedTokens.value.containsKey(it.info.fingerprint) }?.let { return it }
        candidates.firstOrNull()?.let { return it }
        return wanTarget()
    }

    private suspend fun wanTarget(): DiscoveredDevice? {
        val address = deviceConfig.publicAddress.trim()
        if (address.isBlank()) return null
        val fingerprint = PcMemory.fingerprint() ?: AuthState.pairedTokens.value.keys.firstOrNull() ?: return null
        return DiscoveredDevice(
            ip = address,
            info = RegisterDto(
                alias = "PC (WAN)",
                version = "2.0",
                deviceModel = "PC",
                deviceType = "desktop",
                fingerprint = fingerprint,
                port = PcMemory.port(),
                quicPort = PcMemory.quicPort(),
                tcpFallbackPort = DeXPorts.PULL,
                protocol = "https",
                // The advertised PC hosts the LocalSend v2 receiver
                download = true,
                identityHash = null,
            ),
            viaWan = true,
        )
    }

    /**
     * Stops the engine and closes the active session with a proper WebSocket close frame.
     *
     * The frame is sent BEFORE [serviceScope] is cancelled — closing inside that scope raced
     * cancellation and the peer was left waiting out its ping timeout after every Quit.
     *
     * Bounded-blocking (<=750ms): must NOT be called from a coroutine running inside
     * [serviceScope] (shutdown coordinator / JVM shutdown hook only).
     */
    fun stop() {
        if (!isRunning && activeSession == null) return
        isRunning = false
        val session = activeSession
        val prevFp = _connectedFingerprint
        activeSession = null
        _connectedFingerprint = null
        _connectedAlias = null
        _isSessionTrusted = false
        helloCapsSentForSession.set(false)
        messageHandler.clearPendingIdentityChallenge()
        connectedViaWan = false
        if (prevFp != null) {
            capabilityRegistry?.removePeer(prevFp)
            batteryMonitorService?.onPeerDisconnected(prevFp)
            mediaContinuityService?.onPeerDisconnected(prevFp)
        }
        if (session != null) {
            runBlocking {
                withTimeoutOrNull(750L) {
                    runCatching {
                        session.close(CloseReason(CloseReason.Codes.NORMAL, "Service stopping"))
                    }
                }
            }
        }
        mirrorEngine.stop()
        serviceScope.cancel()
        serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    }

    private fun connectToPC(pcDevice: DiscoveredDevice, onConnected: (() -> Unit)? = null) {
        val fingerprint = deviceConfig.fingerprint
        // We use a safe default alias if context isn't directly available, or read from DeviceConfig
        val alias = java.net.URLEncoder.encode(deviceConfig.alias.ifBlank { "DeX Device" }, "UTF-8")
        val devType = java.net.URLEncoder.encode(getPlatformDeviceType(), "UTF-8")
        val devModel = java.net.URLEncoder.encode(getPlatformDeviceModel(), "UTF-8")
        val pcFingerprint = pcDevice.info.fingerprint

        val isLoggedIn = deviceConfig.email.isNotBlank()
        val identityHash = if (isLoggedIn) deviceConfig.identityHash else ""
        val googleSub = if (isLoggedIn) deviceConfig.googleSub else ""
        val pcIdentityHash = pcDevice.info.identityHash
        val pcGoogleSub = pcDevice.info.googleSub
        val token = when {
            googleSub.isNotEmpty() && googleSub == pcGoogleSub -> googleSub
            identityHash.isNotEmpty() && identityHash == pcIdentityHash -> identityHash
            else -> AuthState.pairedTokens.value[pcFingerprint]
        }
        val tokenParam = if (!token.isNullOrEmpty()) "&token=${java.net.URLEncoder.encode(token, "UTF-8")}" else ""

        val url = "wss://${pcDevice.ip}:${pcDevice.info.port}/ws?fingerprint=$fingerprint&alias=$alias&deviceType=$devType&deviceModel=$devModel$tokenParam"

        if (!pcDevice.viaWan) {
            serviceScope.launch {
                PcMemory.save(pcFingerprint, pcDevice.ip, pcDevice.info.port, pcDevice.info.quicPort)
            }
        }
        connectedViaWan = pcDevice.viaWan
        connectedIp = pcDevice.ip
        connectedPort = pcDevice.info.port

        serviceScope.launch {
            try {
                client.webSocket(url) {
                    activeSession = this
                    _connectedFingerprint = pcFingerprint
                    _connectedAlias = pcDevice.info.alias
                    _isSessionTrusted = false
                    helloCapsSentForSession.set(false)
                    messageHandler.clearPendingIdentityChallenge()

                    // NOTE: same-account identity is proven via the PC's
                    // identity-challenge/identity-proof exchange after connect; we deliberately
                    // do NOT persist the googleSub as a pairing token here — that conflated the
                    // identity tier with the pairing tier and survived sign-out as a stale
                    // credential. Pairing tokens are only ever stored from explicit grants.

                    val isTrusted = AuthState.pairedFingerprints.value.contains(pcFingerprint) ||
                        (token != null && token == googleSub && googleSub.isNotEmpty()) ||
                        (token != null && token == identityHash && identityHash.isNotEmpty())
                    val trustCheck = ProtocolEnvelope.envelopeOf(MessageTypes.TRUST_CHECK) {
                        put(FieldNames.IS_TRUSTED, isTrusted)
                    }
                    sendMessage(trustCheck)
                    if (isTrusted) {
                        onClientSessionBecameTrusted(pcFingerprint)
                    }
                    onConnected?.invoke()

                    try {
                        for (frame in incoming) {
                            when (frame) {
                                is Frame.Text -> messageHandler.handleMessage(frame.readText(), pcDevice.ip, pcDevice.info.port)
                                else -> {}
                            }
                        }
                    } catch (e: Exception) {
                        e.printStackTrace()
                    } finally {
                        handleDisconnect()
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                handleDisconnect()
            }
        }
    }

    private fun handleDisconnect() {
        val prevFp = _connectedFingerprint
        activeSession = null
        _connectedFingerprint = null
        _connectedAlias = null
        _isSessionTrusted = false
        helloCapsSentForSession.set(false)
        messageHandler.clearPendingIdentityChallenge()
        connectedViaWan = false
        connectedIp = null
        if (prevFp != null) {
            capabilityRegistry?.removePeer(prevFp)
            batteryMonitorService?.onPeerDisconnected(prevFp)
            mediaContinuityService?.onPeerDisconnected(prevFp)
            serviceScope.launch {
                runCatching { notificationMirrorService?.onPeerDisconnected(prevFp) }
            }
        }
        mirrorEngine.stop()
        scheduleReconnect()
    }

    private fun scheduleReconnect() {
        serviceScope.launch {
            delay(5.seconds)
            if (isRunning && activeSession == null) {
                findTargetPc(discoveryEngine.devices.value.values)?.let { connectToPC(it) }
            }
        }
    }

    fun sendMessage(jsonMessage: String) {
        serviceScope.launch {
            activeSession?.send(Frame.Text(jsonMessage))
        }
    }

    fun sendBinary(bytes: ByteArray) {
        serviceScope.launch {
            activeSession?.send(Frame.Binary(true, bytes))
        }
    }

    fun sendPairRequest(targetFingerprint: String): Boolean {
        if (_connectedFingerprint != targetFingerprint) return false
        sendMessage(ProtocolEnvelope.envelopeOf(MessageTypes.PAIR_REQUEST))
        return true
    }

    fun requestPairingWith(targetPc: DiscoveredDevice, onResult: (Boolean) -> Unit) {
        val fp = targetPc.info.fingerprint
        if (activeSession != null && _connectedFingerprint == fp) {
            onResult(sendPairRequest(fp))
            return
        }
        val settled = java.util.concurrent.atomic.AtomicBoolean(false)
        val finish: (Boolean) -> Unit = { ok ->
            if (settled.compareAndSet(false, true)) onResult(ok)
        }
        serviceScope.launch {
            activeSession?.close(CloseReason(CloseReason.Codes.NORMAL, "Switching to tapped PC"))
            activeSession = null
        }
        connectToPC(targetPc) {
            finish(sendPairRequest(fp))
        }
        serviceScope.launch {
            delay(6.seconds)
            finish(false)
        }
    }

    fun sendUnpairRequest(targetFingerprint: String): Boolean {
        if (_connectedFingerprint != targetFingerprint) return false
        sendMessage(ProtocolEnvelope.envelopeOf(MessageTypes.UNPAIR))
        return true
    }

    fun requestUnpairWith(targetPc: DiscoveredDevice, onResult: (Boolean) -> Unit = {}) {
        val fp = targetPc.info.fingerprint
        if (activeSession != null && _connectedFingerprint == fp) {
            onResult(sendUnpairRequest(fp))
            return
        }
        val settled = java.util.concurrent.atomic.AtomicBoolean(false)
        val finish: (Boolean) -> Unit = { ok ->
            if (settled.compareAndSet(false, true)) onResult(ok)
        }
        serviceScope.launch {
            activeSession?.close(CloseReason(CloseReason.Codes.NORMAL, "Switching to tapped PC for unpair"))
            activeSession = null
        }
        connectToPC(targetPc) {
            finish(sendUnpairRequest(fp))
        }
        serviceScope.launch {
            delay(6.seconds)
            finish(false)
        }
    }
}
