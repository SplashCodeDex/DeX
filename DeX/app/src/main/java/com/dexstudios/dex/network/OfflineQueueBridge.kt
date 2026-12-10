package com.dexstudios.dex.network

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.dexstudios.dex.core.domain.queue.FileIntegrityChecker
import com.dexstudios.dex.core.domain.queue.FileIntegritySnapshot
import com.dexstudios.dex.core.domain.queue.OfflineQueueItem
import com.dexstudios.dex.core.domain.queue.OfflineQueueItemKind
import com.dexstudios.dex.core.domain.queue.QueueDeliveryResult
import com.dexstudios.dex.core.domain.queue.QueueLane
import com.dexstudios.dex.core.domain.queue.QueueRouteDecision
import com.dexstudios.dex.core.network.services.OfflineQueueCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File

/**
 * Android [FileIntegrityChecker] supporting both `content://` URIs and filesystem paths.
 * Verifies `(exists, byteSize, mtimeMillis)` immediately before draining a queued file
 * so deleted or modified files surface a clear integrity error instead of silently sending.
 */
class AndroidFileIntegrityChecker(private val context: Context) : FileIntegrityChecker {
    override suspend fun inspect(payloadRef: String): FileIntegritySnapshot {
        if (payloadRef.startsWith("content://", ignoreCase = true)) {
            return inspectContentUri(payloadRef)
        }
        val file = File(payloadRef)
        return if (!file.exists() || !file.isFile) {
            FileIntegritySnapshot(exists = false)
        } else {
            FileIntegritySnapshot(
                exists = true,
                mtimeMillis = file.lastModified(),
                byteSize = file.length(),
            )
        }
    }

    private fun inspectContentUri(uriString: String): FileIntegritySnapshot = runCatching {
        val uri = Uri.parse(uriString)
        var size = -1L
        var mtime = 0L
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                    size = cursor.getLong(sizeIdx)
                }
                val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                if (modIdx >= 0 && !cursor.isNull(modIdx)) {
                    mtime = cursor.getLong(modIdx)
                }
            }
        }
        if (size < 0L) {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                size = afd.length.coerceAtLeast(0L)
            } ?: return FileIntegritySnapshot(exists = false)
        }
        FileIntegritySnapshot(exists = true, mtimeMillis = mtime, byteSize = size.coerceAtLeast(0L))
    }.getOrElse {
        FileIntegritySnapshot(exists = false)
    }
}

/**
 * Wires [OfflineQueueCoordinator] into Android's live LAN WebSocket / WorkManager upload
 * pipeline and triggers automatic FIFO draining whenever a paired peer reconnects.
 */
class OfflineQueueBridge(
    private val context: Context,
    private val coordinator: OfflineQueueCoordinator,
    private val discoveryEngine: DiscoveryEngine,
    private val webSocketClientService: WebSocketClientService,
    private val clientEngine: ClientEngine,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var discoveryWatchJob: Job? = null

    fun attach() {
        coordinator.deliveryDelegate = { item, route -> deliverItem(item, route) }
        if (discoveryWatchJob == null) {
            discoveryWatchJob = scope.launch {
                discoveryEngine.devices.collect { map ->
                    for ((fp, device) in map) {
                        if (coordinator.pendingCount(fp) > 0) {
                            runCatching {
                                coordinator.onPeerConnected(fp, viaWan = device.viaWan || device.viaRoster)
                            }.onFailure { Timber.w(it, "OfflineQueueBridge: auto-drain failed for %s", fp) }
                        }
                    }
                }
            }
        }
    }

    fun detach() {
        discoveryWatchJob?.cancel()
        discoveryWatchJob = null
    }

    /** Enqueues one or more file/image URIs for an offline paired peer with integrity metadata. */
    suspend fun enqueueUrisForOfflinePeer(targetFingerprint: String, uris: List<Uri>): Int {
        var count = 0
        for (uri in uris) {
            val uriStr = uri.toString()
            val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty()
            val name = resolveDisplayName(uri) ?: uri.lastPathSegment ?: "shared_file"
            val snap = AndroidFileIntegrityChecker(context).inspect(uriStr)
            val expectedSize = snap.byteSize.takeIf { snap.exists && it > 0L }
            val expectedMtime = snap.mtimeMillis.takeIf { snap.exists && it > 0L }
            if (mime.startsWith("image/", ignoreCase = true)) {
                coordinator.enqueueImage(
                    targetFingerprint = targetFingerprint,
                    filePath = uriStr,
                    displayName = name,
                    expectedMtimeMillis = expectedMtime,
                    expectedByteSize = expectedSize,
                )
            } else {
                coordinator.enqueueFile(
                    targetFingerprint = targetFingerprint,
                    filePath = uriStr,
                    displayName = name,
                    expectedMtimeMillis = expectedMtime,
                    expectedByteSize = expectedSize,
                )
            }
            count++
        }
        return count
    }

    private suspend fun deliverItem(item: OfflineQueueItem, route: QueueRouteDecision): QueueDeliveryResult {
        return when (item.lane) {
            QueueLane.CONTROL -> {
                if (webSocketClientService.isSessionTrusted &&
                    webSocketClientService.connectedFingerprint == item.targetFingerprint
                ) {
                    val sent = webSocketClientService.sendTrustedMessage(item.payloadRef)
                    if (sent) QueueDeliveryResult.Delivered else QueueDeliveryResult.RetryLater("WebSocket busy")
                } else {
                    QueueDeliveryResult.RetryLater("Waiting for trusted session with ${item.targetFingerprint}")
                }
            }

            QueueLane.DATA -> {
                val target = discoveryEngine.devices.value[item.targetFingerprint]
                    ?: PunchState.devices.value.firstOrNull { it.info.fingerprint == item.targetFingerprint }
                    ?: return QueueDeliveryResult.RetryLater("Target peer not reachable yet")

                if (route == QueueRouteDecision.DELIVER_LAN && (target.viaWan || target.viaRoster)) {
                    return QueueDeliveryResult.RetryLater("Waiting for LAN connection")
                }

                runCatching {
                    val urisJson = Json.encodeToString(listOf(item.payloadRef))
                    clientEngine.activeWorkId = UploadWorkRequestFactory.enqueue(
                        context = context,
                        device = target,
                        urisJson = urisJson,
                        punch = target.viaRoster,
                    )
                    QueueDeliveryResult.Delivered
                }.getOrElse { err ->
                    Timber.w(err, "OfflineQueueBridge: failed enqueueing data item %s", item.queueId)
                    QueueDeliveryResult.RetryLater(err.message ?: "Upload enqueue failed")
                }
            }
        }
    }

    private fun resolveDisplayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()
}
