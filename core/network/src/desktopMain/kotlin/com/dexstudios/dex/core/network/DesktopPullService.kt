package com.dexstudios.dex.core.network

import co.touchlab.kermit.Logger
import com.dexstudios.dex.core.domain.transfer.TransferUseCase
import com.dexstudios.dex.core.network.server.ReceiveStorage
import io.ktor.client.*
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.utils.io.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume

/**
 * PC-side pull receiver: downloads a batch of hosted files from another device that pushed
 * us a `prepare-upload` prompt over the control channel. This is the desktop counterpart of
 * the phone's [BatchDownloadWorker] and completes the relay/pull transfer model between two
 * PCs across networks.
 *
 * Files stream to `<name>.part` first, then rename atomically; per-file transport fallback
 * goes HTTP/3 (QUIC) -> HTTPS -> plain-HTTP pull port; received byte counts are verified
 * against the manifest so truncated streams never land as complete files.
 */
class DesktopPullService(
    private val httpClient: HttpClient,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val sessionTtlMillis: Long = 6_000L,
    private val quicClient: IQuicClient? = null,
) {

    companion object {
        private const val MAX_CONCURRENT_DOWNLOADS = 3
        private const val COPY_BUFFER = 256 * 1024
    }

    fun downloadBatch(senderIp: String, httpsPort: Int, tcpFallbackPort: Int, files: List<PullFileDto>, fingerprint: String, sourceAlias: String, quicPort: Int = 0): Job {
        if (files.isEmpty()) return Job().apply { complete() }
        return scope.launch { pullSession(senderIp, httpsPort, tcpFallbackPort, quicPort, files, sourceAlias) }
    }

    private suspend fun pullSession(senderIp: String, httpsPort: Int, tcpFallbackPort: Int, quicPort: Int, files: List<PullFileDto>, sourceAlias: String) {
        val sessionId = UUID.randomUUID().toString()
        val alias = sourceAlias.ifBlank { "Device" }
        val monitor = TransferStateMonitor

        val totalBytes = files.sumOf { it.size }
        val downloadsFolder = ReceiveStorage.downloadsDir()
        if (downloadsFolder.freeSpace < totalBytes) {
            Logger.i("[DesktopPull] Insufficient disk space for ${files.size} file(s) from $alias")
            return
        }

        monitor.updateIncomingProgress(sessionId, alias, files.size, 0)
        val doneCount = AtomicInteger(0)
        val semaphore = Semaphore(MAX_CONCURRENT_DOWNLOADS)

        try {
            coroutineScope {
                files.map { file ->
                    async(Dispatchers.IO) {
                        semaphore.acquire()
                        try {
                            val dest = uniqueDest(downloadsFolder, file.fileName, file.relativePath)
                            val committed = pullOne(senderIp, httpsPort, tcpFallbackPort, quicPort, file, dest, sessionId)
                            if (committed != null) {
                                TransferHistoryRecorder.recordCompleted(
                                    name = committed.name,
                                    size = committed.length(),
                                    direction = TransferUseCase.DIRECTION_RECEIVED,
                                    uri = committed.absolutePath,
                                    peerDevice = alias,
                                )
                            } else {
                                TransferHistoryRecorder.recordFailed(
                                    name = file.fileName,
                                    size = file.size,
                                    direction = TransferUseCase.DIRECTION_RECEIVED,
                                    peerDevice = alias,
                                )
                            }
                            val count = doneCount.incrementAndGet()
                            monitor.updateIncomingProgress(sessionId, alias, files.size, count, count == files.size)
                        } finally {
                            semaphore.release()
                        }
                    }
                }.awaitAll()
            }
        } catch (e: Exception) {
            Logger.i("[DesktopPull] Session failed: ${e.message}")
        } finally {
            if (sessionTtlMillis > 0) {
                scope.launch {
                    kotlinx.coroutines.delay(sessionTtlMillis)
                    monitor.removeSession(sessionId)
                }
            } else {
                monitor.removeSession(sessionId)
            }
        }
    }

    /** Streams one file over QUIC when available, falling back to HTTPS -> plain-HTTP pull port; verifies length and commits safely. */
    private suspend fun pullOne(senderIp: String, httpsPort: Int, tcpFallbackPort: Int, quicPort: Int, file: PullFileDto, dest: File, sessionId: String): File? {
        dest.parentFile?.mkdirs()
        val safeFileId = ReceiveStorage.sanitizeFileName(file.fileId)
        val part = File(dest.parentFile ?: ReceiveStorage.downloadsDir(), "${dest.name}.part.$sessionId.$safeFileId")
        val encodedFileId = java.net.URLEncoder.encode(file.fileId, "UTF-8")
        val tokenPart = file.token?.let { "?token=${java.net.URLEncoder.encode(it, "UTF-8")}" } ?: ""
        val attempts = buildList {
            if (httpsPort > 0) add("https://$senderIp:$httpsPort/download/$encodedFileId$tokenPart")
            if (tcpFallbackPort > 0) add("http://$senderIp:$tcpFallbackPort/download/$encodedFileId$tokenPart")
        }

        try {
            if (quicPort > 0 && quicClient?.available() == true) {
                val quicResult = runCatching { streamViaQuic(senderIp, quicPort, file, part) }.getOrElse { QuicPullResult.TRANSPORT_FAILURE }
                if (quicResult == QuicPullResult.SUCCESS) {
                    val committed = ReceiveStorage.safeCommit(part, dest)
                    if (committed != null) return committed
                }
                runCatching { part.delete() }
                if (quicResult == QuicPullResult.SECURITY_ABORT) {
                    Logger.w("DesktopPullService: aborting pull of ${file.fileName} due to TLS certificate pin mismatch (no plain-HTTP downgrade)")
                    return null
                }
            }

            for ((index, url) in attempts.withIndex()) {
                val lastAttempt = index == attempts.lastIndex
                val ok = runCatching { streamToFile(url, part, file.size, expectComplete = lastAttempt) }
                    .getOrElse { false }
                if (ok) {
                    val committed = ReceiveStorage.safeCommit(part, dest)
                    if (committed != null) return committed
                }
                // Discard failed partial write before retrying
                runCatching { part.delete() }
            }
            return null
        } finally {
            // Guarantee no leaked .part staging files on error or cancellation
            runCatching { if (part.exists()) part.delete() }
        }
    }

    private enum class QuicPullResult {
        SUCCESS,
        TRANSPORT_FAILURE,
        SECURITY_ABORT,
    }

    private suspend fun streamViaQuic(senderIp: String, quicPort: Int, file: PullFileDto, part: File): QuicPullResult = withContext(Dispatchers.IO) {
        val qc = quicClient ?: return@withContext QuicPullResult.TRANSPORT_FAILURE
        part.parentFile?.mkdirs()
        val received = AtomicLong(0L)
        val outcome = FileOutputStream(part).use { fos ->
            val channel = fos.channel
            val res = suspendCancellableCoroutine { cont ->
                val handle = qc.downloadFile(
                    ip = senderIp,
                    port = quicPort,
                    fileId = file.fileId,
                    token = file.token,
                    output = channel,
                    onProgress = { bytes -> received.set(bytes) },
                    onResult = { success, status, protocol ->
                        if (!cont.isCancelled) cont.resume(DownloadOutcome(success, status, protocol))
                    },
                )
                if (handle == null) {
                    if (!cont.isCancelled) cont.resume(DownloadOutcome(false, -1, ""))
                } else {
                    cont.invokeOnCancellation {
                        runCatching { handle.javaClass.getMethod("cancel").invoke(handle) }
                    }
                }
            }
            channel.force(false)
            res
        }
        if (outcome.httpStatus == com.dexstudios.dex.core.network.quic.NativeQuicBridge.ERR_CERT_PIN_MISMATCH) {
            return@withContext QuicPullResult.SECURITY_ABORT
        }
        if (!outcome.ok) return@withContext QuicPullResult.TRANSPORT_FAILURE
        val bytesOnDisk = part.length()
        if (file.size > 0 && bytesOnDisk != file.size) return@withContext QuicPullResult.TRANSPORT_FAILURE
        QuicPullResult.SUCCESS
    }

    private suspend fun streamToFile(url: String, part: File, expectedSize: Long, expectComplete: Boolean): Boolean = withContext(Dispatchers.IO) {
        try {
            val response = httpClient.get(url) {
                // Connect + inactivity guards only — a WHOLE-request timeout would abort
                // legitimate multi-GB streams mid-flight.
                timeout {
                    connectTimeoutMillis = 10_000
                    socketTimeoutMillis = 30_000
                    requestTimeoutMillis = null
                }
            }
            if (!response.status.isSuccess()) return@withContext false
            val declaredLength = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()

            part.parentFile?.mkdirs()
            part.outputStream().buffered(64 * 1024).use { output ->
                val channel = response.bodyAsChannel()
                val buffer = ByteArray(COPY_BUFFER)
                var received = 0L
                while (!channel.isClosedForRead) {
                    ensureActive()
                    val n = channel.readAvailable(buffer, 0, buffer.size)
                    if (n == -1) break
                    if (n > 0) {
                        output.write(buffer, 0, n)
                        received += n
                    }
                }
                output.flush()

                // Integrity: trust Content-Length when present, otherwise the manifest size.
                val authoritative = declaredLength ?: expectedSize
                if (authoritative > 0 && received != authoritative) return@withContext false
                if (authoritative <= 0 && !expectComplete && received == 0L) return@withContext false
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun uniqueDest(downloadsFolder: File, fileName: String, relativePath: String?): File = ReceiveStorage.uniqueDest(downloadsFolder, fileName, relativePath)
}
