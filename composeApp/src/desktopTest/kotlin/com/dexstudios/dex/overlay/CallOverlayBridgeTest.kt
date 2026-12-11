package com.dexstudios.dex.overlay

import com.dexstudios.dex.core.domain.call.CallAction
import com.dexstudios.dex.core.domain.call.CallAudioRoute
import com.dexstudios.dex.core.domain.call.CallLifecycleState
import com.dexstudios.dex.core.domain.call.CallNotificationEngine
import com.dexstudios.dex.core.domain.call.CallStateUpdate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class CallOverlayBridgeTest {

    private class FakeRingtoneController : RingtoneController {
        var isRinging = false
        var startCount = 0
        var stopCount = 0

        override fun startRingtone() {
            isRinging = true
            startCount++
        }

        override fun stopRingtone() {
            isRinging = false
            stopCount++
        }
    }

    @Test
    fun ringing_shows_alert_updates_in_place_and_starts_ringtone() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val overlay = OverlayManager(scope = scope, soundService = null)
        val ringtone = FakeRingtoneController()
        val engine = CallNotificationEngine(clockMs = { 1_000L })
        val bridge = CallOverlayBridge(overlay, engine, ringtone, scope)
        bridge.start()

        engine.onRemoteCallState(
            deviceFingerprint = "phone-1",
            deviceAlias = "Pixel 9",
            update = CallStateUpdate(callId = "c-1", state = CallLifecycleState.RINGING),
        )
        scope.advanceUntilIdle()

        assertEquals(1, overlay.actionAlerts.value.size)
        val firstAlert = assertIs<AlertNotification>(overlay.actionAlerts.value.first())
        assertEquals("Unknown Caller", firstAlert.title)
        assertEquals("Answer on Phone", firstAlert.positiveButtonText)
        assertTrue(ringtone.isRinging)
        assertEquals(1, ringtone.startCount)

        // Stage 2 caller ID enrichment updates the SAME alert in place
        engine.onRemoteCallState(
            deviceFingerprint = "phone-1",
            deviceAlias = "Pixel 9",
            update = CallStateUpdate(
                callId = "c-1",
                state = CallLifecycleState.RINGING,
                callerName = "Ada Lovelace",
                callerNumber = "+15550199",
                audioRoute = CallAudioRoute.BLUETOOTH_PC,
            ),
        )
        scope.advanceUntilIdle()

        assertEquals(1, overlay.actionAlerts.value.size)
        val updatedAlert = assertIs<AlertNotification>(overlay.actionAlerts.value.first())
        assertEquals(firstAlert.id, updatedAlert.id)
        assertEquals("Ada Lovelace", updatedAlert.title)
        assertEquals("+15550199 • Pixel 9", updatedAlert.message)
        assertEquals("Answer", updatedAlert.positiveButtonText)
        assertEquals(1, ringtone.startCount)

        bridge.stop()
        assertFalse(ringtone.isRinging)
    }

    @Test
    fun decline_answer_and_swipe_silence_dispatch_expected_actions_and_stop_ringtone() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val overlay = OverlayManager(scope = scope, soundService = null)
        val ringtone = FakeRingtoneController()
        val sentActions = mutableListOf<Pair<String, CallAction>>()
        val engine = CallNotificationEngine(
            clockMs = { 1_000L },
            actionSender = { _, callId, action ->
                sentActions.add(callId to action)
                true
            },
        )
        val bridge = CallOverlayBridge(overlay, engine, ringtone, scope)
        bridge.start()

        // 1. Decline
        engine.onRemoteCallState("phone-1", "Pixel", CallStateUpdate("c-dec", CallLifecycleState.RINGING, callerName = "Spam"))
        scope.advanceUntilIdle()
        val declineAlert = assertIs<AlertNotification>(overlay.actionAlerts.value.first())
        declineAlert.onNegativeAction()
        scope.advanceUntilIdle()
        assertFalse(ringtone.isRinging)
        assertEquals(0, overlay.actionAlerts.value.size)
        assertEquals(listOf("c-dec" to CallAction.DECLINE), sentActions)

        // 2. Answer
        engine.onRemoteCallState("phone-1", "Pixel", CallStateUpdate("c-ans", CallLifecycleState.RINGING, callerName = "Mom"))
        scope.advanceUntilIdle()
        val answerAlert = assertIs<AlertNotification>(overlay.actionAlerts.value.first())
        answerAlert.onPositiveAction()
        scope.advanceUntilIdle()
        assertFalse(ringtone.isRinging)
        assertEquals("c-ans" to CallAction.ANSWER, sentActions.last())

        // 3. Swipe dismiss -> silences ringer without declining
        engine.onRemoteCallState("phone-1", "Pixel", CallStateUpdate("c-sil", CallLifecycleState.RINGING, callerName = "Boss"))
        scope.advanceUntilIdle()
        val silenceAlert = assertIs<AlertNotification>(overlay.actionAlerts.value.first())
        overlay.dismiss(silenceAlert.id, wasUserAction = true)
        scope.advanceUntilIdle()
        assertFalse(ringtone.isRinging)
        assertEquals("c-sil" to CallAction.SILENCE, sentActions.last())

        bridge.stop()
    }

    @Test
    fun active_call_replaces_ringing_alert_with_banner_and_ended_clears_it() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val overlay = OverlayManager(scope = scope, soundService = null)
        val ringtone = FakeRingtoneController()
        val sent = mutableListOf<CallAction>()
        val engine = CallNotificationEngine(
            clockMs = { 2_000L },
            actionSender = { _, _, action ->
                sent.add(action)
                true
            },
        )
        val bridge = CallOverlayBridge(overlay, engine, ringtone, scope)
        bridge.start()

        engine.onRemoteCallState("phone-1", "Pixel", CallStateUpdate("c-live", CallLifecycleState.RINGING, callerName = "Grace"))
        scope.advanceUntilIdle()
        assertIs<AlertNotification>(overlay.actionAlerts.value.first())
        assertTrue(ringtone.isRinging)

        engine.onRemoteCallState("phone-1", "Pixel", CallStateUpdate("c-live", CallLifecycleState.ACTIVE))
        scope.advanceUntilIdle()
        assertFalse(ringtone.isRinging)
        assertEquals(1, overlay.actionAlerts.value.size)
        val banner = assertIs<BannerNotification>(overlay.actionAlerts.value.first())
        assertEquals("Grace", banner.title)
        assertEquals("Active Call", banner.badgeText)

        banner.onActionClick?.invoke()
        scope.advanceUntilIdle()
        assertEquals(listOf(CallAction.END), sent)

        engine.onRemoteCallState("phone-1", "Pixel", CallStateUpdate("c-live", CallLifecycleState.ENDED))
        scope.advanceUntilIdle()
        assertTrue(overlay.actionAlerts.value.isEmpty())

        bridge.stop()
    }

    @Test
    fun dnd_suppresses_overlay_and_ringtone_without_declining_on_phone() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val overlay = OverlayManager(scope = scope, soundService = null)
        overlay.setDoNotDisturb(true)
        val ringtone = FakeRingtoneController()
        val sent = mutableListOf<CallAction>()
        val engine = CallNotificationEngine(
            clockMs = { 3_000L },
            actionSender = { _, _, action ->
                sent.add(action)
                true
            },
        )
        val bridge = CallOverlayBridge(overlay, engine, ringtone, scope)
        bridge.start()

        engine.onRemoteCallState("phone-1", "Pixel", CallStateUpdate("c-dnd", CallLifecycleState.RINGING, callerName = "Alice"))
        scope.advanceUntilIdle()

        assertTrue(overlay.actionAlerts.value.isEmpty(), "DND must suppress call alert popup")
        assertFalse(ringtone.isRinging, "DND must suppress ringtone")
        assertTrue(sent.isEmpty(), "DND must NEVER refuse/decline the call on the phone")
        assertEquals(1, overlay.history.value.size)
        assertEquals("Alice", overlay.history.value.first().title)

        bridge.stop()
    }

    @Test
    fun device_disconnect_mid_ring_dismisses_alert_and_stops_ringtone() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val overlay = OverlayManager(scope = scope, soundService = null)
        val ringtone = FakeRingtoneController()
        val engine = CallNotificationEngine(clockMs = { 4_000L })
        val bridge = CallOverlayBridge(overlay, engine, ringtone, scope)
        bridge.start()

        engine.onRemoteCallState("phone-1", "Pixel", CallStateUpdate("c-drop", CallLifecycleState.RINGING, callerName = "Carol"))
        scope.advanceUntilIdle()
        assertEquals(1, overlay.actionAlerts.value.size)
        assertTrue(ringtone.isRinging)

        engine.onDeviceDisconnected("phone-1")
        scope.advanceUntilIdle()
        assertTrue(overlay.actionAlerts.value.isEmpty())
        assertFalse(ringtone.isRinging)

        bridge.stop()
    }
}
