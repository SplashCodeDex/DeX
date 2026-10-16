package com.dexstudios.dex.core.designsystem.components.overlay

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.dexstudios.dex.core.designsystem.components.bubbleFluidity
import com.dexstudios.dex.core.designsystem.components.buttons.DeXCloseButton
import com.dexstudios.dex.core.designsystem.components.buttons.DeXCloseButtonDefaults
import com.dexstudios.dex.core.designsystem.components.buttons.DeXCloseButtonSize
import com.dexstudios.dex.core.designsystem.components.glass.DefaultKyantDark
import com.dexstudios.dex.core.designsystem.components.glass.DefaultKyantLight
import com.dexstudios.dex.core.designsystem.components.glass.kyantRim
import com.dexstudios.dex.core.designsystem.components.island.DynamicFluidityConfig
import com.dexstudios.dex.core.designsystem.theme.OverlayPhysics
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Foundational surface atom for all DeX Overlay and Notification cards.
 *
 * Implements:
 * - 48dp Rounded Corner Shape (pillow-soft Apple silhouette)
 * - 96% opacity themed solid surface with 1dp outlineVariant border
 * - Directional [kyantRim] lighting rim (no liquid glass, no blur sampling, no glow)
 * - [bubbleFluidity] interactive press squish and bounce
 * - Elastic pull-to-dismiss gesture with 0.5x resistance and spring snap-back / fling
 * - Hover detection for auto-dismiss timer pause and hover close (X) button reveal
 * - Dynamic animated width and height morphing
 */
@Composable
fun FluidOverlaySurface(
    modifier: Modifier = Modifier,
    targetWidth: Dp? = null,
    targetHeight: Dp? = null,
    targetCornerRadius: Dp? = null,
    shape: Shape = RoundedCornerShape(OverlayPhysics.CORNER_RADIUS),
    surfaceColor: Color = MaterialTheme.colorScheme.surface.copy(alpha = OverlayPhysics.SURFACE_ALPHA),
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant,
    enableGlare: Boolean = true,
    enableBubblePress: Boolean = true,
    enableSwipeToDismiss: Boolean = true,
    showHoverCloseButton: Boolean = true,
    onDismiss: (() -> Unit)? = null,
    onHoverChanged: ((Boolean) -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val coroutineScope = rememberCoroutineScope()
    var isHovered by remember { mutableStateOf(false) }

    // Dynamic morphing width & height
    val animatedWidth by animateDpAsState(
        targetValue = targetWidth ?: Dp.Unspecified,
        animationSpec = OverlayPhysics.SizeMorphDpSpring,
        label = "surfaceWidth",
    )

    val animatedHeight by animateDpAsState(
        targetValue = targetHeight ?: Dp.Unspecified,
        animationSpec = OverlayPhysics.SizeMorphDpSpring,
        label = "surfaceHeight",
    )

    val animatedCornerRadius by animateDpAsState(
        targetValue = targetCornerRadius ?: OverlayPhysics.CORNER_RADIUS,
        animationSpec = OverlayPhysics.SizeMorphDpSpring,
        label = "surfaceCornerRadius",
    )
    val effectiveShape = if (targetCornerRadius != null) RoundedCornerShape(animatedCornerRadius) else shape

    val animatedSurfaceColor by animateColorAsState(
        targetValue = surfaceColor,
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "surfaceColorMorph",
    )

    val animatedBorderColor by animateColorAsState(
        targetValue = borderColor,
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "borderColorMorph",
    )

    // Dynamic Spring Entrance with authentic Apple overshoot & smooth alpha fade
    val entryProgress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        entryProgress.animateTo(
            targetValue = 1f,
            animationSpec = spring(
                dampingRatio = 0.58f,
                stiffness = 320f,
            ),
        )
    }

    // Gesture translation along X axis with elastic spring snap
    val dragOffsetX = remember { Animatable(0f) }
    var isDismissingByGesture by remember { mutableStateOf(false) }

    val closeButtonAlpha by animateFloatAsState(
        targetValue = if (isHovered && showHoverCloseButton && onDismiss != null) 1f else 0f,
        animationSpec = OverlayPhysics.EnterFloatSpring,
        label = "closeButtonAlpha",
    )

    // Base sizing modifier
    val sizeModifier = Modifier
        .then(if (targetWidth != null) Modifier.width(animatedWidth) else Modifier)
        .then(if (targetHeight != null) Modifier.height(animatedHeight) else Modifier)

    Box(
        modifier = modifier
            .then(
                if (enableBubblePress) {
                    Modifier.bubbleFluidity(targetScale = 0.97f, pullFactor = DynamicFluidityConfig.PULL_FACTOR)
                } else {
                    Modifier
                },
            )
            .then(sizeModifier)
            .offset {
                val currentP = entryProgress.value
                val entranceOffsetY = (1f - currentP) * 16.dp.toPx()
                IntOffset(dragOffsetX.value.roundToInt(), entranceOffsetY.roundToInt())
            }
            .graphicsLayer {
                val currentP = entryProgress.value
                val entranceScale = if (currentP <= 1f) {
                    lerp(0.88f, 1.0f, currentP)
                } else {
                    1.0f + (currentP - 1f) * 0.35f
                }
                val entranceAlpha = currentP.coerceIn(0f, 1f)

                // Card fades completely to 0.0f by 140dp of drag travel
                val fadeDistancePx = 140f * density
                val dragFraction = (abs(dragOffsetX.value) / fadeDistancePx).coerceIn(0f, 1f)
                val dragScale = 1f - (dragFraction * 0.08f)
                val dragAlpha = (1f - dragFraction).coerceIn(0f, 1f)

                alpha = (entranceAlpha * dragAlpha).coerceIn(0f, 1f)
                scaleX = entranceScale * dragScale
                scaleY = entranceScale * dragScale
            }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        when (event.type) {
                            PointerEventType.Enter -> {
                                isHovered = true
                                onHoverChanged?.invoke(true)
                            }

                            PointerEventType.Exit -> {
                                isHovered = false
                                onHoverChanged?.invoke(false)
                            }
                        }
                    }
                }
            }
            .then(
                if (enableSwipeToDismiss && onDismiss != null) {
                    Modifier.pointerInput(Unit) {
                        detectDragGestures(
                            onDragEnd = {
                                val currentOffset = dragOffsetX.value
                                val thresholdPx = OverlayPhysics.DRAG_DISMISS_THRESHOLD_DP.toPx()
                                if (abs(currentOffset) >= thresholdPx) {
                                    isDismissingByGesture = true
                                    coroutineScope.launch {
                                        val flingTarget = if (currentOffset > 0) 180f * density else -180f * density
                                        dragOffsetX.animateTo(
                                            targetValue = flingTarget,
                                            animationSpec = OverlayPhysics.ExitTween,
                                        )
                                        onDismiss()
                                    }
                                } else {
                                    // Elastic snap-back to origin
                                    coroutineScope.launch {
                                        dragOffsetX.animateTo(
                                            targetValue = 0f,
                                            animationSpec = OverlayPhysics.DragSnapBackFloatSpring,
                                        )
                                    }
                                }
                            },
                            onDragCancel = {
                                coroutineScope.launch {
                                    dragOffsetX.animateTo(0f, OverlayPhysics.DragSnapBackFloatSpring)
                                }
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                coroutineScope.launch {
                                    val current = dragOffsetX.value
                                    // Apply elastic tension multiplier
                                    val resistedDelta = dragAmount.x * OverlayPhysics.DRAG_RESISTANCE_MULTIPLIER
                                    dragOffsetX.snapTo(current + resistedDelta)
                                }
                            },
                        )
                    }
                } else {
                    Modifier
                },
            )
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            )
            .clip(effectiveShape)
            .background(color = animatedSurfaceColor, shape = effectiveShape)
            .border(width = OverlayPhysics.BORDER_WIDTH, color = animatedBorderColor, shape = effectiveShape)
            .then(
                if (enableGlare) {
                    Modifier.kyantRim(
                        shape = effectiveShape,
                        highlight = { DefaultKyantLight.copy(width = OverlayPhysics.BORDER_WIDTH) },
                        darkHighlight = { DefaultKyantDark.copy(width = OverlayPhysics.BORDER_WIDTH) },
                    )
                } else {
                    Modifier
                },
            ),
    ) {
        content()

        // Hover Close (X) Pill Button
        if (showHoverCloseButton && onDismiss != null) {
            val isPill = targetHeight != null && targetHeight <= 56.dp
            DeXCloseButton(
                size = DeXCloseButtonSize.Small,
                colors = DeXCloseButtonDefaults.subtleColors(),
                contentDescription = "Dismiss",
                onClick = onDismiss,
                modifier = Modifier
                    .align(if (isPill) Alignment.CenterEnd else Alignment.TopEnd)
                    .padding(
                        top = if (isPill) 0.dp else 18.dp,
                        end = if (isPill) 12.dp else 18.dp,
                    )
                    .alpha(closeButtonAlpha),
            )
        }
    }
}
