package com.dexstudios.dex.core.network.quic

import co.touchlab.kermit.Logger
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * JNI bridge into the Rust `dex_quic` (`quinn` + `h3` + `rustls`) native library.
 *
 * Loading degrades gracefully when the native shared library is not bundled in a
 * particular dev/CI environment: [isAvailable] returns `false` and callers fall back
 * to the Ktor HTTPS/TCP transport without crashing.
 */
object NativeQuicBridge {
    private const val TAG = "NativeQuicBridge"

    /** Transient transport / network / connection failure (safe to fall back to HTTPS). */
    const val ERR_TRANSPORT = -1

    /**
     * TLS certificate pin mismatch (MITM or rotated peer certificate).
     * Callers MUST treat this as a terminal security error and NEVER downgrade to HTTPS or plain HTTP.
     */
    const val ERR_CERT_PIN_MISMATCH = -2

    @Volatile
    private var loadedSuccessfully: Boolean = false

    private val loaded: Boolean by lazy { loadNativeLibrary() }

    fun isAvailable(): Boolean = loaded

    /** Clears a single host pin in Rust if the native library is already loaded (no-op in unit tests). */
    fun clearHostPinIfLoaded(host: String) {
        if (loadedSuccessfully) {
            runCatching { nativeClearHostPin(host) }
        }
    }

    /** Clears all host pins in Rust if the native library is already loaded (no-op in unit tests). */
    fun clearAllPinsIfLoaded() {
        if (loadedSuccessfully) {
            runCatching { nativeClearAllPins() }
        }
    }

    /** Sets a single host pin in Rust if the native library is already loaded. */
    fun setHostPinIfLoaded(host: String, sha256Hex: String): Boolean {
        if (!loadedSuccessfully) return false
        return runCatching { nativeSetHostPin(host, sha256Hex) }.getOrDefault(false)
    }

    private fun platformDirAndLibName(): Pair<String, String> {
        val os = System.getProperty("os.name", "").lowercase()
        val arch = System.getProperty("os.arch", "").lowercase()
        val normArch = when {
            arch.contains("aarch64") || arch.contains("arm64") -> "aarch64"
            else -> "x64"
        }
        return when {
            os.contains("win") -> "windows-$normArch" to "dex_quic.dll"
            os.contains("mac") || os.contains("darwin") -> "macos-$normArch" to "libdex_quic.dylib"
            else -> "linux-$normArch" to "libdex_quic.so"
        }
    }

    private fun loadNativeLibrary(): Boolean {
        val (platformDir, libFileName) = platformDirAndLibName()

        // 1. Explicit override (tests / custom packaging)
        val explicitPath = System.getProperty("dex.quic.lib.path")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: System.getenv("DEX_QUIC_LIB_PATH")?.trim()?.takeIf { it.isNotEmpty() }
        if (explicitPath != null) {
            val f = File(explicitPath)
            if (f.isFile && tryLoadFile(f)) return true
        }

        // 2. Standard java.library.path
        try {
            System.loadLibrary("dex_quic")
            if (nativePing()) {
                loadedSuccessfully = true
                return true
            }
        } catch (_: UnsatisfiedLinkError) {
            // Fall through to classpath / workspace lookups.
        }

        // 3. Classpath-bundled native library (`/native/<os>-<arch>/<lib>`)
        val resourcePath = "/native/$platformDir/$libFileName"
        val stream = NativeQuicBridge::class.java.getResourceAsStream(resourcePath)
        if (stream != null) {
            try {
                stream.use { input ->
                    val tempFile = Files.createTempFile("dex_quic_", "_$libFileName").toFile()
                    tempFile.deleteOnExit()
                    Files.copy(input, tempFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    if (tryLoadFile(tempFile)) return true
                }
            } catch (t: Throwable) {
                Logger.w("[$TAG] Failed to extract bundled $resourcePath: ${t.message}")
            }
        }

        // 4. Local workspace cargo build output (dev & Gradle test runs)
        val candidates = listOf(
            File("native/dex-quic/target/release/$libFileName"),
            File("../native/dex-quic/target/release/$libFileName"),
            File("../../native/dex-quic/target/release/$libFileName"),
            File("native/dex-quic/target/debug/$libFileName"),
            File("../native/dex-quic/target/debug/$libFileName"),
            File("../../native/dex-quic/target/debug/$libFileName"),
        )
        for (candidate in candidates) {
            if (candidate.isFile && tryLoadFile(candidate.canonicalFile)) {
                return true
            }
        }

        Logger.i("[$TAG] Native dex_quic library not found for $platformDir; falling back to HTTPS/TCP")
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
    external fun nativeSetHostPin(host: String, sha256Hex: String): Boolean

    @JvmStatic
    external fun nativeGetHostPin(host: String): String?

    @JvmStatic
    external fun nativeClearHostPin(host: String)

    @JvmStatic
    external fun nativeClearAllPins()

    @JvmStatic
    external fun nativeGetLastError(): String?

    @JvmStatic
    external fun nativeOpenUpload(ip: String, port: Int, pathAndQuery: String, contentLength: Long): Long

    @JvmStatic
    external fun nativeWriteUploadChunk(handle: Long, data: ByteArray, len: Int): Boolean

    @JvmStatic
    external fun nativeFinishUpload(handle: Long): Int

    @JvmStatic
    external fun nativeOpenDownload(ip: String, port: Int, pathAndQuery: String): LongArray

    @JvmStatic
    external fun nativeReadDownloadChunk(handle: Long, outBuf: ByteArray): Int

    @JvmStatic
    external fun nativeCloseDownload(handle: Long)

    @JvmStatic
    external fun nativeCancelTransfer(handle: Long)

    @JvmStatic
    external fun nativeStartServer(bindHost: String, port: Int, certChain: Array<ByteArray>, privateKeyPkcs8Der: ByteArray, upstreamBaseUrl: String): LongArray

    @JvmStatic
    external fun nativeStopServer(handle: Long)

    @JvmStatic
    external fun nativeOpenDownloadRange(ip: String, port: Int, pathAndQuery: String, rangeStart: Long, rangeEnd: Long, bearerToken: String?): LongArray

    @JvmStatic
    external fun nativeRegisterMediaFile(token: String, filePath: String, contentType: String, bearerToken: String): Boolean

    @JvmStatic
    external fun nativeUnregisterMediaFile(token: String)

    /** Registers a local media file with the Rust HTTP/3 QUIC server if loaded (no-op otherwise). */
    fun registerMediaFileIfLoaded(token: String, filePath: String, contentType: String, bearerToken: String): Boolean {
        if (!loadedSuccessfully) return false
        return runCatching { nativeRegisterMediaFile(token, filePath, contentType, bearerToken) }.getOrDefault(false)
    }

    /** Unregisters a previously registered local media file token if loaded (no-op otherwise). */
    fun unregisterMediaFileIfLoaded(token: String) {
        if (loadedSuccessfully) {
            runCatching { nativeUnregisterMediaFile(token) }
        }
    }

    /** Opens an authenticated byte-range (or full) HTTP/3 download if loaded, or returns null. */
    fun openDownloadRangeIfLoaded(ip: String, port: Int, pathAndQuery: String, rangeStart: Long = -1L, rangeEnd: Long = -1L, bearerToken: String? = null): LongArray? {
        if (!loadedSuccessfully) return null
        return runCatching {
            nativeOpenDownloadRange(ip, port, pathAndQuery, rangeStart, rangeEnd, bearerToken)
        }.getOrNull()
    }
}
