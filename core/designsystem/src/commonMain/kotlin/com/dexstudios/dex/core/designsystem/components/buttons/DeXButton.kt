package com.dexstudios.dex.core.designsystem.components.buttons

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Indication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.dexstudios.dex.core.designsystem.components.bubbleFluidity
import com.dexstudios.dex.core.designsystem.components.glass.DefaultDarkGlareIntensity
import com.dexstudios.dex.core.designsystem.components.glass.DefaultFlatFillAlpha
import com.dexstudios.dex.core.designsystem.components.glass.DefaultGlareIntensity
import com.dexstudios.dex.core.designsystem.components.glass.DefaultKyantDark
import com.dexstudios.dex.core.designsystem.components.glass.LiquidGlassConfig
import com.dexstudios.dex.core.designsystem.components.glass.LiquidGlassPresets
import com.dexstudios.dex.core.designsystem.components.glass.LocalBackdrop
import com.dexstudios.dex.core.designsystem.components.glass.kyantRim
import com.dexstudios.dex.core.designsystem.components.island.DynamicFluidityConfig
import com.dexstudios.dex.core.designsystem.components.island.DynamicMotionConfig
import com.dexstudios.dex.core.designsystem.components.spotlight.SpotlightConfig
import com.dexstudios.dex.core.designsystem.components.spotlight.spotlight
import com.dexstudios.dex.core.designsystem.theme.HoverEase
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy

/**
 * Cast-shadow intensity for a button, expressed as a single elevation step.
 *
 * The spot and ambient alphas used to be hand-picked at every call site, which is how a 4dp
 * shadow ended up at 0.20/0.10 in one panel and 0.15/0.08 in the next. Declaring only the
 * elevation here and deriving both alphas from one table makes the whole app share a single
 * shadow ramp, so raising or calming every button is a one-value change.
 */
@Immutable
data class DeXButtonShadow(val elevation: Dp) {
    /** Spot (directional) shadow alpha implied by [elevation]. */
    val spotAlpha: Float get() = alphasFor(elevation).first

    /** Ambient (fill) shadow alpha implied by [elevation]; always trails the spot alpha. */
    val ambientAlpha: Float get() = alphasFor(elevation).second

    companion object {
        val None = DeXButtonShadow(0.dp)
        val Low = DeXButtonShadow(2.dp)
        val Base = DeXButtonShadow(4.dp)
        val Raised = DeXButtonShadow(8.dp)
        val Floating = DeXButtonShadow(12.dp)
    }
}

/**
 * Single source of truth for the button ramp: every (spot, ambient) pair the app uses, keyed by
 * elevation band. Keep this the only place shadow opacity is decided.
 */
private fun alphasFor(elevation: Dp): Pair<Float, Float> = when {
    elevation <= 0.dp -> 0f to 0f
    elevation < 3.dp -> 0.15f to 0.08f
    elevation < 6.dp -> 0.20f to 0.10f
    elevation < 10.dp -> 0.35f to 0.18f
    else -> 0.48f to 0.26f
}

/**
 * Geometry, motion and photometry for a [DeXButton].
 *
 * A style is one of the [DeXButtonDefaults] presets, or a preset `.copy(...)`-ed to move a
 * single button up or down the ramp. Only vary what genuinely differs between call sites —
 * the point of this type is that most buttons should not be configured at all.
 *
 * @param shape Outline used for the clip, the shadow, the glare rim and the spotlight, so all
 *   four stay locked together and no caller can desynchronise them.
 * @param minWidth Minimum surface width, for buttons that must stay a readable target.
 * @param minHeight Minimum surface height.
 * @param horizontalPadding Inset between the surface edge and its content.
 * @param verticalPadding Inset between the surface edge and its content.
 * @param shadow Resting cast shadow; the live elevation additionally dips by 20% at full press.
 * @param hoverScale Scale at rest 1.0, at full hover [hoverScale]. 1.0 disables the lift.
 * @param hoverLift Upward translation at full hover, in addition to [hoverScale].
 * @param raiseOnHover Bumps the surface above its siblings while hovered, so a scaled button
 *   never renders underneath the neighbour it is scaling away from.
 * @param fluidity Tactile press deformation physics.
 * @param spotlight Beam photometry. Ignored when [spotlightEnabled] is false.
 * @param spotlightEnabled Escape hatch for surfaces with nothing to light, such as a button
 *   whose child paints its own opaque fill.
 * @param fillWidth Lets the content Row claim the full offered width instead of wrapping, which
 *   is what weighted spacers need for a content block that re-centres itself as it expands.
 * @param fillSurface Marks the button as adopting the size its caller imposed (weight,
 *   fillMaxWidth, an explicit height) instead of hugging its content. Required whenever the
 *   style carries no min size, otherwise the surface collapses onto its content. Deliberately
 *   off by default: a `Row` offers bounded constraints to every child, so filling
 *   unconditionally would stretch a circular icon button into a pill.
 * @param contentGap Spacing between content children (icon to label).
 * @param border Rim drawn just inside the clipped edge. A translucent fill needs one: without a
 *   rim there is nothing marking where the button stops on a busy background, which is why the
 *   filter chips carry one rather than relying on their tint alone.
 * @param glass Refracting liquid-glass surface. When non-null and a backdrop is available,
 *   replaces the opaque fill, cast shadow and glare rim with kyant `drawBackdrop`.
 * @param exactSize Size the surface exactly to minWidth x minHeight instead of using them as a floor.
 *   Needed by surfaces whose bounds are animated by the caller every frame.
 * @param pressPhysicsWhenDisabled Keep press deformation and press-driven optics alive while disabled. A disabled
 *   button normally goes inert; an expanded island is disabled as a button but
 *   must still feel physical.
 */
@Immutable
data class DeXButtonStyle(
    val shape: Shape,
    val minWidth: Dp = 0.dp,
    val minHeight: Dp = 0.dp,
    val horizontalPadding: Dp = 0.dp,
    val verticalPadding: Dp = 0.dp,
    val shadow: DeXButtonShadow = DeXButtonShadow.Base,
    val hoverScale: Float = 1f,
    val hoverLift: Dp = 0.dp,
    val raiseOnHover: Boolean = false,
    val fluidity: DynamicFluidityConfig = DynamicFluidityConfig.Default,
    val spotlight: SpotlightConfig = SpotlightConfig.Default,
    val spotlightEnabled: Boolean = true,
    val glareEnabled: Boolean = true,
    val fillWidth: Boolean = false,
    val fillSurface: Boolean = false,
    val contentGap: Dp = 8.dp,
    val border: BorderStroke? = null,
    val glass: LiquidGlassConfig? = null,
    val exactSize: Boolean = false,
    val pressPhysicsWhenDisabled: Boolean = false,
)

/**
 * The button ramp. Each preset exists because at least one surface in the app needs it; adding
 * a preset means deleting a hand-rolled chain, not inventing a look.
 */
object DeXButtonDefaults {
    /** Square icon button: close buttons, the drag-handle pin, the mirror rotate control. */
    val icon = DeXButtonStyle(
        shape = CircleShape,
        shadow = DeXButtonShadow.Base,
        hoverScale = 1.05f,
        contentGap = 0.dp,
    )

    /** Toolbar pill: the quick-action row, 62x48dp, lifting 3dp as it grows. */
    val pill = DeXButtonStyle(
        shape = CircleShape,
        minWidth = 62.dp,
        minHeight = 48.dp,
        shadow = DeXButtonShadow.Base,
        hoverScale = 1.08f,
        hoverLift = (-3).dp,
        raiseOnHover = true,
    )

    /** Labelled call to action: pairing confirm/cancel, dialog cancel. */
    val action = DeXButtonStyle(
        shape = CircleShape,
        minWidth = 80.dp,
        horizontalPadding = 18.dp,
        verticalPadding = 10.dp,
        shadow = DeXButtonShadow.Base,
        spotlight = SpotlightConfig.Focused,
    )

    /** Full-width pill: the send-file bars in the device status and history panels. */
    val wide = DeXButtonStyle(
        shape = CircleShape,
        minHeight = 40.dp,
        horizontalPadding = 16.dp,
        shadow = DeXButtonShadow.Base,
        hoverScale = 1.05f,
    )

    /** Small rounded rectangle: settings chips and file-preview actions. */
    val compact = DeXButtonStyle(
        shape = RoundedCornerShape(8.dp),
        minHeight = 32.dp,
        horizontalPadding = 12.dp,
        verticalPadding = 6.dp,
        shadow = DeXButtonShadow.Low,
        hoverScale = 1.05f,
        contentGap = 6.dp,
    )

    /** Tighter rounded rectangle for dense strips: notification and toast actions. */
    val dense = DeXButtonStyle(
        shape = RoundedCornerShape(12.dp),
        horizontalPadding = 12.dp,
        verticalPadding = 6.dp,
        shadow = DeXButtonShadow.Low,
        contentGap = 6.dp,
    )

    /** Stadium action for modal dialog footers, 22dp radius over a 44dp height. */
    val stadium = DeXButtonStyle(
        shape = RoundedCornerShape(22.dp),
        minHeight = 44.dp,
        horizontalPadding = 20.dp,
        shadow = DeXButtonShadow.Low,
        contentGap = 6.dp,
    )

    /** Elevated floating toolbar button, used where a control must clear its neighbours. */
    val floating = pill.copy(shadow = DeXButtonShadow.Floating, minWidth = 40.dp, minHeight = 40.dp)

    /**
     * Flat text button: a bare label with no fill, no cast shadow and no rim. A surface treatment
     * on a word you can tap reads as a button-shaped hole, so every material layer is off and only
     * the press deformation survives. This is what Android's text buttons delegate to.
     */
    val text = DeXButtonStyle(
        shape = CircleShape,
        minWidth = 0.dp,
        minHeight = 40.dp,
        horizontalPadding = 16.dp,
        verticalPadding = 0.dp,
        shadow = DeXButtonShadow.None,
        spotlightEnabled = false,
        glareEnabled = false,
        contentGap = 8.dp,
    )

    /**
     * Flat icon button: the icon-shaped sibling of [text], for a circular control sitting on bare
     * page background. A cast shadow on a transparent fill has nothing to sit on, so the material
     * layers are off and only the press deformation survives. 44dp is the house size for a small
     * circular touch target, so it matches the clear-search target rather than Material's 48dp.
     *
     * Where a control *does* sit on a surface with something behind it, prefer the glass
     * treatment over this — a flat target on a backdrop is glass refusing to refract.
     */
    val flatIcon = DeXButtonStyle(
        shape = CircleShape,
        minWidth = 44.dp,
        minHeight = 44.dp,
        shadow = DeXButtonShadow.None,
        spotlightEnabled = false,
        glareEnabled = false,
        contentGap = 0.dp,
    )

    /**
     * Filter chip: a pill of translucent tint inside a hairline rim, carrying a short label.
     *
     * Every material layer is off. The fill is a tint of the page rather than an opaque surface, so
     * a cast shadow would float on nothing and a glare rim would trace a shape the user cannot see.
     * A rim is what actually defines the chip against a busy background, which is why [border]
     * exists. Set it per-call from the selected state, not here — a chip is defined by being
     * either picked or not.
     */
    val chip = DeXButtonStyle(
        shape = CircleShape,
        minHeight = 28.dp,
        horizontalPadding = 14.dp,
        verticalPadding = 6.dp,
        shadow = DeXButtonShadow.None,
        spotlightEnabled = false,
        glareEnabled = false,
        contentGap = 0.dp,
    )

    /**
     * Settings / list row: a full-width tappable band of icon, label and optional trailing content.
     *
     * The one button surface that is a *container* rather than a control you can see. It carries no
     * fill, no rim and no cast shadow, because a row in a list is identified by its position and
     * text, not by a surface — the same reasoning as [flatIcon], stretched to full width.
     *
     * Press feedback is therefore the [spotlight] beam plus the squish, not a colour change. On a
     * pointer that beam tracks the cursor, which is the whole affordance; on touch it is invisible
     * and the squish carries it, so the row is never dead. `fillWidth` starts the content at the
     * left edge instead of centring it, which is what a list row needs and a pill does not.
     *
     * The 48dp floor is a touch target, not a visual height: rows with only a label are shorter
     * and this is what keeps them tappable.
     */
    val listRow = DeXButtonStyle(
        shape = RoundedCornerShape(12.dp),
        minHeight = 48.dp,
        horizontalPadding = 16.dp,
        verticalPadding = 12.dp,
        shadow = DeXButtonShadow.None,
        spotlight = SpotlightConfig.Focused,
        glareEnabled = false,
        fillWidth = true,
        contentGap = 16.dp,
    )

    /**
     * Circular refracting glass icon button: the pill-nav and history toolbar controls.
     * Glass carries its own highlight and drop shadow, so the glare rim and cast shadow are off.
     */
    val glassIcon: DeXButtonStyle
        @Composable get() = DeXButtonStyle(
            shape = CircleShape,
            minWidth = 56.dp,
            minHeight = 56.dp,
            shadow = DeXButtonShadow.None,
            glareEnabled = false,
            contentGap = 0.dp,
            glass = LiquidGlassPresets.IconButton,
        )

    /** Labelled refracting glass call to action, 52dp tall. */
    val glassAction: DeXButtonStyle
        @Composable get() = DeXButtonStyle(
            shape = RoundedCornerShape(24.dp),
            minHeight = 52.dp,
            horizontalPadding = 24.dp,
            shadow = DeXButtonShadow.None,
            glareEnabled = false,
            contentGap = 10.dp,
            glass = LiquidGlassPresets.IconButton,
        )

    private val WearMinTouchTarget = 48.dp
    private val WearDefaultButtonSize = 52.dp

    /**
     * Circular icon button for Wear OS.
     *
     * Adheres to Wear OS Material 3 specifications:
     * - Minimum accessibility touch target floor is 48dp ([WearMinTouchTarget]).
     * - Standard IconButton default container size is 52dp ([WearDefaultButtonSize]), matching
     *   `IconButtonDefaults.DefaultButtonSize` (ref: https://developer.android.com/reference/kotlin/androidx/wear/compose/material3/IconButtonDefaults#DefaultButtonSize()).
     *
     * A cast shadow on an OLED/black watch face has nothing to land on, so [shadow] is disabled
     * ([DeXButtonShadow.None]). Hover scaling is disabled on touch-driven watch displays ([hoverScale] = 1f).
     */
    val wearIcon = DeXButtonStyle(
        shape = CircleShape,
        minWidth = WearDefaultButtonSize,
        minHeight = WearDefaultButtonSize,
        shadow = DeXButtonShadow.None,
        hoverScale = 1f,
        contentGap = 0.dp,
    )

    /**
     * Full-width stadium action button for Wear OS.
     *
     * Adheres to Wear OS Material 3 specifications:
     * - Minimum accessibility touch target floor is 48dp ([WearMinTouchTarget]).
     * - Standard Button default height is 52dp ([WearDefaultButtonSize]), matching
     *   `ButtonDefaults.Height` (ref: https://developer.android.com/reference/kotlin/androidx/wear/compose/material3/ButtonDefaults#Height()).
     *
     * Stretches full-width ([fillWidth] = true) with 14dp horizontal padding. A cast shadow on an OLED/black
     * watch face has nothing to land on, so [shadow] is disabled ([DeXButtonShadow.None]). Hover scaling is
     * disabled on touch-driven watch displays ([hoverScale] = 1f).
     */
    val wearAction = DeXButtonStyle(
        shape = CircleShape,
        minHeight = WearDefaultButtonSize,
        fillWidth = true,
        horizontalPadding = 14.dp,
        shadow = DeXButtonShadow.None,
        hoverScale = 1f,
    )

    /**
     * Circular refracting glass icon button for Wear OS.
     *
     * Derived from [glassIcon] with watch-appropriate geometry meeting Wear OS M3 specs:
     * container size matches [wearIcon] (52dp, adhering to
     * `IconButtonDefaults.DefaultButtonSize`, ref: https://developer.android.com/reference/kotlin/androidx/wear/compose/material3/IconButtonDefaults#DefaultButtonSize(),
     * well above the 48dp accessibility floor [WearMinTouchTarget]), and hover scaling is
     * disabled ([hoverScale] = 1f).
     */
    val wearGlassIcon: DeXButtonStyle
        @Composable get() = glassIcon.copy(
            minWidth = wearIcon.minWidth,
            minHeight = wearIcon.minHeight,
            hoverScale = 1f,
        )
}

/**
 * The single button surface for the app.
 *
 * Every interactive button in DeX is this composable with a [DeXButtonStyle] (or
 * [DeXCloseButton], which is itself built on it). That centralisation is the whole point: the
 * touch physics, the cast shadow, the glare rim, the hand cursor, the press-coupled
 * deformation and the [spotlight] beam are one indivisible stack, so a new button inherits the
 * full treatment instead of the author remembering to add each layer.
 *
 * The modifier order below is load-bearing and must not be rearranged at call sites:
 *
 * ```
 * caller modifier (layout, drag, z-order)
 *   -> hover scale + lift
 *     -> bubble fluidity
 *       -> [opaque] cast shadow -> clip -> container fill
 *          OR [glass] drawBackdrop (or translucent fallback) -> clip
 *            -> border (if specified)
 *              -> spotlight          <- needs the fill beneath it and the click target above it
 *                -> glare rim
 *                  -> hover + cursor
 *                    -> click target  <- the spotlight must stay an ancestor to observe hover
 *                      -> content, then overlay
 * ```
 *
 * [overlay] is drawn inside the click target so corner badges stay clickable, which is why the
 * surface is a [Box] and the content a [Row] within it.
 *
 * @param onClick Invoked on a completed tap. Consumes nothing else from the pointer stream.
 * @param modifier Caller-owned placement, measurement and layering. Use it for behaviour that
 *   is genuinely this button's own (expansion layout, drag tracking); never for visuals, which
 *   belong to [style].
 * @param style Geometry, motion and photometry. Default [DeXButtonDefaults.pill].
 * @param enabled Disables interaction, the hand cursor, the shadow, the glare and the beam.
 * @param containerColor Resting surface fill.
 * @param hoverContainerColor Surface fill at full hover, cross-faded over 200ms.
 * @param interactionSource Hoisted so callers that need hover or press state can share it.
 * @param indication Optional visual indication for clicks and presses.
 * @param backdrop The content behind the button sampled for liquid-glass refraction;
 *   defaults to [LocalBackdrop.current]. Ignored when [DeXButtonStyle.glass] is null.
 * @param overlay Optional corner decoration drawn above the content, inside the click target.
 * @param content Button content. Tint it explicitly; there is no ambient content colour.
 */
@Composable
fun DeXButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    style: DeXButtonStyle = DeXButtonDefaults.pill,
    containerColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    hoverContainerColor: Color = containerColor,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    indication: Indication? = null,
    backdrop: Backdrop? = LocalBackdrop.current,
    overlay: (@Composable BoxScope.() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val isHoveredRaw by interactionSource.collectIsHoveredAsState()
    val isPressedRaw by interactionSource.collectIsPressedAsState()
    var isFluidityPressed by remember { mutableStateOf(false) }
    val pressGate = enabled || style.pressPhysicsWhenDisabled
    val isPressed = (isPressedRaw || isFluidityPressed) && pressGate
    val isActive = isHoveredRaw && enabled

    val pressSpringSpec = if (style.glass != null) {
        spring<Float>(
            dampingRatio = if (isPressed) style.fluidity.scalePressDamping else Spring.DampingRatioHighBouncy,
            stiffness = if (isPressed) style.fluidity.scalePressSpeed else style.fluidity.scaleSettleSpeed,
        )
    } else {
        DynamicMotionConfig.Default.springSpec<Float>(isPressed)
    }

    val pressProgress by animateFloatAsState(
        targetValue = if (isPressed) 1f else 0f,
        animationSpec = pressSpringSpec,
        label = "DeXButtonPressProgress",
    )
    val hoverScale by animateFloatAsState(
        targetValue = if (isActive) style.hoverScale else 1f,
        animationSpec = tween(500, easing = HoverEase),
        label = "DeXButtonHoverScale",
    )
    val hoverLift by animateDpAsState(
        targetValue = if (isActive) style.hoverLift else 0.dp,
        animationSpec = tween(500, easing = HoverEase),
        label = "DeXButtonHoverLift",
    )
    val elevation by animateDpAsState(
        targetValue = (style.shadow.elevation * (1f - 0.20f * pressProgress)).coerceAtLeast(0.dp),
        animationSpec = DynamicMotionConfig.Default.springSpec(isPressed),
        label = "DeXButtonElevation",
    )
    val resolvedContainerColor by animateColorAsState(
        targetValue = if (isActive) hoverContainerColor else containerColor,
        animationSpec = tween(200),
        label = "DeXButtonContainerColor",
    )

    val glassActive = style.glass != null && backdrop != null && (!style.exactSize || (style.minWidth >= 1.dp && style.minHeight >= 1.dp))

    // Flat surfaces still want the authentic kyant rim. Highlight is an SDF stroke
    // shader and never samples pixels — only effects (blur/lens/vibrancy) do — so
    // kyantRim runs it against an empty backdrop with an empty effects block.
    val flatRimConfig = remember { LiquidGlassConfig() }

    Box(
        modifier = modifier
            .then(if (style.raiseOnHover) Modifier.zIndex(if (isActive) 1f else 0f) else Modifier)
            .graphicsLayer {
                scaleX = hoverScale
                scaleY = hoverScale
                translationY = hoverLift.toPx()
            },
    ) {
        Box(
            modifier = Modifier
                // The surface hugs its content, floored by the variant's minimum, unless the
                // caller imposed a size of its own. Sizing it here rather than on the content
                // Row is what leaves that Row free to wrap, so centring has slack to work with.
                .then(
                    if (style.exactSize) {
                        Modifier.size(
                            style.minWidth.coerceAtLeast(0.dp),
                            style.minHeight.coerceAtLeast(0.dp),
                        )
                    } else {
                        Modifier.defaultMinSize(minWidth = style.minWidth, minHeight = style.minHeight)
                    },
                )
                .then(if (style.fillSurface) Modifier.fillMaxSize() else Modifier)
                .bubbleFluidity(
                    config = style.fluidity.copy(enabled = pressGate),
                    onPressedChanged = { isFluidityPressed = it },
                )
                .then(
                    when {
                        glassActive -> {
                            val glassConfig = style.glass
                            Modifier
                                .drawBackdrop(
                                    backdrop = backdrop,
                                    shape = { style.shape },
                                    effects = {
                                        if (glassConfig.vibrancyEnabled) vibrancy()
                                        blur(glassConfig.blurRadiusPx(pressProgress, this))
                                        if (glassConfig.lensHeight > 0.dp && glassConfig.lensAmount > 0.dp) {
                                            val refraction = glassConfig.refractionScale(pressProgress)
                                            lens(
                                                refractionHeight = (glassConfig.lensHeight * refraction).toPx(),
                                                refractionAmount = (glassConfig.lensAmount * refraction).toPx(),
                                                depthEffect = glassConfig.depthEffect,
                                                chromaticAberration = glassConfig.chromaticAberration,
                                            )
                                        }
                                    },
                                    highlight = { glassConfig.dynamicHighlight(pressProgress) },
                                    shadow = { glassConfig.dropShadow },
                                    innerShadow = { glassConfig.innerShadow },
                                    onDrawSurface = {
                                        if (glassConfig.surfaceTint.isSpecified && glassConfig.surfaceTintAlpha > 0f) {
                                            drawRect(glassConfig.surfaceTint.copy(alpha = glassConfig.surfaceTintAlpha))
                                        }
                                    },
                                )
                                .clip(style.shape)
                        }

                        style.glass != null -> {
                            Modifier
                                .clip(style.shape)
                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.4f))
                                .border(1.dp, Color.White.copy(alpha = 0.2f), style.shape)
                        }

                        else -> {
                            Modifier
                                .shadow(
                                    elevation = elevation,
                                    shape = style.shape,
                                    spotColor = Color.Black.copy(alpha = style.shadow.spotAlpha),
                                    ambientColor = Color.Black.copy(alpha = style.shadow.ambientAlpha),
                                )
                                .clip(style.shape)
                                // Translucent flat fill: the kyant Plus rim brightens the page
                                // through the surface, not only the button's own colour.
                                .background(resolvedContainerColor.copy(alpha = resolvedContainerColor.alpha * DefaultFlatFillAlpha))
                                .then(
                                    if (style.glareEnabled) {
                                        Modifier.kyantRim(
                                            shape = style.shape,
                                            highlight = { flatRimConfig.dynamicHighlight(pressProgress) },
                                            darkHighlight = {
                                                DefaultKyantDark.copy(
                                                    alpha = DefaultDarkGlareIntensity * (1f + 0.60f * pressProgress),
                                                )
                                            },
                                        )
                                    } else {
                                        Modifier
                                    },
                                )
                        }
                    },
                )
                .then(if (style.border != null) Modifier.border(style.border, style.shape) else Modifier)
                .spotlight(
                    shape = style.shape,
                    config = style.spotlight,
                    enabled = enabled && style.spotlightEnabled,
                    pressProgress = { pressProgress },
                )
                .then(
                    // Glass paints light via drawBackdrop's highlight slot; only the dark
                    // 180° lobe is missing. Flat styles with glare already drew both above.
                    if (glassActive) {
                        Modifier.kyantRim(
                            shape = style.shape,
                            highlight = { null },
                            darkHighlight = {
                                DefaultKyantDark.copy(
                                    alpha = DefaultDarkGlareIntensity * (1f + 0.60f * pressProgress),
                                )
                            },
                        )
                    } else {
                        Modifier
                    },
                )
                .hoverable(interactionSource = interactionSource, enabled = enabled)
                .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                .clickable(
                    interactionSource = interactionSource,
                    indication = indication,
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick,
                ),
            // The content Row wraps its children and the Row is then centred here, so an icon in
            // a fixed square (close button, toolbar pill, 40dp tool) lands dead centre and an
            // icon-plus-label group in a full-width pill reads as one centred lockup. Variants
            // that need to lay their content out themselves set fillWidth and the Row's own
            // start arrangement takes over from here.
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = Modifier
                    .then(if (style.fillWidth) Modifier.fillMaxWidth() else Modifier)
                    .padding(horizontal = style.horizontalPadding, vertical = style.verticalPadding),
                horizontalArrangement = Arrangement.spacedBy(style.contentGap),
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )

            overlay?.invoke(this)
        }
    }
}
