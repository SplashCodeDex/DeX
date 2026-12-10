package com.dexstudios.dex.core.domain.photos

import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.entitlement.GatedFeature
import com.dexstudios.dex.core.domain.timeline.CivilDateUtils

/** Network reachability class for Wi-Fi-only photo backup enforcement. */
enum class NetworkMeteredState {
    UNMETERED_WIFI,
    METERED_CELLULAR,
    OFFLINE,
}

/** User preferences for Auto Photo Backup (Phase 6). */
data class PhotoBackupPolicy(val enabled: Boolean = true, val wifiOnly: Boolean = true, val includeVideos: Boolean = true, val tzOffsetMinutes: Int = 0)

/** One candidate photo/video reported by Android's `MediaStore` manifest. */
data class BackupCandidate(val mediaId: String, val fileName: String, val mimeType: String, val size: Long, val takenAtMs: Long, val modifiedAtMs: Long, val blake3: String)

/** One already-backed-up asset recorded in the persistent dedup index. */
data class BackedUpPhotoRecord(val mediaId: String, val size: Long, val modifiedAtMs: Long, val blake3: String, val relativePath: String)

/** Persistence port for the Auto Photo Backup deduplication index (`native/dex-store`). */
interface PhotoBackupIndex {
    suspend fun findByMediaId(mediaId: String): BackedUpPhotoRecord?

    suspend fun findByBlake3(blake3: String): BackedUpPhotoRecord?

    suspend fun allOccupiedPaths(): Set<String>

    suspend fun recordBackedUp(record: BackedUpPhotoRecord)
}

/** In-memory [PhotoBackupIndex] for unit tests and lightweight hosts. */
class InMemoryPhotoBackupIndex(initial: Collection<BackedUpPhotoRecord> = emptyList()) : PhotoBackupIndex {
    private val byMediaId = LinkedHashMap<String, BackedUpPhotoRecord>()
    private val byBlake3 = LinkedHashMap<String, BackedUpPhotoRecord>()
    private val paths = LinkedHashSet<String>()

    init {
        initial.forEach { addInternal(it) }
    }

    override suspend fun findByMediaId(mediaId: String): BackedUpPhotoRecord? = byMediaId[mediaId]

    override suspend fun findByBlake3(blake3: String): BackedUpPhotoRecord? = byBlake3[blake3.lowercase()]

    override suspend fun allOccupiedPaths(): Set<String> = paths.toSet()

    override suspend fun recordBackedUp(record: BackedUpPhotoRecord) {
        addInternal(record)
    }

    private fun addInternal(record: BackedUpPhotoRecord) {
        byMediaId[record.mediaId] = record
        if (record.blake3.isNotBlank()) {
            byBlake3[record.blake3.lowercase()] = record
        }
        paths.add(record.relativePath)
    }
}

enum class BackupBlockedReason {
    PRO_REQUIRED,
    DISABLED_BY_POLICY,
    WIFI_REQUIRED,
    OFFLINE,
}

enum class BackupSkipReason {
    ALREADY_BACKED_UP,
    DUPLICATE_CONTENT,
    VIDEO_EXCLUDED,
    INVALID_CANDIDATE,
}

data class PlannedBackupItem(
    val candidate: BackupCandidate,
    /** Safe, collision-free destination relative path in `YYYY/MM/<sanitizedFileName>` format. */
    val relativePath: String,
)

data class SkippedBackupItem(val candidate: BackupCandidate, val reason: BackupSkipReason)

/**
 * Append-only backup execution plan.
 *
 * NON-DESTRUCTIVE GUARANTEE: [PhotoBackupPlan] intentionally models ONLY additions
 * ([toBackup]) and skips ([skipped]). Deletions on either the phone or the PC NEVER erase
 * backups or phone originals.
 */
data class PhotoBackupPlan(val blockedReason: BackupBlockedReason? = null, val toBackup: List<PlannedBackupItem> = emptyList(), val skipped: List<SkippedBackupItem> = emptyList()) {
    val isBlocked: Boolean
        get() = blockedReason != null
}

/**
 * Pure-KMP Auto Photo Backup planner (Phase 6):
 * - Computes `YYYY/MM/<sanitizedName>` folder layout from `takenAtMs` (falling back to `modifiedAtMs`).
 * - Sanitizes illegal characters, path traversal segments, trailing dots/spaces, and Windows
 *   reserved device names (`CON`, `PRN`, `AUX`, `NUL`, `COM1..9`, `LPT1..9`).
 * - Resolves filename collisions non-destructively with `_1`, `_2`, ... suffixes (case-insensitive
 *   for NTFS/APFS safety).
 * - Deduplicates against `(mediaId, size, modifiedAtMs, blake3)` and content-identical BLAKE3 hashes.
 * - Enforces Pro entitlement (`AUTO_PHOTO_BACKUP`) and Wi-Fi-only policy.
 * - Strictly non-destructive: never schedules deletes on either device.
 */
class PhotoBackupPlanner(private val index: PhotoBackupIndex, private val featureGate: FeatureGate) {
    suspend fun plan(candidates: List<BackupCandidate>, policy: PhotoBackupPolicy = PhotoBackupPolicy(), networkState: NetworkMeteredState = NetworkMeteredState.UNMETERED_WIFI): PhotoBackupPlan {
        if (!featureGate.isAllowed(GatedFeature.AUTO_PHOTO_BACKUP)) {
            return PhotoBackupPlan(blockedReason = BackupBlockedReason.PRO_REQUIRED)
        }
        if (!policy.enabled) {
            return PhotoBackupPlan(blockedReason = BackupBlockedReason.DISABLED_BY_POLICY)
        }
        when (networkState) {
            NetworkMeteredState.OFFLINE -> return PhotoBackupPlan(blockedReason = BackupBlockedReason.OFFLINE)

            NetworkMeteredState.METERED_CELLULAR -> if (policy.wifiOnly) {
                return PhotoBackupPlan(blockedReason = BackupBlockedReason.WIFI_REQUIRED)
            }

            NetworkMeteredState.UNMETERED_WIFI -> Unit
        }

        // Track occupied paths case-insensitively to prevent collisions on Windows/macOS filesystems.
        val occupiedLower = index.allOccupiedPaths().map { it.lowercase() }.toMutableSet()
        val seenBatchHashes = HashSet<String>()
        val planned = mutableListOf<PlannedBackupItem>()
        val skipped = mutableListOf<SkippedBackupItem>()

        for (candidate in candidates) {
            if (candidate.mediaId.isBlank() || candidate.size < 0L) {
                skipped.add(SkippedBackupItem(candidate, BackupSkipReason.INVALID_CANDIDATE))
                continue
            }

            if (!policy.includeVideos && candidate.mimeType.startsWith("video/", ignoreCase = true)) {
                skipped.add(SkippedBackupItem(candidate, BackupSkipReason.VIDEO_EXCLUDED))
                continue
            }

            val normalizedHash = candidate.blake3.trim().lowercase()
            val existingById = index.findByMediaId(candidate.mediaId)
            if (existingById != null &&
                existingById.size == candidate.size &&
                existingById.modifiedAtMs == candidate.modifiedAtMs &&
                existingById.blake3.equals(normalizedHash, ignoreCase = true)
            ) {
                skipped.add(SkippedBackupItem(candidate, BackupSkipReason.ALREADY_BACKED_UP))
                continue
            }

            if (normalizedHash.isNotEmpty()) {
                val existingByHash = index.findByBlake3(normalizedHash)
                if ((existingByHash != null && existingByHash.size == candidate.size) || !seenBatchHashes.add("$normalizedHash:${candidate.size}")) {
                    skipped.add(SkippedBackupItem(candidate, BackupSkipReason.DUPLICATE_CONTENT))
                    continue
                }
            }

            val timestamp = if (candidate.takenAtMs > 0L) candidate.takenAtMs else candidate.modifiedAtMs
            val folder = CivilDateUtils.epochMillisToCivilDate(timestamp, policy.tzOffsetMinutes).toYearMonthPath()
            val safeName = sanitizeFileName(candidate.fileName, fallbackExtensionForMime(candidate.mimeType))
            val uniquePath = resolveCollisionFreePath(folder, safeName, occupiedLower)
            occupiedLower.add(uniquePath.lowercase())

            planned.add(PlannedBackupItem(candidate = candidate, relativePath = uniquePath))
        }

        return PhotoBackupPlan(
            blockedReason = null,
            toBackup = planned,
            skipped = skipped,
        )
    }

    companion object {
        private const val MAX_FILE_NAME_LENGTH = 120

        private val WINDOWS_RESERVED_NAMES: Set<String> = setOf(
            "CON",
            "PRN",
            "AUX",
            "NUL",
            "COM1",
            "COM2",
            "COM3",
            "COM4",
            "COM5",
            "COM6",
            "COM7",
            "COM8",
            "COM9",
            "LPT1",
            "LPT2",
            "LPT3",
            "LPT4",
            "LPT5",
            "LPT6",
            "LPT7",
            "LPT8",
            "LPT9",
        )

        private val ILLEGAL_CHARS = setOf('<', '>', ':', '"', '/', '\\', '|', '?', '*')

        /**
         * Sanitizes an untrusted phone filename for Windows, macOS, and Linux filesystems:
         * strips directory traversal segments, replaces illegal/control chars, trims trailing
         * dots/spaces, and prefixes Windows reserved device names (`CON`, `AUX`, `NUL`, etc.).
         */
        fun sanitizeFileName(rawName: String, fallbackExt: String = "bin"): String {
            // Take only the terminal path component so traversal like "../../secret.jpg" cannot escape.
            val leaf = rawName.substringAfterLast('/').substringAfterLast('\\').trim()

            val cleanedChars = StringBuilder(leaf.length)
            for (ch in leaf) {
                if (ch.code in 0x00..0x1F || ch.code == 0x7F || ch in ILLEGAL_CHARS) {
                    cleanedChars.append('_')
                } else {
                    cleanedChars.append(ch)
                }
            }

            var sanitized = cleanedChars.toString().trim().trimEnd('.', ' ')
            if (sanitized.isEmpty() || sanitized == "." || sanitized == "..") {
                return "photo.$fallbackExt"
            }

            val (stemRaw, extRaw) = splitStemAndExtension(sanitized)
            var stem = stemRaw.trim().trimEnd('.', ' ')
            val ext = extRaw.trim().trimEnd('.', ' ')

            if (stem.isEmpty() || stem == "." || stem == "..") {
                stem = "photo"
            }

            // Guard Windows reserved device names (e.g. CON, CON.jpg, CON .tar.gz, aux.tar.gz -> _CON...).
            val primaryStem = stem.substringBefore('.').trimEnd(' ').uppercase()
            if (primaryStem in WINDOWS_RESERVED_NAMES) {
                stem = "_$stem"
            }

            sanitized = if (ext.isNotEmpty()) "$stem.$ext" else stem

            if (sanitized.length > MAX_FILE_NAME_LENGTH) {
                if (ext.isNotEmpty() && ext.length < MAX_FILE_NAME_LENGTH - 2) {
                    val maxStem = MAX_FILE_NAME_LENGTH - ext.length - 1
                    sanitized = "${stem.take(maxStem).trimEnd('.', ' ')}.$ext"
                } else {
                    sanitized = sanitized.take(MAX_FILE_NAME_LENGTH).trimEnd('.', ' ')
                }
            }

            return sanitized.ifEmpty { "photo.$fallbackExt" }
        }

        internal fun splitStemAndExtension(fileName: String): Pair<String, String> {
            val dotIdx = fileName.lastIndexOf('.')
            return if (dotIdx <= 0 || dotIdx == fileName.lastIndex) {
                fileName to ""
            } else {
                fileName.substring(0, dotIdx) to fileName.substring(dotIdx + 1)
            }
        }

        private fun resolveCollisionFreePath(folder: String, fileName: String, occupiedLower: Set<String>): String {
            val direct = "$folder/$fileName"
            if (direct.lowercase() !in occupiedLower) return direct

            val (stem, ext) = splitStemAndExtension(fileName)
            var counter = 1
            while (true) {
                val numbered = if (ext.isNotEmpty()) "${stem}_$counter.$ext" else "${stem}_$counter"
                val candidate = "$folder/$numbered"
                if (candidate.lowercase() !in occupiedLower) {
                    return candidate
                }
                counter++
            }
        }

        private fun fallbackExtensionForMime(mimeType: String): String = when (mimeType.lowercase()) {
            "image/jpeg", "image/jpg" -> "jpg"
            "image/png" -> "png"
            "image/heic", "image/heif" -> "heic"
            "image/webp" -> "webp"
            "video/mp4" -> "mp4"
            "video/quicktime" -> "mov"
            else -> "bin"
        }
    }
}
