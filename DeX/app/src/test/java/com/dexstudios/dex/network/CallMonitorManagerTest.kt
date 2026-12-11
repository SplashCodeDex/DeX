package com.dexstudios.dex.network

import android.telephony.TelephonyManager
import com.dexstudios.dex.core.domain.call.CallAction
import com.dexstudios.dex.core.domain.call.CallAudioRoute
import com.dexstudios.dex.core.protocol.FieldNames
import com.dexstudios.dex.core.protocol.MessageTypes
import com.dexstudios.dex.core.protocol.ProtocolEnvelope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CallMonitorManagerTest {

    private class RecordingActionExecutor(var answerResult: Boolean = true, var endResult: Boolean = true, var silenceResult: Boolean = true) : PhoneCallActionExecutor {
        val invoked = mutableListOf<String>()
        override fun answerRingingCall(): Boolean {
            invoked.add("answer")
            return answerResult
        }

        override fun endCall(): Boolean {
            invoked.add("end")
            return endResult
        }

        override fun silenceRinger(): Boolean {
            invoked.add("silence")
            return silenceResult
        }
    }

    @Test
    fun `two-stage ringing emits immediately then enriches with contact metadata under same callId`() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val frames = mutableListOf<String>()
        val executor = RecordingActionExecutor()
        var nextId = 1
        val tracker = CallStateTracker(
            sendFrame = { frames.add(it) },
            callerLookup = { number ->
                if (number == "+15550199") CallerMetadata("Ada Lovelace", "cGhvdG8=") else null
            },
            actionExecutor = executor,
            audioRouteDetector = { CallAudioRoute.PHONE },
            scope = scope,
            idGenerator = { "call-${nextId++}" },
            clockMs = { 1733770000000L },
        )

        // Stage 1: TelephonyCallback reports RINGING with no number
        tracker.onTelephonyStateChanged(TelephonyManager.CALL_STATE_RINGING, incomingNumber = null)
        assertEquals(1, frames.size)
        val first = ProtocolEnvelope.decode(frames[0])!!
        assertEquals(MessageTypes.CALL_STATE, first.type)
        assertEquals("call-1", first.data!![FieldNames.CALL_ID]!!.jsonPrimitive.content)
        assertEquals(FieldNames.CALL_STATE_RINGING, first.data!![FieldNames.CALL_STATE]!!.jsonPrimitive.content)
        assertNull(first.data!![FieldNames.CALLER_NUMBER])
        assertEquals(FieldNames.AUDIO_ROUTE_PHONE, first.data!![FieldNames.AUDIO_ROUTE]!!.jsonPrimitive.content)

        // Stage 2: ACTION_PHONE_STATE_CHANGED delivers EXTRA_INCOMING_NUMBER
        tracker.onTelephonyStateChanged(TelephonyManager.CALL_STATE_RINGING, incomingNumber = "+15550199")
        scope.advanceUntilIdle()

        // Frame 2: immediate number update; Frame 3: async contact name + photo enrichment
        assertEquals(3, frames.size)
        val enriched = ProtocolEnvelope.decode(frames[2])!!
        assertEquals("call-1", enriched.data!![FieldNames.CALL_ID]!!.jsonPrimitive.content)
        assertEquals("Ada Lovelace", enriched.data!![FieldNames.CALLER_NAME]!!.jsonPrimitive.content)
        assertEquals("+15550199", enriched.data!![FieldNames.CALLER_NUMBER]!!.jsonPrimitive.content)
        assertEquals("cGhvdG8=", enriched.data!![FieldNames.CALLER_PHOTO_BASE64]!!.jsonPrimitive.content)
    }

    @Test
    fun `ringing to offhook to idle emits active and ended transitions and guards actions by callId`() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val frames = mutableListOf<String>()
        val executor = RecordingActionExecutor()
        val tracker = CallStateTracker(
            sendFrame = { frames.add(it) },
            callerLookup = { null },
            actionExecutor = executor,
            audioRouteDetector = { CallAudioRoute.BLUETOOTH_PC },
            scope = scope,
            idGenerator = { "call-99" },
            clockMs = { 5000L },
        )

        tracker.onTelephonyStateChanged(TelephonyManager.CALL_STATE_RINGING, "+15551234")
        scope.advanceUntilIdle()

        // Wrong callId is rejected
        assertFalse(tracker.handleRemoteAction("wrong-call", CallAction.ANSWER))
        assertTrue(executor.invoked.isEmpty())

        // Silence + Answer on matching ringing callId succeed
        assertTrue(tracker.handleRemoteAction("call-99", CallAction.SILENCE))
        assertTrue(tracker.handleRemoteAction("call-99", CallAction.ANSWER))
        assertEquals(listOf("silence", "answer"), executor.invoked)

        // Transition to OFFHOOK (active)
        tracker.onTelephonyStateChanged(TelephonyManager.CALL_STATE_OFFHOOK, null)
        val active = ProtocolEnvelope.decode(frames.last())!!
        assertEquals(FieldNames.CALL_STATE_ACTIVE, active.data!![FieldNames.CALL_STATE]!!.jsonPrimitive.content)
        assertEquals(FieldNames.AUDIO_ROUTE_BLUETOOTH_PC, active.data!![FieldNames.AUDIO_ROUTE]!!.jsonPrimitive.content)

        // Cannot answer or silence an already active call, but CAN end it
        assertFalse(tracker.handleRemoteAction("call-99", CallAction.ANSWER))
        assertFalse(tracker.handleRemoteAction("call-99", CallAction.SILENCE))
        assertTrue(tracker.handleRemoteAction("call-99", CallAction.END))
        assertEquals(listOf("silence", "answer", "end"), executor.invoked)

        // Transition to IDLE (ended)
        tracker.onTelephonyStateChanged(TelephonyManager.CALL_STATE_IDLE, null)
        val ended = ProtocolEnvelope.decode(frames.last())!!
        assertEquals("call-99", ended.data!![FieldNames.CALL_ID]!!.jsonPrimitive.content)
        assertEquals(FieldNames.CALL_STATE_ENDED, ended.data!![FieldNames.CALL_STATE]!!.jsonPrimitive.content)

        // Actions after IDLE are rejected
        assertFalse(tracker.handleRemoteAction("call-99", CallAction.END))
    }

    @Test
    fun `idle without prior active call emits nothing`() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val frames = mutableListOf<String>()
        val tracker = CallStateTracker(
            sendFrame = { frames.add(it) },
            callerLookup = { null },
            actionExecutor = RecordingActionExecutor(),
            audioRouteDetector = { CallAudioRoute.PHONE },
            scope = scope,
        )

        tracker.onTelephonyStateChanged(TelephonyManager.CALL_STATE_IDLE, null)
        assertTrue(frames.isEmpty())
    }

    @Test
    fun `notification metadata enriches ringing call without READ_CALL_LOG both before and after ringing`() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val frames = mutableListOf<String>()
        var nowMs = 10_000L
        var nextId = 1
        val tracker = CallStateTracker(
            sendFrame = { frames.add(it) },
            callerLookup = { null },
            actionExecutor = RecordingActionExecutor(),
            audioRouteDetector = { CallAudioRoute.PHONE },
            scope = scope,
            idGenerator = { "call-${nextId++}" },
            clockMs = { nowMs },
        )

        // Case A: Notification arrives after TelephonyCallback RINGING
        tracker.onTelephonyStateChanged(TelephonyManager.CALL_STATE_RINGING, null)
        tracker.onNotificationMetadata(callerName = "Grace Hopper", callerPhotoBase64 = "YXZhdGFy")
        assertEquals(2, frames.size)
        val enriched = ProtocolEnvelope.decode(frames[1])!!
        assertEquals("call-1", enriched.data!![FieldNames.CALL_ID]!!.jsonPrimitive.content)
        assertEquals("Grace Hopper", enriched.data!![FieldNames.CALLER_NAME]!!.jsonPrimitive.content)
        assertEquals("YXZhdGFy", enriched.data!![FieldNames.CALLER_PHOTO_BASE64]!!.jsonPrimitive.content)
        tracker.onTelephonyStateChanged(TelephonyManager.CALL_STATE_IDLE, null)

        // Case B: Notification arrives slightly BEFORE TelephonyCallback RINGING (within 5s TTL)
        frames.clear()
        nowMs = 20_000L
        tracker.onNotificationMetadata(callerName = "Alan Turing", callerPhotoBase64 = "dHVyaW5n")
        assertTrue(frames.isEmpty())
        nowMs = 21_500L
        tracker.onTelephonyStateChanged(TelephonyManager.CALL_STATE_RINGING, null)
        assertEquals(1, frames.size)
        val immediate = ProtocolEnvelope.decode(frames[0])!!
        assertEquals("call-2", immediate.data!![FieldNames.CALL_ID]!!.jsonPrimitive.content)
        assertEquals("Alan Turing", immediate.data!![FieldNames.CALLER_NAME]!!.jsonPrimitive.content)
        assertEquals("dHVyaW5n", immediate.data!![FieldNames.CALLER_PHOTO_BASE64]!!.jsonPrimitive.content)
    }
}
