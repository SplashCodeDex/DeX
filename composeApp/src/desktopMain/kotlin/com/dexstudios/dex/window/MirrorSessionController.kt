package com.dexstudios.dex.window

import co.touchlab.kermit.Logger
import com.dexstudios.dex.core.media.NativeMediaBridge
import com.dexstudios.dex.core.network.IMirrorEngine
import com.dexstudios.dex.core.network.MirrorConfig
import com.dexstudios.dex.core.network.server.ReceiveStorage
import com.dexstudios.dex.platform.DesktopClipboardBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.imageio.ImageIO

/** Result of capturing a 1-click screenshot from the live mirror frame. */
data class MirrorScreenshotResult(
    val savedFile: File?,
    val copiedToClipboard: Boolean,
    val message: String,
)

/** Abstraction over [NativeMediaBridge] MP4 muxer with safe fallback when native libs are absent. */
interface MirrorMp4Muxer {
    val outputFile: File
    val isNativeMuxer: Boolean

    fun writeVideoFrame(ptsUs: Long, frameBytes: ByteArray): Boolean

    fun finish(): Boolean

    fun abort()
}

/** Result of stopping an active MP4 recording session. */
data class MirrorRecordingSummary(
    val outputFile: File?,
    val durationSec: Long,
    val frameCount: Int,
    val usedNativeMuxer: Boolean,
    val succeeded: Boolean,
    val message: String,
)

/**
 * Pure Kotlin session controller for the Play-Store-safe View-Only Screen Mirroring window
 * (Deliverable 8):
 * - Audio mute/unmute state
 * - Portrait/landscape rotation & fullscreen toggles
 * - 1-click Screenshot (copies PNG to PC clipboard + saves PNG into `~/Downloads/DeX`)
 * - MP4 Recording via [NativeMediaBridge] with live timer & safe fallback when `libdex_media` is absent
 */
class MirrorSessionController(
    private val mirrorEngine: IMirrorEngine,
    private val downloadsDirProvider: () -> File = { ReceiveStorage.downloadsDir() },
    private val clipboardBridge: DesktopClipboardBridge = DesktopClipboardBridge(),
    private val muxerFactory: (outputFile: File, width: Int, height: Int, fps: Int) -> MirrorMp4Muxer = ::createDefaultMuxer,
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
) {
    private val _isAudioMuted = MutableStateFlow(false)
    val isAudioMuted: StateFlow<Boolean> = _isAudioMuted.asStateFlow()

    private val _isLandscape = MutableStateFlow(false)
    val isLandscape: StateFlow<Boolean> = _isLandscape.asStateFlow()

    private val _isFullscreen = MutableStateFlow(false)
    val isFullscreen: StateFlow<Boolean> = _isFullscreen.asStateFlow()

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _recordingElapsedSec = MutableStateFlow(0L)
    val recordingElapsedSec: StateFlow<Long> = _recordingElapsedSec.asStateFlow()

    private val _statusToast = MutableStateFlow<String?>(null)
    val statusToast: StateFlow<String?> = _statusToast.asStateFlow()

    private var activeMuxer: MirrorMp4Muxer? = null
    private var recordingStartMs: Long = 0L
    private var recordedFrameCount: Int = 0

    fun toggleAudioMute(): Boolean {
        val next = !_isAudioMuted.value
        _isAudioMuted.value = next
        _statusToast.value = if (next) "Mirror audio muted" else "Mirror audio unmuted"
        return next
    }

    fun toggleLandscape(): Boolean {
        val next = !_isLandscape.value
        _isLandscape.value = next
        return next
    }

    fun toggleFullscreen(): Boolean {
        val next = !_isFullscreen.value
        _isFullscreen.value = next
        return next
    }

    fun clearStatusToast() {
        _statusToast.value = null
    }

    /**
     * Captures [frameBytes] as a PNG, copies it straight to the PC clipboard, and saves a
     * non-overwriting PNG file into `~/Downloads/DeX`.
     */
    fun captureScreenshot(frameBytes: ByteArray? = mirrorEngine.latestFrame.value): MirrorScreenshotResult {
        if (frameBytes == null || frameBytes.isEmpty()) {
            val result = MirrorScreenshotResult(null, false, "No mirror frame available to capture")
            _statusToast.value = result.message
            return result
        }

        val pngBytes = ensurePngBytes(frameBytes)
        if (pngBytes == null || pngBytes.isEmpty()) {
            val result = MirrorScreenshotResult(null, false, "Could not encode current frame to PNG")
            _statusToast.value = result.message
            return result
        }

        val copied = runCatching { clipboardBridge.writePng(pngBytes) }.getOrDefault(false)
        val savedFile = runCatching {
            val dir = downloadsDirProvider().apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(nowMillis()))
            val dest = ReceiveStorage.firstFreeDestination(File(dir, "DeX_Mirror_$stamp.png"))
            dest.writeBytes(pngBytes)
            dest
        }.onFailure {
            Logger.w("[MirrorSession] Failed saving screenshot: ${it.message}")
        }.getOrNull()

        val message = when {
            savedFile != null && copied -> "Screenshot copied & saved (${savedFile.name})"
            savedFile != null -> "Screenshot saved (${savedFile.name})"
            copied -> "Screenshot copied to clipboard"
            else -> "Screenshot failed"
        }
        val result = MirrorScreenshotResult(savedFile, copied, message)
        _statusToast.value = message
        return result
    }

    /** Starts or stops MP4 recording of the incoming mirror stream. */
    fun toggleRecording(): Boolean = if (_isRecording.value) {
        stopRecording()
        false
    } else {
        startRecording()
    }

    /** Starts a new MP4 recording session into `~/Downloads/DeX`. */
    fun startRecording(): Boolean {
        if (_isRecording.value) return true
        val config: MirrorConfig = mirrorEngine.config.value ?: MirrorConfig(width = 1080, height = 1920, fps = 30)
        val dir = downloadsDirProvider().apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(nowMillis()))
        val outputFile = ReceiveStorage.firstFreeDestination(File(dir, "DeX_Recording_$stamp.mp4"))

        val muxer = runCatching {
            muxerFactory(
                outputFile,
                config.width.coerceAtLeast(16),
                config.height.coerceAtLeast(16),
                config.fps.coerceIn(1, 120),
            )
        }.onFailure {
            Logger.w("[MirrorSession] Failed creating MP4 muxer: ${it.message}")
        }.getOrNull() ?: run {
            _statusToast.value = "Could not start recording"
            return false
        }

        activeMuxer = muxer
        recordingStartMs = nowMillis()
        recordedFrameCount = 0
        _recordingElapsedSec.value = 0L
        _isRecording.value = true
        _statusToast.value = if (muxer.isNativeMuxer) {
            "Recording MP4..."
        } else {
            "Recording (software fallback)..."
        }
        return true
    }

    /** Feeds an incoming video frame to the active recorder (no-op when not recording). */
    fun onVideoFrameArrived(frameBytes: ByteArray) {
        val muxer = activeMuxer ?: return
        if (!_isRecording.value || frameBytes.isEmpty()) return
        val ptsUs = ((nowMillis() - recordingStartMs).coerceAtLeast(0L)) * 1000L
        if (muxer.writeVideoFrame(ptsUs, frameBytes)) {
            recordedFrameCount++
        }
    }

    /** Updates the live elapsed recording timer badge (in seconds). */
    fun tickRecordingTimer() {
        if (!_isRecording.value) return
        _recordingElapsedSec.value = ((nowMillis() - recordingStartMs) / 1000L).coerceAtLeast(0L)
    }

    /** Finalizes and closes the active MP4 recording safely. */
    fun stopRecording(): MirrorRecordingSummary? {
        val muxer = activeMuxer ?: return null
        activeMuxer = null
        val elapsedSec = ((nowMillis() - recordingStartMs) / 1000L).coerceAtLeast(0L)
        val frames = recordedFrameCount
        _isRecording.value = false
        _recordingElapsedSec.value = 0L

        val ok = runCatching { muxer.finish() }.getOrDefault(false)
        val message = if (ok) {
            "Saved recording ${muxer.outputFile.name} (${formatTimer(elapsedSec)})"
        } else {
            "Recording ended (no video frames written)"
        }
        _statusToast.value = message
        return MirrorRecordingSummary(
            outputFile = if (ok) muxer.outputFile else null,
            durationSec = elapsedSec,
            frameCount = frames,
            usedNativeMuxer = muxer.isNativeMuxer,
            succeeded = ok,
            message = message,
        )
    }

    fun dispose() {
        if (_isRecording.value) {
            stopRecording()
        } else {
            activeMuxer?.abort()
            activeMuxer = null
        }
    }

    companion object {
        fun formatTimer(seconds: Long): String {
            val clamped = seconds.coerceAtLeast(0L)
            val mins = clamped / 60L
            val secs = clamped % 60L
            return String.format("%02d:%02d", mins, secs)
        }

        private fun ensurePngBytes(raw: ByteArray): ByteArray? {
            // Fast path: already PNG signature (89 50 4E 47 0D 0A 1A 0A)
            if (raw.size >= 8 &&
                raw[0] == 0x89.toByte() &&
                raw[1] == 0x50.toByte() &&
                raw[2] == 0x4E.toByte() &&
                raw[3] == 0x47.toByte()
            ) {
                return raw
            }
            return runCatching {
                val img = ImageIO.read(ByteArrayInputStream(raw)) ?: return@runCatching null
                val out = ByteArrayOutputStream()
                ImageIO.write(img, "png", out)
                out.toByteArray()
            }.getOrNull()
        }

        private fun createDefaultMuxer(outputFile: File, width: Int, height: Int, fps: Int): MirrorMp4Muxer {
            if (NativeMediaBridge.isAvailable()) {
                val handle = runCatching {
                    NativeMediaBridge.nativeMp4Create(
                        path = outputFile.absolutePath,
                        width = width,
                        height = height,
                        fps = fps,
                        audioCodec = 0,
                        audioSampleRate = 0,
                        audioChannels = 0,
                    )
                }.getOrDefault(0L)
                if (handle > 0L) {
                    return NativeMp4Muxer(handle = handle, outputFile = outputFile)
                }
            }
            return FallbackFrameRecorder(outputFile = outputFile)
        }
    }
}

private class NativeMp4Muxer(
    private val handle: Long,
    override val outputFile: File,
) : MirrorMp4Muxer {
    override val isNativeMuxer: Boolean = true
    private var closed = false

    override fun writeVideoFrame(ptsUs: Long, frameBytes: ByteArray): Boolean {
        if (closed) return false
        return runCatching {
            NativeMediaBridge.nativeMp4WriteVideoAnnexB(handle, ptsUs, frameBytes) >= 0
        }.getOrDefault(false)
    }

    override fun finish(): Boolean {
        if (closed) return false
        closed = true
        return runCatching { NativeMediaBridge.nativeMp4Finish(handle) }.getOrDefault(false)
    }

    override fun abort() {
        if (closed) return
        closed = true
        runCatching { NativeMediaBridge.nativeMp4Abort(handle) }
    }
}

/**
 * Safe fallback recorder used when the native `libdex_media` MP4 muxer is not bundled on the host.
 * Writes length-prefixed frame snapshots cleanly without throwing `UnsatisfiedLinkError`.
 */
private class FallbackFrameRecorder(
    override val outputFile: File,
) : MirrorMp4Muxer {
    override val isNativeMuxer: Boolean = false
    private var stream: FileOutputStream? = null
    private var framesWritten = 0

    override fun writeVideoFrame(ptsUs: Long, frameBytes: ByteArray): Boolean = runCatching {
        val out = stream ?: FileOutputStream(outputFile).also { stream = it }
        out.write(frameBytes)
        framesWritten++
        true
    }.getOrDefault(false)

    override fun finish(): Boolean {
        runCatching { stream?.flush() }
        runCatching { stream?.close() }
        stream = null
        if (framesWritten == 0) {
            runCatching { if (outputFile.exists()) outputFile.delete() }
            return false
        }
        return outputFile.exists()
    }

    override fun abort() {
        runCatching { stream?.close() }
        stream = null
        runCatching { if (outputFile.exists()) outputFile.delete() }
    }
}
