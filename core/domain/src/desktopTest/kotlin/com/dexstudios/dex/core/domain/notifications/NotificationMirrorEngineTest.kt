package com.dexstudios.dex.core.domain.notifications

import com.dexstudios.dex.core.domain.entitlement.EntitlementSnapshot
import com.dexstudios.dex.core.domain.entitlement.EntitlementTier
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.entitlement.InMemoryEntitlementStore
import com.dexstudios.dex.core.protocol.NotifDismissPayload
import com.dexstudios.dex.core.protocol.NotifPostPayload
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NotificationMirrorEngineTest {

    private class FakeCallMediaCoordinator(var playing: Boolean) : CallMediaCoordinator {
        var pauseCount = 0
        var resumeCount = 0

        override suspend fun isMediaPlaying(): Boolean = playing

        override suspend fun pauseMedia() {
            pauseCount++
            playing = false
        }

        override suspend fun resumeMedia() {
            resumeCount++
            playing = true
        }
    }

    @Test
    fun `two-way dismiss mute list inline reply and dismissed history retention work cleanly`() = runTest {
        var now = 100L * NotificationMirrorConfig.MILLIS_PER_DAY
        val sentDismissals = mutableListOf<NotifDismissPayload>()
        val engine = NotificationMirrorEngine(
            featureGate = FeatureGate(InMemoryEntitlementStore()),
            dismissSender = { payload ->
                sentDismissals.add(payload)
                true
            },
            configProvider = { NotificationMirrorConfig(dismissedRetentionDays = 7) },
            nowMillis = { now },
        )

        val chatNotif = NotifPostPayload(
            key = "k-1",
            packageName = "com.whatsapp",
            appName = "WhatsApp",
            title = "Maya",
            body = "Are we still on for lunch?",
            timestampMs = now,
            canReply = true,
        )
        assertTrue(engine.onRemoteNotificationPosted(chatNotif))
        assertEquals(1, engine.activeNotifications.value.size)
        assertEquals(1, engine.visiblePopups.value.size)

        // Inline reply builds a valid payload only when reply text is non-blank and canReply is true.
        val reply = assertNotNull(engine.prepareReply("k-1", "Yes, see you at 12!", "req-1"))
        assertEquals("Yes, see you at 12!", reply.replyText)
        assertNull(engine.prepareReply("k-1", "   "))

        // Local desktop dismissal sends notif-dismiss to phone and archives in dismissed history.
        assertTrue(engine.dismissFromLocal("k-1"))
        assertEquals(1, sentDismissals.size)
        assertEquals("k-1", sentDismissals.single().key)
        assertTrue(engine.activeNotifications.value.isEmpty())
        assertEquals(1, engine.searchDismissedHistory("lunch").size)

        // Remote dismissal does NOT echo notif-dismiss back to phone.
        assertTrue(engine.onRemoteNotificationPosted(chatNotif.copy(key = "k-2", body = "Second msg")))
        assertTrue(engine.onRemoteDismissed("k-2"))
        assertEquals(1, sentDismissals.size)
        assertEquals(2, engine.dismissedHistory.value.size)

        // Muted app is suppressed from active feed and popups.
        engine.muteApp("com.spam.app")
        assertFalse(
            engine.onRemoteNotificationPosted(
                NotifPostPayload(
                    key = "k-spam",
                    packageName = "com.spam.app",
                    appName = "Spam",
                    body = "Buy now",
                    timestampMs = now,
                ),
            ),
        )
        assertTrue(engine.activeNotifications.value.isEmpty())

        // Advancing past 7-day retention prunes dismissed history.
        now += 8L * NotificationMirrorConfig.MILLIS_PER_DAY
        assertEquals(2, engine.purgeExpiredHistory())
        assertTrue(engine.dismissedHistory.value.isEmpty())
    }

    @Test
    fun `walk-away proximity hold requires pro hides popups while away and syncs quietly on return`() = runTest {
        val entitlementStore = InMemoryEntitlementStore(EntitlementSnapshot(tier = EntitlementTier.FREE))
        val engine = NotificationMirrorEngine(
            featureGate = FeatureGate(entitlementStore),
            nowMillis = { 10_000L },
        )

        // Free tier: away does NOT engage walk-away hold.
        val freeHold = engine.updateProximity(ProximityState.AWAY, ProximityReason.BLE)
        assertFalse(freeHold.held)

        // Upgrade to Pro: away clears visible popups and holds incoming popups.
        entitlementStore.update(EntitlementSnapshot(tier = EntitlementTier.PRO))
        assertTrue(
            engine.onRemoteNotificationPosted(
                NotifPostPayload(key = "before-away", packageName = "com.chat", appName = "Chat", body = "Hi", timestampMs = 1_000L),
            ),
        )
        assertEquals(1, engine.visiblePopups.value.size)

        val engaged = engine.updateProximity(ProximityState.AWAY, ProximityReason.BLE)
        assertTrue(engaged.held)
        assertTrue(engine.visiblePopups.value.isEmpty())

        // Notification arrives while away -> present in active tray, counted in heldCount, ZERO popup!
        assertTrue(
            engine.onRemoteNotificationPosted(
                NotifPostPayload(key = "while-away", packageName = "com.chat", appName = "Chat", body = "Missed while away", timestampMs = 2_000L),
            ),
        )
        assertEquals(2, engine.activeNotifications.value.size)
        assertTrue(engine.visiblePopups.value.isEmpty())
        assertEquals(1, engine.holdState.value.heldCount)

        // Return near desk -> hold clears quietly without popup spam!
        val returned = engine.updateProximity(ProximityState.NEAR, ProximityReason.BLE)
        assertFalse(returned.held)
        assertEquals(0, returned.heldCount)
        assertTrue(engine.visiblePopups.value.isEmpty())
        assertEquals(2, engine.activeNotifications.value.size)
    }

    @Test
    fun `incoming call pauses playing media and resumes on clear without starting already-paused media`() = runTest {
        val mediaPlaying = FakeCallMediaCoordinator(playing = true)
        val engine1 = NotificationMirrorEngine(
            featureGate = FeatureGate(InMemoryEntitlementStore()),
            callMediaCoordinator = mediaPlaying,
            nowMillis = { 5_000L },
        )

        val callPayload = NotifPostPayload(
            key = "call-1",
            packageName = "com.google.android.dialer",
            appName = "Phone",
            title = "Incoming call",
            timestampMs = 5_000L,
            isIncomingCall = true,
        )
        engine1.onRemoteNotificationPosted(callPayload)
        assertEquals(1, mediaPlaying.pauseCount)
        assertFalse(mediaPlaying.playing)

        // Updating the ringing notification must not double-pause.
        engine1.onRemoteNotificationUpdated(callPayload.copy(body = "Ringing..."))
        assertEquals(1, mediaPlaying.pauseCount)

        // Call clears -> media resumes.
        engine1.onRemoteDismissed("call-1")
        assertEquals(1, mediaPlaying.resumeCount)
        assertTrue(mediaPlaying.playing)

        // When media was NOT playing before the call, ending the call must NOT start playback!
        val mediaIdle = FakeCallMediaCoordinator(playing = false)
        val engine2 = NotificationMirrorEngine(
            featureGate = FeatureGate(InMemoryEntitlementStore()),
            callMediaCoordinator = mediaIdle,
            nowMillis = { 5_000L },
        )
        engine2.onRemoteNotificationPosted(callPayload)
        engine2.onRemoteDismissed("call-1")
        assertEquals(0, mediaIdle.pauseCount)
        assertEquals(0, mediaIdle.resumeCount)
        assertFalse(mediaIdle.playing)
    }
}
