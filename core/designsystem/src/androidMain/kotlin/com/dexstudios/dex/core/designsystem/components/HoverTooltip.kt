package com.dexstudios.dex.core.designsystem.components

import androidx.compose.runtime.Composable

/**
 * Touch has no hover, so the bubble would never surface: the surface alone is the whole
 * affordance, and the tooltip slots are accepted only so common code can name them.
 */
@Composable
@Suppress("UNUSED_PARAMETER")
actual fun HoverTooltip(tooltip: @Composable () -> Unit, delayMillis: Int, content: @Composable () -> Unit) {
    content()
}
