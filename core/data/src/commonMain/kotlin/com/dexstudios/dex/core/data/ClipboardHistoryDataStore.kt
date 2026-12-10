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

/** Serialized smart context chip stored alongside a clipboard item. */
@Serializable
data class StoredSmartChip(val kind: String, val label: String, val value: String, val carrier: String? = null, val actionUri: String)

/** Serialized clipboard history entry persisted in DataStore / optional native `dex-store`. */
@Serializable
data class StoredClipboardItem(
    val id: String,
    val kind: String,
    val text: String? = null,
    val mimeType: String? = null,
    val blobRef: String? = null,
    val byteSize: Long = 0L,
    val sourceDeviceFingerprint: String,
    val sourceDeviceAlias: String = "",
    val sourceApp: String? = null,
    val createdAtMillis: Long,
    val expiresAtMillis: Long? = null,
    val pinned: Boolean = false,
    val pinOrder: Int = 0,
    val chips: List<StoredSmartChip> = emptyList(),
)

/** Persisted Clipboard Hub preferences (app exclusions, incognito toggle, retention limits). */
@Serializable
data class ClipboardHistoryPrefs(
    val excludedApps: Set<String> = emptySet(),
    val incognitoEnabled: Boolean = false,
    val maxRetentionCount: Int = DEFAULT_MAX_RETENTION_COUNT,
    val retentionDays: Int = DEFAULT_RETENTION_DAYS,
    val blockOtpInHistory: Boolean = true,
    val syncExcludedApps: Boolean = false,
) {
    val retentionMillis: Long
        get() = retentionDays.coerceIn(MIN_RETENTION_DAYS, MAX_RETENTION_DAYS) * MILLIS_PER_DAY

    companion object {
        const val MIN_RETENTION_COUNT = 10
        const val MAX_RETENTION_COUNT = 5_000
        const val DEFAULT_MAX_RETENTION_COUNT = 500
        const val MIN_RETENTION_DAYS = 1
        const val MAX_RETENTION_DAYS = 365
        const val DEFAULT_RETENTION_DAYS = 30
        private const val MILLIS_PER_DAY = 24L * 60L * 60L * 1000L
    }
}

/**
 * Optional acceleration hook for `native/dex-store` encrypted WAL + FTS5 storage.
 * When absent or unavailable, [ClipboardHistoryDataStore] falls back cleanly to DataStore.
 */
interface ClipboardStoreAccelerator {
    val isAvailable: Boolean

    suspend fun syncPolicy(prefs: ClipboardHistoryPrefs) {}

    suspend fun onItemUpserted(item: StoredClipboardItem) {}

    suspend fun onPinsReordered(orderedPinnedIds: List<String>) {}

    suspend fun searchIds(query: String, nowMillis: Long, limit: Int): List<String>? = null
}

/**
 * Persistence store for Clipboard Hub items, reorderable pins, app exclusions, incognito toggle,
 * and retention settings, with a clean hook for optional `native/dex-store` acceleration.
 */
class ClipboardHistoryDataStore(private val dataStore: DataStore<Preferences>, private val accelerator: ClipboardStoreAccelerator? = null) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val mutex = Mutex()

    private val _prefs = MutableStateFlow(ClipboardHistoryPrefs())
    val prefs: StateFlow<ClipboardHistoryPrefs> = _prefs.asStateFlow()

    suspend fun hydratePrefs(): ClipboardHistoryPrefs = mutex.withLock {
        val raw = dataStore.data.map { it[KEY_PREFS] }.firstOrNull()
        val parsed = decodePrefs(raw)
        _prefs.value = parsed
        val acc = accelerator
        if (acc != null && acc.isAvailable) {
            runCatching { acc.syncPolicy(parsed) }
        }
        parsed
    }

    suspend fun updatePrefs(transform: (ClipboardHistoryPrefs) -> ClipboardHistoryPrefs): ClipboardHistoryPrefs = mutex.withLock {
        val updated = sanitizePrefs(transform(_prefs.value))
        dataStore.edit { prefs ->
            prefs[KEY_PREFS] = json.encodeToString(updated)
        }
        _prefs.value = updated
        val acc = accelerator
        if (acc != null && acc.isAvailable) {
            runCatching { acc.syncPolicy(updated) }
        }
        updated
    }

    suspend fun setIncognito(enabled: Boolean): ClipboardHistoryPrefs = updatePrefs { it.copy(incognitoEnabled = enabled) }

    suspend fun addExcludedApp(appId: String): ClipboardHistoryPrefs {
        val normalized = appId.trim()
        if (normalized.isEmpty()) return _prefs.value
        return updatePrefs { current ->
            current.copy(excludedApps = current.excludedApps + normalized)
        }
    }

    suspend fun removeExcludedApp(appId: String): ClipboardHistoryPrefs {
        val target = appId.trim().lowercase()
        if (target.isEmpty()) return _prefs.value
        return updatePrefs { current ->
            current.copy(excludedApps = current.excludedApps.filterNot { it.trim().lowercase() == target }.toSet())
        }
    }

    suspend fun setExcludedApps(apps: Set<String>): ClipboardHistoryPrefs = updatePrefs { current ->
        current.copy(excludedApps = apps.map { it.trim() }.filter { it.isNotEmpty() }.toSet())
    }

    suspend fun setRetention(maxCount: Int, retentionDays: Int): ClipboardHistoryPrefs = updatePrefs { current ->
        current.copy(maxRetentionCount = maxCount, retentionDays = retentionDays)
    }

    suspend fun loadAllItems(): List<StoredClipboardItem> = mutex.withLock {
        val prefs = dataStore.data.first()
        prefs.asMap().entries
            .filter { (k, _) -> k.name.startsWith(ITEM_KEY_PREFIX) }
            .mapNotNull { (_, v) -> decodeItem(v as? String) }
            .sortedWith(
                compareByDescending<StoredClipboardItem> { it.pinned }
                    .thenBy { if (it.pinned) it.pinOrder else Int.MAX_VALUE }
                    .thenByDescending { it.createdAtMillis },
            )
    }

    suspend fun upsertItem(item: StoredClipboardItem) {
        require(item.id.isNotBlank()) { "clipboard item id must not be blank" }
        mutex.withLock {
            val key = itemKey(item.id)
            dataStore.edit { prefs ->
                prefs[key] = json.encodeToString(item)
            }
        }
        val acc = accelerator
        if (acc != null && acc.isAvailable) {
            runCatching { acc.onItemUpserted(item) }
        }
    }

    suspend fun upsertAllItems(items: List<StoredClipboardItem>) {
        if (items.isEmpty()) return
        mutex.withLock {
            dataStore.edit { prefs ->
                for (item in items) {
                    if (item.id.isNotBlank()) {
                        prefs[itemKey(item.id)] = json.encodeToString(item)
                    }
                }
            }
        }
        val acc = accelerator
        if (acc != null && acc.isAvailable) {
            for (item in items) {
                runCatching { acc.onItemUpserted(item) }
            }
            val pinnedIds = items.filter { it.pinned }.sortedBy { it.pinOrder }.map { it.id }
            if (pinnedIds.isNotEmpty()) {
                runCatching { acc.onPinsReordered(pinnedIds) }
            }
        }
    }

    suspend fun deleteItem(id: String) {
        if (id.isBlank()) return
        mutex.withLock {
            dataStore.edit { prefs ->
                prefs.remove(itemKey(id))
            }
        }
    }

    suspend fun deleteAllItems(ids: Collection<String>) {
        if (ids.isEmpty()) return
        mutex.withLock {
            dataStore.edit { prefs ->
                for (id in ids) {
                    if (id.isNotBlank()) {
                        prefs.remove(itemKey(id))
                    }
                }
            }
        }
    }

    suspend fun clearItems() {
        mutex.withLock {
            val prefs = dataStore.data.first()
            val keys = prefs.asMap().keys.filter { it.name.startsWith(ITEM_KEY_PREFIX) }
            if (keys.isEmpty()) return
            dataStore.edit { mutable ->
                keys.forEach { mutable.remove(it) }
            }
        }
    }

    suspend fun acceleratedSearchIds(query: String, nowMillis: Long, limit: Int = 100): List<String>? {
        val acc = accelerator ?: return null
        if (!acc.isAvailable) return null
        return runCatching { acc.searchIds(query, nowMillis, limit) }.getOrNull()
    }

    private fun decodePrefs(raw: String?): ClipboardHistoryPrefs {
        if (raw.isNullOrBlank()) return ClipboardHistoryPrefs()
        return runCatching { sanitizePrefs(json.decodeFromString<ClipboardHistoryPrefs>(raw)) }
            .getOrElse { ClipboardHistoryPrefs() }
    }

    private fun sanitizePrefs(prefs: ClipboardHistoryPrefs): ClipboardHistoryPrefs = prefs.copy(
        excludedApps = prefs.excludedApps.map { it.trim() }.filter { it.isNotEmpty() }.toSet(),
        maxRetentionCount = prefs.maxRetentionCount.coerceIn(
            ClipboardHistoryPrefs.MIN_RETENTION_COUNT,
            ClipboardHistoryPrefs.MAX_RETENTION_COUNT,
        ),
        retentionDays = prefs.retentionDays.coerceIn(
            ClipboardHistoryPrefs.MIN_RETENTION_DAYS,
            ClipboardHistoryPrefs.MAX_RETENTION_DAYS,
        ),
    )

    private fun decodeItem(raw: String?): StoredClipboardItem? {
        if (raw.isNullOrBlank()) return null
        return runCatching { json.decodeFromString<StoredClipboardItem>(raw) }.getOrNull()
    }

    private fun itemKey(id: String): Preferences.Key<String> = stringPreferencesKey("$ITEM_KEY_PREFIX${DataStoreOfflineQueueStorage.encodeKeySegment(id)}")

    companion object {
        val KEY_PREFS = stringPreferencesKey("clipboard.prefs.v1")
        private const val ITEM_KEY_PREFIX = "clipboard.item.v1."
    }
}
