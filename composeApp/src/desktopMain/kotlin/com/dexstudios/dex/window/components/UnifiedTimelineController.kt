package com.dexstudios.dex.window.components

import com.dexstudios.dex.core.domain.timeline.TimelineDayGroup
import com.dexstudios.dex.core.domain.timeline.TimelineEntry
import com.dexstudios.dex.core.domain.timeline.TimelineEntryType
import com.dexstudios.dex.core.domain.timeline.TimelineFilter
import com.dexstudios.dex.core.network.storage.TimelineRepository
import com.dexstudios.dex.platform.DesktopClipboardBridge
import com.dexstudios.dex.platform.DesktopHandoffLauncher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/** Category chip options for the Unified Searchable Timeline. */
enum class TimelineCategoryChip(val label: String, val types: Set<TimelineEntryType>) {
    ALL("All", emptySet()),
    FILES("Files", setOf(TimelineEntryType.TRANSFER)),
    CLIPS("Clips", setOf(TimelineEntryType.CLIPBOARD)),
    LINKS("Links", setOf(TimelineEntryType.HANDOFF)),
}

/**
 * Pure Kotlin controller backing the Unified Searchable Timeline inside the History canvas
 * (Deliverable 4): day-grouped (`Today` / `Yesterday` / `YYYY-MM-DD`), category chips
 * (`All` / `Files` / `Clips` / `Links`), device filter, and live search bar.
 */
class UnifiedTimelineController(
    private val timelineRepository: TimelineRepository,
    private val clipboardBridge: DesktopClipboardBridge = DesktopClipboardBridge(),
    private val handoffLauncher: DesktopHandoffLauncher = DesktopHandoffLauncher(),
) {
    private val _selectedCategory = MutableStateFlow(TimelineCategoryChip.ALL)
    val selectedCategory: StateFlow<TimelineCategoryChip> = _selectedCategory.asStateFlow()

    private val _selectedDeviceFingerprint = MutableStateFlow<String?>(null)
    val selectedDeviceFingerprint: StateFlow<String?> = _selectedDeviceFingerprint.asStateFlow()

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    val timelineGroups: Flow<List<TimelineDayGroup>> get() = timelineRepository.timelineGroups

    fun selectCategory(category: TimelineCategoryChip) {
        _selectedCategory.value = category
        pushFilter()
    }

    fun selectDevice(deviceFingerprint: String?) {
        _selectedDeviceFingerprint.value = deviceFingerprint?.takeIf { it.isNotBlank() }
        pushFilter()
    }

    fun updateQuery(newQuery: String) {
        _query.value = newQuery
        pushFilter()
    }

    fun snapshotGroups(nowMillis: Long = System.currentTimeMillis()): List<TimelineDayGroup> = timelineRepository.query(
        filter = currentFilter(),
        now = nowMillis,
    )

    /** Collects distinct `(fingerprint, displayLabel)` pairs present across timeline groups for the device filter. */
    fun availableDevices(groups: List<TimelineDayGroup>): List<Pair<String, String>> {
        val seen = LinkedHashMap<String, String>()
        for (group in groups) {
            for (entry in group.entries) {
                val fp = entry.deviceFingerprint.trim()
                if (fp.isNotEmpty() && fp !in seen) {
                    seen[fp] = entry.deviceAlias.ifBlank { fp.take(10) }
                }
            }
        }
        return seen.entries.map { it.key to it.value }
    }

    /** Copies a clip or handoff link entry back to the desktop clipboard. */
    fun copyEntryText(entry: TimelineEntry): Boolean {
        val text = when (entry.type) {
            TimelineEntryType.HANDOFF -> entry.actionUri ?: entry.title
            TimelineEntryType.CLIPBOARD -> entry.title
            TimelineEntryType.TRANSFER -> entry.payloadRef ?: entry.title
        }
        return text.isNotBlank() && clipboardBridge.writeText(text)
    }

    /** Opens a Timeline entry's validated link (Handoff/Chip) or local file path. */
    fun openEntry(entry: TimelineEntry): Boolean = when (entry.type) {
        TimelineEntryType.HANDOFF -> {
            val uri = entry.actionUri ?: entry.subtitle
            handoffLauncher.openRawHandoff(uri)
        }

        TimelineEntryType.CLIPBOARD -> {
            val uri = entry.actionUri
            if (!uri.isNullOrBlank()) {
                if (uri.startsWith("mailto:", ignoreCase = true)) {
                    handoffLauncher.openEmailChip(uri)
                } else {
                    handoffLauncher.openRawHandoff(uri)
                }
            } else {
                copyEntryText(entry)
            }
        }

        TimelineEntryType.TRANSFER -> {
            val path = entry.payloadRef
            if (!path.isNullOrBlank() && File(path).exists()) {
                openFileNative(path)
                true
            } else {
                false
            }
        }
    }

    private fun currentFilter(): TimelineFilter = TimelineFilter(
        types = _selectedCategory.value.types,
        deviceFingerprint = _selectedDeviceFingerprint.value,
        query = _query.value,
    )

    private fun pushFilter() {
        timelineRepository.setFilter(currentFilter())
    }
}
