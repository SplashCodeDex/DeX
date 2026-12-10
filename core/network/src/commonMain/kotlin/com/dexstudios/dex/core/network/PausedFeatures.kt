package com.dexstudios.dex.core.network

/**
 * Features that are DELIBERATELY PAUSED and must stay inert until the pause is lifted
 * explicitly. This object is the single place that records the decision, the reason, and
 * the exact steps a future change must take to resume the feature.
 *
 * Why a registry instead of scattered `if (false)` guards: a paused feature has to be
 * discoverable (one grep answers "is X shipping?"), auditable (the resume checklist lives
 * beside the flag), and impossible to half-enable by accident. Every consumer reads the
 * same constant, so a resume is a one-line change plus the checklist — not a hunt.
 *
 * Rules for paused features:
 * - Transport surfaces (wire handlers, server routes) must IGNORE paused traffic at the
 *   boundary instead of processing it and discarding the result. Inert is not enough: the
 *   parsing and side effects themselves are the risk.
 * - UI entry points must not offer the feature, and the feature's window/panel must state
 *   the pause rather than render a live stream.
 * - Pausing is never a substitute for a security fix: an unauthenticated path that happens
 *   to reach a paused feature is still an unauthenticated path.
 */
object PausedFeatures {

    /** Screen mirroring (phone display streamed to the desktop mirror window). */
    const val SCREEN_MIRROR = "screen-mirror"

    /**
     * Play-Store-safe view-only screen mirroring (Phone -> PC via Android `MediaProjection`
     * + `AudioPlaybackCapture`) is ENABLED per docs/ROADMAP.md & docs/IMPLEMENTATION_PLAN.md
     * Phase 8.
     *
     * Resume checklist satisfied:
     * 1. Strict `/ws` inbound trust gate enforced for `mirror-start`, `mirror-config`,
     *    `mirror-stop`, and binary mirror frames in [WebSocketRoutes] (untrusted sessions
     *    are dropped and logged before touching [IMirrorEngine]).
     * 2. Capture-side trust re-check and MediaProjection user consent remain mandatory on
     *    Android (strictly view-only; zero Accessibility/ADB/touch injection).
     * 3. Binary frames are size-bounded (`MAX_MIRROR_FRAME_BYTES`) before decoding, and
     *    high-throughput H.264/Opus streams carry QUIC metadata (`quicStreamPort`, `codec`,
     *    `audioEnabled`, `audioCodec`, `bitrateBps`) via `MirrorConfigPayload`.
     * 4. `MirrorWindow` and quick-action entry points read [isPaused] from this single flag.
     */
    const val SCREEN_MIRROR_ENABLED = true

    /** Every feature currently paused, for greppable/auditable reporting. */
    val pausedFeatures: Set<String> = buildSet {
        if (!SCREEN_MIRROR_ENABLED) add(SCREEN_MIRROR)
    }

    fun isPaused(feature: String): Boolean = feature in pausedFeatures

    /** One-line, user-facing phrasing for logs and placeholder UI. */
    fun pauseNotice(feature: String): String = when (feature) {
        SCREEN_MIRROR -> "Screen mirroring is paused in this release and is not available."
        else -> "This feature is paused in this release."
    }
}
