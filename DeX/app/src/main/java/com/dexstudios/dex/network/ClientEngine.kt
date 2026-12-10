package com.dexstudios.dex.network
import com.dexstudios.dex.core.network.PrepareUploadRequestDto
import com.dexstudios.dex.core.network.PrepareUploadResponseDto
import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.engine.*
import io.ktor.client.engine.cio.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.plugins.onUpload
import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.http.content.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.utils.io.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.security.cert.X509Certificate
import javax.net.ssl.X509TrustManager
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.seconds

class ClientEngine(engine: HttpClientEngine? = null, private val quicClient: QuicClient? = null, private val deviceConfig: DeviceConfig? = null, context: android.content.Context? = null) {
    private val scope = kotlinx.coroutines.CoroutineScope(Dispatchers.Main + Job())
    private var resetJob: Job? = null

    // LocalSend uses self-signed certificates on the LAN. Instead of trusting every
    // cert (which allows MITM), pin each host's cert trust-on-first-use and reject it
    // if it changes. Falls back to trust-all only when no Context is supplied (tests).
    private val pinnedTrustManager = context?.let { PinnedTrustManager(it) }

    @android.annotation.SuppressLint("TrustAllX509TrustManager", "CustomX509TrustManager")
    private val trustManager: X509TrustManager = pinnedTrustManager ?: object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    private val client = HttpClient(
        engine ?: CIO.create {
        https {
            trustManager = this@ClientEngine.trustManager
        }
    },
    ) {
        install(ContentNegotiation) {
            json()
        }
    }

    private val _uploadState = MutableStateFlow(UploadState())
    val uploadState = _uploadState.asStateFlow()

    /** Progress/final state updates from transfer workers (parallel uploads own the math). */
    fun updateUploadState(state: UploadState) {
        _uploadState.value = state
        if (state.isSuccess) {
            resetJob?.cancel()
            resetJob = scope.launch {
                delay(6.seconds)
                resetUploadState()
            }
        }
    }

    /** Negotiated protocol ("h3", "http/1.1", ...) of the last completed QUIC upload. */
    fun lastUploadProtocol(): String = quicClient?.lastUploadProtocol ?: ""

    var activeWorkId: java.util.UUID? = null

    fun resetUploadState() {
        resetJob?.cancel()
        _uploadState.value = UploadState()
    }

    /**
     * Picks the bearer token for a target device. Same-email devices are auto-trusted:
     * the Google account ID (unguessable) wins when both sides share it, then the identity
     * hash (manual email), and finally the PIN-pairing token.
     */
    fun authToken(targetFingerprint: String?, targetIdentityHash: String?, targetGoogleSub: String? = null): String? {
        val mySub = deviceConfig?.googleSub
        if (!mySub.isNullOrEmpty() && targetGoogleSub == mySub) return mySub
        val myIdentity = deviceConfig?.identityHash
        if (!myIdentity.isNullOrEmpty() && targetIdentityHash == myIdentity) return myIdentity
        return targetFingerprint?.let { AuthState.pairedTokens[it] }
    }

    fun finishUpload(successCount: Int, totalFiles: Int) {
        if (successCount > 0) {
            _uploadState.value = _uploadState.value.copy(
                isUploading = false,
                isSuccess = true,
                fileName = "$successCount of $totalFiles files",
            )
            resetJob?.cancel()
            resetJob = scope.launch {
                delay(5.seconds)
                resetUploadState()
            }
        } else {
            _uploadState.value = _uploadState.value.copy(
                isUploading = false,
                error = "Upload failed for all files",
            )
        }
    }

    fun cancelUpload(context: android.content.Context) {
        activeWorkId?.let {
            runCatching { androidx.work.WorkManager.getInstance(context).cancelWorkById(it) }
        }
        activeWorkId = null
        _uploadState.value = _uploadState.value.copy(
            isUploading = false,
            error = "Upload cancelled",
        )
    }

    /** Result of [prepareUpload]: httpStatus is -1 when the transport failed, otherwise the HTTP status. */
    data class PrepareResult(val response: PrepareUploadResponseDto?, val httpStatus: Int)

    suspend fun prepareUpload(ip: String, port: Int, request: PrepareUploadRequestDto, token: String? = null): PrepareResult = withContext(Dispatchers.IO) {
        try {
            pinnedTrustManager?.setExpectedHost(ip)
            val response = client.post(ApiRoutes.httpsUrl(ip, port, ApiRoutes.PREPARE_UPLOAD)) {
                contentType(ContentType.Application.Json)
                if (!token.isNullOrEmpty()) header(HttpHeaders.Authorization, "Bearer $token")
                setBody(request)
            }
            if (response.status.isSuccess()) {
                PrepareResult(response.body<PrepareUploadResponseDto>(), response.status.value)
            } else {
                PrepareResult(null, response.status.value)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isCertificateError(e)) {
                Timber.w(e, "Prepare upload rejected: TLS certificate mismatch for %s", ip)
                PrepareResult(null, com.dexstudios.dex.core.network.quic.NativeQuicBridge.ERR_CERT_PIN_MISMATCH)
            } else {
                Timber.e(e, "Prepare upload failed")
                PrepareResult(null, -1)
            }
        }
    }

    suspend fun uploadFile(
        ip: String,
        port: Int,
        sessionId: String,
        fileId: String,
        fileName: String,
        token: String,
        stream: java.io.InputStream,
        fileSize: Long,
        resumeOffset: Long = 0L,
        onProgress: (Long) -> Unit = {},
    ): UploadOutcome = withContext(Dispatchers.IO) {
        try {
            val remainingLength = (fileSize - resumeOffset).coerceAtLeast(0L)
            if (resumeOffset > 0L) {
                skipFully(stream, resumeOffset)
            }

            pinnedTrustManager?.setExpectedHost(ip)
            val response = client.post(ApiRoutes.httpsUrl(ip, port, ApiRoutes.UPLOAD)) {
                url {
                    parameters.append("sessionId", sessionId)
                    parameters.append("fileId", fileId)
                    parameters.append("token", token)
                    if (resumeOffset > 0L) {
                        parameters.append("offset", resumeOffset.toString())
                    }
                }
                onUpload { bytesSentTotal, _ ->
                    onProgress(resumeOffset + bytesSentTotal)
                }
                setBody(object : OutgoingContent.WriteChannelContent() {
                    override val contentType = ContentType.Application.OctetStream
                    override val contentLength = remainingLength
                    override suspend fun writeTo(channel: ByteWriteChannel) {
                        withContext(Dispatchers.IO) {
                            val buffer = ByteArray(81920)
                            var bytesRead = stream.read(buffer)
                            while (bytesRead != -1) {
                                channel.writeFully(buffer, 0, bytesRead)
                                bytesRead = stream.read(buffer)
                            }
                            stream.close()
                            channel.flush()
                        }
                    }
                })
            }
            UploadOutcome(response.status.isSuccess(), response.status.value)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isCertificateError(e)) {
                Timber.w(e, "File upload rejected: TLS certificate mismatch for %s", ip)
                UploadOutcome(false, com.dexstudios.dex.core.network.quic.NativeQuicBridge.ERR_CERT_PIN_MISMATCH)
            } else {
                Timber.e(e, "File upload failed")
                UploadOutcome(false, -1)
            }
        }
    }

    private fun isCertificateError(t: Throwable): Boolean {
        var cur: Throwable? = t
        while (cur != null) {
            if (cur is java.security.cert.CertificateException || cur is javax.net.ssl.SSLPeerUnverifiedException) {
                return true
            }
            cur = cur.cause
        }
        return false
    }

    fun quicAvailable(): Boolean = quicClient?.available() == true

    /**
     * HTTP/3 (QUIC) upload via the unified Rust `dex_quic` engine, with the same contract
     * and progress semantics as [uploadFile]. `httpStatus` of -1 means transport failure,
     * and -2 means TLS certificate pin mismatch (terminal security error, never fall back).
     */
    suspend fun uploadFileQuic(
        ip: String,
        port: Int,
        sessionId: String,
        fileId: String,
        fileName: String,
        token: String,
        stream: java.io.InputStream,
        fileSize: Long,
        onProgress: (Long) -> Unit = {},
    ): UploadOutcome {
        val qc = quicClient ?: return UploadOutcome(false, -1)
        return kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            val request = qc.uploadFile(
                ip, port, sessionId, fileId, fileName, token, stream, fileSize,
                onProgress = { bytes -> onProgress(bytes) },
                onResult = { ok, status ->
                    if (!cont.isCancelled) cont.resume(UploadOutcome(ok, status))
                },
            )
            if (request == null) {
                if (!cont.isCancelled) cont.resume(UploadOutcome(false, -1))
            } else {
                cont.invokeOnCancellation {
                    runCatching { request.cancel() }
                }
            }
        }
    }

    /**
     * HTTP/3 (QUIC) download from the PC via the unified Rust `dex_quic` engine. Streams
     * GET /download/{fileId} into [output] and reports received bytes. Returns a
     * [DownloadOutcome]; `httpStatus` of -1 means transport failure, -2 means TLS
     * certificate pin mismatch (terminal security error). `protocol` is `"h3"` when known.
     */
    suspend fun downloadFileQuic(ip: String, port: Int, fileId: String, token: String?, output: java.nio.channels.WritableByteChannel, onProgress: (Long) -> Unit = {}): DownloadOutcome {
        val qc = quicClient ?: return DownloadOutcome(false, -1)
        return kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            val request = qc.downloadFile(
                ip,
                port,
                fileId,
                token,
                output,
                onProgress = { bytes -> onProgress(bytes) },
                onResult = { ok, status, protocol ->
                    if (!cont.isCancelled) cont.resume(DownloadOutcome(ok, status, protocol))
                },
            )
            if (request == null) {
                if (!cont.isCancelled) cont.resume(DownloadOutcome(false, -1, ""))
            } else {
                cont.invokeOnCancellation {
                    runCatching { request.cancel() }
                }
            }
        }
    }

    suspend fun sendClipboard(ip: String, port: Int, text: String, targetFingerprint: String? = null, targetIdentityHash: String? = null, targetGoogleSub: String? = null): Boolean =
        withContext(Dispatchers.IO) {
        try {
            val token = authToken(targetFingerprint, targetIdentityHash, targetGoogleSub)
            pinnedTrustManager?.setExpectedHost(ip)
            val response = client.post(ApiRoutes.httpsUrl(ip, port, ApiRoutes.CLIPBOARD)) {
                contentType(ContentType.Text.Plain)
                if (!token.isNullOrEmpty()) header(HttpHeaders.Authorization, "Bearer $token")
                setBody(text)
            }
            response.status.isSuccess()
        } catch (e: Exception) {
            Timber.e(e, "Send clipboard failed")
            false
        }
    }

    suspend fun uploadPhotoThumbBatch(ip: String, port: Int, path: String, payload: ByteArray, token: String? = null): Boolean =
        withContext(Dispatchers.IO) {
            try {
                if (!path.startsWith("/api/dex/photos/")) return@withContext false
                pinnedTrustManager?.setExpectedHost(ip)
                val response = client.post(ApiRoutes.httpsUrl(ip, port, path)) {
                    contentType(ContentType.parse(com.dexstudios.dex.core.network.services.PhotoThumbBatchCodec.CONTENT_TYPE))
                    if (!token.isNullOrEmpty()) header(HttpHeaders.Authorization, "Bearer $token")
                    setBody(payload)
                }
                response.status.isSuccess()
            } catch (e: Exception) {
                Timber.w(e, "Upload photo thumb batch failed for %s", path)
                false
            }
        }

    companion object {
        /**
         * Safely advances [stream] by exactly [bytesToSkip] bytes. Falls back to reading into
         * a scratch buffer when [java.io.InputStream.skip] returns 0 or negative (common on
         * Android ContentResolver, network, or buffered streams). Throws [java.io.EOFException]
         * if EOF is reached prematurely, preventing truncated streams from resuming corrupt data.
         */
        fun skipFully(stream: java.io.InputStream, bytesToSkip: Long) {
            var remaining = bytesToSkip
            val buf = ByteArray(8192)
            while (remaining > 0L) {
                val skipped = stream.skip(remaining)
                if (skipped > 0L) {
                    remaining -= skipped
                } else {
                    val toRead = minOf(remaining, buf.size.toLong()).toInt()
                    val read = stream.read(buf, 0, toRead)
                    if (read == -1) {
                        throw java.io.EOFException("Premature end of stream while skipping $bytesToSkip bytes (reached EOF after ${bytesToSkip - remaining} bytes)")
                    }
                    remaining -= read
                }
            }
        }
    }
}

data class UploadState(
    val fileName: String = "",
    val currentFileIndex: Int = 1,
    val totalFiles: Int = 1,
    val progress: Float = 0f,
    val aggregateProgress: Float = 0f,
    val isUploading: Boolean = false,
    val isSuccess: Boolean = false,
    val error: String? = null,
    val protocol: String = "",
    val speedBps: Long = 0L,
    val etaSeconds: Long? = null,
    val targetFingerprint: String? = null,
    val peerName: String? = null,
    val peerPicture: String? = null,
)

data class DownloadOutcome(val ok: Boolean, val httpStatus: Int = 0, val protocol: String = "")

data class UploadOutcome(val ok: Boolean, val httpStatus: Int = 0)
