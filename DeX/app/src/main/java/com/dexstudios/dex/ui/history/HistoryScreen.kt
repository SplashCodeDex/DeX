package com.dexstudios.dex.ui.history

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Size
import com.dexstudios.dex.R
import com.dexstudios.dex.core.data.HandoffHistoryStore
import com.dexstudios.dex.core.designsystem.components.bubbleFluidity
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButton
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButtonDefaults
import com.dexstudios.dex.core.designsystem.components.glass.LiquidGlassIconButton
import com.dexstudios.dex.core.designsystem.components.glass.LiquidGlassPresets
import com.dexstudios.dex.core.designsystem.components.island.DynamicFluidityConfig
import com.dexstudios.dex.core.designsystem.components.overlay.ConfirmationDialog
import com.dexstudios.dex.core.designsystem.icons.DeXIcons
import com.dexstudios.dex.core.domain.clipboard.ClipboardHistoryItem
import com.dexstudios.dex.core.domain.clipboard.SmartContextChip
import com.dexstudios.dex.core.domain.handoff.HandoffParseResult
import com.dexstudios.dex.core.domain.handoff.HandoffParser
import com.dexstudios.dex.core.domain.timeline.TimelineDirection
import com.dexstudios.dex.core.domain.timeline.TimelineEntry
import com.dexstudios.dex.core.domain.timeline.TimelineEntryType
import com.dexstudios.dex.core.domain.timeline.TimelineFilter
import com.dexstudios.dex.core.network.services.ClipboardHubService
import com.dexstudios.dex.core.network.storage.TimelineRepository
import com.dexstudios.dex.network.ClipboardSyncManager
import com.dexstudios.dex.network.HandoffLauncher
import com.dexstudios.dex.network.SafStorage
import com.dexstudios.dex.network.TransferHistory
import com.dexstudios.dex.network.TransferRecord
import com.dexstudios.dex.ui.util.Formatters
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.koin.compose.koinInject

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(modifier: Modifier = Modifier, listState: LazyListState = rememberLazyListState()) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val timelineRepository: TimelineRepository = koinInject()
    val clipboardHubService: ClipboardHubService = koinInject()
    val handoffLauncher: HandoffLauncher = koinInject()
    val handoffStore: HandoffHistoryStore = koinInject()

    val allTransfers by TransferHistory.items.collectAsStateWithLifecycle()
    val allClips by clipboardHubService.items.collectAsStateWithLifecycle()
    val allHandoffs by handoffStore.records.collectAsStateWithLifecycle()

    val search = HistoryState.searchQuery
    val categoryFilter = HistoryState.categoryFilter
    val deviceFilter = HistoryState.deviceFilter
    val dirFilter = HistoryState.directionFilter
    val typeFilter = HistoryState.typeFilter
    val sortOrder = HistoryState.sortOrder
    val viewMode = HistoryState.viewMode
    val isFilterVisible = HistoryState.isFilterVisible
    val isSearchExpanded = HistoryState.isSearchExpanded

    LaunchedEffect(search, categoryFilter, dirFilter, deviceFilter) {
        timelineRepository.setFilter(
            TimelineFilterHelper.toTimelineFilter(
                category = categoryFilter,
                direction = dirFilter,
                deviceFingerprint = deviceFilter,
                query = search,
            ),
        )
    }

    val rawGroups by timelineRepository.timelineGroups.collectAsStateWithLifecycle(initialValue = emptyList())
    val groupedItems = remember(rawGroups, typeFilter, sortOrder) {
        TimelineFilterHelper.applyExtraFiltersAndSort(
            groups = rawGroups,
            typeFilter = typeFilter,
            sortOrder = sortOrder,
            fileTypeClassifier = ::getHistoryType,
        )
    }
    val visibleEntries = remember(groupedItems) { groupedItems.flatMap { it.entries } }

    val availableDevices = remember(allTransfers, allClips, allHandoffs) {
        TimelineFilterHelper.extractDeviceChips(timelineRepository.query(TimelineFilter()))
    }
    val transferById = remember(allTransfers) { allTransfers.associateBy { it.id } }
    val clipById = remember(allClips) { allClips.associateBy { it.id } }

    var showClearConfirm by remember { mutableStateOf(false) }
    var selectedIds by rememberSaveable { mutableStateOf(setOf<String>()) }
    val selectionActive = selectedIds.isNotEmpty()
    var showBulkDeleteConfirm by remember { mutableStateOf(false) }
    var lightboxRecord by remember { mutableStateOf<TransferRecord?>(null) }

    LaunchedEffect(Unit) {
        TransferHistory.refresh(context)
    }

    val contentBackdrop = rememberLayerBackdrop()
    val navBarInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val statusBarHeight = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    val gridState = rememberLazyGridState()

    val scrollOffset by remember(viewMode) {
        derivedStateOf {
            val index = if (viewMode == HistoryViewMode.LIST) listState.firstVisibleItemIndex else gridState.firstVisibleItemIndex
            val offset = if (viewMode == HistoryViewMode.LIST) listState.firstVisibleItemScrollOffset else gridState.firstVisibleItemScrollOffset
            if (index == 0) {
                offset.toFloat()
            } else {
                500f
            }
        }
    }
    val collapseThreshold = 200f

    fun entrySelectionKey(entry: TimelineEntry): String = "${entry.type.name}:${entry.id}"

    fun deleteEntry(entry: TimelineEntry) {
        when (entry.type) {
            TimelineEntryType.TRANSFER -> scope.launch {
                withContext(Dispatchers.IO) { TransferHistory.delete(context, entry.id) }
            }

            TimelineEntryType.CLIPBOARD -> scope.launch { clipboardHubService.delete(entry.id) }

            TimelineEntryType.HANDOFF -> scope.launch { handoffStore.delete(entry.id) }
        }
    }

    fun openTimelineEntry(entry: TimelineEntry) {
        when (entry.type) {
            TimelineEntryType.TRANSFER -> {
                val record = transferById[entry.id] ?: entry.toTransferRecordFallback()
                openRecord(context, record, onShowLightbox = { lightboxRecord = record })
            }

            TimelineEntryType.CLIPBOARD -> {
                val clip = clipById[entry.id]
                val text = clip?.text ?: entry.title.takeIf { it.isNotBlank() }
                if (!text.isNullOrBlank()) {
                    ClipboardSyncManager.applyRemoteText(context, text)
                    Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
                }
            }

            TimelineEntryType.HANDOFF -> {
                val url = entry.actionUri ?: entry.subtitle
                val parsed = HandoffParser.parse(url, title = entry.title)
                if (parsed !is HandoffParseResult.Valid || !handoffLauncher.launch(parsed.handoff)) {
                    Toast.makeText(context, "Cannot open link", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(24.dp)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(contentBackdrop),
        ) {
            // Dynamic Header
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        translationY = -scrollOffset * 0.5f
                        val factor = (scrollOffset / collapseThreshold).coerceIn(0f, 1f)
                        alpha = 1f - factor
                    }
                    .padding(top = statusBarHeight + 84.dp)
                    .zIndex(2f),
            ) {
                if (selectionActive) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            LiquidGlassIconButton(
                                onClick = { selectedIds = emptySet() },
                                width = 44.dp,
                                height = 44.dp,
                                backdrop = contentBackdrop,
                                config = LiquidGlassPresets.IconButton,
                            ) {
                                Icon(painterResource(DeXIcons.Close), contentDescription = "Cancel")
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "${selectedIds.size} Selected",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Row {
                            LiquidGlassIconButton(
                                onClick = {
                                    val allKeys = visibleEntries.map(::entrySelectionKey).toSet()
                                    selectedIds = if (selectedIds.size == allKeys.size) emptySet() else allKeys
                                },
                                width = 44.dp,
                                height = 44.dp,
                                backdrop = contentBackdrop,
                                config = LiquidGlassPresets.IconButton,
                            ) {
                                Icon(painterResource(if (selectedIds.size == visibleEntries.size) DeXIcons.CheckCircle else DeXIcons.CheckCircleOutlined), null)
                            }
                            LiquidGlassIconButton(
                                onClick = { showBulkDeleteConfirm = true },
                                width = 44.dp,
                                height = 44.dp,
                                backdrop = contentBackdrop,
                                config = LiquidGlassPresets.IconButton,
                            ) {
                                Icon(painterResource(DeXIcons.Delete), null, tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 24.dp, end = 16.dp, bottom = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.history_title),
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        if (!isSearchExpanded) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                DeXButton(
                                    onClick = { HistoryState.isFilterVisible = !isFilterVisible },
                                    style = DeXButtonDefaults.flatIcon,
                                    containerColor = Color.Transparent,
                                    hoverContainerColor = Color.Transparent,
                                ) {
                                    Icon(
                                        painterResource(DeXIcons.FilterList),
                                        null,
                                        tint = if (isFilterVisible) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                                DeXButton(
                                    onClick = {
                                        HistoryState.viewMode = if (viewMode == HistoryViewMode.LIST) HistoryViewMode.GRID else HistoryViewMode.LIST
                                    },
                                    style = DeXButtonDefaults.flatIcon,
                                    containerColor = Color.Transparent,
                                    hoverContainerColor = Color.Transparent,
                                ) {
                                    Icon(
                                        painterResource(
                                            if (viewMode == HistoryViewMode.LIST) {
                                                DeXIcons.GridView
                                            } else {
                                                DeXIcons.ViewList
                                            },
                                        ),
                                        null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                                var showMoreMenu by remember { mutableStateOf(false) }
                                Box {
                                    DeXButton(
                                        onClick = { showMoreMenu = true },
                                        style = DeXButtonDefaults.flatIcon,
                                        containerColor = Color.Transparent,
                                        hoverContainerColor = Color.Transparent,
                                    ) {
                                        Icon(painterResource(DeXIcons.MoreVert), null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                                    }
                                    DropdownMenu(expanded = showMoreMenu, onDismissRequest = { showMoreMenu = false }) {
                                        var showSortSubmenu by remember { mutableStateOf(false) }
                                        DropdownMenuItem(
                                            text = { Text("Sort by...") },
                                            onClick = { showSortSubmenu = true },
                                            leadingIcon = { Icon(painterResource(DeXIcons.Sort), null, modifier = Modifier.size(18.dp)) },
                                            trailingIcon = { Icon(painterResource(DeXIcons.ExpandMore), null, modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = -90f }) },
                                        )
                                        if (visibleEntries.isNotEmpty()) {
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.history_clear_all)) },
                                                onClick = {
                                                    showClearConfirm = true
                                                    showMoreMenu = false
                                                },
                                                leadingIcon = { Icon(painterResource(DeXIcons.Delete), null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error) },
                                            )
                                        }

                                        DropdownMenu(expanded = showSortSubmenu, onDismissRequest = { showSortSubmenu = false }) {
                                            HistorySort.entries.forEach { order ->
                                                DropdownMenuItem(
                                                    text = {
                                                        Text(
                                                            when (order) {
                                                                HistorySort.DATE_DESC -> "Newest"
                                                                HistorySort.SIZE_DESC -> "Largest"
                                                                HistorySort.NAME_ASC -> "A-Z"
                                                            },
                                                        )
                                                    },
                                                    onClick = {
                                                        HistoryState.sortOrder = order
                                                        showSortSubmenu = false
                                                        showMoreMenu = false
                                                    },
                                                    leadingIcon = { if (sortOrder == order) Icon(painterResource(DeXIcons.Check), null, modifier = Modifier.size(18.dp)) },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Primary Unified Timeline Category Chips (All / Files / Clips / Links)
                    if (!isSearchExpanded) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 20.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TimelineCategoryFilter.entries.forEach { category ->
                                HistoryFilterChip(
                                    label = category.label,
                                    selected = categoryFilter == category,
                                    onClick = { HistoryState.categoryFilter = category },
                                )
                            }
                        }
                    }

                    // Expandable Secondary Filter Chips (Direction + Devices + File Types)
                    AnimatedVisibility(
                        visible = isFilterVisible && !isSearchExpanded,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut(),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 20.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                HistoryDirection.entries.forEach { dir ->
                                    HistoryFilterChip(
                                        label = dir.name.lowercase().replaceFirstChar { it.uppercase() },
                                        selected = dirFilter == dir,
                                        onClick = { HistoryState.directionFilter = dir },
                                    )
                                }
                                if (categoryFilter == TimelineCategoryFilter.ALL || categoryFilter == TimelineCategoryFilter.FILES) {
                                    Box(
                                        modifier = Modifier
                                            .height(16.dp)
                                            .width(1.dp)
                                            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                            .align(Alignment.CenterVertically),
                                    )
                                    HistoryType.entries.forEach { type ->
                                        HistoryFilterChip(
                                            label = type.name.lowercase().replaceFirstChar { it.uppercase() },
                                            selected = typeFilter == type,
                                            onClick = { HistoryState.typeFilter = type },
                                        )
                                    }
                                }
                            }

                            if (availableDevices.isNotEmpty()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState())
                                        .padding(horizontal = 20.dp, vertical = 2.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    HistoryFilterChip(
                                        label = "All Devices",
                                        selected = deviceFilter == null,
                                        onClick = { HistoryState.deviceFilter = null },
                                    )
                                    availableDevices.forEach { (fp, alias) ->
                                        HistoryFilterChip(
                                            label = alias,
                                            selected = deviceFilter == fp,
                                            onClick = {
                                                HistoryState.deviceFilter = if (deviceFilter == fp) null else fp
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (visibleEntries.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 32.dp)) {
                        Icon(painterResource(DeXIcons.History), null, modifier = Modifier.size(80.dp).graphicsLayer { alpha = 0.2f }, tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = if (search.isNotBlank()) "No matching timeline items" else stringResource(R.string.history_empty),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else {
                val topContentPad = if (isFilterVisible && !isSearchExpanded) statusBarHeight + 250.dp else statusBarHeight + 204.dp
                if (viewMode == HistoryViewMode.LIST) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = topContentPad, bottom = 88.dp - navBarInset),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        groupedItems.forEach { group ->
                            stickyHeader(key = group.label) {
                                Box(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp, horizontal = 8.dp)) {
                                    Text(
                                        text = group.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                            items(
                                items = group.entries,
                                key = { "${it.type.name}:${it.id}" },
                                contentType = { it.type.name },
                            ) { entry ->
                                val selKey = entrySelectionKey(entry)
                                val isSelected = selectedIds.contains(selKey)
                                val record = if (entry.type == TimelineEntryType.TRANSFER) {
                                    transferById[entry.id] ?: entry.toTransferRecordFallback()
                                } else {
                                    null
                                }
                                val clip = if (entry.type == TimelineEntryType.CLIPBOARD) clipById[entry.id] else null

                                var showItemMenu by remember { mutableStateOf(false) }

                                @Suppress("DEPRECATION")
                                val dismissState = rememberSwipeToDismissBoxState(
                                    confirmValueChange = { value ->
                                        if (value == SwipeToDismissBoxValue.EndToStart) {
                                            deleteEntry(entry)
                                            true
                                        } else if (value == SwipeToDismissBoxValue.StartToEnd && record != null) {
                                            val uri = record.uri?.toUri()
                                            if (uri != null) {
                                                shareUri(context, uri)
                                            }
                                            false
                                        } else {
                                            false
                                        }
                                    },
                                )

                                SwipeToDismissBox(
                                    state = dismissState,
                                    backgroundContent = {
                                        val color = when (dismissState.dismissDirection) {
                                            SwipeToDismissBoxValue.StartToEnd -> if (record != null) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f) else Color.Transparent
                                            SwipeToDismissBoxValue.EndToStart -> MaterialTheme.colorScheme.error.copy(alpha = 0.2f)
                                            else -> Color.Transparent
                                        }
                                        val alignment = when (dismissState.dismissDirection) {
                                            SwipeToDismissBoxValue.StartToEnd -> Alignment.CenterStart
                                            SwipeToDismissBoxValue.EndToStart -> Alignment.CenterEnd
                                            else -> Alignment.Center
                                        }
                                        val icon = when (dismissState.dismissDirection) {
                                            SwipeToDismissBoxValue.StartToEnd -> if (record != null) DeXIcons.IosShare else null
                                            SwipeToDismissBoxValue.EndToStart -> DeXIcons.Delete
                                            else -> null
                                        }
                                        Box(
                                            modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp)).background(color).padding(horizontal = 24.dp),
                                            contentAlignment = alignment,
                                        ) {
                                            icon?.let {
                                                Icon(
                                                    painterResource(it),
                                                    null,
                                                    tint = if (alignment == Alignment.CenterStart) {
                                                        MaterialTheme.colorScheme.primary
                                                    } else {
                                                        MaterialTheme.colorScheme.error
                                                    },
                                                )
                                            }
                                        }
                                    },
                                    modifier = Modifier.animateItem(),
                                ) {
                                    when (entry.type) {
                                        TimelineEntryType.TRANSFER -> {
                                            val rec = record!!
                                            HistoryRow(
                                                record = rec,
                                                isSelected = isSelected,
                                                isSelectionMode = selectionActive,
                                                onClick = {
                                                    if (selectionActive) {
                                                        selectedIds = if (isSelected) selectedIds - selKey else selectedIds + selKey
                                                    } else {
                                                        openRecord(context, rec, onShowLightbox = { lightboxRecord = rec })
                                                    }
                                                },
                                                onLongClick = {
                                                    if (!selectionActive) selectedIds = setOf(selKey) else showItemMenu = true
                                                },
                                                onThumbnailClick = { lightboxRecord = rec },
                                            )
                                        }

                                        TimelineEntryType.CLIPBOARD -> {
                                            TimelineClipboardRow(
                                                entry = entry,
                                                clip = clip,
                                                isSelected = isSelected,
                                                isSelectionMode = selectionActive,
                                                onClick = {
                                                    if (selectionActive) {
                                                        selectedIds = if (isSelected) selectedIds - selKey else selectedIds + selKey
                                                    } else {
                                                        openTimelineEntry(entry)
                                                    }
                                                },
                                                onLongClick = {
                                                    if (!selectionActive) selectedIds = setOf(selKey) else showItemMenu = true
                                                },
                                                onChipClick = { chip ->
                                                    if (!handoffLauncher.launchSmartChip(chip)) {
                                                        Toast.makeText(context, "Unable to open ${chip.label}", Toast.LENGTH_SHORT).show()
                                                    }
                                                },
                                            )
                                        }

                                        TimelineEntryType.HANDOFF -> {
                                            TimelineHandoffRow(
                                                entry = entry,
                                                onClick = {
                                                    if (selectionActive) {
                                                        selectedIds = if (isSelected) selectedIds - selKey else selectedIds + selKey
                                                    } else {
                                                        openTimelineEntry(entry)
                                                    }
                                                },
                                            )
                                        }
                                    }
                                }

                                if (showItemMenu && record != null) {
                                    DropdownMenu(expanded = showItemMenu, onDismissRequest = { showItemMenu = false }) {
                                        DropdownMenuItem(
                                            text = { Text("Delete") },
                                            onClick = {
                                                scope.launch { withContext(Dispatchers.IO) { TransferHistory.delete(context, record.id) } }
                                                showItemMenu = false
                                            },
                                            leadingIcon = { Icon(painterResource(DeXIcons.Close), null, modifier = Modifier.size(18.dp)) },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Share") },
                                            onClick = {
                                                record.uri?.toUri()?.let { shareUri(context, it) }
                                                showItemMenu = false
                                            },
                                            leadingIcon = { Icon(painterResource(DeXIcons.IosShare), null, modifier = Modifier.size(18.dp)) },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Open Folder") },
                                            onClick = {
                                                record.uri?.toUri()?.let { openFolderOf(context, it) }
                                                showItemMenu = false
                                            },
                                            leadingIcon = { Icon(painterResource(DeXIcons.Folder), null, modifier = Modifier.size(18.dp)) },
                                        )
                                    }
                                } else if (showItemMenu && clip != null) {
                                    DropdownMenu(expanded = showItemMenu, onDismissRequest = { showItemMenu = false }) {
                                        DropdownMenuItem(
                                            text = { Text("Copy") },
                                            onClick = {
                                                openTimelineEntry(entry)
                                                showItemMenu = false
                                            },
                                            leadingIcon = { Icon(painterResource(DeXIcons.Clipboard), null, modifier = Modifier.size(18.dp)) },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Delete") },
                                            onClick = {
                                                deleteEntry(entry)
                                                showItemMenu = false
                                            },
                                            leadingIcon = { Icon(painterResource(DeXIcons.Close), null, modifier = Modifier.size(18.dp)) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 120.dp),
                        state = gridState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = topContentPad, bottom = 88.dp - navBarInset),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        groupedItems.forEach { group ->
                            item(key = "grid_header_${group.label}", span = { GridItemSpan(maxLineSpan) }) {
                                Box(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp, horizontal = 8.dp)) {
                                    Text(
                                        text = group.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                            items(
                                items = group.entries,
                                key = { "grid:${it.type.name}:${it.id}" },
                                contentType = { "grid_${it.type.name}" },
                            ) { entry ->
                                val selKey = entrySelectionKey(entry)
                                val isSelected = selectedIds.contains(selKey)
                                when (entry.type) {
                                    TimelineEntryType.TRANSFER -> {
                                        val rec = transferById[entry.id] ?: entry.toTransferRecordFallback()
                                        HistoryGridItem(
                                            record = rec,
                                            isSelected = isSelected,
                                            isSelectionMode = selectionActive,
                                            onClick = {
                                                if (selectionActive) {
                                                    selectedIds = if (isSelected) selectedIds - selKey else selectedIds + selKey
                                                } else {
                                                    openRecord(context, rec, onShowLightbox = { lightboxRecord = rec })
                                                }
                                            },
                                            onLongClick = {
                                                if (!selectionActive) selectedIds = setOf(selKey)
                                            },
                                        )
                                    }

                                    TimelineEntryType.CLIPBOARD, TimelineEntryType.HANDOFF -> {
                                        TimelineTextGridItem(
                                            entry = entry,
                                            isSelected = isSelected,
                                            onClick = {
                                                if (selectionActive) {
                                                    selectedIds = if (isSelected) selectedIds - selKey else selectedIds + selKey
                                                } else {
                                                    openTimelineEntry(entry)
                                                }
                                            },
                                            onLongClick = {
                                                if (!selectionActive) selectedIds = setOf(selKey)
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (showClearConfirm) {
            ConfirmationDialog(
                title = stringResource(R.string.history_clear_confirm_title),
                message = stringResource(R.string.history_clear_confirm_desc),
                confirmButtonText = stringResource(R.string.history_clear_all),
                cancelButtonText = stringResource(R.string.cancel),
                isDestructive = true,
                onConfirm = {
                    scope.launch {
                        withContext(Dispatchers.IO) { TransferHistory.clear(context) }
                        clipboardHubService.clearAll(keepPinned = true)
                        handoffStore.clear()
                    }
                    showClearConfirm = false
                },
                onCancel = { showClearConfirm = false },
            )
        }

        if (showBulkDeleteConfirm) {
            ConfirmationDialog(
                title = "Delete ${selectedIds.size} records?",
                message = "This will permanently remove these records from your timeline.",
                confirmButtonText = "Delete",
                cancelButtonText = stringResource(R.string.cancel),
                isDestructive = true,
                onConfirm = {
                    val toDelete = selectedIds.toSet()
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            toDelete.forEach { key ->
                                val sep = key.indexOf(':')
                                if (sep <= 0) return@forEach
                                val typeName = key.substring(0, sep)
                                val id = key.substring(sep + 1)
                                when (typeName) {
                                    TimelineEntryType.TRANSFER.name -> TransferHistory.delete(context, id)
                                    TimelineEntryType.CLIPBOARD.name -> clipboardHubService.delete(id)
                                    TimelineEntryType.HANDOFF.name -> handoffStore.delete(id)
                                }
                            }
                        }
                    }
                    selectedIds = emptySet()
                    showBulkDeleteConfirm = false
                },
                onCancel = { showBulkDeleteConfirm = false },
            )
        }

        lightboxRecord?.let {
            HistoryLightbox(
                record = it,
                onDismiss = { lightboxRecord = null },
                backdrop = contentBackdrop,
            )
        }
    }
}

private fun TimelineEntry.toTransferRecordFallback(): TransferRecord = TransferRecord(
    id = id,
    name = title,
    size = byteSize ?: 0L,
    timestamp = timestampMillis,
    direction = when (direction) {
        TimelineDirection.SENT -> "sent"
        TimelineDirection.RECEIVED -> "received"
        TimelineDirection.LOCAL -> "local"
    },
    uri = payloadRef,
    peerDevice = deviceAlias.ifBlank { null },
    status = subtitle.ifBlank { "success" },
)

private fun shareUri(context: Context, uri: Uri) {
    runCatching {
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull() ?: "application/octet-stream"
        val intent = Intent(Intent.ACTION_SEND).apply {
            setDataAndType(uri, mime)
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(
            Intent.createChooser(intent, "Share file").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
    }.onFailure {
        Toast.makeText(context, "Unable to share file", Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun HistoryFilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val rimColor = if (selected) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
    }
    val style = remember(selected, rimColor) {
        DeXButtonDefaults.chip.copy(border = BorderStroke(1.dp, rimColor))
    }

    DeXButton(
        onClick = onClick,
        style = style,
        containerColor = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent,
        hoverContainerColor = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun TimelineClipboardRow(
    entry: TimelineEntry,
    clip: ClipboardHistoryItem?,
    isSelected: Boolean,
    isSelectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onChipClick: (SmartContextChip) -> Unit,
) {
    val chips = clip?.chips.orEmpty()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(
                if (isSelected) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                } else {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                },
            )
            .bubbleFluidity(targetScale = 0.98f, pullFactor = DynamicFluidityConfig.PULL_FACTOR)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isSelectionMode) {
                Icon(
                    painter = painterResource(if (isSelected) DeXIcons.CheckCircle else DeXIcons.CheckCircleOutlined),
                    contentDescription = null,
                    tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(end = 12.dp).size(20.dp),
                )
            }
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(DeXIcons.Clipboard),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val sub = listOfNotNull(
                    "Clipboard",
                    entry.deviceAlias.takeIf { it.isNotBlank() },
                    if (clip?.pinned == true) "Pinned" else null,
                ).joinToString(" · ")
                Text(
                    text = sub,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (chips.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                chips.forEach { chip ->
                    DeXButton(
                        onClick = { onChipClick(chip) },
                        style = DeXButtonDefaults.compact,
                        containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    ) {
                        Text(
                            text = chip.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TimelineHandoffRow(entry: TimelineEntry, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .bubbleFluidity(targetScale = 0.98f, pullFactor = DynamicFluidityConfig.PULL_FACTOR)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(DeXIcons.Send),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = listOfNotNull(
                    "Handoff",
                    entry.deviceAlias.takeIf { it.isNotBlank() },
                    entry.subtitle.takeIf { it.isNotBlank() && it != entry.title },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = "Open",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

@Composable
private fun TimelineTextGridItem(entry: TimelineEntry, isSelected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val isClip = entry.type == TimelineEntryType.CLIPBOARD
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(
                if (isSelected) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                } else {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                },
            )
            .bubbleFluidity(targetScale = 0.95f, pullFactor = DynamicFluidityConfig.PULL_FACTOR)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .aspectRatio(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(if (isClip) DeXIcons.Clipboard else DeXIcons.Send),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(30.dp),
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = entry.title,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Text(
            text = if (isClip) "Clip" else "Handoff",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

@Composable
private fun HistoryRow(record: TransferRecord, isSelected: Boolean = false, isSelectionMode: Boolean = false, onClick: () -> Unit, onLongClick: () -> Unit, onThumbnailClick: () -> Unit) {
    val isSent = record.direction == "sent"
    val fileIcon = remember(record.name) { getFileIcon(record.name) }
    val type = remember(record.name) { getHistoryType(record.name) }
    val hasThumbnail = (type == HistoryType.IMAGES || type == HistoryType.VIDEOS) && record.uri != null
    val isFailed = record.status != "success" && record.status != "File" && record.status.isNotBlank()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(
                if (isSelected) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                } else if (isFailed) {
                    MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.2f)
                } else {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                },
            )
            .graphicsLayer { alpha = if (isFailed && !isSelected) 0.6f else 1f }
            .bubbleFluidity(targetScale = 0.98f, pullFactor = DynamicFluidityConfig.PULL_FACTOR)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isSelectionMode) {
            Icon(
                painter = painterResource(if (isSelected) DeXIcons.CheckCircle else DeXIcons.CheckCircleOutlined),
                contentDescription = null,
                tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(end = 12.dp).size(20.dp),
            )
        }
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(
                    if (isFailed) {
                        MaterialTheme.colorScheme.error.copy(alpha = 0.12f)
                    } else if (isSent) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)
                    },
                )
                .clickable(enabled = hasThumbnail, onClick = onThumbnailClick),
            contentAlignment = Alignment.Center,
        ) {
            if (hasThumbnail) {
                val context = LocalContext.current
                val errorPainter = painterResource(fileIcon)
                val imageRequest = remember(record.uri, context) {
                    ImageRequest.Builder(context)
                        .data(record.uri)
                        .size(Size(192, 192))
                        .crossfade(true)
                        .build()
                }
                AsyncImage(
                    model = imageRequest,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                    error = errorPainter,
                )
                if (isFailed) {
                    Box(modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.error))
                }
            } else {
                Icon(
                    painter = painterResource(fileIcon),
                    contentDescription = null,
                    tint = if (isFailed) {
                        MaterialTheme.colorScheme.error
                    } else if (isSent) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    },
                    modifier = Modifier.size(20.dp),
                )
            }
            Icon(
                painter = painterResource(if (isSent) DeXIcons.FileUpload else DeXIcons.FileDownload),
                contentDescription = null,
                tint = (if (isSent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary).copy(alpha = 0.5f),
                modifier = Modifier.align(Alignment.BottomEnd).padding(2.dp).size(10.dp),
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = record.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (isFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            val subText = buildString {
                append(Formatters.formatBytes(record.size))
                record.peerDevice?.let {
                    append(" · ")
                    append(it)
                }
            }
            Text(
                text = subText,
                style = MaterialTheme.typography.bodySmall,
                color = if (isFailed) MaterialTheme.colorScheme.error.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (isFailed) {
            Text(
                text = record.status.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
    }
}

@Composable
private fun HistoryGridItem(record: TransferRecord, isSelected: Boolean = false, isSelectionMode: Boolean = false, onClick: () -> Unit, onLongClick: () -> Unit) {
    val isSent = record.direction == "sent"
    val fileIcon = remember(record.name) { getFileIcon(record.name) }
    val type = remember(record.name) { getHistoryType(record.name) }
    val hasThumbnail = (type == HistoryType.IMAGES || type == HistoryType.VIDEOS) && record.uri != null
    val isFailed = record.status != "success" && record.status != "File" && record.status.isNotBlank()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(
                if (isSelected) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                } else if (isFailed) {
                    MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.2f)
                } else {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                },
            )
            .graphicsLayer { alpha = if (isFailed && !isSelected) 0.6f else 1f }
            .bubbleFluidity(targetScale = 0.95f, pullFactor = DynamicFluidityConfig.PULL_FACTOR)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .aspectRatio(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(
                    if (isFailed) {
                        MaterialTheme.colorScheme.error.copy(alpha = 0.12f)
                    } else if (isSent) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (hasThumbnail) {
                val context = LocalContext.current
                val errorPainter = painterResource(fileIcon)
                val imageRequest = remember(record.uri, context) {
                    ImageRequest.Builder(context)
                        .data(record.uri)
                        .size(Size(384, 384))
                        .crossfade(true)
                        .build()
                }
                AsyncImage(
                    model = imageRequest,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                    error = errorPainter,
                )
            } else {
                Icon(
                    painter = painterResource(fileIcon),
                    contentDescription = null,
                    tint = if (isFailed) {
                        MaterialTheme.colorScheme.error
                    } else if (isSent) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    },
                    modifier = Modifier.size(32.dp),
                )
            }

            if (isSelectionMode) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp)
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.8f))
                        .border(1.dp, if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isSelected) {
                        Icon(painterResource(DeXIcons.Check), null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }

            Icon(
                painter = painterResource(if (isSent) DeXIcons.FileUpload else DeXIcons.FileDownload),
                contentDescription = null,
                tint = (if (isSent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary).copy(alpha = 0.5f),
                modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp).size(12.dp),
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = record.name,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (isFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 4.dp),
        )

        Text(
            text = Formatters.formatBytes(record.size),
            style = MaterialTheme.typography.bodySmall,
            color = if (isFailed) MaterialTheme.colorScheme.error.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun openFolderOf(context: Context, fileUri: Uri) {
    try {
        val dexFolderUri = SafStorage.getDownloadsDexUri(context)
        val targetUri = dexFolderUri ?: fileUri
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(targetUri, "vnd.android.document/directory")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(
            Intent.createChooser(intent, "Open Folder").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
    } catch (_: Exception) {
        Toast.makeText(context, "No app found to open folders", Toast.LENGTH_SHORT).show()
    }
}

private fun openRecord(context: Context, record: TransferRecord, onShowLightbox: () -> Unit) {
    val uriStr = record.uri
    if (uriStr == null) {
        Toast.makeText(context, context.getString(R.string.history_no_source), Toast.LENGTH_SHORT).show()
        return
    }

    val uri = uriStr.toUri()

    if (uri.scheme == "android.resource") {
        val type = getHistoryType(record.name)
        if (type == HistoryType.IMAGES || type == HistoryType.VIDEOS) {
            onShowLightbox()
        } else {
            Toast.makeText(context, "This is a demo file and cannot be opened externally.", Toast.LENGTH_SHORT).show()
        }
        return
    }

    try {
        val mimeType = runCatching { context.contentResolver.getType(uri) }.getOrNull()
            ?: context.contentResolver.getType(uri)
            ?: "application/octet-stream"

        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    } catch (_: Exception) {
        Toast.makeText(context, context.getString(R.string.history_open_failed), Toast.LENGTH_SHORT).show()
    }
}

internal fun getHistoryType(fileName: String): HistoryType {
    val ext = fileName.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "jpg", "jpeg", "png", "webp", "gif", "bmp" -> HistoryType.IMAGES
        "mp4", "mkv", "mov", "avi", "3gp", "webm" -> HistoryType.VIDEOS
        "pdf", "doc", "docx", "txt", "pptx", "xlsx", "epub", "csv" -> HistoryType.DOCUMENTS
        "apk", "aab" -> HistoryType.APPS
        else -> HistoryType.ALL
    }
}

private fun getFileIcon(fileName: String): DrawableResource {
    val type = getHistoryType(fileName)
    return when (type) {
        HistoryType.IMAGES -> DeXIcons.Photo
        HistoryType.VIDEOS -> DeXIcons.VideoCamera
        HistoryType.DOCUMENTS -> DeXIcons.Article
        HistoryType.APPS -> DeXIcons.Inventory
        else -> DeXIcons.Article
    }
}
