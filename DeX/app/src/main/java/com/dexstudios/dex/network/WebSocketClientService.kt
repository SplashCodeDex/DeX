package com.dexstudios.dex.network

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.os.BatteryManager
import com.dexstudios.dex.core.domain.capability.CapabilityRegistry
import com.dexstudios.dex.core.network.DeXPorts
import com.dexstudios.dex.core.network.DiscoveredDevice
import com.dexstudios.dex.core.network.RegisterDto
import com.dexstudios.dex.core.network.localAdvertisedCapabilities
import com.dexstudios.dex.core.network.localPlatformName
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
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.serialization.json.put
import okhttp3.*
import okio.ByteString.Companion.toByteString
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

// android.net.wifi.WifiInfo.RSSI_INVALID is a hidden API; mirror its value (-127)
private const val RSSI_INVALID = -127

/**
 * Builds the JSON telemetry payload for the peer, extended in Phase 4 to carry
 * `isCharging`, `hasBattery`, `deviceRole`, and user thresholds when supplied.
 * Returns null when there is nothing to report (no battery, no wifi).
 */
internal fun buildTelemetryPayload(
    battery: Int,
    ssid: String?,
    rssi: Int,
    isCharging: Boolean? = null,
    hasBattery: Boolean? = null,
    deviceRole: String? = null,
    lowAlertThreshold: Int? = null,
    unplugTargetPct: Int? = null,
): String? {
    if (battery < 0 && ssid == null && rssi == RSSI_INVALID) return null
    return ProtocolEnvelope.envelopeOf(MessageTypes.TELEMETRY) {
        if (battery >= 0) put(FieldNames.BATTERY, battery)
        if (isCharging != null) put(FieldNames.IS_CHARGING, isCharging)
        if (hasBattery != null) put(FieldNames.HAS_BATTERY, hasBattery)
        if (!deviceRole.isNullOrBlank()) put(FieldNames.DEVICE_ROLE, deviceRole)
        if (lowAlertThreshold != null) put(FieldNames.LOW_ALERT_THRESHOLD, lowAlertThreshold)
        if (unplugTargetPct != null) put(FieldNames.UNPLUG_TARGET_PCT, unplugTargetPct)
        if (ssid != null) put(FieldNames.WIFI_SSID, ssid)
        if (rssi != RSSI_INVALID) put(FieldNames.WIFI_RSSI, rssi)
    }
}

class WebSocketClientService(
    private val deviceConfig: DeviceConfig,
    private val discoveryEngine: DiscoveryEngine,
    private val messageHandler: MessageHandler,
    private val context: Context,
    private val capabilityRegistry: CapabilityRegistry? = null,
    private val offlineQueueCoordinator: OfflineQueueCoordinator? = null,
    private val batteryMonitorService: BatteryMonitorService? = null,
    private val mediaContinuityService: MediaContinuityService? = null,
    private val notificationMirrorService: NotificationMirrorService? = null,
    private val multiDevicePolicy: MultiDevicePolicy? = null,
) {
    // The peer serves wss:// with an ephemeral self-signed certificate. We pin it
    // trust-on-first-use instead of trusting every cert, so a changed cert (MITM)
    // is rejected. The hostname check stays off because the cert is keyed by host/IP.
    private val pinnedTrustManager = PinnedTrustManager(context)
    private val client = DeXHttpClients.pinnedWebSocket(pinnedTrustManager)

    private var activeSocket: WebSocket? = null
    private val _connectedFingerprintFlow = MutableStateFlow<String?>(null)
    private val _connectedAliasFlow = MutableStateFlow<String?>(null)
    private val _isSessionTrustedFlow = MutableStateFlow(false)
    private var _connectedFingerprint: String?
        get() = _connectedFingerprintFlow.value
        set(value) {
            _connectedFingerprintFlow.value = value
        }
    private var _connectedAlias: String?
        get() = _connectedAliasFlow.value
        set(value) {
            _connectedAliasFlow.value = value
        }
    private var _isSessionTrusted: Boolean
        get() = _isSessionTrustedFlow.value
        set(value) {
            _isSessionTrustedFlow.value = value
        }
    private val helloCapsSentForSession = AtomicBoolean(false)

    /** Reactive fingerprint of the peer the socket is currently connected to. */
    val connectedFingerprintFlow: StateFlow<String?> = _connectedFingerprintFlow.asStateFlow()

    /** Reactive display alias of the connected peer. */
    val connectedAliasFlow: StateFlow<String?> = _connectedAliasFlow.asStateFlow()

    /** Reactive trust state of the active WebSocket session. */
    val isSessionTrustedFlow: StateFlow<Boolean> = _isSessionTrustedFlow.asStateFlow()

    /** Fingerprint of the peer the socket is currently connected to. */
    val connectedFingerprint: String? get() = _connectedFingerprint

    /** Display alias of the connected peer. */
    val connectedAlias: String? get() = _connectedAlias

    /** True ONLY after trust has been established via token, PIN grant, or mutual HMAC proof. */
    val isSessionTrusted: Boolean get() = _isSessionTrusted

    /** Optional listener fired whenever the active socket proves trust (used by NotificationListener/BLE). */
    @Volatile
    var onTrustedSessionEstablished: ((peerFingerprint: String, viaWan: Boolean) -> Unit)? = null

    /** The peer address the current socket is connected to (LAN IP or public address). */
    @Volatile
    var connectedIp: String? = null

    /** The peer port the current socket is connected to. */
    @Volatile
    var connectedPort: Int = DeXPorts.HTTPS

    /** The peer UDP HTTP/3 (QUIC) port advertised by the connected peer. */
    @Volatile
    var connectedQuicPort: Int = DeXPorts.QUIC

    @Volatile
    private var connectedViaWan = false

    val isConnectedViaWan: Boolean get() = connectedViaWan

    private var serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @Volatile
    var isRunning = false

    /** Returns shared secret bytes for the active trusted peer (for rotating BLE beacon verification). */
    fun currentSessionSecretBytes(): ByteArray? {
        if (!_isSessionTrusted) return null
        val fp = _connectedFingerprint ?: return null
        val paired = AuthState.pairedTokens[fp]?.takeIf { it.isNotBlank() }
        val secret = paired ?: deviceConfig.googleSub.takeIf { deviceConfig.email.isNotBlank() && it.isNotBlank() }
        return secret?.encodeToByteArray()
    }

    /** Reconnect to a known peer without waiting for a new discovery event (background keep-alive). */
    fun ensureConnected() {
        if (!isRunning || activeSocket != null) return
        PcMemory.ip(context)?.let { discoveryEngine.sendManualDiscovery(it) }
        findTargetPeer(discoveryEngine.devices.value.values)?.let { connectToPC(it) }
    }

    fun start() {
        if (isRunning) return
        isRunning = true
        Timber.i("Starting WebSocketClientService...")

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

        serviceScope.launch {
            // Monitor discovered devices (desktops + paired phones/tablets for full parity)
            discoveryEngine.devices.collectLatest { devices ->
                val targetDevice = findTargetPeer(devices.values)
                if (targetDevice != null && activeSocket == null) {
                    connectToPC(targetDevice)
                } else if (targetDevice != null && connectedViaWan && !targetDevice.viaWan &&
                    targetDevice.info.fingerprint == _connectedFingerprint
                ) {
                    Timber.i("Peer appeared on LAN; switching from WAN to LAN")
                    activeSocket?.close(1000, "Switching to LAN")
                    activeSocket = null
                    connectedViaWan = false
                    connectToPC(targetDevice)
                }
            }
        }

        serviceScope.launch {
            // Keep roster and extended battery telemetry fresh on trusted sessions only
            while (isActive) {
                delay(1.minutes)
                if (isRunning && activeSocket != null && _isSessionTrusted) {
                    sendMessage(ProtocolMessages.DEVICE_ROSTER_FRAME)
                    sendTelemetry()
                }
            }
        }
    }

    /**
     * Explicit peer connection entry point supporting full Phone-to-Phone and Phone-to-Tablet
     * parity alongside PC connections, governed by [MultiDevicePolicy].
     */
    fun connectToPeer(peer: DiscoveredDevice, onConnected: (() -> Unit)? = null): MultiDeviceDecision {
        val policy = multiDevicePolicy
        if (policy != null) {
            val localRole = localPeerRole()
            val remoteRole = PeerDeviceRole.fromWire(peer.info.deviceType)
            val decision = policy.canConnectPeer(
                localRole = localRole,
                remoteRole = remoteRole,
                currentPairedFingerprints = AuthState.pairedFingerprints.toSet(),
                targetFingerprint = peer.info.fingerprint,
            )
            if (decision is MultiDeviceDecision.UpgradeRequired) {
                return decision
            }
        }
        if (activeSocket != null && _connectedFingerprint != peer.info.fingerprint) {
            activeSocket?.close(1000, "Switching peer")
            activeSocket = null
            connectToPC(peer, onConnected)
        } else if (activeSocket == null) {
            connectToPC(peer, onConnected)
        } else {
            onConnected?.invoke()
        }
        return MultiDeviceDecision.Allowed
    }

    /** Sends this Android device's canonical `hello-caps` frame over the active trusted socket. */
    fun sendHelloCaps() {
        val role = localDeviceRoleWire()
        val platform = localPlatformName()
        val payload = capabilityRegistry?.buildLocalHelloPayload(deviceRole = role, platform = platform)
            ?: HelloCapsPayload(
                capabilities = localAdvertisedCapabilities().sorted(),
                protocolVersion = Capabilities.CURRENT_PROTOCOL_VERSION,
                deviceRole = role,
                platform = platform,
            )
        sendTrustedMessage(ProtocolEnvelope.envelopeOfPayload(MessageTypes.HELLO_CAPS, payload))
    }

    private fun onClientSessionBecameTrusted(peerFingerprint: String) {
        if (peerFingerprint.isBlank() || _connectedFingerprint != peerFingerprint) return
        _isSessionTrusted = true
        if (helloCapsSentForSession.compareAndSet(false, true)) {
            sendHelloCaps()
            sendTrustedMessage(ProtocolMessages.DEVICE_ROSTER_FRAME)
            sendTelemetry(force = true)
        }
        val viaWan = connectedViaWan
        onTrustedSessionEstablished?.invoke(peerFingerprint, viaWan)
        serviceScope.launch {
            runCatching {
                offlineQueueCoordinator?.onPeerConnected(peerFingerprint, viaWan = viaWan)
            }.onFailure { Timber.w(it, "Failed to drain offline queue on trust") }
        }
    }

    /** Current battery percentage, or -1 when unavailable. */
    private fun batteryLevel(): Int {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager ?: return -1
        val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return if (level in 0..100) level else -1
    }

    /** Whether this Android device is actively charging. */
    private fun isBatteryCharging(): Boolean {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        if (bm != null && bm.isCharging) return true
        val intent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull() ?: return false
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        return status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
    }

    private fun localDeviceRoleWire(): String =
        if (context.resources.configuration.smallestScreenWidthDp >= 600) FieldNames.ROLE_TABLET else FieldNames.ROLE_PHONE

    private fun localPeerRole(): PeerDeviceRole =
        if (context.resources.configuration.smallestScreenWidthDp >= 600) PeerDeviceRole.TABLET else PeerDeviceRole.PHONE

    /** Current WiFi network: (SSID, RSSI dBm). SSID is null and RSSI -127 when not connected. */
    private fun wifiInfo(): Pair<String?, Int> {
        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return null to RSSI_INVALID

        @Suppress("DEPRECATION")
        val info = wifiManager.connectionInfo ?: return null to RSSI_INVALID
        val ssid = info.ssid?.trim()?.trim('"')?.takeIf { it.isNotBlank() && it != "<unknown ssid>" }
        return ssid to info.rssi
    }

    private var lastReportedBattery = -1
    private var lastReportedCharging: Boolean? = null
    private var lastReportedSsid: String? = null

    /** Reports extended device telemetry (battery + isCharging + WiFi) to the connected trusted peer. */
    fun sendTelemetry(force: Boolean = false) {
        if (!_isSessionTrusted) return
        val level = batteryLevel()
        val charging = isBatteryCharging()
        val (ssid, rssi) = wifiInfo()

        val batteryDelta = kotlin.math.abs(level - lastReportedBattery)
        val chargingChanged = lastReportedCharging != null && lastReportedCharging != charging
        val ssidChanged = ssid != lastReportedSsid

        // Send on force (initial trust), >=5% battery delta (responsive for 20%/80% alerts), charging flip, or SSID change
        if (!force && lastReportedBattery != -1 && batteryDelta < 5 && !chargingChanged && !ssidChanged) {
            return
        }

        val prefs = batteryMonitorService?.prefs?.value
        val payload = buildTelemetryPayload(
            battery = level,
            ssid = ssid,
            rssi = rssi,
            isCharging = charging,
            hasBattery = level in 0..100,
            deviceRole = localDeviceRoleWire(),
            lowAlertThreshold = prefs?.lowThresholdPct,
            unplugTargetPct = prefs?.unplugTargetPct,
        ) ?: return
        if (sendTrustedMessage(payload)) {
            lastReportedBattery = level
            lastReportedCharging = charging
            lastReportedSsid = ssid
            Timber.d("Telemetry sent: battery %d%% (charging=%s), wifi %s (%d dBm)", level, charging, ssid, rssi)
        }
    }

    /**
     * Selects the best peer to connect to on LAN (supporting Desktops AND paired Phones/Tablets
     * for full multi-device parity), falling back to configured WAN address when no LAN peer exists.
     */
    internal fun findTargetPeer(devices: Collection<DiscoveredDevice>): DiscoveredDevice? {
        val selfFp = deviceConfig.fingerprint
        val localRole = localPeerRole()
        val eligible = devices.filter { dev ->
            if (dev.info.fingerprint.isBlank() || dev.info.fingerprint == selfFp) return@filter false
            val policy = multiDevicePolicy ?: return@filter true
            policy.canConnectPeer(
                localRole = localRole,
                remoteRole = PeerDeviceRole.fromWire(dev.info.deviceType),
                currentPairedFingerprints = AuthState.pairedFingerprints.toSet(),
                targetFingerprint = dev.info.fingerprint,
            ) is MultiDeviceDecision.Allowed
        }

        val desktops = eligible.filter { PeerDeviceRole.fromWire(it.info.deviceType).isDesktopClass }
        val mobiles = eligible.filter { PeerDeviceRole.fromWire(it.info.deviceType).isMobileClass }

        // 1. Prefer last-remembered peer (desktop or paired mobile/tablet)
        val lastFingerprint = PcMemory.fingerprint(context)
        if (lastFingerprint != null) {
            eligible.firstOrNull { it.info.fingerprint == lastFingerprint }?.let { return it }
        }
        // 2. Prefer already-paired desktop, then already-paired phone/tablet (full mobile parity)
        desktops.firstOrNull { AuthState.pairedTokens.containsKey(it.info.fingerprint) }?.let { return it }
        mobiles.firstOrNull { AuthState.pairedTokens.containsKey(it.info.fingerprint) }?.let { return it }
        // 3. Any discovered desktop, then any discovered phone/tablet that serves WS
        desktops.firstOrNull()?.let { return it }
        mobiles.firstOrNull { it.info.download || AuthState.pairedFingerprints.contains(it.info.fingerprint) }?.let { return it }
        // 4. WAN fallback
        return wanTarget()
    }

    /** Synthetic target for the configured public (WAN) address. */
    private fun wanTarget(): DiscoveredDevice? {
        val address = deviceConfig.publicAddress.trim()
        if (address.isBlank()) return null
        val fingerprint = PcMemory.fingerprint(context) ?: AuthState.pairedTokens.keys.firstOrNull() ?: return null
        return DiscoveredDevice(
            ip = address,
            info = RegisterDto(
                alias = "PC (WAN)",
                version = "2.0",
                deviceModel = "PC",
                deviceType = "desktop",
                fingerprint = fingerprint,
                port = PcMemory.port(context),
                quicPort = PcMemory.quicPort(context),
                tcpFallbackPort = DeXPorts.PULL,
                protocol = "https",
                download = true,
                identityHash = null,
            ),
            viaWan = true,
        )
    }

    fun stop() {
        isRunning = false
        val prevFp = _connectedFingerprint
        activeSocket?.close(1000, "Service stopping")
        activeSocket = null
        clearSessionState(prevFp)
        serviceScope.cancel()
        serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    }

    private fun clearSessionState(prevFp: String?) {
        _connectedFingerprint = null
        _connectedAlias = null
        _isSessionTrusted = false
        helloCapsSentForSession.set(false)
        messageHandler.clearPendingIdentityChallenge()
        connectedViaWan = false
        connectedIp = null
        if (!prevFp.isNullOrBlank()) {
            capabilityRegistry?.removePeer(prevFp)
            batteryMonitorService?.onPeerDisconnected(prevFp)
            mediaContinuityService?.onPeerDisconnected(prevFp)
            serviceScope.launch {
                runCatching { notificationMirrorService?.onPeerDisconnected(prevFp) }
            }
        }
    }

    private fun connectToPC(pcDevice: DiscoveredDevice, onConnected: (() -> Unit)? = null) {
        val fingerprint = deviceConfig.fingerprint
        val alias = java.net.URLEncoder.encode(deviceConfig.alias.ifBlank { getDeviceName(context) }, "UTF-8")
        val deviceModel = java.net.URLEncoder.encode(android.os.Build.MODEL ?: "Android", "UTF-8")
        val deviceType = if (context.resources.configuration.smallestScreenWidthDp >= 600) "tablet" else "mobile"
        val pcFingerprint = pcDevice.info.fingerprint

        val isLoggedIn = deviceConfig.email.isNotBlank()
        val identityHash = if (isLoggedIn) deviceConfig.identityHash else ""
        val googleSub = if (isLoggedIn) deviceConfig.googleSub else ""
        val pcIdentityHash = pcDevice.info.identityHash
        val pcGoogleSub = pcDevice.info.googleSub
        val token = when {
            googleSub.isNotEmpty() && googleSub == pcGoogleSub -> googleSub
            identityHash.isNotEmpty() && identityHash == pcIdentityHash -> identityHash
            else -> AuthState.pairedTokens[pcFingerprint]
        }
        val tokenParam = if (!token.isNullOrEmpty()) "&token=${java.net.URLEncoder.encode(token, "UTF-8")}" else ""

        val url = "wss://${pcDevice.ip}:${pcDevice.info.port}/ws?fingerprint=$fingerprint&alias=$alias&deviceModel=$deviceModel&deviceType=$deviceType$tokenParam"
        Timber.i("Connecting to peer via WebSocket: ${pcDevice.ip}:${pcDevice.info.port}")

        val request = Request.Builder().url(url).build()

        if (!pcDevice.viaWan) {
            PcMemory.save(context, pcFingerprint, pcDevice.ip, pcDevice.info.port, pcDevice.info.quicPort)
        }
        connectedViaWan = pcDevice.viaWan
        connectedIp = pcDevice.ip
        connectedPort = pcDevice.info.port
        connectedQuicPort = pcDevice.info.quicPort
        pinnedTrustManager.setExpectedHost(pcDevice.ip)

        activeSocket = client.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    _connectedFingerprint = pcFingerprint
                    _connectedAlias = pcDevice.info.alias
                    _isSessionTrusted = false
                    helloCapsSentForSession.set(false)
                    messageHandler.clearPendingIdentityChallenge()

                    if (token == googleSub && googleSub.isNotEmpty() || (token == identityHash && identityHash.isNotEmpty())) {
                        DeviceManager.savePairedFingerprint(pcFingerprint)
                        DeviceManager.savePairedToken(pcFingerprint, token)
                    }

                    val isTrusted = AuthState.pairedFingerprints.contains(pcFingerprint) ||
                        (token != null && token == googleSub && googleSub.isNotEmpty()) ||
                        (token != null && token == identityHash && identityHash.isNotEmpty())
                    val trustCheck = ProtocolEnvelope.envelopeOf(MessageTypes.TRUST_CHECK) {
                        put(FieldNames.IS_TRUSTED, isTrusted)
                        put(FieldNames.FINGERPRINT, fingerprint)
                    }
                    sendMessage(trustCheck)

                    if (isTrusted) {
                        onClientSessionBecameTrusted(pcFingerprint)
                    }

                    discoveryEngine.setConnected(true)
                    Timber.i("WebSocket connected to peer: ${pcDevice.ip} (trusted=$isTrusted)")
                    onConnected?.invoke()
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    Timber.d("Received WebSocket message: $text")
                    messageHandler.handleMessage(text, pcDevice.ip, pcDevice.info.port)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    Timber.i("WebSocket closed: $code $reason")
                    if (activeSocket === webSocket) {
                        val prevFp = _connectedFingerprint
                        activeSocket = null
                        clearSessionState(prevFp)
                        discoveryEngine.setConnected(false)
                        scheduleReconnect()
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    Timber.e(t, "WebSocket failure")
                    if (activeSocket === webSocket) {
                        val prevFp = _connectedFingerprint
                        activeSocket = null
                        clearSessionState(prevFp)
                        discoveryEngine.setConnected(false)
                        scheduleReconnect()
                    }
                }
            },
        )
    }

    private fun scheduleReconnect() {
        serviceScope.launch {
            delay(5.seconds)
            if (isRunning && activeSocket == null) {
                findTargetPeer(discoveryEngine.devices.value.values)?.let { connectToPC(it) }
            }
        }
    }

    fun sendMessage(jsonMessage: String) {
        activeSocket?.send(jsonMessage) ?: Timber.w("Cannot send message, socket is null")
    }

    /** Sends a text control frame ONLY when the active session has proven trust. */
    fun sendTrustedMessage(jsonMessage: String): Boolean {
        if (!_isSessionTrusted) return false
        val socket = activeSocket ?: return false
        return socket.send(jsonMessage)
    }

    /** Sends a binary frame (e.g. view-only mirror H.264/audio packet) ONLY when trusted. */
    fun sendTrustedBinary(bytes: ByteArray): Boolean {
        if (!_isSessionTrusted) return false
        val socket = activeSocket ?: return false
        return socket.send(bytes.toByteString(0, bytes.size))
    }

    /** Asks the peer we are connected to (if it is [targetFingerprint]) to start a PIN pairing. */
    fun sendPairRequest(targetFingerprint: String): Boolean {
        val socket = activeSocket ?: return false
        if (_connectedFingerprint != targetFingerprint) {
            Timber.w("Not connected to requested peer, cannot send pair request")
            return false
        }
        return socket.send(ProtocolMessages.PAIR_REQUEST_FRAME)
    }

    fun requestPairingWith(targetPc: DiscoveredDevice, onResult: (Boolean) -> Unit) {
        val fp = targetPc.info.fingerprint
        val socket = activeSocket
        if (socket != null && _connectedFingerprint == fp) {
            onResult(socket.send(ProtocolMessages.PAIR_REQUEST_FRAME))
            return
        }
        val settled = AtomicBoolean(false)
        val finish: (Boolean) -> Unit = { ok ->
            if (settled.compareAndSet(false, true)) onResult(ok)
        }
        if (activeSocket != null) {
            activeSocket?.close(1000, "Switching to tapped peer")
        }
        connectToPC(targetPc) {
            finish(sendPairRequest(fp))
        }
        serviceScope.launch {
            delay(6.seconds)
            finish(false)
        }
    }

    /** Sends an "unpair" message to the target peer. */
    fun sendUnpairRequest(targetFingerprint: String): Boolean {
        val socket = activeSocket ?: return false
        if (_connectedFingerprint != targetFingerprint) {
            Timber.w("Not connected to requested peer, cannot send unpair request")
            return false
        }
        return socket.send(ProtocolMessages.UNPAIR_FRAME)
    }

    fun requestUnpairWith(targetPc: DiscoveredDevice, onResult: (Boolean) -> Unit = {}) {
        val fp = targetPc.info.fingerprint
        val socket = activeSocket
        if (socket != null && _connectedFingerprint == fp) {
            onResult(socket.send(ProtocolMessages.UNPAIR_FRAME))
            return
        }
        val settled = AtomicBoolean(false)
        val finish: (Boolean) -> Unit = { ok ->
            if (settled.compareAndSet(false, true)) onResult(ok)
        }
        if (activeSocket != null) {
            activeSocket?.close(1000, "Switching to tapped peer for unpair")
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
