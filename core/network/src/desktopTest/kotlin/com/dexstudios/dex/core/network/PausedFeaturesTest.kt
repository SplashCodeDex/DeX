package com.dexstudios.dex.core.network

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Verifies the deliberate feature pause registry in [PausedFeatures].
 *
 * Play-Store-safe view-only screen mirroring (Phase 8) has satisfied its resume checklist
 * (strict `/ws` trust gate for control + binary frames, size bounds, view-only Android
 * MediaProjection + AudioPlaybackCapture) and is now enabled.
 */
class PausedFeaturesTest {

    @Test
    fun `play-store-safe view-only screen mirroring is enabled per Phase 8 resume checklist`() {
        assertTrue(PausedFeatures.SCREEN_MIRROR_ENABLED, "Phase 8 unpaused Play-Store-safe view-only mirroring")
        assertFalse(PausedFeatures.isPaused(PausedFeatures.SCREEN_MIRROR), "Screen mirroring must not be paused")
        assertTrue(PausedFeatures.SCREEN_MIRROR !in PausedFeatures.pausedFeatures)
    }

    @Test
    fun `pause notice stays informative and unknown features are not paused`() {
        assertTrue(PausedFeatures.pauseNotice(PausedFeatures.SCREEN_MIRROR).isNotBlank())
        assertFalse(PausedFeatures.isPaused("transfer"), "Only deliberately paused features are reported as paused")
    }
}
