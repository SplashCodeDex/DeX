package com.dexstudios.dex.network
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.dexstudios.dex.R
import com.dexstudios.dex.core.network.DeXPorts
import com.dexstudios.dex.core.network.FileDto
import com.dexstudios.dex.core.network.PrepareUploadRequestDto
import com.dexstudios.dex.core.network.RegisterDto
import com.dexstudios.dex.core.network.TransferSpeedCalculator
import com.dexstudios.dex.core.network.quic.NativeQuicBridge
import com.dexstudios.dex.core.protocol.ProtocolEnvelope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import timber.log.Timber
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Uploads one transfer session (all shared files) to the PC. Files are sent concurrently
 * over HTTP/3 (QUIC) via the unified Rust `dex_quic` engine — QUIC multiplexes them on
 * one pooled connection — with the HTTPS HTTP/1.1 path as fallback on transient transport
 * failures (`-1`). TLS certificate pin mismatches (`-2`) are terminal security errors and
 * never fall back.
 *
 * Aggregate progress is computed from a shared byte counter. The work retries with
 * exponential backoff (capped) when the WHOLE session failed at transport level, so a
 * retried session never leaves duplicate files on the PC.
 */
class UploadWorker(appContext: Context, workerParams: WorkerParameters) :
    CoroutineWorker(appContext, workerParams),
    KoinComponent {

    private val client by inject<ClientEngine>()

    private val notificationId = 1001
    private val channelId = NotificationHelper.CHANNEL_UPLOAD

    // Cap of concurrent QUIC streams per session
    private val maxConcurrentUploads = NetConfig.MAX_CONCURRENT_TRANSFERS

    // Transient transport failures are retried with exponential backoff, capped attempts
    private val maxRetryAttempts = NetConfig.MAX_RETRY_ATTEMPTS

    private val lastUiUpdate = AtomicLong(0L)

    @Volatile
    private var lastForegroundPercent: Int = -1

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val ip = inputData.getString(TransferWorkKeys.IP) ?: return@withContext Result.failure()
        val port = inputData.getInt(TransferWorkKeys.PORT, -1)
        if (port == -1) return@withContext Result.failure()
        val quicPort = inputData.getInt(TransferWorkKeys.QUIC_PORT, DeXPorts.QUIC)
        val urisJson = try {
            UploadManifestStore.readInput(applicationContext, inputData, id)
        } catch (e: Exception) {
            Timber.e(e, "Cannot read upload manifest")
            return@withContext Result.failure()
        } ?: return@withContext Result.failure()

        val deviceConfig by inject<DeviceConfig>()

        val uriStrings = try {
            ProtocolEnvelope.json.decodeFromString<List<String>>(urisJson)
        } catch (e: Exception) {
            Timber.e(e, "Operation failed")
            return@withContext Result.failure()
        }
        val uris = uriStrings.map { it.toUri() }

        // Folder bundles: a picked tree is enumerated into (uri, relativePath) pairs
        val folderTreeUri = inputData.getString(TransferWorkKeys.FOLDER_TREE_URI)?.toUri()
        var relativePaths: Map<String, String> = emptyMap()

        // Initial foreground notification
        setForeground(
            TransferProgressNotifier.createForegroundInfo(
                context = applicationContext,
                workId = id,
                title = "Sending Files",
                text = applicationContext.getString(R.string.upload_worker_preparing),
                progress = 0,
                notificationId = notificationId,
                channelId = channelId,
            ),
        )

        val fileData: Map<String, Triple<Uri, String, Long>> = if (folderTreeUri != null) {
            val treeFiles = SafStorage.listTreeFiles(applicationContext, folderTreeUri)
            if (treeFiles.isEmpty()) {
                client.updateUploadState(UploadState(fileName = "Folder", error = "The folder is empty", isUploading = false))
                return@withContext Result.failure()
            }
            relativePaths = treeFiles.associate { (_, relPath, _) -> UUID.randomUUID().toString() to relPath }
            treeFiles.mapIndexed { index, (uri, relPath, size) ->
                relativePaths.keys.elementAt(index) to Triple(uri, relPath.substringAfterLast('/'), size)
            }.toMap()
        } else {
            uris.associate { uri ->
                try {
                    applicationContext.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (e: SecurityException) { /* Ignored */ }

                var name = "shared_file"
                var size = 0L
                applicationContext.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (nameIdx >= 0) name = cursor.getString(nameIdx) ?: name
                        if (sizeIdx >= 0) size = cursor.getLong(sizeIdx)
                    }
                }
                UUID.randomUUID().toString() to Triple(uri, name, size)
            }
        }

        val totalBatchSize = fileData.values.sumOf { it.third }

        val prepareRequest = PrepareUploadRequestDto(
            info = RegisterDto(
                alias = getDeviceName(applicationContext), version = "2.0", deviceModel = android.os.Build.MODEL ?: "Android",
                deviceType = "mobile", fingerprint = deviceConfig.fingerprint,
                port = DeXPorts.HTTPS, protocol = "https", download = false,
                identityHash = deviceConfig.identityHash,
            ),
            files = fileData.mapValues { (id, d) ->
                val partial = HashUtils.computePartialHash(applicationContext, d.first, d.third)
                FileDto(id, d.second, d.third, applicationContext.contentResolver.getType(d.first) ?: "application/octet-stream", partialHash = partial, relativePath = relativePaths[id])
            },
        )

        client.resetUploadState()

        val targetFingerprint = inputData.getString(TransferWorkKeys.TARGET_FINGERPRINT)
        val targetAlias = inputData.getString(TransferWorkKeys.TARGET_ALIAS)
        val targetIdentityHash = inputData.getString(TransferWorkKeys.TARGET_IDENTITY_HASH)
        val targetGoogleSub = inputData.getString(TransferWorkKeys.TARGET_GOOGLE_SUB)
        val token = client.authToken(targetFingerprint, targetIdentityHash, targetGoogleSub)
        val prepared = client.prepareUpload(ip, port, prepareRequest, token)
        val response = prepared.response
        if (response == null) {
            // Transport failure (-1) is retryable; auth/HTTP failures are not
            val retrying = prepared.httpStatus == -1 && !isStopped && runAttemptCount < maxRetryAttempts
            if (retrying) {
                return@withContext Result.retry()
            }
            val errorMsg = determineTerminalError(prepared.httpStatus)
            val displayName = if (fileData.size == 1) fileData.values.first().second else "${fileData.size} files"
            client.updateUploadState(
                UploadState(
                    fileName = displayName,
                    error = errorMsg,
                    isUploading = false,
                    totalFiles = fileData.size,
                ),
            )
            fileData.values.forEach { (_, name, size) ->
                TransferHistory.log(applicationContext, name, size, "sent", null, peerDevice = targetAlias, status = "failed")
            }
            if (client.activeWorkId == id) client.activeWorkId = null
            return@withContext Result.failure()
        }

        val totalSent = AtomicLong(0L)
        val doneCount = AtomicInteger(0)
        val outcomes = CopyOnWriteArrayList<Pair<String, UploadOutcome>>()
        val semaphore = Semaphore(maxConcurrentUploads)

        try {
            coroutineScope {
                fileData.forEach { (id, d) ->
                    launch(Dispatchers.IO) {
                        semaphore.acquire()
                        try {
                            if (isStopped) return@launch

                            val fileToken = response.files[id] ?: run {
                                outcomes.add(id to UploadOutcome(false, 403))
                                return@launch
                            }
                            if (fileToken == NetConfig.SKIP_TOKEN) {
                                doneCount.incrementAndGet()
                                TransferHistory.log(applicationContext, d.second, d.third, "sent", d.first.toString(), peerDevice = targetAlias)
                                outcomes.add(id to UploadOutcome(true))
                                return@launch
                            }

                            val stream = applicationContext.contentResolver.openInputStream(d.first)
                            if (stream == null) {
                                // Not a transport failure: never retry a file we cannot read
                                outcomes.add(id to UploadOutcome(false, 403))
                                return@launch
                            }

                            stream.use { input ->
                                val useQuic = client.quicAvailable() && quicPort > 0
                                val perFile = AtomicLong(0)
                                val onBytes: (Long) -> Unit = { bytes ->
                                    val delta = bytes - perFile.getAndSet(bytes)
                                    reportProgress(doneCount.get(), fileData.size, totalSent.addAndGet(delta), totalBatchSize, d.second, useQuic)
                                }

                                // QUIC first when available; a transient TRANSPORT failure (-1) falls
                                // back to HTTPS once. TLS cert pin mismatch (-2) is a terminal security
                                // error and MUST NEVER fall back or retry.
                                var outcome = if (useQuic) {
                                    client.uploadFileQuic(ip, quicPort, response.sessionId, id, d.second, fileToken, input, d.third, onProgress = onBytes)
                                } else {
                                    client.uploadFile(ip, port, response.sessionId, id, d.second, fileToken, input, d.third, onProgress = onBytes)
                                }
                                if (!outcome.ok && useQuic && outcome.httpStatus == NativeQuicBridge.ERR_TRANSPORT) {
                                    // The consumed stream's position is undefined after a failed
                                    // request — reopen it fresh and roll back partial progress delta.
                                    val prev = perFile.getAndSet(0L)
                                    if (prev > 0L) totalSent.addAndGet(-prev)
                                    applicationContext.contentResolver.openInputStream(d.first)?.use { retryInput ->
                                        outcome = client.uploadFile(ip, port, response.sessionId, id, d.second, fileToken, retryInput, d.third, onProgress = onBytes)
                                    }
                                }

                                if (outcome.ok) {
                                    doneCount.incrementAndGet()
                                }
                                outcomes.add(id to outcome)
                            }
                        } finally {
                            semaphore.release()
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            Timber.i("UploadWorker: Transfer cancelled by user")
            val displayName = if (fileData.size == 1) fileData.values.first().second else "${fileData.size} files"
            client.updateUploadState(
                UploadState(
                    fileName = displayName,
                    error = "Upload cancelled",
                    isUploading = false,
                    totalFiles = fileData.size,
                ),
            )
            if (client.activeWorkId == id) client.activeWorkId = null
            throw e
        } catch (e: Exception) {
            Timber.e(e, "UploadWorker: Transfer failed unexpectedly")
            val displayName = if (fileData.size == 1) fileData.values.first().second else "${fileData.size} files"
            client.updateUploadState(
                UploadState(
                    fileName = displayName,
                    error = e.message ?: "Upload failed",
                    isUploading = false,
                    totalFiles = fileData.size,
                ),
            )
            fileData.values.forEach { (_, name, size) ->
                TransferHistory.log(applicationContext, name, size, "sent", null, peerDevice = targetAlias, status = "failed")
            }
            if (client.activeWorkId == id) client.activeWorkId = null
            return@withContext Result.failure()
        }

        if (isStopped) {
            val displayName = if (fileData.size == 1) fileData.values.first().second else "${fileData.size} files"
            client.updateUploadState(
                UploadState(
                    fileName = displayName,
                    error = "Upload cancelled",
                    isUploading = false,
                    totalFiles = fileData.size,
                ),
            )
            if (client.activeWorkId == id) client.activeWorkId = null
            return@withContext Result.failure()
        }

        val failed = outcomes.filter { !it.second.ok }
        val anySecurityError = failed.any { it.second.httpStatus == NativeQuicBridge.ERR_CERT_PIN_MISMATCH }
        val anyHttpError = failed.any { it.second.httpStatus > 0 }
        val retrying = failed.isNotEmpty() &&
            failed.size == outcomes.size &&
            !anyHttpError &&
            !anySecurityError &&
            !isStopped &&
            runAttemptCount < maxRetryAttempts

        if (retrying) {
            // A retry re-runs the whole session — don't paint a failure state in between
            return@withContext Result.retry()
        }

        val outcomeMap = outcomes.toMap()
        fileData.forEach { (id, d) ->
            val outcome = outcomeMap[id]
            if (outcome?.ok == true) {
                TransferHistory.log(applicationContext, d.second, d.third, "sent", d.first.toString(), peerDevice = targetAlias)
            } else {
                TransferHistory.log(applicationContext, d.second, d.third, "sent", d.first.toString(), peerDevice = targetAlias, status = "failed")
            }
        }

        client.finishUpload(doneCount.get(), fileData.size)

        if (anySecurityError) {
            client.updateUploadState(
                client.uploadState.value.copy(
                    error = determineTerminalError(NativeQuicBridge.ERR_CERT_PIN_MISMATCH),
                    isUploading = false,
                ),
            )
        } else if (failed.isNotEmpty() && failed.all { it.second.httpStatus == 403 }) {
            // Sharper than the generic all-failed message when the cause is unreadable files
            client.updateUploadState(
                client.uploadState.value.copy(error = "Cannot read one or more files", isUploading = false),
            )
        }

        if (client.activeWorkId == id) {
            client.activeWorkId = null
        }

        when {
            failed.isEmpty() -> Result.success()
            else -> Result.failure()
        }
    }

    private val speedCalculator = TransferSpeedCalculator()

    private fun reportProgress(doneFiles: Int, totalFiles: Int, sentBytes: Long, totalBytes: Long, currentFile: String, useQuic: Boolean) {
        val targetFingerprint = inputData.getString(TransferWorkKeys.TARGET_FINGERPRINT)
        val now = System.currentTimeMillis()
        if (sentBytes < totalBytes && now - lastUiUpdate.get() < NetConfig.UI_THROTTLE_MS) return
        lastUiUpdate.set(now)

        val sample = speedCalculator.sample(sentBytes, totalBytes, now)
        val aggregate = if (totalBytes > 0) (sentBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
        val displayName = if (totalFiles == 1) currentFile else "$doneFiles of $totalFiles files"
        try {
            client.updateUploadState(
                UploadState(
                    fileName = displayName,
                    currentFileIndex = doneFiles + 1,
                    totalFiles = totalFiles,
                    progress = aggregate,
                    aggregateProgress = aggregate,
                    isUploading = true,
                    protocol = if (useQuic) client.lastUploadProtocol() else "http/1.1",
                    speedBps = sample.speedBps,
                    etaSeconds = sample.etaSeconds,
                    targetFingerprint = targetFingerprint,
                ),
            )
            // Only rebuild the foreground notification when the integer percentage moves
            val percent = (aggregate * 100).toInt()
            if (percent != lastForegroundPercent) {
                lastForegroundPercent = percent
                val speedEtaText = listOfNotNull(
                    sample.formattedSpeed.takeIf { it.isNotBlank() },
                    sample.formattedEta.takeIf { it.isNotBlank() },
                ).joinToString(" • ")

                val baseText = applicationContext.getString(R.string.upload_worker_progress, doneFiles + 1, totalFiles, currentFile)
                val notifText = if (speedEtaText.isNotBlank()) "$baseText ($speedEtaText)" else baseText
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO).launch {
                    setForeground(
                        TransferProgressNotifier.createForegroundInfo(
                            context = applicationContext,
                            workId = id,
                            title = "Sending Files",
                            text = notifText,
                            progress = percent,
                            notificationId = notificationId,
                            channelId = channelId,
                        ),
                    )
                }
            }
        } catch (e: Exception) {
            // UI updates must never kill the transfer
        }
    }

    companion object {
        internal fun determineTerminalError(httpStatus: Int): String = when (httpStatus) {
            401, 403 -> "Transfer rejected: device not authorized"
            507 -> "Target device has insufficient storage"
            NativeQuicBridge.ERR_CERT_PIN_MISMATCH -> "PC certificate changed — re-pair device to trust new certificate"
            NativeQuicBridge.ERR_TRANSPORT -> "Could not connect to target device"
            else -> "Transfer rejected (HTTP $httpStatus)"
        }
    }
}
