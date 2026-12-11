package com.dexstudios.dex.mirror

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.dexstudios.dex.R
import com.dexstudios.dex.core.network.DeXPorts
import com.dexstudios.dex.core.protocol.FieldNames
import com.dexstudios.dex.core.protocol.MessageTypes
import com.dexstudios.dex.core.protocol.MirrorConfigPayload
import com.dexstudios.dex.core.protocol.ProtocolEnvelope
import com.dexstudios.dex.network.WebSocketClientService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import timber.log.Timber
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger

/**
 * Binary media frame header matching `native/dex-quic/src/stream_codec.rs` (24-byte header):
 * magic `0x44584D46` ("DXMF"), version `1`, kind (`1`=VideoH264, `3`=AudioOpus/PCM), flags,
 * sequence (u32), ptsUs (u64), payloadLen (u32).
 */
object MirrorFramePacketizer {
    private const val MAGIC = 0x44584D46
    private const val VERSION: Byte = 1
    const val KIND_VIDEO_H264: Byte = 1
    const val KIND_AUDIO_PCM: Byte = 3
    const val FLAG_KEYFRAME: Byte = 1
    const val HEADER_BYTES = 24

    fun pack(kind: Byte, isKeyframe: Boolean, sequence: Int, ptsUs: Long, payload: ByteArray): ByteArray {
        val out = ByteArray(HEADER_BYTES + payload.size)
        val buf = ByteBuffer.wrap(out).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(MAGIC)
        buf.put(VERSION)
        buf.put(kind)
        buf.put(if (isKeyframe) FLAG_KEYFRAME else 0)
        buf.put(0) // reserved
        buf.putInt(sequence)
        buf.putLong(ptsUs)
        buf.putInt(payload.size)
        System.arraycopy(payload, 0, out, HEADER_BYTES, payload.size)
        return out
    }
}

/** Adaptive bitrate helper for hardware H.264 mirroring on congested Wi-Fi. */
class MirrorBitrateController(
    initialBitrateBps: Int = DEFAULT_BITRATE_BPS,
    private val minBitrateBps: Int = MIN_BITRATE_BPS,
    private val maxBitrateBps: Int = MAX_BITRATE_BPS,
) {
    var currentBitrateBps: Int = initialBitrateBps.coerceIn(minBitrateBps, maxBitrateBps)
        private set

    fun onCongestion(): Int {
        currentBitrateBps = (currentBitrateBps * 3 / 4).coerceAtLeast(minBitrateBps)
        return currentBitrateBps
    }

    fun onHealthyLink(): Int {
        currentBitrateBps = (currentBitrateBps + 500_000).coerceAtMost(maxBitrateBps)
        return currentBitrateBps
    }

    companion object {
        const val MIN_BITRATE_BPS = 1_000_000
        const val DEFAULT_BITRATE_BPS = 4_000_000
        const val MAX_BITRATE_BPS = 8_000_000
    }
}

/**
 * Play-Store-safe View-Only Screen Mirroring capture service (Phase 8):
 * - Uses standard Android [MediaProjection] (`foregroundServiceType="mediaProjection"`) requiring
 *   explicit user approval via Android's system capture dialog every session.
 * - Hardware-accelerated H.264 encoding via [MediaCodec] + [VirtualDisplay] with adaptive bitrate.
 * - Optional Android 10+ [AudioPlaybackCaptureConfiguration] for app audio (only if user grants
 *   standard `RECORD_AUDIO`; degrades cleanly to video-only otherwise).
 * - Strictly trust-gated: immediately terminates capture if the WebSocket session loses trust.
 * - ZERO Accessibility Service, ZERO ADB/Wireless Debugging, ZERO root/elevation.
 */
class ScreenMirrorCaptureService : Service() {

    private val webSocketClientService: WebSocketClientService by inject()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sequenceCounter = AtomicInteger(0)
    private val bitrateController = MirrorBitrateController()

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var videoEncoder: MediaCodec? = null
    private var audioRecord: AudioRecord? = null
    private var encodeJob: Job? = null
    private var audioJob: Job? = null

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Timber.i("ScreenMirrorCaptureService: MediaProjection stopped by system/user")
            stopMirroringAndSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopMirroringAndSelf()
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val resultData = intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        if (resultCode != Activity.RESULT_OK || resultData == null) {
            Timber.w("ScreenMirrorCaptureService: missing MediaProjection user consent token")
            stopSelf()
            return START_NOT_STICKY
        }

        // Satisfy Android 12+ foreground-service contract as soon as the MediaProjection consent
        // token is present so an untrusted-session race never triggers ForegroundServiceDidNotStartInTimeException.
        startForegroundMediaProjectionNotification()

        if (!webSocketClientService.isSessionTrusted) {
            Timber.w("ScreenMirrorCaptureService: refusing capture — no trusted peer session")
            stopMirroringAndSelf()
            return START_NOT_STICKY
        }

        val captureAudio = intent.getBooleanExtra(EXTRA_CAPTURE_AUDIO, true)

        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        val projection = projectionManager?.getMediaProjection(resultCode, resultData)
        if (projection == null) {
            Timber.e("ScreenMirrorCaptureService: failed to obtain MediaProjection")
            stopSelf()
            return START_NOT_STICKY
        }

        mediaProjection = projection
        projection.registerCallback(projectionCallback, null)
        startCapturePipeline(projection, captureAudio)
        return START_NOT_STICKY
    }

    private fun startForegroundMediaProjectionNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm != null) {
            val channel = NotificationChannel(
                CHANNEL_MIRROR,
                getString(R.string.notif_channel_mirror_title),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.notif_channel_mirror_desc)
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }

        val stopIntent = Intent(this, ScreenMirrorCaptureService::class.java).apply { action = ACTION_STOP }
        val stopPendingIntent = PendingIntent.getService(
            this,
            9001,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_MIRROR)
            .setContentTitle(getString(R.string.mirror_active_title))
            .setContentText(getString(R.string.mirror_active_desc))
            .setSmallIcon(R.drawable.ic_stat_dex)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, getString(R.string.mirror_stop_action), stopPendingIntent)
            .build()

        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
        )
    }

    private fun startCapturePipeline(projection: MediaProjection, requestedAudio: Boolean) {
        val metrics = resources.displayMetrics
        val (width, height) = computeScaledResolution(metrics.widthPixels, metrics.heightPixels, MAX_SHORT_EDGE_PX)
        val dpi = metrics.densityDpi.coerceAtLeast(160)
        val audioEnabled = requestedAudio && hasRecordAudioPermission()

        runCatching {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrateController.currentBitrateBps)
                setInteger(MediaFormat.KEY_FRAME_RATE, TARGET_FPS)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            }
            val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = encoder.createInputSurface()
            encoder.start()
            videoEncoder = encoder

            virtualDisplay = projection.createVirtualDisplay(
                "DeXViewOnlyMirror",
                width,
                height,
                dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                surface,
                null,
                null,
            )

            val configPayload = MirrorConfigPayload(
                width = width,
                height = height,
                fps = TARGET_FPS,
                quicStreamPort = webSocketClientService.connectedQuicPort.takeIf { it > 0 } ?: DeXPorts.QUIC,
                codec = FieldNames.CODEC_H264,
                audioEnabled = audioEnabled,
                audioCodec = if (audioEnabled) FieldNames.AUDIO_CODEC_OPUS else null,
                bitrateBps = bitrateController.currentBitrateBps,
            )
            webSocketClientService.sendTrustedMessage(
                ProtocolEnvelope.envelopeOfPayload(MessageTypes.MIRROR_CONFIG, configPayload),
            )
            _isMirroring.value = true

            encodeJob = scope.launch { drainVideoEncoder(encoder) }
            if (audioEnabled) {
                startAudioPlaybackCapture(projection)
            }
            Timber.i("ScreenMirrorCaptureService: view-only mirror started (%dx%d@%dfps audio=%s)", width, height, TARGET_FPS, audioEnabled)
        }.onFailure {
            Timber.e(it, "ScreenMirrorCaptureService: failed to initialize H.264 pipeline")
            stopMirroringAndSelf()
        }
    }

    private fun drainVideoEncoder(encoder: MediaCodec) {
        val bufferInfo = MediaCodec.BufferInfo()
        var consecutiveSlowSends = 0
        while (scope.isActive && _isMirroring.value) {
            if (!webSocketClientService.isSessionTrusted) {
                Timber.w("ScreenMirrorCaptureService: trust lost mid-stream, stopping")
                stopMirroringAndSelf()
                return
            }
            val outputIndex = runCatching { encoder.dequeueOutputBuffer(bufferInfo, 25_000L) }.getOrElse { -1 }
            if (outputIndex >= 0) {
                try {
                    val outBuf = encoder.getOutputBuffer(outputIndex)
                    if (outBuf != null && bufferInfo.size > 0) {
                        outBuf.position(bufferInfo.offset)
                        outBuf.limit(bufferInfo.offset + bufferInfo.size)
                        val bytes = ByteArray(bufferInfo.size)
                        outBuf.get(bytes)
                        val isKey = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0 ||
                            (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                        val packet = MirrorFramePacketizer.pack(
                            kind = MirrorFramePacketizer.KIND_VIDEO_H264,
                            isKeyframe = isKey,
                            sequence = sequenceCounter.incrementAndGet(),
                            ptsUs = bufferInfo.presentationTimeUs,
                            payload = bytes,
                        )
                        val sent = webSocketClientService.sendTrustedBinary(packet)
                        if (!sent) {
                            consecutiveSlowSends++
                            if (consecutiveSlowSends >= 5) {
                                adjustEncoderBitrate(encoder, bitrateController.onCongestion())
                                consecutiveSlowSends = 0
                            }
                        } else {
                            consecutiveSlowSends = 0
                        }
                    }
                } finally {
                    runCatching { encoder.releaseOutputBuffer(outputIndex, false) }
                }
            }
        }
    }

    private fun adjustEncoderBitrate(encoder: MediaCodec, newBitrateBps: Int) {
        runCatching {
            val params = Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, newBitrateBps) }
            encoder.setParameters(params)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startAudioPlaybackCapture(projection: MediaProjection) {
        if (!hasRecordAudioPermission()) return
        runCatching {
            val captureConfig = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()
            val audioFormat = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(AUDIO_SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build()
            val minBuf = AudioRecord.getMinBufferSize(
                AUDIO_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_STEREO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(3840)

            val record = AudioRecord.Builder()
                .setAudioFormat(audioFormat)
                .setBufferSizeInBytes(minBuf * 2)
                .setAudioPlaybackCaptureConfig(captureConfig)
                .build()
            audioRecord = record
            record.startRecording()

            audioJob = scope.launch {
                val pcmBuf = ByteArray(3840) // 20 ms stereo 48 kHz 16-bit PCM
                while (isActive && _isMirroring.value && webSocketClientService.isSessionTrusted) {
                    val read = record.read(pcmBuf, 0, pcmBuf.size)
                    if (read > 0) {
                        val payload = if (read == pcmBuf.size) pcmBuf.copyOf() else pcmBuf.copyOf(read)
                        val packet = MirrorFramePacketizer.pack(
                            kind = MirrorFramePacketizer.KIND_AUDIO_PCM,
                            isKeyframe = false,
                            sequence = sequenceCounter.incrementAndGet(),
                            ptsUs = System.nanoTime() / 1000L,
                            payload = payload,
                        )
                        webSocketClientService.sendTrustedBinary(packet)
                    }
                }
            }
        }.onFailure {
            Timber.w(it, "ScreenMirrorCaptureService: AudioPlaybackCapture unavailable; continuing video-only")
        }
    }

    private fun hasRecordAudioPermission(): Boolean = ContextCompat.checkSelfPermission(
        this,
        Manifest.permission.RECORD_AUDIO,
    ) == PackageManager.PERMISSION_GRANTED

    private fun stopMirroringAndSelf() {
        val wasMirroring = _isMirroring.value
        _isMirroring.value = false
        encodeJob?.cancel()
        audioJob?.cancel()
        runCatching { audioRecord?.stop() }
        runCatching { audioRecord?.release() }
        audioRecord = null
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { videoEncoder?.stop() }
        runCatching { videoEncoder?.release() }
        videoEncoder = null
        runCatching { mediaProjection?.unregisterCallback(projectionCallback) }
        runCatching { mediaProjection?.stop() }
        mediaProjection = null
        if (wasMirroring && webSocketClientService.isSessionTrusted) {
            webSocketClientService.sendTrustedMessage(ProtocolEnvelope.envelopeOf(MessageTypes.MIRROR_STOP))
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopMirroringAndSelf()
        scope.cancel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.dexstudios.dex.mirror.ACTION_START"
        const val ACTION_STOP = "com.dexstudios.dex.mirror.ACTION_STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_CAPTURE_AUDIO = "capture_audio"

        private const val CHANNEL_MIRROR = "dex_mirror_channel_v1"
        private const val NOTIFICATION_ID = 4848
        private const val TARGET_FPS = 30
        private const val MAX_SHORT_EDGE_PX = 720
        private const val AUDIO_SAMPLE_RATE = 48_000

        private val _isMirroring = MutableStateFlow(false)
        val isMirroring: StateFlow<Boolean> = _isMirroring.asStateFlow()

        /** Scales screen dimensions cleanly to even H.264 macroblock multiples bounded by [maxShortEdge]. */
        internal fun computeScaledResolution(rawWidth: Int, rawHeight: Int, maxShortEdge: Int = MAX_SHORT_EDGE_PX): Pair<Int, Int> {
            val w = rawWidth.coerceAtLeast(320)
            val h = rawHeight.coerceAtLeast(320)
            val shortEdge = minOf(w, h)
            val scale = if (shortEdge > maxShortEdge) maxShortEdge.toFloat() / shortEdge.toFloat() else 1f
            val scaledW = ((w * scale).toInt() and 0xFFFE).coerceAtLeast(320)
            val scaledH = ((h * scale).toInt() and 0xFFFE).coerceAtLeast(320)
            return scaledW to scaledH
        }

        fun startCapture(context: Context, resultCode: Int, data: Intent, captureAudio: Boolean = true) {
            if (resultCode != Activity.RESULT_OK) return
            val intent = Intent(context, ScreenMirrorCaptureService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
                putExtra(EXTRA_CAPTURE_AUDIO, captureAudio)
            }
            context.startForegroundService(intent)
        }

        fun stopCapture(context: Context) {
            val intent = Intent(context, ScreenMirrorCaptureService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }
}
