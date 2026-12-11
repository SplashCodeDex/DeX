package com.dexstudios.dex.network

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import com.dexstudios.dex.core.domain.capability.CapabilityRegistry
import com.dexstudios.dex.core.network.DiscoveredDevice
import com.dexstudios.dex.core.network.EndpointInfoDto
import com.dexstudios.dex.core.network.HashUtils
import com.dexstudios.dex.core.network.PausedFeatures
import com.dexstudios.dex.core.network.PeerEndpointDto
import com.dexstudios.dex.core.network.PrepareUploadRequestDto
import com.dexstudios.dex.core.network.PublicAddressDto
import com.dexstudios.dex.core.network.PullFileDto
import com.dexstudios.dex.core.network.RegisterDto
import com.dexstudios.dex.core.network.RosterDto
import com.dexstudios.dex.core.network.WallpaperState
import com.dexstudios.dex.core.network.services.BatteryMonitorService
import com.dexstudios.dex.core.network.services.ClipboardHubService
import com.dexstudios.dex.core.network.services.HandoffService
import com.dexstudios.dex.core.network.services.MediaContinuityService
import com.dexstudios.dex.core.network.services.NotificationMirrorService
import com.dexstudios.dex.core.network.services.PhotoBackupService
import com.dexstudios.dex.core.network.services.PhotoGalleryService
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
import com.dexstudios.dex.network.pairing.PairingCoordinator
import com.dexstudios.dex.notifications.DeXNotificationListenerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber
import java.util.Base64

class MessageHandler(
    private val deviceConfig: DeviceConfig,
    private val context: Context,
    private val notificationHelper: NotificationHelper,
    private val fileShareManager: FileShareManager,
    private val handlerScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val capabilityRegistry: CapabilityRegistry? = null,
    private val clipboardHubService: ClipboardHubService? = null,
    private val handoffService: HandoffService? = null,
    private val notificationMirrorService: NotificationMirrorService? = null,
    private val photoGalleryService: PhotoGalleryService? = null,
    private val photoBackupService: PhotoBackupService? = null,
    private val mediaContinuityService: MediaContinuityService? = null,
    private val batteryMonitorService: BatteryMonitorService? = null,
) {
    private val json = ProtocolEnvelope.json

    var onSendMessage: ((String) -> Unit)? = null
        set(value) {
            field = value
            pairingCoordinator = createPairingCoordinator()
        }

    /** Supplies the fingerprint of the peer the active WS socket is connected to. */
    var peerFingerprintProvider: (() -> String?)? = null

    /** Supplies the display alias of the connected peer when known. */
    var peerAliasProvider: (() -> String?)? = null

    /**
     * Client-side WS trust gate (matching Wave 2 #32):
     * When `false`, ONLY the pairing/identity handshake frames (`pair-prompt`, `pair-cancelled`,
     * `pair-accepted`, `identity-challenge`, `trust-check`, `unpair`) are allowed. All Wave 1/2
     * side-effect frames are dropped and logged.
     */
    var isPeerTrustedProvider: (() -> Boolean)? = null

    /** Invoked when the session cryptographically proves trust (`pair-accepted` or HMAC-verified `trust-check`). */
    var onSessionTrusted: ((String) -> Unit)? = null

    /** Invoked when the peer reports distrust or unpairs so [WebSocketClientService] downgrades session trust. */
    var onSessionDistrusted: ((String) -> Unit)? = null

    /** Invoked when a trusted PC requests a Camera Roll `photos-list` page. */
    var onPhotosListRequest: ((senderFingerprint: String, request: PhotosListRequestPayload) -> Unit)? = null

    /** Invoked when a trusted PC requests a `photos-thumbs` batch. */
    var onPhotosThumbsRequest: ((senderFingerprint: String, request: PhotosThumbsRequestPayload) -> Unit)? = null

    /** Invoked on trusted `mirror-start` / `mirror-stop` / `mirror-config` frames. */
    var onMirrorControl: ((type: String, config: MirrorConfigPayload?) -> Unit)? = null

    /** Invoked when a trusted PC sends a remote `call-action` (answer, decline, silence, end). */
    var onCallAction: ((callId: String, action: com.dexstudios.dex.core.domain.call.CallAction) -> Boolean)? = null

    private var pairingCoordinator: PairingCoordinator = createPairingCoordinator()

    private fun createPairingCoordinator(): PairingCoordinator = PairingCoordinator(
        deviceConfig = deviceConfig,
        context = context,
        notificationHelper = notificationHelper,
        sendMessage = { onSendMessage?.invoke(it) },
        peerFingerprintProvider = { peerFingerprintProvider?.invoke() },
        onSessionTrusted = { fp -> onSessionTrusted?.invoke(fp) },
    )

    fun clearPendingIdentityChallenge() {
        pairingCoordinator.clearPendingIdentityChallenge()
    }

    fun shutdown() {
        handlerScope.coroutineContext.cancelChildren()
    }

    private fun currentPeerFingerprint(fallbackIp: String): String = peerFingerprintProvider?.invoke()?.takeIf { it.isNotBlank() } ?: fallbackIp

    private fun currentPeerAlias(): String = peerAliasProvider?.invoke()?.takeIf { it.isNotBlank() } ?: "Paired Device"

    private inline fun <reified T> decodePayload(element: JsonElement): T? {
        val obj = element as? JsonObject ?: return null
        return ProtocolEnvelope.decodePayload<T>(obj)
    }

    fun handleMessage(text: String, senderIp: String, senderPort: Int) {
        try {
            Timber.d("Received message from $senderIp:$senderPort")
            val jsonObject = json.decodeFromString<JsonObject>(text)
            val type = jsonObject[FieldNames.TYPE]?.jsonPrimitive?.content ?: return
            val dataElement = jsonObject[FieldNames.DATA] ?: return
            val peerFp = currentPeerFingerprint(senderIp)
            val peerAlias = currentPeerAlias()

            // Strict client-side trust gate: untrusted sockets drop all Wave 1/2 side-effect frames.
            if (isPeerTrustedProvider?.invoke() == false && type !in UNTRUSTED_CLIENT_ALLOWED_TYPES) {
                Timber.w("Ignored %s from untrusted peer session FP=%s", type, peerFp)
                return
            }

            when (type) {
                MessageTypes.PAIR_PROMPT -> pairingCoordinator.handlePairPrompt(dataElement)

                MessageTypes.PAIR_CANCELLED -> pairingCoordinator.handlePairCancelled()

                MessageTypes.PAIR_ACCEPTED -> pairingCoordinator.handlePairAccepted(dataElement)

                MessageTypes.IDENTITY_CHALLENGE -> pairingCoordinator.handleIdentityChallenge(dataElement)

                MessageTypes.PREPARE_UPLOAD -> handlePrepareUpload(dataElement, senderIp)

                MessageTypes.PUBLIC_ADDRESS -> handlePublicAddress(dataElement)

                MessageTypes.ENDPOINT_INFO -> handleEndpointInfo(dataElement)

                MessageTypes.PEER_ENDPOINT -> handlePeerEndpoint(dataElement)

                MessageTypes.DEVICE_ROSTER -> handleDeviceRoster(dataElement)

                MessageTypes.TRUST_CHECK -> handleTrustCheck(dataElement)

                MessageTypes.UNPAIR -> handleUnpair(dataElement)

                MessageTypes.RELAY_STARTED -> handleRelayReply(true)

                MessageTypes.RELAY_ERROR -> handleRelayReply(false)

                MessageTypes.RELAY_OFFER -> handleRelayOffer(dataElement)

                MessageTypes.SET_CLIPBOARD -> handleSetClipboard(dataElement, peerFp, peerAlias)

                MessageTypes.WALLPAPER_UPDATED -> WallpaperState.notifyUpdated()

                MessageTypes.LIST_SHARED_FOLDERS,
                MessageTypes.BROWSE_FOLDER,
                MessageTypes.PULL_FILES,
                MessageTypes.PULL_CANCEL,
                MessageTypes.GRANT_SHARED_FOLDER,
                -> fileShareManager.handleRequest(type, dataElement as? JsonObject ?: JsonObject(emptyMap()))

                // ---- Wave 1–2 Roadmap Message Families (strictly trust-gated above) ----
                MessageTypes.HELLO_CAPS -> {
                    val payload = decodePayload<HelloCapsPayload>(dataElement)
                    if (payload != null) {
                        capabilityRegistry?.recordRemoteHello(peerFp, payload)
                    }
                }

                MessageTypes.CLIPBOARD_PUSH -> {
                    val payload = decodePayload<ClipboardPushPayload>(dataElement)
                    if (payload != null) {
                        handleClipboardPush(peerFp, peerAlias, payload)
                    }
                }

                MessageTypes.HANDOFF_OPEN -> {
                    val payload = decodePayload<HandoffOpenPayload>(dataElement)
                    if (payload != null) {
                        handoffService?.let { svc ->
                            handlerScope.launch { svc.handleInboundHandoff(peerFp, peerAlias, payload) }
                        }
                    }
                }

                MessageTypes.NOTIF_POST -> {
                    val payload = decodePayload<NotifPostPayload>(dataElement)
                    if (payload != null) {
                        notificationMirrorService?.let { svc ->
                            handlerScope.launch { svc.handleNotifPost(peerFp, payload) }
                        }
                    }
                }

                MessageTypes.NOTIF_UPDATE -> {
                    val payload = decodePayload<NotifPostPayload>(dataElement)
                    if (payload != null) {
                        notificationMirrorService?.let { svc ->
                            handlerScope.launch { svc.handleNotifUpdate(peerFp, payload) }
                        }
                    }
                }

                MessageTypes.NOTIF_DISMISS -> {
                    val payload = decodePayload<NotifDismissPayload>(dataElement)
                    if (payload != null) {
                        DeXNotificationListenerService.dismissRemote(payload.key)
                        notificationMirrorService?.let { svc ->
                            handlerScope.launch { svc.handleRemoteDismiss(payload) }
                        }
                    }
                }

                MessageTypes.NOTIF_REPLY -> {
                    val payload = decodePayload<NotifReplyPayload>(dataElement)
                    if (payload != null) {
                        DeXNotificationListenerService.replyRemote(payload)
                        notificationMirrorService?.handleInboundReply(peerFp, payload)
                    }
                }

                MessageTypes.NOTIF_HOLD_STATE -> {
                    val payload = decodePayload<NotifHoldStatePayload>(dataElement)
                    if (payload != null) {
                        notificationMirrorService?.handleInboundHoldState(payload)
                    }
                }

                MessageTypes.PROXIMITY_STATE -> {
                    val payload = decodePayload<ProximityStatePayload>(dataElement)
                    if (payload != null) {
                        notificationMirrorService?.let { svc ->
                            handlerScope.launch { svc.handleProximityState(peerFp, payload) }
                        }
                    }
                }

                MessageTypes.PHOTOS_LIST -> {
                    val payload = decodePayload<PhotosListRequestPayload>(dataElement)
                    if (payload != null) {
                        photoGalleryService?.handleInboundListRequest(peerFp, payload)
                        onPhotosListRequest?.invoke(peerFp, payload)
                    }
                }

                MessageTypes.PHOTOS_LIST_REPLY -> {
                    val payload = decodePayload<PhotosListReplyPayload>(dataElement)
                    if (payload != null) {
                        photoGalleryService?.let { svc ->
                            handlerScope.launch { svc.handlePhotosListReply(payload) }
                        }
                    }
                }

                MessageTypes.PHOTOS_THUMBS -> {
                    val payload = decodePayload<PhotosThumbsRequestPayload>(dataElement)
                    if (payload != null) {
                        photoGalleryService?.handleInboundThumbsRequest(peerFp, payload)
                        onPhotosThumbsRequest?.invoke(peerFp, payload)
                    }
                }

                MessageTypes.PHOTOS_BACKUP_MANIFEST -> {
                    val payload = decodePayload<PhotosBackupManifestPayload>(dataElement)
                    if (payload != null) {
                        photoBackupService?.let { svc ->
                            handlerScope.launch { svc.handleBackupManifest(peerFp, payload) }
                        }
                    }
                }

                MessageTypes.PHOTOS_BACKUP_ACK -> {
                    val payload = decodePayload<PhotosBackupAckPayload>(dataElement)
                    if (payload != null) {
                        photoBackupService?.handleInboundBackupAck(peerFp, payload)
                    }
                }

                MessageTypes.MEDIA_STATE -> {
                    val payload = decodePayload<MediaStatePayload>(dataElement)
                    if (payload != null) {
                        mediaContinuityService?.handleInboundMediaState(peerFp, payload)
                    }
                }

                MessageTypes.MEDIA_COMMAND -> {
                    val payload = decodePayload<MediaCommandPayload>(dataElement)
                    if (payload != null) {
                        mediaContinuityService?.let { svc ->
                            handlerScope.launch { svc.handleInboundMediaCommand(peerFp, payload) }
                        }
                    }
                }

                MessageTypes.PLAY_ON_PHONE_OFFER -> {
                    val payload = decodePayload<PlayOnPhoneOfferPayload>(dataElement)
                    if (payload != null) {
                        mediaContinuityService?.handleInboundPlayOnPhoneOffer(peerFp, payload)
                    }
                }

                MessageTypes.PLAY_ON_PHONE_START -> {
                    val payload = decodePayload<PlayOnPhoneStartPayload>(dataElement)
                    if (payload != null) {
                        mediaContinuityService?.handleInboundPlayOnPhoneStart(peerFp, payload)
                    }
                }

                MessageTypes.TELEMETRY -> {
                    val payload = decodePayload<TelemetryPayload>(dataElement)
                    if (payload != null) {
                        batteryMonitorService?.onRemoteTelemetry(peerFp, peerAlias, payload)
                    }
                }

                MessageTypes.MIRROR_START, MessageTypes.MIRROR_STOP -> {
                    if (!PausedFeatures.isPaused(PausedFeatures.SCREEN_MIRROR)) {
                        onMirrorControl?.invoke(type, null)
                    }
                }

                MessageTypes.MIRROR_CONFIG -> {
                    if (!PausedFeatures.isPaused(PausedFeatures.SCREEN_MIRROR)) {
                        val cfg = decodePayload<MirrorConfigPayload>(dataElement)
                        onMirrorControl?.invoke(type, cfg)
                    }
                }

                MessageTypes.CALL_ACTION -> {
                    val data = dataElement as? JsonObject
                    val callId = data?.get(FieldNames.CALL_ID)?.jsonPrimitive?.contentOrNull
                    val action = com.dexstudios.dex.core.domain.call.CallAction.fromWire(
                        data?.get(FieldNames.CALL_ACTION)?.jsonPrimitive?.contentOrNull,
                    )
                    if (!callId.isNullOrBlank() && action != null) {
                        val handled = onCallAction?.invoke(callId, action) == true
                        Timber.i("Call action [$action] for callId=$callId -> handled=$handled")
                    } else {
                        Timber.w("Ignored malformed call-action frame")
                    }
                }

                else -> {
                    Timber.w("Unknown message type received: $type")
                }
            }
        } catch (e: Exception) {
            Timber.e(e, "Failed to parse WebSocket message")
        }
    }

    private fun handleClipboardPush(peerFp: String, peerAlias: String, payload: ClipboardPushPayload) {
        if (payload.sensitive) {
            Timber.i("Ignored sensitive clipboard-push from %s", peerFp)
            return
        }
        val hub = clipboardHubService
        if (hub != null) {
            handlerScope.launch {
                hub.handleInboundPush(peerFp, peerAlias, payload)
            }
        } else if (payload.kind.equals(FieldNames.KIND_TEXT, ignoreCase = true)) {
            val text = payload.text
            if (!text.isNullOrBlank()) {
                applyTextToAndroidClipboard(text)
            }
        }
    }

    private fun handlePrepareUpload(dataElement: JsonElement, senderIp: String) {
        val uploadReq = json.decodeFromJsonElement<PrepareUploadRequestDto>(dataElement)
        Timber.i("Incoming prepare-upload via WebSocket from ${uploadReq.info.alias} for ${uploadReq.files.size} files")

        val dirUri = SafStorage.getDownloadsDexUri(context)

        // Pull mode: download the whole session immediately without prompt for paired/trusted peers
        val files = uploadReq.files.map { (fileId, file) -> PullFileDto(fileId, file.fileName, file.size, file.token) }
        TcpDownloadService.downloadBatch(
            context,
            senderIp,
            uploadReq.info.port,
            uploadReq.info.tcpFallbackPort,
            files,
            dirUri,
            fingerprint = uploadReq.info.fingerprint,
            sourceAlias = uploadReq.info.alias,
            quicPort = uploadReq.info.quicPort,
        )
    }

    /** The PC tells us its public IP so WAN transfers work without manual configuration.
     *  Only auto-fills when the field is blank — a manually entered address (e.g. a
     *  DDNS hostname) always wins, otherwise a dynamic IP change would silently break it. */
    private fun handlePublicAddress(dataElement: JsonElement) {
        val address = json.decodeFromJsonElement<PublicAddressDto>(dataElement).address.trim()
        if (address.isNotBlank() && deviceConfig.publicAddress.isBlank()) {
            deviceConfig.setPublicAddress(address)
            Timber.i("Auto-configured public address from PC: $address")
        } else {
            Timber.i("Ignoring auto public address (manual configuration exists or address empty)")
        }
    }

    /** The PC resolved a punch target's public endpoint — completes the sender's pending request. */
    private fun handleEndpointInfo(dataElement: JsonElement) {
        val info = json.decodeFromJsonElement<EndpointInfoDto>(dataElement)
        PunchState.pendingEndpointInfo.value?.complete(info)
        PunchState.pendingEndpointInfo.value = null
    }

    /** A peer announced it wants to punch us — remember its endpoint for the simultaneous-open. */
    private fun handlePeerEndpoint(dataElement: JsonElement) {
        val peer = json.decodeFromJsonElement<PeerEndpointDto>(dataElement)
        if (peer.ip.isNotBlank() && peer.port > 0) {
            PunchState.incomingPeerEndpoints.value += (peer.peerFingerprint to PunchEndpoint(peer.ip, peer.port))
            Timber.i("Peer endpoint announced: ${peer.peerFingerprint} at ${peer.ip}:${peer.port}")
        }
    }

    /** The PC listed our same-email devices — refresh the roster shown on the main screen. */
    private fun handleDeviceRoster(dataElement: JsonElement) {
        val roster = json.decodeFromJsonElement<RosterDto>(dataElement)
        PunchState.devices.value = roster.devices.map { d ->
            DiscoveredDevice(
                ip = "",
                info = RegisterDto(
                    alias = d.alias,
                    version = "2.0",
                    deviceModel = if (d.deviceType == "desktop") "PC" else "Phone",
                    deviceType = d.deviceType,
                    fingerprint = d.fingerprint,
                    port = 0,
                    protocol = "punch",
                    download = false,
                    identityHash = null,
                ),
                viaRoster = true,
            )
        }
        Timber.i("Roster updated: ${roster.devices.size} same-email devices")
    }

    /** The peer revoked its trust in us. Forget it locally and downgrade session trust. */
    private fun handleUnpair(dataElement: JsonElement) {
        val fingerprint = (dataElement as? JsonObject)?.get(FieldNames.FINGERPRINT)?.jsonPrimitive?.contentOrNull
        if (!fingerprint.isNullOrBlank()) {
            pairingCoordinator.clearPendingIdentityChallenge()
            capabilityRegistry?.removePeer(fingerprint)
            batteryMonitorService?.onPeerDisconnected(fingerprint)
            mediaContinuityService?.onPeerDisconnected(fingerprint)
            onSessionDistrusted?.invoke(fingerprint)
            DeviceManager.removePairedFingerprint(fingerprint)
            handlerScope.launch { notificationMirrorService?.onPeerDisconnected(fingerprint) }
            Timber.i("Peer $fingerprint requested unpair; removed from local trusted list")
        }
    }

    private fun handleTrustCheck(dataElement: JsonElement) {
        val obj = dataElement as? JsonObject ?: return
        val isTrustedByPC = obj[FieldNames.IS_TRUSTED]?.jsonPrimitive?.contentOrNull?.toBoolean() ?: false
        val fingerprint = obj[FieldNames.FINGERPRINT]?.jsonPrimitive?.contentOrNull
        val serverMac = obj[FieldNames.MAC]?.jsonPrimitive?.contentOrNull

        if (!isTrustedByPC && !fingerprint.isNullOrBlank()) {
            pairingCoordinator.clearPendingIdentityChallenge()
            onSessionDistrusted?.invoke(fingerprint)
            capabilityRegistry?.removePeer(fingerprint)
            if (AuthState.pairedFingerprints.contains(fingerprint)) {
                Timber.w("Peer $fingerprint reported we are not trusted. Downgrading local trust.")
                DeviceManager.removePairedFingerprint(fingerprint)
            }
        } else if (isTrustedByPC) {
            val trustedFp = peerFingerprintProvider?.invoke()?.takeIf { it.isNotBlank() } ?: fingerprint
            if (trustedFp.isNullOrBlank()) return

            // Upgrade an untrusted session ONLY on cryptographic mutual same-account HMAC proof
            // (`mac == Base64(HMAC-SHA256(googleSub, "server:" + nonce))`) OR existing local pairing.
            // A forged bare `trust-check { isTrusted: true }` from an unpaired peer MUST NEVER upgrade trust.
            val verifiedByServerHmac = verifyServerTrustMac(serverMac)
            val alreadyPairedLocally = AuthState.pairedFingerprints.contains(trustedFp)
            if (verifiedByServerHmac || alreadyPairedLocally) {
                if (verifiedByServerHmac) {
                    pairingCoordinator.clearPendingIdentityChallenge()
                }
                onSessionTrusted?.invoke(trustedFp)
            } else {
                Timber.w("Ignored unauthenticated trust-check=true from unpaired peer %s", trustedFp)
            }
        }
    }

    private fun verifyServerTrustMac(presentedBase64: String?): Boolean {
        val nonce = pairingCoordinator.pendingChallengeNonce ?: return false
        val sub = deviceConfig.googleSub
        if (sub.isBlank() || presentedBase64.isNullOrBlank()) return false
        val presented = runCatching { Base64.getDecoder().decode(presentedBase64) }.getOrNull() ?: return false
        val expectedBase64 = runCatching {
            HashUtils.hmacSha256Base64(sub, SERVER_MAC_PREFIX + nonce)
        }.getOrNull() ?: return false
        val expected = runCatching { Base64.getDecoder().decode(expectedBase64) }.getOrNull() ?: return false
        return constantTimeEquals(presented, expected)
    }

    private fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
        if (a.size != b.size) return false
        var diff = 0
        for (i in a.indices) {
            diff = diff or (a[i].toInt() xor b[i].toInt())
        }
        return diff == 0
    }

    /** The peer pushed legacy clipboard text over the WebSocket — apply it and record via ClipboardHubService if attached. */
    private fun handleSetClipboard(dataElement: JsonElement, senderFingerprint: String, senderAlias: String) {
        val obj = dataElement as? JsonObject ?: return
        val text = obj[FieldNames.TEXT]?.jsonPrimitive?.contentOrNull
        val imageBase64 = obj[FieldNames.IMAGE_BASE64]?.jsonPrimitive?.contentOrNull
        if (!text.isNullOrBlank()) {
            val hub = clipboardHubService
            if (hub != null) {
                handlerScope.launch {
                    hub.handleInboundLegacyText(senderFingerprint, senderAlias, text)
                }
            } else {
                applyTextToAndroidClipboard(text)
            }
            Timber.i("Clipboard text synced from peer %s", senderFingerprint)
        } else if (!imageBase64.isNullOrBlank()) {
            Timber.i("Clipboard image synced from peer %s", senderFingerprint)
        }
    }

    private fun applyTextToAndroidClipboard(text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        if (clipboard == null) {
            Timber.w("Clipboard service unavailable")
            return
        }
        ClipboardSyncState.lastIncoming = text
        clipboard.setPrimaryClip(ClipData.newPlainText("DeX", text))
    }

    /** The PC acknowledged (or failed) the relay-transfer fallback. */
    private fun handleRelayReply(success: Boolean) {
        PunchState.pendingRelay.value?.complete(success)
        PunchState.pendingRelay.value = null
    }

    /** Incoming cloud relay E2EE streaming transfer offer (Plan 032 / Option 3). */
    private fun handleRelayOffer(dataElement: JsonElement) {
        val dataObj = dataElement as? JsonObject ?: return
        val sessionId = dataObj[FieldNames.SESSION_ID]?.jsonPrimitive?.contentOrNull ?: return
        val streamToken = dataObj[FieldNames.STREAM_TOKEN]?.jsonPrimitive?.contentOrNull ?: return
        val relayUrl = dataObj[FieldNames.RELAY_URL]?.jsonPrimitive?.contentOrNull ?: return
        val fileName = dataObj[FieldNames.FILE_NAME]?.jsonPrimitive?.contentOrNull ?: "shared_file"
        val size = dataObj[FieldNames.SIZE]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L
        val fingerprint = dataObj[FieldNames.FINGERPRINT]?.jsonPrimitive?.contentOrNull ?: return
        val alias = dataObj[FieldNames.ALIAS]?.jsonPrimitive?.contentOrNull ?: "Remote Device"

        val pairedToken = DeviceManager.getPairedToken(fingerprint)
        if (pairedToken.isNullOrBlank()) {
            Timber.w("Rejecting relay offer from unpaired device $fingerprint")
            return
        }

        val dirUri = SafStorage.getDownloadsDexUri(context)
        Timber.i("Incoming WAN relay offer from $alias ($fingerprint) for $fileName ($size bytes)")

        TcpDownloadService.downloadWanRelay(
            context = context,
            sessionId = sessionId,
            streamToken = streamToken,
            relayUrl = relayUrl,
            pairedToken = pairedToken,
            fileName = fileName,
            totalBytes = size,
            destDirUri = dirUri,
            fingerprint = fingerprint,
            sourceAlias = alias,
        )
    }

    /**
     * Replies to the PC's pair-prompt. When [enteredPin] is non-empty it is echoed so the PC
     * can verify the PIN proof server-side before persisting trust; a null/empty pin (timeout,
     * cancel, or the already-paired auto-accept path) means the PC will require explicit
     * user consent on its pairing panel instead.
     */
    fun sendPairResponse(accepted: Boolean, enteredPin: String? = null) {
        pairingCoordinator.sendPairResponse(accepted, enteredPin)
    }

    /** Emits live keystroke telemetry so the desktop pairing UI can highlight matching digits in real time. */
    fun sendPinDigitEntered(digitCount: Int) {
        pairingCoordinator.sendPinDigitEntered(digitCount)
    }

    companion object {
        private val SERVER_MAC_PREFIX = "server:".encodeToByteArray()

        internal val UNTRUSTED_CLIENT_ALLOWED_TYPES = setOf(
            MessageTypes.PAIR_PROMPT,
            MessageTypes.PAIR_CANCELLED,
            MessageTypes.PAIR_ACCEPTED,
            MessageTypes.IDENTITY_CHALLENGE,
            MessageTypes.TRUST_CHECK,
            MessageTypes.UNPAIR,
        )
    }
}
