package com.dexstudios.dex.core.domain.battery

import com.dexstudios.dex.core.protocol.FieldNames

/**
 * Daily quiet-hours window expressed in local minutes since midnight (`0..1439`).
 * Supports both overnight spans (e.g., 22:00 -> 07:00) and same-day spans (e.g., 13:00 -> 14:30).
 */
data class QuietHoursWindow(val startMinuteOfDay: Int, val endMinuteOfDay: Int) {
    init {
        require(startMinuteOfDay in 0 until MINUTES_PER_DAY) { "startMinuteOfDay must be in 0..1439" }
        require(endMinuteOfDay in 0 until MINUTES_PER_DAY) { "endMinuteOfDay must be in 0..1439" }
    }

    fun contains(minuteOfDay: Int): Boolean {
        val normalized = ((minuteOfDay % MINUTES_PER_DAY) + MINUTES_PER_DAY) % MINUTES_PER_DAY
        return if (startMinuteOfDay == endMinuteOfDay) {
            false
        } else if (startMinuteOfDay < endMinuteOfDay) {
            normalized in startMinuteOfDay until endMinuteOfDay
        } else {
            // Overnight window: e.g. 22:00..23:59 OR 00:00..06:59
            normalized >= startMinuteOfDay || normalized < endMinuteOfDay
        }
    }

    companion object {
        const val MINUTES_PER_DAY = 24 * 60

        fun ofHours(startHour: Int, startMinute: Int = 0, endHour: Int, endMinute: Int = 0): QuietHoursWindow = QuietHoursWindow(
            startMinuteOfDay = startHour * 60 + startMinute,
            endMinuteOfDay = endHour * 60 + endMinute,
        )
    }
}

/** User preferences for two-way battery alerts (phone -> PC and laptop -> phone). */
data class BatteryAlertConfig(
    val lowBatteryThresholdPct: Int = DEFAULT_LOW_THRESHOLD_PCT,
    val unplugTargetPct: Int = DEFAULT_UNPLUG_TARGET_PCT,
    val hysteresisPct: Int = DEFAULT_HYSTERESIS_PCT,
    val enableLowBatteryAlerts: Boolean = true,
    val enableUnplugTargetAlerts: Boolean = true,
    val quietHours: QuietHoursWindow? = null,
) {
    val effectiveLowThreshold: Int
        get() = lowBatteryThresholdPct.coerceIn(MIN_LOW_THRESHOLD_PCT, MAX_LOW_THRESHOLD_PCT)

    val effectiveUnplugTarget: Int
        get() = unplugTargetPct.coerceIn(MIN_UNPLUG_TARGET_PCT, MAX_UNPLUG_TARGET_PCT)

    val effectiveHysteresis: Int
        get() = hysteresisPct.coerceIn(1, 15)

    companion object {
        const val DEFAULT_LOW_THRESHOLD_PCT = 20
        const val DEFAULT_UNPLUG_TARGET_PCT = 80
        const val DEFAULT_HYSTERESIS_PCT = 3
        const val MIN_LOW_THRESHOLD_PCT = 5
        const val MAX_LOW_THRESHOLD_PCT = 50
        const val MIN_UNPLUG_TARGET_PCT = 50
        const val MAX_UNPLUG_TARGET_PCT = 100
    }
}

/** One inbound telemetry sample for a paired peer (phone, tablet, laptop, or desktop tower). */
data class BatteryTelemetryReading(
    val deviceFingerprint: String,
    val deviceAlias: String,
    val deviceRole: String = FieldNames.ROLE_PHONE,
    val batteryPct: Int?,
    val isCharging: Boolean,
    val hasBattery: Boolean = true,
    val timestampMillis: Long,
)

enum class BatteryAlertKind {
    LOW_BATTERY,
    UNPLUG_TARGET_REACHED,
}

data class BatteryAlert(
    val deviceFingerprint: String,
    val deviceAlias: String,
    val deviceRole: String,
    val kind: BatteryAlertKind,
    val batteryPct: Int,
    val thresholdPct: Int,
    val timestampMillis: Long,
)

/**
 * Pure-KMP two-way battery alert state machine (Phase 4):
 * - Alerts once per threshold crossing for low battery (default 20%) and unplug target
 *   (default 80%).
 * - Applies hysteresis (default 3%) so hovering around 19–21% or 79–81% never spams alerts.
 * - Honors configurable [QuietHoursWindow] via injected local minute-of-day.
 * - Skips desktop towers / devices reporting `hasBattery = false` or null battery percentage.
 */
class BatteryAlertEngine(private val configProvider: () -> BatteryAlertConfig = { BatteryAlertConfig() }) {
    constructor(config: BatteryAlertConfig) : this({ config })

    private data class DeviceLatchState(val lowAlertLatched: Boolean = false, val unplugAlertLatched: Boolean = false)

    private val latches = HashMap<String, DeviceLatchState>()

    /**
     * Evaluates one telemetry reading and returns a [BatteryAlert] if a threshold crossing
     * should notify the user, or null otherwise.
     *
     * @param localMinuteOfDay Current local time in minutes since midnight (`0..1439`).
     */
    fun evaluate(reading: BatteryTelemetryReading, localMinuteOfDay: Int = 12 * 60): BatteryAlert? {
        if (reading.deviceFingerprint.isBlank()) return null

        // Desktop towers without a battery (or missing/invalid percentage) are silently skipped.
        val pct = reading.batteryPct
        if (!reading.hasBattery || pct == null || pct !in 0..100) {
            latches.remove(reading.deviceFingerprint)
            return null
        }

        val config = configProvider()
        val lowThreshold = config.effectiveLowThreshold
        val unplugTarget = config.effectiveUnplugTarget
        val hysteresis = config.effectiveHysteresis
        val inQuietHours = config.quietHours?.contains(localMinuteOfDay) == true

        var state = latches[reading.deviceFingerprint] ?: DeviceLatchState()

        // Release latches once battery clearly leaves the hysteresis band or flips charging state.
        if (state.lowAlertLatched && (reading.isCharging || pct >= lowThreshold + hysteresis)) {
            state = state.copy(lowAlertLatched = false)
        }
        if (state.unplugAlertLatched && (!reading.isCharging || pct <= unplugTarget - hysteresis)) {
            state = state.copy(unplugAlertLatched = false)
        }

        var emitted: BatteryAlert? = null

        if (!inQuietHours) {
            if (config.enableLowBatteryAlerts && !reading.isCharging && pct <= lowThreshold && !state.lowAlertLatched) {
                state = state.copy(lowAlertLatched = true)
                emitted = BatteryAlert(
                    deviceFingerprint = reading.deviceFingerprint,
                    deviceAlias = reading.deviceAlias,
                    deviceRole = reading.deviceRole,
                    kind = BatteryAlertKind.LOW_BATTERY,
                    batteryPct = pct,
                    thresholdPct = lowThreshold,
                    timestampMillis = reading.timestampMillis,
                )
            } else if (config.enableUnplugTargetAlerts && reading.isCharging && pct >= unplugTarget && !state.unplugAlertLatched) {
                state = state.copy(unplugAlertLatched = true)
                emitted = BatteryAlert(
                    deviceFingerprint = reading.deviceFingerprint,
                    deviceAlias = reading.deviceAlias,
                    deviceRole = reading.deviceRole,
                    kind = BatteryAlertKind.UNPLUG_TARGET_REACHED,
                    batteryPct = pct,
                    thresholdPct = unplugTarget,
                    timestampMillis = reading.timestampMillis,
                )
            }
        }

        latches[reading.deviceFingerprint] = state
        return emitted
    }

    fun resetDevice(deviceFingerprint: String) {
        latches.remove(deviceFingerprint)
    }

    fun clear() {
        latches.clear()
    }
}
