package com.dexstudios.dex.core.domain.media

import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.entitlement.GatedFeature
import com.dexstudios.dex.core.domain.handoff.HandoffKind
import com.dexstudios.dex.core.domain.handoff.HandoffParseResult
import com.dexstudios.dex.core.domain.handoff.HandoffParser
import com.dexstudios.dex.core.protocol.FieldNames
import com.dexstudios.dex.core.protocol.HandoffOpenPayload
import com.dexstudios.dex.core.protocol.PlayOnPhoneOfferPayload

/** Snapshot of currently playing desktop media evaluated by [PlayOnPhoneRouter]. */
data class ActiveDesktopMedia(
    val sessionId: String,
    val title: String = "",
    val appName: String = "",
    /** Active browser tab URL when playing inside a browser, or null for native desktop apps. */
    val sourceUrl: String? = null,
    /** Absolute local file path when playing a local media file (e.g., VLC/MPV), or null. */
    val localFilePath: String? = null,
    val mimeType: String? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    /** Platform window identifier for Path 3 live capture (`WGC` / `ScreenCaptureKit`). */
    val windowHandleOrId: String? = null,
    val quicStreamPort: Int = DEFAULT_QUIC_PORT,
) {
    companion object {
        const val DEFAULT_QUIC_PORT = 48423
    }
}

enum class PlayOnPhoneBlockedReason {
    PRO_REQUIRED,
    PEER_UNSUPPORTED,
    NO_ACTIVE_MEDIA,
    UNSAFE_URL,
}

/**
 * 3-path routing decision for "Play on Phone" (Phase 7):
 * 1. [DrmHandoff]: Protected DRM streaming origins (Netflix, Disney+, Prime Video, Max,
 *    Hulu, Hotstar, etc.) -> send safe `handoff-open` link to open in the phone's native app
 *    and pause PC playback.
 * 2. [LocalFileQuicStream]: Local media file -> stream directly over HTTP/3 QUIC byte-range
 *    at exact timestamp with native quality.
 * 3. [LiveCaptureStream]: General browser or window video -> live H.264 + Opus window capture
 *    over QUIC while auto-muting desktop audio.
 */
sealed interface PlayOnPhoneRoute {
    data class DrmHandoff(
        val handoffUrl: String,
        val providerName: String,
        val timestampSec: Long?,
        val pauseDesktopMedia: Boolean = true,
        val handoffPayload: HandoffOpenPayload,
        val offerPayload: PlayOnPhoneOfferPayload,
    ) : PlayOnPhoneRoute

    data class LocalFileQuicStream(
        val sessionId: String,
        val localFilePath: String,
        val mimeType: String,
        val startPositionMs: Long,
        val quicStreamPort: Int,
        val streamPath: String,
        val pauseDesktopMedia: Boolean = true,
        val muteDesktopAudio: Boolean = true,
        val offerPayload: PlayOnPhoneOfferPayload,
    ) : PlayOnPhoneRoute

    data class LiveCaptureStream(
        val sessionId: String,
        val windowHandleOrId: String?,
        val title: String,
        val quicStreamPort: Int,
        val codec: String = FieldNames.CODEC_H264,
        val audioEnabled: Boolean = true,
        val muteDesktopAudio: Boolean = true,
        val offerPayload: PlayOnPhoneOfferPayload,
    ) : PlayOnPhoneRoute

    data class Blocked(val reason: PlayOnPhoneBlockedReason, val detail: String) : PlayOnPhoneRoute
}

/**
 * Smart 3-path router for "Play on Phone" (Pro feature, Phase 7).
 */
class PlayOnPhoneRouter(private val featureGate: FeatureGate) {
    fun route(media: ActiveDesktopMedia, peerSupportsPlayOnPhone: Boolean = true): PlayOnPhoneRoute {
        if (!featureGate.isAllowed(GatedFeature.PLAY_ON_PHONE)) {
            return PlayOnPhoneRoute.Blocked(
                reason = PlayOnPhoneBlockedReason.PRO_REQUIRED,
                detail = "Play on Phone requires DeX Pro",
            )
        }
        if (!peerSupportsPlayOnPhone) {
            return PlayOnPhoneRoute.Blocked(
                reason = PlayOnPhoneBlockedReason.PEER_UNSUPPORTED,
                detail = "Connected phone does not advertise media.play_on_phone capability",
            )
        }

        val hasUrl = !media.sourceUrl.isNullOrBlank()
        val hasLocalFile = !media.localFilePath.isNullOrBlank()
        val hasWindow = !media.windowHandleOrId.isNullOrBlank() || media.title.isNotBlank() || media.appName.isNotBlank()

        if (!hasUrl && !hasLocalFile && !hasWindow) {
            return PlayOnPhoneRoute.Blocked(
                reason = PlayOnPhoneBlockedReason.NO_ACTIVE_MEDIA,
                detail = "No active media session available to hand off",
            )
        }

        val timestampSec = (media.positionMs / 1000L).takeIf { it > 0L }

        // Path 1: Protected DRM streaming origins -> Handoff link + pause PC player.
        if (hasUrl) {
            val rawUrl = media.sourceUrl.trim()
            val parsed = HandoffParser.parse(rawUrl, title = media.title.ifBlank { null }, overrideTimestampSec = timestampSec)
            if (parsed is HandoffParseResult.Rejected) {
                return PlayOnPhoneRoute.Blocked(
                    reason = PlayOnPhoneBlockedReason.UNSAFE_URL,
                    detail = parsed.detail,
                )
            }
            val validHandoff = (parsed as HandoffParseResult.Valid).handoff
            val drmProvider = detectDrmProvider(validHandoff.url)
            if (drmProvider != null) {
                val handoffPayload = HandoffOpenPayload(
                    url = validHandoff.url,
                    kind = HandoffKind.VIDEO.wireValue,
                    timestampSec = timestampSec ?: validHandoff.timestampSec,
                    title = media.title.ifBlank { drmProvider },
                )
                val offerPayload = PlayOnPhoneOfferPayload(
                    sessionId = media.sessionId,
                    mode = FieldNames.MODE_HANDOFF,
                    title = media.title.ifBlank { drmProvider },
                    url = validHandoff.url,
                    timestampSec = handoffPayload.timestampSec,
                    audioEnabled = false,
                    muteSource = true,
                )
                return PlayOnPhoneRoute.DrmHandoff(
                    handoffUrl = validHandoff.url,
                    providerName = drmProvider,
                    timestampSec = handoffPayload.timestampSec,
                    pauseDesktopMedia = true,
                    handoffPayload = handoffPayload,
                    offerPayload = offerPayload,
                )
            }
        }

        // Path 2: Local media file -> QUIC HTTP/3 byte-range stream at exact timestamp.
        if (hasLocalFile) {
            val filePath = media.localFilePath.trim()
            val resolvedMime = resolveLocalMediaMime(filePath, media.mimeType)
            if (resolvedMime != null) {
                val safeSession = media.sessionId.ifBlank { "local" }
                val streamPath = "/media/stream/$safeSession"
                val clampedPos = media.positionMs.coerceAtLeast(0L)
                val offerPayload = PlayOnPhoneOfferPayload(
                    sessionId = safeSession,
                    mode = FieldNames.MODE_LOCAL_STREAM,
                    title = media.title.ifBlank { filePath.substringAfterLast('/').substringAfterLast('\\') },
                    streamUrl = streamPath,
                    quicStreamPort = media.quicStreamPort,
                    mimeType = resolvedMime,
                    timestampSec = clampedPos / 1000L,
                    audioEnabled = true,
                    muteSource = true,
                )
                return PlayOnPhoneRoute.LocalFileQuicStream(
                    sessionId = safeSession,
                    localFilePath = filePath,
                    mimeType = resolvedMime,
                    startPositionMs = clampedPos,
                    quicStreamPort = media.quicStreamPort,
                    streamPath = streamPath,
                    pauseDesktopMedia = true,
                    muteDesktopAudio = true,
                    offerPayload = offerPayload,
                )
            }
        }

        // Path 3: General browser tab or desktop window -> live H.264/Opus capture stream over QUIC.
        val safeSession = media.sessionId.ifBlank { "capture" }
        val displayTitle = media.title.ifBlank { media.appName.ifBlank { "Desktop Media" } }
        val offerPayload = PlayOnPhoneOfferPayload(
            sessionId = safeSession,
            mode = FieldNames.MODE_LIVE_CAPTURE,
            title = displayTitle,
            streamUrl = "/media/live/$safeSession",
            quicStreamPort = media.quicStreamPort,
            codec = FieldNames.CODEC_H264,
            audioEnabled = true,
            muteSource = true,
        )
        return PlayOnPhoneRoute.LiveCaptureStream(
            sessionId = safeSession,
            windowHandleOrId = media.windowHandleOrId,
            title = displayTitle,
            quicStreamPort = media.quicStreamPort,
            codec = FieldNames.CODEC_H264,
            audioEnabled = true,
            muteDesktopAudio = true,
            offerPayload = offerPayload,
        )
    }

    companion object {
        private val DRM_DOMAINS: Map<String, String> = mapOf(
            "netflix.com" to "Netflix",
            "disneyplus.com" to "Disney+",
            "primevideo.com" to "Prime Video",
            "max.com" to "Max",
            "hbomax.com" to "Max",
            "hulu.com" to "Hulu",
            "hotstar.com" to "Hotstar",
            "tv.apple.com" to "Apple TV+",
        )

        private val LOCAL_MEDIA_EXTENSIONS: Map<String, String> = mapOf(
            "mp4" to "video/mp4",
            "m4v" to "video/mp4",
            "mkv" to "video/x-matroska",
            "webm" to "video/webm",
            "mov" to "video/quicktime",
            "avi" to "video/x-msvideo",
            "ts" to "video/mp2t",
            "mp3" to "audio/mpeg",
            "m4a" to "audio/mp4",
            "aac" to "audio/aac",
            "flac" to "audio/flac",
            "opus" to "audio/opus",
            "ogg" to "audio/ogg",
            "wav" to "audio/wav",
        )

        private val AMAZON_VIDEO_DOMAINS: Set<String> = setOf(
            "amazon.com",
            "amazon.co.uk",
            "amazon.de",
            "amazon.fr",
            "amazon.it",
            "amazon.es",
            "amazon.ca",
            "amazon.co.jp",
            "amazon.in",
            "amazon.com.au",
            "amazon.com.br",
            "amazon.com.mx",
            "amazon.nl",
            "amazon.se",
            "amazon.pl",
            "amazon.sg",
            "amazon.ae",
            "amazon.sa",
            "amazon.com.tr",
            "amazon.com.be",
        )

        /** Returns the DRM streaming service display name if [url] belongs to a protected DRM origin. */
        fun detectDrmProvider(url: String): String? {
            val lower = url.trim().lowercase()
            val afterScheme = when {
                lower.startsWith("https://") -> lower.substring(8)
                lower.startsWith("http://") -> lower.substring(7)
                else -> return null
            }
            val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
            val host = authority.substringAfter('@').substringBefore(':')
            val path = afterScheme.substring(authority.length).substringBefore('?').substringBefore('#')

            for ((domain, label) in DRM_DOMAINS) {
                if (host == domain || host.endsWith(".$domain")) {
                    return label
                }
            }
            val isAmazonDomain = AMAZON_VIDEO_DOMAINS.any { domain -> host == domain || host.endsWith(".$domain") }
            if (isAmazonDomain && (path.startsWith("/gp/video") || path.startsWith("/salp/"))) {
                return "Prime Video"
            }
            return null
        }

        private fun resolveLocalMediaMime(path: String, explicitMime: String?): String? {
            val trimmedMime = explicitMime?.trim()?.lowercase().orEmpty()
            if (trimmedMime.startsWith("video/") || trimmedMime.startsWith("audio/")) {
                return trimmedMime
            }
            val fileName = path.substringAfterLast('/').substringAfterLast('\\')
            val ext = fileName.substringAfterLast('.', "").lowercase()
            return LOCAL_MEDIA_EXTENSIONS[ext]
        }
    }
}
