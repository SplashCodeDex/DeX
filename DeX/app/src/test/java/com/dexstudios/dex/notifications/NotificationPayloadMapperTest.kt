package com.dexstudios.dex.notifications

import android.app.Notification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationPayloadMapperTest {

    @Test
    fun `shouldMirror filters self package, group summaries, low-priority services, and muted apps`() {
        assertFalse(
            NotificationPayloadMapper.shouldMirror(
                packageName = "com.dexstudios.dex",
                selfPackageName = "com.dexstudios.dex",
                isGroupSummary = false,
                isLowPrioritySystem = false,
            ),
        )
        assertFalse(
            NotificationPayloadMapper.shouldMirror(
                packageName = "com.whatsapp",
                selfPackageName = "com.dexstudios.dex",
                isGroupSummary = true,
                isLowPrioritySystem = false,
            ),
        )
        assertFalse(
            NotificationPayloadMapper.shouldMirror(
                packageName = "com.android.systemui",
                selfPackageName = "com.dexstudios.dex",
                isGroupSummary = false,
                isLowPrioritySystem = true,
            ),
        )
        assertFalse(
            NotificationPayloadMapper.shouldMirror(
                packageName = "com.Slack",
                selfPackageName = "com.dexstudios.dex",
                isGroupSummary = false,
                isLowPrioritySystem = false,
                mutedPackages = setOf("com.slack"),
            ),
        )
        assertTrue(
            NotificationPayloadMapper.shouldMirror(
                packageName = "com.whatsapp",
                selfPackageName = "com.dexstudios.dex",
                isGroupSummary = false,
                isLowPrioritySystem = false,
                mutedPackages = setOf("com.slack"),
            ),
        )
    }

    @Test
    fun `isIncomingCall detects CATEGORY_CALL and ongoing full-screen call alerts`() {
        assertTrue(
            NotificationPayloadMapper.isIncomingCall(
                category = Notification.CATEGORY_CALL,
                hasFullScreenIntent = false,
                isOngoing = false,
                title = "Alice",
                body = "Voice call",
            ),
        )
        assertTrue(
            NotificationPayloadMapper.isIncomingCall(
                category = Notification.CATEGORY_MESSAGE,
                hasFullScreenIntent = true,
                isOngoing = true,
                title = "WhatsApp",
                body = "Incoming call from Bob",
            ),
        )
        assertFalse(
            NotificationPayloadMapper.isIncomingCall(
                category = Notification.CATEGORY_MESSAGE,
                hasFullScreenIntent = false,
                isOngoing = false,
                title = "Bob",
                body = "Are we still on for lunch?",
            ),
        )
    }

    @Test
    fun `buildPayload caches icon hashes per session so duplicate icons omit base64`() {
        val cache = NotificationPayloadMapper.SessionIconCache()
        val pngBytes = byteArrayOf(1, 2, 3, 4, 5, 6)

        val first = NotificationPayloadMapper.buildPayload(
            key = "notif_1",
            packageName = "com.whatsapp",
            appName = "WhatsApp",
            title = "Alice",
            body = "Hey!",
            timestampMs = 1_000L,
            category = Notification.CATEGORY_MESSAGE,
            isOngoing = false,
            isIncomingCall = false,
            canReply = true,
            messages = emptyList(),
            iconBytes = pngBytes,
            iconCache = cache,
        )
        assertNotNull(first.iconHash)
        assertNotNull(first.iconBase64)
        assertTrue(first.canReply)

        val second = NotificationPayloadMapper.buildPayload(
            key = "notif_2",
            packageName = "com.whatsapp",
            appName = "WhatsApp",
            title = "Alice",
            body = "You there?",
            timestampMs = 2_000L,
            category = Notification.CATEGORY_MESSAGE,
            isOngoing = false,
            isIncomingCall = false,
            canReply = true,
            messages = emptyList(),
            iconBytes = pngBytes,
            iconCache = cache,
        )
        assertEquals(first.iconHash, second.iconHash)
        assertNull("Repeated icon in same WS session must omit Base64", second.iconBase64)

        cache.clear()
        val afterClear = NotificationPayloadMapper.buildPayload(
            key = "notif_3",
            packageName = "com.whatsapp",
            appName = "WhatsApp",
            title = "Alice",
            body = "Hello again",
            timestampMs = 3_000L,
            category = Notification.CATEGORY_MESSAGE,
            isOngoing = false,
            isIncomingCall = false,
            canReply = true,
            messages = emptyList(),
            iconBytes = pngBytes,
            iconCache = cache,
        )
        assertNotNull(afterClear.iconBase64)
    }
}
