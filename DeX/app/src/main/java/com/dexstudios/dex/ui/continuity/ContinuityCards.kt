package com.dexstudios.dex.ui.continuity

import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButton
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButtonDefaults
import com.dexstudios.dex.core.designsystem.components.buttons.DeXCloseButton
import com.dexstudios.dex.core.designsystem.components.buttons.DeXCloseButtonColors
import com.dexstudios.dex.core.designsystem.components.buttons.DeXCloseButtonSize
import com.dexstudios.dex.core.designsystem.components.card.DeXGlareCard
import com.dexstudios.dex.core.designsystem.components.glass.LiquidToggle
import com.dexstudios.dex.core.designsystem.components.overlay.DeXDialogActions
import com.dexstudios.dex.core.designsystem.components.overlay.DeXDialogCard
import com.dexstudios.dex.core.designsystem.icons.DeXIcons
import com.dexstudios.dex.core.designsystem.theme.applePalette
import com.dexstudios.dex.core.domain.clipboard.ClipboardHistoryItem
import com.dexstudios.dex.core.domain.clipboard.ClipboardItemKind
import com.dexstudios.dex.core.domain.clipboard.SmartChipKind
import com.dexstudios.dex.core.domain.clipboard.SmartContextChip
import com.dexstudios.dex.core.domain.queue.OfflineQueueItem
import com.dexstudios.dex.core.domain.queue.OfflineQueueItemKind
import com.dexstudios.dex.core.domain.queue.QueueItemState
import com.dexstudios.dex.core.domain.queue.QueueLane
import com.dexstudios.dex.core.protocol.FieldNames
import com.dexstudios.dex.core.protocol.MediaCommandPayload
import com.dexstudios.dex.core.protocol.MediaStatePayload
import com.dexstudios.dex.media.ActiveAndroidPlayOnPhone
import com.dexstudios.dex.ui.util.Formatters
import org.jetbrains.compose.resources.painterResource

/**
 * Two-way Now Playing card + active "Play on Phone" banner for the Home screen.
 */
@Composable
fun NowPlayingHomeCard(
    remoteMediaStates: Map<String, MediaStatePayload>,
    localMediaState: MediaStatePayload?,
    activePlayOnPhone: ActiveAndroidPlayOnPhone?,
    peerAliasLookup: (String) -> String,
    hasNotificationAccess: Boolean,
    onSendRemoteCommand: (targetFingerprint: String, command: MediaCommandPayload) -> Unit,
    onLocalCommand: (MediaCommandPayload) -> Unit,
    onOpenPlayOnPhone: (ActiveAndroidPlayOnPhone) -> Unit,
    onDismissPlayOnPhone: () -> Unit,
    onEnableNotificationAccess: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeRemoteEntry = remember(remoteMediaStates) {
        remoteMediaStates.entries.firstOrNull {
            it.value.playbackState != FieldNames.PLAYBACK_STOPPED && !it.value.title.isNullOrBlank()
        } ?: remoteMediaStates.entries.firstOrNull { !it.value.title.isNullOrBlank() }
    }
    val activeLocal = localMediaState?.takeIf {
        it.playbackState != FieldNames.PLAYBACK_STOPPED && !it.title.isNullOrBlank()
    }

    val isRemote = activeRemoteEntry != null
    val displayedMedia = activeRemoteEntry?.value ?: activeLocal
    val targetFingerprint = activeRemoteEntry?.key

    val compactBtn = remember { DeXButtonDefaults.compact }
    val iconBtn = remember { DeXButtonDefaults.flatIcon.copy(minWidth = 36.dp, minHeight = 36.dp) }

    DeXGlareCard(
        shape = RoundedCornerShape(24.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (activePlayOnPhone != null) {
                PlayOnPhoneBanner(
                    session = activePlayOnPhone,
                    compactBtn = compactBtn,
                    onOpen = { onOpenPlayOnPhone(activePlayOnPhone) },
                    onDismiss = onDismissPlayOnPhone,
                )
            }

            if (displayedMedia != null) {
                val isPlaying = displayedMedia.playbackState == FieldNames.PLAYBACK_PLAYING
                val sourceLabel = if (isRemote && targetFingerprint != null) {
                    peerAliasLookup(targetFingerprint)
                } else {
                    "This Phone"
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(DeXIcons.MusicNote),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp),
                        )
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = displayedMedia.title.orEmpty().ifBlank { "Now Playing" },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val meta = listOfNotNull(
                            displayedMedia.artist?.takeIf { it.isNotBlank() },
                            displayedMedia.appName?.takeIf { it.isNotBlank() },
                            sourceLabel.takeIf { it.isNotBlank() },
                        ).joinToString(" • ")
                        Text(
                            text = meta.ifBlank { if (isPlaying) "Playing" else "Paused" },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        DeXButton(
                            onClick = {
                                val cmd = MediaCommandPayload(
                                    command = FieldNames.CMD_PREVIOUS,
                                    sessionId = displayedMedia.sessionId,
                                )
                                if (isRemote && targetFingerprint != null) {
                                    onSendRemoteCommand(targetFingerprint, cmd)
                                } else {
                                    onLocalCommand(cmd)
                                }
                            },
                            style = iconBtn,
                            containerColor = Color.Transparent,
                        ) {
                            Icon(
                                painter = painterResource(DeXIcons.ArrowBack),
                                contentDescription = "Previous",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(18.dp),
                            )
                        }

                        DeXButton(
                            onClick = {
                                val cmd = MediaCommandPayload(
                                    command = if (isPlaying) FieldNames.CMD_PAUSE else FieldNames.CMD_PLAY,
                                    sessionId = displayedMedia.sessionId,
                                )
                                if (isRemote && targetFingerprint != null) {
                                    onSendRemoteCommand(targetFingerprint, cmd)
                                } else {
                                    onLocalCommand(cmd)
                                }
                            },
                            style = iconBtn,
                            containerColor = MaterialTheme.colorScheme.primary,
                        ) {
                            Icon(
                                painter = painterResource(if (isPlaying) DeXIcons.Pause else DeXIcons.PlayArrow),
                                contentDescription = if (isPlaying) "Pause" else "Play",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                        }

                        DeXButton(
                            onClick = {
                                val cmd = MediaCommandPayload(
                                    command = FieldNames.CMD_NEXT,
                                    sessionId = displayedMedia.sessionId,
                                )
                                if (isRemote && targetFingerprint != null) {
                                    onSendRemoteCommand(targetFingerprint, cmd)
                                } else {
                                    onLocalCommand(cmd)
                                }
                            },
                            style = iconBtn,
                            containerColor = Color.Transparent,
                        ) {
                            Icon(
                                painter = painterResource(DeXIcons.ArrowBack),
                                contentDescription = "Next",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .size(18.dp)
                                    .graphicsLayer { rotationZ = 180f },
                            )
                        }
                    }
                }

                if (displayedMedia.durationMs > 0L) {
                    val fraction = (displayedMedia.positionMs.toFloat() / displayedMedia.durationMs.toFloat()).coerceIn(0f, 1f)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        LinearProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                                .clip(CircleShape),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = Formatters.formatDuration(displayedMedia.positionMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = Formatters.formatDuration(displayedMedia.durationMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else if (!hasNotificationAccess) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        painter = painterResource(DeXIcons.Notifications),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Now Playing & Phone Notifications",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Allow Notification Access to mirror alerts and control media",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                        )
                    }
                    DeXButton(
                        onClick = onEnableNotificationAccess,
                        style = compactBtn,
                        containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    ) {
                        Text(
                            text = "Enable",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            } else if (activePlayOnPhone == null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        painter = painterResource(DeXIcons.MusicNote),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "Now Playing idle — play audio or video on a paired device",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun PlayOnPhoneBanner(session: ActiveAndroidPlayOnPhone, compactBtn: com.dexstudios.dex.core.designsystem.components.buttons.DeXButtonStyle, onOpen: () -> Unit, onDismiss: () -> Unit) {
    val modeLabel = when (session.mode.lowercase()) {
        FieldNames.MODE_LOCAL_STREAM -> "PC Video Stream"
        FieldNames.MODE_LIVE_CAPTURE -> "Live Window Stream"
        else -> "Play on Phone"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            painter = painterResource(DeXIcons.VideoCamera),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = session.title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val tsText = if (session.startTimestampSec > 0L) {
                "$modeLabel • ${Formatters.formatDuration(session.startTimestampSec * 1000L)}"
            } else {
                modeLabel
            }
            Text(
                text = tsText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        DeXButton(
            onClick = onOpen,
            style = compactBtn,
            containerColor = MaterialTheme.colorScheme.primary,
        ) {
            Text(
                text = "Watch",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimary,
            )
        }
        DeXCloseButton(
            onClick = onDismiss,
            size = DeXCloseButtonSize.Small,
            colors = DeXCloseButtonColors(
                containerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ),
        )
    }
}

/**
 * Receiver player UI for "Play on Phone" local QUIC/HTTPS video streams and live PC window captures.
 */
@Composable
fun PlayOnPhonePlayerDialog(session: ActiveAndroidPlayOnPhone, onStop: () -> Unit, onMinimize: () -> Unit, modifier: Modifier = Modifier) {
    var playbackError by remember(session.sessionId) { mutableStateOf<String?>(null) }
    var isPlaying by remember(session.sessionId) { mutableStateOf(true) }
    var videoViewRef by remember(session.sessionId) { mutableStateOf<VideoView?>(null) }
    val compactBtn = remember { DeXButtonDefaults.compact }
    val textBtn = remember { DeXButtonDefaults.text }

    DeXDialogCard(
        title = session.title,
        onDismiss = onMinimize,
        maxWidth = 440.dp,
        widthFraction = 0.94f,
        modifier = modifier,
    ) {
        val modeDesc = when (session.mode.lowercase()) {
            FieldNames.MODE_LOCAL_STREAM -> "Streaming PC video (${session.mimeType}) from ${Formatters.formatDuration(session.startTimestampSec * 1000L)}"
            FieldNames.MODE_LIVE_CAPTURE -> "Live PC window capture (${session.codec ?: FieldNames.CODEC_H264})"
            else -> "Play on Phone"
        }
        Text(
            text = modeDesc,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(10.dp))

        DisposableEffect(session.sessionId) {
            onDispose {
                runCatching { videoViewRef?.stopPlayback() }
                videoViewRef = null
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(210.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            if (playbackError == null) {
                key(session.sessionId) {
                    AndroidView(
                        factory = { ctx ->
                            VideoView(ctx).apply {
                                val videoView = this
                                val headers = buildMap {
                                    session.bearerToken?.takeIf { it.isNotBlank() }?.let {
                                        put("Authorization", "Bearer $it")
                                    }
                                }
                                setMediaController(MediaController(ctx).apply { setAnchorView(videoView) })
                                setOnPreparedListener { mp ->
                                    val seekMs = (session.startTimestampSec * 1000L).toInt()
                                    if (seekMs > 0) {
                                        runCatching { mp.seekTo(seekMs) }
                                    }
                                    mp.start()
                                    isPlaying = true
                                }
                                setOnErrorListener { _, what, extra ->
                                    playbackError = "Stream waiting or self-signed TLS ($what/$extra)"
                                    isPlaying = false
                                    true
                                }
                                runCatching {
                                    setVideoURI(Uri.parse(session.streamUrl), headers)
                                }.onFailure {
                                    playbackError = it.message ?: "Unable to open stream"
                                }
                                videoViewRef = this
                            }
                        },
                        onRelease = { view ->
                            runCatching { view.stopPlayback() }
                            if (videoViewRef === view) videoViewRef = null
                        },
                        modifier = Modifier.fillMaxWidth().height(210.dp),
                    )
                }
            } else {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        painter = painterResource(DeXIcons.VideoCamera),
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.7f),
                        modifier = Modifier.size(32.dp),
                    )
                    Text(
                        text = playbackError ?: "Waiting for stream...",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.8f),
                    )
                    Text(
                        text = session.streamUrl,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.5f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DeXButton(
                onClick = {
                    val vv = videoViewRef
                    if (vv != null) {
                        if (isPlaying) {
                            vv.pause()
                            isPlaying = false
                        } else {
                            vv.start()
                            isPlaying = true
                        }
                    }
                },
                style = compactBtn,
                containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
            ) {
                Icon(
                    painter = painterResource(if (isPlaying) DeXIcons.Pause else DeXIcons.PlayArrow),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = if (isPlaying) "Pause" else "Resume",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            if (session.audioEnabled) {
                Text(
                    text = "Audio On • QUIC ${session.quicPort ?: 48423}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        DeXDialogActions {
            DeXButton(
                onClick = onMinimize,
                style = textBtn,
                containerColor = Color.Transparent,
            ) {
                Text("Minimize", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(modifier = Modifier.width(6.dp))
            DeXButton(
                onClick = onStop,
                style = compactBtn,
                containerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
            ) {
                Text(
                    text = "Stop Stream",
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

/**
 * Compact "Waiting to send" card on the Home screen showing queued offline items with
 * per-item Cancel and Cancel All actions.
 */
@Composable
fun OfflineQueueHomeCard(
    items: List<OfflineQueueItem>,
    peerAliasLookup: (String) -> String,
    isWanProAllowed: Boolean,
    onCancelItem: (String) -> Unit,
    onCancelAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeItems = remember(items) {
        items.filter {
            it.state == QueueItemState.PENDING ||
                it.state == QueueItemState.SENDING ||
                it.state == QueueItemState.FAILED_INTEGRITY ||
                it.state == QueueItemState.FAILED_DELIVERY
        }
    }
    if (activeItems.isEmpty()) return

    val compactBtn = remember { DeXButtonDefaults.compact }
    val palette = applePalette()

    DeXGlareCard(
        shape = RoundedCornerShape(24.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Waiting to send (${activeItems.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (!isWanProAllowed) {
                        Text(
                            text = "Auto-drains on LAN • WAN relay requires Pro",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                DeXButton(
                    onClick = onCancelAll,
                    style = compactBtn,
                    containerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
                ) {
                    Text(
                        text = "Cancel All",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 170.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                activeItems.forEach { item ->
                    val kindIcon = when (item.kind) {
                        OfflineQueueItemKind.CLIPBOARD -> DeXIcons.Clipboard
                        OfflineQueueItemKind.HANDOFF -> DeXIcons.Send
                        OfflineQueueItemKind.IMAGE -> DeXIcons.Photo
                        OfflineQueueItemKind.FILE -> DeXIcons.Folder
                    }
                    val statusColor = when (item.state) {
                        QueueItemState.FAILED_INTEGRITY, QueueItemState.FAILED_DELIVERY -> MaterialTheme.colorScheme.error
                        QueueItemState.SENDING -> palette.green.resolve(true)
                        else -> MaterialTheme.colorScheme.primary
                    }
                    val statusLabel = when (item.state) {
                        QueueItemState.SENDING -> "Sending"
                        QueueItemState.FAILED_INTEGRITY -> item.failureReason ?: "File changed or missing"
                        QueueItemState.FAILED_DELIVERY -> item.failureReason ?: "Delivery failed"
                        else -> if (item.lane == QueueLane.CONTROL) "Instant lane" else "File lane"
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.65f))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            painter = painterResource(kindIcon),
                            contentDescription = null,
                            tint = statusColor,
                            modifier = Modifier.size(18.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.displayName.ifBlank { item.kind.name },
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${peerAliasLookup(item.targetFingerprint)} • $statusLabel",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (item.state == QueueItemState.FAILED_INTEGRITY || item.state == QueueItemState.FAILED_DELIVERY) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        DeXCloseButton(
                            onClick = { onCancelItem(item.queueId) },
                            size = DeXCloseButtonSize.Small,
                            contentDescription = "Cancel queued item",
                            colors = DeXCloseButtonColors(
                                containerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Compact Clipboard Hub preview card on the Home screen showing recent clips and
 * one-tap Smart Context Chips.
 */
@Composable
fun ClipboardHubHomeCard(
    items: List<ClipboardHistoryItem>,
    isIncognito: Boolean,
    onToggleIncognito: (Boolean) -> Unit,
    onCopyClip: (ClipboardHistoryItem) -> Unit,
    onChipClick: (SmartContextChip) -> Unit,
    onOpenHub: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val compactBtn = remember { DeXButtonDefaults.compact }
    val previewItems = remember(items) { items.take(2) }

    DeXGlareCard(
        shape = RoundedCornerShape(24.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    painter = painterResource(if (isIncognito) DeXIcons.ClipboardOff else DeXIcons.Clipboard),
                    contentDescription = null,
                    tint = if (isIncognito) applePalette().orange.resolve(true) else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = if (isIncognito) "Clipboard Hub (Incognito)" else "Clipboard Hub",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                DeXButton(
                    onClick = { onToggleIncognito(!isIncognito) },
                    style = compactBtn,
                    containerColor = if (isIncognito) {
                        applePalette().orange.resolve(true).copy(alpha = 0.16f)
                    } else {
                        MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)
                    },
                ) {
                    Text(
                        text = if (isIncognito) "Incognito" else "Private",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isIncognito) applePalette().orange.resolve(true) else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                DeXButton(
                    onClick = onOpenHub,
                    style = compactBtn,
                    containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                ) {
                    Text(
                        text = "Open Hub (${items.size})",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            if (previewItems.isEmpty()) {
                Text(
                    text = "Copied text and image clips from your devices appear here with smart actions.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                previewItems.forEach { clip ->
                    ClipboardClipCardRow(
                        item = clip,
                        showPinControls = false,
                        canPin = false,
                        canMoveUp = false,
                        canMoveDown = false,
                        onCopy = { onCopyClip(clip) },
                        onChipClick = onChipClick,
                        onTogglePin = {},
                        onMoveUp = {},
                        onMoveDown = {},
                        onDelete = {},
                    )
                }
            }
        }
    }
}

/**
 * Full searchable Clipboard Hub dialog with Pinned clips (Pro reorderable), Recent clips,
 * Smart Context Chips, Incognito toggle, and Clear action.
 */
@Composable
fun ClipboardHubDialog(
    items: List<ClipboardHistoryItem>,
    isIncognito: Boolean,
    canPin: Boolean,
    onToggleIncognito: (Boolean) -> Unit,
    onCopyClip: (ClipboardHistoryItem) -> Unit,
    onChipClick: (SmartContextChip) -> Unit,
    onTogglePin: (ClipboardHistoryItem) -> Unit,
    onReorderPins: (List<String>) -> Unit,
    onDeleteClip: (String) -> Unit,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var searchQuery by remember { mutableStateOf("") }
    var kindFilter by remember { mutableStateOf<ClipboardItemKind?>(null) }

    val filtered = remember(items, searchQuery, kindFilter) {
        val tokens = searchQuery.trim().lowercase().split(Regex("""\s+""")).filter { it.isNotEmpty() }
        items.filter { item ->
            if (kindFilter != null && item.kind != kindFilter) return@filter false
            if (tokens.isEmpty()) return@filter true
            val hay = buildString {
                append(item.text.orEmpty())
                append(' ')
                append(item.sourceApp.orEmpty())
                append(' ')
                append(item.sourceDeviceAlias)
                item.chips.forEach {
                    append(' ')
                    append(it.label)
                    append(' ')
                    append(it.value)
                }
            }.lowercase()
            tokens.all { hay.contains(it) }
        }
    }

    val pinnedItems = remember(filtered) { filtered.filter { it.pinned }.sortedBy { it.pinOrder } }
    val recentItems = remember(filtered) { filtered.filterNot { it.pinned } }

    val chipStyle = remember { DeXButtonDefaults.chip }
    val compactBtn = remember { DeXButtonDefaults.compact }
    val textBtn = remember { DeXButtonDefaults.text }

    DeXDialogCard(
        title = "Clipboard Hub",
        onDismiss = onDismiss,
        maxWidth = 460.dp,
        widthFraction = 0.94f,
        modifier = modifier,
    ) {
        // Search box
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                painter = painterResource(DeXIcons.Search),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
            BasicTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                singleLine = true,
                textStyle = TextStyle(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 14.sp,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.weight(1f),
                decorationBox = { inner ->
                    if (searchQuery.isEmpty()) {
                        Text(
                            text = "Search clips, links, addresses...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        )
                    }
                    inner()
                },
            )
            if (searchQuery.isNotEmpty()) {
                DeXCloseButton(
                    onClick = { searchQuery = "" },
                    size = DeXCloseButtonSize.Small,
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Filter & Incognito row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(
                null to "All",
                ClipboardItemKind.TEXT to "Text",
                ClipboardItemKind.IMAGE to "Images",
            ).forEach { (kind, label) ->
                val selected = kindFilter == kind
                DeXButton(
                    onClick = { kindFilter = kind },
                    style = chipStyle,
                    containerColor = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else Color.Transparent,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    )
                }
            }
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = "Incognito",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LiquidToggle(
                checked = isIncognito,
                onCheckedChange = onToggleIncognito,
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (pinnedItems.isNotEmpty()) {
                Text(
                    text = "Pinned (${pinnedItems.size})",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
                pinnedItems.forEachIndexed { idx, clip ->
                    ClipboardClipCardRow(
                        item = clip,
                        showPinControls = true,
                        canPin = canPin,
                        canMoveUp = idx > 0,
                        canMoveDown = idx < pinnedItems.lastIndex,
                        onCopy = { onCopyClip(clip) },
                        onChipClick = onChipClick,
                        onTogglePin = { onTogglePin(clip) },
                        onMoveUp = {
                            if (idx > 0) {
                                val ids = pinnedItems.map { it.id }.toMutableList()
                                val moved = ids.removeAt(idx)
                                ids.add(idx - 1, moved)
                                onReorderPins(ids)
                            }
                        },
                        onMoveDown = {
                            if (idx < pinnedItems.lastIndex) {
                                val ids = pinnedItems.map { it.id }.toMutableList()
                                val moved = ids.removeAt(idx)
                                ids.add(idx + 1, moved)
                                onReorderPins(ids)
                            }
                        },
                        onDelete = { onDeleteClip(clip.id) },
                    )
                }
            }

            if (recentItems.isNotEmpty()) {
                Text(
                    text = if (canPin) "Recent" else "Recent (Free: up to 10 clips)",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                recentItems.forEach { clip ->
                    ClipboardClipCardRow(
                        item = clip,
                        showPinControls = true,
                        canPin = canPin,
                        canMoveUp = false,
                        canMoveDown = false,
                        onCopy = { onCopyClip(clip) },
                        onChipClick = onChipClick,
                        onTogglePin = { onTogglePin(clip) },
                        onMoveUp = {},
                        onMoveDown = {},
                        onDelete = { onDeleteClip(clip.id) },
                    )
                }
            }

            if (pinnedItems.isEmpty() && recentItems.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 28.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (searchQuery.isBlank()) "No saved clipboard items yet" else "No matching clips",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        DeXDialogActions {
            if (items.isNotEmpty()) {
                DeXButton(
                    onClick = onClearAll,
                    style = compactBtn,
                    containerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
                ) {
                    Text(
                        text = "Clear Recent",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
            }
            DeXButton(
                onClick = onDismiss,
                style = textBtn,
                containerColor = Color.Transparent,
            ) {
                Text(
                    text = "Done",
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
fun ClipboardClipCardRow(
    item: ClipboardHistoryItem,
    showPinControls: Boolean,
    canPin: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onCopy: () -> Unit,
    onChipClick: (SmartContextChip) -> Unit,
    onTogglePin: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
) {
    val compactBtn = remember { DeXButtonDefaults.compact }
    val chipBtn = remember { DeXButtonDefaults.chip }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.72f))
            .clickable(onClick = onCopy)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                painter = painterResource(if (item.kind == ClipboardItemKind.IMAGE) DeXIcons.Photo else DeXIcons.Clipboard),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                val title = when (item.kind) {
                    ClipboardItemKind.TEXT -> item.text?.trim().orEmpty().ifBlank { "Text clip" }
                    ClipboardItemKind.IMAGE -> "Image clip (${item.mimeType ?: "image/png"} • ${Formatters.formatBytes(item.byteSize)})"
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                val source = listOfNotNull(
                    item.sourceDeviceAlias.takeIf { it.isNotBlank() },
                    item.sourceApp?.takeIf { it.isNotBlank() },
                ).joinToString(" • ")
                if (source.isNotBlank()) {
                    Text(
                        text = source,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            DeXButton(
                onClick = onCopy,
                style = compactBtn,
                containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
            ) {
                Text(
                    text = "Copy",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        if (item.chips.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                item.chips.forEach { chip ->
                    val chipIcon = when (chip.kind) {
                        SmartChipKind.OPEN_URL -> DeXIcons.Send
                        SmartChipKind.OPEN_MAP -> DeXIcons.Info
                        SmartChipKind.SEND_EMAIL -> DeXIcons.Notifications
                        SmartChipKind.TRACK_PACKAGE -> DeXIcons.Inventory
                    }
                    DeXButton(
                        onClick = { onChipClick(chip) },
                        style = chipBtn,
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    ) {
                        Icon(
                            painter = painterResource(chipIcon),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(13.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = chip.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        if (showPinControls) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DeXButton(
                    onClick = onTogglePin,
                    style = compactBtn,
                    containerColor = if (item.pinned) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                ) {
                    Icon(
                        painter = painterResource(DeXIcons.Pin),
                        contentDescription = null,
                        tint = if (item.pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = when {
                            item.pinned -> "Unpin"
                            canPin -> "Pin"
                            else -> "Pin (Pro)"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (item.pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (item.pinned && canMoveUp) {
                    DeXButton(onClick = onMoveUp, style = compactBtn, containerColor = MaterialTheme.colorScheme.surfaceVariant) {
                        Text("Up", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
                    }
                }
                if (item.pinned && canMoveDown) {
                    DeXButton(onClick = onMoveDown, style = compactBtn, containerColor = MaterialTheme.colorScheme.surfaceVariant) {
                        Text("Down", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
                    }
                }

                Spacer(modifier = Modifier.weight(1f))

                DeXButton(
                    onClick = onDelete,
                    style = compactBtn,
                    containerColor = Color.Transparent,
                ) {
                    Icon(
                        painter = painterResource(DeXIcons.Delete),
                        contentDescription = "Delete clip",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}
