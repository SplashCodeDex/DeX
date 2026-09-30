package com.dexstudios.dex.core.designsystem.components

import androidx.compose.runtime.Composable

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
actual fun HoverTooltip(tooltip: @Composable () -> Unit, delayMillis: Int, content: @Composable () -> Unit) {
    androidx.compose.foundation.TooltipArea(
        tooltip = tooltip,
        delayMillis = delayMillis,
        content = content,
    )
}
