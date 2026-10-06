package com.dexstudios.dex.core.designsystem.components.glass

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import com.dexstudios.dex.core.designsystem.components.DampedDragConfig
import com.dexstudios.dex.core.designsystem.components.spotlight.SpotlightConfig
import com.dexstudios.dex.core.designsystem.theme.LiquidToggleTokens
import com.dexstudios.dex.core.designsystem.theme.isDeXDarkTheme
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop

/**
 * LiquidToggle: the DeX switch. A glass pebble riding a capsule track.
 *
 * The pebble is [LiquidPebble] — the same travelling glass surface the navigation indicator uses.
 * A switch is two slots one pitch apart, so the toggle's entire feel is the shared component's
 * and cannot drift away from it. This file owns only what is genuinely the switch's: the
 * translucent capsule track, and the accent it fills with as the pebble crosses.
 *
 * The track is recorded into a layer backdrop and handed to the pebble as its refracted layer,
 * so the bead has the track behind it to bend. Without that it renders as a flat translucent
 * rectangle, which is the one thing this control must not look like.
 *
 * The track's fill is driven by the same [com.dexstudios.dex.core.designsystem.components.DampedDragPhysics]
 * instance the pebble renders from — not a copy of its state — so the fill and the bead are
 * frame-exact and cannot lead or lag each other on a fast flick.
 *
 * The whole track is the gesture target, not just the pebble. A 64x28dp control that only
 * responds on a 40x24dp sub-region is a control that eats clicks, and this one lives in a
 * settings list where a missed click reads as a broken app.
 *
 * @param checked current state, read through [androidx.compose.runtime.rememberUpdatedState] so
 *   a commit that lands long after the pointer went down still fires against the current value.
 * @param onCheckedChange invoked with the committed state; null renders the switch disabled.
 * @param enabled whether the control accepts input.
 * @param backdrop content the glass samples; falls back to an empty backdrop.
 * @param config glass optics for the pebble.
 * @param dragConfig spring channels; see [DampedDragConfig].
 * @param spotlightConfig beam cast by the press; see [SpotlightConfig].
 * @param hapticFeedbackType fired when a commit actually changes the value, so a drag that
 *   snaps back to where it started stays silent. Null disables it.
 */
@Composable
fun LiquidToggle(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    backdrop: Backdrop? = LocalBackdrop.current,
    config: LiquidGlassConfig = LiquidGlassPresets.Pebble,
    dragConfig: DampedDragConfig = LiquidPebbleDefaults.dragConfig,
    spotlightConfig: SpotlightConfig = LiquidPebbleDefaults.spotlight,
    hapticFeedbackType: HapticFeedbackType? = HapticFeedbackType.TextHandleMove,
) {
    val isDark = isDeXDarkTheme()
    val accentColor = if (isDark) LiquidToggleTokens.Accent.Dark else LiquidToggleTokens.Accent.Light
    val trackColor = if (isDark) LiquidToggleTokens.Track.Dark else LiquidToggleTokens.Track.Light
    val trackAlpha = if (isDark) LiquidToggleTokens.TrackAlpha.Dark else LiquidToggleTokens.TrackAlpha.Light
    val trackBorderColor = if (isDark) LiquidToggleTokens.Border.Dark else LiquidToggleTokens.Border.Light

    val trackWidth = LiquidToggleTokens.TrackWidth
    val trackHeight = LiquidToggleTokens.TrackHeight
    val thumbPadding = LiquidToggleTokens.ThumbPadding
    val slotPitch = trackWidth - LiquidToggleTokens.ThumbWidth - thumbPadding * 2

    val density = LocalDensity.current
    val borderStrokePx = with(density) { LiquidToggleTokens.BorderWidth.toPx() }
    val interactive = enabled && onCheckedChange != null

    val capsule = remember { RoundedCornerShape(50) }
    val trackBackdrop = rememberLayerBackdrop()

    val physics = rememberLiquidPebblePhysics(
        selectedSlot = if (checked) 1 else 0,
        onSelect = { slot -> onCheckedChange?.invoke(slot == 1) },
        slotCount = 2,
        slotPitch = slotPitch,
        pebbleSize = LiquidPebbleDefaults.Size,
        interactive = interactive,
        dragConfig = dragConfig,
        hapticFeedbackType = hapticFeedbackType,
    )

    Box(
        modifier = modifier.size(trackWidth, trackHeight),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .layerBackdrop(trackBackdrop)
                .matchParentSize()
                .clip(capsule)
                .drawBehind {
                    val fraction = physics.value
                    val alphaScale = if (interactive) 1f else LiquidToggleTokens.DisabledAlpha
                    val fill = lerp(trackColor.copy(alpha = trackAlpha), accentColor, fraction)
                    drawRect(fill.copy(alpha = fill.alpha * alphaScale))

                    val border = lerp(
                        trackBorderColor,
                        accentColor.copy(alpha = LiquidToggleTokens.BorderAccentAlpha),
                        fraction,
                    )
                    drawOutline(
                        outline = capsule.createOutline(size, layoutDirection, this),
                        color = border.copy(alpha = border.alpha * alphaScale),
                        style = Stroke(width = borderStrokePx),
                    )
                }
                .shinyGlare(shape = capsule),
        )

        LiquidPebble(
            physics = physics,
            size = LiquidPebbleDefaults.Size,
            startOffset = thumbPadding,
            slotPitch = slotPitch,
            backdrop = backdrop,
            refractedBackdrop = trackBackdrop,
            config = config,
            spotlightConfig = spotlightConfig,
            interactive = interactive,
            role = Role.Switch,
            toggleState = ToggleableState(checked),
            onToggleClick = { onCheckedChange?.invoke(!checked) },
        )
    }
}
