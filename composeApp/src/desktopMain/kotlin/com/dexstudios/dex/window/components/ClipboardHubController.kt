package com.dexstudios.dex.window.components

import com.dexstudios.dex.core.domain.clipboard.ClipboardHistoryItem
import com.dexstudios.dex.core.domain.clipboard.ClipboardItemKind
import com.dexstudios.dex.core.domain.clipboard.SmartChipKind
import com.dexstudios.dex.core.domain.clipboard.SmartContextChip
import com.dexstudios.dex.core.domain.entitlement.FeatureAccessDecision
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.network.services.ClipboardHubService
import com.dexstudios.dex.core.network.services.HandoffSendResult
import com.dexstudios.dex.core.network.services.HandoffService
import com.dexstudios.dex.platform.DesktopClipboardBridge
import com.dexstudios.dex.platform.DesktopHandoffLauncher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Supported time-range options for clearing Clipboard Hub history. */
enum class ClipboardClearRange(val label: String, val maxAgeMillis: Long?) {
    OLDER_THAN_1_HOUR("Older than 1h", 60L * 60L * 1000L),
    OLDER_THAN_24_HOURS("Older than 24h", 24L * 60L * 60L * 1000L),
    OLDER_THAN_7_DAYS("Older than 7d", 7L * 24L * 60L * 60L * 1000L),
    ALL_UNPINNED("Clear unpinned", null),
}

/** Category filter pill for Clipboard Hub. */
enum class ClipboardKindFilter(val label: String, val itemKind: ClipboardItemKind?) {
    ALL("All", null),
    TEXT("Text", ClipboardItemKind.TEXT),
    IMAGES("Images", ClipboardItemKind.IMAGE),
}

/**
 * Pure Kotlin state & action controller for the Desktop Clipboard Hub panel (Deliverable 2).
 *
 * Keeps search, pin ordering, Free-10 vs Pro-unlimited messaging, Smart Context Chip execution,
 * Incognito toggling, and clear-by-age logic 100% unit-testable without AWT/Compose.
 */
class ClipboardHubController(
    private val clipboardHubService: ClipboardHubService,
    private val featureGate: FeatureGate,
    private val clipboardBridge: DesktopClipboardBridge = DesktopClipboardBridge(),
    private val handoffLauncher: DesktopHandoffLauncher = DesktopHandoffLauncher(),
    private val handoffService: HandoffService? = null,
) {
    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _kindFilter = MutableStateFlow(ClipboardKindFilter.ALL)
    val kindFilter: StateFlow<ClipboardKindFilter> = _kindFilter.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    val items: StateFlow<List<ClipboardHistoryItem>> get() = clipboardHubService.items
    val incognitoMode: StateFlow<Boolean> get() = clipboardHubService.incognitoMode
    val entitlement get() = featureGate.entitlementFlow

    val isPro: Boolean get() = featureGate.isPro
    val freeClipLimit: Int get() = FeatureGate.FREE_CLIPBOARD_HISTORY_LIMIT

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun selectKindFilter(filter: ClipboardKindFilter) {
        _kindFilter.value = filter
    }

    fun clearStatusBanner() {
        _statusBanner.value = null
    }

    /** Returns filtered `(pinnedItems, recentItems)` preserving pinOrder ascending and newest-first recents. */
    fun filteredSections(
        allItems: List<ClipboardHistoryItem> = clipboardHubService.items.value,
        query: String = _searchQuery.value,
        filter: ClipboardKindFilter = _kindFilter.value,
    ): Pair<List<ClipboardHistoryItem>, List<ClipboardHistoryItem>> {
        val matching = if (query.isBlank() && filter.itemKind == null) {
            allItems
        } else {
            val tokens = query.trim().lowercase().split(Regex("""\s+""")).filter { it.isNotEmpty() }
            allItems.filter { item ->
                if (filter.itemKind != null && item.kind != filter.itemKind) return@filter false
                if (tokens.isEmpty()) return@filter true
                val haystack = buildString {
                    append(item.text.orEmpty())
                    append(' ')
                    append(item.sourceApp.orEmpty())
                    append(' ')
                    append(item.sourceDeviceAlias)
                    append(' ')
                    append(item.mimeType.orEmpty())
                    for (chip in item.chips) {
                        append(' ')
                        append(chip.label)
                        append(' ')
                        append(chip.value)
                    }
                }.lowercase()
                tokens.all { it in haystack }
            }
        }
        val pinned = matching.filter { it.pinned }.sortedWith(compareBy<ClipboardHistoryItem> { it.pinOrder }.thenByDescending { it.createdAtMillis })
        val recent = matching.filterNot { it.pinned }.sortedByDescending { it.createdAtMillis }
        return pinned to recent
    }

    /** Copies a clip back to the OS clipboard (text or cached PNG blob). */
    fun copyItem(item: ClipboardHistoryItem): Boolean {
        val ok = when (item.kind) {
            ClipboardItemKind.TEXT -> {
                val text = item.text
                if (!text.isNullOrEmpty()) clipboardBridge.writeText(text) else false
            }

            ClipboardItemKind.IMAGE -> {
                val bytes = clipboardBridge.loadImageBlobBytes(item.blobRef)
                if (bytes != null) clipboardBridge.writePng(bytes) else false
            }
        }
        _statusBanner.value = if (ok) "Copied to clipboard" else "Could not copy item"
        return ok
    }

    /** Pins [id] to the top section (Pro feature); surfaces a clear upgrade notice on Free. */
    suspend fun pinItem(id: String): FeatureAccessDecision {
        val decision = clipboardHubService.pin(id)
        if (decision is FeatureAccessDecision.UpgradeRequired) {
            _statusBanner.value = "Pinned clips & unlimited history require DeX Pro"
        }
        return decision
    }

    suspend fun unpinItem(id: String): Boolean = clipboardHubService.unpin(id)

    /** Moves a pinned clip one slot up or down and persists the new order. */
    suspend fun movePin(id: String, delta: Int): Boolean {
        val pinned = clipboardHubService.items.value
            .filter { it.pinned }
            .sortedBy { it.pinOrder }
            .map { it.id }
            .toMutableList()
        val index = pinned.indexOf(id)
        if (index < 0) return false
        val targetIndex = (index + delta).coerceIn(0, pinned.lastIndex)
        if (targetIndex == index) return false
        val moved = pinned.removeAt(index)
        pinned.add(targetIndex, moved)
        return clipboardHubService.reorderPins(pinned)
    }

    suspend fun reorderPins(orderedIds: List<String>): Boolean = clipboardHubService.reorderPins(orderedIds)

    suspend fun deleteItem(id: String): Boolean = clipboardHubService.delete(id)

    suspend fun clearByRange(range: ClipboardClearRange): Int {
        val removed = when (val age = range.maxAgeMillis) {
            null -> clipboardHubService.clearAll(keepPinned = true)
            else -> clipboardHubService.clearByAge(maxAgeMillis = age, keepPinned = true)
        }
        _statusBanner.value = if (removed > 0) "Cleared $removed clip${if (removed == 1) "" else "s"}" else "No clips matched ${range.label.lowercase()}"
        return removed
    }

    suspend fun toggleIncognito(): Boolean {
        val next = !clipboardHubService.incognitoMode.value
        clipboardHubService.setIncognito(next)
        _statusBanner.value = if (next) "Incognito pause active — clips sync without saving" else "Clipboard history resumed"
        return next
    }

    /** Executes a Smart Context Chip safely via [DesktopHandoffLauncher]. */
    fun executeSmartChip(chip: SmartContextChip): Boolean {
        val ok = when (chip.kind) {
            SmartChipKind.SEND_EMAIL -> handoffLauncher.openEmailChip(chip.value)
            SmartChipKind.OPEN_URL, SmartChipKind.OPEN_MAP, SmartChipKind.TRACK_PACKAGE -> handoffLauncher.openRawHandoff(chip.actionUri)
        }
        if (!ok) {
            _statusBanner.value = "Could not open ${chip.label}"
        }
        return ok
    }

    /** Sends a URL/map/video clip to a paired device via [HandoffService] (queues offline if needed). */
    suspend fun sendClipAsHandoff(item: ClipboardHistoryItem, targetFingerprint: String, targetAlias: String): HandoffSendResult? {
        val service = handoffService ?: return null
        val text = item.text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val result = service.sendHandoff(
            targetFingerprint = targetFingerprint,
            targetAlias = targetAlias,
            rawInput = text,
            enqueueIfOffline = true,
        )
        _statusBanner.value = when (result) {
            is HandoffSendResult.Sent -> "Opened on ${targetAlias.ifBlank { "paired device" }}"
            is HandoffSendResult.QueuedOffline -> "Queued link — waiting for ${targetAlias.ifBlank { "device" }}"
            is HandoffSendResult.FailedDelivery -> result.reason
            is HandoffSendResult.Rejected -> "Not a valid web/map/video link"
        }
        return result
    }
}
