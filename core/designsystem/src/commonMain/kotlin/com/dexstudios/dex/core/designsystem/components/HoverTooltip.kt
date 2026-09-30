package com.dexstudios.dex.core.designsystem.components

import androidx.compose.runtime.Composable

/**
 * Wraps [content] with a delayed hover tooltip showing [tooltip].
 *
 * `TooltipArea` is a desktop-only foundation API, and asking for one from `commonMain` compiles
 * only on the platform that has it — this expect keeps common code able to name the affordance
 * and lets each platform supply what it actually has.
 *
 * @param tooltip bubble content, drawn above the surface while the pointer rests on it.
 * @param delayMillis how long the pointer must rest before the bubble appears.
 * @param content the surface the tooltip belongs to.
 */
@Composable
expect fun HoverTooltip(tooltip: @Composable () -> Unit, delayMillis: Int, content: @Composable () -> Unit)
