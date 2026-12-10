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

/**
 * Persisted preferences for two-way battery alerts (Phase 4):
 * - Low-battery alert threshold (default 20%, range 5..50%)
 * - Unplug-target alert threshold (default 80%, range 50..100%)
 * - Hysteresis band (default 3%, range 1..15%)
 * - Quiet hours window in minutes since midnight (`0..1439`)
 */
@Serializable
data class BatteryAlertPrefs(
    val lowThresholdPct: Int = DEFAULT_LOW_THRESHOLD_PCT,
    val unplugTargetPct: Int = DEFAULT_UNPLUG_TARGET_PCT,
    val hysteresisPct: Int = DEFAULT_HYSTERESIS_PCT,
    val enableLowBatteryAlerts: Boolean = true,
    val enableUnplugTargetAlerts: Boolean = true,
    val quietHoursEnabled: Boolean = false,
    val quietHoursStartMinute: Int = DEFAULT_QUIET_START_MINUTE,
    val quietHoursEndMinute: Int = DEFAULT_QUIET_END_MINUTE,
) {
    companion object {
        const val DEFAULT_LOW_THRESHOLD_PCT = 20
        const val DEFAULT_UNPLUG_TARGET_PCT = 80
        const val DEFAULT_HYSTERESIS_PCT = 3
        const val MIN_LOW_THRESHOLD_PCT = 5
        const val MAX_LOW_THRESHOLD_PCT = 50
        const val MIN_UNPLUG_TARGET_PCT = 50
        const val MAX_UNPLUG_TARGET_PCT = 100
        const val MIN_HYSTERESIS_PCT = 1
        const val MAX_HYSTERESIS_PCT = 15
        const val MINUTES_PER_DAY = 24 * 60
        const val DEFAULT_QUIET_START_MINUTE = 22 * 60
        const val DEFAULT_QUIET_END_MINUTE = 7 * 60
    }
}

/** DataStore-backed persistence for two-way battery alert thresholds and quiet hours. */
class BatteryAlertPrefsStore(private val dataStore: DataStore<Preferences>) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val mutex = Mutex()

    private val _prefs = MutableStateFlow(BatteryAlertPrefs())
    val prefs: StateFlow<BatteryAlertPrefs> = _prefs.asStateFlow()

    suspend fun hydrate(): BatteryAlertPrefs = mutex.withLock {
        val raw = dataStore.data.map { it[KEY_BATTERY_PREFS] }.firstOrNull()
        val parsed = decode(raw)
        _prefs.value = parsed
        parsed
    }

    suspend fun update(transform: (BatteryAlertPrefs) -> BatteryAlertPrefs): BatteryAlertPrefs = mutex.withLock {
        val updated = sanitize(transform(_prefs.value))
        dataStore.edit { prefs ->
            prefs[KEY_BATTERY_PREFS] = json.encodeToString(updated)
        }
        _prefs.value = updated
        updated
    }

    suspend fun setLowThreshold(pct: Int): BatteryAlertPrefs = update { it.copy(lowThresholdPct = pct) }

    suspend fun setUnplugTarget(pct: Int): BatteryAlertPrefs = update { it.copy(unplugTargetPct = pct) }

    suspend fun setQuietHours(enabled: Boolean, startMinute: Int = _prefs.value.quietHoursStartMinute, endMinute: Int = _prefs.value.quietHoursEndMinute): BatteryAlertPrefs = update {
        it.copy(
            quietHoursEnabled = enabled,
            quietHoursStartMinute = startMinute,
            quietHoursEndMinute = endMinute,
        )
    }

    private fun decode(raw: String?): BatteryAlertPrefs {
        if (raw.isNullOrBlank()) return BatteryAlertPrefs()
        return runCatching { sanitize(json.decodeFromString<BatteryAlertPrefs>(raw)) }
            .getOrElse { BatteryAlertPrefs() }
    }

    private fun sanitize(prefs: BatteryAlertPrefs): BatteryAlertPrefs = prefs.copy(
        lowThresholdPct = prefs.lowThresholdPct.coerceIn(
            BatteryAlertPrefs.MIN_LOW_THRESHOLD_PCT,
            BatteryAlertPrefs.MAX_LOW_THRESHOLD_PCT,
        ),
        unplugTargetPct = prefs.unplugTargetPct.coerceIn(
            BatteryAlertPrefs.MIN_UNPLUG_TARGET_PCT,
            BatteryAlertPrefs.MAX_UNPLUG_TARGET_PCT,
        ),
        hysteresisPct = prefs.hysteresisPct.coerceIn(
            BatteryAlertPrefs.MIN_HYSTERESIS_PCT,
            BatteryAlertPrefs.MAX_HYSTERESIS_PCT,
        ),
        quietHoursStartMinute = prefs.quietHoursStartMinute.coerceIn(0, BatteryAlertPrefs.MINUTES_PER_DAY - 1),
        quietHoursEndMinute = prefs.quietHoursEndMinute.coerceIn(0, BatteryAlertPrefs.MINUTES_PER_DAY - 1),
    )

    companion object {
        val KEY_BATTERY_PREFS = stringPreferencesKey("battery.alert_prefs.v1")
    }
}
