package com.dexstudios.dex.media

import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.entitlement.GatedFeature
import com.dexstudios.dex.core.domain.handoff.HandoffParseResult
import com.dexstudios.dex.core.domain.handoff.HandoffParser
import com.dexstudios.dex.core.network.DeXPorts
import com.dexstudios.dex.core.network.services.MediaContinuityService
import com.dexstudios.dex.core.protocol.FieldNames
import com.dexstudios.dex.core.protocol.PlayOnPhoneOfferPayload
import com.dexstudios.dex.network.HandoffLauncher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber

/** Active Play on Phone playback session state surfaced to Android UI / video player. */
data class ActiveAndroidPlayOnPhone(
    val sessionId: String,
    val senderFingerprint: String,
    val mode: String,
    val title: String,
    val streamUrl: String,
    val quicPort: Int?,
    val mimeType: String,
    val startTimestampSec: Long,
    val bearerToken: String?,
    val audioEnabled: Boolean,
    val codec: String?,
)

/** Outcome of evaluating an inbound `play-on-phone-offer` on Android. */
sealed interface PlayOnPhoneHandleOutcome {
    data class HandedOffDrm(val url: String) : PlayOnPhoneHandleOutcome

    data class ReadyToPlayStream(val session: ActiveAndroidPlayOnPhone) : PlayOnPhoneHandleOutcome

    data class Declined(val reason: String) : PlayOnPhoneHandleOutcome
}

/**
 * Android "Play on Phone" receiver (Phase 7, Pro feature):
 * Handles all 3 continuity paths from a trusted PC:
 * 1. **DRM Streaming (`mode = "handoff"`):** Validates URL strictly via [HandoffParser.validateInbound]
 *    and opens the protected streaming app / browser via [HandoffLauncher].
 * 2. **Local PC Video (`mode = "local-stream"`):** Validates `/api/dex/media/stream/<token>` path
 *    (rejecting traversal), attaches the authenticated QUIC/HTTPS byte-range stream endpoint +
 *    start timestamp, and emits [activeSession] for native playback.
 * 3. **Live Window Stream (`mode = "live-capture"`):** Validates session metadata and prepares the
 *    live video + audio receiver surface.
 */
class PlayOnPhoneReceiver(
    private val featureGate: FeatureGate,
    private val mediaContinuityService: MediaContinuityService,
    private val handoffLauncher: HandoffLauncher,
    private val peerEndpointProvider: (fingerprint: String) -> Pair<String, Int>? = { null },
    private val bearerTokenProvider: (fingerprint: String) -> String? = { null },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var collectorJob: Job? = null

    private val _activeSession = MutableStateFlow<ActiveAndroidPlayOnPhone?>(null)
    val activeSession: StateFlow<ActiveAndroidPlayOnPhone?> = _activeSession.asStateFlow()

    fun start() {
        if (collectorJob != null) return
        collectorJob = scope.launch {
            mediaContinuityService.inboundOffers.collect { (senderFp, offer) ->
                handleOffer(senderFp, offer)
            }
        }
    }

    fun stop() {
        collectorJob?.cancel()
        collectorJob = null
        _activeSession.value = null
    }

    fun dismissActiveSession() {
        _activeSession.value = null
    }

    suspend fun handleOffer(senderFingerprint: String, offer: PlayOnPhoneOfferPayload): PlayOnPhoneHandleOutcome {
        if (!featureGate.isAllowed(GatedFeature.PLAY_ON_PHONE)) {
            mediaContinuityService.respondPlayOnPhoneStart(
                targetFingerprint = senderFingerprint,
                sessionId = offer.sessionId,
                accepted = false,
                mode = offer.mode,
                reason = "DeX Pro required",
            )
            return PlayOnPhoneHandleOutcome.Declined("DeX Pro required")
        }

        return when (offer.mode.lowercase()) {
            FieldNames.MODE_HANDOFF -> handleDrmHandoff(senderFingerprint, offer)
            FieldNames.MODE_LOCAL_STREAM -> handleLocalStream(senderFingerprint, offer)
            FieldNames.MODE_LIVE_CAPTURE -> handleLiveCapture(senderFingerprint, offer)
            else -> {
                mediaContinuityService.respondPlayOnPhoneStart(
                    targetFingerprint = senderFingerprint,
                    sessionId = offer.sessionId,
                    accepted = false,
                    mode = offer.mode,
                    reason = "Unsupported Play on Phone mode",
                )
                PlayOnPhoneHandleOutcome.Declined("Unsupported Play on Phone mode: ${offer.mode}")
            }
        }
    }

    private suspend fun handleDrmHandoff(senderFingerprint: String, offer: PlayOnPhoneOfferPayload): PlayOnPhoneHandleOutcome {
        val rawUrl = offer.url?.trim().orEmpty()
        val parsed = HandoffParser.parse(rawUrl, title = offer.title, overrideTimestampSec = offer.timestampSec)
        if (parsed !is HandoffParseResult.Valid) {
            val detail = (parsed as? HandoffParseResult.Rejected)?.detail ?: "Invalid handoff URL"
            mediaContinuityService.respondPlayOnPhoneStart(senderFingerprint, offer.sessionId, false, offer.mode, detail)
            return PlayOnPhoneHandleOutcome.Declined(detail)
        }
        val launched = handoffLauncher.launch(parsed.handoff)
        mediaContinuityService.respondPlayOnPhoneStart(
            targetFingerprint = senderFingerprint,
            sessionId = offer.sessionId,
            accepted = launched,
            mode = FieldNames.MODE_HANDOFF,
            reason = if (launched) null else "Could not open app or browser",
        )
        return if (launched) {
            PlayOnPhoneHandleOutcome.HandedOffDrm(parsed.handoff.url)
        } else {
            PlayOnPhoneHandleOutcome.Declined("Could not open app or browser")
        }
    }

    private suspend fun handleLocalStream(senderFingerprint: String, offer: PlayOnPhoneOfferPayload): PlayOnPhoneHandleOutcome {
        val rawPath = offer.streamUrl?.trim().orEmpty()
        if (!isSafeLocalStreamPath(rawPath)) {
            mediaContinuityService.respondPlayOnPhoneStart(senderFingerprint, offer.sessionId, false, offer.mode, "Unsafe stream path")
            return PlayOnPhoneHandleOutcome.Declined("Unsafe stream path")
        }
        val endpoint = peerEndpointProvider(senderFingerprint)
        if (endpoint == null) {
            mediaContinuityService.respondPlayOnPhoneStart(senderFingerprint, offer.sessionId, false, offer.mode, "Peer endpoint unavailable")
            return PlayOnPhoneHandleOutcome.Declined("Peer endpoint unavailable")
        }
        val (ip, httpsPort) = endpoint
        val fullUrl = "https://$ip:$httpsPort$rawPath"
        val session = ActiveAndroidPlayOnPhone(
            sessionId = offer.sessionId,
            senderFingerprint = senderFingerprint,
            mode = FieldNames.MODE_LOCAL_STREAM,
            title = offer.title?.ifBlank { null } ?: "PC Video",
            streamUrl = fullUrl,
            quicPort = offer.quicStreamPort ?: DeXPorts.QUIC,
            mimeType = offer.mimeType?.ifBlank { null } ?: "video/mp4",
            startTimestampSec = (offer.timestampSec ?: 0L).coerceAtLeast(0L),
            bearerToken = bearerTokenProvider(senderFingerprint),
            audioEnabled = offer.audioEnabled,
            codec = offer.codec,
        )
        _activeSession.value = session
        mediaContinuityService.respondPlayOnPhoneStart(senderFingerprint, offer.sessionId, true, FieldNames.MODE_LOCAL_STREAM)
        Timber.i("PlayOnPhoneReceiver: local video stream ready at %s (t=%ds)", fullUrl, session.startTimestampSec)
        return PlayOnPhoneHandleOutcome.ReadyToPlayStream(session)
    }

    private suspend fun handleLiveCapture(senderFingerprint: String, offer: PlayOnPhoneOfferPayload): PlayOnPhoneHandleOutcome {
        val endpoint = peerEndpointProvider(senderFingerprint)
        if (endpoint == null) {
            mediaContinuityService.respondPlayOnPhoneStart(senderFingerprint, offer.sessionId, false, offer.mode, "Peer endpoint unavailable")
            return PlayOnPhoneHandleOutcome.Declined("Peer endpoint unavailable")
        }
        val (ip, httpsPort) = endpoint
        val path = offer.streamUrl?.trim()?.takeIf(::isSafeLocalStreamPath)
            ?: "/api/dex/media/live/${offer.sessionId}"
        val session = ActiveAndroidPlayOnPhone(
            sessionId = offer.sessionId,
            senderFingerprint = senderFingerprint,
            mode = FieldNames.MODE_LIVE_CAPTURE,
            title = offer.title?.ifBlank { null } ?: "Live PC Window",
            streamUrl = "https://$ip:$httpsPort$path",
            quicPort = offer.quicStreamPort ?: DeXPorts.QUIC,
            mimeType = offer.mimeType?.ifBlank { null } ?: "video/avc",
            startTimestampSec = 0L,
            bearerToken = bearerTokenProvider(senderFingerprint),
            audioEnabled = offer.audioEnabled,
            codec = offer.codec ?: FieldNames.CODEC_H264,
        )
        _activeSession.value = session
        mediaContinuityService.respondPlayOnPhoneStart(senderFingerprint, offer.sessionId, true, FieldNames.MODE_LIVE_CAPTURE)
        Timber.i("PlayOnPhoneReceiver: live capture stream accepted for session=%s", offer.sessionId)
        return PlayOnPhoneHandleOutcome.ReadyToPlayStream(session)
    }

    companion object {
        /** Strict validation for PC media stream paths (prevents traversal and cross-origin redirect). */
        internal fun isSafeLocalStreamPath(path: String): Boolean {
            if (!path.startsWith("/api/dex/media/")) return false
            val lower = path.lowercase()
            if (lower.contains("..") || lower.contains('\\') || lower.contains("%2e") ||
                lower.contains("%2f") || lower.contains("%5c") || lower.contains("%00") ||
                lower.contains('?') || lower.contains('#')
            ) {
                return false
            }
            return path.none { it.code <= 0x20 || it.code == 0x7F }
        }
    }
}
