package com.dexstudios.dex.core.designsystem.components.glass

import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.util.lerp
import com.dexstudios.dex.core.designsystem.components.DampedDragConfig
import com.dexstudios.dex.core.designsystem.components.DampedDragPhysics
import com.dexstudios.dex.core.designsystem.components.island.DynamicFluidityConfig
import com.dexstudios.dex.core.designsystem.components.rememberDampedDragPhysics
import com.dexstudios.dex.core.designsystem.components.spotlight.SpotlightConfig
import com.dexstudios.dex.core.designsystem.components.spotlight.spotlight
import com.dexstudios.dex.core.designsystem.theme.DarkBackground
import com.dexstudios.dex.core.designsystem.theme.LiquidToggleTokens
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.emptyBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.shadow.InnerShadow

/**
 * House physics and photometry defaults for [LiquidToggle].
 *
 * Grouped so a call site can adopt the whole feel of the control with one reference, the way
 * [com.dexstudios.dex.core.designsystem.components.island.DynamicPillDefaults] does, and so the
 * numbers are tuned in one place instead of at every use.
 */
object LiquidToggleDefaults {
    /**
     * [DampedDragConfig] with the vertical lean switched on.
     *
     * The lean reuses [DynamicFluidityConfig.PULL_FACTOR] rather than restating 0.08, so the
     * pull strength of this control stays tied to every other fluid surface in the app.
     */
    val dragConfig = DampedDragConfig(
        verticalPullFactor = DynamicFluidityConfig.PULL_FACTOR,
    )

    /**
     * Beam for the thumb, dimmer and tighter than [SpotlightConfig.Default].
     *
     * A 40x24dp target cannot carry a 0.70-radius pool at 0.24 intensity without washing out
     * the very refraction the beam is meant to reveal. `followPointer` is off because the
     * finger is already on the thumb and the thumb is already moving; a pool that chases the
     * pointer inside a moving target only adds jitter.
     */
    val spotlight = SpotlightConfig(
        intensity = 0.20f,
        radius = 0.55f,
        falloff = 2.1f,
        followPointer = false,
    )
}

/**
 * LiquidToggle: the DeX switch. A glass pebble riding a capsule track.
 *
 * Everything about this control is a single continuous element. The thumb is one shape
 * that translates, swells, squashes and refracts — it is never swapped, cross-faded, or
 * redrawn. Two optical channels run off one press value ([DampedDragPhysics.pressProgress]):
 * the lens opens as the surface is compressed, and a rim highlight fades in. Blur sheds at
 * the same time, so a press resolves the glass instead of frosting it further.
 *
 * The thumb samples the track it sits on as its own backdrop, through a lens that is
 * squashed vertically at rest and opens on press. That is why the track is recorded into a
 * [rememberLayerBackdrop] rather than merely drawn: without it there is nothing behind the
 * pebble to bend, and the effect collapses to a flat translucent rectangle.
 *
 * The whole track is the gesture target, not just the pebble. A 64x28 control that only
 * responds on a 40x24 sub-region is a control that eats clicks, and this one lives in a
 * settings list where a missed click reads as a broken app.
 *
 * @param checked current state. Read through [rememberUpdatedState] so a drag that commits
 *   long after the pointer went down still fires against the value that is current then.
 * @param onCheckedChange invoked with the committed state; null renders the switch disabled.
 * @param enabled whether the control accepts input.
 * @param backdrop the content the glass samples. Falls back to [emptyBackdrop] so the thumb
 *   still refracts its own track when the host provides no ambient backdrop.
 * @param config glass optics for the thumb.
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
    config: LiquidGlassConfig = LiquidGlassPresets.ToggleThumb,
    dragConfig: DampedDragConfig = LiquidToggleDefaults.dragConfig,
    spotlightConfig: SpotlightConfig = LiquidToggleDefaults.spotlight,
    hapticFeedbackType: HapticFeedbackType? = HapticFeedbackType.TextHandleMove,
) {
    val isDark = MaterialTheme.colorScheme.background == DarkBackground
    val accentColor = if (isDark) LiquidToggleTokens.Accent.Dark else LiquidToggleTokens.Accent.Light
    val trackColor = if (isDark) LiquidToggleTokens.Track.Dark else LiquidToggleTokens.Track.Light
    val trackAlpha = if (isDark) LiquidToggleTokens.TrackAlpha.Dark else LiquidToggleTokens.TrackAlpha.Light
    val trackBorderColor = if (isDark) LiquidToggleTokens.Border.Dark else LiquidToggleTokens.Border.Light

    val trackWidth = LiquidToggleTokens.TrackWidth
    val trackHeight = LiquidToggleTokens.TrackHeight
    val thumbWidth = LiquidToggleTokens.ThumbWidth
    val thumbHeight = LiquidToggleTokens.ThumbHeight
    val thumbPadding = LiquidToggleTokens.ThumbPadding

    val density = LocalDensity.current
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val paddingPx = with(density) { thumbPadding.toPx() }
    val travelPx = with(density) { (trackWidth - thumbWidth - thumbPadding * 2).toPx() }
    val borderStrokePx = with(density) { LiquidToggleTokens.BorderWidth.toPx() }

    // Held as State objects rather than unwrapped with `by`: the physics captures these
    // lambdas once and keeps them for the control's lifetime, so a tap that commits long
    // after the pointer went down has to read the value at that moment, not the one from
    // whenever the instance happened to be built.
    val currentChecked = rememberUpdatedState(checked)
    val latestOnCheckedChange = rememberUpdatedState(onCheckedChange)
    val interactive = enabled && onCheckedChange != null
    val haptic = LocalHapticFeedback.current

    // Rounded rather than elliptical: a percent corner resolves against the box's smaller
    // side, so 50% yields exactly half the short edge — a true capsule on both the 64x28
    // track and the 40x24 thumb, from one shape. It stays a CornerBasedShape, which is what
    // the lens effect requires in order to resolve per-corner refraction radii.
    val capsule = remember { RoundedCornerShape(50) }

    val physics = rememberDampedDragPhysics(
        initialValue = if (checked) 1f else 0f,
        valueRange = 0f..1f,
        config = dragConfig,
        enabled = interactive,
        onDragStopped = { didDrag, draggedTarget ->
            val target = if (didDrag) {
                if (draggedTarget >= 0.5f) 1f else 0f
            } else {
                if (currentChecked.value) 0f else 1f
            }
            val commit = target == 1f
            // Only a commit that actually flips the value clicks. A drag that is released
            // back on its own side has changed nothing and should say so.
            if (commit != currentChecked.value) {
                hapticFeedbackType?.let { haptic.performHapticFeedback(it) }
            }
            latestOnCheckedChange.value?.invoke(commit)
            target
        },
        onDragTarget = { currentTarget, dragAmount ->
            val delta = if (travelPx > 0f) dragAmount.x / travelPx else 0f
            if (isLtr) currentTarget + delta else currentTarget - delta
        },
    )

    // External state changes (a command from the phone, a restored setting) have to travel
    // the same spring as a tap, so a toggle never looks like it snapped. Guarded because a
    // local commit has already set the target; without it the tap would animate twice.
    LaunchedEffect(checked, physics) {
        val target = if (checked) 1f else 0f
        if (target != physics.targetValue) physics.settleTo(target)
    }

    val trackBackdrop = rememberLayerBackdrop()
    val outerBackdrop = backdrop ?: emptyBackdrop()

    // The track, squashed and re-expanded by press, sampled from underneath the thumb.
    val refractedTrack = rememberBackdrop(trackBackdrop) { drawBackdrop ->
        val progress = physics.pressProgress
        val scaleX = lerp(
            LiquidToggleTokens.TrackSampleScale.RestX,
            LiquidToggleTokens.TrackSampleScale.PressedX,
            progress,
        )
        val scaleY = lerp(
            LiquidToggleTokens.TrackSampleScale.RestY,
            LiquidToggleTokens.TrackSampleScale.PressedY,
            progress,
        )
        scale(scaleX, scaleY) { drawBackdrop() }
    }
    val thumbBackdrop = rememberCombinedBackdrop(outerBackdrop, refractedTrack)

    Box(
        modifier = modifier
            .size(trackWidth, trackHeight)
            .pointerHoverIcon(if (interactive) PointerIcon.Hand else PointerIcon.Default)
            .semantics {
                role = Role.Switch
                if (interactive) {
                    // State and action are published separately: `ToggleableState` only
                    // carries ON/OFF, so the click action has to be added on its own.
                    // Declared as a semantic action rather than a real clickable, because
                    // the gesture is owned by the physics and a clickable would fire twice.
                    toggleableState = ToggleableState(checked)
                    onClick {
                        latestOnCheckedChange.value?.invoke(!currentChecked.value)
                        true
                    }
                } else {
                    disabled()
                }
            }
            .then(physics.modifier),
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

                    // Reference behaviour: a flat fill lerping track -> accent with the
                    // fraction. The rim and glare below are additive, drawn on top.
                    val fill = lerp(trackColor.copy(alpha = trackAlpha), accentColor, fraction)
                    drawRect(fill.copy(alpha = fill.alpha * alphaScale))

                    val border = lerp(trackBorderColor, accentColor.copy(alpha = 0.5f), fraction)
                    drawOutline(
                        outline = capsule.createOutline(size, layoutDirection, this),
                        color = border.copy(alpha = border.alpha * alphaScale),
                        style = Stroke(width = borderStrokePx),
                    )
                }
                .shinyGlare(shape = capsule),
        )

        Box(
            Modifier
                .graphicsLayer {
                    val fraction = physics.value
                    translationX = if (isLtr) {
                        lerp(paddingPx, paddingPx + travelPx, fraction)
                    } else {
                        lerp(-paddingPx, -(paddingPx + travelPx), fraction)
                    }
                    translationY = physics.translationY
                }
                .drawBackdrop(
                    backdrop = thumbBackdrop,
                    shape = { capsule },
                    effects = {
                        val progress = physics.pressProgress
                        blur(config.blurRadiusPx(progress, this))

                        val refractionHeight =
                            config.lensHeight.toPx() * config.refractionScale(progress) +
                                config.pressLensHeightPx(progress, this)
                        val refractionAmount =
                            config.lensAmount.toPx() * config.refractionScale(progress) +
                                config.pressLensAmountPx(progress, this)

                        if (refractionHeight > 0f && refractionAmount > 0f) {
                            lens(
                                refractionHeight = refractionHeight,
                                refractionAmount = refractionAmount,
                                depthEffect = config.depthEffect,
                                chromaticAberration = config.chromaticAberration,
                            )
                        }
                    },
                    highlight = {
                        val progress = physics.pressProgress
                        val base = config.highlight
                        base.copy(
                            width = base.width / LiquidToggleTokens.PressHighlightWidthDivisor,
                            blurRadius = base.blurRadius / LiquidToggleTokens.PressHighlightWidthDivisor,
                            alpha = progress,
                        )
                    },
                    shadow = { config.dropShadow },
                    innerShadow = {
                        val base = config.innerShadow
                        if (base == null || base.alpha <= 0f) {
                            null
                        } else {
                            // Radius, offset and alpha all scale with press, so the rim
                            // grows out of the edge as the surface is compressed. Scaling
                            // the offset too is what keeps it tracking the growing radius
                            // instead of detaching from it.
                            val progress = physics.pressProgress
                            InnerShadow(
                                radius = base.radius * progress,
                                offset = DpOffset(
                                    base.offset.x * progress,
                                    base.offset.y * progress,
                                ),
                                color = base.color,
                                alpha = base.alpha * progress,
                            )
                        }
                    },
                    layerBlock = {
                        val deform = LiquidToggleTokens.VelocityDeform
                        val velocity = physics.velocity / deform.Normalizer
                        val stretch = (velocity * deform.StretchX).coerceIn(-deform.MaxDeform, deform.MaxDeform)
                        val squash = (velocity * deform.SquashY).coerceIn(-deform.MaxDeform, deform.MaxDeform)
                        scaleX = physics.scaleX / (1f - stretch)
                        scaleY = physics.scaleY * (1f - squash)
                    },
                    onDrawSurface = {
                        // Opaque white at rest, fully dissolved at full press, so the
                        // knob reads as a solid pebble until the finger turns it to glass.
                        // The tint underneath is additive and grounds the glass while the
                        // wash is gone; at rest the wash hides it entirely.
                        if (config.surfaceTint.isSpecified && config.surfaceTintAlpha > 0f) {
                            drawRect(config.surfaceTint.copy(alpha = config.surfaceTintAlpha))
                        }
                        drawRect(Color.White.copy(alpha = 1f - physics.pressProgress))
                    },
                )
                .spotlight(
                    shape = capsule,
                    config = spotlightConfig,
                    enabled = interactive,
                    pressProgress = physics.pressProgress,
                )
                .size(thumbWidth, thumbHeight),
        )
    }
}
