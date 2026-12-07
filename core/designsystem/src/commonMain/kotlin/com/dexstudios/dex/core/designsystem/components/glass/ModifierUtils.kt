package com.dexstudios.dex.core.designsystem.components.glass

import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.emptyBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.highlight.HighlightStyle

// Rim tokens (Android-derived, matching liquid-glass-2026-08-17T18-35-42.json).
const val DefaultGlareAngle = -52.82f
const val DefaultGlareIntensity = 0.78f

/**
 * Default stock Kyant [Highlight] for flat surfaces — diagonal at [DefaultGlareAngle]
 * with [LiquidGlassTokens.GlareFalloff], using stock width (`0.5.dp`), stock blur (`0.25.dp`),
 * and stock [HighlightStyle.Default] color (`Color.White.copy(alpha = 0.5f)`).
 */
val DefaultKyantLight: Highlight = Highlight(
    alpha = DefaultGlareIntensity,
    style = HighlightStyle.Default(
        angle = DefaultGlareAngle,
        falloff = LiquidGlassTokens.GlareFalloff,
    ),
)

/**
 * Real stock Kyant [Highlight] rim on a flat surface — no backdrop sampling, no blur,
 * no lens, no refraction.
 *
 * [Highlight] is an SDF stroke shader (`pow(abs(dot(grad, angle)), falloff)`); it
 * never reads backdrop pixels. This entry point runs [drawBackdrop] against
 * [emptyBackdrop] with an empty effects block so flat controls keep the authentic
 * single-pass Kyant rim at zero sampling cost.
 */
fun Modifier.kyantRim(shape: Shape, highlight: () -> Highlight? = { DefaultKyantLight }): Modifier = this.drawBackdrop(
    backdrop = emptyBackdrop(),
    shape = { shape },
    effects = {},
    highlight = highlight,
    shadow = null,
    innerShadow = null,
)

/**
 * Applies a smooth vertical fading edge (alpha gradient mask) to scrollable containers,
 * seamlessly dissolving scrolling items before they reach viewport boundaries instead of
 * hitting an abrupt, sharp cut-off.
 *
 * @param topFadeHeight Height of the top fade region (default 40.dp). Set to 0.dp to disable top fade.
 * @param bottomFadeHeight Height of the bottom fade region (default 16.dp). Set to 0.dp to disable bottom fade.
 */
fun Modifier.verticalFadingEdge(topFadeHeight: Dp = 40.dp, bottomFadeHeight: Dp = 16.dp): Modifier = this
    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
    .drawWithContent {
        drawContent()

        val topFadePx = topFadeHeight.toPx()
        val bottomFadePx = bottomFadeHeight.toPx()
        val height = size.height

        if (height <= 0f) return@drawWithContent

        val colorStops = mutableListOf<Pair<Float, Color>>()

        if (topFadePx > 0f && topFadePx < height) {
            val topStop = (topFadePx / height).coerceIn(0f, 1f)
            colorStops.add(0f to Color.Transparent)
            colorStops.add(topStop to Color.Black)
        } else {
            colorStops.add(0f to Color.Black)
        }

        if (bottomFadePx > 0f && bottomFadePx < height) {
            val bottomStop = ((height - bottomFadePx) / height).coerceIn(0f, 1f)
            colorStops.add(bottomStop to Color.Black)
            colorStops.add(1f to Color.Transparent)
        } else {
            colorStops.add(1f to Color.Black)
        }

        val brush = Brush.verticalGradient(
            colorStops = colorStops.toTypedArray(),
            startY = 0f,
            endY = height,
        )

        drawRect(
            brush = brush,
            blendMode = BlendMode.DstIn,
        )
    }

/**
 * Applies a 100% native frosted surface styling:
 * 1. Clips to [shape].
 * 2. Draws the background with [opacity] (default 1.0f for 100% opaque).
 * 3. Adds the directional [kyantRim] highlight rim.
 *
 * @param shape Outline shape to clip and outline.
 * @param backgroundColor Base solid color (typically MaterialTheme.colorScheme.surfaceVariant).
 * @param opacity Opacity fraction for the solid base fill (defaults to 1.0f for completely opaque).
 * @param withGlare Whether to include the rim highlight (defaults to true).
 * @param glareIntensity Intensity multiplier for the light rim lobe (defaults to DefaultGlareIntensity = 0.78f).
 */
fun Modifier.frostedSurface(shape: Shape, backgroundColor: Color, opacity: Float = 1.0f, withGlare: Boolean = true, glareIntensity: Float = DefaultGlareIntensity): Modifier {
    var modifier = this
        .clip(shape)
        .background(backgroundColor.copy(alpha = opacity))

    if (withGlare) {
        modifier = modifier.kyantRim(
            shape = shape,
            highlight = { DefaultKyantLight.copy(alpha = glareIntensity) },
        )
    }

    return modifier
}
