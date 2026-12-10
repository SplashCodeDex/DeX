package com.dexstudios.dex.window.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.dexstudios.dex.core.designsystem.components.glass.frostedSurface
import com.dexstudios.dex.core.designsystem.icons.DeXIcons
import com.dexstudios.dex.core.designsystem.theme.applePalette
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.queue.OfflineQueueItemKind
import com.dexstudios.dex.core.domain.queue.QueueItemState
import com.dexstudios.dex.core.network.DiscoveryEngine
import com.dexstudios.dex.core.network.services.OfflineQueueCoordinator
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.koin.compose.koinInject

/**
 * Compact "Waiting to send" frosted glass bar displayed in the desktop floating dock
 * whenever files, images, clips, or Handoff links are queued for an offline/sleeping device.
 */
@Composable
fun OfflineQueueBar(
    modifier: Modifier = Modifier,
    coordinator: OfflineQueueCoordinator = koinInject(),
    featureGate: FeatureGate = koinInject(),
    discoveryEngine: DiscoveryEngine = koinInject(),
) {
    val scope = rememberCoroutineScope()
    val palette = applePalette()
    val queueController = remember(coordinator, featureGate, discoveryEngine) {
        OfflineQueueController(
            coordinator = coordinator,
            featureGate = featureGate,
            discoveryEngine = discoveryEngine,
        )
    }

    val items by queueController.items.collectAsState()
    val devices by discoveryEngine.devices.collectAsState()
    var expanded by remember { mutableStateOf(false) }

    AnimatedVisibility(visible = items.isNotEmpty(), modifier = modifier) {
        val summary = remember(items, devices) { queueController.summarize(items) }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp)
                .frostedSurface(
                    shape = RoundedCornerShape(14.dp),
                    backgroundColor = MaterialTheme.colorScheme.surfaceVariant,
                    opacity = 0.94f,
                )
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
                    shape = RoundedCornerShape(14.dp),
                )
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        painter = painterResource(DeXIcons.Send),
                        contentDescription = "Waiting to send",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(14.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Waiting to send (${summary.totalCount})",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val detailParts = buildList {
                            if (summary.controlCount > 0) add("${summary.controlCount} link/clip")
                            if (summary.dataCount > 0) add("${summary.dataCount} file")
                            add(summary.routeBadge)
                        }
                        Text(
                            text = detailParts.joinToString(" • "),
                            fontSize = 10.sp,
                            color = if (summary.isWanProRequired) palette.orange.accessible else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                DeXButton(
                    onClick = { scope.launch { queueController.cancelAll() } },
                    style = DeXButtonDefaults.compact.copy(
                        minHeight = 22.dp,
                        horizontalPadding = 7.dp,
                        verticalPadding = 0.dp,
                        shadow = DeXButtonShadow.None,
                    ),
                    containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f),
                ) {
                    Text(
                        text = "Cancel All",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 128.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items.forEach { item ->
                        val iconRes = when (item.kind) {
                            OfflineQueueItemKind.CLIPBOARD -> DeXIcons.Clipboard
                            OfflineQueueItemKind.HANDOFF -> DeXIcons.Share
                            OfflineQueueItemKind.IMAGE -> DeXIcons.Photo
                            OfflineQueueItemKind.FILE -> DeXIcons.Article
                        }
                        val isError = item.state == QueueItemState.FAILED_INTEGRITY || item.state == QueueItemState.FAILED_DELIVERY

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.65f))
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                painter = painterResource(iconRes),
                                contentDescription = item.kind.name,
                                tint = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(13.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.displayName.truncateMiddle(26),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val sub = item.failureReason?.takeIf { it.isNotBlank() } ?: when (item.state) {
                                    QueueItemState.SENDING -> "Sending..."
                                    QueueItemState.PENDING -> item.expectedByteSize?.let { formatFileSize(it) } ?: "Queued"
                                    else -> item.state.name.lowercase().replace('_', ' ')
                                }
                                Text(
                                    text = sub,
                                    fontSize = 9.sp,
                                    color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            DeXCloseButton(
                                size = DeXCloseButtonSize.Micro,
                                colors = DeXCloseButtonDefaults.subtleColors(),
                                contentDescription = "Cancel item",
                                onClick = { scope.launch { queueController.cancelItem(item.queueId) } },
                            )
                        }
                    }
                }
            }
        }
    }
}
