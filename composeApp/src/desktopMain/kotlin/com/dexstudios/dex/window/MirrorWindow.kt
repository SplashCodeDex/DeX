package com.dexstudios.dex.window

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButton
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButtonDefaults
import com.dexstudios.dex.core.designsystem.components.buttons.DeXCloseButton
import com.dexstudios.dex.core.designsystem.components.buttons.DeXCloseButtonDefaults
import com.dexstudios.dex.core.designsystem.components.buttons.DeXCloseButtonSize
import com.dexstudios.dex.core.designsystem.generated.resources.Res
import com.dexstudios.dex.core.designsystem.generated.resources.ic_fluent_rotate
import com.dexstudios.dex.core.designsystem.generated.resources.ic_fluent_smartphone
import com.dexstudios.dex.core.designsystem.icons.DeXIcons
import com.dexstudios.dex.core.designsystem.theme.DeXTheme
import com.dexstudios.dex.core.designsystem.theme.applePalette
import com.dexstudios.dex.core.protocol.MessageTypes
import com.dexstudios.dex.core.protocol.ProtocolEnvelope
import com.dexstudios.dex.platform.DesktopClipboardBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.painterResource
import org.koin.compose.koinInject

private val mirrorScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/**
 * Polished Play-Store-safe View-Only Screen Mirroring Window (Deliverable 8):
 * - Smooth off-UI-thread frame decoding
 * - Audio mute/unmute toggle
 * - Portrait/landscape rotation & fullscreen toggle
 * - 1-click Screenshot (copies to PC clipboard + saves PNG to `~/Downloads/DeX`)
 * - MP4 Recording toggle (`NativeMediaBridge` MP4 muxer with live timer badge & safe fallback)
 * - Clear "View-only" badge
 */
@Composable
fun MirrorWindow(
    onClose: () -> Unit,
    peerName: String = "Connected Phone",
    mirrorEngine: com.dexstudios.dex.core.network.IMirrorEngine = koinInject(),
    clipboardBridge: DesktopClipboardBridge = koinInject(),
) {
    val windowState = rememberWindowState(
        size = DpSize(420.dp, 840.dp),
        position = WindowPosition.PlatformDefault,
    )

    // Safety net in case PausedFeatures.SCREEN_MIRROR is ever re-paused via build flag.
    if (com.dexstudios.dex.core.network.PausedFeatures.isPaused(com.dexstudios.dex.core.network.PausedFeatures.SCREEN_MIRROR)) {
        Window(
            onCloseRequest = onClose,
            state = windowState,
            title = "DeX Mirror — paused",
            alwaysOnTop = false,
        ) {
            DeXTheme {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = com.dexstudios.dex.core.network.PausedFeatures.pauseNotice(com.dexstudios.dex.core.network.PausedFeatures.SCREEN_MIRROR),
                        color = Color.White,
                        fontSize = 14.sp,
                    )
                }
            }
        }
        return
    }

    val sessionController = remember(mirrorEngine, clipboardBridge) {
        MirrorSessionController(
            mirrorEngine = mirrorEngine,
            clipboardBridge = clipboardBridge,
        )
    }

    val frameBytes by mirrorEngine.latestFrame.collectAsState()
    val isAudioMuted by sessionController.isAudioMuted.collectAsState()
    val isLandscape by sessionController.isLandscape.collectAsState()
    val isFullscreen by sessionController.isFullscreen.collectAsState()
    val isRecording by sessionController.isRecording.collectAsState()
    val recordingElapsedSec by sessionController.recordingElapsedSec.collectAsState()
    val statusToast by sessionController.statusToast.collectAsState()

    // Forward incoming video frames to active MP4 recording session off the UI thread.
    LaunchedEffect(frameBytes, isRecording) {
        val bytes = frameBytes
        if (isRecording && bytes != null) {
            withContext(Dispatchers.IO) {
                sessionController.onVideoFrameArrived(bytes)
            }
        }
    }

    // Drive live recording timer badge while recording.
    LaunchedEffect(isRecording) {
        while (isActive && isRecording) {
            sessionController.tickRecordingTimer()
            delay(500L)
        }
    }

    // Auto-clear transient status pills after 3s.
    LaunchedEffect(statusToast) {
        if (statusToast != null) {
            delay(3_000L)
            sessionController.clearStatusToast()
        }
    }

    // Sync fullscreen state with Compose WindowState.
    LaunchedEffect(isFullscreen) {
        windowState.placement = if (isFullscreen) WindowPlacement.Fullscreen else WindowPlacement.Floating
    }

    // Decode off the UI thread so frame updates never stall composition.
    val latestFrame by produceState<ImageBitmap?>(initialValue = null, key1 = frameBytes) {
        val bytes = frameBytes
        if (bytes == null) {
            value = null
        } else {
            val decoded = withContext(Dispatchers.Default) {
                runCatching { org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()
            }
            if (decoded != null) {
                value = decoded
            }
        }
    }

    val frameAspect = latestFrame?.let { it.width.toFloat() / it.height.toFloat() } ?: 0f
    val landscapeWidth = 840f
    val landscapeHeight = if (frameAspect > 0f) {
        (landscapeWidth / frameAspect).coerceIn(320f, 1200f)
    } else {
        480f
    }

    LaunchedEffect(Unit) {
        com.dexstudios.dex.core.network.server.WebSocketConnectionManager.broadcastToPaired(ProtocolEnvelope.envelopeOf(MessageTypes.MIRROR_START))
    }

    DisposableEffect(Unit) {
        onDispose {
            sessionController.dispose()
            mirrorEngine.stop()
            mirrorScope.launch {
                com.dexstudios.dex.core.network.server.WebSocketConnectionManager.broadcastToPaired(ProtocolEnvelope.envelopeOf(MessageTypes.MIRROR_STOP))
            }
        }
    }

    Window(
        onCloseRequest = onClose,
        state = windowState,
        title = "DeX Mirror (View-Only) — $peerName",
        alwaysOnTop = false,
    ) {
        DeXTheme {
            val palette = applePalette()

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black),
            ) {
                val currentFrame = latestFrame
                if (currentFrame != null) {
                    Image(
                        bitmap = currentFrame,
                        contentDescription = "Screen Mirror",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit,
                    )
                } else {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(72.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(Res.drawable.ic_fluent_smartphone),
                                contentDescription = "Mirroring",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(36.dp),
                            )
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        Text(
                            text = "Mirroring $peerName",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                        )

                        Spacer(modifier = Modifier.height(6.dp))

                        Text(
                            text = "Waiting for display stream (View-only)...",
                            fontSize = 13.sp,
                            color = Color.White.copy(alpha = 0.72f),
                        )

                        Spacer(modifier = Modifier.height(20.dp))

                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp),
                            strokeWidth = 2.5.dp,
                        )
                    }
                }

                // Floating Top Control Overlay
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Left Status Badges: LIVE + View-only + REC Timer
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(20.dp))
                                .background(Color.Black.copy(alpha = 0.68f))
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(if (currentFrame != null) palette.green.default else MaterialTheme.colorScheme.primary),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "LIVE",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                )
                            }
                        }

                        // Play-Store-safe View-Only indicator badge
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(20.dp))
                                .background(Color.Black.copy(alpha = 0.68f))
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        ) {
                            Text(
                                text = "View-only",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White.copy(alpha = 0.88f),
                            )
                        }

                        // Live Recording Timer Badge
                        AnimatedVisibility(visible = isRecording) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(palette.red.default.copy(alpha = 0.85f))
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            ) {
                                Text(
                                    text = "REC ${MirrorSessionController.formatTimer(recordingElapsedSec)}",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                )
                            }
                        }
                    }

                    // Right Controls: Screenshot, Record MP4, Mute Audio, Rotate, Fullscreen, Close
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        // 1-Click Screenshot
                        DeXButton(
                            onClick = {
                                mirrorScope.launch {
                                    sessionController.captureScreenshot(frameBytes)
                                }
                            },
                            style = DeXButtonDefaults.icon.copy(minWidth = 34.dp, minHeight = 34.dp),
                            containerColor = Color.Black.copy(alpha = 0.68f),
                        ) {
                            Icon(
                                painter = painterResource(DeXIcons.PhotoCamera),
                                contentDescription = "Screenshot",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp),
                            )
                        }

                        // MP4 Recording Toggle
                        DeXButton(
                            onClick = { sessionController.toggleRecording() },
                            style = DeXButtonDefaults.icon.copy(minWidth = 34.dp, minHeight = 34.dp),
                            containerColor = if (isRecording) palette.red.default else Color.Black.copy(alpha = 0.68f),
                        ) {
                            Icon(
                                painter = painterResource(DeXIcons.VideoCamera),
                                contentDescription = if (isRecording) "Stop Recording" else "Record MP4",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp),
                            )
                        }

                        // Audio Mute / Unmute Toggle
                        DeXButton(
                            onClick = { sessionController.toggleAudioMute() },
                            style = DeXButtonDefaults.compact.copy(minHeight = 34.dp, horizontalPadding = 8.dp),
                            containerColor = if (isAudioMuted) palette.orange.default.copy(alpha = 0.78f) else Color.Black.copy(alpha = 0.68f),
                        ) {
                            Icon(
                                painter = painterResource(DeXIcons.MusicNote),
                                contentDescription = if (isAudioMuted) "Unmute Audio" else "Mute Audio",
                                tint = Color.White,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = if (isAudioMuted) "Muted" else "Audio",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                            )
                        }

                        // Portrait / Landscape Rotate
                        DeXButton(
                            onClick = {
                                val nextLandscape = sessionController.toggleLandscape()
                                if (!isFullscreen) {
                                    windowState.size = if (nextLandscape) {
                                        DpSize(landscapeWidth.dp, landscapeHeight.dp)
                                    } else {
                                        DpSize(420.dp, 840.dp)
                                    }
                                }
                            },
                            style = DeXButtonDefaults.icon.copy(minWidth = 34.dp, minHeight = 34.dp),
                            containerColor = Color.Black.copy(alpha = 0.68f),
                        ) {
                            Icon(
                                painter = painterResource(Res.drawable.ic_fluent_rotate),
                                contentDescription = "Rotate",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp),
                            )
                        }

                        // Fullscreen Toggle
                        DeXButton(
                            onClick = { sessionController.toggleFullscreen() },
                            style = DeXButtonDefaults.compact.copy(minHeight = 34.dp, horizontalPadding = 8.dp),
                            containerColor = Color.Black.copy(alpha = 0.68f),
                        ) {
                            Text(
                                text = if (isFullscreen) "Exit Full" else "Full",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                            )
                        }

                        DeXCloseButton(
                            size = DeXCloseButtonSize.Large,
                            colors = DeXCloseButtonDefaults.glassColors(
                                containerColor = Color.Black.copy(alpha = 0.68f),
                                contentColor = Color.White,
                                hoverContainerColor = Color.Black.copy(alpha = 0.88f),
                            ),
                            contentDescription = "Disconnect",
                            onClick = onClose,
                        )
                    }
                }

                // Bottom Status Toast Overlay (Screenshot / Recording / Audio feedback)
                AnimatedVisibility(
                    visible = statusToast != null,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 18.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color.Black.copy(alpha = 0.78f))
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                    ) {
                        Text(
                            text = statusToast.orEmpty(),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color.White,
                        )
                    }
                }
            }
        }
    }
}
