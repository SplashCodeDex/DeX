package com.dexstudios.dex.core.designsystem.components.glass

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Indication
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dexstudios.dex.core.designsystem.components.bubbleFluidity
import com.dexstudios.dex.core.designsystem.components.island.DynamicContentBlurConfig
import com.dexstudios.dex.core.designsystem.components.island.DynamicFluidityConfig
import com.dexstudios.dex.core.designsystem.components.island.transientContentBlur
import com.dexstudios.dex.core.designsystem.components.spotlight.spotlight
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.shadow.Shadow

/**
 * A reusable circular liquid-glass icon button.
 *
 * Samples a [backdrop] supplied by the caller (the real content behind the
 * button) and draws the liquid glass effect on press/interaction. No gradient
 * or wallpaper is injected into the button — it reflects whatever it samples.
 * When no [backdrop] is provided it falls back to a plain translucent surface
 * so it never draws "empty" glass.
 *
 * @param onClick invoked when the button is tapped.
 * @param width the bounding width of the button.
 * @param height the bounding height of the button.
 * @param config all glass styling knobs (shape, blur, lens, tint, highlights).
 * @param backdrop the content the glass samples; null renders a plain surface.
 * @param fluidity unified tactile bubble and parallax scaling configuration.
 * @param contentBlur transient optical content blur configuration for state changes or press.
 * @param contentBlurTrigger optional trigger state for optical blur; defaults to physical press state.
 */
@Composable
fun LiquidGlassIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    width: Dp = 56.dp,
    height: Dp = 56.dp,
    config: LiquidGlassConfig = LiquidGlassConfig(),
    backdrop: Backdrop? = LocalBackdrop.current,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    indication: Indication? = null,
    fluidity: DynamicFluidityConfig = DynamicFluidityConfig.Default,
    contentBlur: DynamicContentBlurConfig = DynamicContentBlurConfig.Disabled,
    contentBlurTrigger: Any? = null,
    enableBubbleFluidity: Boolean = fluidity.enabled,
    pressScale: Float = fluidity.pressScale,
    pullFactor: Float = fluidity.pullFactor,
    elasticity: Float = fluidity.elasticity,
    scalePressSpeed: Float = fluidity.scalePressSpeed,
    scalePressDamping: Float = fluidity.scalePressDamping,
    scaleSettleSpeed: Float = fluidity.scaleSettleSpeed,
    content: @Composable BoxScope.() -> Unit,
) {
    var isFluidityPressed by remember { mutableStateOf(false) }
    val isPressed by interactionSource.collectIsPressedAsState()
    val effectivelyPressed = isPressed || isFluidityPressed

    // Authentic Apple glass optics: responsive sink on press, elastic high-bouncy overshoot on release
    val pressProgress by animateFloatAsState(
        targetValue = if (effectivelyPressed) 1f else 0f,
        animationSpec = spring(
            dampingRatio = if (effectivelyPressed) scalePressDamping else Spring.DampingRatioHighBouncy,
            stiffness = if (effectivelyPressed) scalePressSpeed else scaleSettleSpeed,
        ),
        label = "liquidPress",
    )

    val resolvedFluidity = remember(
        enableBubbleFluidity,
        pressScale,
        pullFactor,
        elasticity,
        scalePressSpeed,
        scalePressDamping,
        scaleSettleSpeed,
    ) {
        DynamicFluidityConfig(
            enabled = enableBubbleFluidity,
            pressScale = pressScale,
            pullFactor = pullFactor,
            elasticity = elasticity,
            scalePressSpeed = scalePressSpeed,
            scalePressDamping = scalePressDamping,
            scaleSettleSpeed = scaleSettleSpeed,
        )
    }

    val fluidityModifier = if (resolvedFluidity.enabled) {
        Modifier.bubbleFluidity(
            config = resolvedFluidity,
            onPressedChanged = { isFluidityPressed = it },
        )
    } else {
        Modifier
    }

    val glassModifier = if (backdrop != null && width >= 1.dp && height >= 1.dp) {
        Modifier
            .size(width, height)
            .then(fluidityModifier)
            .drawBackdrop(
                backdrop = backdrop,
                shape = { config.shape },
                effects = {
                    if (config.vibrancyEnabled) vibrancy()
                    blur(config.blurRadiusPx(pressProgress, this))
                    if (config.lensHeight > 0.dp && config.lensAmount > 0.dp) {
                        // Touch compression increases lens refraction depth by ~1.15x resting depth
                        val refraction = config.refractionScale(pressProgress)
                        lens(
                            refractionHeight = (config.lensHeight * refraction).toPx(),
                            refractionAmount = (config.lensAmount * refraction).toPx(),
                            depthEffect = config.depthEffect,
                            chromaticAberration = config.chromaticAberration,
                        )
                    }
                },
                highlight = { config.dynamicHighlight(pressProgress) },
                shadow = { config.dropShadow },
                innerShadow = { config.innerShadow },
                onDrawSurface = {
                    if (config.surfaceTint.isSpecified && config.surfaceTintAlpha > 0f) {
                        drawRect(config.surfaceTint.copy(alpha = config.surfaceTintAlpha))
                    }
                },
            )
    } else {
        Modifier
            .size(width.coerceAtLeast(0.dp), height.coerceAtLeast(0.dp))
            .then(fluidityModifier)
            .clip(config.shape)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.4f))
            .border(1.dp, Color.White.copy(alpha = 0.2f), config.shape)
    }

    Box(
        modifier = modifier
            .then(glassModifier)
            // The beam sits between the glass surface and the click target, so it lands on the
            // refraction without altering it: the tint, blur, lens and drop shadow are all still
            // owned by `config` and its shared tokens, and the beam only adds light on top.
            .spotlight(shape = config.shape, pressProgress = { pressProgress })
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = indication,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .transientContentBlur(
                    trigger = contentBlurTrigger ?: effectivelyPressed,
                    config = contentBlur,
                ),
            contentAlignment = Alignment.Center,
            content = content,
        )
    }
}
