package com.dexstudios.dex.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastCoerceIn
import androidx.compose.ui.util.fastRoundToInt
import androidx.compose.ui.util.lerp
import com.dexstudios.dex.core.designsystem.components.DampedDragConfig
import com.dexstudios.dex.core.designsystem.components.LocalLiquidTabsScale
import com.dexstudios.dex.core.designsystem.components.rememberDampedDragPhysics
import com.dexstudios.dex.core.designsystem.components.spotlight.SpotlightConfig
import com.dexstudios.dex.core.designsystem.components.spotlight.rememberInteractiveHighlight
import com.dexstudios.dex.core.designsystem.theme.DeXTheme
import com.dexstudios.dex.core.designsystem.theme.LiquidTabsTokens
import com.dexstudios.dex.core.designsystem.theme.isDeXDarkTheme
import com.dexstudios.dex.ui.icons.MaterialSymbols
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.emptyBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

data class SegmentedControlItem(val title: String, val icon: ImageVector? = null, val isSelected: Boolean, val onClick: () -> Unit)

/**
 * LiquidGlassSegmentedControl: the bottom tab bar.
 *
 * Three stacked surfaces, in draw order:
 *
 *  1. the **board** — a capsule of vibrancy, 8dp blur and a 24dp lens, which swells slightly
 *     while the indicator is being touched;
 *  2. the **sampled tabs** — the same content drawn a second time at `alpha(0f)` and cleared of
 *     semantics, recorded into a layer backdrop. It is never seen; its only job is to exist as
 *     something for the indicator to refract;
 *  3. the **indicator** — the travelling pill, which samples the board and the sampled tabs
 *     together and bends them through a press-driven lens.
 *
 * The indicator is dragged directly, from the pill itself. A press moves it from the very first
 * pixel of travel: the drag is deliberately ungated, because the dead zone of a slop threshold
 * is felt as the bar refusing to move, and across five slots that dead distance is multiplied by
 * the length of the axis.
 *
 * Dragging past either end pulls the whole stack with it, resisted through an eased 4dp band,
 * and it springs home on release. The indicator's travel is a slot index, so a commit rounds to
 * the nearest slot rather than clamping to the ends.
 */
@Composable
fun LiquidGlassSegmentedControl(items: List<SegmentedControlItem>, backdrop: Backdrop?, modifier: Modifier = Modifier, onTabSelected: (Int) -> Unit = {}, height: Dp = LiquidTabsTokens.BoardHeight) {
    if (items.isEmpty()) return

    val isDark = isDeXDarkTheme()
    val containerColor = if (isDark) LiquidTabsTokens.Container.Dark else LiquidTabsTokens.Container.Light
    val dragConfig = LiquidTabsTokens.dragConfig

    val tabsBackdrop = rememberLayerBackdrop()

    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.CenterStart,
    ) {
        val density = LocalDensity.current
        val tabWidth = with(density) {
            (maxWidth - LiquidTabsTokens.HorizontalPadding * 2).toPx() / items.size
        }

        // Elastic overdrag: raw drag travel past the ends, resisted into a 4dp eased band that
        // the board, the sampled tabs and the indicator all inherit so they never separate.
        val offsetAnimation = remember { Animatable(0f) }
        val panelOffset by remember(density) {
            derivedStateOf {
                val fraction = (offsetAnimation.value / constraints.maxWidth).fastCoerceIn(-1f, 1f)
                with(density) { LiquidTabsTokens.Overdrag.toPx() * fraction.sign * EaseOut.transform(abs(fraction)) }
            }
        }

        val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
        val animationScope = rememberCoroutineScope()
        val lastSlot = (items.size - 1).toFloat()
        val selectedTabIndex = items.indexOfFirst { it.isSelected }.coerceAtLeast(0)

        var currentIndex by remember(selectedTabIndex) { mutableIntStateOf(selectedTabIndex) }

        val physics = rememberDampedDragPhysics(
            initialValue = selectedTabIndex.toFloat(),
            valueRange = 0f..lastSlot,
            config = dragConfig,
            // The elastic band accumulates *raw* travel, independently of the clamped slot
            // value, so pulling past the last tab still resists and springs back rather than
            // simply stopping dead at the end. Same shape as the reference: the decision
            // callbacks stay pure and return the next target, and the side effect rides along.
            onDragStopped = { _, draggedTarget ->
                val targetIndex = draggedTarget.fastRoundToInt().fastCoerceIn(0, items.size - 1)
                currentIndex = targetIndex
                animationScope.launch {
                    offsetAnimation.animateTo(0f, LiquidTabsTokens.OverdragReturnSpec)
                }
                targetIndex.toFloat()
            },
            onDragTarget = { currentTarget, dragAmount ->
                animationScope.launch { offsetAnimation.snapTo(offsetAnimation.value + dragAmount.x) }
                val delta = dragAmount.x / tabWidth * if (isLtr) 1f else -1f
                (currentTarget + delta).fastCoerceIn(0f, lastSlot)
            },
        )

        LaunchedEffect(selectedTabIndex) {
            snapshotFlow { selectedTabIndex }.collectLatest { index -> currentIndex = index }
        }
        LaunchedEffect(physics) {
            snapshotFlow { currentIndex }.drop(1).collectLatest { index ->
                physics.settleTo(index.toFloat())
                onTabSelected(index)
            }
        }

        val interactiveHighlight = rememberInteractiveHighlight(
            position = { size ->
                Offset(
                    if (isLtr) {
                        (physics.value + 0.5f) * tabWidth + panelOffset
                    } else {
                        size.width - (physics.value + 0.5f) * tabWidth + panelOffset
                    },
                    size.height / 2f,
                )
            },
            config = LiquidTabsTokens.interactiveHighlight,
        )

        val progress = physics.opticalPressProgress
        val capsule = { Capsule }

        // 1. BOARD
        Row(
            Modifier
                .graphicsLayer { translationX = panelOffset }
                .drawBackdrop(
                    backdrop = backdrop ?: emptyBackdrop(),
                    shape = capsule,
                    effects = {
                        vibrancy()
                        blur(LiquidTabsTokens.BoardBlur.toPx())
                        lens(LiquidTabsTokens.BoardLens.toPx(), LiquidTabsTokens.BoardLens.toPx())
                    },
                    layerBlock = {
                        val scale = lerp(1f, 1f + LiquidTabsTokens.BoardSwell.toPx() / size.width, physics.pressProgress.coerceIn(0f, 1f))
                        scaleX = scale
                        scaleY = scale
                    },
                    onDrawSurface = { drawRect(containerColor) },
                )
                .then(interactiveHighlight.modifier)
                .height(height)
                .fillMaxWidth()
                .padding(LiquidTabsTokens.HorizontalPadding),
            verticalAlignment = Alignment.CenterVertically,
            content = { items.forEach { SegmentedTabItem(item = it) } },
        )

        // 2. SAMPLED TABS — invisible, recorded so the indicator has something to refract.
        CompositionLocalProvider(
            LocalLiquidTabsScale provides lerp(1f, 1.2f, physics.opticalPressProgress),
        ) {
            Row(
                Modifier
                    .clearAndSetSemantics {}
                    .alpha(0f)
                    .layerBackdrop(tabsBackdrop)
                    .graphicsLayer { translationX = panelOffset }
                    .drawBackdrop(
                        backdrop = backdrop ?: emptyBackdrop(),
                        shape = capsule,
                        effects = {
                            val p = physics.opticalPressProgress
                            vibrancy()
                            blur(LiquidTabsTokens.BoardBlur.toPx())
                            lens(LiquidTabsTokens.BoardLens.toPx() * p, LiquidTabsTokens.BoardLens.toPx() * p)
                        },
                        highlight = { Highlight.Default.copy(alpha = progress) },
                        onDrawSurface = { drawRect(containerColor) },
                    )
                    .then(interactiveHighlight.modifier)
                    .height(height - LiquidTabsTokens.HorizontalPadding * 2)
                    .fillMaxWidth()
                    .padding(horizontal = LiquidTabsTokens.HorizontalPadding),
                verticalAlignment = Alignment.CenterVertically,
                content = { items.forEach { SegmentedTabItem(item = it, interactive = false) } },
            )
        }

        // 3. INDICATOR
        Box(
            Modifier
                .padding(horizontal = LiquidTabsTokens.HorizontalPadding)
                .graphicsLayer {
                    translationX =
                        if (isLtr) {
                            physics.value * tabWidth + panelOffset
                        } else {
                            size.width - (physics.value + 1f) * tabWidth + panelOffset
                        }
                }
                .then(interactiveHighlight.gestureModifier)
                .then(physics.modifier)
                .drawBackdrop(
                    backdrop = rememberCombinedBackdrop(backdrop ?: emptyBackdrop(), tabsBackdrop),
                    shape = capsule,
                    effects = {
                        lens(
                            refractionHeight = LiquidTabsTokens.IndicatorLensHeight.toPx() * progress,
                            refractionAmount = LiquidTabsTokens.IndicatorLensAmount.toPx() * progress,
                            chromaticAberration = true,
                        )
                    },
                    highlight = { Highlight.Default.copy(alpha = progress) },
                    shadow = { Shadow(alpha = progress) },
                    innerShadow = {
                        InnerShadow(
                            radius = LiquidTabsTokens.IndicatorInnerShadowRadius * progress,
                            alpha = progress,
                        )
                    },
                    layerBlock = {
                        val v = physics.velocity / LiquidTabsTokens.VelocityNormalizer
                        scaleX = physics.scaleX / (1f - (v * LiquidTabsTokens.VelocityStretchX).coerceIn(-LiquidTabsTokens.VelocityMax, LiquidTabsTokens.VelocityMax))
                        scaleY = physics.scaleY * (1f - (v * LiquidTabsTokens.VelocitySquashY).coerceIn(-LiquidTabsTokens.VelocityMax, LiquidTabsTokens.VelocityMax))
                    },
                    onDrawSurface = {
                        drawRect(
                            if (isDark) Color.White.copy(LiquidTabsTokens.IndicatorRestTint) else Color.Black.copy(LiquidTabsTokens.IndicatorRestTint),
                            alpha = 1f - progress,
                        )
                        drawRect(Color.Black.copy(alpha = LiquidTabsTokens.IndicatorActiveTint * progress))
                    },
                )
                .height(height - LiquidTabsTokens.HorizontalPadding * 2)
                .fillMaxWidth(1f / items.size),
        )
    }
}

/** A true stadium: half the shorter side as the corner radius, at any size. */
private val Capsule = RoundedCornerShape(50)

/**
 * One tab. Rendered twice by the bar — once visible on the board, once invisible as the
 * indicator's refraction source — so it must be pure content with no gesture of its own when
 * the invisible copy is drawn.
 */
@Composable
private fun RowScope.SegmentedTabItem(item: SegmentedControlItem, interactive: Boolean = true) {
    val isDark = isDeXDarkTheme()
    val tabScale = LocalLiquidTabsScale.current
    val haptic = LocalHapticFeedback.current

    val iconColor by animateColorAsState(
        targetValue = when {
            item.isSelected && !isDark -> MaterialTheme.colorScheme.primary
            item.isSelected -> Color.White
            isDark -> Color.White.copy(alpha = 0.65f)
            else -> Color.Black.copy(alpha = 0.90f)
        },
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "segIconColor",
    )
    val labelColor by animateColorAsState(
        targetValue = when {
            item.isSelected && !isDark -> MaterialTheme.colorScheme.primary
            item.isSelected -> Color.White
            isDark -> Color.White.copy(alpha = 0.65f)
            else -> Color.Black.copy(alpha = 0.90f)
        },
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "segLabelColor",
    )

    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (isPressed) 0.90f else 1f,
        animationSpec = LiquidTabsTokens.TabPressSpec,
        label = "segPressScale",
    )

    Column(
        modifier = Modifier
            .weight(1f)
            .clip(CircleShape)
            .graphicsLayer {
                scaleX = pressScale * tabScale
                scaleY = pressScale * tabScale
            }
            .then(
                if (interactive) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = null,
                    ) {
                        if (!item.isSelected) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        item.onClick()
                    }
                } else {
                    Modifier
                },
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (item.icon != null) {
            Icon(
                imageVector = item.icon,
                contentDescription = null,
                tint = iconColor,
                modifier = Modifier.size(21.dp),
            )
            Spacer(modifier = Modifier.height(2.dp))
        }
        Text(
            text = item.title,
            color = labelColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
fun LiquidGlassSegmentedControlPreview() {
    var selected by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val items = listOf(
        SegmentedControlItem("Photos", MaterialSymbols.Photo, selected == 0) { selected = 0 },
        SegmentedControlItem("Audio", MaterialSymbols.MusicNote, selected == 1) { selected = 1 },
        SegmentedControlItem("Files", MaterialSymbols.Folder, selected == 2) { selected = 2 },
        SegmentedControlItem("History", MaterialSymbols.History, selected == 3) { selected = 3 },
    )
    DeXTheme {
        Box(
            modifier = Modifier.fillMaxWidth().padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            LiquidGlassSegmentedControl(items = items, backdrop = null, onTabSelected = { selected = it })
        }
    }
}
