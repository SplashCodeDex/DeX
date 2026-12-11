package com.dexstudios.dex.ui.history

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.dexstudios.dex.core.data.ClipboardHistoryDataStore
import com.dexstudios.dex.core.data.HandoffHistoryStore
import com.dexstudios.dex.core.domain.clipboard.ClipboardHistoryItem
import com.dexstudios.dex.core.domain.clipboard.ClipboardItemKind
import com.dexstudios.dex.core.domain.handoff.HandoffKind
import com.dexstudios.dex.core.domain.handoff.ParsedHandoff
import com.dexstudios.dex.core.domain.timeline.TimelineDirection
import com.dexstudios.dex.core.domain.timeline.TimelineEntryType
import com.dexstudios.dex.core.domain.timeline.TimelineFilter
import com.dexstudios.dex.core.network.TransferRecord
import com.dexstudios.dex.core.network.storage.TimelineRepository
import com.dexstudios.dex.ui.state.TopIslandState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.file.Files

class HistoryUiStateTest {

    private val tempDir = Files.createTempDirectory("dex_history_ui_test")

    private fun newDataStore(name: String): DataStore<Preferences> = PreferenceDataStoreFactory.createWithPath(
        produceFile = { tempDir.resolve("$name.preferences_pb").toString().toPath() },
    )

    @Before
    fun setUp() {
        HistoryState.clearSearch()
        HistoryState.resetFilters()
        HistoryState.viewMode = HistoryViewMode.LIST
        HistoryState.isFilterVisible = false
        TopIslandState.isProfileExpanded = false
        TopIslandState.isOnboardingVisible = false
    }

    @After
    fun tearDown() {
        tempDir.toFile().deleteRecursively()
    }

    @Test
    fun historyState_initialValues_areExpected() {
        assertEquals("", HistoryState.searchQuery)
        assertFalse(HistoryState.isSearchExpanded)
        assertEquals(TimelineCategoryFilter.ALL, HistoryState.categoryFilter)
        assertNull(HistoryState.deviceFilter)
        assertEquals(HistoryDirection.ALL, HistoryState.directionFilter)
        assertEquals(HistoryType.ALL, HistoryState.typeFilter)
        assertEquals(HistorySort.DATE_DESC, HistoryState.sortOrder)
        assertEquals(HistoryViewMode.LIST, HistoryState.viewMode)
        assertFalse(HistoryState.isFilterVisible)
    }

    @Test
    fun clearSearch_resetsQueryAndCollapses() {
        HistoryState.searchQuery = "vacation_photos.zip"
        HistoryState.isSearchExpanded = true

        HistoryState.clearSearch()

        assertEquals("", HistoryState.searchQuery)
        assertFalse(HistoryState.isSearchExpanded)
    }

    @Test
    fun toggleFilterVisibility_flipsBoolean() {
        assertFalse(HistoryState.isFilterVisible)
        HistoryState.toggleFilterVisibility()
        assertTrue(HistoryState.isFilterVisible)
        HistoryState.toggleFilterVisibility()
        assertFalse(HistoryState.isFilterVisible)
    }

    @Test
    fun toggleViewMode_flipsBetweenListAndGrid() {
        assertEquals(HistoryViewMode.LIST, HistoryState.viewMode)
        HistoryState.toggleViewMode()
        assertEquals(HistoryViewMode.GRID, HistoryState.viewMode)
        HistoryState.toggleViewMode()
        assertEquals(HistoryViewMode.LIST, HistoryState.viewMode)
    }

    @Test
    fun resetFilters_restoresDefaults() {
        HistoryState.categoryFilter = TimelineCategoryFilter.LINKS
        HistoryState.deviceFilter = "fp_pc"
        HistoryState.directionFilter = HistoryDirection.SENT
        HistoryState.typeFilter = HistoryType.VIDEOS
        HistoryState.sortOrder = HistorySort.SIZE_DESC

        HistoryState.resetFilters()

        assertEquals(TimelineCategoryFilter.ALL, HistoryState.categoryFilter)
        assertNull(HistoryState.deviceFilter)
        assertEquals(HistoryDirection.ALL, HistoryState.directionFilter)
        assertEquals(HistoryType.ALL, HistoryState.typeFilter)
        assertEquals(HistorySort.DATE_DESC, HistoryState.sortOrder)
    }

    @Test
    fun topIslandState_mutations_workDirectly() {
        assertFalse(TopIslandState.isProfileExpanded)
        TopIslandState.isProfileExpanded = true
        assertTrue(TopIslandState.isProfileExpanded)

        assertFalse(TopIslandState.isOnboardingVisible)
        TopIslandState.isOnboardingVisible = true
        assertTrue(TopIslandState.isOnboardingVisible)
    }

    @Test
    fun timelineFilterHelper_mapsCategoriesDevicesAndDayGroupsAcrossTransfersClipsAndLinks() = runTest {
        val dayMs = 86_400_000L
        val now = 20_500L * dayMs + 3_600_000L // UTC 01:00 on epoch day 20500

        val transfersFlow = MutableStateFlow(
            listOf(
                TransferRecord(
                    id = "t1",
                    name = "beach.jpg",
                    size = 2_500_000L,
                    timestamp = now - 1_000L, // Today
                    direction = "sent",
                    peerDevice = "MacBook Pro",
                ),
                TransferRecord(
                    id = "t2",
                    name = "notes.pdf",
                    size = 120_000L,
                    timestamp = now - dayMs, // Yesterday
                    direction = "received",
                    peerDevice = "Work PC",
                ),
            ),
        )
        val clipsFlow = MutableStateFlow(
            listOf(
                ClipboardHistoryItem(
                    id = "c1",
                    kind = ClipboardItemKind.TEXT,
                    text = "Meet at 5pm",
                    sourceDeviceFingerprint = "fp_mac",
                    sourceDeviceAlias = "MacBook Pro",
                    createdAtMillis = now - 2_000L, // Today
                ),
            ),
        )
        val handoffStore = HandoffHistoryStore(newDataStore("handoffs"))
        val repo = TimelineRepository(
            clipboardItemsFlow = clipsFlow,
            handoffStore = handoffStore,
            transfersFlow = transfersFlow,
            localFingerprintProvider = { "fp_phone" },
            nowMillis = { now },
        )
        repo.recordHandoff(
            handoff = ParsedHandoff(url = "https://youtube.com/watch?v=123", kind = HandoffKind.VIDEO, title = "Keynote"),
            direction = TimelineDirection.RECEIVED,
            deviceFingerprint = "fp_work",
            deviceAlias = "Work PC",
            id = "h1",
            timestampMillis = now - 3 * dayMs,
        )

        val allGroups = repo.query(TimelineFilter(), now = now)
        assertEquals(3, allGroups.size)
        assertEquals("Today", allGroups[0].label)
        assertEquals("Yesterday", allGroups[1].label)
        assertTrue(allGroups[2].label.matches(Regex("\\d{4}-\\d{2}-\\d{2}")))

        val deviceChips = TimelineFilterHelper.extractDeviceChips(allGroups)
        assertTrue(deviceChips.any { it.second == "MacBook Pro" })
        assertTrue(deviceChips.any { it.second == "Work PC" })

        val clipsOnly = repo.query(
            TimelineFilterHelper.toTimelineFilter(
                category = TimelineCategoryFilter.CLIPS,
                direction = HistoryDirection.ALL,
                deviceFingerprint = null,
                query = "5pm",
            ),
            now = now,
        )
        assertEquals(1, clipsOnly.size)
        assertEquals(TimelineEntryType.CLIPBOARD, clipsOnly[0].entries.single().type)

        val imagesOnly = TimelineFilterHelper.applyExtraFiltersAndSort(
            groups = allGroups,
            typeFilter = HistoryType.IMAGES,
            sortOrder = HistorySort.SIZE_DESC,
            fileTypeClassifier = ::getHistoryType,
        )
        assertEquals(1, imagesOnly.size)
        assertEquals("beach.jpg", imagesOnly[0].entries.single().title)
    }
}
