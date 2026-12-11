package com.dexstudios.dex.ui.history

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.dexstudios.dex.core.domain.timeline.TimelineDayGroup
import com.dexstudios.dex.core.domain.timeline.TimelineDirection
import com.dexstudios.dex.core.domain.timeline.TimelineEntry
import com.dexstudios.dex.core.domain.timeline.TimelineEntryType
import com.dexstudios.dex.core.domain.timeline.TimelineFilter

enum class HistoryDirection { ALL, SENT, RECEIVED }
enum class HistoryType { ALL, IMAGES, VIDEOS, DOCUMENTS, APPS }
enum class HistorySort { DATE_DESC, SIZE_DESC, NAME_ASC }
enum class HistoryViewMode { LIST, GRID }

enum class TimelineCategoryFilter(val label: String) {
    ALL("All"),
    FILES("Files"),
    CLIPS("Clips"),
    LINKS("Links"),
}

/**
 * Pure filtering, sorting, and device-chip extraction helpers for the Unified Searchable
 * Timeline ([HistoryScreen]).
 */
object TimelineFilterHelper {
    fun toTimelineFilter(category: TimelineCategoryFilter, direction: HistoryDirection, deviceFingerprint: String?, query: String): TimelineFilter {
        val types = when (category) {
            TimelineCategoryFilter.ALL -> emptySet()
            TimelineCategoryFilter.FILES -> setOf(TimelineEntryType.TRANSFER)
            TimelineCategoryFilter.CLIPS -> setOf(TimelineEntryType.CLIPBOARD)
            TimelineCategoryFilter.LINKS -> setOf(TimelineEntryType.HANDOFF)
        }
        val mappedDirection = when (direction) {
            HistoryDirection.ALL -> null
            HistoryDirection.SENT -> TimelineDirection.SENT
            HistoryDirection.RECEIVED -> TimelineDirection.RECEIVED
        }
        return TimelineFilter(
            types = types,
            deviceFingerprint = deviceFingerprint?.takeIf { it.isNotBlank() },
            direction = mappedDirection,
            query = query,
        )
    }

    fun applyExtraFiltersAndSort(groups: List<TimelineDayGroup>, typeFilter: HistoryType, sortOrder: HistorySort, fileTypeClassifier: (String) -> HistoryType): List<TimelineDayGroup> =
        groups.mapNotNull { group ->
        val filteredEntries = if (typeFilter == HistoryType.ALL) {
            group.entries
        } else {
            group.entries.filter { entry ->
                entry.type == TimelineEntryType.TRANSFER && fileTypeClassifier(entry.title) == typeFilter
            }
        }
        if (filteredEntries.isEmpty()) {
            null
        } else {
            val sortedEntries = when (sortOrder) {
                HistorySort.DATE_DESC -> filteredEntries

                HistorySort.SIZE_DESC -> filteredEntries.sortedWith(
                    compareByDescending<TimelineEntry> { it.byteSize ?: 0L }
                        .thenByDescending { it.timestampMillis },
                )

                HistorySort.NAME_ASC -> filteredEntries.sortedWith(
                    compareBy<TimelineEntry> { it.title.lowercase() }
                        .thenByDescending { it.timestampMillis },
                )
            }
            group.copy(entries = sortedEntries)
        }
    }

    fun extractDeviceChips(groups: List<TimelineDayGroup>): List<Pair<String, String>> {
        val seen = LinkedHashMap<String, String>()
        for (group in groups) {
            for (entry in group.entries) {
                val fp = entry.deviceFingerprint.trim()
                if (fp.isNotEmpty() && !seen.containsKey(fp)) {
                    seen[fp] = entry.deviceAlias.ifBlank { fp.take(8) }
                }
            }
        }
        return seen.entries.map { it.key to it.value }
    }
}

/**
 * Dedicated state holder for Unified Searchable Timeline filtering and the Sheet Search Island (plan 044).
 */
object HistoryState {
    var searchQuery by mutableStateOf("")
    var isSearchExpanded by mutableStateOf(false)

    var categoryFilter by mutableStateOf(TimelineCategoryFilter.ALL)
    var deviceFilter by mutableStateOf<String?>(null)
    var directionFilter by mutableStateOf(HistoryDirection.ALL)
    var typeFilter by mutableStateOf(HistoryType.ALL)
    var sortOrder by mutableStateOf(HistorySort.DATE_DESC)
    var viewMode by mutableStateOf(HistoryViewMode.LIST)
    var isFilterVisible by mutableStateOf(false)

    fun clearSearch() {
        searchQuery = ""
        isSearchExpanded = false
    }

    fun toggleFilterVisibility() {
        isFilterVisible = !isFilterVisible
    }

    fun toggleViewMode() {
        viewMode = if (viewMode == HistoryViewMode.LIST) HistoryViewMode.GRID else HistoryViewMode.LIST
    }

    fun resetFilters() {
        categoryFilter = TimelineCategoryFilter.ALL
        deviceFilter = null
        directionFilter = HistoryDirection.ALL
        typeFilter = HistoryType.ALL
        sortOrder = HistorySort.DATE_DESC
    }
}
