package com.dexstudios.dex.photos

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import com.dexstudios.dex.core.network.services.PhotoGalleryService
import com.dexstudios.dex.core.network.services.PhotoThumbBatchCodec
import com.dexstudios.dex.core.network.services.PhotoThumbEntry
import com.dexstudios.dex.core.protocol.MessageTypes
import com.dexstudios.dex.core.protocol.PhotoItemPayload
import com.dexstudios.dex.core.protocol.PhotosListReplyPayload
import com.dexstudios.dex.core.protocol.PhotosListRequestPayload
import com.dexstudios.dex.core.protocol.PhotosThumbsRequestPayload
import com.dexstudios.dex.core.protocol.ProtocolEnvelope
import com.dexstudios.dex.network.ClientEngine
import com.dexstudios.dex.network.WebSocketClientService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.io.InputStream

/** Abstraction over Android MediaStore queries so [PhonePhotoProvider] is fully unit-testable. */
interface PhotoMediaSource {
    suspend fun queryPage(album: String?, offset: Int, limit: Int): List<PhotoItemPayload>

    suspend fun loadThumbnailJpeg(mediaId: String, thumbSizePx: Int): PhotoThumbEntry?

    fun openOriginalStream(mediaId: String): Pair<PhotoItemPayload, InputStream>?
}

/**
 * Play-Store-compliant Android MediaStore Camera Roll provider (Phase 6):
 * - Paged MediaStore queries for All, Camera (`DCIM/Camera`), Screenshots, and user albums.
 * - Live [ContentObserver] watching Images & Video MediaStore URIs with debounce for new-photo alerts.
 * - Parallel EXIF-orientation-normalized JPEG thumbnail generation encoded via [PhotoThumbBatchCodec].
 * - Full-resolution original streaming with strict `mediaId` validation.
 */
class PhonePhotoProvider(
    private val context: Context,
    private val webSocketClientService: WebSocketClientService,
    private val clientEngine: ClientEngine,
    private val photoGalleryService: PhotoGalleryService,
    private val mediaSource: PhotoMediaSource = AndroidMediaStorePhotoSource(context),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _mediaChangedEvents = MutableSharedFlow<Long>(extraBufferCapacity = 8)
    val mediaChangedEvents: SharedFlow<Long> = _mediaChangedEvents.asSharedFlow()

    private var observerRegistered = false
    private var debounceJob: Job? = null

    private val contentObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            debounceJob?.cancel()
            debounceJob = scope.launch {
                delay(NEW_MEDIA_DEBOUNCE_MS)
                _mediaChangedEvents.tryEmit(System.currentTimeMillis())
            }
        }
    }

    fun startObserving() {
        if (observerRegistered) return
        runCatching {
            val cr = context.contentResolver
            cr.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, contentObserver)
            cr.registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, contentObserver)
            observerRegistered = true
            Timber.i("PhonePhotoProvider: MediaStore ContentObserver registered")
        }.onFailure {
            Timber.w(it, "PhonePhotoProvider: unable to register ContentObserver")
        }
    }

    fun stopObserving() {
        if (!observerRegistered) return
        debounceJob?.cancel()
        runCatching { context.contentResolver.unregisterContentObserver(contentObserver) }
        observerRegistered = false
    }

    /** Handles an inbound `photos-list` request from a trusted PC and replies with `photos-list-reply`. */
    suspend fun handlePhotosListRequest(senderFingerprint: String, request: PhotosListRequestPayload): PhotosListReplyPayload {
        val offset = parseCursorOffset(request.cursor)
        val clampedLimit = request.limit.coerceIn(1, MAX_PAGE_LIMIT)
        // Fetch one extra item to determine whether a next page exists.
        val raw = mediaSource.queryPage(album = request.album, offset = offset, limit = clampedLimit + 1)
        val hasMore = raw.size > clampedLimit
        val pageItems = if (hasMore) raw.take(clampedLimit) else raw
        val nextCursor = if (hasMore) (offset + clampedLimit).toString() else null

        val reply = PhotosListReplyPayload(
            requestId = request.requestId,
            items = pageItems,
            nextCursor = nextCursor,
        )
        val frame = ProtocolEnvelope.envelopeOfPayload(MessageTypes.PHOTOS_LIST_REPLY, reply)
        webSocketClientService.sendTrustedMessage(frame)
        return reply
    }

    /**
     * Generates EXIF-normalized JPEG thumbnails in parallel for [request] and encodes them
     * into DeX's canonical `application/x-dex-photo-thumbs` batch binary format.
     */
    suspend fun buildThumbnailBatch(request: PhotosThumbsRequestPayload): ByteArray = coroutineScope {
        val sizePx = request.thumbSizePx.coerceIn(64, 1024)
        val safeIds = request.mediaIds.filter(::isSafeNumericMediaId).distinct().take(MAX_THUMB_BATCH)
        val semaphore = Semaphore(MAX_CONCURRENT_THUMBS)

        val entries = safeIds.map { mediaId ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    runCatching { mediaSource.loadThumbnailJpeg(mediaId, sizePx) }.getOrNull()
                }
            }
        }.awaitAll().filterNotNull()

        PhotoThumbBatchCodec.encode(entries)
    }

    /** Handles an inbound `photos-thumbs` request and streams the batch to the connected PC. */
    suspend fun handleThumbsRequest(senderFingerprint: String, request: PhotosThumbsRequestPayload): Boolean {
        if (!webSocketClientService.isSessionTrusted) return false
        val payload = buildThumbnailBatch(request)
        if (payload.isEmpty()) return false

        val ip = webSocketClientService.connectedIp ?: return false
        val port = webSocketClientService.connectedPort
        val path = request.quicStreamPath?.takeIf { it.startsWith("/api/dex/photos/thumbs/") }
            ?: "/api/dex/photos/thumbs/${request.requestId}"
        val token = clientEngine.authToken(senderFingerprint, null, null)
        return clientEngine.uploadPhotoThumbBatch(ip, port, path, payload, token)
    }

    /** Opens an original photo/video stream for a validated numeric `mediaId`. */
    fun openOriginal(mediaId: String): Pair<PhotoItemPayload, InputStream>? {
        if (!isSafeNumericMediaId(mediaId)) {
            Timber.w("PhonePhotoProvider: rejected invalid mediaId=%s", mediaId)
            return null
        }
        return mediaSource.openOriginalStream(mediaId)
    }

    /** Queries recent photos/videos for Auto Photo Backup scanning. */
    suspend fun queryAllRecentForBackup(limit: Int = 200, offset: Int = 0): List<PhotoItemPayload> =
        mediaSource.queryPage(album = null, offset = offset, limit = limit.coerceIn(1, 500))

    companion object {
        const val MAX_PAGE_LIMIT = 200
        const val MAX_THUMB_BATCH = 64
        const val MAX_CONCURRENT_THUMBS = 4
        private const val NEW_MEDIA_DEBOUNCE_MS = 2_000L

        internal fun parseCursorOffset(cursor: String?): Int = cursor?.trim()?.toIntOrNull()?.coerceAtLeast(0) ?: 0

        internal fun isSafeNumericMediaId(mediaId: String): Boolean =
            mediaId.isNotEmpty() && mediaId.length <= 24 && mediaId.all { it.isDigit() }

        /** Rotates [bitmap] according to EXIF orientation degrees (0 / 90 / 180 / 270). */
        internal fun applyExifRotation(bitmap: Bitmap, orientationDegrees: Int): Bitmap {
            val normalized = ((orientationDegrees % 360) + 360) % 360
            if (normalized == 0) return bitmap
            val matrix = Matrix().apply { postRotate(normalized.toFloat()) }
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated !== bitmap) {
                bitmap.recycle()
            }
            return rotated
        }
    }
}

/** Live Android [ContentResolver] / [MediaStore] implementation of [PhotoMediaSource]. */
class AndroidMediaStorePhotoSource(private val context: Context) : PhotoMediaSource {

    override suspend fun queryPage(album: String?, offset: Int, limit: Int): List<PhotoItemPayload> = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val uri = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.WIDTH,
            MediaStore.MediaColumns.HEIGHT,
            MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
            MediaStore.MediaColumns.ORIENTATION,
            MediaStore.MediaColumns.DURATION,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
        )

        val whereParts = mutableListOf(
            "(${MediaStore.Files.FileColumns.MEDIA_TYPE} = ? OR ${MediaStore.Files.FileColumns.MEDIA_TYPE} = ?)",
        )
        val whereArgs = mutableListOf(
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
        )

        val normalizedAlbum = album?.trim()?.takeIf { it.isNotEmpty() && !it.equals("all", ignoreCase = true) }
        if (normalizedAlbum != null) {
            whereParts.add("${MediaStore.MediaColumns.BUCKET_DISPLAY_NAME} = ?")
            whereArgs.add(normalizedAlbum)
        }

        val selection = whereParts.joinToString(" AND ")
        val sortOrder = "${MediaStore.MediaColumns.DATE_TAKEN} DESC, ${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
        val results = mutableListOf<PhotoItemPayload>()

        runCatching {
            resolver.query(uri, projection, selection, whereArgs.toTypedArray(), sortOrder)?.use { cursor ->
                if (!cursor.moveToPosition(offset)) return@use
                val idIdx = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val nameIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                val sizeIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val wIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.WIDTH)
                val hIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.HEIGHT)
                val takenIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_TAKEN)
                val modIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
                val bucketIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
                val orientIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.ORIENTATION)
                val durIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DURATION)

                var count = 0
                while (count < limit) {
                    val id = cursor.getLong(idIdx)
                    val name = cursor.getString(nameIdx) ?: "media_$id"
                    val mime = cursor.getString(mimeIdx) ?: "image/jpeg"
                    val size = cursor.getLong(sizeIdx).coerceAtLeast(0L)
                    val w = cursor.getInt(wIdx).coerceAtLeast(0)
                    val h = cursor.getInt(hIdx).coerceAtLeast(0)
                    val modMs = cursor.getLong(modIdx).coerceAtLeast(0L) * 1000L
                    val takenMs = cursor.getLong(takenIdx).takeIf { it > 0L } ?: modMs
                    val bucket = cursor.getString(bucketIdx)
                    val orient = cursor.getInt(orientIdx)
                    val duration = cursor.getLong(durIdx).takeIf { it > 0L }

                    results.add(
                        PhotoItemPayload(
                            mediaId = id.toString(),
                            fileName = name,
                            mimeType = mime,
                            size = size,
                            width = w,
                            height = h,
                            takenAtMs = takenMs,
                            modifiedAtMs = modMs,
                            album = bucket,
                            orientation = orient,
                            durationMs = duration,
                        ),
                    )
                    count++
                    if (!cursor.moveToNext()) break
                }
            }
        }.onFailure {
            Timber.w(it, "AndroidMediaStorePhotoSource: queryPage failed")
        }
        results
    }

    override suspend fun loadThumbnailJpeg(mediaId: String, thumbSizePx: Int): PhotoThumbEntry? = withContext(Dispatchers.IO) {
        val numericId = mediaId.toLongOrNull() ?: return@withContext null
        val item = querySingleItem(numericId) ?: return@withContext null
        val contentUri = contentUriFor(numericId, item.mimeType)

        val rawBitmap = runCatching {
            context.contentResolver.loadThumbnail(contentUri, android.util.Size(thumbSizePx, thumbSizePx), null)
        }.getOrNull() ?: decodeScaledFallback(contentUri, thumbSizePx, item.orientation) ?: return@withContext null

        val out = ByteArrayOutputStream()
        rawBitmap.compress(Bitmap.CompressFormat.JPEG, 78, out)
        val width = rawBitmap.width
        val height = rawBitmap.height
        rawBitmap.recycle()

        PhotoThumbEntry(
            mediaId = mediaId,
            width = width,
            height = height,
            mimeType = "image/jpeg",
            bytes = out.toByteArray(),
        )
    }

    override fun openOriginalStream(mediaId: String): Pair<PhotoItemPayload, InputStream>? {
        val numericId = mediaId.toLongOrNull() ?: return null
        val item = querySingleItem(numericId) ?: return null
        val uri = contentUriFor(numericId, item.mimeType)
        val stream = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull() ?: return null
        return item to stream
    }

    private fun querySingleItem(id: Long): PhotoItemPayload? {
        val uri = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.WIDTH,
            MediaStore.MediaColumns.HEIGHT,
            MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
            MediaStore.MediaColumns.ORIENTATION,
            MediaStore.MediaColumns.DURATION,
        )
        return runCatching {
            context.contentResolver.query(
                uri,
                projection,
                "${MediaStore.Files.FileColumns._ID} = ?",
                arrayOf(id.toString()),
                null,
            )?.use { c ->
                if (!c.moveToFirst()) return@use null
                val modMs = c.getLong(6).coerceAtLeast(0L) * 1000L
                val takenMs = c.getLong(5).takeIf { it > 0L } ?: modMs
                PhotoItemPayload(
                    mediaId = id.toString(),
                    fileName = c.getString(0) ?: "media_$id",
                    mimeType = c.getString(1) ?: "image/jpeg",
                    size = c.getLong(2).coerceAtLeast(0L),
                    width = c.getInt(3).coerceAtLeast(0),
                    height = c.getInt(4).coerceAtLeast(0),
                    takenAtMs = takenMs,
                    modifiedAtMs = modMs,
                    album = c.getString(7),
                    orientation = c.getInt(8),
                    durationMs = c.getLong(9).takeIf { it > 0L },
                )
            }
        }.getOrNull()
    }

    private fun contentUriFor(id: Long, mimeType: String): Uri {
        val base = if (mimeType.startsWith("video/", ignoreCase = true)) {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        return ContentUris.withAppendedId(base, id)
    }

    private fun decodeScaledFallback(uri: Uri, targetPx: Int, orientation: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= targetPx && bounds.outHeight / (sample * 2) >= targetPx) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            ?: return null
        PhonePhotoProvider.applyExifRotation(decoded, orientation)
    }.getOrNull()
}
