package com.dexstudios.dex.core.network.storage

import com.dexstudios.dex.core.data.DataStorePhotoBackupIndexStorage
import com.dexstudios.dex.core.data.PhotoBackupPrefs
import com.dexstudios.dex.core.data.StoredPhotoBackupRecord
import com.dexstudios.dex.core.domain.photos.BackedUpPhotoRecord
import com.dexstudios.dex.core.domain.photos.PhotoBackupIndex
import com.dexstudios.dex.core.network.HashUtils
import kotlinx.coroutines.flow.StateFlow

/**
 * Domain [PhotoBackupIndex] adapter backed by [DataStorePhotoBackupIndexStorage] in `:core:data`.
 */
class DataStorePhotoBackupIndex(val backing: DataStorePhotoBackupIndexStorage, private val nowMillis: () -> Long = { HashUtils.currentTimeMillis() }) : PhotoBackupIndex {

    val prefs: StateFlow<PhotoBackupPrefs>
        get() = backing.prefs

    suspend fun hydratePrefs(): PhotoBackupPrefs = backing.hydratePrefs()

    override suspend fun findByMediaId(mediaId: String): BackedUpPhotoRecord? = backing.findByMediaId(mediaId)?.toDomain()

    override suspend fun findByBlake3(blake3: String): BackedUpPhotoRecord? = backing.findByBlake3(blake3)?.toDomain()

    override suspend fun allOccupiedPaths(): Set<String> = backing.allOccupiedPaths()

    override suspend fun recordBackedUp(record: BackedUpPhotoRecord) {
        backing.recordBackedUp(
            StoredPhotoBackupRecord(
                mediaId = record.mediaId,
                size = record.size,
                modifiedAtMs = record.modifiedAtMs,
                blake3 = record.blake3,
                relativePath = record.relativePath,
                backedUpAtMs = nowMillis(),
            ),
        )
    }

    private fun StoredPhotoBackupRecord.toDomain(): BackedUpPhotoRecord = BackedUpPhotoRecord(
        mediaId = mediaId,
        size = size,
        modifiedAtMs = modifiedAtMs,
        blake3 = blake3,
        relativePath = relativePath,
    )
}
