package com.dexstudios.dex.proximity

import com.dexstudios.dex.core.data.RotatingBleBeacon
import com.dexstudios.dex.core.data.WalkAwayProximityMode
import com.dexstudios.dex.core.domain.notifications.ProximityReason
import com.dexstudios.dex.core.domain.notifications.ProximityState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class BleProximityMonitorTest {

    private val secret = "paired-shared-secret-32bytes-test!".encodeToByteArray()

    @Test
    fun `rotating BLE beacon matching and hysteresis near to away transitions`() {
        val sm = ProximityStateMachine(
            nearRssiThresholdDbm = -78,
            awayRssiThresholdDbm = -86,
            awayTimeoutMs = 15_000L,
        )
        val t0 = 1_770_000_000_000L
        val uuid = RotatingBleBeacon.deriveServiceUuid(secret, epochSeconds = t0 / 1000L)

        // Foreign UUID ignored
        assertNull(sm.onBleAdvertisement(secret, listOf("0000180d-0000-1000-8000-00805f9b34fb"), rssi = -55, nowMs = t0))
        assertEquals(ProximityState.UNKNOWN, sm.state)

        // Strong matching rotating beacon -> NEAR
        val nearTransition = sm.onBleAdvertisement(secret, listOf(uuid), rssi = -64, nowMs = t0)
        assertNotNull(nearTransition)
        assertEquals(ProximityState.NEAR, nearTransition!!.state)
        assertEquals(ProximityReason.BLE, nearTransition.reason)

        // Hysteresis zone (-82 dBm between -78 and -86) preserves NEAR
        assertNull(sm.onBleAdvertisement(secret, listOf(uuid), rssi = -82, nowMs = t0 + 2_000L))
        assertEquals(ProximityState.NEAR, sm.state)

        // Weak RSSI before half timeout still preserves NEAR
        assertNull(sm.onBleAdvertisement(secret, listOf(uuid), rssi = -91, nowMs = t0 + 3_000L))
        assertEquals(ProximityState.NEAR, sm.state)

        // Weak RSSI after half timeout (7.5s) transitions NEAR -> AWAY
        val awayTransition = sm.onBleAdvertisement(secret, listOf(uuid), rssi = -92, nowMs = t0 + 8_500L)
        assertNotNull(awayTransition)
        assertEquals(ProximityState.AWAY, awayTransition!!.state)
        assertEquals(ProximityReason.BLE, awayTransition.reason)
    }

    @Test
    fun `beacon loss timeout transitions near to away with TIMEOUT reason`() {
        val sm = ProximityStateMachine(awayTimeoutMs = 15_000L)
        val t0 = 1_770_000_000_000L
        val uuid = RotatingBleBeacon.deriveServiceUuid(secret, epochSeconds = t0 / 1000L)

        assertNotNull(sm.onBleAdvertisement(secret, listOf(uuid), rssi = -60, nowMs = t0))
        assertEquals(ProximityState.NEAR, sm.state)

        // Before 15s elapsed -> still NEAR
        assertNull(
            sm.evaluateTick(
                mode = WalkAwayProximityMode.BLE_WITH_LAN_FALLBACK,
                bleAvailable = true,
                isConnectedViaLan = true,
                isConnectedViaWan = false,
                nowMs = t0 + 10_000L,
            ),
        )

        // After 15s without matching beacon -> AWAY (TIMEOUT)
        val timedOut = sm.evaluateTick(
            mode = WalkAwayProximityMode.BLE_WITH_LAN_FALLBACK,
            bleAvailable = true,
            isConnectedViaLan = true,
            isConnectedViaWan = false,
            nowMs = t0 + 16_000L,
        )
        assertNotNull(timedOut)
        assertEquals(ProximityState.AWAY, timedOut!!.state)
        assertEquals(ProximityReason.TIMEOUT, timedOut.reason)
    }

    @Test
    fun `LAN fallback works when BLE unavailable or mode is LAN_ONLY and OFF resets`() {
        val sm = ProximityStateMachine()
        val t0 = 1_770_000_000_000L

        val lanNear = sm.evaluateTick(
            mode = WalkAwayProximityMode.BLE_WITH_LAN_FALLBACK,
            bleAvailable = false,
            isConnectedViaLan = true,
            isConnectedViaWan = false,
            nowMs = t0,
        )
        assertEquals(ProximityState.NEAR, lanNear?.state)
        assertEquals(ProximityReason.LAN, lanNear?.reason)

        val wanAway = sm.evaluateTick(
            mode = WalkAwayProximityMode.LAN_ONLY,
            bleAvailable = true,
            isConnectedViaLan = false,
            isConnectedViaWan = true,
            nowMs = t0 + 5_000L,
        )
        assertEquals(ProximityState.AWAY, wanAway?.state)
        assertEquals(ProximityReason.LAN, wanAway?.reason)

        val offTransition = sm.evaluateTick(
            mode = WalkAwayProximityMode.OFF,
            bleAvailable = true,
            isConnectedViaLan = true,
            isConnectedViaWan = false,
            nowMs = t0 + 10_000L,
        )
        assertEquals(ProximityState.UNKNOWN, offTransition?.state)
    }
}
