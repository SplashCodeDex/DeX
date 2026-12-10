package com.dexstudios.dex.core.network.services

import co.touchlab.kermit.Logger
import com.dexstudios.dex.core.data.NativeBridgeBindings
import com.dexstudios.dex.core.domain.capability.CapabilityRegistry
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.media.ActiveDesktopMedia
import com.dexstudios.dex.core.domain.media.PlayOnPhoneRoute
import com.dexstudios.dex.core.domain.media.PlayOnPhoneRouter
import com.dexstudios.dex.core.domain.notifications.CallMediaCoordinator
import com.dexstudios.dex.core.network.HashUtils
import com.dexstudios.dex.core.protocol.Capabilities
import com.dexstudios.dex.core.protocol.FieldNames
import com.dexstudios.dex.core.protocol.MediaCommandPayload
import com.dexstudios.dex.core.protocol.MediaStatePayload
import com.dexstudios.dex.core.protocol.MessageTypes
import com.dexstudios.dex.core.protocol.PlayOnPhoneOfferPayload
import com.dexstudios.dex.core.protocol.PlayOnPhoneStartPayload
import com.dexstudios.dex.core.protocol.ProtocolEnvelope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Port registering/unregistering a local media file for authenticated byte-range streaming. */
interface LocalMediaStreamRegistrar {
    /** Registers [localFilePath] and returns a token-scoped stream path (e.g., `/api/dex/media/stream/<token>`), or null if rejected. */
    fun registerFile(sessionId: String, localFilePath: String, mimeType: String, bearerToken: String): String?

    fun unregisterSession(sessionId: String)
}

/** Tracks an active "Play on Phone" continuity session. */
data class ActivePlayOnPhoneSession(
    val sessionId: String,
    val targetFingerprint: String,
    val mode: String,
    val title: String,
    val streamUrl: String? = null,
    val acceptedByPeer: Boolean = false,
    val sourceMuted: Boolean = false,
)

/**
 * Two-way Media Controls ("Now Playing") & Pro "Play on Phone" service (Phase 7):
 * - Exchanges `media-state` and `media-command` bidirectionally between PC and phone.
 * - Implements [CallMediaCoordinator] so [NotificationMirrorService] can pause PC media when
 *   an incoming phone call rings and resume only if DeX paused playback.
 * - Routes Pro "Play on Phone" via [PlayOnPhoneRouter] (Path 1 DRM Handoff, Path 2 local
 *   file byte-range stream over HTTP/QUIC, Path 3 live capture with PC auto-mute).
 */
class MediaContinuityService(
    private val featureGate: FeatureGate,
    private val capabilityRegistry: CapabilityRegistry? = null,
    private val handoffService: HandoffService? = null,
    private val streamRegistrar: LocalMediaStreamRegistrar? = null,
    private val bearerTokenForPeer: (String) -> String = { "" },
) : CallMediaCoordinator {
    /** Outbound WS sender (`targetFingerprint == null` broadcasts to all trusted peers). */
    @Volatile
    var outboundSender: (suspend (targetFingerprint: String?, envelopeJson: String) -> Boolean)? = null

    /** Optional local OS media controller override (defaults to [NativeBridgeBindings] on desktop). */
    @Volatile
    var localCommandHandler: (suspend (MediaCommandPayload) -> Boolean)? = null

    /** Optional local media state provider (defaults to [NativeBridgeBindings.getDesktopMediaState]). */
    @Volatile
    var localStateProvider: (() -> MediaStatePayload?)? = null

    val router: PlayOnPhoneRouter = PlayOnPhoneRouter(featureGate)

    private val _remoteMediaStates = MutableStateFlow<Map<String, MediaStatePayload>>(emptyMap())
    val remoteMediaStates: StateFlow<Map<String, MediaStatePayload>> = _remoteMediaStates.asStateFlow()

    private val _localMediaState = MutableStateFlow<MediaStatePayload?>(null)
    val localMediaState: StateFlow<MediaStatePayload?> = _localMediaState.asStateFlow()

    private val _activePlayOnPhone = MutableStateFlow<ActivePlayOnPhoneSession?>(null)
    val activePlayOnPhone: StateFlow<ActivePlayOnPhoneSession?> = _activePlayOnPhone.asStateFlow()

    private val _inboundOffers = MutableSharedFlow<Pair<String, PlayOnPhoneOfferPayload>>(extraBufferCapacity = 16)
    val inboundOffers: SharedFlow<Pair<String, PlayOnPhoneOfferPayload>> = _inboundOffers.asSharedFlow()

    private val _inboundStarts = MutableSharedFlow<Pair<String, PlayOnPhoneStartPayload>>(extraBufferCapacity = 16)
    val inboundStarts: SharedFlow<Pair<String, PlayOnPhoneStartPayload>> = _inboundStarts.asSharedFlow()

    // ---- Two-way Now Playing ----

    fun handleInboundMediaState(senderFingerprint: String, payload: MediaStatePayload) {
        if (senderFingerprint.isBlank()) return
        _remoteMediaStates.update { it + (senderFingerprint to payload) }
    }

    suspend fun publishLocalMediaState(payload: MediaStatePayload, targetFingerprint: String? = null): Boolean {
        _localMediaState.value = payload
        val frame = ProtocolEnvelope.envelopeOfPayload(MessageTypes.MEDIA_STATE, payload)
        return outboundSender?.invoke(targetFingerprint, frame) == true
    }

    /** Polls the local desktop media bridge (SMTC / macOS) and publishes `media-state` if present. */
    suspend fun pollAndPublishLocalMediaState(targetFingerprint: String? = null): MediaStatePayload? {
        val payload = localStateProvider?.invoke() ?: readNativeDesktopMediaState() ?: return null
        publishLocalMediaState(payload, targetFingerprint)
        return payload
    }

    suspend fun sendMediaCommand(targetFingerprint: String, command: MediaCommandPayload): Boolean {
        if (targetFingerprint.isBlank()) return false
        val frame = ProtocolEnvelope.envelopeOfPayload(MessageTypes.MEDIA_COMMAND, command)
        return outboundSender?.invoke(targetFingerprint, frame) == true
    }

    suspend fun handleInboundMediaCommand(senderFingerprint: String, command: MediaCommandPayload): Boolean {
        val custom = localCommandHandler
        if (custom != null) {
            return runCatching { custom(command) }.getOrDefault(false)
        }
        val nativeAction = when (command.command.lowercase()) {
            FieldNames.CMD_PLAY -> "play"
            FieldNames.CMD_PAUSE -> "pause"
            FieldNames.CMD_TOGGLE -> "toggle_play_pause"
            FieldNames.CMD_NEXT -> "next"
            FieldNames.CMD_PREVIOUS -> "previous"
            FieldNames.CMD_SEEK -> "seek"
            FieldNames.CMD_SET_VOLUME -> "set_volume"
            else -> return false
        }
        val volumePct = command.volume?.let { (it.coerceIn(0f, 1f) * 100f).toInt() }
        val ok = NativeBridgeBindings.sendDesktopMediaCommand(
            action = nativeAction,
            positionMs = command.positionMs,
            volumePct = volumePct,
        )
        Logger.i("[MediaContinuity] Executed $nativeAction from $senderFingerprint -> $ok")
        return ok
    }

    // ---- CallMediaCoordinator (incoming-call PC media auto-pause/resume) ----

    override suspend fun isMediaPlaying(): Boolean {
        val current = _localMediaState.value ?: localStateProvider?.invoke() ?: readNativeDesktopMediaState()
        return current?.playbackState == FieldNames.PLAYBACK_PLAYING
    }

    override suspend fun pauseMedia() {
        handleInboundMediaCommand(
            senderFingerprint = "local-call-coordinator",
            command = MediaCommandPayload(command = FieldNames.CMD_PAUSE),
        )
        _localMediaState.update { it?.copy(playbackState = FieldNames.PLAYBACK_PAUSED) }
    }

    override suspend fun resumeMedia() {
        handleInboundMediaCommand(
            senderFingerprint = "local-call-coordinator",
            command = MediaCommandPayload(command = FieldNames.CMD_PLAY),
        )
        _localMediaState.update { it?.copy(playbackState = FieldNames.PLAYBACK_PLAYING) }
    }

    // ---- Pro "Play on Phone" 3-path continuity ----

    /**
     * Evaluates and initiates "Play on Phone" for [media] toward [targetFingerprint].
     * Enforces Pro gating via [PlayOnPhoneRouter] and peer capability check via [capabilityRegistry].
     */
    suspend fun startPlayOnPhone(targetFingerprint: String, media: ActiveDesktopMedia, peerSupportsOverride: Boolean? = null): PlayOnPhoneRoute {
        val peerSupports = peerSupportsOverride
            ?: capabilityRegistry?.matrixFor(targetFingerprint)?.let { matrix ->
                Capabilities.MEDIA_PLAY_ON_PHONE in matrix.remoteCapabilities
            }
            ?: true

        val route = router.route(media = media, peerSupportsPlayOnPhone = peerSupports)
        when (route) {
            is PlayOnPhoneRoute.Blocked -> return route

            is PlayOnPhoneRoute.DrmHandoff -> {
                if (route.pauseDesktopMedia) pauseMedia()
                if (handoffService != null) {
                    handoffService.sendHandoff(
                        targetFingerprint = targetFingerprint,
                        rawInput = route.handoffUrl,
                        title = route.handoffPayload.title,
                        overrideTimestampSec = route.timestampSec,
                        enqueueIfOffline = false,
                    )
                } else {
                    val handoffFrame = ProtocolEnvelope.envelopeOfPayload(MessageTypes.HANDOFF_OPEN, route.handoffPayload)
                    outboundSender?.invoke(targetFingerprint, handoffFrame)
                }
                val offerFrame = ProtocolEnvelope.envelopeOfPayload(MessageTypes.PLAY_ON_PHONE_OFFER, route.offerPayload)
                outboundSender?.invoke(targetFingerprint, offerFrame)
                _activePlayOnPhone.value = ActivePlayOnPhoneSession(
                    sessionId = route.offerPayload.sessionId,
                    targetFingerprint = targetFingerprint,
                    mode = FieldNames.MODE_HANDOFF,
                    title = route.offerPayload.title ?: route.providerName,
                    streamUrl = route.handoffUrl,
                    sourceMuted = true,
                )
            }

            is PlayOnPhoneRoute.LocalFileQuicStream -> {
                val bearer = bearerTokenForPeer(targetFingerprint)
                val registeredPath = streamRegistrar?.registerFile(
                    sessionId = route.sessionId,
                    localFilePath = route.localFilePath,
                    mimeType = route.mimeType,
                    bearerToken = bearer,
                )
                val finalOffer = if (registeredPath != null) {
                    route.offerPayload.copy(streamUrl = registeredPath)
                } else {
                    route.offerPayload
                }
                if (route.pauseDesktopMedia) pauseMedia()
                val offerFrame = ProtocolEnvelope.envelopeOfPayload(MessageTypes.PLAY_ON_PHONE_OFFER, finalOffer)
                outboundSender?.invoke(targetFingerprint, offerFrame)
                _activePlayOnPhone.value = ActivePlayOnPhoneSession(
                    sessionId = route.sessionId,
                    targetFingerprint = targetFingerprint,
                    mode = FieldNames.MODE_LOCAL_STREAM,
                    title = finalOffer.title ?: "Local Video",
                    streamUrl = finalOffer.streamUrl,
                    sourceMuted = route.muteDesktopAudio,
                )
            }

            is PlayOnPhoneRoute.LiveCaptureStream -> {
                val offerFrame = ProtocolEnvelope.envelopeOfPayload(MessageTypes.PLAY_ON_PHONE_OFFER, route.offerPayload)
                outboundSender?.invoke(targetFingerprint, offerFrame)
                _activePlayOnPhone.value = ActivePlayOnPhoneSession(
                    sessionId = route.sessionId,
                    targetFingerprint = targetFingerprint,
                    mode = FieldNames.MODE_LIVE_CAPTURE,
                    title = route.title,
                    streamUrl = route.offerPayload.streamUrl,
                    sourceMuted = route.muteDesktopAudio,
                )
            }
        }
        return route
    }

    /** Phone/receiver side: receives `play-on-phone-offer`. */
    fun handleInboundPlayOnPhoneOffer(senderFingerprint: String, payload: PlayOnPhoneOfferPayload) {
        _inboundOffers.tryEmit(senderFingerprint to payload)
    }

    /** Phone/receiver side: responds with `play-on-phone-start`. */
    suspend fun respondPlayOnPhoneStart(targetFingerprint: String, sessionId: String, accepted: Boolean, mode: String, reason: String? = null): Boolean {
        val payload = PlayOnPhoneStartPayload(sessionId = sessionId, accepted = accepted, mode = mode, reason = reason)
        val frame = ProtocolEnvelope.envelopeOfPayload(MessageTypes.PLAY_ON_PHONE_START, payload)
        return outboundSender?.invoke(targetFingerprint, frame) == true
    }

    /** Desktop/sender side: processes phone's `play-on-phone-start` acceptance/decline. */
    fun handleInboundPlayOnPhoneStart(senderFingerprint: String, payload: PlayOnPhoneStartPayload) {
        _inboundStarts.tryEmit(senderFingerprint to payload)
        val current = _activePlayOnPhone.value
        if (current != null && current.sessionId == payload.sessionId) {
            if (payload.accepted) {
                _activePlayOnPhone.value = current.copy(acceptedByPeer = true)
            } else {
                stopPlayOnPhone(payload.sessionId)
            }
        }
    }

    fun stopPlayOnPhone(sessionId: String? = null) {
        val targetId = sessionId ?: _activePlayOnPhone.value?.sessionId ?: return
        streamRegistrar?.unregisterSession(targetId)
        if (_activePlayOnPhone.value?.sessionId == targetId) {
            _activePlayOnPhone.value = null
        }
    }

    fun onPeerDisconnected(fingerprint: String) {
        _remoteMediaStates.update { it - fingerprint }
        if (_activePlayOnPhone.value?.targetFingerprint == fingerprint) {
            stopPlayOnPhone()
        }
    }

    private fun readNativeDesktopMediaState(): MediaStatePayload? {
        val snap = NativeBridgeBindings.getDesktopMediaState() ?: return null
        val state = when (snap.status.lowercase()) {
            "playing" -> FieldNames.PLAYBACK_PLAYING
            "paused" -> FieldNames.PLAYBACK_PAUSED
            else -> FieldNames.PLAYBACK_STOPPED
        }
        return MediaStatePayload(
            sessionId = snap.sessionId.ifBlank { HashUtils.generateUUID() },
            appName = snap.appId.ifBlank { null },
            title = snap.title.ifBlank { null },
            artist = snap.artist.ifBlank { null },
            albumName = snap.album.ifBlank { null },
            playbackState = state,
            positionMs = snap.positionMs.coerceAtLeast(0L),
            durationMs = snap.durationMs.coerceAtLeast(0L),
            volume = (snap.volumePct.coerceIn(0, 100) / 100f),
            canSeek = snap.canSeek,
        )
    }
}
