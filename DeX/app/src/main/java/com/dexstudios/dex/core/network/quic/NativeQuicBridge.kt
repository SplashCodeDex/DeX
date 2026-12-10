package com.dexstudios.dex.core.network.quic

import timber.log.Timber

/**
 * Android JNI bridge into the unified Rust `dex_quic` (`quinn` + `h3` + `rustls`)
 * HTTP/3 QUIC native client library (`libdex_quic.so`).
 *
 * Uses the exact same class name and JNI method ABI as Desktop's `NativeQuicBridge`
 * so a single Rust crate serves both platforms with zero duplicate JNI symbols.
 *
 * Degrades gracefully when `libdex_quic.so` is absent (for example in JVM unit tests
 * or local debug builds without NDK cross-compilation): [isAvailable] returns `false`
 * and callers fall back to the HTTPS/TCP transport without crashing.
 */
object NativeQuicBridge {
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

    private fun loadNativeLibrary(): Boolean = try {
        System.loadLibrary("dex_quic")
        val ok = nativePing()
        loadedSuccessfully = ok
        if (ok) {
            Timber.i("Native dex_quic HTTP/3 engine loaded successfully")
        }
        ok
    } catch (t: UnsatisfiedLinkError) {
        Timber.i("Native dex_quic library not bundled (%s); falling back to HTTPS/TCP", t.message)
        false
    } catch (t: Throwable) {
        Timber.w(t, "Failed to initialize native dex_quic library; falling back to HTTPS/TCP")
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
    external fun nativeOpenDownloadRange(
        ip: String,
        port: Int,
        pathAndQuery: String,
        rangeStart: Long,
        rangeEnd: Long,
        bearerToken: String?,
    ): LongArray

    @JvmStatic
    external fun nativeReadDownloadChunk(handle: Long, outBuf: ByteArray): Int

    @JvmStatic
    external fun nativeCloseDownload(handle: Long)

    @JvmStatic
    external fun nativeCancelTransfer(handle: Long)
}
