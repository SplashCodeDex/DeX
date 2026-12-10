package com.dexstudios.dex.core.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Serialized Auto Photo Backup deduplication record. */
@Serializable
data class StoredPhotoBackupRecord(val mediaId: String, val size: Long, val modifiedAtMs: Long, val blake3: String, val relativePath: String, val backedUpAtMs: Long = 0L)

/** Persisted Auto Photo Backup preferences. */
@Serializable
data class PhotoBackupPrefs(val enabled: Boolean = false, val wifiOnly: Boolean = true, val includeVideos: Boolean = true, val backupRootDir: String = "")

/**
 * DataStore-backed deduplication index and preference store for Auto Photo Backup.
 *
 * Maintains O(1) lazy-hydrated lookup caches keyed by `mediaId`, content hash (`blake3`),
 * and occupied relative paths while persisting every update durably to DataStore.
 */
class DataStorePhotoBackupIndexStorage(private val dataStore: DataStore<Preferences>) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val mutex = Mutex()

    private var hydrated = false
    private val byMediaId = LinkedHashMap<String, StoredPhotoBackupRecord>()
    private val byBlake3 = LinkedHashMap<String, StoredPhotoBackupRecord>()
    private val occupiedPaths = LinkedHashSet<String>()

    private val _prefs = MutableStateFlow(PhotoBackupPrefs())
    val prefs: StateFlow<PhotoBackupPrefs> = _prefs.asStateFlow()

    suspend fun hydratePrefs(): PhotoBackupPrefs = mutex.withLock {
        val raw = dataStore.data.map { it[KEY_PREFS] }.firstOrNull()
        val parsed = if (raw.isNullOrBlank()) {
            PhotoBackupPrefs()
        } else {
            runCatching { json.decodeFromString<PhotoBackupPrefs>(raw) }.getOrElse { PhotoBackupPrefs() }
        }
        _prefs.value = parsed
        parsed
    }

    suspend fun updatePrefs(transform: (PhotoBackupPrefs) -> PhotoBackupPrefs): PhotoBackupPrefs = mutex.withLock {
        val updated = transform(_prefs.value).let { it.copy(backupRootDir = it.backupRootDir.trim()) }
        dataStore.edit { prefs ->
            prefs[KEY_PREFS] = json.encodeToString(updated)
        }
        _prefs.value = updated
        updated
    }

    suspend fun findByMediaId(mediaId: String): StoredPhotoBackupRecord? = mutex.withLock {
        ensureHydratedLocked()
        byMediaId[mediaId]
    }

    suspend fun findByBlake3(blake3: String): StoredPhotoBackupRecord? = mutex.withLock {
        ensureHydratedLocked()
        byBlake3[blake3.trim().lowercase()]
    }

    suspend fun allOccupiedPaths(): Set<String> = mutex.withLock {
        ensureHydratedLocked()
        occupiedPaths.toSet()
    }

    suspend fun allRecords(): List<StoredPhotoBackupRecord> = mutex.withLock {
        ensureHydratedLocked()
        byMediaId.values.toList()
    }

    suspend fun recordBackedUp(record: StoredPhotoBackupRecord) {
        require(record.mediaId.isNotBlank()) { "mediaId must not be blank" }
        mutex.withLock {
            ensureHydratedLocked()
            val normalized = record.copy(blake3 = record.blake3.trim().lowercase())
            // Clean up any stale content hash mapping if this mediaId was re-indexed with a new hash.
            val prev = byMediaId[normalized.mediaId]
            if (prev != null && prev.blake3.isNotBlank() && prev.blake3 != normalized.blake3) {
                if (byBlake3[prev.blake3]?.mediaId == normalized.mediaId) {
                    byBlake3.remove(prev.blake3)
                }
            }
            val key = itemKey(normalized.mediaId)
            dataStore.edit { prefs ->
                prefs[key] = json.encodeToString(normalized)
            }
            indexRecordLocked(normalized)
        }
    }

    suspend fun clear() {
        mutex.withLock {
            val prefs = dataStore.data.first()
            val keys = prefs.asMap().keys.filter { it.name.startsWith(ITEM_KEY_PREFIX) }
            if (keys.isNotEmpty()) {
                dataStore.edit { mutable ->
                    keys.forEach { mutable.remove(it) }
                }
            }
            byMediaId.clear()
            byBlake3.clear()
            occupiedPaths.clear()
            hydrated = true
        }
    }

    private suspend fun ensureHydratedLocked() {
        if (hydrated) return
        val prefs = dataStore.data.first()
        byMediaId.clear()
        byBlake3.clear()
        occupiedPaths.clear()
        prefs.asMap().entries
            .filter { (k, _) -> k.name.startsWith(ITEM_KEY_PREFIX) }
            .mapNotNull { (_, v) -> decodeRecord(v as? String) }
            .forEach(::indexRecordLocked)
        hydrated = true
    }

    private fun indexRecordLocked(record: StoredPhotoBackupRecord) {
        byMediaId[record.mediaId] = record
        if (record.blake3.isNotBlank()) {
            byBlake3[record.blake3.lowercase()] = record
        }
        if (record.relativePath.isNotBlank()) {
            occupiedPaths.add(record.relativePath)
        }
    }

    private fun decodeRecord(raw: String?): StoredPhotoBackupRecord? {
        if (raw.isNullOrBlank()) return null
        return runCatching { json.decodeFromString<StoredPhotoBackupRecord>(raw) }.getOrNull()
    }

    private fun itemKey(mediaId: String): Preferences.Key<String> = stringPreferencesKey("$ITEM_KEY_PREFIX${DataStoreOfflineQueueStorage.encodeKeySegment(mediaId)}")

    companion object {
        val KEY_PREFS = stringPreferencesKey("photo_backup.prefs.v1")
        private const val ITEM_KEY_PREFIX = "photo_backup.idx.v1."
    }
}
