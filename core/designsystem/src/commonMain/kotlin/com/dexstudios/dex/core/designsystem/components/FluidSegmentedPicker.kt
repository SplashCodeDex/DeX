package com.dexstudios.dex.core.designsystem.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dexstudios.dex.core.designsystem.components.glass.LiquidPebble
import com.dexstudios.dex.core.designsystem.components.glass.kyantRim
import com.dexstudios.dex.core.designsystem.components.glass.rememberLiquidPebblePhysics
import com.dexstudios.dex.core.designsystem.theme.FluidSegmentedPickerTokens
import com.dexstudios.dex.core.designsystem.theme.PaletteMist
import com.dexstudios.dex.core.designsystem.theme.isDeXDarkTheme

data class SegmentOption<T>(val value: T, val label: String, val icon: Painter? = null)

/**
 * FluidSegmentedPicker: a segmented control for Desktop DeX.
 *
 * The indicator is [LiquidPebble] — the same travelling glass surface the switch thumb uses. A
 * segmented control is simply `optionCount` slots one segment-width apart, so this control has
 * no indicator of its own to keep in sync: the glass, the springs, the swell, the beam and the
 * haptic are all the shared pebble's, and a change to the pebble's character lands here for
 * free.
 *
 * What this file owns is everything the pebble cannot: the board, the ambient light on it, and
 * the labels.
 *
 * Interaction is deliberately not a whole-row target. A segment is a control and is tappable on
 * its own; the pebble is draggable to scrub. The gap between them is inert, so a click beside a
 * label does nothing rather than selecting something the user was not pointing at.
 *
 * @param options the segments, in order.
 * @param selectedOption the currently selected value.
 * @param onOptionSelected invoked when a segment is tapped or a scrub commits.
 * @param enabled whether the control accepts input.
 */
@Composable
fun <T> FluidSegmentedPicker(options: List<SegmentOption<T>>, selectedOption: T, onOptionSelected: (T) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    if (options.isEmpty()) return

    val selectedIndex = options.indexOfFirst { it.value == selectedOption }.coerceAtLeast(0)
    val cornerRadius = 10.dp
    val outerPadding = 3.dp

    val isDark = isDeXDarkTheme()
    val containerBg = if (isDark) {
        FluidSegmentedPickerTokens.Track.Dark
    } else {
        FluidSegmentedPickerTokens.Track.Light
    }
    val containerBorder = if (isDark) {
        FluidSegmentedPickerTokens.TrackBorder.Dark
    } else {
        FluidSegmentedPickerTokens.TrackBorder.Light
    }

    BoxWithConstraints(
        modifier = modifier
            .height(36.dp)
            .clip(RoundedCornerShape(cornerRadius))
            .background(containerBg)
            .border(1.dp, containerBorder, RoundedCornerShape(cornerRadius))
            .kyantRim(shape = RoundedCornerShape(cornerRadius))
            .padding(outerPadding),
    ) {
        val density = LocalDensity.current
        val availableWidth = maxWidth
        val segmentCount = options.size
        val segmentWidth = availableWidth / segmentCount
        val boardHeight = 36.dp - outerPadding * 2
        val pebbleSize = DpSize(segmentWidth, boardHeight)

        val spotlightAlpha = remember { Animatable(0f) }
        val spotlightSpringSpec = remember { spring<Float>(dampingRatio = 0.5f, stiffness = 300f) }
        var isInteracting by remember { mutableStateOf(false) }
        LaunchedEffect(isInteracting) {
            spotlightAlpha.animateTo(if (isInteracting) 1f else 0f, spotlightSpringSpec)
        }

        val physics = rememberLiquidPebblePhysics(
            selectedSlot = selectedIndex,
            onSelect = { slot -> onOptionSelected(options[slot.coerceIn(0, segmentCount - 1)].value) },
            slotCount = segmentCount,
            slotPitch = segmentWidth,
            pebbleSize = pebbleSize,
            interactive = enabled,
            onPressedChanged = { isInteracting = it },
            // Taps belong to the segment labels below; a pebble tap-flip would only ever
            // disagree with them.
            flipOnTap = false,
        )

        // Ambient interactive spotlight on the track board underneath the active indicator.
        // Its centre is read from the same physics the pebble renders from, so the light cannot
        // drift a frame behind the glass it is lighting.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithContent {
                    drawContent()
                    if (spotlightAlpha.value > 0.001f) {
                        val alpha = spotlightAlpha.value
                        val currentOffsetPx = with(density) { (segmentWidth * physics.value).toPx() }
                        val segWidthPx = with(density) { segmentWidth.toPx() }
                        val centerOffset = Offset(currentOffsetPx + segWidthPx / 2f, size.height / 2f)
                        val spotlightRadius = size.height * 1.5f

                        // 1. Soft ambient wash across the track
                        drawRect(
                            color = PaletteMist.copy(alpha = (if (isDark) 0.04f else 0.06f) * alpha),
                            blendMode = BlendMode.Plus,
                        )
                        // 2. Focused radial spotlight centered at the active indicator pill
                        drawCircle(
                            brush = Brush.radialGradient(
                                0.0f to PaletteMist.copy(alpha = (if (isDark) 0.18f else 0.25f) * alpha),
                                0.50f to PaletteMist.copy(alpha = (if (isDark) 0.07f else 0.10f) * alpha),
                                1.0f to Color.Transparent,
                                center = centerOffset,
                                radius = spotlightRadius,
                            ),
                            radius = spotlightRadius,
                            center = centerOffset,
                            blendMode = BlendMode.Plus,
                        )
                        // 3. Specular rim highlight on the track border near the active indicator
                        drawOutline(
                            outline = RoundedCornerShape(cornerRadius).createOutline(size, layoutDirection, this),
                            brush = Brush.radialGradient(
                                0.0f to PaletteMist.copy(alpha = (if (isDark) 0.40f else 0.55f) * alpha),
                                0.50f to PaletteMist.copy(alpha = (if (isDark) 0.12f else 0.18f) * alpha),
                                1.0f to Color.Transparent,
                                center = centerOffset,
                                radius = spotlightRadius * 0.9f,
                            ),
                            style = Stroke(width = 1.dp.toPx()),
                            blendMode = BlendMode.Plus,
                        )
                    }
                },
        )

        LiquidPebble(
            physics = physics,
            size = pebbleSize,
            slotPitch = segmentWidth,
            interactive = enabled,
        )

        // Segment Options Row
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            options.forEachIndexed { index, option ->
                val isSelected = index == selectedIndex
                val textColor by animateColorAsState(
                    targetValue = if (isSelected) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                    },
                    animationSpec = tween(180),
                    label = "segmentedText_$index",
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(enabled = enabled) { onOptionSelected(option.value) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = option.label,
                        color = textColor,
                        fontSize = 12.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
