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

// Rim tokens (Android-derived, matching liquid-glass-2026-08-17T18-35-42.json).
// Dual-lobe lighting: a light specular rim at [DefaultGlareAngle] and a dark
// black kyant highlight on the horizontal axis at [DefaultDarkGlareAngle],
// where the light lobe does not reach. Both are painted by [kyantRim].
val DefaultGlareWidth = 1.dp
const val DefaultGlareAngle = 90f
const val DefaultGlareIntensity = 0.78f

/** Dark arc: horizontal, outside the edge — opposite axis from the light (90°). */
const val DefaultDarkGlareAngle = 180f
const val DefaultDarkGlareIntensity = 0.36f

/**
 * Flat (non-glass) surface fill alpha. Slightly translucent so the kyant `Plus` rim can
 * brighten the page through the fill, without washing out icons/labels on light themes.
 */
const val DefaultFlatFillAlpha = 0.88f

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
 * 3. Adds the dual-lobe [kyantRim] (light 90° + dark 180°).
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
