package com.dexstudios.dex.core.domain.call

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class CallNotificationEngineTest {

    @Test
    fun ringing_then_enrichment_merges_in_place_without_duplicate_ringing_event() = runTest {
        val events = mutableListOf<CallEngineEvent>()
        val engine = CallNotificationEngine(clockMs = { 10_000L })
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            engine.events.toList(events)
        }

        // Stage 1: Android TelephonyCallback fires RINGING before caller number arrives
        engine.onRemoteCallState(
            deviceFingerprint = "phone-fp",
            deviceAlias = "Pixel 9",
            update = CallStateUpdate(callId = "c-1", state = CallLifecycleState.RINGING),
        )

        val key = CallNotificationEngine.callKeyOf("phone-fp", "c-1")
        val initial = engine.activeCalls.value[key]
        assertNotNull(initial)
        assertEquals("Unknown Caller", initial.displayTitle)
        assertEquals("Answer on Phone", initial.answerActionLabel)
        assertEquals(1, events.size)
        assertTrue(events[0] is CallEngineEvent.Ringing)

        // Stage 2: Follow-up broadcast resolves contact name, number, and photo
        engine.onRemoteCallState(
            deviceFingerprint = "phone-fp",
            deviceAlias = "Pixel 9",
            update = CallStateUpdate(
                callId = "c-1",
                state = CallLifecycleState.RINGING,
                callerName = "Grace Hopper",
                callerNumber = "+15550100",
                callerPhotoBase64 = "aGVsbG8=",
                audioRoute = CallAudioRoute.BLUETOOTH_PC,
            ),
        )

        val enriched = engine.activeCalls.value[key]
        assertNotNull(enriched)
        assertEquals("Grace Hopper", enriched.displayTitle)
        assertEquals("+15550100 • Pixel 9", enriched.displaySubtitle)
        assertEquals("aGVsbG8=", enriched.callerPhotoBase64)
        assertEquals("Answer", enriched.answerActionLabel)
        assertEquals(10_000L, enriched.startedAtEpochMs)
        assertEquals(2, events.size)
        assertTrue(events[1] is CallEngineEvent.Updated)

        collectJob.cancel()
    }

    @Test
    fun silence_marks_call_silenced_and_preserves_flag_across_enrichment() = runTest {
        val sent = mutableListOf<Triple<String, String, CallAction>>()
        val engine = CallNotificationEngine(
            clockMs = { 1_000L },
            actionSender = { fp, id, action ->
                sent.add(Triple(fp, id, action))
                true
            },
        )

        engine.onRemoteCallState(
            "phone-fp",
            "Galaxy S24",
            CallStateUpdate("c-2", CallLifecycleState.RINGING, callerNumber = "+15551234"),
        )

        val ok = engine.sendAction("phone-fp", "c-2", CallAction.SILENCE)
        assertTrue(ok)
        assertEquals(listOf(Triple("phone-fp", "c-2", CallAction.SILENCE)), sent)
        val key = CallNotificationEngine.callKeyOf("phone-fp", "c-2")
        assertTrue(engine.activeCalls.value[key]!!.isSilenced)

        // Subsequent ringing enrichment must NOT re-enable the ringer
        engine.onRemoteCallState(
            "phone-fp",
            "Galaxy S24",
            CallStateUpdate("c-2", CallLifecycleState.RINGING, callerName = "Mom", callerNumber = "+15551234"),
        )
        assertTrue(engine.activeCalls.value[key]!!.isSilenced)
    }

    @Test
    fun active_then_ended_transitions_cleanly_and_ignores_stale_actions() = runTest {
        val sent = mutableListOf<CallAction>()
        val engine = CallNotificationEngine(
            clockMs = { 5_000L },
            actionSender = { _, _, action ->
                sent.add(action)
                true
            },
        )

        engine.onRemoteCallState("phone-fp", "Pixel", CallStateUpdate("c-3", CallLifecycleState.RINGING))
        engine.onRemoteCallState("phone-fp", "Pixel", CallStateUpdate("c-3", CallLifecycleState.ACTIVE))

        val key = CallNotificationEngine.callKeyOf("phone-fp", "c-3")
        assertEquals(CallLifecycleState.ACTIVE, engine.activeCalls.value[key]?.state)
        assertTrue(engine.activeCalls.value[key]!!.isSilenced)

        engine.onRemoteCallState("phone-fp", "Pixel", CallStateUpdate("c-3", CallLifecycleState.ENDED))
        assertTrue(engine.activeCalls.value.isEmpty())

        // Stale action for ended call must never dispatch over the wire
        assertFalse(engine.sendAction("phone-fp", "c-3", CallAction.DECLINE))
        assertTrue(sent.isEmpty())
    }

    @Test
    fun device_disconnect_clears_only_that_devices_calls() = runTest {
        val engine = CallNotificationEngine(clockMs = { 1L })
        engine.onRemoteCallState("phone-a", "Phone A", CallStateUpdate("c-a", CallLifecycleState.RINGING))
        engine.onRemoteCallState("phone-b", "Phone B", CallStateUpdate("c-b", CallLifecycleState.RINGING))

        engine.onDeviceDisconnected("phone-a")

        assertEquals(1, engine.activeCalls.value.size)
        assertNull(engine.activeCalls.value[CallNotificationEngine.callKeyOf("phone-a", "c-a")])
        assertNotNull(engine.activeCalls.value[CallNotificationEngine.callKeyOf("phone-b", "c-b")])
    }

    @Test
    fun oversized_photo_is_dropped_and_call_count_is_bounded() = runTest {
        val engine = CallNotificationEngine(clockMs = { 1L })
        val hugePhoto = "A".repeat(CallNotificationEngine.MAX_PHOTO_BASE64_CHARS + 1)

        engine.onRemoteCallState(
            "phone-fp",
            "Pixel",
            CallStateUpdate("c-0", CallLifecycleState.RINGING, callerPhotoBase64 = hugePhoto),
        )
        assertNull(engine.activeCalls.value[CallNotificationEngine.callKeyOf("phone-fp", "c-0")]?.callerPhotoBase64)

        for (i in 1..20) {
            engine.onRemoteCallState("phone-fp", "Pixel", CallStateUpdate("c-$i", CallLifecycleState.RINGING))
        }
        assertEquals(CallNotificationEngine.MAX_TRACKED_CALLS, engine.activeCalls.value.size)
    }
}
