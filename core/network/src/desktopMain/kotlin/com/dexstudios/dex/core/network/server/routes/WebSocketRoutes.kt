package com.dexstudios.dex.core.network.server.routes

import co.touchlab.kermit.Logger
import com.dexstudios.dex.auth.AuthState
import com.dexstudios.dex.core.domain.call.CallAudioRoute
import com.dexstudios.dex.core.domain.call.CallLifecycleState
import com.dexstudios.dex.core.domain.call.CallStateUpdate
import com.dexstudios.dex.core.domain.capability.CapabilityRegistry
import com.dexstudios.dex.core.network.CallSyncState
import com.dexstudios.dex.core.network.DeviceManager
import com.dexstudios.dex.core.network.EndpointInfoDto
import com.dexstudios.dex.core.network.IMirrorEngine
import com.dexstudios.dex.core.network.MirrorConfig
import com.dexstudios.dex.core.network.PausedFeatures
import com.dexstudios.dex.core.network.RosterDeviceDto
import com.dexstudios.dex.core.network.RosterDto
import com.dexstudios.dex.core.network.localAdvertisedCapabilities
import com.dexstudios.dex.core.network.localDeviceRole
import com.dexstudios.dex.core.network.localPlatformName
import com.dexstudios.dex.core.network.server.DesktopCallActionSender
import com.dexstudios.dex.core.network.server.DexRequestStore
import com.dexstudios.dex.core.network.server.WebSocketConnectionManager
import com.dexstudios.dex.core.network.services.BatteryMonitorService
import com.dexstudios.dex.core.network.services.ClipboardHubService
import com.dexstudios.dex.core.network.services.HandoffService
import com.dexstudios.dex.core.network.services.MediaContinuityService
import com.dexstudios.dex.core.network.services.MultiDeviceDecision
import com.dexstudios.dex.core.network.services.MultiDevicePolicy
import com.dexstudios.dex.core.network.services.NotificationMirrorService
import com.dexstudios.dex.core.network.services.OfflineQueueCoordinator
import com.dexstudios.dex.core.network.services.PeerDeviceRole
import com.dexstudios.dex.core.network.services.PhotoBackupService
import com.dexstudios.dex.core.network.services.PhotoGalleryService
import com.dexstudios.dex.core.network.services.PublicAddressService
import com.dexstudios.dex.core.network.services.RelayService
import com.dexstudios.dex.core.protocol.Capabilities
import com.dexstudios.dex.core.protocol.ClipboardPushPayload
import com.dexstudios.dex.core.protocol.FieldNames
import com.dexstudios.dex.core.protocol.HandoffOpenPayload
import com.dexstudios.dex.core.protocol.HelloCapsPayload
import com.dexstudios.dex.core.protocol.MediaCommandPayload
import com.dexstudios.dex.core.protocol.MediaStatePayload
import com.dexstudios.dex.core.protocol.MessageTypes
import com.dexstudios.dex.core.protocol.MirrorConfigPayload
import com.dexstudios.dex.core.protocol.NotifDismissPayload
import com.dexstudios.dex.core.protocol.NotifHoldStatePayload
import com.dexstudios.dex.core.protocol.NotifPostPayload
import com.dexstudios.dex.core.protocol.NotifReplyPayload
import com.dexstudios.dex.core.protocol.PhotosBackupAckPayload
import com.dexstudios.dex.core.protocol.PhotosBackupManifestPayload
import com.dexstudios.dex.core.protocol.PhotosListReplyPayload
import com.dexstudios.dex.core.protocol.PhotosListRequestPayload
import com.dexstudios.dex.core.protocol.PhotosThumbsRequestPayload
import com.dexstudios.dex.core.protocol.PlayOnPhoneOfferPayload
import com.dexstudios.dex.core.protocol.PlayOnPhoneStartPayload
import com.dexstudios.dex.core.protocol.ProtocolEnvelope
import com.dexstudios.dex.core.protocol.ProximityStatePayload
import com.dexstudios.dex.core.protocol.TelemetryPayload
import io.ktor.server.application.*
import io.ktor.server.routing.*
import io.ktor.server.websocket.*
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readBytes
import io.ktor.websocket.readText
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Handshake trust decision for a `/ws` connection.
 *
 * A connection is TRUSTED when its bearer token equals our googleSub / identityHash
 * (same-account auto-trust) or the fingerprint's stored pairing token. These values are
 * NEVER advertised (see DiscoveryEngine.localInfo) so only legitimate holders can present
 * them. Untrusted connections may run the pairing handshake, prove same-account identity
 * via identity-challenge/identity-proof, until the PIN is proven — they never receive
 * transfer prompts or hosted pull tokens.
 *
 * The matching logic itself lives in [BearerTrust] so every bearer-consuming surface
 * (HTTP routes, clipboard push) shares one implementation.
 */
private fun resolveHandshakeTrust(fingerprint: String, token: String?): Pair<Boolean, String?> = com.dexstudios.dex.core.network.server.BearerTrust.resolveHandshakeTrust(fingerprint, token)

private val wsThreadLocalMac: ThreadLocal<javax.crypto.Mac> = ThreadLocal.withInitial { javax.crypto.Mac.getInstance("HmacSHA256") }
private val wsThreadLocalRandom: ThreadLocal<java.security.SecureRandom> = ThreadLocal.withInitial { java.security.SecureRandom() }

/** HMAC-SHA256 over [data] keyed by [secret] — proof-of-possession without disclosure. */
private fun hmacSha256(secret: String, data: ByteArray): ByteArray {
    val mac = wsThreadLocalMac.get()
    mac.init(javax.crypto.spec.SecretKeySpec(secret.toByteArray(), "HmacSHA256"))
    return mac.doFinal(data)
}

/**
 * Mints a per-device pairing token, persists the pairing, upgrades the live session to
 * trusted, and returns the token for delivery to the peer so IT can persist the pairing
 * too — without this, PIN-paired devices had no shared credential and could never
 * re-authenticate after reconnecting.
 */
private suspend fun grantPairing(fingerprint: String): String {
    val pairToken = java.util.UUID.randomUUID().toString()
    DeviceManager.savePairedFingerprint(fingerprint)
    DeviceManager.savePairedToken(fingerprint, pairToken)
    WebSocketConnectionManager.markTrusted(fingerprint)
    return pairToken
}

/**
 * Inbound `/ws` control-plane gate.
 *
 * Handshakes are accepted BEFORE trust is proven (that is what makes pairing possible), so
 * every inbound message that causes a LOCAL side effect must be checked against the session's
 * LIVE trust state — not the boolean captured at handshake time, which is false for a session
 * that proved trust later through the PIN or the same-account identity proof.
 *
 * Classification (keep this list honest when adding a message type):
 * - Allowed for untrusted sessions — the pairing/identity handshake itself: `pair-request`,
 *   `pair-response` and `pin-digit-entered` (both bound to the pending offer inside
 *   [com.dexstudios.dex.core.domain.pairing.PairingEngine]), `identity-proof`, `trust-check`
 *   (the peer only learns its own trust state) and `unpair` (a peer may only revoke ITSELF).
 * - Trusted sessions ONLY — anything that mutates desktop state, settles requests we opened,
 *   or moves data toward a third device:
 *   - Legacy: `set-clipboard`, `pull-progress`, `telemetry`, the `*-reply` family, `device-roster`,
 *     `resolve-endpoint`, `peer-endpoint`, `relay-transfer`
 *   - Mirroring (Play-Store-safe view-only, unpaused in Phase 8): `mirror-start`, `mirror-config`,
 *     `mirror-stop`, and size-bounded `Frame.Binary`
 *   - Roadmap Wave 1/2 features (ALL strictly trust-gated): `hello-caps`, `clipboard-push`,
 *     `handoff-open`, `notif-post`, `notif-update`, `notif-dismiss`, `notif-reply`,
 *     `notif-hold-state`, `proximity-state`, `photos-list`, `photos-list-reply`, `photos-thumbs`,
 *     `photos-backup-manifest`, `photos-backup-ack`, `media-state`, `media-command`,
 *     `play-on-phone-offer`, `play-on-phone-start`.
 */
private fun isTrustedSession(fingerprint: String?): Boolean = fingerprint != null && WebSocketConnectionManager.isTrusted(fingerprint)

/** Single, greppable log line for a gated message so drops stay diagnosable, never silent. */
private fun logIgnored(type: String, fingerprint: String?) {
    Logger.i("Ignored $type from untrusted/unknown session FP: $fingerprint")
}

/** Optional bundle of Wave 2 feature services routed over trusted `/ws` sessions. */
data class WebSocketFeatureServices(
    val capabilityRegistry: CapabilityRegistry? = null,
    val offlineQueueCoordinator: OfflineQueueCoordinator? = null,
    val clipboardHubService: ClipboardHubService? = null,
    val handoffService: HandoffService? = null,
    val notificationMirrorService: NotificationMirrorService? = null,
    val photoGalleryService: PhotoGalleryService? = null,
    val photoBackupService: PhotoBackupService? = null,
    val mediaContinuityService: MediaContinuityService? = null,
    val batteryMonitorService: BatteryMonitorService? = null,
    val multiDevicePolicy: MultiDevicePolicy? = null,
) {
    companion object {
        fun fromKoinOrEmpty(): WebSocketFeatureServices {
            val koin = org.koin.core.context.GlobalContext.getOrNull() ?: return WebSocketFeatureServices()
            return WebSocketFeatureServices(
                capabilityRegistry = koin.getOrNull(),
                offlineQueueCoordinator = koin.getOrNull(),
                clipboardHubService = koin.getOrNull(),
                handoffService = koin.getOrNull(),
                notificationMirrorService = koin.getOrNull(),
                photoGalleryService = koin.getOrNull(),
                photoBackupService = koin.getOrNull(),
                mediaContinuityService = koin.getOrNull(),
                batteryMonitorService = koin.getOrNull(),
                multiDevicePolicy = koin.getOrNull(),
            )
        }
    }
}

private fun buildLocalHelloCapsFrame(capabilityRegistry: CapabilityRegistry?): String {
    val role = localDeviceRole()
    val platform = localPlatformName()
    val payload = capabilityRegistry?.buildLocalHelloPayload(deviceRole = role, platform = platform)
        ?: HelloCapsPayload(
            capabilities = localAdvertisedCapabilities().sorted(),
            protocolVersion = Capabilities.CURRENT_PROTOCOL_VERSION,
            deviceRole = role,
            platform = platform,
        )
    return ProtocolEnvelope.envelopeOfPayload(MessageTypes.HELLO_CAPS, payload)
}

fun Route.webSocketRoutes(
    pairingEngine: com.dexstudios.dex.core.domain.pairing.PairingEngine,
    mirrorEngine: IMirrorEngine,
    publicAddressService: PublicAddressService? = null,
    featureServices: WebSocketFeatureServices? = null,
) {
    if (CallSyncState.actionSender == null) {
        CallSyncState.actionSender = DesktopCallActionSender
    }
    webSocket("/ws") {
        val services = featureServices ?: WebSocketFeatureServices.fromKoinOrEmpty()
        val fingerprint = call.request.queryParameters["fingerprint"]
        val token = call.request.queryParameters["token"]
        val alias = call.request.queryParameters["alias"]
        val deviceType = call.request.queryParameters["deviceType"] ?: "mobile"
        val deviceModel = call.request.queryParameters["deviceModel"] ?: "Phone"

        var registered = false
        val pullSpeedCalc = com.dexstudios.dex.core.network.TransferSpeedCalculator()
        // Per-connection nonce for the same-account proof-of-possession exchange. Handler
        // scoped: no shared map, nothing for another peer to read or replay.
        var identityNonce: ByteArray? = null
        // One-time latch so paused mirror traffic cannot flood the log while it is dropped.
        var pausedTrafficLogged = false
        // One-time latch ensuring post-trust actions (`hello-caps`, offline queue drain,
        // laptop battery telemetry, WAN address push) execute once per trust upgrade.
        var trustUpgradeHooksRan = false

        fun resolvePeerAlias(fp: String): String {
            val discovered = org.koin.core.context.GlobalContext.getOrNull()
                ?.getOrNull<com.dexstudios.dex.core.network.DiscoveryEngine>()
                ?.devices?.value?.get(fp)?.info?.alias
            return discovered?.takeIf { it.isNotBlank() } ?: alias?.takeIf { it.isNotBlank() } ?: "Paired Device"
        }

        suspend fun runPostTrustHooks(fp: String) {
            if (trustUpgradeHooksRan) return
            trustUpgradeHooksRan = true

            // 1. Immediate capability negotiation (`hello-caps`) on trusted session connect/upgrade.
            WebSocketConnectionManager.sendToTrusted(fp, buildLocalHelloCapsFrame(services.capabilityRegistry))

            // 2. Async post-trust work: WAN public-address push, offline queue auto-drain, laptop telemetry.
            launch {
                if (publicAddressService != null) {
                    val address = runCatching { publicAddressService.publicAddress() }.getOrNull()
                    if (!address.isNullOrBlank()) {
                        WebSocketConnectionManager.sendToTrusted(
                            fp,
                            ProtocolEnvelope.envelopeOf(MessageTypes.PUBLIC_ADDRESS) {
                                put(FieldNames.ADDRESS, address)
                            },
                        )
                    }
                }
                runCatching {
                    services.offlineQueueCoordinator?.onPeerConnected(fp, viaWan = false)
                }.onFailure {
                    Logger.w("Offline queue drain failed for $fp: ${it.message}")
                }
                runCatching {
                    services.batteryMonitorService?.pushLocalTelemetry(fp)
                }
            }
        }

        if (!fingerprint.isNullOrBlank()) {
            val (trusted, identityToken) = resolveHandshakeTrust(fingerprint, token)
            // Hijack guard: an active session for this fingerprint is never silently replaced
            registered = WebSocketConnectionManager.register(fingerprint, this, trusted, identityToken)
            if (!registered) {
                close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "fingerprint already connected"))
                return@webSocket
            }

            val discovery = org.koin.core.context.GlobalContext.getOrNull()
                ?.getOrNull<com.dexstudios.dex.core.network.DiscoveryEngine>()
            if (discovery != null) {
                val existing = discovery.devices.value[fingerprint]
                val remoteIp = call.request.local.remoteHost
                if (existing == null) {
                    val newDevice = com.dexstudios.dex.core.network.DiscoveredDevice(
                        ip = remoteIp,
                        info = com.dexstudios.dex.core.network.RegisterDto(
                            alias = alias?.ifBlank { "Phone" } ?: "Phone",
                            version = "2.0",
                            deviceModel = deviceModel,
                            deviceType = deviceType,
                            fingerprint = fingerprint,
                            port = com.dexstudios.dex.core.network.DeXPorts.HTTPS,
                            protocol = "https",
                            download = false,
                        ),
                        viaWan = false,
                    )
                    discovery.addDevice(newDevice)
                } else if (!alias.isNullOrBlank() && existing.info.alias.isBlank()) {
                    discovery.addDevice(existing.copy(info = existing.info.copy(alias = alias)))
                }
            }

            Logger.i("WebSocket connection established: ${call.request.local.remoteHost} (FP: $fingerprint, trusted: $trusted)")

            if (trusted) {
                runPostTrustHooks(fingerprint)
            } else {
                // Untrusted sessions get one chance to prove they share our Google account:
                // we challenge; they answer HMAC(nonce, googleSub). The sub itself never
                // travels — a third party learns only "same account or not" about the PAIR.
                val mySub = org.koin.core.context.GlobalContext.getOrNull()
                    ?.getOrNull<com.dexstudios.dex.core.network.DeviceConfig>()
                    ?.googleSub
                    .orEmpty()
                if (mySub.isNotEmpty()) {
                    val nonce = ByteArray(32).also { wsThreadLocalRandom.get().nextBytes(it) }
                    identityNonce = nonce
                    WebSocketConnectionManager.sendRequest(
                        fingerprint,
                        ProtocolEnvelope.envelopeOf(MessageTypes.IDENTITY_CHALLENGE) {
                            put(FieldNames.NONCE, java.util.Base64.getEncoder().encodeToString(nonce))
                        },
                    )
                }
            }
        } else {
            Logger.i("WebSocket connection established: ${call.request.local.remoteHost} (no fingerprint)")
        }

        try {
            incoming.consumeEach { frame ->
                if (frame is Frame.Text) {
                    val text = frame.readText()
                    try {
                        val envelope = ProtocolEnvelope.decode(text)
                        val type = envelope?.type
                        val dataObj = envelope?.data

                        when (type) {
                            MessageTypes.LIST_SHARED_FOLDERS_REPLY,
                            MessageTypes.BROWSE_REPLY,
                            MessageTypes.GRANT_SHARED_FOLDER_REPLY,
                            MessageTypes.GRANT_REPLY,
                            MessageTypes.PULL_REPLY,
                            MessageTypes.REPLY,
                            -> {
                                // Replies settle requests WE opened against a peer we already
                                // trust; an untrusted session must never be able to resolve them
                                // (that would let any LAN peer answer another device's request,
                                // e.g. forge a browse-reply or a pull-reply).
                                if (!isTrustedSession(fingerprint)) {
                                    logIgnored(type, fingerprint)
                                } else {
                                    val reqId = dataObj?.get(FieldNames.REQUEST_ID)?.jsonPrimitive?.content
                                    if (reqId != null) {
                                        DexRequestStore.completeRequest(reqId, dataObj)
                                    }
                                }
                            }

                            MessageTypes.PAIR_REQUEST -> {
                                if (fingerprint != null) {
                                    // Enforce Free vs Pro Multi-Device / PC-to-PC policy before issuing a PIN offer.
                                    val policy = services.multiDevicePolicy
                                    if (policy != null) {
                                        val localRole = PeerDeviceRole.fromWire(null, localDeviceRole())
                                        val remoteRole = PeerDeviceRole.fromWire(deviceType)
                                        val verdict = policy.evaluatePairingAllowed(
                                            localRole = localRole,
                                            remoteRole = remoteRole,
                                            currentPairedFingerprints = AuthState.pairedFingerprints.value,
                                            targetFingerprint = fingerprint,
                                        )
                                        if (verdict is MultiDeviceDecision.UpgradeRequired) {
                                            Logger.i("Blocked pair-request from $fingerprint ($remoteRole): ${verdict.reason}")
                                            return@consumeEach
                                        }
                                    }
                                    // Pairing is interactive consent, not a passive alert: it must
                                    // work regardless of Do Not Disturb. DND mutes the tray
                                    // notification (DesktopPlatformEngine), never the flow itself.
                                    val deviceConfig = org.koin.core.context.GlobalContext.get().get<com.dexstudios.dex.core.network.DeviceConfig>()
                                    val ip = call.request.local.remoteHost
                                    // Resolve the peer's advertised alias so the pairing panel can
                                    // title itself "Pairing with {alias}" without a second lookup.
                                    val peerAlias = org.koin.core.context.GlobalContext.getOrNull()
                                        ?.getOrNull<com.dexstudios.dex.core.network.DiscoveryEngine>()
                                        ?.devices?.value?.get(fingerprint)?.info?.alias.orEmpty()
                                    val pin = pairingEngine.handleInboundPairingRequest(ip, fingerprint, peerAlias)
                                    val promptJson = ProtocolEnvelope.envelopeOf(MessageTypes.PAIR_PROMPT) {
                                        put(FieldNames.PIN, pin)
                                        put(FieldNames.ALIAS, deviceConfig.alias.ifBlank { "DeX Desktop" })
                                        put(FieldNames.FINGERPRINT, deviceConfig.fingerprint)
                                    }
                                    WebSocketConnectionManager.sendRequest(fingerprint, promptJson)
                                }
                            }

                            MessageTypes.PAIR_RESPONSE -> {
                                val accepted = dataObj?.get(FieldNames.ACCEPTED)?.jsonPrimitive?.content?.toBoolean() == true
                                val claimedPin = dataObj?.get(FieldNames.PIN)?.jsonPrimitive?.contentOrNull
                                val verifiedByPin = accepted && fingerprint != null &&
                                    !claimedPin.isNullOrBlank() &&
                                    pairingEngine.verifyInboundPin(fingerprint, claimedPin)
                                when {
                                    // Peer proved knowledge of the displayed PIN: grant trust,
                                    // persist BOTH sides (we store a freshly minted pairing
                                    // token and hand it back so the peer can store it too),
                                    // and upgrade the session so prompts flow immediately.
                                    verifiedByPin -> {
                                        val pairToken = grantPairing(fingerprint)
                                        WebSocketConnectionManager.sendRequest(
                                            fingerprint,
                                            ProtocolEnvelope.envelopeOf(MessageTypes.PAIR_ACCEPTED) {
                                                put(FieldNames.TOKEN, pairToken)
                                                put(
                                                    FieldNames.FINGERPRINT,
                                                    org.koin.core.context.GlobalContext.get()
                                                        .get<com.dexstudios.dex.core.network.DeviceConfig>().fingerprint,
                                                )
                                            },
                                        )
                                        pairingEngine.handlePairResponse(fingerprint, true)
                                        runPostTrustHooks(fingerprint)
                                    }

                                    // Peer explicitly rejected the pairing offer
                                    !accepted -> {
                                        pairingEngine.handlePairResponse(fingerprint, false)
                                    }

                                    // Trust assertion without PIN proof or with unverified PIN is never persisted;
                                    // the desktop user can still grant access manually via the pairing panel,
                                    // unless maximum failed attempts locked out the offer.
                                    else -> {
                                        Logger.i("Rejected automatic pair-response from $fingerprint: PIN not proven")
                                    }
                                }
                            }

                            /*
                             * Answer to our identity-challenge: HMAC(nonce, googleSub) proves the
                             * peer holds our Google account ID without it ever crossing the wire.
                             * Session-scoped auto-trust; pairing persistence stays explicit.
                             */
                            MessageTypes.IDENTITY_PROOF -> {
                                val mac = dataObj?.get(FieldNames.MAC)?.jsonPrimitive?.contentOrNull
                                val nonce = identityNonce
                                if (fingerprint != null && mac != null && nonce != null &&
                                    !WebSocketConnectionManager.isTrusted(fingerprint)
                                ) {
                                    val deviceConfig = org.koin.core.context.GlobalContext.get()
                                        .get<com.dexstudios.dex.core.network.DeviceConfig>()
                                    val expected = hmacSha256(deviceConfig.googleSub, nonce)
                                    val presented = runCatching {
                                        java.util.Base64.getDecoder().decode(mac)
                                    }.getOrNull()
                                    if (presented != null && presented.size == expected.size &&
                                        java.security.MessageDigest.isEqual(presented, expected)
                                    ) {
                                        identityNonce = null
                                        WebSocketConnectionManager.markTrusted(fingerprint, deviceConfig.googleSub)
                                        Logger.i("Same-account identity proven for FP: $fingerprint")
                                        val serverMac = hmacSha256(
                                            deviceConfig.googleSub,
                                            "server:".encodeToByteArray() + nonce,
                                        )
                                        WebSocketConnectionManager.sendToTrusted(
                                            fingerprint,
                                            ProtocolEnvelope.envelopeOf(MessageTypes.TRUST_CHECK) {
                                                put(FieldNames.IS_TRUSTED, true)
                                                put(FieldNames.FINGERPRINT, deviceConfig.fingerprint)
                                                put(FieldNames.MAC, java.util.Base64.getEncoder().encodeToString(serverMac))
                                            },
                                        )
                                        runPostTrustHooks(fingerprint)
                                    }
                                }
                            }

                            /*
                             * Peer-initiated revocation: the connected device asks us to forget
                             * ITSELF. Only the owner of the live session may revoke its own
                             * entry — never an arbitrary third fingerprint.
                             */
                            MessageTypes.UNPAIR -> {
                                if (fingerprint != null) {
                                    DeviceManager.removePairedFingerprint(fingerprint)
                                    WebSocketConnectionManager.markUntrusted(fingerprint)
                                    services.capabilityRegistry?.removePeer(fingerprint)
                                    services.batteryMonitorService?.onPeerDisconnected(fingerprint)
                                    services.mediaContinuityService?.onPeerDisconnected(fingerprint)
                                    services.notificationMirrorService?.onPeerDisconnected(fingerprint)
                                    trustUpgradeHooksRan = false
                                    pairingEngine.reset()
                                    Logger.i("Peer $fingerprint revoked its pairing; local trust removed")
                                }
                            }

                            MessageTypes.PIN_DIGIT_ENTERED -> {
                                // The binding is enforced INSIDE the engine: only the peer that
                                // owns the pending offer may drive the PIN panel, so an
                                // unrelated session cannot spoof or blank the digit counter.
                                val count = dataObj?.get(FieldNames.DIGIT_COUNT)?.jsonPrimitive?.content?.toIntOrNull() ?: 0
                                pairingEngine.handlePinDigitEntered(fingerprint, count)
                            }

                            MessageTypes.PULL_PROGRESS -> {
                                // Pull progress is dashboard state for the peer we are pulling
                                // from; an untrusted session must not be able to rewrite it.
                                if (!isTrustedSession(fingerprint)) {
                                    logIgnored(type, fingerprint)
                                    return@consumeEach
                                }
                                val reqId = dataObj?.get(FieldNames.REQUEST_ID)?.jsonPrimitive?.content
                                if (reqId != null) {
                                    val state = dataObj[FieldNames.STATE]?.jsonPrimitive?.contentOrNull ?: FieldNames.STATE_RUNNING
                                    val doneFiles = dataObj[FieldNames.DONE_FILES]?.jsonPrimitive?.intOrNull ?: 0
                                    val totalFiles = dataObj[FieldNames.TOTAL_FILES]?.jsonPrimitive?.intOrNull ?: 0
                                    val sentBytes = dataObj[FieldNames.SENT_BYTES]?.jsonPrimitive?.longOrNull ?: 0L
                                    val totalBytes = dataObj[FieldNames.TOTAL_BYTES]?.jsonPrimitive?.longOrNull ?: 0L
                                    val currentFile = dataObj[FieldNames.CURRENT_FILE]?.jsonPrimitive?.contentOrNull.orEmpty()
                                    val speedSample = pullSpeedCalc.sample(sentBytes, totalBytes)
                                    val explorer = org.koin.core.context.GlobalContext.get()
                                        .get<com.dexstudios.dex.core.network.services.FileExplorerService>()
                                    val current = explorer.pullProgress.value

                                    // Guard against out-of-order or stale progress reports from superseded requests
                                    if (current.isPulling && current.requestId.isNotBlank() && current.requestId != reqId) {
                                        Logger.w("Ignoring stale pull-progress frame for request $reqId (active: ${current.requestId})")
                                    } else {
                                        val isDone = state == FieldNames.STATE_DONE
                                        val isCancelled = state == FieldNames.STATE_CANCELLED
                                        val isFailed = state == FieldNames.STATE_FAILED
                                        explorer.updatePullProgress(
                                            current.copy(
                                                requestId = reqId,
                                                activeFileName = currentFile.ifEmpty { current.activeFileName },
                                                completedFiles = doneFiles,
                                                totalFiles = totalFiles,
                                                bytesTransferred = sentBytes,
                                                totalBytes = totalBytes,
                                                progress = if (totalBytes > 0) sentBytes.toFloat() / totalBytes else current.progress,
                                                speedBps = speedSample.speedBps,
                                                etaSeconds = speedSample.etaSeconds,
                                                isPulling = state == FieldNames.STATE_RUNNING,
                                                isDone = isDone,
                                                isCancelled = isCancelled,
                                                isFailed = isFailed,
                                                fingerprint = fingerprint ?: current.fingerprint,
                                            ),
                                        )
                                    }
                                }
                            }

                            // ---- Phone-role requests this PC must answer for phone-to-phone ----

                            /*
                             * The phone asks which same-email devices are online so it can offer
                             * direct NAT-punched transfers. Membership is derived from the identity
                             * each connected session PROVED at handshake — never from client claims.
                             */
                            MessageTypes.DEVICE_ROSTER -> if (isTrustedSession(fingerprint)) {
                                handleDeviceRosterRequest(fingerprint)
                            } else {
                                logIgnored(type, fingerprint)
                            }

                            /* Punch rendezvous: answer with the target's last registered endpoint. */
                            MessageTypes.RESOLVE_ENDPOINT -> handleResolveEndpoint(fingerprint, dataObj)

                            /* Announce the sender's endpoint to the punch target. */
                            MessageTypes.PEER_ENDPOINT -> if (isTrustedSession(fingerprint)) {
                                handlePeerEndpointAnnounce(fingerprint, dataObj)
                            } else {
                                // An untrusted peer must not be able to inject a bogus punch
                                // endpoint into a trusted target's rendezvous.
                                logIgnored(type, fingerprint)
                            }

                            /*
                             * Trust desync check: the phone asserts what it believes; we answer with
                             * the authoritative view so it can downgrade stale trust.
                             */
                            MessageTypes.TRUST_CHECK -> handleTrustCheck(fingerprint, dataObj)

                            /*
                             * A->PC->B fallback: files already uploaded here under sessionId;
                             * verify arrival, host them, push a prompt to the target.
                             */
                            MessageTypes.RELAY_TRANSFER -> if (isTrustedSession(fingerprint)) {
                                handleRelayTransfer(fingerprint, dataObj)
                            } else {
                                // Relay orchestration moves files toward a THIRD device, so the
                                // requester must be a proven session — otherwise any LAN peer
                                // could have the PC push staged files at a trusted target.
                                logIgnored(type, fingerprint)
                            }

                            // ---- Play-Store-safe view-only Screen Mirroring (Phase 8, trust-gated) ----
                            MessageTypes.MIRROR_START, MessageTypes.MIRROR_CONFIG, MessageTypes.MIRROR_STOP -> {
                                if (PausedFeatures.isPaused(PausedFeatures.SCREEN_MIRROR)) {
                                    if (!pausedTrafficLogged) {
                                        pausedTrafficLogged = true
                                        Logger.i("Dropping mirror traffic — ${PausedFeatures.pauseNotice(PausedFeatures.SCREEN_MIRROR)}")
                                    }
                                } else if (!isTrustedSession(fingerprint)) {
                                    logIgnored(type, fingerprint)
                                } else {
                                    when (type) {
                                        MessageTypes.MIRROR_START -> {
                                            Logger.i("Mirror stream started by trusted peer $fingerprint")
                                        }

                                        MessageTypes.MIRROR_CONFIG -> {
                                            val decoded = dataObj?.let { ProtocolEnvelope.decodePayload<MirrorConfigPayload>(it) }
                                            val width = (decoded?.width ?: dataObj?.get(FieldNames.WIDTH)?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 720).coerceIn(64, 4096)
                                            val height = (decoded?.height ?: dataObj?.get(FieldNames.HEIGHT)?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 1280).coerceIn(64, 4096)
                                            val fps = (decoded?.fps ?: dataObj?.get(FieldNames.FPS)?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 30).coerceIn(1, 120)
                                            mirrorEngine.updateStreamConfig(
                                                MirrorConfig(
                                                    width = width,
                                                    height = height,
                                                    fps = fps,
                                                    quicStreamPort = decoded?.quicStreamPort,
                                                    codec = decoded?.codec ?: FieldNames.CODEC_H264,
                                                    audioEnabled = decoded?.audioEnabled == true,
                                                    audioCodec = decoded?.audioCodec,
                                                    bitrateBps = decoded?.bitrateBps,
                                                ),
                                            )
                                            Logger.i("Mirror stream config updated: ${width}x$height @ ${fps}fps (codec=${decoded?.codec ?: FieldNames.CODEC_H264})")
                                        }

                                        MessageTypes.MIRROR_STOP -> {
                                            mirrorEngine.stop()
                                            Logger.i("Mirror stream stopped by peer $fingerprint")
                                        }
                                    }
                                }
                            }

                            // ---- Capability Negotiation (TRUSTED ONLY) ----
                            MessageTypes.HELLO_CAPS -> {
                                if (!isTrustedSession(fingerprint)) {
                                    logIgnored(type, fingerprint)
                                    return@consumeEach
                                }
                                val payload = dataObj?.let { ProtocolEnvelope.decodePayload<HelloCapsPayload>(it) }
                                if (fingerprint != null && payload != null) {
                                    services.capabilityRegistry?.recordRemoteHello(fingerprint, payload)
                                    Logger.i("Recorded hello-caps from $fingerprint (${payload.capabilities.size} caps, role=${payload.deviceRole})")
                                }
                            }

                            // ---- Two-Way Telemetry & Battery Alerts (TRUSTED ONLY) ----
                            MessageTypes.TELEMETRY -> {
                                // Battery/Wi-Fi telemetry is discovery state attributed to a
                                // fingerprint, so it is only accepted from a proven session.
                                if (!isTrustedSession(fingerprint)) {
                                    logIgnored(type, fingerprint)
                                    return@consumeEach
                                }
                                val payload = dataObj?.let { ProtocolEnvelope.decodePayload<TelemetryPayload>(it) }
                                val battery = payload?.battery ?: dataObj?.get(FieldNames.BATTERY)?.jsonPrimitive?.contentOrNull?.toIntOrNull()
                                val isCharging = payload?.isCharging ?: dataObj?.get(FieldNames.IS_CHARGING)?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull()
                                val wifiSsid = payload?.wifiSsid ?: dataObj?.get(FieldNames.WIFI_SSID)?.jsonPrimitive?.contentOrNull
                                if (fingerprint != null) {
                                    val discovery = org.koin.core.context.GlobalContext.getOrNull()
                                        ?.getOrNull<com.dexstudios.dex.core.network.DiscoveryEngine>()
                                    discovery?.updateTelemetry(fingerprint, battery, isCharging, wifiSsid)
                                    if (payload != null) {
                                        services.batteryMonitorService?.onRemoteTelemetry(
                                            senderFingerprint = fingerprint,
                                            senderAlias = resolvePeerAlias(fingerprint),
                                            payload = payload,
                                        )
                                    }
                                }
                            }

                            // ---- Clipboard Hub v2 + Legacy Clipboard (TRUSTED ONLY) ----
                            MessageTypes.CLIPBOARD_PUSH -> {
                                if (!isTrustedSession(fingerprint)) {
                                    logIgnored(type, fingerprint)
                                    return@consumeEach
                                }
                                val payload = dataObj?.let { ProtocolEnvelope.decodePayload<ClipboardPushPayload>(it) }
                                if (fingerprint != null && payload != null) {
                                    val hub = services.clipboardHubService
                                    if (hub != null) {
                                        hub.handleInboundPush(fingerprint, resolvePeerAlias(fingerprint), payload)
                                    } else if (!payload.sensitive && payload.kind.equals(FieldNames.KIND_TEXT, ignoreCase = true)) {
                                        val clipText = payload.text
                                        if (!clipText.isNullOrBlank()) {
                                            com.dexstudios.dex.core.network.ClipboardSyncState.applyRemoteText(clipText)
                                            com.dexstudios.dex.core.network.ClipboardSyncState.emitReceived(clipText)
                                        }
                                    }
                                }
                            }

                            MessageTypes.SET_CLIPBOARD -> {
                                // The desktop system clipboard is a LOCAL side effect, so only a
                                // session that proved trust (paired token, same-account proof or
                                // PIN) may write to it. Untrusted sockets exist solely to run the
                                // pairing handshake — without this gate any LAN peer could
                                // replace the user's clipboard at will.
                                if (!isTrustedSession(fingerprint)) {
                                    logIgnored(type, fingerprint)
                                    return@consumeEach
                                }
                                val clipText = dataObj?.get(FieldNames.TEXT)?.jsonPrimitive?.contentOrNull
                                if (fingerprint != null && !clipText.isNullOrBlank()) {
                                    try {
                                        val hub = services.clipboardHubService
                                        if (hub != null) {
                                            hub.handleInboundLegacyText(fingerprint, resolvePeerAlias(fingerprint), clipText)
                                        } else {
                                            // Route through the shared domain use case (plan 029): the
                                            // write AND the echo-guard marking must both happen there,
                                            // or the AWT change listener bounces this text right back.
                                            com.dexstudios.dex.core.network.ClipboardSyncState.applyRemoteText(clipText)
                                            com.dexstudios.dex.core.network.ClipboardSyncState.emitReceived(clipText)
                                        }
                                        Logger.i("Clipboard text synced via WebSocket from $fingerprint")
                                    } catch (e: Exception) {
                                        Logger.i("Failed to set desktop clipboard text from $fingerprint: ${e.message}")
                                    }
                                }
                            }

                            // ---- Full Handoff (TRUSTED ONLY + strict scheme allowlist) ----
                            MessageTypes.HANDOFF_OPEN -> {
                                if (!isTrustedSession(fingerprint)) {
                                    logIgnored(type, fingerprint)
                                    return@consumeEach
                                }
                                val payload = dataObj?.let { ProtocolEnvelope.decodePayload<HandoffOpenPayload>(it) }
                                if (fingerprint != null && payload != null) {
                                    services.handoffService?.handleInboundHandoff(
                                        senderFingerprint = fingerprint,
                                        senderAlias = resolvePeerAlias(fingerprint),
                                        payload = payload,
                                    )
                                }
                            }

                            // ---- Phone Notifications & Walk-Away Proximity (TRUSTED ONLY) ----
                            MessageTypes.NOTIF_POST -> {
                                if (!isTrustedSession(fingerprint)) {
                                    logIgnored(type, fingerprint)
                                    return@consumeEach
                                }
                                val payload = dataObj?.let { ProtocolEnvelope.decodePayload<NotifPostPayload>(it) }
                                if (fingerprint != null && payload != null) {
                                    services.notificationMirrorService?.handleNotifPost(fingerprint, payload)
                                }
                            }

                            MessageTypes.NOTIF_UPDATE -> {
                                if (!isTrustedSession(fingerprint)) {
                                    logIgnored(type, fingerprint)
                                    return@consumeEach
                                }
                                val payload = dataObj?.let { ProtocolEnvelope.decodePayload<NotifPostPayload>(it) }
                                if (fingerprint != null && payload != null) {
                                    services.notificationMirrorService?.handleNotifUpdate(fingerprint, payload)
                                }
                            }

                            MessageTypes.NOTIF_DISMISS -> {
                                if (!isTrustedSession(fingerprint)) {
                                    logIgnored(type, fingerprint)
                                    return@consumeEach
                                }
                                val payload = dataObj?.let { ProtocolEnvelope.decodePayload<NotifDismissPayload>(it) }
                                if (payload != null) {
                                    services.notificationMirrorService?.handleRemoteDismiss(payload)
                                }
                            }

                            MessageTypes.NOTIF_REPLY -> {
                                if (!isTrustedSession(fingerprint)) {
                                    logIgnored(type, fingerprint)
                                    return@consumeEach
                                }
                                val payload = dataObj?.let { ProtocolEnvelope.decodePayload<NotifReplyPayload>(it) }
                                if (fingerprint != null && payload != null) {
                                    services.notificationMirrorService?.handleInboundReply(fingerprint, payload)
                                }
                            }

                            MessageTypes.NOTIF_HOLD_STATE -> {
                                if (!isTrustedSession(fingerprint)) {
                                    logIgnored(type, fingerprint)
                                    return@consumeEach
                                }
                                val payload = dataObj?.let { ProtocolEnvelope.decodePayload<NotifHoldStatePayload>(it) }
                                if (payload != null) {
                                    services.notificationMirrorService?.handleInboundHoldState(payload)
                                }
                            }

                            MessageTypes.PROXIMITY_STATE -> {
                                if (!isTrustedSession(fingerprint)) {
                                    logIgnored(type, fingerprint)
                                    return@consumeEach
                                }
                                val payload = dataObj?.let { ProtocolEnvelope.decodePayload<ProximityStatePayload>(it) }
                                if (fingerprint != null && payload != null) {
                                    services.notificationMirrorService?.handleProximityState(fingerprint, payload)
                                }
                            }

                            // ---- PC Camera Roll & Auto Photo Backup (TRUSTED ONLY) ----
                            MessageTypes.PHOTOS_LIST -> {
                                if (!isTrustedSession(fingerprint)) {
                                    logIgnored(type, fingerprint)
                                    return@consumeEach
                                }
                                val payload = dataObj?.let { ProtocolEnvelope.decodePayload<PhotosListRequestPayload>(it) }
                                if (fingerprint != null && payload != null) {
                                    services.photoGalleryService?.handleInboundListRequest(fingerprint, payload)
                                }
                            }

                            MessageTypes.PHOTOS_LIST_REPLY -> {
                                if (!isTrustedSession(fingerprint)) {
                                    logIgnored(type, fingerprint)
                                    return@consumeEach
                                }
                                val payload = dataObj?.let { ProtocolEnvelope.decodePayload<PhotosListReplyPayload>(it) }
                                if (payload != null) {
                                    services.photoGalleryService?.handlePhotosListReply(payload)
                                }
                            }

                            MessageTypes.PHOTOS_THUMBS -> {
                                if (!isTrustedSession(fingerprint)) {
                                    logIgnored(type, fingerprint)
                                    return@consumeEach
                                }
                                val payload = dataObj?.let { ProtocolEnvelope.decodePayload<PhotosThumbsRequestPayload>(it) }
                                if (fingerprint != null && payload != null) {
                                    services.photoGalleryService?.handleInboundThumbsRequest(fingerprint, payload)
                                }
                            }

                            MessageTypes.PHOTOS_BACKUP_MANIFEST -> {
                                if (!isTrustedSession(fingerprint)) {
                                    logIgnored(type, fingerprint)
                                    return@consumeEach
                                }
                                val payload = dataObj?.let { ProtocolEnvelope.decodePayload<PhotosBackupManifestPayload>(it) }
                                if (fingerprint != null && payload != null) {
                                    services.photoBackupService?.handleBackupManifest(fingerprint, payload)
                                }
                            }

                            MessageTypes.PHOTOS_BACKUP_ACK -> {
                                if (!isTrustedSession(fingerprint)) {
                                    logIgnored(type, fingerprint)
                                    return@consumeEach
                                }
                                val payload = dataObj?.let { ProtocolEnvelope.decodePayload<PhotosBackupAckPayload>(it) }
                                if (fingerprint != null && payload != null) {
                                    services.photoBackupService?.handleInboundBackupAck(fingerprint, payload)
                                }
                            }

                            // ---- Two-Way Media Controls & Pro Play on Phone (TRUSTED ONLY) ----
                            MessageTypes.MEDIA_STATE -> {
                                if (!isTrustedSession(fingerprint)) {
                                    logIgnored(type, fingerprint)
                                    return@consumeEach
                                }
                                val payload = dataObj?.let { ProtocolEnvelope.decodePayload<MediaStatePayload>(it) }
                                if (fingerprint != null && payload != null) {
                                    services.mediaContinuityService?.handleInboundMediaState(fingerprint, payload)
                                }
                            }

                            MessageTypes.MEDIA_COMMAND -> {
                                if (!isTrustedSession(fingerprint)) {
                                    logIgnored(type, fingerprint)
                                    return@consumeEach
                                }
                                val payload = dataObj?.let { ProtocolEnvelope.decodePayload<MediaCommandPayload>(it) }
                                if (fingerprint != null && payload != null) {
                                    services.mediaContinuityService?.handleInboundMediaCommand(fingerprint, payload)
                                }
                            }

                            MessageTypes.PLAY_ON_PHONE_OFFER -> {
                                if (!isTrustedSession(fingerprint)) {
                                    logIgnored(type, fingerprint)
                                    return@consumeEach
                                }
                                val payload = dataObj?.let { ProtocolEnvelope.decodePayload<PlayOnPhoneOfferPayload>(it) }
                                if (fingerprint != null && payload != null) {
                                    services.mediaContinuityService?.handleInboundPlayOnPhoneOffer(fingerprint, payload)
                                }
                            }

                            MessageTypes.PLAY_ON_PHONE_START -> {
                                if (!isTrustedSession(fingerprint)) {
                                    logIgnored(type, fingerprint)
                                    return@consumeEach
                                }
                                val payload = dataObj?.let { ProtocolEnvelope.decodePayload<PlayOnPhoneStartPayload>(it) }
                                if (fingerprint != null && payload != null) {
                                    services.mediaContinuityService?.handleInboundPlayOnPhoneStart(fingerprint, payload)
                                }
                            }

                            MessageTypes.CALL_STATE -> {
                                // Incoming call alerts trigger critical overlays and ringtones on
                                // the desktop — strictly restricted to sessions that proved trust.
                                if (!isTrustedSession(fingerprint)) {
                                    logIgnored(type, fingerprint)
                                    return@consumeEach
                                }
                                val fp = fingerprint ?: return@consumeEach
                                val callId = dataObj?.get(FieldNames.CALL_ID)?.jsonPrimitive?.contentOrNull
                                val callState = CallLifecycleState.fromWire(
                                    dataObj?.get(FieldNames.CALL_STATE)?.jsonPrimitive?.contentOrNull,
                                )
                                if (!callId.isNullOrBlank() && callState != null) {
                                    val peerAlias = resolvePeerAlias(fp)
                                    val update = CallStateUpdate(
                                        callId = callId,
                                        state = callState,
                                        callerName = dataObj[FieldNames.CALLER_NAME]?.jsonPrimitive?.contentOrNull,
                                        callerNumber = dataObj[FieldNames.CALLER_NUMBER]?.jsonPrimitive?.contentOrNull,
                                        callerPhotoBase64 = dataObj[FieldNames.CALLER_PHOTO_BASE64]?.jsonPrimitive?.contentOrNull,
                                        audioRoute = CallAudioRoute.fromWire(
                                            dataObj[FieldNames.AUDIO_ROUTE]?.jsonPrimitive?.contentOrNull,
                                        ),
                                        timestampMs = dataObj[FieldNames.TIMESTAMP_MS]?.jsonPrimitive?.longOrNull,
                                    )
                                    CallSyncState.onRemoteCallState(fp, peerAlias, update)
                                    Logger.i("Call state [$callState] synced from trusted peer $fp (callId=$callId)")
                                }
                            }

                            else -> {
                                Logger.i("Unhandled WS message type: $type from FP: $fingerprint")
                            }
                        }
                    } catch (e: Exception) {
                        Logger.i("WebSocket handler error (${e::class.simpleName}): ${e.message}")
                    }
                } else if (frame is Frame.Binary) {
                    // Binary frames are the mirror stream's data plane: strictly trust-gated and
                    // size-bounded (MAX_MIRROR_FRAME_BYTES) before reaching the mirror engine.
                    if (PausedFeatures.isPaused(PausedFeatures.SCREEN_MIRROR)) {
                        if (!pausedTrafficLogged) {
                            pausedTrafficLogged = true
                            Logger.i("Dropping mirror frames — ${PausedFeatures.pauseNotice(PausedFeatures.SCREEN_MIRROR)}")
                        }
                    } else if (!isTrustedSession(fingerprint)) {
                        logIgnored("binary-frame", fingerprint)
                    } else {
                        val bytes = frame.readBytes()
                        if (bytes.size > IMirrorEngine.MAX_MIRROR_FRAME_BYTES) {
                            Logger.w("Dropped oversized mirror frame (${bytes.size} bytes) from FP: $fingerprint")
                        } else if (bytes.isNotEmpty()) {
                            mirrorEngine.receiveFrame(bytes)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Logger.i("WebSocket error: ${e.message}")
        } finally {
            if (fingerprint != null && registered) {
                // Ownership-checked: a delayed cleanup from a superseded connection must not
                // evict the newer connection that took this fingerprint's slot.
                WebSocketConnectionManager.unregister(fingerprint, this)
                if (!WebSocketConnectionManager.isConnected(fingerprint)) {
                    CallSyncState.onDeviceDisconnected(fingerprint)
                    services.capabilityRegistry?.removePeer(fingerprint)
                    services.batteryMonitorService?.onPeerDisconnected(fingerprint)
                    services.mediaContinuityService?.onPeerDisconnected(fingerprint)
                    withContext(NonCancellable) {
                        runCatching { services.notificationMirrorService?.onPeerDisconnected(fingerprint) }
                    }
                }
            }
            Logger.i("WebSocket connection closed: ${call.request.local.remoteHost} (FP: $fingerprint)")
        }
    }
}

/** Replies `device-roster` with every OTHER trusted session that shares our account identity. */
private suspend fun handleDeviceRosterRequest(requesterFingerprint: String?) {
    if (requesterFingerprint == null) return
    val koin = org.koin.core.context.GlobalContext.get()
    val deviceConfig = koin.get<com.dexstudios.dex.core.network.DeviceConfig>()
    val discovery = koin.getOrNull<com.dexstudios.dex.core.network.DiscoveryEngine>()

    val mySub = deviceConfig.googleSub.takeIf { it.isNotBlank() }

    val devices = WebSocketConnectionManager.trustedFingerprints()
        .filterNot { it == requesterFingerprint }
        .mapNotNull { fp ->
            // Roster membership requires the peer to have PROVEN our googleSub at
            // handshake or via identity-proof — never a client claim.
            val identity = WebSocketConnectionManager.holderOf(fp)?.identityToken
            val sameAccount = mySub != null && identity == mySub
            if (!sameAccount) return@mapNotNull null
            val discovered = discovery?.devices?.value?.get(fp)?.info
            RosterDeviceDto(
                fingerprint = fp,
                alias = discovered?.alias ?: "Phone",
                deviceType = discovered?.deviceType?.takeIf { it.isNotBlank() } ?: "mobile",
            )
        }

    val rosterEnvelope = buildJsonObject {
        put(FieldNames.TYPE, MessageTypes.DEVICE_ROSTER)
        put(FieldNames.DATA, Json.encodeToJsonElement(RosterDto.serializer(), RosterDto(devices)))
    }.toString()
    WebSocketConnectionManager.sendRequest(requesterFingerprint, rosterEnvelope)
}

/** Answers `resolve-endpoint` with `endpoint-info` carrying the target's registered punch endpoint. */
private suspend fun handleResolveEndpoint(callerFingerprint: String?, dataObj: JsonObject?) {
    if (callerFingerprint == null) return
    // Punch rendezvous data (other devices' ip:port) is only for proven sessions.
    if (!WebSocketConnectionManager.isTrusted(callerFingerprint)) return
    val targetFingerprint = dataObj?.get(FieldNames.TARGET_FINGERPRINT)?.jsonPrimitive?.contentOrNull ?: return

    val entry = getPunchEndpoint(targetFingerprint)
    val endpointEnvelope = buildJsonObject {
        put(FieldNames.TYPE, MessageTypes.ENDPOINT_INFO)
        put(
            FieldNames.DATA,
            Json.encodeToJsonElement(
                EndpointInfoDto.serializer(),
                EndpointInfoDto(
                    targetFingerprint = targetFingerprint,
                    ip = entry?.ip.orEmpty(),
                    port = entry?.port ?: 0,
                ),
            ),
        )
    }.toString()
    WebSocketConnectionManager.sendRequest(callerFingerprint, endpointEnvelope)
}

/** Forwards a sender's punch endpoint to the intended target so both sides race simultaneously. */
private suspend fun handlePeerEndpointAnnounce(senderFingerprint: String?, dataObj: JsonObject?) {
    if (senderFingerprint == null || dataObj == null) return
    val peerFingerprint = dataObj[FieldNames.PEER_FINGERPRINT]?.jsonPrimitive?.contentOrNull ?: return

    // The sender's original data object is forwarded verbatim inside a fresh envelope.
    val forwardEnvelope = buildJsonObject {
        put(FieldNames.TYPE, MessageTypes.PEER_ENDPOINT)
        put(FieldNames.DATA, dataObj)
    }.toString()
    WebSocketConnectionManager.sendToTrusted(peerFingerprint, forwardEnvelope)
}

/**
 * The phone reports its belief about trust for [its own] fingerprint; the PC answers with the
 * authoritative state. Auto-trusted identities are always trusted while signed in.
 */
private suspend fun handleTrustCheck(callerFingerprint: String?, dataObj: JsonObject?) {
    if (callerFingerprint == null) return
    val subjectFingerprint = dataObj?.get(FieldNames.FINGERPRINT)?.jsonPrimitive?.contentOrNull ?: callerFingerprint

    val koin = org.koin.core.context.GlobalContext.get()
    val deviceConfig = koin.get<com.dexstudios.dex.core.network.DeviceConfig>()
    val identity = WebSocketConnectionManager.holderOf(callerFingerprint)?.identityToken
    val autoTrusted = identity != null && identity == deviceConfig.googleSub
    val actuallyTrusted = autoTrusted || AuthState.pairedFingerprints.value.contains(subjectFingerprint)

    WebSocketConnectionManager.sendRequest(
        callerFingerprint,
        ProtocolEnvelope.envelopeOf(MessageTypes.TRUST_CHECK) {
            put(FieldNames.IS_TRUSTED, actuallyTrusted)
            put(FieldNames.FINGERPRINT, deviceConfig.fingerprint)
        },
    )
}

/**
 * Completes the phone-to-phone relay fallback: waits until the staged upload fully arrived,
 * then hosts those files and pushes a prepare-upload prompt at the final target. Replies
 * `relay-started` / `relay-error` to the requesting phone.
 */
private suspend fun handleRelayTransfer(requesterFingerprint: String?, dataObj: JsonObject?) {
    if (requesterFingerprint == null || dataObj == null) return
    val targetFingerprint = dataObj[FieldNames.TARGET_FINGERPRINT]?.jsonPrimitive?.contentOrNull
    val sessionId = dataObj[FieldNames.SESSION_ID]?.jsonPrimitive?.contentOrNull

    if (targetFingerprint.isNullOrBlank() || sessionId.isNullOrBlank()) {
        WebSocketConnectionManager.sendRequest(
            requesterFingerprint,
            relayReplyJson(success = false, sessionId = sessionId, targetFingerprint = targetFingerprint),
        )
        return
    }

    // Long-running orchestration must not block the WS reader loop
    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
        val delivered = RelayService.relayUploadedSession(sessionId, targetFingerprint)
        WebSocketConnectionManager.sendRequest(
            requesterFingerprint,
            relayReplyJson(success = delivered, sessionId = sessionId, targetFingerprint = targetFingerprint),
        )
    }
}

private fun relayReplyJson(success: Boolean, sessionId: String?, targetFingerprint: String?): String =
    ProtocolEnvelope.envelopeOf(if (success) MessageTypes.RELAY_STARTED else MessageTypes.RELAY_ERROR) {
        put(FieldNames.SESSION_ID, sessionId ?: "")
        put(FieldNames.TARGET_FINGERPRINT, targetFingerprint ?: "")
    }
