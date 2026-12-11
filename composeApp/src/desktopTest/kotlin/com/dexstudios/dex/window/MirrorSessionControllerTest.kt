package com.dexstudios.dex.window

import com.dexstudios.dex.core.network.IMirrorEngine
import com.dexstudios.dex.core.network.MirrorConfig
import com.dexstudios.dex.platform.DesktopClipboardBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.After
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MirrorSessionControllerTest {
    private val tempDir = Files.createTempDirectory("dex_mirror_ctrl_test")

    @After
    fun tearDown() {
        tempDir.toFile().deleteRecursively()
    }

    private class FakeMirrorEngine : IMirrorEngine {
        override val latestFrame = MutableStateFlow<ByteArray?>(null)
        override val config = MutableStateFlow<MirrorConfig?>(MirrorConfig(width = 1080, height = 1920, fps = 30))
        override var textSender: ((String) -> Unit)? = null
        override var frameSender: ((ByteArray) -> Unit)? = null

        override fun updateConfig(width: Int, height: Int, fps: Int) {
            config.value = MirrorConfig(width = width, height = height, fps = fps)
        }
        override fun stop() {}
        override fun receiveFrame(frame: ByteArray) {
            latestFrame.value = frame
        }
    }

    @Test
    fun `screenshot saves PNG non-destructively and copies to clipboard, and MP4 recording lifecycle records frames cleanly`() {
        val downloadsDir = tempDir.resolve("Downloads").toFile().apply { mkdirs() }
        val copiedPngs = mutableListOf<ByteArray>()
        val clipboardBridge = DesktopClipboardBridge(
            blobDir = tempDir.resolve("blobs").toFile(),
            nativeReader = { null },
            nativeTextWriter = { false },
            nativePngWriter = {
                copiedPngs.add(it)
                true
            },
            awtReader = { null },
            awtTextWriter = { false },
            awtPngWriter = { false },
        )

        var clock = 1_770_000_000_000L
        var writtenFrames = 0
        var finishedCalled = false
        var abortedCalled = false

        val fakeMuxerFactory: (File, Int, Int, Int) -> MirrorMp4Muxer = { file, _, _, _ ->
            object : MirrorMp4Muxer {
                override val outputFile: File = file
                override val isNativeMuxer: Boolean = true
                override fun writeVideoFrame(ptsUs: Long, frameBytes: ByteArray): Boolean {
                    writtenFrames++
                    file.appendBytes(frameBytes)
                    return true
                }
                override fun finish(): Boolean {
                    finishedCalled = true
                    return writtenFrames > 0
                }
                override fun abort() {
                    abortedCalled = true
                }
            }
        }

        val controller = MirrorSessionController(
            mirrorEngine = FakeMirrorEngine(),
            downloadsDirProvider = { downloadsDir },
            clipboardBridge = clipboardBridge,
            muxerFactory = fakeMuxerFactory,
            nowMillis = { clock },
        )

        // State toggles & timer formatting
        assertTrue(controller.toggleAudioMute())
        assertFalse(controller.toggleAudioMute())
        assertTrue(controller.toggleLandscape())
        assertTrue(controller.toggleFullscreen())
        assertEquals("02:05", MirrorSessionController.formatTimer(125L))

        // Screenshot fails gracefully with no frame
        val emptyShot = controller.captureScreenshot(null)
        assertNull(emptyShot.savedFile)
        assertFalse(emptyShot.copiedToClipboard)

        // Screenshot with PNG frame writes non-destructively & copies to clipboard
        val pngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3)
        val shot1 = controller.captureScreenshot(pngHeader)
        val saved1 = shot1.savedFile
        assertNotNull(saved1)
        assertTrue(saved1.exists())
        assertTrue(shot1.copiedToClipboard)
        assertEquals(1, copiedPngs.size)

        val shot2 = controller.captureScreenshot(pngHeader)
        val saved2 = shot2.savedFile
        assertNotNull(saved2)
        assertTrue(saved2.name != saved1.name, "Must never overwrite existing screenshot")

        // Recording start -> feed frames -> timer tick -> stop
        assertTrue(controller.toggleRecording())
        assertTrue(controller.isRecording.value)
        clock += 3_000L
        controller.onVideoFrameArrived(byteArrayOf(0, 0, 0, 1, 0x65))
        controller.onVideoFrameArrived(byteArrayOf(0, 0, 0, 1, 0x41))
        controller.tickRecordingTimer()
        assertEquals(3L, controller.recordingElapsedSec.value)

        val summary = controller.stopRecording()
        assertNotNull(summary)
        assertTrue(summary.succeeded)
        assertTrue(finishedCalled)
        assertEquals(2, summary.frameCount)
        assertEquals(3L, summary.durationSec)
        assertFalse(controller.isRecording.value)
        assertFalse(abortedCalled)
    }
}
