package com.dexstudios.dex.core.domain.battery

import com.dexstudios.dex.core.protocol.FieldNames
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class BatteryAlertEngineTest {

    @Test
    fun `low battery and unplug target fire once per crossing with hysteresis`() {
        val engine = BatteryAlertEngine(
            BatteryAlertConfig(
                lowBatteryThresholdPct = 20,
                unplugTargetPct = 80,
                hysteresisPct = 3,
            ),
        )

        // Normal discharging above threshold -> no alert.
        assertNull(engine.evaluate(reading(pct = 25, charging = false)))

        // Crosses 20% -> emits LOW_BATTERY once.
        val lowAlert = assertNotNull(engine.evaluate(reading(pct = 20, charging = false)))
        assertEquals(BatteryAlertKind.LOW_BATTERY, lowAlert.kind)
        assertEquals(20, lowAlert.thresholdPct)

        // Hovering 19 -> 21 -> 20 -> 22 must NOT re-alert (still inside hysteresis band < 23).
        assertNull(engine.evaluate(reading(pct = 19, charging = false)))
        assertNull(engine.evaluate(reading(pct = 21, charging = false)))
        assertNull(engine.evaluate(reading(pct = 20, charging = false)))
        assertNull(engine.evaluate(reading(pct = 22, charging = false)))

        // Plugging in clears low latch; charging up to 80% emits UNPLUG_TARGET_REACHED once.
        assertNull(engine.evaluate(reading(pct = 50, charging = true)))
        val unplugAlert = assertNotNull(engine.evaluate(reading(pct = 80, charging = true)))
        assertEquals(BatteryAlertKind.UNPLUG_TARGET_REACHED, unplugAlert.kind)

        // Hovering 79 -> 80 -> 81 while plugged in must NOT spam (hysteresis release is <= 77).
        assertNull(engine.evaluate(reading(pct = 79, charging = true)))
        assertNull(engine.evaluate(reading(pct = 80, charging = true)))
        assertNull(engine.evaluate(reading(pct = 81, charging = true)))

        // Unplugging resets unplug latch; dropping back to 20% re-triggers LOW_BATTERY cleanly.
        assertNull(engine.evaluate(reading(pct = 78, charging = false)))
        val secondLow = assertNotNull(engine.evaluate(reading(pct = 18, charging = false)))
        assertEquals(BatteryAlertKind.LOW_BATTERY, secondLow.kind)
    }

    @Test
    fun `quiet hours suppress alerts overnight and resume cleanly after window`() {
        val engine = BatteryAlertEngine(
            BatteryAlertConfig(
                lowBatteryThresholdPct = 20,
                quietHours = QuietHoursWindow.ofHours(startHour = 22, endHour = 7),
            ),
        )

        // 23:30 and 03:00 are inside overnight quiet hours -> suppressed.
        assertNull(engine.evaluate(reading(pct = 15, charging = false), localMinuteOfDay = 23 * 60 + 30))
        assertNull(engine.evaluate(reading(pct = 14, charging = false), localMinuteOfDay = 3 * 60))

        // 07:00 is outside quiet hours -> alerts once.
        val morningAlert = assertNotNull(engine.evaluate(reading(pct = 14, charging = false), localMinuteOfDay = 7 * 60))
        assertEquals(BatteryAlertKind.LOW_BATTERY, morningAlert.kind)
    }

    @Test
    fun `desktop tower with no battery is skipped cleanly while laptop alerts phone`() {
        val engine = BatteryAlertEngine()

        // Desktop tower without battery -> skipped even if batteryPct is 0 or null.
        assertNull(
            engine.evaluate(
                BatteryTelemetryReading(
                    deviceFingerprint = "fp-tower",
                    deviceAlias = "Gaming PC",
                    deviceRole = FieldNames.ROLE_DESKTOP,
                    batteryPct = null,
                    isCharging = false,
                    hasBattery = false,
                    timestampMillis = 1_000L,
                ),
            ),
        )

        // Laptop with low battery -> alerts connected phone.
        val laptopAlert = assertNotNull(
            engine.evaluate(
                BatteryTelemetryReading(
                    deviceFingerprint = "fp-laptop",
                    deviceAlias = "ThinkPad",
                    deviceRole = FieldNames.ROLE_LAPTOP,
                    batteryPct = 15,
                    isCharging = false,
                    hasBattery = true,
                    timestampMillis = 2_000L,
                ),
            ),
        )
        assertEquals(FieldNames.ROLE_LAPTOP, laptopAlert.deviceRole)
        assertEquals(BatteryAlertKind.LOW_BATTERY, laptopAlert.kind)
    }

    private fun reading(pct: Int, charging: Boolean) = BatteryTelemetryReading(
        deviceFingerprint = "fp-phone",
        deviceAlias = "Pixel",
        deviceRole = FieldNames.ROLE_PHONE,
        batteryPct = pct,
        isCharging = charging,
        hasBattery = true,
        timestampMillis = 1_000L,
    )
}
