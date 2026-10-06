package com.dexstudios.dex.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastCoerceIn
import androidx.compose.ui.util.lerp
import com.dexstudios.dex.core.designsystem.components.LocalLiquidTabsScale
import com.dexstudios.dex.core.designsystem.components.glass.LiquidPebble
import com.dexstudios.dex.core.designsystem.components.glass.rememberLiquidPebblePhysics
import com.dexstudios.dex.core.designsystem.components.spotlight.rememberInteractiveHighlight
import com.dexstudios.dex.core.designsystem.theme.DeXTheme
import com.dexstudios.dex.core.designsystem.theme.LiquidTabsTokens
import com.dexstudios.dex.core.designsystem.theme.isDeXDarkTheme
import com.dexstudios.dex.ui.icons.MaterialSymbols
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.emptyBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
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
 *     while the highlighter is being touched;
 *  2. the **sampled tabs** — the same content drawn a second time at `alpha(0f)` and cleared of
 *     semantics, accent-tinted and recorded into a layer backdrop. It is never seen; its only
 *     job is to exist as something for the highlighter to refract;
 *  3. the **highlighter** — [LiquidPebble], the switch thumb's own travelling glass surface at
 *     bar size, so the anticipated swell, its depth, inner shadow and beam are the toggle's by
 *     construction rather than by copy.
 *
 * The highlighter is dragged directly, from the pill itself. A press moves it from the very first
 * pixel of travel: the drag is deliberately ungated, because the dead zone of a slop threshold
 * is felt as the bar refusing to move, and across several slots that dead distance is multiplied
 * by the length of the axis.
 *
 * Dragging past either end pulls the whole stack with it, resisted through an eased 4dp band,
 * and it springs home on release. The highlighter's travel is a slot index, so a commit rounds to
 * the nearest slot rather than clamping to the ends.
 *
 * Every animated value is read in the draw pass — the optics lambdas, the layer blocks and the
 * composition local's provider — never while this bar composes, so a press or a scrub repaints
 * the surfaces without recomposing them.
 */
@Composable
fun LiquidGlassSegmentedControl(items: List<SegmentedControlItem>, backdrop: Backdrop?, modifier: Modifier = Modifier, onTabSelected: (Int) -> Unit = {}, height: Dp = LiquidTabsTokens.BoardHeight) {
    if (items.isEmpty()) return

    val isDark = isDeXDarkTheme()
    val containerColor = if (isDark) LiquidTabsTokens.Container.Dark else LiquidTabsTokens.Container.Light
    val accentColor = if (isDark) LiquidTabsTokens.Accent.Dark else LiquidTabsTokens.Accent.Light
    val contentColor = if (isDark) LiquidTabsTokens.Content.Dark else LiquidTabsTokens.Content.Light

    val tabsBackdrop = rememberLayerBackdrop()
    val capsule = remember { RoundedCornerShape(50) }

    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.CenterStart,
    ) {
        val density = LocalDensity.current
        val slotWidth = (maxWidth - LiquidTabsTokens.HorizontalPadding * 2) / items.size
        val slotWidthPx = with(density) { slotWidth.toPx() }
        val indicatorHeight = height - LiquidTabsTokens.HorizontalPadding * 2

        // Elastic overdrag: raw drag travel past the ends, resisted into a 4dp eased band that
        // the board, the sampled tabs and the highlighter all inherit so they never separate.
        val offsetAnimation = remember { Animatable(0f) }
        val panelOffset by remember(density) {
            derivedStateOf {
                val fraction = (offsetAnimation.value / constraints.maxWidth).fastCoerceIn(-1f, 1f)
                with(density) { LiquidTabsTokens.Overdrag.toPx() * fraction.sign * EaseOut.transform(abs(fraction)) }
            }
        }

        val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
        val animationScope = rememberCoroutineScope()
        val selectedTabIndex = items.indexOfFirst { it.isSelected }.coerceAtLeast(0)

        val physics = rememberLiquidPebblePhysics(
            selectedSlot = selectedTabIndex,
            onSelect = { slot ->
                // The band springs home on the same release that lands the highlighter — one
                // release, one settle. Reported outward only on a real change, so a release
                // back where the bar started stays silent.
                animationScope.launch {
                    offsetAnimation.animateTo(0f, LiquidTabsTokens.OverdragReturnSpec)
                }
                if (slot != selectedTabIndex) onTabSelected(slot)
            },
            slotCount = items.size,
            slotPitch = slotWidth,
            pebbleSize = DpSize(slotWidth, indicatorHeight),
            dragConfig = LiquidTabsTokens.dragConfig,
            // A tap on this bar belongs to its slots, not to a switch's two-slot flip.
            flipOnTap = false,
            // The band accumulates *raw* travel, independently of the clamped slot value, so
            // pulling past the last tab still resists and springs back rather than stopping
            // dead at the end.
            onDrag = { dragAmount ->
                animationScope.launch { offsetAnimation.snapTo(offsetAnimation.value + dragAmount.x) }
            },
        )

        // A single position lambda, remembered: `rememberInteractiveHighlight` keys on its
        // identity, so rebuilding it every recomposition would reset the pool mid-drag. It reads
        // the physics value at draw time, like every other animated read in this bar.
        val highlightPosition = remember(slotWidthPx, isLtr, physics) {
            { size: IntSize ->
                Offset(
                    if (isLtr) {
                        (physics.value + 0.5f) * slotWidthPx + panelOffset
                    } else {
                        size.width - (physics.value + 0.5f) * slotWidthPx + panelOffset
                    },
                    size.height / 2f,
                )
            }
        }
        val interactiveHighlight = rememberInteractiveHighlight(
            position = highlightPosition,
            config = LiquidTabsTokens.interactiveHighlight,
        )

        // 1. BOARD
        Row(
            Modifier
                .graphicsLayer { translationX = panelOffset }
                .drawBackdrop(
                    backdrop = backdrop ?: emptyBackdrop(),
                    shape = { capsule },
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
        ) {
            items.forEach { SegmentedTabItem(item = it, contentColor = contentColor) }
        }

        // 2. SAMPLED TABS — invisible, accent-tinted, recorded so the highlighter has something
        // to refract. The scale provider is a *function*, invoked inside each tab's graphicsLayer,
        // so the press spring repaints the tabs instead of recomposing them.
        CompositionLocalProvider(
            LocalLiquidTabsScale provides { lerp(1f, 1.2f, physics.opticalPressProgress) },
        ) {
            Row(
                Modifier
                    .clearAndSetSemantics {}
                    .alpha(0f)
                    .layerBackdrop(tabsBackdrop)
                    .graphicsLayer { translationX = panelOffset }
                    .drawBackdrop(
                        backdrop = backdrop ?: emptyBackdrop(),
                        shape = { capsule },
                        effects = {
                            val p = physics.opticalPressProgress
                            vibrancy()
                            blur(LiquidTabsTokens.BoardBlur.toPx())
                            lens(LiquidTabsTokens.BoardLens.toPx() * p, LiquidTabsTokens.BoardLens.toPx() * p)
                        },
                        highlight = { Highlight.Default.copy(alpha = physics.opticalPressProgress) },
                        onDrawSurface = { drawRect(containerColor) },
                    )
                    .then(interactiveHighlight.modifier)
                    .height(indicatorHeight)
                    .fillMaxWidth()
                    .padding(horizontal = LiquidTabsTokens.HorizontalPadding)
                    .graphicsLayer(colorFilter = ColorFilter.tint(accentColor)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items.forEach { SegmentedTabItem(item = it, contentColor = contentColor, interactive = false) }
            }
        }

        // 3. HIGHLIGHTER — the shared travelling glass surface, at bar size.
        LiquidPebble(
            physics = physics,
            modifier = Modifier.then(interactiveHighlight.gestureModifier),
            size = DpSize(slotWidth, indicatorHeight),
            startOffset = LiquidTabsTokens.HorizontalPadding,
            slotPitch = slotWidth,
            backdrop = backdrop,
            refractedBackdrop = tabsBackdrop,
        )
    }
}

/**
 * One tab. Rendered twice by the bar — once visible on the board, once invisible (accent-tinted)
 * as the highlighter's refraction source — so it must be pure content with no gesture of its own
 * when the invisible copy is drawn. Selection is the highlighter's position: the resting colours
 * are neutral in both states, exactly as the reference bar's.
 */
@Composable
private fun RowScope.SegmentedTabItem(item: SegmentedControlItem, contentColor: Color, interactive: Boolean = true) {
    val tabScale = LocalLiquidTabsScale.current
    val haptic = LocalHapticFeedback.current

    Column(
        modifier = Modifier
            .weight(1f)
            .clip(CircleShape)
            .graphicsLayer {
                // Invoked here, at draw time — the press spring repaints this layer without
                // recomposing the tab.
                val scale = tabScale()
                scaleX = scale
                scaleY = scale
            }
            .then(
                if (interactive) {
                    Modifier.clickable(
                        interactionSource = null,
                        indication = null,
                        role = Role.Tab,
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
                tint = contentColor,
                modifier = Modifier.size(21.dp),
            )
            Spacer(modifier = Modifier.height(2.dp))
        }
        Text(
            text = item.title,
            color = contentColor,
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
