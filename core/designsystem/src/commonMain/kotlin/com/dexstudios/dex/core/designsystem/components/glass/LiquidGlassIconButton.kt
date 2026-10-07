package com.dexstudios.dex.core.designsystem.components.glass

import androidx.compose.foundation.Indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButton
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButtonDefaults
import com.dexstudios.dex.core.designsystem.components.island.DynamicContentBlurConfig
import com.dexstudios.dex.core.designsystem.components.island.DynamicFluidityConfig
import com.dexstudios.dex.core.designsystem.components.island.transientContentBlur
import com.kyant.backdrop.Backdrop

/**
 * A [DeXButton] with [DeXButtonDefaults.glassIcon]; kept as a source-compatible entry point for existing call sites.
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

    val baseStyle = DeXButtonDefaults.glassIcon
    val style = remember(baseStyle, config, width, height, resolvedFluidity) {
        baseStyle.copy(
            shape = config.shape,
            minWidth = width,
            minHeight = height,
            exactSize = true,
            fluidity = resolvedFluidity,
            glass = config,
            pressPhysicsWhenDisabled = true,
        )
    }

    val effectivelyPressed by interactionSource.collectIsPressedAsState()

    DeXButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        style = style,
        containerColor = Color.Transparent,
        interactionSource = interactionSource,
        indication = indication,
        backdrop = backdrop,
        overlay = {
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
        },
    ) {}
}
