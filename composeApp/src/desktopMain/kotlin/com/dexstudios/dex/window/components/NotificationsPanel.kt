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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dexstudios.dex.core.designsystem.components.FluidSegmentedPicker
import com.dexstudios.dex.core.designsystem.components.SegmentOption
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButton
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButtonDefaults
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButtonShadow
import com.dexstudios.dex.core.designsystem.components.buttons.DeXCloseButton
import com.dexstudios.dex.core.designsystem.components.buttons.DeXCloseButtonDefaults
import com.dexstudios.dex.core.designsystem.components.buttons.DeXCloseButtonSize
import com.dexstudios.dex.core.designsystem.components.glass.frostedSurface
import com.dexstudios.dex.core.designsystem.components.glass.kyantRim
import com.dexstudios.dex.core.designsystem.components.glass.verticalFadingEdge
import com.dexstudios.dex.core.designsystem.icons.DeXIcons
import com.dexstudios.dex.core.designsystem.theme.applePalette
import com.dexstudios.dex.core.domain.notifications.DismissSource
import com.dexstudios.dex.core.domain.notifications.MirroredNotification
import com.dexstudios.dex.core.network.services.NotificationMirrorService
import com.dexstudios.dex.mirror.toImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.painterResource
import org.koin.compose.koinInject
import java.util.Base64

/**
 * Phone Notifications Panel (Deliverable 6):
 * - Active mirrored notifications grouped by app
 * - Two-way Dismiss + inline reply text field & Send for `RemoteInput`-capable alerts
 * - Toggleable searchable Dismissed Notification History
 * - Per-app Mute & Unmute controls
 * - Subtle "Notifications paused while phone is away" banner when `ProximityState == AWAY`
 */
@Composable
fun NotificationsPanel(
    onClose: () -> Unit = {},
    modifier: Modifier = Modifier,
    notificationMirrorService: NotificationMirrorService = koinInject(),
) {
    val scope = rememberCoroutineScope()
    val palette = applePalette()
    val controller = remember(notificationMirrorService) { NotificationsController(notificationMirrorService) }

    val showHistory by controller.showDismissedHistory.collectAsState()
    val historyQuery by controller.historySearchQuery.collectAsState()
    val activeList by controller.activeNotifications.collectAsState()
    val mutedPackages by controller.mutedPackages.collectAsState()
    val proximityState by controller.proximityState.collectAsState()
    val holdState by controller.holdState.collectAsState()
    val iconCache by controller.iconCache.collectAsState()
    val replyDrafts by controller.replyDrafts.collectAsState()
    val dismissedMemory by controller.dismissedHistory.collectAsState()
    val dismissedPersisted by controller.persistedDismissedHistory.collectAsState()
    val notifPrefs by controller.prefs.collectAsState()
    val statusBanner by controller.statusBanner.collectAsState()

    val isAway = controller.isPausedWhileAway(proximityState, holdState)
    val groupedActive = remember(activeList) { controller.groupedActiveNotifications(activeList) }
    val dismissedResults = remember(historyQuery, dismissedMemory, dismissedPersisted, showHistory) {
        if (showHistory) controller.searchDismissed(historyQuery) else emptyList()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(start = 24.dp, top = 22.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Header + Active/Dismissed Switcher
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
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
                        painter = painterResource(DeXIcons.Notifications),
                        contentDescription = "Phone Notifications",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(end = 6.dp).size(18.dp),
                    )
                    Text(
                        text = "Notifications",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            DeXCloseButton(
                size = DeXCloseButtonSize.Small,
                colors = DeXCloseButtonDefaults.subtleColors(),
                contentDescription = "Close Notifications",
                onClick = onClose,
            )
        }

        FluidSegmentedPicker(
            options = listOf(
                SegmentOption(false, "Active (${activeList.size})"),
                SegmentOption(true, "Dismissed"),
            ),
            selectedOption = showHistory,
            onOptionSelected = controller::setShowDismissedHistory,
            modifier = Modifier.fillMaxWidth(),
        )

        // Subtle Walk-Away Paused Banner
        AnimatedVisibility(visible = isAway) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.indigo.default.copy(alpha = 0.14f))
                    .border(1.dp, palette.indigo.default.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    painter = painterResource(DeXIcons.Info),
                    contentDescription = "Notifications paused",
                    tint = palette.indigo.accessible,
                    modifier = Modifier.size(15.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Notifications paused while phone is away",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.indigo.accessible,
                    )
                    val heldSuffix = if (holdState.heldCount > 0) " • ${holdState.heldCount} held quietly" else ""
                    Text(
                        text = "Detected via ${holdState.reason.wireValue.uppercase()}$heldSuffix",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // Status Feedback Banner
        AnimatedVisibility(visible = statusBanner != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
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
                    onClick = controller::clearStatusBanner,
                )
            }
        }

        // Muted Apps Strip (Quick Unmute)
        if (mutedPackages.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "Muted:",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                mutedPackages.sorted().forEach { pkg ->
                    DeXButton(
                        onClick = { scope.launch { controller.unmuteApp(pkg) } },
                        style = DeXButtonDefaults.chip.copy(
                            minHeight = 24.dp,
                            horizontalPadding = 8.dp,
                            verticalPadding = 2.dp,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ),
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                    ) {
                        Text(
                            text = "${pkg.substringAfterLast('.')} ×",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        if (!showHistory) {
            if (groupedActive.isEmpty()) {
                Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            painter = painterResource(DeXIcons.Notifications),
                            contentDescription = "All caught up",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                            modifier = Modifier.size(44.dp),
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "No active phone notifications",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "Mirrored Android alerts & inline replies appear here",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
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
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    groupedActive.forEach { group ->
                        item(key = "app_hdr_${group.packageName}") {
                            AppNotificationGroupHeader(
                                group = group,
                                iconBase64 = group.iconHash?.let { iconCache[it] },
                                onMuteApp = { scope.launch { controller.muteApp(group.packageName) } },
                            )
                        }
                        items(group.notifications, key = { it.key }) { notif ->
                            ActiveNotificationCard(
                                notification = notif,
                                replyDraft = replyDrafts[notif.key].orEmpty(),
                                onReplyDraftChange = { controller.updateReplyDraft(notif.key, it) },
                                onSendReply = { scope.launch { controller.sendInlineReply(notif.key) } },
                                onDismiss = { scope.launch { controller.dismissNotification(notif.key) } },
                            )
                        }
                    }
                }
            }
        } else {
            // Searchable Dismissed Notification History
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(36.dp)
                    .frostedSurface(
                        shape = CircleShape,
                        backgroundColor = MaterialTheme.colorScheme.surfaceVariant,
                        opacity = 0.95f,
                    )
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        painter = painterResource(DeXIcons.Search),
                        contentDescription = "Search dismissed notifications",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp),
                    )
                    BasicTextField(
                        value = historyQuery,
                        onValueChange = controller::updateHistorySearchQuery,
                        singleLine = true,
                        textStyle = TextStyle(
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 12.sp,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier.weight(1f),
                        decorationBox = { inner ->
                            if (historyQuery.isEmpty()) {
                                Text(
                                    text = "Search dismissed alerts (${notifPrefs.effectiveRetentionDays}d retention)...",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                )
                            }
                            inner()
                        },
                    )
                }
            }

            if (dismissedResults.isEmpty()) {
                Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (historyQuery.isNotBlank()) "No dismissed notifications match \"$historyQuery\"" else "No dismissed notification history yet",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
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
                    items(dismissedResults, key = { "${it.notification.key}_${it.dismissedAtMillis}" }) { record ->
                        val n = record.notification
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .frostedSurface(
                                    shape = RoundedCornerShape(12.dp),
                                    backgroundColor = MaterialTheme.colorScheme.surfaceVariant,
                                    opacity = 0.85f,
                                )
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = n.appName.ifBlank { n.packageName },
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    text = (if (record.source == DismissSource.LOCAL_PC) "Cleared on PC" else "Cleared on Phone") +
                                        " • ${formatRelativeTimestamp(record.dismissedAtMillis)}",
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            val notifTitle = n.title
                            if (!notifTitle.isNullOrBlank()) {
                                Text(
                                    text = notifTitle,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            val notifBody = n.body
                            if (!notifBody.isNullOrBlank()) {
                                Text(
                                    text = notifBody,
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppNotificationGroupHeader(
    group: NotificationAppGroup,
    iconBase64: String?,
    onMuteApp: () -> Unit,
) {
    val iconBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = iconBase64) {
        value = if (iconBase64.isNullOrBlank()) {
            null
        } else {
            withContext(Dispatchers.Default) {
                runCatching { Base64.getDecoder().decode(iconBase64).toImageBitmap() }.getOrNull()
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val bmp = iconBitmap
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = group.appName,
                    modifier = Modifier.size(18.dp).clip(RoundedCornerShape(4.dp)),
                )
            } else {
                Icon(
                    painter = painterResource(DeXIcons.Notifications),
                    contentDescription = group.appName,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(
                text = "${group.appName} (${group.notifications.size})",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        DeXButton(
            onClick = onMuteApp,
            style = DeXButtonDefaults.compact.copy(
                minHeight = 22.dp,
                horizontalPadding = 8.dp,
                verticalPadding = 0.dp,
                shadow = DeXButtonShadow.None,
            ),
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ) {
            Text(
                text = "Mute App",
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ActiveNotificationCard(
    notification: MirroredNotification,
    replyDraft: String,
    onReplyDraftChange: (String) -> Unit,
    onSendReply: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = applePalette()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .frostedSurface(
                shape = RoundedCornerShape(14.dp),
                backgroundColor = MaterialTheme.colorScheme.surfaceVariant,
                opacity = 0.94f,
            )
            .border(
                width = 1.dp,
                color = if (notification.isIncomingCall) {
                    palette.green.default.copy(alpha = 0.5f)
                } else {
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                },
                shape = RoundedCornerShape(14.dp),
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = notification.title?.takeIf { it.isNotBlank() } ?: notification.appName,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (notification.isIncomingCall) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(palette.green.default.copy(alpha = 0.18f))
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                        ) {
                            Text(
                                text = "Call",
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.green.accessible,
                            )
                        }
                    }
                    Text(
                        text = formatRelativeTimestamp(notification.timestampMillis),
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    )
                }

                val activeBody = notification.body
                if (notification.messages.isNotEmpty()) {
                    notification.messages.takeLast(3).forEach { msg ->
                        Text(
                            text = "${msg.sender}: ${msg.text}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else if (!activeBody.isNullOrBlank()) {
                    Text(
                        text = activeBody,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            DeXButton(
                onClick = onDismiss,
                style = DeXButtonDefaults.compact.copy(
                    minHeight = 24.dp,
                    horizontalPadding = 8.dp,
                    verticalPadding = 0.dp,
                    shadow = DeXButtonShadow.None,
                ),
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
            ) {
                Text("Dismiss", fontSize = 10.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        // Inline Reply Row for RemoteInput-capable alerts
        if (notification.canReply) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(32.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    BasicTextField(
                        value = replyDraft,
                        onValueChange = onReplyDraftChange,
                        singleLine = true,
                        textStyle = TextStyle(
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 12.sp,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onKeyEvent { ev ->
                                if (ev.type == KeyEventType.KeyDown && ev.key == Key.Enter && replyDraft.isNotBlank()) {
                                    onSendReply()
                                    true
                                } else {
                                    false
                                }
                            },
                        decorationBox = { inner ->
                            if (replyDraft.isEmpty()) {
                                Text(
                                    text = "Reply to ${notification.appName}...",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                                )
                            }
                            inner()
                        },
                    )
                }

                DeXButton(
                    onClick = onSendReply,
                    enabled = replyDraft.isNotBlank(),
                    style = DeXButtonDefaults.compact.copy(
                        minHeight = 32.dp,
                        horizontalPadding = 10.dp,
                        verticalPadding = 0.dp,
                        shadow = DeXButtonShadow.None,
                    ),
                    containerColor = MaterialTheme.colorScheme.primary,
                ) {
                    Icon(
                        painter = painterResource(DeXIcons.Send),
                        contentDescription = "Send Reply",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        text = "Send",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                }
            }
        }
    }
}
