package com.dexstudios.dex.photos

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.dexstudios.dex.core.data.NativeBridgeBindings
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.entitlement.GatedFeature
import com.dexstudios.dex.core.domain.photos.BackedUpPhotoRecord
import com.dexstudios.dex.core.domain.photos.BackupBlockedReason
import com.dexstudios.dex.core.domain.photos.BackupCandidate
import com.dexstudios.dex.core.domain.photos.NetworkMeteredState
import com.dexstudios.dex.core.domain.photos.PhotoBackupIndex
import com.dexstudios.dex.core.domain.photos.PhotoBackupPlanner
import com.dexstudios.dex.core.domain.photos.PhotoBackupPolicy
import com.dexstudios.dex.core.network.FileDto
import com.dexstudios.dex.core.network.PrepareUploadRequestDto
import com.dexstudios.dex.core.network.RegisterDto
import com.dexstudios.dex.core.network.services.PhotoBackupService
import com.dexstudios.dex.core.protocol.PhotoBackupEntryPayload
import com.dexstudios.dex.network.ClientEngine
import com.dexstudios.dex.network.DeviceConfig
import com.dexstudios.dex.network.WebSocketClientService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import timber.log.Timber
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Summary returned by one Auto Photo Backup pass. */
data class PhotoBackupRunResult(val blockedReason: BackupBlockedReason? = null, val scanned: Int = 0, val uploaded: Int = 0, val skipped: Int = 0, val failed: Int = 0)

/**
 * Pure-logic Auto Photo Backup coordinator (Phase 6, Pro feature):
 * - Enforces Pro entitlement (`AUTO_PHOTO_BACKUP`) and Wi-Fi-only policy (`NetworkMeteredState`).
 * - Computes streaming BLAKE3 (via [NativeBridgeBindings.hashBytesHex] when loaded) or SHA-256
 *   content hashes for non-destructive deduplication via [PhotoBackupPlanner].
 * - Sends `photos-backup-manifest`, honors PC `photos-backup-ack`, streams accepted originals,
 *   and records completed items in [PhotoBackupIndex] so photos are NEVER re-copied or deleted.
 */
class PhotoBackupCoordinator(
    private val featureGate: FeatureGate,
    private val photoBackupIndex: PhotoBackupIndex,
    private val photoBackupService: PhotoBackupService,
    private val photoProvider: PhonePhotoProvider,
    private val networkStateProvider: () -> NetworkMeteredState,
    private val targetFingerprintProvider: () -> String?,
    private val originalUploader: suspend (targetFingerprint: String, mediaId: String, relativePath: String, fileName: String, mimeType: String, size: Long, stream: InputStream) -> Boolean,
    private val ackWaitTimeoutMs: Long = DEFAULT_ACK_TIMEOUT_MS,
) {
    private val planner = PhotoBackupPlanner(index = photoBackupIndex, featureGate = featureGate)

    /** Runs one strictly non-destructive Auto Photo Backup pass. */
    suspend fun runBackupPass(maxBatch: Int = DEFAULT_BATCH_SIZE): PhotoBackupRunResult = withContext(Dispatchers.IO) {
        if (!featureGate.isAllowed(GatedFeature.AUTO_PHOTO_BACKUP)) {
            photoBackupService.updateClientProgress { it.copy(isRunning = false, lastBlockedReason = BackupBlockedReason.PRO_REQUIRED) }
            return@withContext PhotoBackupRunResult(blockedReason = BackupBlockedReason.PRO_REQUIRED)
        }
        val prefs = photoBackupService.prefs.value
        val policy = PhotoBackupPolicy(
            enabled = prefs.enabled,
            wifiOnly = prefs.wifiOnly,
            includeVideos = prefs.includeVideos,
        )
        val networkState = networkStateProvider()
        val targetFp = targetFingerprintProvider()
        if (targetFp.isNullOrBlank()) {
            photoBackupService.updateClientProgress { it.copy(isRunning = false, lastBlockedReason = BackupBlockedReason.OFFLINE) }
            return@withContext PhotoBackupRunResult(blockedReason = BackupBlockedReason.OFFLINE)
        }

        val mediaItems = photoProvider.queryAllRecentForBackup(limit = maxBatch)
        val candidates = mediaItems.mapNotNull { item ->
            val existing = photoBackupIndex.findByMediaId(item.mediaId)
            val hash = if (existing != null && existing.size == item.size && existing.modifiedAtMs == item.modifiedAtMs && existing.blake3.isNotBlank()) {
                existing.blake3
            } else {
                computeDigestHexForMedia(item.mediaId) ?: return@mapNotNull null
            }
            BackupCandidate(
                mediaId = item.mediaId,
                fileName = item.fileName,
                mimeType = item.mimeType,
                size = item.size,
                takenAtMs = item.takenAtMs,
                modifiedAtMs = item.modifiedAtMs,
                blake3 = hash,
            )
        }

        val plan = planner.plan(candidates = candidates, policy = policy, networkState = networkState)
        if (plan.isBlocked) {
            photoBackupService.updateClientProgress { it.copy(isRunning = false, lastBlockedReason = plan.blockedReason) }
            return@withContext PhotoBackupRunResult(
                blockedReason = plan.blockedReason,
                scanned = mediaItems.size,
            )
        }
        if (plan.toBackup.isEmpty()) {
            photoBackupService.updateClientProgress {
                it.copy(
                    totalPlanned = 0,
                    completed = 0,
                    skipped = plan.skipped.size,
                    failed = 0,
                    isRunning = false,
                    lastBlockedReason = null,
                    lastCompletedAtMillis = System.currentTimeMillis(),
                )
            }
            return@withContext PhotoBackupRunResult(
                scanned = mediaItems.size,
                skipped = plan.skipped.size,
            )
        }

        photoBackupService.updateClientProgress {
            it.copy(
                totalPlanned = plan.toBackup.size,
                completed = 0,
                skipped = plan.skipped.size,
                failed = 0,
                isRunning = true,
                lastBlockedReason = null,
            )
        }

        val requestId = UUID.randomUUID().toString()
        val manifestEntries = plan.toBackup.map { planned ->
            PhotoBackupEntryPayload(
                mediaId = planned.candidate.mediaId,
                fileName = planned.candidate.fileName,
                mimeType = planned.candidate.mimeType,
                size = planned.candidate.size,
                takenAtMs = planned.candidate.takenAtMs,
                modifiedAtMs = planned.candidate.modifiedAtMs,
                blake3 = planned.candidate.blake3,
            )
        }

        val ackDeferred = kotlinx.coroutines.CompletableDeferred<com.dexstudios.dex.core.protocol.PhotosBackupAckPayload>()
        val ackListener = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            photoBackupService.inboundBackupAcks.collect { (_, payload) ->
                if (payload.requestId == requestId) {
                    ackDeferred.complete(payload)
                }
            }
        }
        val manifestSent = photoBackupService.sendBackupManifest(targetFp, manifestEntries, requestId)
        val acceptedSet: Set<String> = try {
            if (manifestSent) {
                val ack = withTimeoutOrNull(ackWaitTimeoutMs) { ackDeferred.await() }
                ack?.acceptedIds?.toSet() ?: plan.toBackup.map { it.candidate.mediaId }.toSet()
            } else {
                photoBackupService.updateClientProgress { it.copy(isRunning = false, lastBlockedReason = BackupBlockedReason.OFFLINE) }
                return@withContext PhotoBackupRunResult(
                    blockedReason = BackupBlockedReason.OFFLINE,
                    scanned = mediaItems.size,
                )
            }
        } finally {
            ackListener.cancel()
        }

        var uploaded = 0
        var skipped = plan.skipped.size
        var failed = 0

        for (planned in plan.toBackup) {
            val c = planned.candidate
            if (c.mediaId !in acceptedSet) {
                // PC already owns this item; record in local dedup index so we skip next pass.
                photoBackupIndex.recordBackedUp(
                    BackedUpPhotoRecord(
                        mediaId = c.mediaId,
                        size = c.size,
                        modifiedAtMs = c.modifiedAtMs,
                        blake3 = c.blake3,
                        relativePath = planned.relativePath,
                    ),
                )
                skipped++
                continue
            }

            val opened = photoProvider.openOriginal(c.mediaId)
            if (opened == null) {
                failed++
                continue
            }
            val ok = opened.second.use { stream ->
                runCatching {
                    originalUploader(targetFp, c.mediaId, planned.relativePath, c.fileName, c.mimeType, c.size, stream)
                }.getOrDefault(false)
            }
            if (ok) {
                photoBackupIndex.recordBackedUp(
                    BackedUpPhotoRecord(
                        mediaId = c.mediaId,
                        size = c.size,
                        modifiedAtMs = c.modifiedAtMs,
                        blake3 = c.blake3,
                        relativePath = planned.relativePath,
                    ),
                )
                uploaded++
            } else {
                failed++
            }
            photoBackupService.updateClientProgress {
                it.copy(
                    completed = uploaded,
                    skipped = skipped,
                    failed = failed,
                    isRunning = true,
                )
            }
        }

        photoBackupService.updateClientProgress {
            it.copy(
                completed = uploaded,
                skipped = skipped,
                failed = failed,
                isRunning = false,
                lastBlockedReason = null,
                lastCompletedAtMillis = System.currentTimeMillis(),
            )
        }

        PhotoBackupRunResult(
            scanned = mediaItems.size,
            uploaded = uploaded,
            skipped = skipped,
            failed = failed,
        )
    }

    private fun computeDigestHexForMedia(mediaId: String): String? {
        val opened = photoProvider.openOriginal(mediaId) ?: return null
        return opened.second.use { stream -> computeStreamDigestHex(stream) }
    }

    companion object {
        const val DEFAULT_BATCH_SIZE = 100
        const val DEFAULT_ACK_TIMEOUT_MS = 10_000L
        private const val SMALL_FILE_BLAKE3_THRESHOLD = 4 * 1024 * 1024

        /**
         * Computes a hex content digest: uses native BLAKE3 ([NativeBridgeBindings.hashBytesHex])
         * when loaded for fast photo hashing, falling back cleanly to streaming SHA-256.
         */
        fun computeStreamDigestHex(stream: InputStream): String {
            if (NativeBridgeBindings.isMediaBridgeAvailable) {
                val buffer = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(65536)
                var total = 0
                var overflowed = false
                while (true) {
                    val n = stream.read(chunk)
                    if (n == -1) break
                    total += n
                    if (total <= SMALL_FILE_BLAKE3_THRESHOLD) {
                        buffer.write(chunk, 0, n)
                    } else {
                        overflowed = true
                        break
                    }
                }
                if (!overflowed) {
                    return NativeBridgeBindings.hashBytesHex(buffer.toByteArray())
                }
                // Very large video (>4 MiB): stream remaining bytes through SHA-256 without buffering in RAM.
                val md = MessageDigest.getInstance("SHA-256")
                md.update(buffer.toByteArray())
                while (true) {
                    val n = stream.read(chunk)
                    if (n == -1) break
                    md.update(chunk, 0, n)
                }
                return md.digest().joinToString("") { "%02x".format(it) }
            }
            val md = MessageDigest.getInstance("SHA-256")
            val chunk = ByteArray(65536)
            while (true) {
                val n = stream.read(chunk)
                if (n == -1) break
                md.update(chunk, 0, n)
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }

        fun detectNetworkMeteredState(context: Context): NetworkMeteredState {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return NetworkMeteredState.OFFLINE
            val active = cm.activeNetwork ?: return NetworkMeteredState.OFFLINE
            val caps = cm.getNetworkCapabilities(active) ?: return NetworkMeteredState.OFFLINE
            val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            if (!hasInternet) return NetworkMeteredState.OFFLINE
            val isWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            val isUnmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) && !cm.isActiveNetworkMetered
            return if (isWifi && isUnmetered) {
                NetworkMeteredState.UNMETERED_WIFI
            } else {
                NetworkMeteredState.METERED_CELLULAR
            }
        }
    }
}

/**
 * Background WorkManager worker executing Pro Auto Photo Backup (Phase 6).
 */
class PhotoBackupWorker(appContext: Context, params: WorkerParameters) :
    CoroutineWorker(appContext, params),
    KoinComponent {

    private val featureGate: FeatureGate by inject()
    private val photoBackupIndex: PhotoBackupIndex by inject()
    private val photoBackupService: PhotoBackupService by inject()
    private val photoProvider: PhonePhotoProvider by inject()
    private val webSocketClientService: WebSocketClientService by inject()
    private val clientEngine: ClientEngine by inject()
    private val deviceConfig: DeviceConfig by inject()

    override suspend fun doWork(): Result {
        val coordinator = PhotoBackupCoordinator(
            featureGate = featureGate,
            photoBackupIndex = photoBackupIndex,
            photoBackupService = photoBackupService,
            photoProvider = photoProvider,
            networkStateProvider = { PhotoBackupCoordinator.detectNetworkMeteredState(applicationContext) },
            targetFingerprintProvider = {
                if (webSocketClientService.isSessionTrusted) webSocketClientService.connectedFingerprint else null
            },
            originalUploader = { targetFp, _, relativePath, _, mimeType, size, stream ->
                uploadBackupAsset(targetFp, relativePath, mimeType, size, stream)
            },
        )

        val runResult = coordinator.runBackupPass()
        Timber.i(
            "PhotoBackupWorker finished: blocked=%s scanned=%d uploaded=%d skipped=%d failed=%d",
            runResult.blockedReason,
            runResult.scanned,
            runResult.uploaded,
            runResult.skipped,
            runResult.failed,
        )
        return when (runResult.blockedReason) {
            BackupBlockedReason.OFFLINE, BackupBlockedReason.WIFI_REQUIRED -> Result.retry()
            else -> Result.success()
        }
    }

    private suspend fun uploadBackupAsset(targetFingerprint: String, relativePath: String, mimeType: String, size: Long, stream: InputStream): Boolean {
        val ip = webSocketClientService.connectedIp ?: return false
        val port = webSocketClientService.connectedPort
        val quicPort = webSocketClientService.connectedQuicPort
        val token = clientEngine.authToken(targetFingerprint, null, null)

        val fileId = "backup_${UUID.randomUUID()}"
        val safeName = relativePath.replace('/', '_')
        val prepareReq = PrepareUploadRequestDto(
            info = RegisterDto(
                alias = deviceConfig.alias.ifBlank { android.os.Build.MODEL ?: "Android" },
                version = "2.0",
                deviceModel = android.os.Build.MODEL ?: "Android",
                deviceType = "mobile",
                fingerprint = deviceConfig.fingerprint,
                port = port,
                protocol = "https",
                download = false,
                identityHash = deviceConfig.identityHash,
            ),
            files = mapOf(fileId to FileDto(fileId, safeName, size, mimeType)),
        )
        val prep = clientEngine.prepareUpload(ip, port, prepareReq, token).response ?: return false
        val fileToken = prep.files[fileId] ?: return false
        val useQuic = clientEngine.quicAvailable() && quicPort > 0
        val outcome = if (useQuic) {
            clientEngine.uploadFileQuic(ip, quicPort, prep.sessionId, fileId, safeName, fileToken, stream, size)
        } else {
            clientEngine.uploadFile(ip, port, prep.sessionId, fileId, safeName, fileToken, stream, size)
        }
        return outcome.ok
    }

    companion object {
        const val UNIQUE_PERIODIC_NAME = "dex_auto_photo_backup_periodic"
        const val UNIQUE_IMMEDIATE_NAME = "dex_auto_photo_backup_now"

        fun schedulePeriodic(context: Context, wifiOnly: Boolean) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .setRequiresBatteryNotLow(true)
                .build()
            val request = PeriodicWorkRequestBuilder<PhotoBackupWorker>(1, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_PERIODIC_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request,
            )
        }

        fun enqueueImmediate(context: Context, wifiOnly: Boolean) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .build()
            val request = OneTimeWorkRequestBuilder<PhotoBackupWorker>()
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_IMMEDIATE_NAME,
                ExistingWorkPolicy.KEEP,
                request,
            )
        }

        fun cancelScheduled(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_PERIODIC_NAME)
        }
    }
}
