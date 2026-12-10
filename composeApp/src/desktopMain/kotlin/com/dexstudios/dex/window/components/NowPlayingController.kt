package com.dexstudios.dex.window.components

import com.dexstudios.dex.auth.AuthState
import com.dexstudios.dex.core.data.NativeBridgeBindings
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.entitlement.GatedFeature
import com.dexstudios.dex.core.domain.media.ActiveDesktopMedia
import com.dexstudios.dex.core.domain.media.PlayOnPhoneBlockedReason
import com.dexstudios.dex.core.domain.media.PlayOnPhoneRoute
import com.dexstudios.dex.core.network.DiscoveryEngine
import com.dexstudios.dex.core.network.server.WebSocketConnectionManager
import com.dexstudios.dex.core.network.services.ActivePlayOnPhoneSession
import com.dexstudios.dex.core.network.services.MediaContinuityService
import com.dexstudios.dex.core.protocol.FieldNames
import com.dexstudios.dex.core.protocol.MediaCommandPayload
import com.dexstudios.dex.core.protocol.MediaStatePayload
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Active target source controlled by the compact Now Playing card. */
enum class MediaSourceTab(val label: String) {
    PHONE("Phone"),
    PC("This PC"),
}

/**
 * Pure Kotlin controller for the compact Two-Way Now Playing & "Play on Phone" card
 * (Deliverable 7).
 */
class NowPlayingController(
    private val mediaContinuityService: MediaContinuityService,
    private val featureGate: FeatureGate,
    private val discoveryEngine: DiscoveryEngine? = null,
    private val isPeerConnectedFn: (String) -> Boolean = { WebSocketConnectionManager.isConnected(it) },
) {
    private val _selectedSource = MutableStateFlow(MediaSourceTab.PHONE)
    val selectedSource: StateFlow<MediaSourceTab> = _selectedSource.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    val remoteMediaStates: StateFlow<Map<String, MediaStatePayload>> get() = mediaContinuityService.remoteMediaStates
    val localMediaState: StateFlow<MediaStatePayload?> get() = mediaContinuityService.localMediaState
    val activePlayOnPhone: StateFlow<ActivePlayOnPhoneSession?> get() = mediaContinuityService.activePlayOnPhone
    val entitlement get() = featureGate.entitlementFlow

    val isPlayOnPhoneProAllowed: Boolean
        get() = featureGate.isAllowed(GatedFeature.PLAY_ON_PHONE)

    fun selectSource(source: MediaSourceTab) {
        _selectedSource.value = source
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    /** Resolves `(fingerprint, MediaStatePayload)` for the primary connected phone if present. */
    fun activePhoneMedia(
        remotes: Map<String, MediaStatePayload> = mediaContinuityService.remoteMediaStates.value,
    ): Pair<String, MediaStatePayload>? {
        if (remotes.isEmpty()) return null
        val playing = remotes.entries.firstOrNull { it.value.playbackState == FieldNames.PLAYBACK_PLAYING }
        val chosen = playing ?: remotes.entries.first()
        return chosen.key to chosen.value
    }

    /** Returns the [MediaStatePayload] for the currently selected [MediaSourceTab]. */
    fun currentDisplayedMedia(
        source: MediaSourceTab = _selectedSource.value,
        remotes: Map<String, MediaStatePayload> = mediaContinuityService.remoteMediaStates.value,
        local: MediaStatePayload? = mediaContinuityService.localMediaState.value,
    ): MediaStatePayload? = when (source) {
        MediaSourceTab.PHONE -> activePhoneMedia(remotes)?.second
        MediaSourceTab.PC -> local
    }

    /** Resolves the target phone fingerprint for Play on Phone or remote media commands. */
    fun resolveTargetPhoneFingerprint(): String? {
        activePhoneMedia()?.first?.let { return it }
        val paired = AuthState.pairedFingerprints.value
        paired.firstOrNull { isPeerConnectedFn(it) }?.let { return it }
        discoveryEngine?.devices?.value?.values?.firstOrNull { it.info.fingerprint in paired }?.info?.fingerprint?.let { return it }
        return paired.firstOrNull()
    }

    suspend fun togglePlayPause(): Boolean {
        val current = currentDisplayedMedia()
        val cmd = if (current?.playbackState == FieldNames.PLAYBACK_PLAYING) FieldNames.CMD_PAUSE else FieldNames.CMD_PLAY
        return dispatchCommand(MediaCommandPayload(command = cmd, sessionId = current?.sessionId))
    }

    suspend fun nextTrack(): Boolean = dispatchCommand(
        MediaCommandPayload(command = FieldNames.CMD_NEXT, sessionId = currentDisplayedMedia()?.sessionId),
    )

    suspend fun previousTrack(): Boolean = dispatchCommand(
        MediaCommandPayload(command = FieldNames.CMD_PREVIOUS, sessionId = currentDisplayedMedia()?.sessionId),
    )

    suspend fun seekTo(positionMs: Long): Boolean = dispatchCommand(
        MediaCommandPayload(
            command = FieldNames.CMD_SEEK,
            sessionId = currentDisplayedMedia()?.sessionId,
            positionMs = positionMs.coerceAtLeast(0L),
        ),
    )

    suspend fun setVolume(volumeFraction: Float): Boolean = dispatchCommand(
        MediaCommandPayload(
            command = FieldNames.CMD_SET_VOLUME,
            sessionId = currentDisplayedMedia()?.sessionId,
            volume = volumeFraction.coerceIn(0f, 1f),
        ),
    )

    /**
     * Triggers Pro-gated "Play on Phone" via [MediaContinuityService.startPlayOnPhone] and
     * [com.dexstudios.dex.core.domain.media.PlayOnPhoneRouter].
     */
    suspend fun triggerPlayOnPhone(
        sourceUrl: String? = null,
        localFilePath: String? = null,
    ): PlayOnPhoneRoute {
        val targetFp = resolveTargetPhoneFingerprint()
        if (targetFp.isNullOrBlank()) {
            val blocked = PlayOnPhoneRoute.Blocked(
                reason = PlayOnPhoneBlockedReason.PEER_UNSUPPORTED,
                detail = "Connect a paired phone first",
            )
            _statusMessage.value = blocked.detail
            return blocked
        }

        val local = mediaContinuityService.localMediaState.value
        val captureWindow = runCatching { NativeBridgeBindings.listCaptureWindows().firstOrNull() }.getOrNull()
        val media = ActiveDesktopMedia(
            sessionId = local?.sessionId?.takeIf { it.isNotBlank() } ?: "pc_${System.currentTimeMillis()}",
            title = local?.title.orEmpty().ifBlank { captureWindow?.title.orEmpty() },
            appName = local?.appName.orEmpty().ifBlank { captureWindow?.appName.orEmpty() },
            sourceUrl = sourceUrl,
            localFilePath = localFilePath,
            positionMs = local?.positionMs ?: 0L,
            durationMs = local?.durationMs ?: 0L,
            windowHandleOrId = captureWindow?.id,
        )

        val route = mediaContinuityService.startPlayOnPhone(targetFingerprint = targetFp, media = media)
        _statusMessage.value = when (route) {
            is PlayOnPhoneRoute.DrmHandoff -> "Handing off ${route.providerName} to your phone"
            is PlayOnPhoneRoute.LocalFileQuicStream -> "Streaming local video to phone over QUIC"
            is PlayOnPhoneRoute.LiveCaptureStream -> "Streaming '${route.title}' live to phone"
            is PlayOnPhoneRoute.Blocked -> route.detail
        }
        return route
    }

    fun stopPlayOnPhone() {
        mediaContinuityService.stopPlayOnPhone()
        _statusMessage.value = null
    }

    private suspend fun dispatchCommand(command: MediaCommandPayload): Boolean = when (_selectedSource.value) {
        MediaSourceTab.PHONE -> {
            val fp = resolveTargetPhoneFingerprint() ?: return false
            mediaContinuityService.sendMediaCommand(fp, command)
        }

        MediaSourceTab.PC -> {
            mediaContinuityService.handleInboundMediaCommand("local-desktop-ui", command)
        }
    }
}
