package com.dexstudios.dex.window.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropSource
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropTransferAction
import androidx.compose.ui.draganddrop.DragAndDropTransferData
import androidx.compose.ui.draganddrop.DragAndDropTransferable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.dexstudios.dex.core.data.DataStorePhotoBackupIndexStorage
import com.dexstudios.dex.core.designsystem.components.FluidSegmentedPicker
import com.dexstudios.dex.core.designsystem.components.SegmentOption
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
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.entitlement.GatedFeature
import com.dexstudios.dex.core.network.ClientEngine
import com.dexstudios.dex.core.network.DiscoveryEngine
import com.dexstudios.dex.core.network.services.PhotoBackupService
import com.dexstudios.dex.core.network.services.PhotoGalleryService
import com.dexstudios.dex.mirror.toImageBitmap
import com.dexstudios.dex.platform.DesktopClipboardBridge
import com.dexstudios.dex.window.DockedWindowStateController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.painterResource
import org.koin.compose.koinInject
import java.awt.Desktop
import java.io.File
import javax.swing.JFileChooser

/**
 * PC Camera Roll & Auto Photo Backup left-drawer panel (Deliverable 5):
 * - Camera Roll grid with album filter chips (`All` / `Camera` / `Screenshots` / albums),
 *   thumbnail previews, full-res lightbox viewer, and native OS drag-out (`FileListTransferable`).
 * - Auto Photo Backup tab (Pro-gated): backup folder chooser, Wi-Fi-only switch, non-destructive
 *   `YYYY/MM` organization info, Backup Now action, live progress & backed-up count.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
fun PhotosPanel(
    controller: DockedWindowStateController? = null,
    onClose: () -> Unit = {},
    modifier: Modifier = Modifier,
    photoGalleryService: PhotoGalleryService = koinInject(),
    photoBackupService: PhotoBackupService = koinInject(),
    featureGate: FeatureGate = koinInject(),
    discoveryEngine: DiscoveryEngine = koinInject(),
    clientEngine: ClientEngine = koinInject(),
    backupIndexStorage: DataStorePhotoBackupIndexStorage = koinInject(),
    clipboardBridge: DesktopClipboardBridge = koinInject(),
) {
    val scope = rememberCoroutineScope()
    val palette = applePalette()
    val photosController = remember(photoGalleryService, photoBackupService, featureGate, discoveryEngine, clientEngine, backupIndexStorage, clipboardBridge) {
        PhotosController(
            photoGalleryService = photoGalleryService,
            photoBackupService = photoBackupService,
            featureGate = featureGate,
            discoveryEngine = discoveryEngine,
            clientEngine = clientEngine,
            backupIndexStorage = backupIndexStorage,
            clipboardBridge = clipboardBridge,
        )
    }

    val activeTab by photosController.activeTab.collectAsState()
    val selectedAlbum by photosController.selectedAlbum.collectAsState()
    val allPhotos by photosController.photos.collectAsState()
    val discoveredAlbums by photosController.albums.collectAsState()
    val thumbnails by photosController.thumbnails.collectAsState()
    val isLoading by photosController.isLoading.collectAsState()
    val lightboxPhoto by photosController.lightboxPhoto.collectAsState()
    val lightboxBytes by photosController.lightboxBytes.collectAsState()
    val isLoadingLightbox by photosController.isLoadingLightbox.collectAsState()
    val backupPrefs by photosController.backupPrefs.collectAsState()
    val backupProgress by photosController.backupProgress.collectAsState()
    val backedUpCount by photosController.backedUpCount.collectAsState()
    val entitlement by photosController.entitlement.collectAsState()
    val statusMessage by photosController.statusMessage.collectAsState()

    val isPro = remember(entitlement) { featureGate.isAllowed(GatedFeature.AUTO_PHOTO_BACKUP) }
    val albumChips = remember(discoveredAlbums) { photosController.albumChips(discoveredAlbums) }
    val filteredPhotos = remember(allPhotos, selectedAlbum) { photosController.filteredPhotos(allPhotos, selectedAlbum) }

    LaunchedEffect(Unit) {
        photosController.refreshBackedUpCount()
        if (allPhotos.isEmpty()) {
            photosController.loadCameraRoll()
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 24.dp, top = 22.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Top Header + Camera Roll / Auto Backup Segmented Switch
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
                            painter = painterResource(DeXIcons.PhotoCamera),
                            contentDescription = "Photos",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(end = 6.dp).size(18.dp),
                        )
                        Text(
                            text = "Photos",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }

                FluidSegmentedPicker(
                    options = listOf(
                        SegmentOption(PhotosPanelTab.CAMERA_ROLL, "Camera Roll"),
                        SegmentOption(PhotosPanelTab.AUTO_BACKUP, if (isPro) "Auto Backup" else "Auto Backup (Pro)"),
                    ),
                    selectedOption = activeTab,
                    onOptionSelected = photosController::selectTab,
                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DeXButton(
                        onClick = { scope.launch { photosController.loadCameraRoll(selectedAlbum) } },
                        style = DeXButtonDefaults.compact.copy(
                            minHeight = 30.dp,
                            horizontalPadding = 10.dp,
                            shadow = DeXButtonShadow.None,
                        ),
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        Text("Refresh", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                    }

                    DeXCloseButton(
                        size = DeXCloseButtonSize.Small,
                        colors = DeXCloseButtonDefaults.subtleColors(),
                        contentDescription = "Close Photos",
                        onClick = onClose,
                    )
                }
            }

            // Status Banner
            AnimatedVisibility(visible = statusMessage != null) {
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
                        text = statusMessage.orEmpty(),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    DeXCloseButton(
                        size = DeXCloseButtonSize.Micro,
                        colors = DeXCloseButtonDefaults.subtleColors(),
                        contentDescription = "Dismiss",
                        onClick = photosController::clearStatusMessage,
                    )
                }
            }

            if (activeTab == PhotosPanelTab.CAMERA_ROLL) {
                // Album filter chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    albumChips.forEach { album ->
                        val selected = album == selectedAlbum
                        DeXButton(
                            onClick = { scope.launch { photosController.loadCameraRoll(album) } },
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
                                text = album,
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                if (isLoading && filteredPhotos.isEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                    }
                } else if (filteredPhotos.isEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                painter = painterResource(DeXIcons.Photo),
                                contentDescription = "No photos",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                                modifier = Modifier.size(48.dp),
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "No phone photos loaded",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = "Connect your phone to view recent photos & drag them straight into desktop apps",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            )
                        }
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 112.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(vertical = 4.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .verticalFadingEdge(topFadeHeight = 14.dp, bottomFadeHeight = 14.dp),
                    ) {
                        items(filteredPhotos, key = { it.mediaId }) { photo ->
                            val thumbBytes = thumbnails[photo.mediaId]?.bytes
                            val thumbBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = thumbBytes) {
                                value = if (thumbBytes != null) {
                                    withContext(Dispatchers.Default) { thumbBytes.toImageBitmap() }
                                } else {
                                    null
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                                    .dragAndDropSource {
                                        val staged = photosController.getOrStageDragFile(photo)
                                        if (staged != null) {
                                            DragAndDropTransferData(
                                                transferable = DragAndDropTransferable(FileListTransferable(listOf(staged))),
                                                supportedActions = listOf(DragAndDropTransferAction.Copy),
                                            )
                                        } else {
                                            null
                                        }
                                    }
                                    .clickable {
                                        scope.launch { photosController.openLightbox(photo) }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                val bmp = thumbBitmap
                                if (bmp != null) {
                                    Image(
                                        bitmap = bmp,
                                        contentDescription = photo.fileName,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    Icon(
                                        painter = painterResource(if (photo.mimeType.startsWith("video/")) DeXIcons.VideoCamera else DeXIcons.Photo),
                                        contentDescription = photo.fileName,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                        modifier = Modifier.size(28.dp),
                                    )
                                }

                                // Bottom caption overlay
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .fillMaxWidth()
                                        .background(Color.Black.copy(alpha = 0.52f))
                                        .padding(horizontal = 6.dp, vertical = 3.dp),
                                ) {
                                    Text(
                                        text = photo.fileName,
                                        fontSize = 10.sp,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                // Auto Photo Backup Tab (Pro-gated)
                val backupRoot = photosController.effectiveBackupRoot(backupPrefs)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (!isPro) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer)
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "DeX Pro Feature — Auto Photo Backup",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                            Text(
                                text = "Upgrade to DeX Pro (\$29 one-time) to automatically copy new phone photos & videos " +
                                    "into non-destructive YYYY/MM folders on your PC with fast BLAKE3 deduplication.",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.9f),
                            )
                        }
                    }

                    // Backup Controls Card
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .frostedSurface(
                                shape = RoundedCornerShape(14.dp),
                                backgroundColor = MaterialTheme.colorScheme.surfaceVariant,
                                opacity = 0.94f,
                            )
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Auto Photo Backup", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                                Text(
                                    text = "Automatically backs up new photos into YYYY/MM folders",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            LiquidToggle(
                                checked = backupPrefs.enabled && isPro,
                                enabled = isPro,
                                onCheckedChange = { enabled -> scope.launch { photosController.setBackupEnabled(enabled) } },
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Wi-Fi Only", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                                Text("Never use mobile data for photo backup", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            LiquidToggle(
                                checked = backupPrefs.wifiOnly,
                                enabled = isPro,
                                onCheckedChange = { wifiOnly -> scope.launch { photosController.setWifiOnly(wifiOnly) } },
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Include Videos", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                                Text("Back up camera videos alongside photos", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            LiquidToggle(
                                checked = backupPrefs.includeVideos,
                                enabled = isPro,
                                onCheckedChange = { include -> scope.launch { photosController.setIncludeVideos(include) } },
                            )
                        }

                        // Backup Root Picker
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Backup Destination Folder", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                            Text(
                                text = backupRoot,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                DeXButton(
                                    onClick = {
                                        scope.launch {
                                            controller?.isModalDialogOpen = true
                                            try {
                                                val chosen = withContext(Dispatchers.IO) {
                                                    val chooser = JFileChooser(backupRoot).apply {
                                                        fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                                                        dialogTitle = "Select Auto Photo Backup Folder"
                                                    }
                                                    if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                                                        chooser.selectedFile?.absolutePath
                                                    } else {
                                                        null
                                                    }
                                                }
                                                if (chosen != null) {
                                                    photosController.setBackupRootDir(chosen)
                                                }
                                            } finally {
                                                controller?.isModalDialogOpen = false
                                            }
                                        }
                                    },
                                    enabled = isPro,
                                    style = DeXButtonDefaults.compact,
                                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                                ) {
                                    Text("Choose Folder", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                                }

                                DeXButton(
                                    onClick = {
                                        scope.launch(Dispatchers.IO) {
                                            runCatching {
                                                val dir = File(backupRoot).apply { mkdirs() }
                                                if (Desktop.isDesktopSupported()) Desktop.getDesktop().open(dir)
                                            }
                                        }
                                    },
                                    style = DeXButtonDefaults.compact,
                                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                                ) {
                                    Text("Open Folder", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                                }

                                DeXButton(
                                    onClick = { scope.launch { photosController.triggerBackupNow() } },
                                    enabled = isPro && !backupProgress.isRunning,
                                    style = DeXButtonDefaults.compact,
                                    containerColor = MaterialTheme.colorScheme.primary,
                                ) {
                                    Text(
                                        text = if (backupProgress.isRunning) "Backing Up..." else "Backup Now",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                    )
                                }
                            }
                        }
                    }

                    // Non-destructive YYYY/MM Info + Live Progress Card
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .frostedSurface(
                                shape = RoundedCornerShape(14.dp),
                                backgroundColor = MaterialTheme.colorScheme.surfaceVariant,
                                opacity = 0.90f,
                            )
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Backed-up Assets",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "$backedUpCount total",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.green.accessible,
                            )
                        }

                        if (backupProgress.totalPlanned > 0 || backupProgress.isRunning) {
                            val ratio = if (backupProgress.totalPlanned > 0) {
                                (backupProgress.completed.toFloat() / backupProgress.totalPlanned.toFloat()).coerceIn(0f, 1f)
                            } else {
                                0f
                            }
                            LinearProgressIndicator(
                                progress = { ratio },
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                            )
                            Text(
                                text = "Completed ${backupProgress.completed}/${backupProgress.totalPlanned} • Skipped ${backupProgress.skipped} duplicates" +
                                    if (backupProgress.failed > 0) " • ${backupProgress.failed} failed" else "",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        Text(
                            text = "Non-destructive YYYY/MM organization: files are saved as <BackupFolder>/YYYY/MM/<filename> " +
                                "with automatic duplicate detection. Deleting a photo on your phone or PC never erases backups.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // Full-Resolution Lightbox Overlay
        AnimatedVisibility(
            visible = lightboxPhoto != null,
            modifier = Modifier.fillMaxSize().zIndex(90f),
        ) {
            val active = lightboxPhoto
            if (active != null) {
                val decodedFull by produceState<ImageBitmap?>(initialValue = null, key1 = lightboxBytes) {
                    value = lightboxBytes?.let { bytes ->
                        withContext(Dispatchers.Default) { bytes.toImageBitmap() }
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.88f))
                        .padding(16.dp),
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = active.fileName,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${formatFileSize(active.size)} • ${active.album ?: "Camera Roll"}",
                                    fontSize = 11.sp,
                                    color = Color.White.copy(alpha = 0.72f),
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                DeXButton(
                                    onClick = { photosController.copyLightboxToClipboard() },
                                    style = DeXButtonDefaults.compact,
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                ) {
                                    Text("Copy", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                                }
                                DeXButton(
                                    onClick = { photosController.saveLightboxToDownloads() },
                                    style = DeXButtonDefaults.compact,
                                    containerColor = MaterialTheme.colorScheme.primary,
                                ) {
                                    Text("Save", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onPrimary)
                                }
                                DeXCloseButton(
                                    size = DeXCloseButtonSize.Small,
                                    colors = DeXCloseButtonDefaults.glassColors(
                                        containerColor = Color.Black.copy(alpha = 0.6f),
                                        contentColor = Color.White,
                                        hoverContainerColor = Color.Black.copy(alpha = 0.85f),
                                    ),
                                    contentDescription = "Close lightbox",
                                    onClick = photosController::closeLightbox,
                                )
                            }
                        }

                        Box(
                            modifier = Modifier.fillMaxWidth().weight(1f).padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            val bmp = decodedFull
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp,
                                    contentDescription = active.fileName,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            if (isLoadingLightbox) {
                                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary, modifier = Modifier.size(30.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}
