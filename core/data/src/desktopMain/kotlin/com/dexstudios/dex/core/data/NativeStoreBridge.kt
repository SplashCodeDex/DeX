package com.dexstudios.dex.core.data

import co.touchlab.kermit.Logger
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Desktop JNI bridge matching `native/dex-store/src/jni_bridge.rs`.
 * Degrades cleanly to [isAvailable] == false when `libdex_store` is absent.
 */
object NativeStoreBridge {
    private const val TAG = "NativeStoreBridge"

    @Volatile
    private var loadedSuccessfully: Boolean = false

    private val loaded: Boolean by lazy { loadNativeLibrary() }

    fun isAvailable(): Boolean = loaded

    private fun platformDirAndLibName(): Pair<String, String> {
        val os = System.getProperty("os.name", "").lowercase()
        val arch = System.getProperty("os.arch", "").lowercase()
        val normArch = if (arch.contains("aarch64") || arch.contains("arm64")) "aarch64" else "x64"
        return when {
            os.contains("win") -> "windows-$normArch" to "dex_store.dll"
            os.contains("mac") || os.contains("darwin") -> "macos-$normArch" to "libdex_store.dylib"
            else -> "linux-$normArch" to "libdex_store.so"
        }
    }

    private fun loadNativeLibrary(): Boolean {
        if (System.getProperty("dex.native.disabled") == "true") return false
        val (platformDir, libFileName) = platformDirAndLibName()

        val explicitPath = System.getProperty("dex.store.lib.path")?.trim()?.takeIf { it.isNotEmpty() }
            ?: System.getenv("DEX_STORE_LIB_PATH")?.trim()?.takeIf { it.isNotEmpty() }
        if (explicitPath != null) {
            val f = File(explicitPath)
            if (f.isFile && tryLoadFile(f)) return true
        }

        try {
            System.loadLibrary("dex_store")
            if (nativePing()) {
                loadedSuccessfully = true
                return true
            }
        } catch (_: Throwable) {
            // Fall through to classpath and workspace search.
        }

        val resourcePath = "/native/$platformDir/$libFileName"
        NativeStoreBridge::class.java.getResourceAsStream(resourcePath)?.use { input ->
            runCatching {
                val tempFile = Files.createTempFile("dex_store_", "_$libFileName").toFile()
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
    external fun nativeGetLastError(): String?

    @JvmStatic
    external fun nativeOpen(path: String, key32: ByteArray): Long

    @JvmStatic
    external fun nativeClose(handle: Long)

    @JvmStatic
    external fun nativeCompact(handle: Long): Boolean

    @JvmStatic
    external fun nativeSetClipboardPolicy(handle: Long, policyJson: String): Boolean

    @JvmStatic
    external fun nativeInsertClipboardItem(handle: Long, itemJson: String, nowMs: Long): String?

    @JvmStatic
    external fun nativeListClipboard(handle: Long, query: String?, nowMs: Long, limit: Int): String?

    @JvmStatic
    external fun nativeSetClipboardPin(handle: Long, id: String, pinned: Boolean): Boolean

    @JvmStatic
    external fun nativeReorderClipboardPins(handle: Long, idsJson: String): Boolean

    @JvmStatic
    external fun nativeUpsertTimeline(handle: Long, entryJson: String): Boolean

    @JvmStatic
    external fun nativeQueryTimeline(handle: Long, queryJson: String): String?

    @JvmStatic
    external fun nativeEnqueueOffline(handle: Long, itemJson: String): Boolean

    @JvmStatic
    external fun nativeNextDrainBatch(handle: Long, targetFingerprint: String, laneCode: Int, nowMs: Long, limit: Int): String?

    @JvmStatic
    external fun nativeVerifyQueueIntegrity(handle: Long, queueId: String): String?

    @JvmStatic
    external fun nativeCancelQueueItem(handle: Long, queueId: String): Boolean

    @JvmStatic
    external fun nativeCancelAllQueue(handle: Long, targetFingerprint: String?): Int

    @JvmStatic
    external fun nativeMarkQueueDelivered(handle: Long, queueId: String): Boolean

    @JvmStatic
    external fun nativeRecordPhotoBackup(handle: Long, recordJson: String): Boolean

    @JvmStatic
    external fun nativeFindPhotoBackup(handle: Long, mediaId: String, byteSize: Long, mtimeMs: Long, blake3Hex: String?): String?

    @JvmStatic
    external fun nativeRecordNotification(handle: Long, notifJson: String): Boolean

    @JvmStatic
    external fun nativeSearchNotifications(handle: Long, query: String?, limit: Int): String?
}
