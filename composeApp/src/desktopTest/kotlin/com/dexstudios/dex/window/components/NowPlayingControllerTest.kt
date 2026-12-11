package com.dexstudios.dex.window.components

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.dexstudios.dex.auth.AuthState
import com.dexstudios.dex.core.data.DataStoreEntitlementStorage
import com.dexstudios.dex.core.domain.entitlement.EntitlementTier
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.media.PlayOnPhoneBlockedReason
import com.dexstudios.dex.core.domain.media.PlayOnPhoneRoute
import com.dexstudios.dex.core.network.services.MediaContinuityService
import com.dexstudios.dex.core.network.storage.DataStoreEntitlementStore
import com.dexstudios.dex.core.protocol.FieldNames
import com.dexstudios.dex.core.protocol.MediaCommandPayload
import com.dexstudios.dex.core.protocol.MediaStatePayload
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import org.junit.After
import org.junit.Test
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NowPlayingControllerTest {
    private val tempDir = Files.createTempDirectory("dex_now_playing_ctrl_test")

    @After
    fun tearDown() {
        AuthState.updateFingerprints(emptySet())
        tempDir.toFile().deleteRecursively()
    }

    private fun newDataStore(name: String) = PreferenceDataStoreFactory.createWithPath(
        produceFile = { tempDir.resolve("$name.preferences_pb").toString().toPath() },
    )

    @Test
    fun `switches phone vs PC media, dispatches transport commands, and enforces FeatureGate for Play on Phone`() = runTest {
        val ds = newDataStore("now_playing")
        val entStore = DataStoreEntitlementStore(DataStoreEntitlementStorage(ds))
        val gate = FeatureGate(entStore)

        val localCommands = mutableListOf<MediaCommandPayload>()
        val outboundFrames = mutableListOf<String>()
        val service = MediaContinuityService(featureGate = gate).apply {
            localCommandHandler = { cmd ->
                localCommands.add(cmd)
                true
            }
            outboundSender = { _, frame ->
                outboundFrames.add(frame)
                true
            }
        }
        AuthState.updateFingerprints(setOf("phone-1"))

        service.handleInboundMediaState(
            "phone-1",
            MediaStatePayload(
                sessionId = "s-phone",
                title = "Phone Track",
                artist = "Artist A",
                playbackState = FieldNames.PLAYBACK_PLAYING,
                durationMs = 200_000L,
                positionMs = 50_000L,
                canSeek = true,
            ),
        )
        service.publishLocalMediaState(
            MediaStatePayload(
                sessionId = "s-pc",
                title = "PC Video",
                appName = "VLC",
                playbackState = FieldNames.PLAYBACK_PAUSED,
                durationMs = 100_000L,
                positionMs = 10_000L,
            ),
        )

        val controller = NowPlayingController(
            mediaContinuityService = service,
            featureGate = gate,
            isPeerConnectedFn = { it == "phone-1" },
        )

        // Default Phone tab targets phone media and dispatches over outboundSender
        assertEquals("Phone Track", controller.currentDisplayedMedia()?.title)
        assertTrue(controller.togglePlayPause())
        assertTrue(controller.nextTrack())
        assertTrue(controller.previousTrack())
        assertTrue(controller.seekTo(90_000L))
        assertTrue(controller.setVolume(0.45f))
        assertEquals(6, outboundFrames.size)
        assertEquals(1, outboundFrames.count { com.dexstudios.dex.core.protocol.ProtocolEnvelope.decodeType(it) == com.dexstudios.dex.core.protocol.MessageTypes.MEDIA_STATE })
        assertEquals(5, outboundFrames.count { com.dexstudios.dex.core.protocol.ProtocolEnvelope.decodeType(it) == com.dexstudios.dex.core.protocol.MessageTypes.MEDIA_COMMAND })

        // Switch to PC tab -> dispatches to localCommandHandler
        controller.selectSource(MediaSourceTab.PC)
        assertEquals("PC Video", controller.currentDisplayedMedia()?.title)
        assertTrue(controller.togglePlayPause())
        assertEquals(FieldNames.CMD_PLAY, localCommands.single().command)

        // Play on Phone gated behind Pro
        assertFalse(controller.isPlayOnPhoneProAllowed)
        val blocked = controller.triggerPlayOnPhone(sourceUrl = "https://youtu.be/abc?t=10")
        assertIs<PlayOnPhoneRoute.Blocked>(blocked)
        assertEquals(PlayOnPhoneBlockedReason.PRO_REQUIRED, blocked.reason)

        // Upgrade to Pro -> routes DRM handoff and sets activePlayOnPhone
        entStore.setTier(EntitlementTier.PRO)
        assertTrue(controller.isPlayOnPhoneProAllowed)
        val route = controller.triggerPlayOnPhone(sourceUrl = "https://www.netflix.com/watch/12345")
        assertIs<PlayOnPhoneRoute.DrmHandoff>(route)
        controller.stopPlayOnPhone()
        assertNull(controller.activePlayOnPhone.value)
    }
}
