package com.dexstudios.dex.core.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Serialized offline queue record persisted by [DataStoreOfflineQueueStorage]. */
@Serializable
data class StoredOfflineQueueRecord(
    val queueId: String,
    val targetFingerprint: String,
    val kind: String,
    val payloadRef: String,
    val displayName: String = "",
    val expectedMtimeMillis: Long? = null,
    val expectedByteSize: Long? = null,
    val createdAtMillis: Long,
    val expiresAtMillis: Long,
    val state: String = "PENDING",
    val failureReason: String? = null,
)

/**
 * DataStore-backed persistent storage for Offline Send Queue items.
 *
 * Each item is stored under its own key so a single corrupt entry degrades cleanly to
 * skipped without discarding unrelated queued items.
 */
class DataStoreOfflineQueueStorage(private val dataStore: DataStore<Preferences>) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val mutex = Mutex()

    suspend fun loadAll(): List<StoredOfflineQueueRecord> = mutex.withLock {
        val prefs = dataStore.data.first()
        prefs.asMap().entries
            .filter { (k, _) -> k.name.startsWith(KEY_PREFIX) }
            .mapNotNull { (_, v) -> decode(v as? String) }
            .sortedBy { it.createdAtMillis }
    }

    suspend fun upsert(record: StoredOfflineQueueRecord) {
        require(record.queueId.isNotBlank()) { "queueId must not be blank" }
        mutex.withLock {
            val key = itemKey(record.queueId)
            val encoded = json.encodeToString(record)
            dataStore.edit { prefs ->
                prefs[key] = encoded
            }
        }
    }

    suspend fun delete(queueId: String) {
        if (queueId.isBlank()) return
        mutex.withLock {
            val key = itemKey(queueId)
            dataStore.edit { prefs ->
                prefs.remove(key)
            }
        }
    }

    suspend fun deleteForTarget(targetFingerprint: String) {
        if (targetFingerprint.isBlank()) return
        mutex.withLock {
            val prefs = dataStore.data.first()
            val keysToRemove = prefs.asMap().entries
                .filter { (k, _) -> k.name.startsWith(KEY_PREFIX) }
                .filter { (_, v) -> decode(v as? String)?.targetFingerprint == targetFingerprint }
                .map { (k, _) -> k }
            if (keysToRemove.isEmpty()) return
            dataStore.edit { mutable ->
                keysToRemove.forEach { mutable.remove(it) }
            }
        }
    }

    suspend fun clear() {
        mutex.withLock {
            val prefs = dataStore.data.first()
            val keysToRemove = prefs.asMap().keys.filter { it.name.startsWith(KEY_PREFIX) }
            if (keysToRemove.isEmpty()) return
            dataStore.edit { mutable ->
                keysToRemove.forEach { mutable.remove(it) }
            }
        }
    }

    private fun decode(raw: String?): StoredOfflineQueueRecord? {
        if (raw.isNullOrBlank()) return null
        return runCatching { json.decodeFromString<StoredOfflineQueueRecord>(raw) }.getOrNull()
    }

    private fun itemKey(queueId: String): Preferences.Key<String> = stringPreferencesKey("$KEY_PREFIX${encodeKeySegment(queueId)}")

    companion object {
        private const val KEY_PREFIX = "offline_queue.v1."

        internal fun encodeKeySegment(raw: String): String {
            val bytes = raw.encodeToByteArray()
            val sb = StringBuilder(bytes.size * 2)
            for (b in bytes) {
                val v = b.toInt() and 0xFF
                sb.append(HEX[v ushr 4])
                sb.append(HEX[v and 0x0F])
            }
            return sb.toString()
        }

        private const val HEX = "0123456789abcdef"
    }
}
