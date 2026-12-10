package com.dexstudios.dex.window.components

import com.dexstudios.dex.auth.AuthState
import com.dexstudios.dex.core.data.DataStorePhotoBackupIndexStorage
import com.dexstudios.dex.core.data.PhotoBackupPrefs
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.entitlement.GatedFeature
import com.dexstudios.dex.core.domain.photos.PhotoBackupPlanner
import com.dexstudios.dex.core.network.ClientEngine
import com.dexstudios.dex.core.network.DeXPorts
import com.dexstudios.dex.core.network.DiscoveredDevice
import com.dexstudios.dex.core.network.DiscoveryEngine
import com.dexstudios.dex.core.network.server.ReceiveStorage
import com.dexstudios.dex.core.network.server.WebSocketConnectionManager
import com.dexstudios.dex.core.network.services.DesktopPhotoBackupFileWriter
import com.dexstudios.dex.core.network.services.PhotoBackupProgress
import com.dexstudios.dex.core.network.services.PhotoBackupService
import com.dexstudios.dex.core.network.services.PhotoGalleryService
import com.dexstudios.dex.core.network.services.PhotoThumbEntry
import com.dexstudios.dex.core.protocol.PhotoBackupEntryPayload
import com.dexstudios.dex.core.protocol.PhotoItemPayload
import com.dexstudios.dex.core.protocol.PhotosBackupManifestPayload
import com.dexstudios.dex.platform.DesktopClipboardBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/** Tabs inside the PC Camera Roll & Auto Photo Backup panel. */
enum class PhotosPanelTab(val label: String) {
    CAMERA_ROLL("Camera Roll"),
    AUTO_BACKUP("Auto Backup"),
}

/**
 * Pure Kotlin controller for PC Camera Roll & Auto Photo Backup (Deliverable 5).
 *
 * Handles:
 * - Album filtering (`All`, `Camera`, `Screenshots`, plus discovered albums)
 * - Paged `PhotoGalleryService.listPhotos` + thumbnail batch fetches
 * - Full-res lightbox loading & saving to Downloads / copying to PC clipboard
 * - Staging local photo files for native OS drag-out ([FileListTransferable])
 * - Pro-gated Auto Photo Backup configuration & manual Backup Now triggering
 */
class PhotosController(
    private val photoGalleryService: PhotoGalleryService,
    private val photoBackupService: PhotoBackupService,
    private val featureGate: FeatureGate,
    private val discoveryEngine: DiscoveryEngine,
    private val clientEngine: ClientEngine,
    private val backupIndexStorage: DataStorePhotoBackupIndexStorage? = null,
    private val clipboardBridge: DesktopClipboardBridge = DesktopClipboardBridge(),
    private val cacheDir: File = defaultCameraRollCacheDir(),
    private val isPeerConnectedFn: (String) -> Boolean = { WebSocketConnectionManager.isConnected(it) },
) {
    private val _activeTab = MutableStateFlow(PhotosPanelTab.CAMERA_ROLL)
    val activeTab: StateFlow<PhotosPanelTab> = _activeTab.asStateFlow()

    private val _selectedAlbum = MutableStateFlow(ALBUM_ALL)
    val selectedAlbum: StateFlow<String> = _selectedAlbum.asStateFlow()

    private val _lightboxPhoto = MutableStateFlow<PhotoItemPayload?>(null)
    val lightboxPhoto: StateFlow<PhotoItemPayload?> = _lightboxPhoto.asStateFlow()

    private val _lightboxBytes = MutableStateFlow<ByteArray?>(null)
    val lightboxBytes: StateFlow<ByteArray?> = _lightboxBytes.asStateFlow()

    private val _isLoadingLightbox = MutableStateFlow(false)
    val isLoadingLightbox: StateFlow<Boolean> = _isLoadingLightbox.asStateFlow()

    private val _backedUpCount = MutableStateFlow(0)
    val backedUpCount: StateFlow<Int> = _backedUpCount.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    val photos: StateFlow<List<PhotoItemPayload>> get() = photoGalleryService.photos
    val albums: StateFlow<List<String>> get() = photoGalleryService.albums
    val thumbnails: StateFlow<Map<String, PhotoThumbEntry>> get() = photoGalleryService.thumbnails
    val isLoading: StateFlow<Boolean> get() = photoGalleryService.isLoading
    val nextCursor: StateFlow<String?> get() = photoGalleryService.nextCursor

    val backupPrefs: StateFlow<PhotoBackupPrefs> get() = photoBackupService.prefs
    val backupProgress: StateFlow<PhotoBackupProgress> get() = photoBackupService.progress
    val entitlement get() = featureGate.entitlementFlow

    val isAutoBackupAllowed: Boolean
        get() = featureGate.isAllowed(GatedFeature.AUTO_PHOTO_BACKUP)

    fun selectTab(tab: PhotosPanelTab) {
        _activeTab.value = tab
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    /** Returns canonical album chips: `All`, `Camera`, `Screenshots`, plus any discovered phone albums. */
    fun albumChips(discoveredAlbums: List<String> = photoGalleryService.albums.value): List<String> {
        val base = linkedSetOf(ALBUM_ALL, ALBUM_CAMERA, ALBUM_SCREENSHOTS)
        discoveredAlbums.filter { it.isNotBlank() }.forEach { base.add(it) }
        return base.toList()
    }

    /** Filters loaded photos by [album] client-side while also supporting server-side album queries. */
    fun filteredPhotos(
        allPhotos: List<PhotoItemPayload> = photoGalleryService.photos.value,
        album: String = _selectedAlbum.value,
    ): List<PhotoItemPayload> {
        if (album == ALBUM_ALL) return allPhotos
        return allPhotos.filter { item ->
            val itemAlbum = item.album.orEmpty()
            itemAlbum.equals(album, ignoreCase = true) ||
                (album == ALBUM_SCREENSHOTS && item.fileName.contains("screenshot", ignoreCase = true))
        }
    }

    /** Resolves the active connected paired phone (falling back to any discovered paired peer). */
    fun resolveActivePhone(): DiscoveredDevice? {
        val devices = discoveryEngine.devices.value
        val paired = AuthState.pairedFingerprints.value
        val connectedPaired = devices.values.firstOrNull { it.info.fingerprint in paired && isPeerConnectedFn(it.info.fingerprint) }
        return connectedPaired
            ?: devices.values.firstOrNull { it.info.fingerprint in paired }
            ?: devices.values.firstOrNull()
    }

    suspend fun refreshBackedUpCount() {
        val count = runCatching { backupIndexStorage?.allRecords()?.size ?: 0 }.getOrDefault(0)
        _backedUpCount.value = count
    }

    suspend fun loadCameraRoll(album: String = _selectedAlbum.value, append: Boolean = false): Boolean {
        _selectedAlbum.value = album
        val peer = resolveActivePhone()
        val fp = peer?.info?.fingerprint ?: AuthState.pairedFingerprints.value.firstOrNull { isPeerConnectedFn(it) }
        if (fp.isNullOrBlank()) {
            _statusMessage.value = "Connect your phone to browse its Camera Roll"
            return false
        }
        val queryAlbum = if (album == ALBUM_ALL) null else album
        val cursor = if (append) photoGalleryService.nextCursor.value else null
        val reply = photoGalleryService.listPhotos(
            targetFingerprint = fp,
            album = queryAlbum,
            cursor = cursor,
            limit = 60,
            append = append,
        )
        if (reply == null) {
            _statusMessage.value = "Waiting for phone to respond with Camera Roll"
            return false
        }

        // Request & fetch thumbnails for newly loaded items missing thumbnails
        val missingIds = reply.items.map { it.mediaId }.filter { it !in photoGalleryService.thumbnails.value }
        if (missingIds.isNotEmpty() && peer != null && peer.ip.isNotBlank()) {
            val reqId = photoGalleryService.requestThumbnails(
                targetFingerprint = fp,
                mediaIds = missingIds,
                thumbSizePx = 256,
                quicStreamPort = peer.info.quicPort.takeIf { it > 0 } ?: DeXPorts.QUIC,
            )
            if (reqId != null) {
                val token = clientEngine.authToken(peer.info.fingerprint, peer.info.identityHash, peer.info.googleSub)
                photoGalleryService.fetchThumbnailBatch(
                    peerIp = peer.ip,
                    httpsPort = peer.info.port.takeIf { it > 0 } ?: DeXPorts.HTTPS,
                    quicPort = peer.info.quicPort.takeIf { it > 0 } ?: DeXPorts.QUIC,
                    streamPath = "/api/dex/photos/thumbs/$reqId",
                    bearerToken = token,
                )
            }
        }
        return true
    }

    /** Opens [photo] in the full-resolution lightbox and fetches original bytes from the phone. */
    suspend fun openLightbox(photo: PhotoItemPayload) {
        _lightboxPhoto.value = photo
        _lightboxBytes.value = photoGalleryService.thumbnails.value[photo.mediaId]?.bytes
        _isLoadingLightbox.value = true
        try {
            val cachedFile = stagedFileFor(photo)
            if (cachedFile.isFile && cachedFile.length() == photo.size) {
                _lightboxBytes.value = cachedFile.readBytes()
                return
            }
            val peer = resolveActivePhone() ?: return
            val token = clientEngine.authToken(peer.info.fingerprint, peer.info.identityHash, peer.info.googleSub)
            val bytes = photoGalleryService.fetchOriginalPhoto(
                peerIp = peer.ip,
                httpsPort = peer.info.port.takeIf { it > 0 } ?: DeXPorts.HTTPS,
                quicPort = peer.info.quicPort.takeIf { it > 0 } ?: DeXPorts.QUIC,
                mediaId = photo.mediaId,
                bearerToken = token,
            )
            if (bytes != null && bytes.isNotEmpty()) {
                _lightboxBytes.value = bytes
                writeCacheFile(cachedFile, bytes)
            }
        } finally {
            _isLoadingLightbox.value = false
        }
    }

    fun closeLightbox() {
        _lightboxPhoto.value = null
        _lightboxBytes.value = null
        _isLoadingLightbox.value = false
    }

    /**
     * Returns a local staged [File] for native OS drag-out (`FileListTransferable`).
     * Uses cached original bytes if already downloaded, or stages the available thumbnail bytes
     * immediately so drag-and-drop into Explorer/Finder/Discord/Photoshop never fails with an empty list.
     */
    fun getOrStageDragFile(photo: PhotoItemPayload): File? {
        val target = stagedFileFor(photo)
        if (target.isFile && target.length() > 0L) return target
        val bytes = photoGalleryService.thumbnails.value[photo.mediaId]?.bytes ?: return null
        return if (writeCacheFile(target, bytes)) target else null
    }

    /** Downloads original bytes (if not already cached) and stages them locally for drag-out. */
    suspend fun prefetchForDrag(photo: PhotoItemPayload): File? {
        val target = stagedFileFor(photo)
        if (target.isFile && target.length() == photo.size) return target
        val peer = resolveActivePhone() ?: return getOrStageDragFile(photo)
        val token = clientEngine.authToken(peer.info.fingerprint, peer.info.identityHash, peer.info.googleSub)
        val bytes = photoGalleryService.fetchOriginalPhoto(
            peerIp = peer.ip,
            httpsPort = peer.info.port.takeIf { it > 0 } ?: DeXPorts.HTTPS,
            quicPort = peer.info.quicPort.takeIf { it > 0 } ?: DeXPorts.QUIC,
            mediaId = photo.mediaId,
            bearerToken = token,
        )
        if (bytes != null && bytes.isNotEmpty() && writeCacheFile(target, bytes)) {
            return target
        }
        return getOrStageDragFile(photo)
    }

    /** Saves the currently viewed lightbox photo non-destructively into `~/Downloads/DeX`. */
    fun saveLightboxToDownloads(): File? {
        val photo = _lightboxPhoto.value ?: return null
        val bytes = _lightboxBytes.value ?: return null
        val safeName = PhotoBackupPlanner.sanitizeFileName(photo.fileName)
        val downloadsDir = ReceiveStorage.downloadsDir()
        val dest = ReceiveStorage.firstFreeDestination(File(downloadsDir, safeName))
        val ok = runCatching {
            dest.writeBytes(bytes)
            true
        }.getOrDefault(false)
        _statusMessage.value = if (ok) "Saved ${dest.name} to Downloads/DeX" else "Could not save photo"
        return if (ok) dest else null
    }

    fun copyLightboxToClipboard(): Boolean {
        val bytes = _lightboxBytes.value ?: return false
        val ok = clipboardBridge.writePng(bytes)
        _statusMessage.value = if (ok) "Copied image to clipboard" else "Could not copy image"
        return ok
    }

    // ---- Auto Photo Backup (Pro-gated) ----

    fun effectiveBackupRoot(prefs: PhotoBackupPrefs = photoBackupService.prefs.value): String = prefs.backupRootDir.ifBlank { DesktopPhotoBackupFileWriter.defaultBackupRoot().absolutePath }

    suspend fun setBackupEnabled(enabled: Boolean): Boolean {
        if (enabled && !isAutoBackupAllowed) {
            _statusMessage.value = "Auto Photo Backup requires DeX Pro"
            return false
        }
        photoBackupService.updatePrefs { it.copy(enabled = enabled) }
        return true
    }

    suspend fun setWifiOnly(wifiOnly: Boolean) {
        photoBackupService.updatePrefs { it.copy(wifiOnly = wifiOnly) }
    }

    suspend fun setIncludeVideos(includeVideos: Boolean) {
        photoBackupService.updatePrefs { it.copy(includeVideos = includeVideos) }
    }

    suspend fun setBackupRootDir(path: String) {
        photoBackupService.updatePrefs { it.copy(backupRootDir = path.trim()) }
    }

    /** Triggers an on-demand Auto Photo Backup pass for currently loaded Camera Roll items (Pro-gated). */
    suspend fun triggerBackupNow(): Boolean {
        if (!isAutoBackupAllowed) {
            _statusMessage.value = "Auto Photo Backup requires DeX Pro"
            return false
        }
        val peer = resolveActivePhone()
        val fp = peer?.info?.fingerprint ?: AuthState.pairedFingerprints.value.firstOrNull { isPeerConnectedFn(it) }
        if (fp.isNullOrBlank()) {
            _statusMessage.value = "Connect your phone to run Auto Photo Backup"
            return false
        }

        // Ensure backup is enabled while user explicitly invokes Backup Now
        if (!photoBackupService.prefs.value.enabled) {
            photoBackupService.updatePrefs { it.copy(enabled = true) }
        }

        val items = photoGalleryService.photos.value.ifEmpty {
            photoGalleryService.listPhotos(fp, limit = 60)?.items.orEmpty()
        }
        if (items.isEmpty()) {
            _statusMessage.value = "No phone photos available to back up yet"
            return false
        }

        val entries = items.map { item ->
            PhotoBackupEntryPayload(
                mediaId = item.mediaId,
                fileName = item.fileName,
                mimeType = item.mimeType,
                size = item.size,
                takenAtMs = item.takenAtMs,
                modifiedAtMs = item.modifiedAtMs,
                blake3 = "",
            )
        }
        val ack = photoBackupService.handleBackupManifest(
            senderFingerprint = fp,
            manifest = PhotosBackupManifestPayload(
                requestId = "manual_${System.currentTimeMillis()}",
                entries = entries,
            ),
        )
        if (peer != null && peer.ip.isNotBlank() && ack.acceptedIds.isNotEmpty()) {
            val token = clientEngine.authToken(peer.info.fingerprint, peer.info.identityHash, peer.info.googleSub)
            for (mediaId in ack.acceptedIds) {
                val original = photoGalleryService.fetchOriginalPhoto(
                    peerIp = peer.ip,
                    httpsPort = peer.info.port.takeIf { it > 0 } ?: DeXPorts.HTTPS,
                    quicPort = peer.info.quicPort.takeIf { it > 0 } ?: DeXPorts.QUIC,
                    mediaId = mediaId,
                    bearerToken = token,
                )
                if (original != null) {
                    photoBackupService.commitUploadedBackup(mediaId, original)
                }
            }
        }
        refreshBackedUpCount()
        _statusMessage.value = "Backup synced: ${ack.acceptedIds.size} queued, ${ack.skippedIds.size} already backed up"
        return true
    }

    private fun stagedFileFor(photo: PhotoItemPayload): File {
        if (!cacheDir.exists()) cacheDir.mkdirs()
        val safeName = PhotoBackupPlanner.sanitizeFileName(photo.fileName)
        val safePrefix = photo.mediaId.replace(Regex("""[^A-Za-z0-9_-]"""), "_").take(24)
        return File(cacheDir, "${safePrefix}_$safeName")
    }

    private fun writeCacheFile(target: File, bytes: ByteArray): Boolean = runCatching {
        if (!target.parentFile.exists()) target.parentFile.mkdirs()
        target.writeBytes(bytes)
        true
    }.getOrDefault(false)

    companion object {
        const val ALBUM_ALL = "All"
        const val ALBUM_CAMERA = "Camera"
        const val ALBUM_SCREENSHOTS = "Screenshots"

        fun defaultCameraRollCacheDir(): File = File(File(System.getProperty("user.home"), ".dex"), "camera_roll_cache")
    }
}
