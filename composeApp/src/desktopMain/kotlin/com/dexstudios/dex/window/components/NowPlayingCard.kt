package com.dexstudios.dex.window.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import com.dexstudios.dex.core.designsystem.components.glass.frostedSurface
import com.dexstudios.dex.core.designsystem.icons.DeXIcons
import com.dexstudios.dex.core.designsystem.theme.applePalette
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.entitlement.GatedFeature
import com.dexstudios.dex.core.network.DiscoveryEngine
import com.dexstudios.dex.core.network.services.MediaContinuityService
import com.dexstudios.dex.core.protocol.FieldNames
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.koin.compose.koinInject

/**
 * Compact Two-Way Now Playing & "Play on Phone" card (Deliverable 7).
 * Switches cleanly between Phone and PC media, offering Play/Pause, Prev, Next, Seek,
 * Volume, and the Pro-gated "Play on Phone" continuity button.
 */
@Composable
fun NowPlayingCard(
    modifier: Modifier = Modifier,
    mediaContinuityService: MediaContinuityService = koinInject(),
    featureGate: FeatureGate = koinInject(),
    discoveryEngine: DiscoveryEngine = koinInject(),
) {
    val scope = rememberCoroutineScope()
    val palette = applePalette()
    val mediaController = remember(mediaContinuityService, featureGate, discoveryEngine) {
        NowPlayingController(
            mediaContinuityService = mediaContinuityService,
            featureGate = featureGate,
            discoveryEngine = discoveryEngine,
        )
    }

    val selectedSource by mediaController.selectedSource.collectAsState()
    val remoteStates by mediaController.remoteMediaStates.collectAsState()
    val localState by mediaController.localMediaState.collectAsState()
    val activePlayOnPhone by mediaController.activePlayOnPhone.collectAsState()
    val entitlement by mediaController.entitlement.collectAsState()
    val statusMessage by mediaController.statusMessage.collectAsState()

    val hasAnyMedia = remoteStates.isNotEmpty() || localState != null || activePlayOnPhone != null
    val isPro = remember(entitlement) { featureGate.isAllowed(GatedFeature.PLAY_ON_PHONE) }

    // Auto-switch to whichever source actually has live playback when the selected one is empty
    LaunchedEffect(remoteStates, localState) {
        if (selectedSource == MediaSourceTab.PHONE && remoteStates.isEmpty() && localState != null) {
            mediaController.selectSource(MediaSourceTab.PC)
        } else if (selectedSource == MediaSourceTab.PC && localState == null && remoteStates.isNotEmpty()) {
            mediaController.selectSource(MediaSourceTab.PHONE)
        }
    }

    AnimatedVisibility(visible = hasAnyMedia, modifier = modifier) {
        val current = mediaController.currentDisplayedMedia(selectedSource, remoteStates, localState)
        val isPlaying = current?.playbackState == FieldNames.PLAYBACK_PLAYING
        val durationMs = (current?.durationMs ?: 0L).coerceAtLeast(0L)
        val positionMs = (current?.positionMs ?: 0L).coerceIn(0L, durationMs.coerceAtLeast(1L))
        var volumeSlider by remember(current?.volume, selectedSource) {
            mutableFloatStateOf(current?.volume?.coerceIn(0f, 1f) ?: 0.8f)
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp)
                .frostedSurface(
                    shape = RoundedCornerShape(14.dp),
                    backgroundColor = MaterialTheme.colorScheme.surfaceVariant,
                    opacity = 0.94f,
                )
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // Top Row: Source Switcher (Phone | PC) + Play on Phone button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    MediaSourceTab.entries.forEach { tab ->
                        val active = tab == selectedSource
                        DeXButton(
                            onClick = { mediaController.selectSource(tab) },
                            style = DeXButtonDefaults.chip.copy(
                                minHeight = 22.dp,
                                horizontalPadding = 8.dp,
                                verticalPadding = 2.dp,
                                border = BorderStroke(
                                    1.dp,
                                    if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                ),
                            ),
                            containerColor = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface.copy(alpha = 0.5f),
                        ) {
                            Text(
                                text = tab.label,
                                fontSize = 10.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                if (activePlayOnPhone != null) {
                    DeXButton(
                        onClick = mediaController::stopPlayOnPhone,
                        style = DeXButtonDefaults.compact.copy(
                            minHeight = 22.dp,
                            horizontalPadding = 7.dp,
                            verticalPadding = 0.dp,
                            shadow = DeXButtonShadow.None,
                        ),
                        containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f),
                    ) {
                        Text("Stop Phone", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                    }
                } else {
                    DeXButton(
                        onClick = { scope.launch { mediaController.triggerPlayOnPhone() } },
                        style = DeXButtonDefaults.compact.copy(
                            minHeight = 22.dp,
                            horizontalPadding = 7.dp,
                            verticalPadding = 0.dp,
                            shadow = DeXButtonShadow.None,
                        ),
                        containerColor = if (isPro) MaterialTheme.colorScheme.primaryContainer else palette.indigo.default.copy(alpha = 0.14f),
                    ) {
                        Icon(
                            painter = painterResource(DeXIcons.Smartphone),
                            contentDescription = "Play on Phone",
                            tint = if (isPro) MaterialTheme.colorScheme.onPrimaryContainer else palette.indigo.accessible,
                            modifier = Modifier.size(11.dp),
                        )
                        Text(
                            text = if (isPro) "Play on Phone" else "Play on Phone • Pro",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isPro) MaterialTheme.colorScheme.onPrimaryContainer else palette.indigo.accessible,
                        )
                    }
                }
            }

            // Track Metadata + Transport Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(DeXIcons.MusicNote),
                        contentDescription = "Now Playing",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(15.dp),
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = current?.title?.takeIf { it.isNotBlank() } ?: "Nothing playing",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val sub = listOfNotNull(
                        current?.artist?.takeIf { it.isNotBlank() },
                        current?.appName?.takeIf { it.isNotBlank() },
                    ).joinToString(" • ").ifBlank { selectedSource.label }
                    Text(
                        text = sub,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    DeXButton(
                        onClick = { scope.launch { mediaController.previousTrack() } },
                        style = DeXButtonDefaults.icon.copy(minWidth = 26.dp, minHeight = 26.dp, shadow = DeXButtonShadow.None),
                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                    ) {
                        Text("⏮", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurface)
                    }

                    DeXButton(
                        onClick = { scope.launch { mediaController.togglePlayPause() } },
                        style = DeXButtonDefaults.icon.copy(minWidth = 30.dp, minHeight = 30.dp, shadow = DeXButtonShadow.None),
                        containerColor = MaterialTheme.colorScheme.primary,
                    ) {
                        Icon(
                            painter = painterResource(if (isPlaying) DeXIcons.Pause else DeXIcons.PlayArrow),
                            contentDescription = if (isPlaying) "Pause" else "Play",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(14.dp),
                        )
                    }

                    DeXButton(
                        onClick = { scope.launch { mediaController.nextTrack() } },
                        style = DeXButtonDefaults.icon.copy(minWidth = 26.dp, minHeight = 26.dp, shadow = DeXButtonShadow.None),
                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                    ) {
                        Text("⏭", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurface)
                    }
                }
            }

            // Seek Bar (when duration > 0)
            if (durationMs > 0L) {
                Slider(
                    value = (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f),
                    onValueChange = { fraction ->
                        scope.launch { mediaController.seekTo((fraction * durationMs).toLong()) }
                    },
                    enabled = current?.canSeek == true || durationMs > 0L,
                    colors = SliderDefaults.colors(
                        thumbColor = MaterialTheme.colorScheme.primary,
                        activeTrackColor = MaterialTheme.colorScheme.primary,
                    ),
                    modifier = Modifier.fillMaxWidth().height(16.dp),
                )
            }

            // Compact Volume Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("Vol", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Slider(
                    value = volumeSlider,
                    onValueChange = { next -> volumeSlider = next },
                    onValueChangeFinished = { scope.launch { mediaController.setVolume(volumeSlider) } },
                    colors = SliderDefaults.colors(
                        thumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        activeTrackColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                    modifier = Modifier.weight(1f).height(14.dp),
                )
                Text("${(volumeSlider * 100).toInt()}%", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            if (!statusMessage.isNullOrBlank()) {
                Text(
                    text = statusMessage.orEmpty(),
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
