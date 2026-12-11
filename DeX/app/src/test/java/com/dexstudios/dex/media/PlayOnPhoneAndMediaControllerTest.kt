package com.dexstudios.dex.media

import android.content.Context
import android.content.Intent
import android.media.session.PlaybackState
import android.net.Uri
import com.dexstudios.dex.core.domain.entitlement.EntitlementSnapshot
import com.dexstudios.dex.core.domain.entitlement.EntitlementTier
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.entitlement.InMemoryEntitlementStore
import com.dexstudios.dex.core.network.services.MediaContinuityService
import com.dexstudios.dex.core.protocol.FieldNames
import com.dexstudios.dex.core.protocol.PlayOnPhoneOfferPayload
import com.dexstudios.dex.network.HandoffLauncher
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkStatic
import io.mockk.unmockkConstructor
import io.mockk.unmockkStatic
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayOnPhoneAndMediaControllerTest {

    @Test
    fun `PlayOnPhoneReceiver declines offers on Free tier via FeatureGate`() = runTest {
        val store = InMemoryEntitlementStore(EntitlementSnapshot(tier = EntitlementTier.FREE))
        val gate = FeatureGate(store)
        val mediaSvc = MediaContinuityService(featureGate = gate)
        val sentFrames = mutableListOf<String>()
        mediaSvc.outboundSender = { _, frame ->
            sentFrames.add(frame)
            true
        }
        val launcher = HandoffLauncher(mockk<Context>(relaxed = true)) { true }
        val receiver = PlayOnPhoneReceiver(
            featureGate = gate,
            mediaContinuityService = mediaSvc,
            handoffLauncher = launcher,
        )

        val outcome = receiver.handleOffer(
            senderFingerprint = "pc_fp",
            offer = PlayOnPhoneOfferPayload(
                sessionId = "s1",
                mode = FieldNames.MODE_HANDOFF,
                url = "https://youtube.com/watch?v=abc&t=30",
            ),
        )

        assertTrue(outcome is PlayOnPhoneHandleOutcome.Declined)
        assertNull(receiver.activeSession.value)
        assertEquals(1, sentFrames.size)
        assertTrue(sentFrames.first().contains("\"accepted\":false"))
    }

    @Test
    fun `PlayOnPhoneReceiver launches valid DRM handoff and rejects unsafe schemes on Pro`() = runTest {
        val gate = FeatureGate(InMemoryEntitlementStore(EntitlementSnapshot(tier = EntitlementTier.PRO)))
        val mediaSvc = MediaContinuityService(featureGate = gate)
        val sentFrames = mutableListOf<String>()
        mediaSvc.outboundSender = { _, frame ->
            sentFrames.add(frame)
            true
        }
        var launchedCount = 0
        val launcher = HandoffLauncher(mockk<Context>(relaxed = true)) {
            launchedCount++
            true
        }
        val receiver = PlayOnPhoneReceiver(
            featureGate = gate,
            mediaContinuityService = mediaSvc,
            handoffLauncher = launcher,
        )

        val rejected = receiver.handleOffer(
            senderFingerprint = "pc_fp",
            offer = PlayOnPhoneOfferPayload(
                sessionId = "bad1",
                mode = FieldNames.MODE_HANDOFF,
                url = "javascript:alert(1)",
            ),
        )
        assertTrue(rejected is PlayOnPhoneHandleOutcome.Declined)
        assertEquals(0, launchedCount)

        mockkStatic(Uri::class)
        mockkConstructor(Intent::class)
        try {
            every { Uri.parse(any()) } returns mockk(relaxed = true)
            every { anyConstructed<Intent>().addFlags(any()) } answers { self as Intent }
            every { anyConstructed<Intent>().addCategory(any()) } answers { self as Intent }

            val accepted = receiver.handleOffer(
                senderFingerprint = "pc_fp",
                offer = PlayOnPhoneOfferPayload(
                    sessionId = "ok1",
                    mode = FieldNames.MODE_HANDOFF,
                    url = "https://youtube.com/watch?v=dQw4w9WgXcQ",
                    timestampSec = 42L,
                    title = "Demo Video",
                ),
            )
            assertTrue(accepted is PlayOnPhoneHandleOutcome.HandedOffDrm)
            assertEquals(1, launchedCount)
            assertTrue(sentFrames.last().contains("\"accepted\":true"))
        } finally {
            unmockkStatic(Uri::class)
            unmockkConstructor(Intent::class)
        }
    }

    @Test
    fun `PlayOnPhoneReceiver validates local stream paths against traversal and exposes activeSession`() = runTest {
        assertFalse(PlayOnPhoneReceiver.isSafeLocalStreamPath("/api/dex/media/../../etc/passwd"))
        assertFalse(PlayOnPhoneReceiver.isSafeLocalStreamPath("/api/dex/media/stream/abc?redirect=http://evil"))
        assertFalse(PlayOnPhoneReceiver.isSafeLocalStreamPath("/other/path"))
        assertTrue(PlayOnPhoneReceiver.isSafeLocalStreamPath("/api/dex/media/stream/tok123"))

        val gate = FeatureGate(InMemoryEntitlementStore(EntitlementSnapshot(tier = EntitlementTier.PRO)))
        val mediaSvc = MediaContinuityService(featureGate = gate)
        mediaSvc.outboundSender = { _, _ -> true }
        val receiver = PlayOnPhoneReceiver(
            featureGate = gate,
            mediaContinuityService = mediaSvc,
            handoffLauncher = HandoffLauncher(mockk<Context>(relaxed = true)) { true },
            peerEndpointProvider = { "192.168.1.42" to 48424 },
            bearerTokenProvider = { "secret-tok" },
        )

        val bad = receiver.handleOffer(
            senderFingerprint = "pc_fp",
            offer = PlayOnPhoneOfferPayload(
                sessionId = "s2",
                mode = FieldNames.MODE_LOCAL_STREAM,
                streamUrl = "/api/dex/media/stream/%2e%2e/secret",
            ),
        )
        assertTrue(bad is PlayOnPhoneHandleOutcome.Declined)

        val good = receiver.handleOffer(
            senderFingerprint = "pc_fp",
            offer = PlayOnPhoneOfferPayload(
                sessionId = "s3",
                mode = FieldNames.MODE_LOCAL_STREAM,
                streamUrl = "/api/dex/media/stream/tok123",
                timestampSec = 95L,
                title = "Holiday.mp4",
                mimeType = "video/mp4",
                quicStreamPort = 48423,
            ),
        )
        assertTrue(good is PlayOnPhoneHandleOutcome.ReadyToPlayStream)
        val active = receiver.activeSession.value
        assertNotNull(active)
        assertEquals("https://192.168.1.42:48424/api/dex/media/stream/tok123", active!!.streamUrl)
        assertEquals(95L, active.startTimestampSec)
        assertEquals("secret-tok", active.bearerToken)
        assertEquals(48423, active.quicPort)

        receiver.dismissActiveSession()
        assertNull(receiver.activeSession.value)
    }

    @Test
    fun `PhoneMediaSessionController maps Android playback states cleanly`() {
        assertEquals(FieldNames.PLAYBACK_PLAYING, PhoneMediaSessionController.mapPlaybackState(PlaybackState.STATE_PLAYING))
        assertEquals(FieldNames.PLAYBACK_PLAYING, PhoneMediaSessionController.mapPlaybackState(PlaybackState.STATE_BUFFERING))
        assertEquals(FieldNames.PLAYBACK_PAUSED, PhoneMediaSessionController.mapPlaybackState(PlaybackState.STATE_PAUSED))
        assertEquals(FieldNames.PLAYBACK_STOPPED, PhoneMediaSessionController.mapPlaybackState(PlaybackState.STATE_STOPPED))
        assertEquals(FieldNames.PLAYBACK_STOPPED, PhoneMediaSessionController.mapPlaybackState(null))
    }
}
