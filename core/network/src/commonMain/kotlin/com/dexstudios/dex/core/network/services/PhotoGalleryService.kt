package com.dexstudios.dex.core.network.services

import co.touchlab.kermit.Logger
import com.dexstudios.dex.core.network.DeXPorts
import com.dexstudios.dex.core.network.HashUtils
import com.dexstudios.dex.core.protocol.MessageTypes
import com.dexstudios.dex.core.protocol.PhotoItemPayload
import com.dexstudios.dex.core.protocol.PhotosListReplyPayload
import com.dexstudios.dex.core.protocol.PhotosListRequestPayload
import com.dexstudios.dex.core.protocol.PhotosThumbsRequestPayload
import com.dexstudios.dex.core.protocol.ProtocolEnvelope
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.readRawBytes
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** Decoded thumbnail entry from a batch `application/x-dex-photo-thumbs` binary stream. */
data class PhotoThumbEntry(val mediaId: String, val width: Int, val height: Int, val mimeType: String, val bytes: ByteArray) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PhotoThumbEntry) return false
        return mediaId == other.mediaId && width == other.width && height == other.height && mimeType == other.mimeType && bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int {
        var result = mediaId.hashCode()
        result = 31 * result + width
        result = 31 * result + height
        result = 31 * result + mimeType.hashCode()
        result = 31 * result + bytes.contentHashCode()
        return result
    }
}

/**
 * Binary decoder/encoder for DeX's `application/x-dex-photo-thumbs` batch thumbnail stream
 * matching `native/dex-quic/src/stream_codec.rs` verbatim.
 */
object PhotoThumbBatchCodec {
    const val CONTENT_TYPE = "application/x-dex-photo-thumbs"
    private const val MAX_THUMB_BYTES = 4 * 1024 * 1024

    fun encode(entries: List<PhotoThumbEntry>): ByteArray {
        val out = mutableListOf<Byte>()
        for (entry in entries) {
            val idBytes = entry.mediaId.encodeToByteArray()
            require(idBytes.isNotEmpty() && idBytes.size <= 0xFFFF) { "invalid mediaId length" }
            require(entry.bytes.size <= MAX_THUMB_BYTES) { "thumbnail exceeds 4 MiB limit" }
            out.add(((idBytes.size ushr 8) and 0xFF).toByte())
            out.add((idBytes.size and 0xFF).toByte())
            idBytes.forEach { out.add(it) }
            out.add(((entry.width ushr 8) and 0xFF).toByte())
            out.add((entry.width and 0xFF).toByte())
            out.add(((entry.height ushr 8) and 0xFF).toByte())
            out.add((entry.height and 0xFF).toByte())
            val mimeCode = when (entry.mimeType.lowercase()) {
                "image/webp" -> 2
                "image/png" -> 3
                else -> 1
            }
            out.add(mimeCode.toByte())
            out.add(0)
            val len = entry.bytes.size
            out.add(((len ushr 24) and 0xFF).toByte())
            out.add(((len ushr 16) and 0xFF).toByte())
            out.add(((len ushr 8) and 0xFF).toByte())
            out.add((len and 0xFF).toByte())
            entry.bytes.forEach { out.add(it) }
        }
        // End-of-batch sentinel (0x0000)
        out.add(0)
        out.add(0)
        return out.toByteArray()
    }

    fun decode(payload: ByteArray): List<PhotoThumbEntry> {
        val result = mutableListOf<PhotoThumbEntry>()
        var pos = 0
        while (pos + 2 <= payload.size) {
            val idLen = ((payload[pos].toInt() and 0xFF) shl 8) or (payload[pos + 1].toInt() and 0xFF)
            pos += 2
            if (idLen == 0) break
            if (pos + idLen + 10 > payload.size) break
            val mediaId = payload.decodeToString(pos, pos + idLen)
            pos += idLen
            val width = ((payload[pos].toInt() and 0xFF) shl 8) or (payload[pos + 1].toInt() and 0xFF)
            val height = ((payload[pos + 2].toInt() and 0xFF) shl 8) or (payload[pos + 3].toInt() and 0xFF)
            val mimeType = when (payload[pos + 4].toInt() and 0xFF) {
                2 -> "image/webp"
                3 -> "image/png"
                else -> "image/jpeg"
            }
            val dataLen = ((payload[pos + 6].toInt() and 0xFF) shl 24) or
                ((payload[pos + 7].toInt() and 0xFF) shl 16) or
                ((payload[pos + 8].toInt() and 0xFF) shl 8) or
                (payload[pos + 9].toInt() and 0xFF)
            pos += 10
            if (dataLen < 0 || dataLen > MAX_THUMB_BYTES || pos + dataLen > payload.size) break
            val data = payload.copyOfRange(pos, pos + dataLen)
            pos += dataLen
            result.add(PhotoThumbEntry(mediaId = mediaId, width = width, height = height, mimeType = mimeType, bytes = data))
        }
        return result
    }
}

/**
 * PC Camera Roll & Photo Gallery service (Phase 6):
 * - Coordinates `photos-list` / `photos-list-reply` / `photos-thumbs` over trusted `/ws`.
 * - Streams thumbnail batches (`application/x-dex-photo-thumbs`) and full-resolution originals
 *   over HTTP/3 QUIC (via optional [quicBatchFetcher]) with HTTPS fallback via [httpClient].
 * - Exposes live `StateFlow`s for the Desktop Camera Roll grid and inbound request streams
 *   for the Android MediaStore responder.
 */
class PhotoGalleryService(private val httpClient: HttpClient? = null, private val requestTimeoutMillis: Long = DEFAULT_REQUEST_TIMEOUT_MS) {
    /** Outbound WS sender targeting [targetFingerprint]. */
    @Volatile
    var outboundSender: (suspend (targetFingerprint: String, envelopeJson: String) -> Boolean)? = null

    /** Optional QUIC HTTP/3 fetcher returning raw response bytes for a path on `(ip, quicPort, path, bearer)`. */
    @Volatile
    var quicFetcher: (suspend (ip: String, quicPort: Int, path: String, bearerToken: String?) -> ByteArray?)? = null

    private val pendingMutex = Mutex()
    private val pendingListRequests = LinkedHashMap<String, CompletableDeferred<PhotosListReplyPayload>>()

    private val _photos = MutableStateFlow<List<PhotoItemPayload>>(emptyList())
    val photos: StateFlow<List<PhotoItemPayload>> = _photos.asStateFlow()

    private val _albums = MutableStateFlow<List<String>>(emptyList())
    val albums: StateFlow<List<String>> = _albums.asStateFlow()

    private val _nextCursor = MutableStateFlow<String?>(null)
    val nextCursor: StateFlow<String?> = _nextCursor.asStateFlow()

    private val _thumbnails = MutableStateFlow<Map<String, PhotoThumbEntry>>(emptyMap())
    val thumbnails: StateFlow<Map<String, PhotoThumbEntry>> = _thumbnails.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _inboundListRequests = MutableSharedFlow<Pair<String, PhotosListRequestPayload>>(extraBufferCapacity = 16)
    val inboundListRequests: SharedFlow<Pair<String, PhotosListRequestPayload>> = _inboundListRequests.asSharedFlow()

    private val _inboundThumbsRequests = MutableSharedFlow<Pair<String, PhotosThumbsRequestPayload>>(extraBufferCapacity = 16)
    val inboundThumbsRequests: SharedFlow<Pair<String, PhotosThumbsRequestPayload>> = _inboundThumbsRequests.asSharedFlow()

    /** Requests one page of Camera Roll items from a trusted peer over `/ws`. */
    suspend fun listPhotos(targetFingerprint: String, album: String? = null, cursor: String? = null, limit: Int = 60, append: Boolean = false): PhotosListReplyPayload? {
        if (targetFingerprint.isBlank()) return null
        val reqId = HashUtils.generateUUID()
        val deferred = CompletableDeferred<PhotosListReplyPayload>()
        pendingMutex.withLock { pendingListRequests[reqId] = deferred }

        val req = PhotosListRequestPayload(
            requestId = reqId,
            album = album,
            cursor = cursor,
            limit = limit.coerceIn(1, 200),
        )
        val frame = ProtocolEnvelope.envelopeOfPayload(MessageTypes.PHOTOS_LIST, req)
        _isLoading.value = true
        return try {
            val sent = outboundSender?.invoke(targetFingerprint, frame) == true
            if (!sent) {
                pendingMutex.withLock { pendingListRequests.remove(reqId) }
                return null
            }
            val reply = withTimeoutOrNull(requestTimeoutMillis) { deferred.await() }
            if (reply != null) {
                _photos.update { existing ->
                    if (append) {
                        val existingIds = existing.map { it.mediaId }.toHashSet()
                        existing + reply.items.filterNot { it.mediaId in existingIds }
                    } else {
                        reply.items
                    }
                }
                _nextCursor.value = reply.nextCursor
                val discoveredAlbums = _photos.value.mapNotNull { it.album?.takeIf { a -> a.isNotBlank() } }.distinct().sorted()
                if (discoveredAlbums.isNotEmpty()) {
                    _albums.value = discoveredAlbums
                }
            }
            reply
        } finally {
            pendingMutex.withLock { pendingListRequests.remove(reqId) }
            _isLoading.value = false
        }
    }

    /** Completes a pending `photos-list` request when `photos-list-reply` arrives from a trusted peer. */
    suspend fun handlePhotosListReply(payload: PhotosListReplyPayload) {
        val deferred = pendingMutex.withLock { pendingListRequests.remove(payload.requestId) }
        deferred?.complete(payload)
    }

    /** Phone/responder hook: receives an inbound `photos-list` query. */
    fun handleInboundListRequest(senderFingerprint: String, payload: PhotosListRequestPayload) {
        _inboundListRequests.tryEmit(senderFingerprint to payload)
    }

    /** Phone/responder helper: sends a `photos-list-reply` over trusted WS. */
    suspend fun sendPhotosListReply(targetFingerprint: String, reply: PhotosListReplyPayload): Boolean {
        val frame = ProtocolEnvelope.envelopeOfPayload(MessageTypes.PHOTOS_LIST_REPLY, reply)
        return outboundSender?.invoke(targetFingerprint, frame) == true
    }

    /** Phone/responder hook: receives an inbound `photos-thumbs` batch request. */
    fun handleInboundThumbsRequest(senderFingerprint: String, payload: PhotosThumbsRequestPayload) {
        _inboundThumbsRequests.tryEmit(senderFingerprint to payload)
    }

    /** Sends a `photos-thumbs` batch request over trusted WS and returns the request/batch ID. */
    suspend fun requestThumbnails(targetFingerprint: String, mediaIds: List<String>, thumbSizePx: Int = 256, quicStreamPort: Int? = DeXPorts.QUIC, quicStreamPath: String? = null): String? {
        if (targetFingerprint.isBlank() || mediaIds.isEmpty()) return null
        val reqId = HashUtils.generateUUID()
        val path = quicStreamPath ?: "/api/dex/photos/thumbs/$reqId"
        val payload = PhotosThumbsRequestPayload(
            requestId = reqId,
            mediaIds = mediaIds,
            thumbSizePx = thumbSizePx.coerceIn(64, 1024),
            quicStreamPort = quicStreamPort,
            quicStreamPath = path,
        )
        val frame = ProtocolEnvelope.envelopeOfPayload(MessageTypes.PHOTOS_THUMBS, payload)
        return if (outboundSender?.invoke(targetFingerprint, frame) == true) reqId else null
    }

    /**
     * Fetches a binary thumbnail batch from `/api/dex/photos/thumbs/<batchId>` via QUIC first
     * (when [quicFetcher] is wired) with authenticated HTTPS fallback via [httpClient].
     */
    suspend fun fetchThumbnailBatch(peerIp: String, httpsPort: Int = DeXPorts.HTTPS, quicPort: Int = DeXPorts.QUIC, streamPath: String, bearerToken: String?): List<PhotoThumbEntry> {
        val normalizedPath = if (streamPath.startsWith("/")) streamPath else "/$streamPath"
        if (!isSafeGalleryPath(normalizedPath)) {
            Logger.w("[PhotoGallery] Rejected unsafe thumbnail stream path: $normalizedPath")
            return emptyList()
        }
        val raw = runCatching {
            quicFetcher?.invoke(peerIp, quicPort, normalizedPath, bearerToken)
        }.getOrNull() ?: fetchViaHttps(peerIp, httpsPort, normalizedPath, bearerToken) ?: return emptyList()

        val entries = PhotoThumbBatchCodec.decode(raw)
        if (entries.isNotEmpty()) {
            _thumbnails.update { current ->
                val updated = LinkedHashMap(current)
                for (entry in entries) {
                    if (updated.size >= MAX_CACHED_THUMBS && entry.mediaId !in updated) {
                        updated.keys.firstOrNull()?.let { updated.remove(it) }
                    }
                    updated[entry.mediaId] = entry
                }
                updated
            }
        }
        return entries
    }

    /** Downloads a full-resolution photo or video over QUIC (preferred) or authenticated HTTPS. */
    suspend fun fetchOriginalPhoto(peerIp: String, httpsPort: Int = DeXPorts.HTTPS, quicPort: Int = DeXPorts.QUIC, mediaId: String, bearerToken: String?): ByteArray? {
        if (peerIp.isBlank() || !isSafeMediaId(mediaId)) return null
        val path = "/api/dex/photos/original/$mediaId"
        return runCatching {
            quicFetcher?.invoke(peerIp, quicPort, path, bearerToken)
        }.getOrNull() ?: fetchViaHttps(peerIp, httpsPort, path, bearerToken)
    }

    private fun isSafeMediaId(mediaId: String): Boolean {
        if (mediaId.isEmpty() || mediaId == "." || mediaId == "..") return false
        if (mediaId.contains("..") || mediaId.contains('/') || mediaId.contains('\\') ||
            mediaId.contains('%') || mediaId.contains('?') || mediaId.contains('#')
        ) {
            return false
        }
        return mediaId.none { it.code <= 0x20 || it.code == 0x7F }
    }

    private fun isSafeGalleryPath(path: String): Boolean {
        if (!path.startsWith("/api/dex/photos/")) return false
        val lower = path.lowercase()
        if (lower.contains("..") || lower.contains('\\') ||
            lower.contains("%2e") || lower.contains("%2f") || lower.contains("%5c") || lower.contains("%00") ||
            lower.contains('?') || lower.contains('#')
        ) {
            return false
        }
        return path.none { it.code <= 0x20 || it.code == 0x7F }
    }

    private suspend fun fetchViaHttps(peerIp: String, port: Int, path: String, bearerToken: String?): ByteArray? {
        val client = httpClient ?: return null
        val timeoutMs = this@PhotoGalleryService.requestTimeoutMillis
        return runCatching {
            val response = client.get("https://$peerIp:$port$path") {
                if (!bearerToken.isNullOrBlank()) {
                    header(HttpHeaders.Authorization, "Bearer $bearerToken")
                }
                timeout { requestTimeoutMillis = timeoutMs }
            }
            if (response.status.isSuccess()) response.readRawBytes() else null
        }.onFailure {
            Logger.w("[PhotoGallery] HTTPS fetch failed for $path: ${it.message}")
        }.getOrNull()
    }

    fun clearCache() {
        _photos.value = emptyList()
        _albums.value = emptyList()
        _nextCursor.value = null
        _thumbnails.value = emptyMap()
    }

    companion object {
        const val DEFAULT_REQUEST_TIMEOUT_MS = 25_000L
        private const val MAX_CACHED_THUMBS = 512
    }
}
