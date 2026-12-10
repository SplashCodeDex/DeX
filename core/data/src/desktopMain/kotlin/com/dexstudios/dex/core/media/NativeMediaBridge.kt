package com.dexstudios.dex.core.media

import co.touchlab.kermit.Logger
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Desktop JNI bridge matching `native/dex-media/src/jni_bridge.rs`.
 * Degrades cleanly to [isAvailable] == false when `libdex_media` is absent.
 */
object NativeMediaBridge {
    private const val TAG = "NativeMediaBridge"

    @Volatile
    private var loadedSuccessfully: Boolean = false

    private val loaded: Boolean by lazy { loadNativeLibrary() }

    fun isAvailable(): Boolean = loaded

    fun hashBytesHexOrNull(data: ByteArray): String? = if (isAvailable()) runCatching { nativeHashBytesHex(data) }.getOrNull() else null

    fun hashFileHexOrNull(path: String): String? = if (isAvailable()) runCatching { nativeHashFileHex(path) }.getOrNull() else null

    private fun platformDirAndLibName(): Pair<String, String> {
        val os = System.getProperty("os.name", "").lowercase()
        val arch = System.getProperty("os.arch", "").lowercase()
        val normArch = if (arch.contains("aarch64") || arch.contains("arm64")) "aarch64" else "x64"
        return when {
            os.contains("win") -> "windows-$normArch" to "dex_media.dll"
            os.contains("mac") || os.contains("darwin") -> "macos-$normArch" to "libdex_media.dylib"
            else -> "linux-$normArch" to "libdex_media.so"
        }
    }

    private fun loadNativeLibrary(): Boolean {
        if (System.getProperty("dex.native.disabled") == "true") return false
        val (platformDir, libFileName) = platformDirAndLibName()

        val explicitPath = System.getProperty("dex.media.lib.path")?.trim()?.takeIf { it.isNotEmpty() }
            ?: System.getenv("DEX_MEDIA_LIB_PATH")?.trim()?.takeIf { it.isNotEmpty() }
        if (explicitPath != null) {
            val f = File(explicitPath)
            if (f.isFile && tryLoadFile(f)) return true
        }

        try {
            System.loadLibrary("dex_media")
            if (nativePing()) {
                loadedSuccessfully = true
                return true
            }
        } catch (_: Throwable) {
            // Fall through to classpath and workspace search.
        }

        val resourcePath = "/native/$platformDir/$libFileName"
        NativeMediaBridge::class.java.getResourceAsStream(resourcePath)?.use { input ->
            runCatching {
                val tempFile = Files.createTempFile("dex_media_", "_$libFileName").toFile()
                tempFile.deleteOnExit()
                Files.copy(input, tempFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
                if (tryLoadFile(tempFile)) return true
            }.onFailure { Logger.w("[$TAG] Failed to extract $resourcePath: ${it.message}") }
        }

        val candidates = listOf(
            File("native/target/release/$libFileName"),
            File("../native/target/release/$libFileName"),
            File("../../native/target/release/$libFileName"),
            File("native/target/debug/$libFileName"),
            File("../native/target/debug/$libFileName"),
            File("../../native/target/debug/$libFileName"),
        )
        for (candidate in candidates) {
            if (candidate.isFile && tryLoadFile(candidate.canonicalFile)) return true
        }
        return false
    }

    private fun tryLoadFile(file: File): Boolean = try {
        System.load(file.absolutePath)
        val ok = nativePing()
        if (ok) loadedSuccessfully = true
        ok
    } catch (t: Throwable) {
        Logger.w("[$TAG] Failed to load ${file.absolutePath}: ${t.message}")
        false
    }

    @JvmStatic
    external fun nativePing(): Boolean

    @JvmStatic
    external fun nativeHashBytesHex(data: ByteArray): String?

    @JvmStatic
    external fun nativeHashFileHex(path: String): String?

    @JvmStatic
    external fun nativeHasherOpen(): Long

    @JvmStatic
    external fun nativeHasherUpdate(handle: Long, data: ByteArray, len: Int): Boolean

    @JvmStatic
    external fun nativeHasherFinishHex(handle: Long): String?

    @JvmStatic
    external fun nativeInspectAnnexB(codec: Int, data: ByteArray): Long

    @JvmStatic
    external fun nativePacerCreate(minDelayUs: Long, maxDelayUs: Long, targetFps: Int, maxBufferedFrames: Int): Long

    @JvmStatic
    external fun nativePacerPush(handle: Long, seq: Int, ptsUs: Long, arrivalUs: Long, isKeyframe: Boolean, data: ByteArray): Int

    @JvmStatic
    external fun nativePacerPopReady(handle: Long, nowUs: Long): ByteArray?

    @JvmStatic
    external fun nativePacerDestroy(handle: Long)

    @JvmStatic
    external fun nativeMp4Create(path: String, width: Int, height: Int, fps: Int, audioCodec: Int, audioSampleRate: Int, audioChannels: Int): Long

    @JvmStatic
    external fun nativeMp4WriteVideoAnnexB(handle: Long, ptsUs: Long, data: ByteArray): Int

    @JvmStatic
    external fun nativeMp4WriteAudio(handle: Long, ptsUs: Long, data: ByteArray): Int

    @JvmStatic
    external fun nativeMp4Finish(handle: Long): Boolean

    @JvmStatic
    external fun nativeMp4Abort(handle: Long)
}
