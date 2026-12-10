package com.dexstudios.dex.core.network.services

import com.dexstudios.dex.core.data.BatteryAlertPrefs
import com.dexstudios.dex.core.data.BatteryAlertPrefsStore
import com.dexstudios.dex.core.domain.battery.BatteryAlert
import com.dexstudios.dex.core.domain.battery.BatteryAlertConfig
import com.dexstudios.dex.core.domain.battery.BatteryAlertEngine
import com.dexstudios.dex.core.domain.battery.BatteryTelemetryReading
import com.dexstudios.dex.core.domain.battery.QuietHoursWindow
import com.dexstudios.dex.core.network.HardwareTelemetry
import com.dexstudios.dex.core.network.HashUtils
import com.dexstudios.dex.core.protocol.FieldNames
import com.dexstudios.dex.core.protocol.MessageTypes
import com.dexstudios.dex.core.protocol.ProtocolEnvelope
import com.dexstudios.dex.core.protocol.TelemetryPayload
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Two-way Battery Monitor & Alert service (Phase 4):
 * - Evaluates inbound peer `telemetry` frames (phone -> PC and laptop -> phone) through
 *   [BatteryAlertEngine] backed by [BatteryAlertPrefsStore].
 * - Builds outbound `telemetry` payloads carrying `battery`, `isCharging`, `hasBattery`,
 *   `deviceRole`, and user thresholds so desktop laptops report battery to connected phones
 *   while desktop towers (`hasBattery = false`) are skipped cleanly.
 */
class BatteryMonitorService(
    private val prefsStore: BatteryAlertPrefsStore,
    private val hardwareTelemetry: HardwareTelemetry,
    private val nowMillis: () -> Long = { HashUtils.currentTimeMillis() },
    private val localMinuteOfDayProvider: () -> Int = ::defaultLocalMinuteOfDay,
) {
    /** Outbound WS sender (`targetFingerprint == null` broadcasts to all trusted peers). */
    @Volatile
    var outboundSender: (suspend (targetFingerprint: String?, envelopeJson: String) -> Boolean)? = null

    val engine: BatteryAlertEngine = BatteryAlertEngine(
        configProvider = { prefsStore.prefs.value.toDomainConfig() },
    )

    val prefs: StateFlow<BatteryAlertPrefs>
        get() = prefsStore.prefs

    private val _peerBatteries = MutableStateFlow<Map<String, BatteryTelemetryReading>>(emptyMap())
    val peerBatteries: StateFlow<Map<String, BatteryTelemetryReading>> = _peerBatteries.asStateFlow()

    private val _alerts = MutableSharedFlow<BatteryAlert>(extraBufferCapacity = 32)
    val alerts: SharedFlow<BatteryAlert> = _alerts.asSharedFlow()

    suspend fun hydrate() {
        prefsStore.hydrate()
    }

    /** Processes an inbound `telemetry` payload from a trusted peer and emits a [BatteryAlert] on threshold crossing. */
    fun onRemoteTelemetry(senderFingerprint: String, senderAlias: String, payload: TelemetryPayload): BatteryAlert? {
        if (senderFingerprint.isBlank()) return null
        val reading = BatteryTelemetryReading(
            deviceFingerprint = senderFingerprint,
            deviceAlias = senderAlias.ifBlank { "Paired Device" },
            deviceRole = payload.deviceRole ?: FieldNames.ROLE_PHONE,
            batteryPct = payload.battery,
            isCharging = payload.isCharging == true,
            hasBattery = payload.hasBattery ?: (payload.battery != null && payload.battery in 0..100),
            timestampMillis = nowMillis(),
        )
        _peerBatteries.update { it + (senderFingerprint to reading) }

        val alert = engine.evaluate(reading, localMinuteOfDay = localMinuteOfDayProvider())
        if (alert != null) {
            _alerts.tryEmit(alert)
        }
        return alert
    }

    /** Builds the local device's extended `telemetry` payload (returns null for desktop towers with no battery and no Wi-Fi info). */
    fun buildLocalTelemetryPayload(): TelemetryPayload? {
        val hasBat = hardwareTelemetry.hasBattery()
        val level = hardwareTelemetry.getBatteryLevel().takeIf { hasBat && it in 0..100 }
        val charging = if (hasBat) hardwareTelemetry.isCharging() else false
        val (ssid, rssi) = hardwareTelemetry.getWifiInfo()
        val effectiveRssi = rssi.takeIf { it != HardwareTelemetry.RSSI_INVALID }
        if (!hasBat && ssid == null && effectiveRssi == null) {
            return null
        }
        val currentPrefs = prefsStore.prefs.value
        return TelemetryPayload(
            battery = level,
            isCharging = charging,
            hasBattery = hasBat,
            deviceRole = hardwareTelemetry.deviceRole(),
            lowAlertThreshold = currentPrefs.lowThresholdPct,
            unplugTargetPct = currentPrefs.unplugTargetPct,
            wifiSsid = ssid,
            wifiRssi = effectiveRssi,
        )
    }

    /** Sends local laptop/phone battery telemetry to [targetFingerprint] (or all trusted peers when null). */
    suspend fun pushLocalTelemetry(targetFingerprint: String? = null): Boolean {
        val payload = buildLocalTelemetryPayload() ?: return false
        val frame = ProtocolEnvelope.envelopeOfPayload(MessageTypes.TELEMETRY, payload)
        return outboundSender?.invoke(targetFingerprint, frame) == true
    }

    fun onPeerDisconnected(fingerprint: String) {
        engine.resetDevice(fingerprint)
        _peerBatteries.update { it - fingerprint }
    }

    suspend fun updatePrefs(transform: (BatteryAlertPrefs) -> BatteryAlertPrefs): BatteryAlertPrefs = prefsStore.update(transform)

    private fun BatteryAlertPrefs.toDomainConfig(): BatteryAlertConfig = BatteryAlertConfig(
        lowBatteryThresholdPct = lowThresholdPct,
        unplugTargetPct = unplugTargetPct,
        hysteresisPct = hysteresisPct,
        enableLowBatteryAlerts = enableLowBatteryAlerts,
        enableUnplugTargetAlerts = enableUnplugTargetAlerts,
        quietHours = if (quietHoursEnabled) {
            QuietHoursWindow(
                startMinuteOfDay = quietHoursStartMinute.coerceIn(0, QuietHoursWindow.MINUTES_PER_DAY - 1),
                endMinuteOfDay = quietHoursEndMinute.coerceIn(0, QuietHoursWindow.MINUTES_PER_DAY - 1),
            )
        } else {
            null
        },
    )

    companion object {
        private const val MILLIS_PER_DAY = 24L * 60L * 60L * 1000L
        private const val MILLIS_PER_MINUTE = 60L * 1000L

        internal fun defaultLocalMinuteOfDay(): Int {
            val ms = HashUtils.currentTimeMillis()
            val mod = ((ms % MILLIS_PER_DAY) + MILLIS_PER_DAY) % MILLIS_PER_DAY
            return (mod / MILLIS_PER_MINUTE).toInt().coerceIn(0, QuietHoursWindow.MINUTES_PER_DAY - 1)
        }
    }
}
