package com.dexstudios.dex.core.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.dexstudios.dex.core.network.HashUtils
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

/** Transport mode for Pro walk-away notification hiding. */
@Serializable
enum class WalkAwayProximityMode {
    BLE_WITH_LAN_FALLBACK,
    LAN_ONLY,
    OFF,
}

/** Persisted Phone Notifications mirroring preferences. */
@Serializable
data class NotificationPrefs(
    val mutedPackages: Set<String> = emptySet(),
    val dismissedRetentionDays: Int = DEFAULT_RETENTION_DAYS,
    val autoPauseMediaOnIncomingCall: Boolean = true,
    val walkAwayEnabled: Boolean = true,
    val walkAwayMode: WalkAwayProximityMode = WalkAwayProximityMode.BLE_WITH_LAN_FALLBACK,
) {
    val effectiveRetentionDays: Int
        get() = dismissedRetentionDays.coerceIn(MIN_RETENTION_DAYS, MAX_RETENTION_DAYS)

    val retentionMillis: Long
        get() = effectiveRetentionDays * MILLIS_PER_DAY

    companion object {
        const val MIN_RETENTION_DAYS = 1
        const val MAX_RETENTION_DAYS = 30
        const val DEFAULT_RETENTION_DAYS = 7
        const val MILLIS_PER_DAY = 24L * 60L * 60L * 1000L
    }
}

/** One persisted dismissed phone notification retained for 1–30 days. */
@Serializable
data class StoredDismissedNotification(
    val key: String,
    val packageName: String,
    val appName: String,
    val title: String? = null,
    val body: String? = null,
    val timestampMillis: Long,
    val dismissedAtMillis: Long,
    val source: String,
)

/**
 * DataStore-backed preferences and dismissed notification history store (Phase 5).
 */
class NotificationPrefsStore(private val dataStore: DataStore<Preferences>) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val mutex = Mutex()

    private val _prefs = MutableStateFlow(NotificationPrefs())
    val prefs: StateFlow<NotificationPrefs> = _prefs.asStateFlow()

    private val _dismissedHistory = MutableStateFlow<List<StoredDismissedNotification>>(emptyList())
    val dismissedHistory: StateFlow<List<StoredDismissedNotification>> = _dismissedHistory.asStateFlow()

    suspend fun hydrate(nowMillis: Long = HashUtils.currentTimeMillis()) {
        mutex.withLock {
            val rawPrefs = dataStore.data.map { it[KEY_PREFS] }.firstOrNull()
            val parsedPrefs = decodePrefs(rawPrefs)
            _prefs.value = parsedPrefs

            val rawHistory = dataStore.data.map { it[KEY_DISMISSED] }.firstOrNull()
            val cutoff = nowMillis - parsedPrefs.retentionMillis
            val loaded = decodeHistory(rawHistory)
                .filter { it.dismissedAtMillis > cutoff }
                .sortedByDescending { it.dismissedAtMillis }
                .take(MAX_DISMISSED_HISTORY)
            _dismissedHistory.value = loaded
        }
    }

    suspend fun mutePackage(packageName: String): NotificationPrefs {
        val normalized = normalizePackage(packageName)
        if (normalized.isEmpty()) return _prefs.value
        return updatePrefs { it.copy(mutedPackages = it.mutedPackages + normalized) }
    }

    suspend fun unmutePackage(packageName: String): NotificationPrefs {
        val normalized = normalizePackage(packageName)
        if (normalized.isEmpty()) return _prefs.value
        return updatePrefs { it.copy(mutedPackages = it.mutedPackages - normalized) }
    }

    suspend fun setMutedPackages(packages: Set<String>): NotificationPrefs = updatePrefs {
        it.copy(mutedPackages = packages.map(::normalizePackage).filter { pkg -> pkg.isNotEmpty() }.toSet())
    }

    suspend fun setDismissedRetentionDays(days: Int): NotificationPrefs = updatePrefs {
        it.copy(dismissedRetentionDays = days.coerceIn(NotificationPrefs.MIN_RETENTION_DAYS, NotificationPrefs.MAX_RETENTION_DAYS))
    }

    suspend fun setAutoPauseMediaOnIncomingCall(enabled: Boolean): NotificationPrefs = updatePrefs {
        it.copy(autoPauseMediaOnIncomingCall = enabled)
    }

    suspend fun setWalkAwayEnabled(enabled: Boolean): NotificationPrefs = updatePrefs {
        it.copy(walkAwayEnabled = enabled)
    }

    suspend fun setWalkAwayMode(mode: WalkAwayProximityMode): NotificationPrefs = updatePrefs {
        it.copy(walkAwayMode = mode)
    }

    suspend fun updatePrefs(transform: (NotificationPrefs) -> NotificationPrefs): NotificationPrefs = mutex.withLock {
        val updated = sanitizePrefs(transform(_prefs.value))
        dataStore.edit { prefs ->
            prefs[KEY_PREFS] = json.encodeToString(updated)
        }
        _prefs.value = updated
        updated
    }

    suspend fun appendDismissed(record: StoredDismissedNotification, nowMillis: Long = HashUtils.currentTimeMillis()) {
        mutex.withLock {
            val cutoff = nowMillis - _prefs.value.retentionMillis
            val updated = (listOf(record) + _dismissedHistory.value)
                .filter { it.dismissedAtMillis > cutoff }
                .sortedByDescending { it.dismissedAtMillis }
                .take(MAX_DISMISSED_HISTORY)
            dataStore.edit { prefs ->
                prefs[KEY_DISMISSED] = json.encodeToString(updated)
            }
            _dismissedHistory.value = updated
        }
    }

    suspend fun purgeExpiredDismissed(nowMillis: Long = HashUtils.currentTimeMillis()): Int = mutex.withLock {
        val cutoff = nowMillis - _prefs.value.retentionMillis
        val before = _dismissedHistory.value
        val kept = before.filter { it.dismissedAtMillis > cutoff }
        val removed = (before.size - kept.size).coerceAtLeast(0)
        if (removed > 0) {
            dataStore.edit { prefs ->
                prefs[KEY_DISMISSED] = json.encodeToString(kept)
            }
            _dismissedHistory.value = kept
        }
        removed
    }

    suspend fun clearDismissedHistory() {
        mutex.withLock {
            dataStore.edit { prefs -> prefs.remove(KEY_DISMISSED) }
            _dismissedHistory.value = emptyList()
        }
    }

    private fun decodePrefs(raw: String?): NotificationPrefs {
        if (raw.isNullOrBlank()) return NotificationPrefs()
        return runCatching { sanitizePrefs(json.decodeFromString<NotificationPrefs>(raw)) }
            .getOrElse { NotificationPrefs() }
    }

    private fun sanitizePrefs(prefs: NotificationPrefs): NotificationPrefs = prefs.copy(
        mutedPackages = prefs.mutedPackages.map(::normalizePackage).filter { it.isNotEmpty() }.toSet(),
        dismissedRetentionDays = prefs.dismissedRetentionDays.coerceIn(
            NotificationPrefs.MIN_RETENTION_DAYS,
            NotificationPrefs.MAX_RETENTION_DAYS,
        ),
    )

    private fun decodeHistory(raw: String?): List<StoredDismissedNotification> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<StoredDismissedNotification>>(raw) }
            .getOrElse { emptyList() }
    }

    private fun normalizePackage(pkg: String): String = pkg.trim().lowercase()

    companion object {
        const val MAX_DISMISSED_HISTORY = 500
        val KEY_PREFS = stringPreferencesKey("notifications.prefs.v1")
        val KEY_DISMISSED = stringPreferencesKey("notifications.dismissed.v1")
    }
}
