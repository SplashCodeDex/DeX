package com.dexstudios.dex.window.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.draganddrop.dragAndDropSource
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropTransferAction
import androidx.compose.ui.draganddrop.DragAndDropTransferData
import androidx.compose.ui.draganddrop.DragAndDropTransferable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButton
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButtonDefaults
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButtonShadow
import com.dexstudios.dex.core.designsystem.components.glass.frostedSurface
import com.dexstudios.dex.core.designsystem.components.glass.verticalFadingEdge
import com.dexstudios.dex.core.designsystem.icons.DeXIcons
import com.dexstudios.dex.core.designsystem.theme.applePalette
import com.dexstudios.dex.core.domain.timeline.TimelineDirection
import com.dexstudios.dex.core.domain.timeline.TimelineEntry
import com.dexstudios.dex.core.domain.timeline.TimelineEntryType
import com.dexstudios.dex.core.network.storage.TimelineRepository
import com.dexstudios.dex.platform.DesktopClipboardBridge
import com.dexstudios.dex.platform.DesktopHandoffLauncher
import org.jetbrains.compose.resources.painterResource
import java.io.File

/**
 * Day-grouped Unified Searchable Timeline view embedded inside the History canvas.
 * Supports category chips (`All` / `Files` / `Clips` / `Links`), device filter, live search,
 * 1-click Copy/Open/Reveal actions, and native OS drag-out ([FileListTransferable]) for files.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
fun UnifiedTimelineView(
    searchQuery: String,
    timelineRepository: TimelineRepository,
    clipboardBridge: DesktopClipboardBridge,
    handoffLauncher: DesktopHandoffLauncher,
    modifier: Modifier = Modifier,
) {
    val controller = remember(timelineRepository, clipboardBridge, handoffLauncher) {
        UnifiedTimelineController(
            timelineRepository = timelineRepository,
            clipboardBridge = clipboardBridge,
            handoffLauncher = handoffLauncher,
        )
    }

    LaunchedEffect(searchQuery) {
        controller.updateQuery(searchQuery)
    }

    val selectedCategory by controller.selectedCategory.collectAsState()
    val selectedDeviceFp by controller.selectedDeviceFingerprint.collectAsState()
    val groups by controller.timelineGroups.collectAsState(initial = emptyList())
    val allDevices = remember(groups) { controller.availableDevices(groups) }
    var deviceMenuExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Category chips + Device filter bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            TimelineCategoryChip.entries.forEach { chip ->
                val selected = selectedCategory == chip
                DeXButton(
                    onClick = { controller.selectCategory(chip) },
                    style = DeXButtonDefaults.chip.copy(
                        border = BorderStroke(
                            1.dp,
                            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        ),
                    ),
                    containerColor = if (selected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                    },
                ) {
                    Text(
                        text = chip.label,
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Box {
                val activeDeviceLabel = allDevices.firstOrNull { it.first == selectedDeviceFp }?.second ?: "All Devices"
                DeXButton(
                    onClick = { deviceMenuExpanded = true },
                    style = DeXButtonDefaults.chip.copy(
                        border = BorderStroke(
                            1.dp,
                            if (selectedDeviceFp != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        ),
                    ),
                    containerColor = if (selectedDeviceFp != null) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                    },
                ) {
                    Text(
                        text = activeDeviceLabel,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (selectedDeviceFp != null) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                DropdownMenu(
                    expanded = deviceMenuExpanded,
                    onDismissRequest = { deviceMenuExpanded = false },
                ) {
                    DropdownMenuItem(
                        text = { Text("All Devices", fontSize = 12.sp) },
                        onClick = {
                            controller.selectDevice(null)
                            deviceMenuExpanded = false
                        },
                    )
                    allDevices.forEach { (fp, alias) ->
                        DropdownMenuItem(
                            text = { Text(alias, fontSize = 12.sp) },
                            onClick = {
                                controller.selectDevice(fp)
                                deviceMenuExpanded = false
                            },
                        )
                    }
                }
            }
        }

        if (groups.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        painter = painterResource(DeXIcons.History),
                        contentDescription = "Empty Timeline",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                        modifier = Modifier.size(44.dp),
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = if (searchQuery.isNotBlank()) "No matching timeline items" else "Timeline is empty",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "Transfers, clipboard clips, and Handoff links appear here grouped by day",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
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
                groups.forEach { group ->
                    item(key = "day_${group.epochDay}") {
                        Text(
                            text = "${group.label} (${group.entries.size})",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 4.dp, top = 4.dp),
                        )
                    }
                    items(group.entries, key = { "${it.type}_${it.id}" }) { entry ->
                        TimelineEntryRow(
                            entry = entry,
                            onCopy = { controller.copyEntryText(entry) },
                            onOpen = { controller.openEntry(entry) },
                            onRevealFolder = {
                                entry.payloadRef?.takeIf { it.isNotBlank() }?.let(::openFolderAndSelectNative)
                            },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
private fun TimelineEntryRow(
    entry: TimelineEntry,
    onCopy: () -> Unit,
    onOpen: () -> Unit,
    onRevealFolder: () -> Unit,
) {
    val palette = applePalette()
    val (iconRes, badgeLabel, accentColor) = when (entry.type) {
        TimelineEntryType.TRANSFER -> Triple(DeXIcons.Article, "File", MaterialTheme.colorScheme.primary)
        TimelineEntryType.CLIPBOARD -> Triple(DeXIcons.Clipboard, "Clip", palette.indigo.accessible)
        TimelineEntryType.HANDOFF -> Triple(DeXIcons.Share, "Link", palette.green.accessible)
    }

    val localFile = remember(entry.payloadRef, entry.type) {
        if (entry.type == TimelineEntryType.TRANSFER && !entry.payloadRef.isNullOrBlank()) {
            File(entry.payloadRef).takeIf { it.exists() }
        } else {
            null
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .frostedSurface(
                shape = RoundedCornerShape(12.dp),
                backgroundColor = MaterialTheme.colorScheme.surfaceVariant,
                opacity = 0.90f,
            )
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                shape = RoundedCornerShape(12.dp),
            )
            .then(
                if (localFile != null) {
                    Modifier.dragAndDropSource {
                        DragAndDropTransferData(
                            transferable = DragAndDropTransferable(FileListTransferable(listOf(localFile))),
                            supportedActions = listOf(DragAndDropTransferAction.Copy),
                        )
                    }
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(accentColor.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = badgeLabel,
                tint = accentColor,
                modifier = Modifier.size(16.dp),
            )
        }

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = entry.title,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(accentColor.copy(alpha = 0.14f))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = badgeLabel,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = accentColor,
                    )
                }
            }

            val dirLabel = when (entry.direction) {
                TimelineDirection.SENT -> "Sent"
                TimelineDirection.RECEIVED -> "Received"
                TimelineDirection.LOCAL -> "Local"
            }
            val metaParts = buildList {
                add(dirLabel)
                if (entry.deviceAlias.isNotBlank()) add(entry.deviceAlias)
                entry.byteSize?.takeIf { it > 0L }?.let { add(formatFileSize(it)) }
                add(formatRelativeTimestamp(entry.timestampMillis))
            }
            Text(
                text = metaParts.joinToString(" • "),
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (entry.type != TimelineEntryType.TRANSFER) {
                DeXButton(
                    onClick = onCopy,
                    style = DeXButtonDefaults.compact.copy(
                        minHeight = 26.dp,
                        horizontalPadding = 8.dp,
                        shadow = DeXButtonShadow.None,
                    ),
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                ) {
                    Text("Copy", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                }
            }

            if (localFile != null) {
                DeXButton(
                    onClick = onRevealFolder,
                    style = DeXButtonDefaults.compact.copy(
                        minHeight = 26.dp,
                        horizontalPadding = 8.dp,
                        shadow = DeXButtonShadow.None,
                    ),
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                ) {
                    Text("Folder", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                }
            }

            val canOpen = localFile != null || !entry.actionUri.isNullOrBlank()
            if (canOpen) {
                DeXButton(
                    onClick = onOpen,
                    style = DeXButtonDefaults.compact.copy(
                        minHeight = 26.dp,
                        horizontalPadding = 8.dp,
                        shadow = DeXButtonShadow.None,
                    ),
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Text("Open", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
        }
    }
}
