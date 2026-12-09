package com.dexstudios.dex.overlay

import co.touchlab.kermit.Logger
import com.dexstudios.dex.core.network.DeviceConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Clip
import javax.sound.sampled.LineEvent
import kotlin.math.exp
import kotlin.math.sin

/** Minimal ringtone control surface so call bridges can be verified without host audio hardware. */
interface RingtoneController {
    fun startRingtone()
    fun stopRingtone()
}

/**
 * Desktop audio feedback engine for DeX notifications.
 *
 * Provides:
 * - High-fidelity in-memory synthesized harmonic chime (zero disk I/O latency)
 * - Repeating in-memory synthesized incoming-call ringtone with clean stop semantics
 * - Custom audio file playback when specified
 * - Preference gating via [DeviceConfig.notificationSoundEnabled]
 * - Non-blocking asynchronous audio dispatch
 */
class OverlaySoundService(private val deviceConfig: DeviceConfig, private val scope: CoroutineScope) : RingtoneController {
    private var customAudioFile: File? = null
    private val synthesizedChimePcm: ByteArray by lazy { generateHarmonicChimePcm() }
    private val synthesizedRingtonePcm: ByteArray by lazy { generateRingtonePulsePcm() }

    private val ringtoneLock = Any()
    private var ringtoneJob: Job? = null
    private val activeRingtoneClip = AtomicReference<Clip?>(null)

    /**
     * Set a custom audio file (.wav, .aiff) for notification sounds.
     */
    fun setCustomAudioFile(file: File) {
        if (file.exists() && file.isFile) {
            customAudioFile = file
            Logger.i("OverlaySoundService: Custom audio file registered: ${file.absolutePath}")
        }
    }

    private var lastPlayEpochMs: Long = 0L

    companion object {
        const val AUDIO_COOLDOWN_MS = 1_500L
        const val RINGTONE_CADENCE_MS = 2_400L
    }

    /**
     * Plays the notification chime if sounds are enabled in [DeviceConfig].
     */
    fun playNotificationSound() {
        if (!deviceConfig.notificationSoundEnabled) return

        val now = System.currentTimeMillis()
        if (now - lastPlayEpochMs < AUDIO_COOLDOWN_MS) {
            // Suppress audio spam within 1.5s cooldown window
            return
        }
        lastPlayEpochMs = now

        scope.launch(Dispatchers.IO) {
            try {
                val custom = customAudioFile
                if (custom != null && custom.exists()) {
                    playAudioFile(custom)
                } else {
                    playSynthesizedChime()
                }
            } catch (e: Throwable) {
                Logger.w("OverlaySoundService: Audio playback failed: ${e.message}")
            }
        }
    }

    /**
     * Starts a repeating incoming-call ringtone until [stopRingtone] is called.
     * Respects [DeviceConfig.notificationSoundEnabled] and is safe to call idempotently.
     */
    override fun startRingtone() {
        if (!deviceConfig.notificationSoundEnabled) return
        synchronized(ringtoneLock) {
            if (ringtoneJob?.isActive == true) return
            ringtoneJob = scope.launch(Dispatchers.IO) {
                try {
                    while (isActive) {
                        if (!deviceConfig.notificationSoundEnabled) break
                        playSynthesizedRingtonePulse()
                        delay(RINGTONE_CADENCE_MS)
                    }
                } catch (_: kotlinx.coroutines.CancellationException) {
                    // Expected on stopRingtone()
                } catch (e: Throwable) {
                    Logger.w("OverlaySoundService: Ringtone playback failed: ${e.message}")
                } finally {
                    closeActiveRingtoneClip()
                }
            }
        }
    }

    /** Immediately stops any active incoming-call ringtone and releases its audio clip. */
    override fun stopRingtone() {
        synchronized(ringtoneLock) {
            ringtoneJob?.cancel()
            ringtoneJob = null
        }
        closeActiveRingtoneClip()
    }

    private fun closeActiveRingtoneClip() {
        activeRingtoneClip.getAndSet(null)?.let { clip ->
            runCatching { clip.stop() }
            runCatching { clip.close() }
        }
    }

    private fun playAudioFile(file: File) {
        AudioSystem.getAudioInputStream(file).use { audioStream ->
            val clip: Clip = AudioSystem.getClip()
            clip.addLineListener { event ->
                if (event.type == LineEvent.Type.STOP) {
                    runCatching { clip.close() }
                }
            }
            clip.open(audioStream)
            clip.start()
        }
    }

    private fun playSynthesizedChime() {
        val format = AudioFormat(44100f, 16, 1, true, false)
        val stream = AudioInputStream(
            ByteArrayInputStream(synthesizedChimePcm),
            format,
            (synthesizedChimePcm.size / 2).toLong(),
        )
        val clip: Clip = AudioSystem.getClip()
        clip.addLineListener { event ->
            if (event.type == LineEvent.Type.STOP) {
                runCatching { clip.close() }
            }
        }
        clip.open(stream)
        clip.start()
    }

    private fun playSynthesizedRingtonePulse() {
        closeActiveRingtoneClip()
        val format = AudioFormat(44100f, 16, 1, true, false)
        val stream = AudioInputStream(
            ByteArrayInputStream(synthesizedRingtonePcm),
            format,
            (synthesizedRingtonePcm.size / 2).toLong(),
        )
        val clip: Clip = AudioSystem.getClip()
        clip.addLineListener { event ->
            if (event.type == LineEvent.Type.STOP) {
                activeRingtoneClip.compareAndSet(clip, null)
                runCatching { clip.close() }
            }
        }
        activeRingtoneClip.set(clip)
        clip.open(stream)
        clip.start()
    }

    /**
     * Generates a 44.1kHz 16-bit mono dual-tone harmonic chime (880Hz A5 + 1320Hz E6)
     * with exponential smooth decay for an elegant Apple-style notification tone.
     */
    private fun generateHarmonicChimePcm(): ByteArray {
        val sampleRate = 44100
        val durationSeconds = 0.45
        val numSamples = (sampleRate * durationSeconds).toInt()
        val pcmData = ByteArray(numSamples * 2)

        val freq1 = 880.0 // A5
        val freq2 = 1320.0 // E6 (5th harmonic)

        for (i in 0 until numSamples) {
            val time = i.toDouble() / sampleRate
            val envelope = exp(-time * 8.0) // Soft exponential fade

            // First tone strikes immediately, second harmonic peaks at 0.06s
            val tone1 = sin(2.0 * Math.PI * freq1 * time) * envelope
            val tone2 = if (time >= 0.05) {
                sin(2.0 * Math.PI * freq2 * (time - 0.05)) * exp(-(time - 0.05) * 10.0) * 0.7
            } else {
                0.0
            }

            val mixed = ((tone1 + tone2) * 0.40).coerceIn(-1.0, 1.0)
            val sampleVal = (mixed * 32767.0).toInt().toShort()

            pcmData[i * 2] = (sampleVal.toInt() and 0xFF).toByte()
            pcmData[i * 2 + 1] = ((sampleVal.toInt() shr 8) and 0xFF).toByte()
        }

        return pcmData
    }

    /**
     * Generates a warm 1.0s three-note ascending ringtone phrase (C5 -> E5 -> G5 -> C6)
     * synthesized in memory with soft attack/decay envelopes.
     */
    private fun generateRingtonePulsePcm(): ByteArray {
        val sampleRate = 44100
        val durationSeconds = 1.0
        val numSamples = (sampleRate * durationSeconds).toInt()
        val pcmData = ByteArray(numSamples * 2)

        val notes = doubleArrayOf(523.25, 659.25, 783.99, 1046.50) // C5, E5, G5, C6
        val offsets = doubleArrayOf(0.0, 0.16, 0.32, 0.48)

        for (i in 0 until numSamples) {
            val time = i.toDouble() / sampleRate
            var sample = 0.0
            for (n in notes.indices) {
                val dt = time - offsets[n]
                if (dt >= 0.0) {
                    val attack = (dt / 0.012).coerceAtMost(1.0)
                    val decay = exp(-dt * 6.5)
                    sample += sin(2.0 * Math.PI * notes[n] * dt) * attack * decay * 0.32
                }
            }
            val clamped = sample.coerceIn(-1.0, 1.0)
            val pcm = (clamped * 32767.0).toInt().toShort()
            pcmData[i * 2] = (pcm.toInt() and 0xFF).toByte()
            pcmData[i * 2 + 1] = ((pcm.toInt() shr 8) and 0xFF).toByte()
        }

        return pcmData
    }
}
