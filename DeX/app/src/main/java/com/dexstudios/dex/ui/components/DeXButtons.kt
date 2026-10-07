package com.dexstudios.dex.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dexstudios.dex.core.designsystem.components.bubbleFluidity
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButtonDefaults
import com.dexstudios.dex.core.designsystem.components.glass.LiquidGlassPanel
import com.dexstudios.dex.core.designsystem.components.glass.LiquidGlassPresets
import com.dexstudios.dex.core.designsystem.components.glass.LiquidGlassTokens
import com.dexstudios.dex.core.designsystem.components.island.DynamicFluidityConfig
import com.kyant.backdrop.Backdrop
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButton as DeXSharedButton

// ============================================================================
// DeX Button Wrappers — thin Android-side aliases over the shared DeXButton.
//
// These exist only to preserve Material3's call shape (`ButtonColors`, `enabled`,
// `interactionSource`) so the existing call sites compile unchanged. The surface,
// press physics, shadow ramp, glare rim and spotlight all come from
// `core:designsystem`, so the project has exactly one button implementation and
// one place to tune it.
// ============================================================================

/**
 * Solid filled button. Delegates to the shared [DeXSharedButton] with [DeXButtonDefaults.pill],
 * so it inherits the same press-driven spotlight and cast-shadow ramp as the desktop app.
 *
 * Material3's ripple is deliberately not carried over: the shared surface is indication-free and
 * expresses press through the bubble squish plus the beam. The kyant `drawBackdrop` pass is gone
 * for the same reason — an opaque fill painted over it left nothing of the effect to see.
 */
@Composable
fun DeXButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    shape: androidx.compose.ui.graphics.Shape = ButtonDefaults.shape,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    content: @Composable RowScope.() -> Unit,
) {
    val container = if (enabled) colors.containerColor else colors.disabledContainerColor
    val contentColor = if (enabled) colors.contentColor else colors.disabledContentColor

    DeXSharedButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        style = remember(shape) { DeXButtonDefaults.pill.copy(shape = shape) },
        containerColor = container,
        interactionSource = interactionSource,
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) { content() }
    }
}

/**
 * Flat text button: a bare label with no fill, shadow or rim, since a surface treatment on a word
 * you can tap reads as a button-shaped hole. Delegates to [DeXButtonDefaults.text].
 */
@Composable
fun DeXTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.textButtonColors(),
    shape: androidx.compose.ui.graphics.Shape = ButtonDefaults.textShape,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    content: @Composable RowScope.() -> Unit,
) {
    val contentColor = if (enabled) colors.contentColor else colors.disabledContentColor

    DeXSharedButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        // Height is left to the content, matching Material's text button rather than a fixed 40dp.
        style = remember(shape) { DeXButtonDefaults.text.copy(shape = shape, minHeight = 0.dp) },
        containerColor = Color.Transparent,
        interactionSource = interactionSource,
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) { content() }
    }
}

/**
 * Refracting liquid-glass button.
 *
 * A glass preset of the shared [DeXSharedButton] with [DeXButtonDefaults.glassAction].
 */
@Composable
fun LiquidGlassButton(text: String, onClick: () -> Unit, backdrop: Backdrop?, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true) {
    DeXSharedButton(
        style = DeXButtonDefaults.glassAction.copy(
            glass = LiquidGlassPresets.IconButton.copy(
                shape = RoundedCornerShape(24.dp),
                blurRadius = 14.dp,
                surfaceTint = MaterialTheme.colorScheme.primary,
                surfaceTintAlpha = 0.28f,
                glareFactor = LiquidGlassTokens.GlareFactor * 100f,
            ),
        ),
        backdrop = backdrop,
        enabled = enabled,
        onClick = onClick,
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.3f),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            fontSize = 15.sp,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

