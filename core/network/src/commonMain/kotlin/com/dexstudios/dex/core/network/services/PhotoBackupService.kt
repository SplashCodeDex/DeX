package com.dexstudios.dex.core.network.services

import co.touchlab.kermit.Logger
import com.dexstudios.dex.core.data.NativeBridgeBindings
import com.dexstudios.dex.core.data.PhotoBackupPrefs
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.photos.BackedUpPhotoRecord
import com.dexstudios.dex.core.domain.photos.BackupBlockedReason
import com.dexstudios.dex.core.domain.photos.BackupCandidate
import com.dexstudios.dex.core.domain.photos.NetworkMeteredState
import com.dexstudios.dex.core.domain.photos.PhotoBackupPlan
import com.dexstudios.dex.core.domain.photos.PhotoBackupPlanner
import com.dexstudios.dex.core.domain.photos.PhotoBackupPolicy
import com.dexstudios.dex.core.domain.photos.PlannedBackupItem
import com.dexstudios.dex.core.network.HashUtils
import com.dexstudios.dex.core.network.storage.DataStorePhotoBackupIndex
import com.dexstudios.dex.core.protocol.MessageTypes
import com.dexstudios.dex.core.protocol.PhotoBackupEntryPayload
import com.dexstudios.dex.core.protocol.PhotosBackupAckPayload
import com.dexstudios.dex.core.protocol.PhotosBackupManifestPayload
import com.dexstudios.dex.core.protocol.ProtocolEnvelope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Live Auto Photo Backup progress state shown in Settings & Camera Roll UI. */
data class PhotoBackupProgress(
    val totalPlanned: Int = 0,
    val completed: Int = 0,
    val skipped: Int = 0,
    val failed: Int = 0,
    val isRunning: Boolean = false,
    val lastBlockedReason: BackupBlockedReason? = null,
    val lastCompletedAtMillis: Long? = null,
)

/** Non-destructive file writer port for storing backed-up photos into `<root>/YYYY/MM/<name>`. */
fun interface PhotoBackupFileWriter {
    /**
     * Writes [bytes] non-destructively at [relativePath] under the configured backup root.
     * Must NEVER overwrite or delete an existing file; returns the committed relative path or null on error.
     */
    suspend fun writeNonDestructive(relativePath: String, bytes: ByteArray): String?
}

/**
 * Auto Photo Backup service (Phase 6, Pro feature):
 * - Handles inbound `photos-backup-manifest` on PC via [PhotoBackupPlanner] + [DataStorePhotoBackupIndex].
 * - Enforces Pro entitlement, Wi-Fi-only policy, BLAKE3/SHA-256 content deduplication, and
 *   strictly non-destructive `YYYY/MM/<sanitizedFileName>` storage.
 * - Sends `photos-backup-ack` back to the phone over trusted `/ws` and exposes `inboundBackupAcks`
 *   on the phone/client side.
 */
class PhotoBackupService(
    private val index: DataStorePhotoBackupIndex,
    private val featureGate: FeatureGate,
    private val tzOffsetMinutesProvider: () -> Int = { 0 },
    private val nowMillis: () -> Long = { HashUtils.currentTimeMillis() },
) {
    /** Outbound WS sender targeting a trusted peer. */
    @Volatile
    var outboundSender: (suspend (targetFingerprint: String, envelopeJson: String) -> Boolean)? = null

    /** Platform file writer persisting accepted backup payloads into `<BackupRoot>/YYYY/MM/<name>`. */
    @Volatile
    var fileWriter: PhotoBackupFileWriter? = null

    val planner: PhotoBackupPlanner = PhotoBackupPlanner(index = index, featureGate = featureGate)

    val prefs: StateFlow<PhotoBackupPrefs>
        get() = index.prefs

    private val _progress = MutableStateFlow(PhotoBackupProgress())
    val progress: StateFlow<PhotoBackupProgress> = _progress.asStateFlow()

    private val _inboundBackupAcks = MutableSharedFlow<Pair<String, PhotosBackupAckPayload>>(extraBufferCapacity = 16)
    val inboundBackupAcks: SharedFlow<Pair<String, PhotosBackupAckPayload>> = _inboundBackupAcks.asSharedFlow()

    private val planMutex = Mutex()
    private val plannedByMediaId = LinkedHashMap<String, PlannedBackupItem>()

    suspend fun hydrate() {
        index.hydratePrefs()
    }

    suspend fun updatePrefs(transform: (PhotoBackupPrefs) -> PhotoBackupPrefs): PhotoBackupPrefs = index.backing.updatePrefs(transform)

    /** Updates observable backup progress from sender-side coordinators (e.g. Android PhotoBackupWorker). */
    fun updateClientProgress(transform: (PhotoBackupProgress) -> PhotoBackupProgress) {
        _progress.update(transform)
    }

    /**
     * Evaluates an inbound `photos-backup-manifest` from [senderFingerprint], persists the
     * planned destination paths for accepted items, and replies with `photos-backup-ack`.
     */
    suspend fun handleBackupManifest(
        senderFingerprint: String,
        manifest: PhotosBackupManifestPayload,
        networkState: NetworkMeteredState = NetworkMeteredState.UNMETERED_WIFI,
    ): PhotosBackupAckPayload {
        val currentPrefs = index.prefs.value
        val policy = PhotoBackupPolicy(
            enabled = currentPrefs.enabled,
            wifiOnly = currentPrefs.wifiOnly,
            includeVideos = currentPrefs.includeVideos,
            tzOffsetMinutes = tzOffsetMinutesProvider(),
        )
        val candidates = manifest.entries.map { it.toCandidate() }
        val plan: PhotoBackupPlan = planner.plan(candidates = candidates, policy = policy, networkState = networkState)

        val ack = if (plan.isBlocked) {
            _progress.update {
                it.copy(
                    isRunning = false,
                    lastBlockedReason = plan.blockedReason,
                )
            }
            PhotosBackupAckPayload(
                requestId = manifest.requestId,
                acceptedIds = emptyList(),
                skippedIds = manifest.entries.map { it.mediaId },
                failedIds = emptyList(),
            )
        } else {
            planMutex.withLock {
                for (item in plan.toBackup) {
                    plannedByMediaId[item.candidate.mediaId] = item
                }
            }
            _progress.value = PhotoBackupProgress(
                totalPlanned = plan.toBackup.size,
                completed = 0,
                skipped = plan.skipped.size,
                failed = 0,
                isRunning = plan.toBackup.isNotEmpty(),
                lastBlockedReason = null,
            )
            PhotosBackupAckPayload(
                requestId = manifest.requestId,
                acceptedIds = plan.toBackup.map { it.candidate.mediaId },
                skippedIds = plan.skipped.map { it.candidate.mediaId },
                failedIds = emptyList(),
            )
        }

        val frame = ProtocolEnvelope.envelopeOfPayload(MessageTypes.PHOTOS_BACKUP_ACK, ack)
        outboundSender?.invoke(senderFingerprint, frame)
        return ack
    }

    /** Returns the planned non-destructive `YYYY/MM/<name>` path for a previously accepted `mediaId`. */
    suspend fun plannedItemFor(mediaId: String): PlannedBackupItem? = planMutex.withLock {
        plannedByMediaId[mediaId]
    }

    /**
     * Commits one uploaded backup photo non-destructively, verifying/computing its digest via
     * [NativeBridgeBindings.hashBytesHex] (BLAKE3 when loaded, SHA-256 fallback) and recording
     * it in [DataStorePhotoBackupIndex].
     */
    suspend fun commitUploadedBackup(mediaId: String, bytes: ByteArray): BackedUpPhotoRecord? {
        val planned = planMutex.withLock { plannedByMediaId[mediaId] } ?: return null
        val writer = fileWriter ?: return null

        val computedHash = planned.candidate.blake3.ifBlank { NativeBridgeBindings.hashBytesHex(bytes) }.lowercase()
        val committedRelPath = runCatching { writer.writeNonDestructive(planned.relativePath, bytes) }.getOrNull()
        if (committedRelPath == null) {
            Logger.w("[PhotoBackup] Failed writing backup asset $mediaId to ${planned.relativePath}")
            _progress.update { it.copy(failed = it.failed + 1) }
            return null
        }

        val record = BackedUpPhotoRecord(
            mediaId = planned.candidate.mediaId,
            size = bytes.size.toLong(),
            modifiedAtMs = planned.candidate.modifiedAtMs,
            blake3 = computedHash,
            relativePath = committedRelPath,
        )
        index.recordBackedUp(record)
        planMutex.withLock { plannedByMediaId.remove(mediaId) }

        _progress.update { cur ->
            val nextCompleted = cur.completed + 1
            val stillRunning = nextCompleted + cur.failed < cur.totalPlanned
            cur.copy(
                completed = nextCompleted,
                isRunning = stillRunning,
                lastCompletedAtMillis = if (!stillRunning) nowMillis() else cur.lastCompletedAtMillis,
            )
        }
        return record
    }

    /** Phone/client side: sends a backup manifest to a trusted PC. */
    suspend fun sendBackupManifest(targetFingerprint: String, entries: List<PhotoBackupEntryPayload>, requestId: String = HashUtils.generateUUID()): Boolean {
        if (targetFingerprint.isBlank() || entries.isEmpty()) return false
        val manifest = PhotosBackupManifestPayload(requestId = requestId, entries = entries)
        val frame = ProtocolEnvelope.envelopeOfPayload(MessageTypes.PHOTOS_BACKUP_MANIFEST, manifest)
        return outboundSender?.invoke(targetFingerprint, frame) == true
    }

    /** Phone/client side: handles an inbound `photos-backup-ack` from the desktop. */
    fun handleInboundBackupAck(senderFingerprint: String, payload: PhotosBackupAckPayload) {
        _inboundBackupAcks.tryEmit(senderFingerprint to payload)
    }

    private fun PhotoBackupEntryPayload.toCandidate(): BackupCandidate = BackupCandidate(
        mediaId = mediaId,
        fileName = fileName,
        mimeType = mimeType,
        size = size,
        takenAtMs = takenAtMs,
        modifiedAtMs = modifiedAtMs,
        blake3 = blake3,
    )
}
