package com.dexstudios.dex.media

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import com.dexstudios.dex.core.network.services.MediaContinuityService
import com.dexstudios.dex.core.protocol.FieldNames
import com.dexstudios.dex.core.protocol.MediaCommandPayload
import com.dexstudios.dex.core.protocol.MediaStatePayload
import com.dexstudios.dex.notifications.DeXNotificationListenerService
import com.dexstudios.dex.notifications.NotificationPayloadMapper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.ByteArrayOutputStream

/**
 * Android two-way "Now Playing" controller (Phase 7):
 * - Observes active phone media sessions via [MediaSessionManager], reusing the existing
 *   [DeXNotificationListenerService] Notification Access grant (ZERO extra permissions!).
 * - Publishes phone playback metadata/position/volume as `media-state` to the paired PC.
 * - Executes inbound `media-command` actions (`play`, `pause`, `toggle`, `next`, `previous`,
 *   `seek`, `set-volume`) on the active Android [MediaController] / [AudioManager].
 */
class PhoneMediaSessionController(
    private val context: Context,
    private val mediaContinuityService: MediaContinuityService,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val componentName by lazy { ComponentName(context, DeXNotificationListenerService::class.java) }

    @Volatile
    private var activeController: MediaController? = null
    private var isStarted = false

    private val controllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            publishSnapshot(activeController)
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            publishSnapshot(activeController)
        }

        override fun onAudioInfoChanged(info: MediaController.PlaybackInfo?) {
            publishSnapshot(activeController)
        }
    }

    private val sessionsChangedListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        bindPrimaryController(controllers.orEmpty())
    }

    fun start() {
        if (isStarted) return
        isStarted = true
        mediaContinuityService.localCommandHandler = { cmd -> executeLocalCommand(cmd) }
        mediaContinuityService.localStateProvider = { activeController?.let(::buildStatePayload) }

        if (!DeXNotificationListenerService.isNotificationAccessEnabled(context)) {
            Timber.d("PhoneMediaSessionController: Notification Access not enabled yet; waiting")
            return
        }

        runCatching {
            val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
            msm.addOnActiveSessionsChangedListener(sessionsChangedListener, componentName)
            val current = msm.getActiveSessions(componentName)
            bindPrimaryController(current)
            Timber.i("PhoneMediaSessionController: observing %d active media session(s)", current.size)
        }.onFailure {
            Timber.w(it, "PhoneMediaSessionController: unable to attach MediaSessionManager listener")
        }
    }

    fun stop() {
        if (!isStarted) return
        isStarted = false
        runCatching {
            val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
            msm?.removeOnActiveSessionsChangedListener(sessionsChangedListener)
        }
        unbindActiveController()
    }

    fun refreshAfterPermissionGrant() {
        stop()
        start()
    }

    /** Executes an inbound `media-command` from a trusted PC against the active phone media session. */
    fun executeLocalCommand(command: MediaCommandPayload): Boolean {
        val controller = activeController
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

        return when (command.command.lowercase()) {
            FieldNames.CMD_PLAY -> {
                controller?.transportControls?.play() ?: return false
                true
            }

            FieldNames.CMD_PAUSE -> {
                controller?.transportControls?.pause() ?: return false
                true
            }

            FieldNames.CMD_TOGGLE -> {
                val playing = controller?.playbackState?.state == PlaybackState.STATE_PLAYING
                if (playing) {
                    controller?.transportControls?.pause()
                } else {
                    controller?.transportControls?.play()
                }
                controller != null
            }

            FieldNames.CMD_NEXT -> {
                controller?.transportControls?.skipToNext() ?: return false
                true
            }

            FieldNames.CMD_PREVIOUS -> {
                controller?.transportControls?.skipToPrevious() ?: return false
                true
            }

            FieldNames.CMD_SEEK -> {
                val pos = command.positionMs?.coerceAtLeast(0L) ?: return false
                controller?.transportControls?.seekTo(pos) ?: return false
                true
            }

            FieldNames.CMD_SET_VOLUME -> {
                val vol = command.volume?.coerceIn(0f, 1f) ?: return false
                if (audioManager == null) return false
                val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                val target = (vol * max).toInt().coerceIn(0, max)
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                true
            }

            else -> false
        }
    }

    private fun bindPrimaryController(controllers: List<MediaController>) {
        val chosen = controllers.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: controllers.firstOrNull()
        if (chosen?.sessionToken == activeController?.sessionToken) {
            publishSnapshot(chosen)
            return
        }
        unbindActiveController()
        activeController = chosen
        chosen?.registerCallback(controllerCallback)
        publishSnapshot(chosen)
    }

    private fun unbindActiveController() {
        runCatching { activeController?.unregisterCallback(controllerCallback) }
        activeController = null
    }

    private fun publishSnapshot(controller: MediaController?) {
        val payload = controller?.let(::buildStatePayload)
            ?: MediaStatePayload(playbackState = FieldNames.PLAYBACK_STOPPED)
        scope.launch {
            mediaContinuityService.publishLocalMediaState(payload)
        }
    }

    private fun buildStatePayload(controller: MediaController): MediaStatePayload {
        val meta = controller.metadata
        val state = controller.playbackState
        val playbackStr = mapPlaybackState(state?.state)
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val volume = if (audioManager != null) {
            val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            (audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max.toFloat()).coerceIn(0f, 1f)
        } else {
            null
        }
        val artHash = meta?.let { m ->
            val bmp = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: m.getBitmap(MediaMetadata.METADATA_KEY_ART)
            bmp?.let(::hashBitmap)
        }
        val actions = state?.actions ?: 0L
        return MediaStatePayload(
            sessionId = controller.packageName,
            appName = resolveAppLabel(controller.packageName),
            title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE),
            artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST),
            albumName = meta?.getString(MediaMetadata.METADATA_KEY_ALBUM),
            albumArtHash = artHash,
            playbackState = playbackStr,
            positionMs = (state?.position ?: 0L).coerceAtLeast(0L),
            durationMs = (meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L).coerceAtLeast(0L),
            volume = volume,
            canSeek = (actions and PlaybackState.ACTION_SEEK_TO) != 0L,
        )
    }

    private fun resolveAppLabel(pkg: String): String = runCatching {
        val info = context.packageManager.getApplicationInfo(pkg, 0)
        context.packageManager.getApplicationLabel(info).toString()
    }.getOrDefault(pkg)

    private fun hashBitmap(bmp: Bitmap): String? = runCatching {
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 80, out)
        NotificationPayloadMapper.sha256Hex(out.toByteArray())
    }.getOrNull()

    companion object {
        internal fun mapPlaybackState(state: Int?): String = when (state) {
            PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING -> FieldNames.PLAYBACK_PLAYING
            PlaybackState.STATE_PAUSED -> FieldNames.PLAYBACK_PAUSED
            else -> FieldNames.PLAYBACK_STOPPED
        }
    }
}
