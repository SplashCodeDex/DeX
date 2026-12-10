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

/** Serialized Free/Pro entitlement state persisted in DataStore. */
@Serializable
data class StoredEntitlementRecord(val tier: String = TIER_FREE, val licenseId: String? = null, val verifiedAtMillis: Long? = null) {
    companion object {
        const val TIER_FREE = "FREE"
        const val TIER_PRO = "PRO"
    }
}

/**
 * DataStore-backed persistence primitive for user entitlement state (Free vs Pro).
 *
 * Corrupt or missing entries degrade safely to [StoredEntitlementRecord.TIER_FREE] so
 * entitlement persistence never blocks startup.
 */
class DataStoreEntitlementStorage(private val dataStore: DataStore<Preferences>) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val mutex = Mutex()

    private val _state = MutableStateFlow(StoredEntitlementRecord())
    val state: StateFlow<StoredEntitlementRecord> = _state.asStateFlow()

    /** Loads the persisted entitlement snapshot into [state] and returns it. */
    suspend fun hydrate(): StoredEntitlementRecord = mutex.withLock {
        val raw = dataStore.data.map { it[KEY_ENTITLEMENT] }.firstOrNull()
        val parsed = decode(raw)
        _state.value = parsed
        parsed
    }

    /** Persists [record] atomically and publishes it to [state]. */
    suspend fun save(record: StoredEntitlementRecord) {
        val normalized = record.copy(
            tier = if (record.tier.equals(StoredEntitlementRecord.TIER_PRO, ignoreCase = true)) {
                StoredEntitlementRecord.TIER_PRO
            } else {
                StoredEntitlementRecord.TIER_FREE
            },
            licenseId = record.licenseId?.trim()?.takeIf { it.isNotEmpty() },
        )
        mutex.withLock {
            dataStore.edit { prefs ->
                prefs[KEY_ENTITLEMENT] = json.encodeToString(normalized)
            }
            _state.value = normalized
        }
    }

    /** Resets persisted entitlement back to Free. */
    suspend fun clear() {
        mutex.withLock {
            dataStore.edit { prefs ->
                prefs.remove(KEY_ENTITLEMENT)
            }
            _state.value = StoredEntitlementRecord()
        }
    }

    private fun decode(raw: String?): StoredEntitlementRecord {
        if (raw.isNullOrBlank()) return StoredEntitlementRecord()
        return runCatching {
            val decoded = json.decodeFromString<StoredEntitlementRecord>(raw)
            val normalizedTier = if (decoded.tier.equals(StoredEntitlementRecord.TIER_PRO, ignoreCase = true)) {
                StoredEntitlementRecord.TIER_PRO
            } else {
                StoredEntitlementRecord.TIER_FREE
            }
            decoded.copy(tier = normalizedTier)
        }.getOrElse { StoredEntitlementRecord() }
    }

    companion object {
        val KEY_ENTITLEMENT = stringPreferencesKey("entitlement.snapshot.v1")
    }
}
