package com.dexstudios.dex.network

import android.content.Context
import com.dexstudios.dex.core.network.quic.NativeQuicBridge
import timber.log.Timber
import java.io.Closeable
import java.io.InputStream
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.channels.WritableByteChannel
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * HTTP/3 (QUIC) client for the DeX PC, backed by the unified Rust `dex_quic`
 * (`quinn` + `h3` + `rustls`) native library.
 *
 * Uses the exact same cryptographic SHA-256 leaf-certificate TOFU pin store
 * ([PinnedTrustManager]) as OkHttp HTTPS/WebSocket, so DeX PC's self-signed
 * certificate works over real UDP HTTP/3 (`48423`) with zero CA mismatch and full
 * MITM protection.
 *
 * Result error codes reported via `onResult`:
 * - `200..299`: HTTP/3 success
 * - `> 0`: server HTTP status error (e.g. `403`, `404`, `500`)
 * - [NativeQuicBridge.ERR_TRANSPORT] (`-1`): transient transport failure (caller may fall back)
 * - [NativeQuicBridge.ERR_CERT_PIN_MISMATCH] (`-2`): TLS pin mismatch — terminal security error
 *   (callers MUST NEVER downgrade to HTTPS or plain HTTP)
 */
class QuicClient(private val context: Context) : Closeable {

    companion object {
        private const val CHUNK_SIZE = 256 * 1024
        private const val H3_PROTOCOL = "h3"
    }

    private val executor: ExecutorService = Executors.newCachedThreadPool { r ->
        Thread(r, "dex-quic-io").apply { isDaemon = true }
    }

    private val pinnedTrustManager: PinnedTrustManager by lazy { PinnedTrustManager(context) }

    // Negotiated protocol ("h3") of the last completed upload
    @Volatile
    var lastUploadProtocol: String = ""

    init {
        executor.execute {
            runCatching { NativeQuicBridge.isAvailable() }
        }
    }

    fun available(): Boolean = NativeQuicBridge.isAvailable()

    override fun close() {
        executor.shutdown()
        try {
            if (!executor.awaitTermination(2, TimeUnit.SECONDS)) {
                executor.shutdownNow()
            }
        } catch (_: InterruptedException) {
            executor.shutdownNow()
            Thread.currentThread().interrupt()
        }
    }

    /**
     * Cancelable handle for an active native HTTP/3 transfer.
     */
    class CancelableTransferHandle {
        private val cancelled = AtomicBoolean(false)
        private val nativeHandle = AtomicLong(0L)

        internal fun bind(handle: Long) {
            nativeHandle.set(handle)
            if (cancelled.get() && handle > 0L) {
                NativeQuicBridge.nativeCancelTransfer(handle)
            }
        }

        internal fun isCancelled(): Boolean = cancelled.get()

        fun cancel() {
            if (cancelled.compareAndSet(false, true)) {
                val h = nativeHandle.getAndSet(0L)
                if (h > 0L) {
                    NativeQuicBridge.nativeCancelTransfer(h)
                }
            }
        }
    }

    /**
     * Uploads a file to the PC over direct UDP HTTP/3 (QUIC). Streams [stream] to
     * `/api/localsend/v2/upload` and reports cumulative sent bytes.
     *
     * [port] MUST be the peer's UDP QUIC port (`48423`), NOT the HTTPS TCP port (`48424`).
     * Returns a [CancelableTransferHandle] so callers can cancel mid-flight, or `null` when
     * `libdex_quic.so` is unavailable.
     */
    fun uploadFile(
        ip: String,
        port: Int,
        sessionId: String,
        fileId: String,
        fileName: String,
        token: String,
        stream: InputStream,
        fileSize: Long,
        onProgress: (bytesSent: Long) -> Unit = {},
        onResult: (Boolean, Int) -> Unit,
    ): CancelableTransferHandle? {
        if (!available() || port <= 0) return null
        val pathAndQuery = "${ApiRoutes.UPLOAD}?sessionId=${enc(sessionId)}&fileId=${enc(fileId)}&token=${enc(token)}"
        val transferHandle = CancelableTransferHandle()

        executor.execute {
            var nativeId = 0L
            try {
                if (transferHandle.isCancelled()) {
                    onResult(false, NativeQuicBridge.ERR_TRANSPORT)
                    return@execute
                }

                val hadStoredPin = syncStoredPinToNative(ip)
                nativeId = NativeQuicBridge.nativeOpenUpload(ip, port, pathAndQuery, fileSize)
                if (nativeId == NativeQuicBridge.ERR_CERT_PIN_MISMATCH.toLong()) {
                    Timber.w("QUIC upload to %s:%d rejected: TLS certificate pin mismatch (%s)", ip, port, NativeQuicBridge.nativeGetLastError())
                    onResult(false, NativeQuicBridge.ERR_CERT_PIN_MISMATCH)
                    return@execute
                }
                if (nativeId <= 0L) {
                    Timber.w("QUIC upload open failed for %s:%d (%s)", ip, port, NativeQuicBridge.nativeGetLastError())
                    onResult(false, NativeQuicBridge.ERR_TRANSPORT)
                    return@execute
                }
                transferHandle.bind(nativeId)

                if (!hadStoredPin && !persistTofuPinFromNative(ip)) {
                    NativeQuicBridge.nativeCancelTransfer(nativeId)
                    nativeId = 0L
                    onResult(false, NativeQuicBridge.ERR_CERT_PIN_MISMATCH)
                    return@execute
                }

                val buffer = ByteArray(CHUNK_SIZE)
                var sent = 0L
                while (true) {
                    if (transferHandle.isCancelled()) {
                        NativeQuicBridge.nativeCancelTransfer(nativeId)
                        nativeId = 0L
                        onResult(false, NativeQuicBridge.ERR_TRANSPORT)
                        return@execute
                    }
                    val n = stream.read(buffer)
                    if (n == -1) break
                    if (n > 0) {
                        val ok = NativeQuicBridge.nativeWriteUploadChunk(nativeId, buffer, n)
                        if (!ok) {
                            Timber.w("QUIC upload write failed for %s (%s)", fileName, NativeQuicBridge.nativeGetLastError())
                            NativeQuicBridge.nativeCancelTransfer(nativeId)
                            nativeId = 0L
                            onResult(false, NativeQuicBridge.ERR_TRANSPORT)
                            return@execute
                        }
                        sent += n
                        onProgress(sent)
                    }
                }

                val status = NativeQuicBridge.nativeFinishUpload(nativeId)
                nativeId = 0L
                if (status > 0) {
                    lastUploadProtocol = H3_PROTOCOL
                }
                val ok = status in 200..299
                if (!ok) {
                    Timber.w("QUIC upload failed with status %d (%s)", status, NativeQuicBridge.nativeGetLastError())
                }
                onResult(ok, status)
            } catch (e: Exception) {
                if (nativeId > 0L) {
                    NativeQuicBridge.nativeCancelTransfer(nativeId)
                }
                Timber.e(e, "QUIC upload exception for %s", fileName)
                onResult(false, NativeQuicBridge.ERR_TRANSPORT)
            }
        }
        return transferHandle
    }

    /**
     * Downloads a hosted file from the PC over direct UDP HTTP/3 (QUIC). Streams
     * `GET /download/{fileId}` into [output] and reports cumulative received bytes.
     *
     * [port] MUST be the peer's UDP QUIC port (`48423`), NOT the HTTPS TCP port (`48424`).
     * Returns a [CancelableTransferHandle] so callers can cancel mid-flight, or `null` when
     * `libdex_quic.so` is unavailable.
     */
    fun downloadFile(
        ip: String,
        port: Int,
        fileId: String,
        token: String?,
        output: WritableByteChannel,
        onProgress: (bytesReceived: Long) -> Unit = {},
        onResult: (Boolean, Int, String) -> Unit,
    ): CancelableTransferHandle? {
        if (!available() || port <= 0) return null
        val query = if (!token.isNullOrEmpty()) "?token=${enc(token)}" else ""
        val pathAndQuery = "${ApiRoutes.DOWNLOAD}/${enc(fileId)}$query"
        val transferHandle = CancelableTransferHandle()

        executor.execute {
            var nativeId = 0L
            try {
                if (transferHandle.isCancelled()) {
                    onResult(false, NativeQuicBridge.ERR_TRANSPORT, "")
                    return@execute
                }

                val hadStoredPin = syncStoredPinToNative(ip)
                val openResult = NativeQuicBridge.nativeOpenDownload(ip, port, pathAndQuery)
                if (openResult.size < 2) {
                    onResult(false, NativeQuicBridge.ERR_TRANSPORT, "")
                    return@execute
                }
                nativeId = openResult[0]
                val status = openResult[1].toInt()
                if (status == NativeQuicBridge.ERR_CERT_PIN_MISMATCH) {
                    Timber.w("QUIC download from %s:%d rejected: TLS certificate pin mismatch (%s)", ip, port, NativeQuicBridge.nativeGetLastError())
                    onResult(false, NativeQuicBridge.ERR_CERT_PIN_MISMATCH, "")
                    return@execute
                }
                if (nativeId <= 0L || status !in 200..299) {
                    if (status <= 0) {
                        Timber.w("QUIC download open failed for %s:%d (%s)", ip, port, NativeQuicBridge.nativeGetLastError())
                    }
                    onResult(false, status, if (status > 0) H3_PROTOCOL else "")
                    return@execute
                }
                transferHandle.bind(nativeId)

                if (!hadStoredPin && !persistTofuPinFromNative(ip)) {
                    NativeQuicBridge.nativeCancelTransfer(nativeId)
                    nativeId = 0L
                    onResult(false, NativeQuicBridge.ERR_CERT_PIN_MISMATCH, "")
                    return@execute
                }

                val buffer = ByteArray(CHUNK_SIZE)
                var received = 0L
                while (true) {
                    if (transferHandle.isCancelled()) {
                        NativeQuicBridge.nativeCancelTransfer(nativeId)
                        nativeId = 0L
                        onResult(false, NativeQuicBridge.ERR_TRANSPORT, "")
                        return@execute
                    }
                    val n = NativeQuicBridge.nativeReadDownloadChunk(nativeId, buffer)
                    if (n < 0) {
                        NativeQuicBridge.nativeCloseDownload(nativeId)
                        nativeId = 0L
                        Timber.w("QUIC download read failed for %s (%s)", fileId, NativeQuicBridge.nativeGetLastError())
                        onResult(false, NativeQuicBridge.ERR_TRANSPORT, "")
                        return@execute
                    }
                    if (n == 0) break

                    val bb = ByteBuffer.wrap(buffer, 0, n)
                    while (bb.hasRemaining()) {
                        output.write(bb)
                    }
                    received += n
                    onProgress(received)
                }

                NativeQuicBridge.nativeCloseDownload(nativeId)
                nativeId = 0L
                onResult(true, status, H3_PROTOCOL)
            } catch (e: Exception) {
                if (nativeId > 0L) {
                    NativeQuicBridge.nativeCancelTransfer(nativeId)
                }
                Timber.e(e, "QUIC download exception for %s", fileId)
                onResult(false, NativeQuicBridge.ERR_TRANSPORT, "")
            }
        }
        return transferHandle
    }

    /**
     * Pushes any stored SHA-256 leaf-cert pin for [ip] into the native Rust pin registry.
     * Returns `true` if a pin was already present in [PinnedTrustManager].
     */
    private fun syncStoredPinToNative(ip: String): Boolean {
        val storedPin = pinnedTrustManager.getPin(ip) ?: return false
        NativeQuicBridge.nativeSetHostPin(ip, storedPin)
        return true
    }

    /**
     * Persists a newly observed TOFU pin from the Rust handshake into [PinnedTrustManager].
     * Returns `false` if a conflicting pin raced into SharedPreferences simultaneously.
     */
    private fun persistTofuPinFromNative(ip: String): Boolean {
        val observed = NativeQuicBridge.nativeGetHostPin(ip) ?: return true
        val saved = pinnedTrustManager.savePinIfAbsent(ip, observed)
        if (!saved) {
            // Re-sync the authoritative stored pin into Rust so the rogue pooled connection is evicted.
            pinnedTrustManager.getPin(ip)?.let { NativeQuicBridge.nativeSetHostPin(ip, it) }
        }
        return saved
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
}
