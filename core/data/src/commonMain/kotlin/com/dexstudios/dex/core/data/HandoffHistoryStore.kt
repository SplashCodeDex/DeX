package com.dexstudios.dex.core.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Persisted Full Handoff link record feeding the Unified Searchable Timeline. */
@Serializable
data class HandoffRecord(
    val id: String,
    val url: String,
    val kind: String,
    val timestampSec: Long? = null,
    val title: String? = null,
    val direction: String,
    val deviceFingerprint: String,
    val deviceAlias: String = "",
    val timestampMillis: Long,
)

/**
 * DataStore-backed persistence for sent and received Full Handoff links (bounded to [MAX_ENTRIES]).
 */
class HandoffHistoryStore(private val dataStore: DataStore<Preferences>) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val mutex = Mutex()
    private var loaded = false

    private val _records = MutableStateFlow<List<HandoffRecord>>(emptyList())
    val records: StateFlow<List<HandoffRecord>> = _records.asStateFlow()

    suspend fun hydrate(): List<HandoffRecord> = mutex.withLock {
        val list = readLocked()
        _records.value = list
        loaded = true
        list
    }

    suspend fun record(entry: HandoffRecord): HandoffRecord = mutex.withLock {
        ensureLoadedLocked()
        val updated = (listOf(entry) + _records.value.filterNot { it.id == entry.id })
            .sortedByDescending { it.timestampMillis }
            .take(MAX_ENTRIES)
        writeLocked(updated)
        _records.value = updated
        entry
    }

    suspend fun delete(id: String) {
        if (id.isBlank()) return
        mutex.withLock {
            ensureLoadedLocked()
            val updated = _records.value.filterNot { it.id == id }
            writeLocked(updated)
            _records.value = updated
        }
    }

    suspend fun clear() {
        mutex.withLock {
            dataStore.edit { prefs -> prefs.remove(KEY_HANDOFF_HISTORY) }
            _records.value = emptyList()
            loaded = true
        }
    }

    private suspend fun ensureLoadedLocked() {
        if (!loaded) {
            _records.value = readLocked()
            loaded = true
        }
    }

    private suspend fun readLocked(): List<HandoffRecord> {
        val raw = dataStore.data.map { it[KEY_HANDOFF_HISTORY] }.firstOrNull() ?: return emptyList()
        return runCatching {
            json.decodeFromString<List<HandoffRecord>>(raw)
                .sortedByDescending { it.timestampMillis }
        }.getOrElse { emptyList() }
    }

    private suspend fun writeLocked(list: List<HandoffRecord>) {
        dataStore.edit { prefs ->
            prefs[KEY_HANDOFF_HISTORY] = json.encodeToString(list)
        }
    }

    companion object {
        const val MAX_ENTRIES = 200
        val KEY_HANDOFF_HISTORY = stringPreferencesKey("handoff.history.v1")
    }
}
