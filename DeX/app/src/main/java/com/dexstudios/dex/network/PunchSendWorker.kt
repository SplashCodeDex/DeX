package com.dexstudios.dex.network

import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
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
import com.dexstudios.dex.core.protocol.FieldNames
import com.dexstudios.dex.core.protocol.MessageTypes
import com.dexstudios.dex.core.protocol.ProtocolEnvelope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.put
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import timber.log.Timber
import kotlin.time.Duration.Companion.milliseconds

/**
 * Sends files to another same-email device over a NAT-punched direct connection.
 * Progress reuses the upload state flow so the transfer overlay shows it unchanged.
 */
class PunchSendWorker(appContext: Context, params: WorkerParameters) :
    CoroutineWorker(appContext, params),
    KoinComponent {

    private val punchSession: PunchSession by inject()
    private val client: ClientEngine by inject()
    private val wsService: WebSocketClientService by inject()
    private val deviceConfig: DeviceConfig by inject()

    private val notificationId = 1004
    private val channelId = NotificationHelper.CHANNEL_PUNCH

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val targetFingerprint = inputData.getString(TransferWorkKeys.TARGET_FINGERPRINT) ?: return@withContext Result.failure()
        val urisJson = try {
            UploadManifestStore.readInput(applicationContext, inputData, id)
        } catch (e: Exception) {
            Timber.e(e, "Cannot read punch upload manifest")
            return@withContext Result.failure()
        } ?: return@withContext Result.failure()

        val uris = try {
            ProtocolEnvelope.json.decodeFromString<List<String>>(urisJson).map { it.toUri() }
        } catch (e: Exception) {
            return@withContext Result.failure()
        }

        // Folder bundles: enumerate a picked tree into (uri, relativePath) pairs
        val folderTreeUri = inputData.getString(TransferWorkKeys.FOLDER_TREE_URI)?.toUri()
        if (folderTreeUri == null && uris.isEmpty()) return@withContext Result.failure()
        // Enumerate the folder tree once — listTreeFiles walks recursively.
        val treeEntries = folderTreeUri?.let { tree -> SafStorage.listTreeFiles(applicationContext, tree) }
        if (treeEntries != null && treeEntries.isEmpty()) {
            client.updateUploadState(UploadState(fileName = "Folder", error = "The folder is empty", isUploading = false))
            if (client.activeWorkId == id) client.activeWorkId = null
            return@withContext Result.failure()
        }
        val relativePaths: List<String>? = treeEntries?.map { it.second }
        val sendUris = treeEntries?.map { it.first } ?: uris

        setForeground(createForegroundInfo(0, "Connecting directly..."))
        client.updateUploadState(UploadState(fileName = "Connecting directly...", isUploading = true, totalFiles = sendUris.size))

        try {
            // 1. Try the direct NAT-punched path first
            val error = punchSession.sendTo(
                targetFingerprint = targetFingerprint,
                uris = sendUris,
                relativePaths = relativePaths,
                isCancelled = { isStopped },
                onProgress = { progress, fileName -> reportProgress(progress, fileName, "direct", sendUris.size) },
            )

            // 2. Punch failed (symmetric NAT / CGNAT): stream through the PC instead
            val fallbackError = if (error == null) null else relayViaPc(targetFingerprint, sendUris, relativePaths)

            if (isStopped) {
                val displayName = if (sendUris.size == 1) "1 file" else "${sendUris.size} files"
                client.updateUploadState(
                    UploadState(
                        fileName = displayName,
                        error = "Transfer cancelled",
                        isUploading = false,
                        totalFiles = sendUris.size,
                    ),
                )
                if (client.activeWorkId == id) client.activeWorkId = null
                return@withContext Result.failure()
            }

            if (client.activeWorkId == id) {
                client.activeWorkId = null
            }

            if (fallbackError == null) {
                client.updateUploadState(UploadState(fileName = if (sendUris.size == 1) "1 file" else "${sendUris.size} files", isSuccess = true))
                Result.success()
            } else {
                Timber.w("Direct transfer failed: $error; relay fallback failed: $fallbackError")
                client.updateUploadState(UploadState(fileName = "Direct transfer", error = fallbackError, isUploading = false))
                Result.failure()
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            Timber.i("PunchSendWorker: Direct transfer cancelled by user")
            val displayName = if (sendUris.size == 1) "1 file" else "${sendUris.size} files"
            client.updateUploadState(
                UploadState(
                    fileName = displayName,
                    error = "Transfer cancelled",
                    isUploading = false,
                    totalFiles = sendUris.size,
                ),
            )
            if (client.activeWorkId == id) client.activeWorkId = null
            throw e
        } catch (e: Exception) {
            Timber.e(e, "PunchSendWorker: Direct transfer failed unexpectedly")
            val displayName = if (sendUris.size == 1) "1 file" else "${sendUris.size} files"
            client.updateUploadState(
                UploadState(
                    fileName = displayName,
                    error = e.message ?: "Transfer failed",
                    isUploading = false,
                    totalFiles = sendUris.size,
                ),
            )
            if (client.activeWorkId == id) client.activeWorkId = null
            return@withContext Result.failure()
        }
    }

    /** A→PC→B: upload to the PC (same-email identity token), then ask the PC to push to the target. */
    private suspend fun relayViaPc(targetFingerprint: String, uris: List<Uri>, relativePaths: List<String>?): String? = withContext(Dispatchers.IO) {
        val pcIp = wsService.connectedIp ?: return@withContext "The PC is not connected"
        val identityHash = deviceConfig.identityHash
        val googleSub = deviceConfig.googleSub
        if (identityHash.isBlank() && googleSub.isBlank()) return@withContext "Sign in with your email to send over the internet"

        // FileDto ids MUST equal the map keys: the PC answers prepare-upload keyed by the
        // request map keys, so a diverging id field made every lookup miss.
        val fileData = uris.mapIndexed { index, uri -> index.toString() to uri }
        val metaById = fileData.associate { (key, uri) ->
            var name = "shared_file"
            var size = 0L
            applicationContext.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(android.provider.OpenableColumns.SIZE)
                    if (nameIdx >= 0) name = cursor.getString(nameIdx) ?: name
                    if (sizeIdx >= 0) size = cursor.getLong(sizeIdx)
                }
            }
            key to Triple(uri, name, size)
        }

        val prepareRequest = PrepareUploadRequestDto(
            info = RegisterDto(
                alias = getDeviceName(applicationContext), version = "2.0",
                deviceModel = android.os.Build.MODEL ?: "Android", deviceType = "mobile",
                fingerprint = deviceConfig.fingerprint, port = DeXPorts.HTTPS, protocol = "https",
                download = false, identityHash = identityHash,
            ),
            files = metaById.mapValues { (key, d) ->
                FileDto(
                    id = key,
                    fileName = d.second,
                    size = d.third,
                    fileType = applicationContext.contentResolver.getType(d.first) ?: "application/octet-stream",
                    relativePath = relativePaths?.getOrNull(key.toInt()),
                )
            },
        )

        val prepared = client.prepareUpload(pcIp, wsService.connectedPort, prepareRequest, token = googleSub.ifBlank { identityHash })
        val response = prepared.response ?: return@withContext "The PC rejected the upload (HTTP ${prepared.httpStatus})"

        val total = metaById.values.sumOf { it.third }.coerceAtLeast(1)
        val sent = java.util.concurrent.atomic.AtomicLong(0L)
        val failures = java.util.concurrent.ConcurrentHashMap<String, String>()

        val targetAlias = PunchState.devices.value.firstOrNull { it.info.fingerprint == targetFingerprint }?.info?.alias ?: "Device"

        // Parallel streams (cap 3) — parity with the other transfer workers
        kotlinx.coroutines.coroutineScope {
            val semaphore = kotlinx.coroutines.sync.Semaphore(3)
            metaById.map { (key, d) ->
                launch {
                    semaphore.acquire()
                    try {
                        if (isStopped) return@launch
                        val token_ = response.files[key] ?: run {
                            failures[d.second] = "session expired"
                            TransferHistory.log(applicationContext, d.second, d.third, "sent", d.first.toString(), peerDevice = targetAlias, status = "failed")
                            return@launch
                        }
                        if (token_ == NetConfig.SKIP_TOKEN) {
                            TransferHistory.log(applicationContext, d.second, d.third, "sent", d.first.toString(), peerDevice = targetAlias)
                            return@launch
                        }

                        val stream = applicationContext.contentResolver.openInputStream(d.first)
                            ?: run {
                                failures[d.second] = "cannot read ${d.second}"
                                TransferHistory.log(applicationContext, d.second, d.third, "sent", d.first.toString(), peerDevice = targetAlias, status = "failed")
                                return@launch
                            }
                        stream.use { input ->
                            val perFile = java.util.concurrent.atomic.AtomicLong(0L)
                            val quicPort = wsService.connectedQuicPort
                            val useQuic = client.quicAvailable() && quicPort > 0
                            var outcome = if (useQuic) {
                                client.uploadFileQuic(pcIp, quicPort, response.sessionId, key, d.second, token_, input, d.third) { bytes ->
                                    val delta = bytes - perFile.getAndSet(bytes)
                                    sent.addAndGet(delta)
                                    reportProgress(sent.get().toFloat() / total, d.second, client.lastUploadProtocol().ifEmpty { "h3" }, metaById.size)
                                }
                            } else {
                                client.uploadFile(pcIp, wsService.connectedPort, response.sessionId, key, d.second, token_, input, d.third) { bytes ->
                                    val delta = bytes - perFile.getAndSet(bytes)
                                    sent.addAndGet(delta)
                                    reportProgress(sent.get().toFloat() / total, d.second, "http/1.1", metaById.size)
                                }
                            }
                            if (!outcome.ok && useQuic && outcome.httpStatus == com.dexstudios.dex.core.network.quic.NativeQuicBridge.ERR_TRANSPORT) {
                                val prev = perFile.getAndSet(0L)
                                if (prev > 0L) sent.addAndGet(-prev)
                                applicationContext.contentResolver.openInputStream(d.first)?.use { retryInput ->
                                    outcome = client.uploadFile(pcIp, wsService.connectedPort, response.sessionId, key, d.second, token_, retryInput, d.third) { bytes ->
                                        val delta = bytes - perFile.getAndSet(bytes)
                                        sent.addAndGet(delta)
                                        reportProgress(sent.get().toFloat() / total, d.second, "http/1.1", metaById.size)
                                    }
                                }
                            }
                            if (!outcome.ok) {
                                failures[d.second] = if (outcome.httpStatus == com.dexstudios.dex.core.network.quic.NativeQuicBridge.ERR_CERT_PIN_MISMATCH) {
                                    "PC certificate changed — re-pair device to trust new certificate"
                                } else {
                                    "upload failed (HTTP ${outcome.httpStatus})"
                                }
                                TransferHistory.log(applicationContext, d.second, d.third, "sent", d.first.toString(), peerDevice = targetAlias, status = "failed")
                            } else {
                                TransferHistory.log(applicationContext, d.second, d.third, "sent", d.first.toString(), peerDevice = targetAlias)
                            }
                        }
                    } finally {
                        semaphore.release()
                    }
                }
            }.joinAll()
        }

        if (isStopped) return@withContext "Transfer cancelled"
        if (failures.isNotEmpty()) {
            return@withContext failures.entries.first().value
        }

        // Ask the PC to push the received files to the target device
        val relayDeferred = CompletableDeferred<Boolean>()
        PunchState.pendingRelay.value = relayDeferred
        wsService.sendMessage(
            ProtocolEnvelope.envelopeOf(MessageTypes.RELAY_TRANSFER) {
                put(FieldNames.TARGET_FINGERPRINT, targetFingerprint)
                put(FieldNames.SESSION_ID, response.sessionId)
            },
        )
        val pushed = withTimeoutOrNull(10_000.milliseconds) { relayDeferred.await() } == true
        PunchState.pendingRelay.value = null
        if (!pushed) return@withContext "The target device is offline"
        null
    }

    private fun reportProgress(progress: Float, fileName: String, protocol: String, totalFiles: Int) {
        val targetFingerprint = inputData.getString(TransferWorkKeys.TARGET_FINGERPRINT)
        try {
            client.updateUploadState(
                UploadState(
                    fileName = fileName,
                    progress = progress,
                    aggregateProgress = progress,
                    isUploading = true,
                    totalFiles = totalFiles,
                    protocol = protocol,
                    targetFingerprint = targetFingerprint,
                ),
            )
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO).launch {
                setForeground(createForegroundInfo((progress * 100).toInt(), "Sending: $fileName"))
            }
        } catch (e: Exception) {
            // UI updates must never kill the transfer
        }
    }

    private fun createForegroundInfo(progress: Int, text: String): ForegroundInfo {
        val cancelIntent = androidx.work.WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)

        val notification = NotificationCompat.Builder(applicationContext, channelId)
            .setContentTitle("Direct Transfer")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_stat_dex)
            .setBadgeIconType(NotificationCompat.BADGE_ICON_NONE)
            .setNumber(0)
            .setProgress(100, progress, false)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_delete, "Cancel", cancelIntent)
            .build()

        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }
}
