package com.dexstudios.dex.window.components

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.dexstudios.dex.core.data.DataStoreEntitlementStorage
import com.dexstudios.dex.core.data.NotificationPrefsStore
import com.dexstudios.dex.core.domain.entitlement.EntitlementTier
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.network.services.NotificationMirrorService
import com.dexstudios.dex.core.network.storage.DataStoreEntitlementStore
import com.dexstudios.dex.core.protocol.FieldNames
import com.dexstudios.dex.core.protocol.NotifPostPayload
import com.dexstudios.dex.core.protocol.ProximityStatePayload
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import org.junit.After
import org.junit.Test
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NotificationsControllerTest {
    private val tempDir = Files.createTempDirectory("dex_notifs_ctrl_test")

    @After
    fun tearDown() {
        tempDir.toFile().deleteRecursively()
    }

    private fun newDataStore(name: String) = PreferenceDataStoreFactory.createWithPath(
        produceFile = { tempDir.resolve("$name.preferences_pb").toString().toPath() },
    )

    @Test
    fun `grouping, inline reply, two-way dismiss, dismissed search, mute-unmute, and walk-away banner state work`() = runTest {
        val ds = newDataStore("notifs")
        val entStore = DataStoreEntitlementStore(DataStoreEntitlementStorage(ds))
        entStore.setTier(EntitlementTier.PRO)
        val gate = FeatureGate(entStore)

        var clock = 10_000_000L
        val sentFrames = mutableListOf<String>()
        val service = NotificationMirrorService(
            prefsStore = NotificationPrefsStore(ds),
            featureGate = gate,
            nowMillis = { clock },
        ).apply {
            outboundSender = { _, frame ->
                sentFrames.add(frame)
                true
            }
        }
        service.hydrate()

        val controller = NotificationsController(service)

        service.handleNotifPost(
            "phone-1",
            NotifPostPayload(key = "n-1", packageName = "org.telegram", appName = "Telegram", title = "Alex", body = "Hey?", timestampMs = clock, canReply = true),
        )
        clock += 1_000L
        service.handleNotifPost(
            "phone-1",
            NotifPostPayload(key = "n-2", packageName = "org.telegram", appName = "Telegram", title = "Sam", body = "Ready", timestampMs = clock, canReply = true),
        )
        clock += 1_000L
        service.handleNotifPost(
            "phone-1",
            NotifPostPayload(key = "n-3", packageName = "com.slack", appName = "Slack", title = "Deploy", body = "Build green", timestampMs = clock),
        )

        val groups = controller.groupedActiveNotifications()
        assertEquals(2, groups.size)
        assertEquals("com.slack", groups.first().packageName)
        assertEquals(listOf("n-2", "n-1"), groups[1].notifications.map { it.key })

        // Inline reply
        assertFalse(controller.sendInlineReply("n-1"))
        controller.updateReplyDraft("n-1", "  On my way!  ")
        assertTrue(controller.sendInlineReply("n-1"))
        assertEquals(1, sentFrames.size)
        assertEquals("Reply sent", controller.statusBanner.value)
        assertTrue(controller.replyDrafts.value["n-1"].isNullOrEmpty())

        // Dismiss -> leaves active and appears in searchable dismissed history
        assertTrue(controller.dismissNotification("n-3"))
        assertTrue(controller.activeNotifications.value.none { it.key == "n-3" })
        val dismissed = controller.searchDismissed("deploy")
        assertEquals(1, dismissed.size)
        assertEquals("n-3", dismissed.single().notification.key)

        // Mute & unmute app
        controller.muteApp("org.telegram")
        assertTrue("org.telegram" in controller.mutedPackages.value)
        assertTrue(controller.activeNotifications.value.none { it.packageName == "org.telegram" })
        controller.unmuteApp("org.telegram")
        assertFalse("org.telegram" in controller.mutedPackages.value)

        // Walk-away proximity banner state
        assertFalse(controller.isPausedWhileAway())
        service.handleProximityState("phone-1", ProximityStatePayload(FieldNames.PROXIMITY_AWAY, FieldNames.REASON_BLE))
        assertTrue(controller.isPausedWhileAway())
    }
}
