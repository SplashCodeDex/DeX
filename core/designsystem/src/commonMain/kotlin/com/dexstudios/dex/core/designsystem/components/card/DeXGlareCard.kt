package com.dexstudios.dex.core.designsystem.components.card

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.dexstudios.dex.core.designsystem.components.glass.LiquidGlassPresets
import com.dexstudios.dex.core.designsystem.components.glass.LocalBackdrop
import com.dexstudios.dex.core.designsystem.components.glass.kyantRim
import com.dexstudios.dex.core.designsystem.components.glass.shinyGlare
import com.kyant.backdrop.drawBackdrop

/**
 * A card surface with a directional glare rim and a solid fill, replicating the "Scan" card style.
 *
 * This is the cheap counterpart to [com.dexstudios.dex.core.designsystem.components.glass.LiquidGlassPanel]:
 * it borrows the shared glass highlight and drops the blur, the lens and the refraction, so it can
 * sit on a large surface or inside a scroll without the shader cost. When a surface is small enough
 * that a real backdrop is affordable, prefer the glass panel.
 *
 * Samples [LocalBackdrop] when one is provided — which [com.dexstudios.dex.core.designsystem.components.overlay.DeXDialogHost]
 * and the app's screen-level backdrops both do — and degrades to a plain fill when it is not, so
 * the card is never invisible.
 *
 * @param backgroundColor Overrides the fill. `null` uses the theme's surface variant.
 */
@Composable
fun DeXGlareCard(modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(48.dp), backgroundColor: Color? = null, content: @Composable BoxScope.() -> Unit) {
    val backdrop = LocalBackdrop.current
    val iconConfig = LiquidGlassPresets.IconButton
    val iconHighlight = iconConfig.highlight
    Box(
        modifier = modifier
            .then(
                if (backdrop != null) {
                    Modifier
                        .drawBackdrop(
                            backdrop = backdrop,
                            shape = { shape },
                            effects = {},
                            highlight = { iconHighlight },
                        )
                        .shinyGlare(
                            shape = shape,
                            width = iconHighlight.width,
                            angle = iconConfig.glareAngle,
                            intensity = 0f,
                            darkAngle = iconConfig.darkGlareAngle,
                            darkIntensity = iconConfig.darkGlareAlpha * iconConfig.darkGlareFactor,
                            drawLight = false,
                            drawDark = true,
                        )
                } else {
                    // No backdrop to sample: still the real kyant rim, zero refraction.
                    Modifier.kyantRim(shape = shape, highlight = { iconHighlight })
                },
            )
            .clip(shape),
    ) {
        // Background layer
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(backgroundColor ?: MaterialTheme.colorScheme.surfaceVariant),
        )

        // Content
        content()
    }
}
