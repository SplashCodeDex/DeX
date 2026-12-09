package com.dexstudios.dex.core.network.quic

import com.dexstudios.dex.core.network.IQuicClient
import java.io.InputStream
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.channels.WritableByteChannel
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Desktop HTTP/3 (QUIC) client implementing [IQuicClient] via the Rust `dex_quic`
 * (`quinn` + `h3` + `rustls`) native library.
 *
 * Shares the exact wire routes (`/api/localsend/v2/upload` and `/download/{fileId}`),
 * SHA-256 certificate pinning semantics, progress callbacks, and cancellation contract
 * with Android's Rust `QuicClient`.
 */
class RustQuicClient(private val pinStore: DesktopCertPinStore = DesktopCertPinStore()) : IQuicClient {

    companion object {
        private const val CHUNK_SIZE = 256 * 1024
        private const val H3_PROTOCOL = "h3"
    }

    private val executor: ExecutorService = Executors.newCachedThreadPool { r ->
        Thread(r, "dex-quic-io").apply { isDaemon = true }
    }

    @Volatile
    override var lastUploadProtocol: String = ""
        private set

    override fun available(): Boolean = NativeQuicBridge.isAvailable()

    /**
     * Transfer handle returned to [com.dexstudios.dex.core.network.ClientEngine].
     * Public [cancel] method satisfies `ClientEngine`'s reflective cancellation contract.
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

    override fun uploadFile(
        ip: String,
        port: Int,
        sessionId: String,
        fileId: String,
        fileName: String,
        token: String,
        stream: InputStream,
        fileSize: Long,
        onProgress: (Long) -> Unit,
        onResult: (Boolean, Int) -> Unit,
    ): Any? {
        if (!available()) return null
        val pathAndQuery = "/api/localsend/v2/upload" +
            "?sessionId=${enc(sessionId)}&fileId=${enc(fileId)}&token=${enc(token)}"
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
                    onResult(false, NativeQuicBridge.ERR_CERT_PIN_MISMATCH)
                    return@execute
                }
                if (nativeId <= 0L) {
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
                        onResult(false, -1)
                        return@execute
                    }
                    val n = stream.read(buffer)
                    if (n == -1) break
                    if (n > 0) {
                        val ok = NativeQuicBridge.nativeWriteUploadChunk(nativeId, buffer, n)
                        if (!ok) {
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
                onResult(status in 200..299, status)
            } catch (_: Exception) {
                if (nativeId > 0L) {
                    NativeQuicBridge.nativeCancelTransfer(nativeId)
                }
                onResult(false, -1)
            }
        }
        return transferHandle
    }

    override fun downloadFile(ip: String, port: Int, fileId: String, token: String?, output: WritableByteChannel, onProgress: (Long) -> Unit, onResult: (Boolean, Int, String) -> Unit): Any? {
        if (!available()) return null
        val query = if (!token.isNullOrEmpty()) "?token=${enc(token)}" else ""
        val pathAndQuery = "/download/${enc(fileId)}$query"
        val transferHandle = CancelableTransferHandle()

        executor.execute {
            var nativeId = 0L
            try {
                if (transferHandle.isCancelled()) {
                    onResult(false, -1, "")
                    return@execute
                }
                val hadStoredPin = syncStoredPinToNative(ip)
                val openResult = NativeQuicBridge.nativeOpenDownload(ip, port, pathAndQuery)
                if (openResult.size < 2) {
                    onResult(false, -1, "")
                    return@execute
                }
                nativeId = openResult[0]
                val status = openResult[1].toInt()
                if (status == NativeQuicBridge.ERR_CERT_PIN_MISMATCH) {
                    onResult(false, NativeQuicBridge.ERR_CERT_PIN_MISMATCH, "")
                    return@execute
                }
                if (nativeId <= 0L || status !in 200..299) {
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
                        onResult(false, -1, "")
                        return@execute
                    }
                    val n = NativeQuicBridge.nativeReadDownloadChunk(nativeId, buffer)
                    if (n < 0) {
                        NativeQuicBridge.nativeCloseDownload(nativeId)
                        onResult(false, -1, "")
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
            } catch (_: Exception) {
                if (nativeId > 0L) {
                    NativeQuicBridge.nativeCancelTransfer(nativeId)
                }
                onResult(false, -1, "")
            }
        }
        return transferHandle
    }

    private fun syncStoredPinToNative(ip: String): Boolean {
        val storedPin = pinStore.getPin(ip) ?: return false
        NativeQuicBridge.nativeSetHostPin(ip, storedPin)
        return true
    }

    private fun persistTofuPinFromNative(ip: String): Boolean {
        val observed = NativeQuicBridge.nativeGetHostPin(ip) ?: return true
        val saved = pinStore.savePinIfAbsent(ip, observed)
        if (!saved) {
            pinStore.getPin(ip)?.let { NativeQuicBridge.nativeSetHostPin(ip, it) }
        }
        return saved
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
}
