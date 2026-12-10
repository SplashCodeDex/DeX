package com.dexstudios.dex.core.domain.media

import com.dexstudios.dex.core.domain.entitlement.EntitlementSnapshot
import com.dexstudios.dex.core.domain.entitlement.EntitlementTier
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.entitlement.InMemoryEntitlementStore
import com.dexstudios.dex.core.protocol.FieldNames
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PlayOnPhoneRouterTest {

    private fun proRouter(): PlayOnPhoneRouter = PlayOnPhoneRouter(FeatureGate(InMemoryEntitlementStore(EntitlementSnapshot(tier = EntitlementTier.PRO))))

    @Test
    fun `path 1 routes drm streaming origins to handoff link and pauses pc`() {
        val router = proRouter()
        val drmCases = listOf(
            "https://www.netflix.com/watch/80100172" to "Netflix",
            "https://www.disneyplus.com/video/abc-123" to "Disney+",
            "https://www.primevideo.com/detail/0XYZ" to "Prime Video",
            "https://play.max.com/video/watch/123" to "Max",
            "https://www.hulu.com/watch/999" to "Hulu",
            "https://www.hotstar.com/in/shows/123" to "Hotstar",
        )

        for ((url, expectedProvider) in drmCases) {
            val route = assertIs<PlayOnPhoneRoute.DrmHandoff>(
                router.route(
                    ActiveDesktopMedia(
                        sessionId = "s-drm",
                        title = "Episode 1",
                        sourceUrl = url,
                        positionMs = 125_000L,
                    ),
                ),
                "Expected DrmHandoff for $url",
            )
            assertEquals(expectedProvider, route.providerName)
            assertEquals(url, route.handoffUrl)
            assertEquals(125L, route.timestampSec)
            assertTrue(route.pauseDesktopMedia)
            assertEquals(FieldNames.MODE_HANDOFF, route.offerPayload.mode)
            assertEquals(FieldNames.KIND_VIDEO, route.handoffPayload.kind)
        }
    }

    @Test
    fun `path 2 routes local media files to quic byte-range stream at exact timestamp`() {
        val router = proRouter()
        val route = assertIs<PlayOnPhoneRoute.LocalFileQuicStream>(
            router.route(
                ActiveDesktopMedia(
                    sessionId = "vlc-42",
                    title = "Interstellar.mkv",
                    appName = "VLC",
                    localFilePath = "D:\\Movies\\Interstellar.mkv",
                    positionMs = 3_615_000L,
                    quicStreamPort = 48423,
                ),
            ),
        )

        assertEquals("video/x-matroska", route.mimeType)
        assertEquals(3_615_000L, route.startPositionMs)
        assertEquals(48423, route.quicStreamPort)
        assertEquals("/media/stream/vlc-42", route.streamPath)
        assertTrue(route.pauseDesktopMedia)
        assertTrue(route.muteDesktopAudio)
        assertEquals(FieldNames.MODE_LOCAL_STREAM, route.offerPayload.mode)
        assertEquals(3615L, route.offerPayload.timestampSec)
    }

    @Test
    fun `path 3 routes general browser tabs and windows to live capture stream with pc auto-mute`() {
        val router = proRouter()
        val route = assertIs<PlayOnPhoneRoute.LiveCaptureStream>(
            router.route(
                ActiveDesktopMedia(
                    sessionId = "chrome-9",
                    title = "YouTube - Live Stream",
                    appName = "Chrome",
                    sourceUrl = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                    windowHandleOrId = "HWND:0x1234",
                    positionMs = 45_000L,
                ),
            ),
        )

        assertEquals("HWND:0x1234", route.windowHandleOrId)
        assertEquals(FieldNames.CODEC_H264, route.codec)
        assertTrue(route.audioEnabled)
        assertTrue(route.muteDesktopAudio)
        assertEquals(FieldNames.MODE_LIVE_CAPTURE, route.offerPayload.mode)
    }

    @Test
    fun `blocks when free tier peer unsupported unsafe url or no active media`() {
        val freeRouter = PlayOnPhoneRouter(FeatureGate(InMemoryEntitlementStore(EntitlementSnapshot(tier = EntitlementTier.FREE))))
        val proBlocked = assertIs<PlayOnPhoneRoute.Blocked>(
            freeRouter.route(ActiveDesktopMedia(sessionId = "1", title = "Video")),
        )
        assertEquals(PlayOnPhoneBlockedReason.PRO_REQUIRED, proBlocked.reason)

        val proRouter = proRouter()
        val peerBlocked = assertIs<PlayOnPhoneRoute.Blocked>(
            proRouter.route(ActiveDesktopMedia(sessionId = "1", title = "Video"), peerSupportsPlayOnPhone = false),
        )
        assertEquals(PlayOnPhoneBlockedReason.PEER_UNSUPPORTED, peerBlocked.reason)

        val unsafeBlocked = assertIs<PlayOnPhoneRoute.Blocked>(
            proRouter.route(ActiveDesktopMedia(sessionId = "1", sourceUrl = "javascript:alert(1)")),
        )
        assertEquals(PlayOnPhoneBlockedReason.UNSAFE_URL, unsafeBlocked.reason)

        val emptyBlocked = assertIs<PlayOnPhoneRoute.Blocked>(
            proRouter.route(ActiveDesktopMedia(sessionId = "1")),
        )
        assertEquals(PlayOnPhoneBlockedReason.NO_ACTIVE_MEDIA, emptyBlocked.reason)
    }

    @Test
    fun `matches genuine amazon video country tlds and rejects spoofed amazon evil domains`() {
        val router = proRouter()

        val ukPrime = assertIs<PlayOnPhoneRoute.DrmHandoff>(
            router.route(
                ActiveDesktopMedia(
                    sessionId = "s-uk",
                    title = "The Boys",
                    sourceUrl = "https://www.amazon.co.uk/gp/video/detail/B0875L",
                    positionMs = 60_000L,
                ),
            ),
        )
        assertEquals("Prime Video", ukPrime.providerName)

        // Spoofed domains must NEVER trigger DRM handoff — fall through to general live capture.
        val spoofed1 = assertIs<PlayOnPhoneRoute.LiveCaptureStream>(
            router.route(
                ActiveDesktopMedia(
                    sessionId = "s-spoof1",
                    title = "Spoof",
                    sourceUrl = "https://amazon.evil.com/gp/video/detail/123",
                ),
            ),
        )
        assertEquals(FieldNames.MODE_LIVE_CAPTURE, spoofed1.offerPayload.mode)

        val spoofed2 = assertIs<PlayOnPhoneRoute.LiveCaptureStream>(
            router.route(
                ActiveDesktopMedia(
                    sessionId = "s-spoof2",
                    title = "Spoof 2",
                    sourceUrl = "https://www.amazon.evil.com/gp/video/detail/123",
                ),
            ),
        )
        assertEquals(FieldNames.MODE_LIVE_CAPTURE, spoofed2.offerPayload.mode)
    }
}
