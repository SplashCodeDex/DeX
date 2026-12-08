package com.dexstudios.dex.network

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.core.graphics.scale
import androidx.core.net.toUri
import com.dexstudios.dex.core.network.DeXPorts
import com.dexstudios.dex.core.network.FileDto
import com.dexstudios.dex.core.network.FolderEntryDto
import com.dexstudios.dex.core.network.PrepareUploadRequestDto
import com.dexstudios.dex.core.network.PullFileDto2
import com.dexstudios.dex.core.network.RegisterDto
import com.dexstudios.dex.core.network.SharedFolderDto
import com.dexstudios.dex.core.protocol.FieldNames
import com.dexstudios.dex.core.protocol.MessageTypes
import com.dexstudios.dex.core.protocol.ProtocolEnvelope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration.Companion.milliseconds

/**
 * The phone side of the PC File Explorer. The phone runs no HTTP server anymore, so the
 * PC browses the phone's SAF-granted shared folders over the existing WebSocket: the PC
 * sends a request (with a requestId), and this manager replies (echoing the requestId)
 * after listing a folder or pushing the requested file back via the standard upload path.
 */
class FileShareManager(
    private val deviceConfig: DeviceConfig,
    private val client: ClientEngine,
    private val context: Context,
    wsServiceOverride: WebSocketClientService? = null,
    discoveryEngineOverride: DiscoveryEngine? = null,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
) : KoinComponent {
    private val wsService: WebSocketClientService by lazy {
        wsServiceOverride ?: getKoin().get()
    }
    private val discoveryEngine: DiscoveryEngine by lazy {
        discoveryEngineOverride ?: getKoin().get()
    }
    private val json = ProtocolEnvelope.json

    /** requestId -> true once the PC asks us to abort that pull. */
    private val cancelledRequests = ConcurrentHashMap<String, Boolean>()

    /** Per-request throttle so live progress messages don't flood the socket. */
    private val lastProgressReport = ConcurrentHashMap<String, AtomicLong>()

    /** Handles an incoming PC request; [data] is the JSON `data` object of the message. */
    fun handleRequest(type: String, data: JsonObject) {
        val requestId = data[FieldNames.REQUEST_ID]?.jsonPrimitive?.content ?: return
        when (type) {
            MessageTypes.LIST_SHARED_FOLDERS -> scope.launch { replyList(requestId) }
            MessageTypes.BROWSE_FOLDER -> scope.launch { replyBrowse(requestId, data) }
            MessageTypes.PULL_FILES -> scope.launch { replyPull(requestId, data) }
            MessageTypes.PULL_CANCEL -> cancelledRequests[requestId] = true
            MessageTypes.GRANT_SHARED_FOLDER -> scope.launch { replyGrant(requestId) }
            else -> Timber.w("Unknown FileShare request: $type")
        }
    }

    /** Every granted folder the user can browse: the default Downloads/DeX plus extras. */
    private fun sharedFolders(): List<SharedFolderDto> {
        val seen = mutableSetOf<String>()
        val result = mutableListOf<SharedFolderDto>()
        val downloads = SafStorage.getDownloadsDexUri(context)
        if ((downloads != null && seen.add(downloads.toString()))) {
            result.add(
                SharedFolderDto(
                id = "downloads",
                name = SafStorage.sharedFolderName(context, downloads),
                uri = downloads.toString(),
            ),
            )
        }
        for (uriString in SafStorage.listSharedFolderUris(context)) {
            if (!seen.add(uriString)) continue
            result.add(
                SharedFolderDto(
                id = UUID.randomUUID().toString(),
                name = SafStorage.sharedFolderName(context, uriString.toUri()),
                uri = uriString,
            ),
            )
        }
        return result
    }

    private fun replyList(requestId: String) {
        val folders = sharedFolders()
        Timber.i("Replying with ${folders.size} shared folders (request $requestId)")
        send(
            ProtocolEnvelope.envelopeOf(MessageTypes.LIST_SHARED_FOLDERS_REPLY) {
            put(FieldNames.REQUEST_ID, requestId)
            putJsonObject("folders") {
                folders.forEach { f ->
                putJsonObject(f.id) {
                    put("name", f.name)
                    put("uri", f.uri)
                }
            }
            }
        },
        )
    }

    private fun replyBrowse(requestId: String, data: JsonObject) {
        val folderUri = data["folderUri"]?.jsonPrimitive?.content
        val entries = if (folderUri.isNullOrBlank()) {
            emptyList()
        } else {
            runCatching { SafStorage.listFolderEntries(context, folderUri.toUri()) }.getOrElse {
                Timber.e(it, "Browse failed for $folderUri")
                emptyList()
            }
        }
        send(
            ProtocolEnvelope.envelopeOf(MessageTypes.BROWSE_REPLY) {
            put(FieldNames.REQUEST_ID, requestId)
            putJsonObject("entries") {
                var thumbCount = 0
                entries.forEach { e ->
                    putJsonObject(e.uri) {
                        put("name", e.name)
                        put("isDirectory", e.isDirectory)
                        put("size", e.size)
                        val isImage = !e.isDirectory && e.size in 1..THUMB_MAX_BYTES &&
                            e.name.substringAfterLast('.', "").lowercase() in IMAGE_EXTS
                        val thumb = if (isImage && thumbCount < THUMB_CAP) {
                            thumbCount++
                            thumbnailFor(e)
                        } else {
                            null
                        }
                        put("thumb", thumb ?: "")
                    }
                }
            }
        },
        )
    }

    /** Base64 JPEG thumbnail for small image files, so phone files render like local ones. */
    private fun thumbnailFor(e: FolderEntryDto): String? {
        if (e.isDirectory || e.size > THUMB_MAX_BYTES || e.size <= 0) return null
        val ext = e.name.substringAfterLast('.', "").lowercase()
        if (ext !in IMAGE_EXTS) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(e.uri.toUri())?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            val w = bounds.outWidth
            val h = bounds.outHeight
            while (w / (sample * 2) >= THUMB_SIZE && h / (sample * 2) >= THUMB_SIZE) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = context.contentResolver.openInputStream(e.uri.toUri())?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return null
            val scaled = bmp.scale(width = THUMB_SIZE, height = THUMB_SIZE, filter = true)
            if (bmp !== scaled) bmp.recycle()
            val out = ByteArrayOutputStream()
            scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 70, out)
            val bytes = out.toByteArray()
            scaled.recycle()
            Base64.encodeToString(bytes, Base64.NO_WRAP)
        } catch (_: Exception) {
            null
        }
    }

    /** The PC asks the phone to push the selected file(s) back to it (its own download). */
    private suspend fun replyPull(requestId: String, data: JsonObject) = withContext(Dispatchers.IO) {
        val fileObjects = data["files"] ?: return@withContext
        val files = runCatching { json.decodeFromJsonElement<List<PullFileDto2>>(fileObjects) }
            .getOrElse { emptyList() }
            .filter { it.uri.isNotBlank() }

        if (files.isEmpty()) {
            sendPullReply(requestId, emptyList(), emptyList(), cancelled = false)
            return@withContext
        }

        val pcIp = wsService.connectedIp ?: PcMemory.ip(context)
        if (pcIp == null) {
            sendPullReply(requestId, emptyList(), files.map { resolveName(it) to "no connection" }, cancelled = false)
            return@withContext
        }
        val port = wsService.connectedPort
        val quicPort = wsService.connectedQuicPort
        val token = client.authToken(wsService.connectedFingerprint, null, null)

        val fileMeta = files.mapIndexed { index, f ->
            index.toString() to FileMeta(f.uri, resolveName(f), f.size)
        }.toMap()
        val totalBytes = fileMeta.values.sumOf { it.size }.coerceAtLeast(1)

        val prepareRequest = PrepareUploadRequestDto(
            info = RegisterDto(
                alias = getDeviceName(context), version = "2.0", deviceModel = android.os.Build.MODEL ?: "Android",
                deviceType = "mobile", fingerprint = deviceConfig.fingerprint,
                port = DeXPorts.HTTPS, protocol = "https", download = false,
                identityHash = deviceConfig.identityHash,
            ),
            files = fileMeta.mapValues { (key, m) ->
                // id MUST equal the map key: ShareRoutes answers prepare-upload keyed by the
                // request map keys. A random id here made every token lookup miss and the
                // pull silently "succeed" without uploading anything.
                FileDto(key, m.name, m.size, "application/octet-stream")
            },
        )
        val response = client.prepareUpload(pcIp, port, prepareRequest, token).response

        if (response == null) {
            sendPullReply(requestId, emptyList(), files.map { resolveName(it) to "prepare failed" }, cancelled = false)
            return@withContext
        }

        val sentBytes = AtomicLong(0L)
        val doneCount = AtomicInteger(0)
        val saved = CopyOnWriteArrayList<String>()
        val failed = ConcurrentHashMap<String, String>()
        val semaphore = Semaphore(MAX_CONCURRENT_UPLOADS)
        var cancelled = false

        // Hold a foreground service so Android doesn't kill the process mid-pull.
        PullForegroundService.start(context, requestId, fileMeta.size)

        var replySent = false
        try {
            val pcAlias = wsService.connectedFingerprint?.let { fp -> discoveryEngine.devices.value[fp]?.info?.alias } ?: "PC"

            coroutineScope {
                val jobs = fileMeta.map { (key, m) ->
                    launch(Dispatchers.IO) {
                        semaphore.acquire()
                        try {
                            if (!scope.isActive || isStopped(requestId)) {
                                cancelled = true
                                return@launch
                            }
                            val fileId = prepareRequest.files.getValue(key).id
                            val fileToken = response.files[fileId]

                            if (fileToken == null || fileToken == NetConfig.SKIP_TOKEN) {
                                saved.add(m.name)
                                doneCount.incrementAndGet()
                                TransferHistory.log(context, m.name, m.size, "sent", m.uri, peerDevice = pcAlias)
                                reportProgress(requestId, doneCount.get(), fileMeta.size, sentBytes.get(), totalBytes, m.name)
                                return@launch
                            }

                            // Per-file retry: re-attempt a failed file once before reporting it.
                            var ok = false
                            var reason = "upload failed"
                            for (i in 1..MAX_FILE_RETRIES) {
                                if (!scope.isActive || isStopped(requestId)) {
                                    cancelled = true
                                    reason = "cancelled"
                                    break
                                }
                                val stream = runCatching { context.contentResolver.openInputStream(m.uri.toUri()) }.getOrNull()
                                if (stream == null) {
                                    reason = "unreadable"
                                    break
                                }
                                val useQuic = client.quicAvailable() && quicPort > 0
                                val perFile = AtomicLong(0L)
                                val onBytes: (Long) -> Unit = { bytes ->
                                    val delta = bytes - perFile.getAndSet(bytes)
                                    sentBytes.addAndGet(delta)
                                    reportProgress(requestId, doneCount.get(), fileMeta.size, sentBytes.get(), totalBytes, m.name)
                                }
                                var outcome = stream.use { input ->
                                    if (useQuic) {
                                        client.uploadFileQuic(pcIp, quicPort, response.sessionId, fileId, m.name, fileToken, input, m.size, onProgress = onBytes)
                                    } else {
                                        client.uploadFile(pcIp, port, response.sessionId, fileId, m.name, fileToken, input, m.size, onProgress = onBytes)
                                    }
                                }
                                if (!outcome.ok && useQuic && outcome.httpStatus == com.dexstudios.dex.core.network.quic.NativeQuicBridge.ERR_TRANSPORT) {
                                    val prev = perFile.getAndSet(0L)
                                    if (prev > 0L) sentBytes.addAndGet(-prev)
                                    runCatching { context.contentResolver.openInputStream(m.uri.toUri()) }.getOrNull()?.use { retryInput ->
                                        outcome = client.uploadFile(pcIp, port, response.sessionId, fileId, m.name, fileToken, retryInput, m.size, onProgress = onBytes)
                                    }
                                }
                                if (outcome.ok) {
                                    ok = true
                                    break
                                }
                                if (outcome.httpStatus == com.dexstudios.dex.core.network.quic.NativeQuicBridge.ERR_CERT_PIN_MISMATCH) {
                                    reason = "certificate changed"
                                    break
                                }
                                reason = if (outcome.httpStatus == -1) "network error" else "http ${outcome.httpStatus}"
                            }

                            doneCount.incrementAndGet()
                            if (ok) {
                                saved.add(m.name)
                                TransferHistory.log(context, m.name, m.size, "sent", m.uri, peerDevice = pcAlias)
                            } else {
                                failed[m.name] = reason
                                TransferHistory.log(context, m.name, m.size, "sent", m.uri, peerDevice = pcAlias, status = "failed")
                            }
                            reportProgress(requestId, doneCount.get(), fileMeta.size, sentBytes.get(), totalBytes, m.name)
                        } finally {
                            semaphore.release()
                        }
                    }
                }
                jobs.joinAll()
            }

            replySent = true
            sendPullReply(requestId, saved.toList(), failed.entries.map { it.key to it.value }, cancelled)
        } catch (e: Exception) {
            Timber.e(e, "Pull coroutine failed or cancelled for request $requestId")
            if (!replySent) {
                val isCancelled = cancelled || isStopped(requestId) || e is CancellationException
                sendPullReply(requestId, saved.toList(), failed.entries.map { it.key to it.value }, cancelled = isCancelled)
            }
            throw e
        } finally {
            PullForegroundService.stop(context)
            cancelledRequests.remove(requestId)
            lastProgressReport.remove(requestId)
        }
    }

    internal fun isCancelled(requestId: String): Boolean = isStopped(requestId)

    private fun isStopped(requestId: String): Boolean = cancelledRequests[requestId] == true

    /** Throttled live progress so the PC can render a progress dock. */
    private fun reportProgress(requestId: String, doneFiles: Int, totalFiles: Int, sentBytes: Long, totalBytes: Long, currentFile: String) {
        val now = System.currentTimeMillis()
        val last = lastProgressReport.getOrPut(requestId) { AtomicLong(0L) }
        if (sentBytes < totalBytes && now - last.get() < NetConfig.UI_THROTTLE_MS) return
        last.set(now)
        send(
            ProtocolEnvelope.envelopeOf(MessageTypes.PULL_PROGRESS) {
            put(FieldNames.REQUEST_ID, requestId)
            put("doneFiles", doneFiles)
            put("totalFiles", totalFiles)
            put("sentBytes", sentBytes)
            put("totalBytes", totalBytes)
            put("currentFile", currentFile)
            put("state", "running")
        },
        )
    }

    private fun sendPullReply(requestId: String, saved: List<String>, failed: List<Pair<String, String>>, cancelled: Boolean) {
        cancelledRequests.remove(requestId)
        lastProgressReport.remove(requestId)
        PullForegroundService.stop(context)
        // Final progress frame so the PC can close the dock with the terminal state.
        send(
            ProtocolEnvelope.envelopeOf(MessageTypes.PULL_PROGRESS) {
            put(FieldNames.REQUEST_ID, requestId)
            put(
                "state",
                when {
                cancelled -> "cancelled"
                failed.isEmpty() -> "done"
                else -> "failed"
            },
            )
            put("doneFiles", saved.size)
            put("totalFiles", saved.size + failed.size)
        },
        )
        send(
            ProtocolEnvelope.envelopeOf(MessageTypes.PULL_REPLY) {
            put(FieldNames.REQUEST_ID, requestId)
            put("success", failed.isEmpty() && !cancelled)
            put("cancelled", cancelled)
            putJsonObject("saved") { saved.forEach { put(it, true) } }
            putJsonObject("failed") { failed.forEach { put(it.first, it.second) } }
        },
        )
    }

    /** SAF display name for a file, falling back to the name the PC provided, sanitized against traversal and blanks. */
    internal fun resolveName(f: PullFileDto2): String {
        val raw = runCatching {
            context.contentResolver.query(f.uri.toUri(), null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (n >= 0) c.getString(n) ?: f.name else f.name
                } else {
                    f.name
                }
            } ?: f.name
        }.getOrNull() ?: f.name
        return sanitizeName(raw)
    }

    internal fun sanitizeName(name: String): String {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return "unnamed_file"
        val base = trimmed.substringAfterLast('/').substringAfterLast('\\').trim()
        if (base.isEmpty()) return "unnamed_file"
        val scrubbed = base.replace(Regex("[\\\\/:*?\"<>|\\x00-\\x1F]"), "_").trimEnd(' ', '.')
        return scrubbed.ifEmpty { "unnamed_file" }
    }

    private suspend fun replyGrant(requestId: String) {
        // Open the SAF picker and wait for the user to pick (or cancel) a folder.
        val deferred = SharedFolderGrantState.register()
        SafStorage.promptForSharedFolderGrant(context)
        val granted = withTimeoutOrNull(NetConfig.GRANT_WAIT_MS.milliseconds) { deferred.await() }
        val name = granted?.name ?: ""
        val uri = granted?.uri ?: ""
        send(
            ProtocolEnvelope.envelopeOf(MessageTypes.GRANT_REPLY) {
            put(FieldNames.REQUEST_ID, requestId)
            put("granted", granted != null)
            put("name", name)
            put("uri", uri)
        },
        )
    }

    private fun send(message: String) {
        wsService.sendMessage(message)
    }

    private companion object {
        const val GRANT_WAIT_MS = NetConfig.GRANT_WAIT_MS
        const val MAX_CONCURRENT_UPLOADS = NetConfig.MAX_CONCURRENT_TRANSFERS
        const val MAX_FILE_RETRIES = NetConfig.MAX_FILE_RETRIES
        const val THUMB_SIZE = 128
        const val THUMB_MAX_BYTES = 512L * 1024L
        const val THUMB_CAP = 30
        val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif")
    }
}

/** Coordinates the SAF picker (opened in MainActivity) with the FileShare grant request. */
object SharedFolderGrantState {
    private val lock = Any()
    var pending: CompletableDeferred<SharedFolderDto?>? = null

    /** Registers a fresh deferred that the SAF picker completes when the user decides. */
    fun register(): CompletableDeferred<SharedFolderDto?> {
        val deferred = CompletableDeferred<SharedFolderDto?>()
        synchronized(lock) { pending = deferred }
        return deferred
    }

    /** The SAF picker returned; complete the pending request (null when cancelled). */
    fun complete(uri: Uri?, name: String) {
        synchronized(lock) {
            val dto = uri?.let { SharedFolderDto(name = name, uri = it.toString()) }
            pending?.complete(dto)
            pending = null
        }
    }
}

/** Resolved details for a file the PC wants pulled back. */
private data class FileMeta(val uri: String, val name: String, val size: Long)
