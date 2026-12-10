package com.dexstudios.dex.window.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButton
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButtonDefaults
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButtonShadow
import com.dexstudios.dex.core.designsystem.components.buttons.DeXCloseButton
import com.dexstudios.dex.core.designsystem.components.buttons.DeXCloseButtonDefaults
import com.dexstudios.dex.core.designsystem.components.buttons.DeXCloseButtonSize
import com.dexstudios.dex.core.designsystem.components.glass.LiquidToggle
import com.dexstudios.dex.core.designsystem.components.glass.frostedSurface
import com.dexstudios.dex.core.designsystem.components.glass.kyantRim
import com.dexstudios.dex.core.designsystem.components.glass.verticalFadingEdge
import com.dexstudios.dex.core.designsystem.icons.DeXIcons
import com.dexstudios.dex.core.designsystem.theme.applePalette
import com.dexstudios.dex.core.domain.clipboard.ClipboardHistoryItem
import com.dexstudios.dex.core.domain.clipboard.ClipboardItemKind
import com.dexstudios.dex.core.domain.clipboard.SmartChipKind
import com.dexstudios.dex.core.domain.clipboard.SmartContextChip
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.entitlement.GatedFeature
import com.dexstudios.dex.core.network.DeviceConfig
import com.dexstudios.dex.core.network.services.ClipboardHubService
import com.dexstudios.dex.core.network.services.HandoffService
import com.dexstudios.dex.mirror.toImageBitmap
import com.dexstudios.dex.platform.DesktopClipboardBridge
import com.dexstudios.dex.platform.DesktopHandoffLauncher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.painterResource
import org.koin.compose.koinInject

/**
 * Clipboard Hub left-drawer panel inside the DeX floating glass dock (Deliverable 2).
 *
 * Features:
 * - Search bar & kind filter chips (All / Text / Images)
 * - Incognito pause toggle (sync without saving to history/timeline)
 * - Clear by time range dropdown
 * - Reorderable Pinned Clips section above Recent Clips
 * - 1-click Copy / Pin / Unpin / Delete + image thumbnail previews
 * - Smart Context Chips (Open link, Open in Maps, Track package, Email)
 * - Free (10-clip cap) vs Pro (unlimited + pins) notice banner
 */
@Composable
fun ClipboardHubPanel(
    onClose: () -> Unit = {},
    modifier: Modifier = Modifier,
    clipboardHubService: ClipboardHubService = koinInject(),
    featureGate: FeatureGate = koinInject(),
    deviceConfig: DeviceConfig = koinInject(),
    clipboardBridge: DesktopClipboardBridge = koinInject(),
    handoffLauncher: DesktopHandoffLauncher = koinInject(),
    handoffService: HandoffService = koinInject(),
) {
    val scope = rememberCoroutineScope()
    val palette = applePalette()
    val hubController = remember(clipboardHubService, featureGate, clipboardBridge, handoffLauncher, handoffService) {
        ClipboardHubController(
            clipboardHubService = clipboardHubService,
            featureGate = featureGate,
            clipboardBridge = clipboardBridge,
            handoffLauncher = handoffLauncher,
            handoffService = handoffService,
        )
    }

    val allItems by hubController.items.collectAsState()
    val searchQuery by hubController.searchQuery.collectAsState()
    val kindFilter by hubController.kindFilter.collectAsState()
    val incognito by hubController.incognitoMode.collectAsState()
    val entitlement by hubController.entitlement.collectAsState()
    val statusBanner by hubController.statusBanner.collectAsState()
    val syncEnabled by deviceConfig.clipboardSyncEnabledFlow.collectAsState()
    var showClearMenu by remember { mutableStateOf(false) }

    val isPro = remember(entitlement) { featureGate.isAllowed(GatedFeature.CLIPBOARD_HISTORY_UNLIMITED) }
    val (pinnedItems, recentItems) = remember(allItems, searchQuery, kindFilter) {
        hubController.filteredSections(allItems, searchQuery, kindFilter)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(start = 24.dp, top = 22.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Header Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .kyantRim(shape = RoundedCornerShape(18.dp))
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            painter = painterResource(DeXIcons.Clipboard),
                            contentDescription = "Clipboard Hub",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(end = 6.dp).size(18.dp),
                        )
                        Text(
                            text = "Clipboard Hub",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }

                // Incognito Pause Chip
                DeXButton(
                    onClick = { scope.launch { hubController.toggleIncognito() } },
                    style = DeXButtonDefaults.compact.copy(
                        shape = CircleShape,
                        minHeight = 32.dp,
                        horizontalPadding = 12.dp,
                        shadow = DeXButtonShadow.None,
                    ),
                    containerColor = if (incognito) {
                        palette.orange.default.copy(alpha = 0.20f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                ) {
                    Icon(
                        painter = painterResource(if (incognito) DeXIcons.ClipboardOff else DeXIcons.ClipboardCheckmark),
                        contentDescription = "Incognito pause",
                        tint = if (incognito) palette.orange.accessible else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = if (incognito) "Incognito ON" else "Incognito",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (incognito) palette.orange.accessible else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Sync",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LiquidToggle(
                    checked = syncEnabled,
                    onCheckedChange = { deviceConfig.clipboardSyncEnabled = it },
                )

                Box {
                    DeXButton(
                        onClick = { showClearMenu = true },
                        style = DeXButtonDefaults.compact.copy(
                            minHeight = 30.dp,
                            horizontalPadding = 10.dp,
                            shadow = DeXButtonShadow.None,
                        ),
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        Icon(
                            painter = painterResource(DeXIcons.Delete),
                            contentDescription = "Clear history",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "Clear",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }

                    DropdownMenu(
                        expanded = showClearMenu,
                        onDismissRequest = { showClearMenu = false },
                    ) {
                        ClipboardClearRange.entries.forEach { range ->
                            DropdownMenuItem(
                                text = { Text(range.label, fontSize = 12.sp) },
                                onClick = {
                                    showClearMenu = false
                                    scope.launch { hubController.clearByRange(range) }
                                },
                            )
                        }
                    }
                }

                DeXCloseButton(
                    size = DeXCloseButtonSize.Small,
                    colors = DeXCloseButtonDefaults.subtleColors(),
                    contentDescription = "Close Clipboard Hub",
                    onClick = onClose,
                )
            }
        }

        // Search Bar + Filter Chips
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(38.dp)
                    .frostedSurface(
                        shape = CircleShape,
                        backgroundColor = MaterialTheme.colorScheme.surfaceVariant,
                        opacity = 0.95f,
                    )
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        painter = painterResource(DeXIcons.Search),
                        contentDescription = "Search clips",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(15.dp),
                    )
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = hubController::updateSearchQuery,
                        singleLine = true,
                        textStyle = TextStyle(
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier.weight(1f),
                        decorationBox = { inner ->
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = "Search clips, links, apps, or devices...",
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                )
                            }
                            inner()
                        },
                    )
                    if (searchQuery.isNotEmpty()) {
                        DeXCloseButton(
                            size = DeXCloseButtonSize.Micro,
                            colors = DeXCloseButtonDefaults.subtleColors(),
                            contentDescription = "Clear search",
                            onClick = { hubController.updateSearchQuery("") },
                        )
                    }
                }
            }

            ClipboardKindFilter.entries.forEach { filter ->
                val selected = kindFilter == filter
                DeXButton(
                    onClick = { hubController.selectKindFilter(filter) },
                    style = DeXButtonDefaults.chip.copy(
                        border = BorderStroke(
                            1.dp,
                            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        ),
                    ),
                    containerColor = if (selected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                    },
                ) {
                    Text(
                        text = filter.label,
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // Incognito active notice
        AnimatedVisibility(visible = incognito) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.orange.default.copy(alpha = 0.14f))
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    painter = painterResource(DeXIcons.ClipboardOff),
                    contentDescription = "Incognito",
                    tint = palette.orange.accessible,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = "Incognito pause is active — clips still sync between devices without saving to history.",
                    fontSize = 11.sp,
                    color = palette.orange.accessible,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // Free tier cap notice
        if (!isPro) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Free keeps ${hubController.freeClipLimit} recent clips (${recentItems.size}/${hubController.freeClipLimit}). Upgrade to Pro for unlimited history & Pinned Clips.",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // Transient status feedback
        AnimatedVisibility(visible = statusBanner != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = statusBanner.orEmpty(),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                DeXCloseButton(
                    size = DeXCloseButtonSize.Micro,
                    colors = DeXCloseButtonDefaults.subtleColors(),
                    contentDescription = "Dismiss",
                    onClick = hubController::clearStatusBanner,
                )
            }
        }

        // Main Clips List
        if (pinnedItems.isEmpty() && recentItems.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        painter = painterResource(DeXIcons.Clipboard),
                        contentDescription = "No clips",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                        modifier = Modifier.size(44.dp),
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = if (searchQuery.isNotBlank()) "No matching clips" else "Clipboard history is empty",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "Copy text or screenshots on your PC or phone — passwords & 2FA codes stay private",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalFadingEdge(topFadeHeight = 14.dp, bottomFadeHeight = 14.dp),
                contentPadding = PaddingValues(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (pinnedItems.isNotEmpty()) {
                    item(key = "hdr_pinned") {
                        Text(
                            text = "Pinned Clips (${pinnedItems.size})",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 4.dp, top = 2.dp),
                        )
                    }
                    itemsIndexed(pinnedItems, key = { _, item -> "pin_${item.id}" }) { idx, item ->
                        ClipboardHubItemCard(
                            item = item,
                            isPro = isPro,
                            canMoveUp = idx > 0,
                            canMoveDown = idx < pinnedItems.lastIndex,
                            clipboardBridge = clipboardBridge,
                            onCopy = { hubController.copyItem(item) },
                            onTogglePin = { scope.launch { hubController.unpinItem(item.id) } },
                            onMoveUp = { scope.launch { hubController.movePin(item.id, -1) } },
                            onMoveDown = { scope.launch { hubController.movePin(item.id, +1) } },
                            onDelete = { scope.launch { hubController.deleteItem(item.id) } },
                            onSmartChipClick = { chip -> hubController.executeSmartChip(chip) },
                        )
                    }
                }

                if (recentItems.isNotEmpty()) {
                    item(key = "hdr_recent") {
                        Text(
                            text = "Recent Clips (${recentItems.size})",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 4.dp, top = 4.dp),
                        )
                    }
                    itemsIndexed(recentItems, key = { _, item -> "rec_${item.id}" }) { _, item ->
                        ClipboardHubItemCard(
                            item = item,
                            isPro = isPro,
                            canMoveUp = false,
                            canMoveDown = false,
                            clipboardBridge = clipboardBridge,
                            onCopy = { hubController.copyItem(item) },
                            onTogglePin = { scope.launch { hubController.pinItem(item.id) } },
                            onMoveUp = {},
                            onMoveDown = {},
                            onDelete = { scope.launch { hubController.deleteItem(item.id) } },
                            onSmartChipClick = { chip -> hubController.executeSmartChip(chip) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ClipboardHubItemCard(
    item: ClipboardHistoryItem,
    isPro: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    clipboardBridge: DesktopClipboardBridge,
    onCopy: () -> Unit,
    onTogglePin: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
    onSmartChipClick: (SmartContextChip) -> Unit,
) {
    val palette = applePalette()
    val previewBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = item.blobRef, key2 = item.kind) {
        if (item.kind != ClipboardItemKind.IMAGE || item.blobRef.isNullOrBlank()) {
            value = null
        } else {
            value = withContext(Dispatchers.IO) {
                clipboardBridge.loadImageBlobBytes(item.blobRef)?.toImageBitmap()
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .frostedSurface(
                shape = RoundedCornerShape(14.dp),
                backgroundColor = MaterialTheme.colorScheme.surfaceVariant,
                opacity = 0.92f,
            )
            .border(
                width = 1.dp,
                color = if (item.pinned) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                } else {
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                },
                shape = RoundedCornerShape(14.dp),
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (item.kind == ClipboardItemKind.IMAGE) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surface),
                    contentAlignment = Alignment.Center,
                ) {
                    val bmp = previewBitmap
                    if (bmp != null) {
                        Image(
                            bitmap = bmp,
                            contentDescription = "Clipboard Image",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Icon(
                            painter = painterResource(DeXIcons.Photo),
                            contentDescription = "Image clip",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = if (item.kind == ClipboardItemKind.IMAGE) {
                        "Screenshot / Image (${formatFileSize(item.byteSize)})"
                    } else {
                        item.text.orEmpty().trim()
                    },
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val sourceLabel = listOfNotNull(
                        item.sourceDeviceAlias.takeIf { it.isNotBlank() },
                        item.sourceApp?.takeIf { it.isNotBlank() },
                    ).joinToString(" • ").ifBlank { "This PC" }
                    Text(
                        text = sourceLabel,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = formatRelativeTimestamp(item.createdAtMillis),
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (item.pinned) {
                    if (canMoveUp) {
                        DeXButton(
                            onClick = onMoveUp,
                            style = DeXButtonDefaults.compact.copy(
                                minHeight = 26.dp,
                                horizontalPadding = 6.dp,
                                shadow = DeXButtonShadow.None,
                            ),
                            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                        ) {
                            Text("↑", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    if (canMoveDown) {
                        DeXButton(
                            onClick = onMoveDown,
                            style = DeXButtonDefaults.compact.copy(
                                minHeight = 26.dp,
                                horizontalPadding = 6.dp,
                                shadow = DeXButtonShadow.None,
                            ),
                            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                        ) {
                            Text("↓", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }

                DeXButton(
                    onClick = onCopy,
                    style = DeXButtonDefaults.compact.copy(
                        minHeight = 26.dp,
                        horizontalPadding = 8.dp,
                        shadow = DeXButtonShadow.None,
                    ),
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Text(
                        text = "Copy",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }

                DeXButton(
                    onClick = onTogglePin,
                    style = DeXButtonDefaults.compact.copy(
                        minHeight = 26.dp,
                        horizontalPadding = 8.dp,
                        shadow = DeXButtonShadow.None,
                    ),
                    containerColor = if (item.pinned) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                    } else {
                        MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)
                    },
                ) {
                    Icon(
                        painter = painterResource(DeXIcons.Pin),
                        contentDescription = if (item.pinned) "Unpin" else "Pin",
                        tint = if (item.pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(12.dp),
                    )
                    if (!item.pinned && !isPro) {
                        Text(
                            text = "Pro",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.indigo.accessible,
                        )
                    }
                }

                DeXButton(
                    onClick = onDelete,
                    style = DeXButtonDefaults.compact.copy(
                        minHeight = 26.dp,
                        horizontalPadding = 6.dp,
                        shadow = DeXButtonShadow.None,
                    ),
                    containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f),
                ) {
                    Icon(
                        painter = painterResource(DeXIcons.Delete),
                        contentDescription = "Delete clip",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
        }

        // Smart Context Chips Row
        if (item.chips.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                item.chips.forEach { chip ->
                    val chipColor = when (chip.kind) {
                        SmartChipKind.OPEN_URL -> MaterialTheme.colorScheme.primary
                        SmartChipKind.OPEN_MAP -> palette.green.accessible
                        SmartChipKind.TRACK_PACKAGE -> palette.orange.accessible
                        SmartChipKind.SEND_EMAIL -> palette.purple.accessible
                    }
                    DeXButton(
                        onClick = { onSmartChipClick(chip) },
                        style = DeXButtonDefaults.chip.copy(
                            minHeight = 26.dp,
                            horizontalPadding = 10.dp,
                            verticalPadding = 4.dp,
                            border = BorderStroke(1.dp, chipColor.copy(alpha = 0.35f)),
                        ),
                        containerColor = chipColor.copy(alpha = 0.12f),
                    ) {
                        Text(
                            text = chip.label,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = chipColor,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

internal fun formatRelativeTimestamp(epochMs: Long, nowMs: Long = System.currentTimeMillis()): String {
    val diffSec = ((nowMs - epochMs) / 1000L).coerceAtLeast(0L)
    return when {
        diffSec < 60L -> "Just now"
        diffSec < 3600L -> "${diffSec / 60L}m ago"
        diffSec < 86_400L -> "${diffSec / 3600L}h ago"
        else -> "${diffSec / 86_400L}d ago"
    }
}
