package com.dexstudios.dex.core.domain.clipboard

import com.dexstudios.dex.core.domain.entitlement.FeatureAccessDecision
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.entitlement.GatedFeature
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ClipboardItemKind {
    TEXT,
    IMAGE,
}

/** One persisted item inside Clipboard Hub history. */
data class ClipboardHistoryItem(
    val id: String,
    val kind: ClipboardItemKind,
    val text: String? = null,
    val mimeType: String? = null,
    /** Path or storage key for image blobs; null for text-only items. */
    val blobRef: String? = null,
    val byteSize: Long = 0L,
    val sourceDeviceFingerprint: String,
    val sourceDeviceAlias: String = "",
    val sourceApp: String? = null,
    val createdAtMillis: Long,
    val expiresAtMillis: Long? = null,
    val pinned: Boolean = false,
    val pinOrder: Int = 0,
    val chips: List<SmartContextChip> = emptyList(),
)

/** Persistence port for Clipboard Hub history (backed by `native/dex-store` in production). */
interface ClipboardHistoryStore {
    suspend fun loadAll(): List<ClipboardHistoryItem>

    suspend fun upsert(item: ClipboardHistoryItem)

    suspend fun upsertAll(items: List<ClipboardHistoryItem>)

    suspend fun delete(id: String)

    suspend fun deleteAll(ids: Collection<String>)

    suspend fun clear()
}

/** In-memory [ClipboardHistoryStore] for tests and lightweight hosts. */
class InMemoryClipboardHistoryStore : ClipboardHistoryStore {
    private val map = LinkedHashMap<String, ClipboardHistoryItem>()

    override suspend fun loadAll(): List<ClipboardHistoryItem> = map.values.toList()

    override suspend fun upsert(item: ClipboardHistoryItem) {
        map[item.id] = item
    }

    override suspend fun upsertAll(items: List<ClipboardHistoryItem>) {
        items.forEach { map[it.id] = it }
    }

    override suspend fun delete(id: String) {
        map.remove(id)
    }

    override suspend fun deleteAll(ids: Collection<String>) {
        ids.forEach { map.remove(it) }
    }

    override suspend fun clear() {
        map.clear()
    }
}

/**
 * Platform-neutral Clipboard Hub history engine (Phase 3):
 * - Enforces [ClipboardPrivacyPolicy] (never saves sensitive clips, excluded apps, OTP codes,
 *   or clips captured while Incognito mode is active).
 * - Deduplicates identical text/image clips by promoting them to the top of recent history.
 * - Extracts [SmartContextChip] pills automatically for text clips.
 * - Orders pinned items first by `pinOrder` ascending (with drag-to-reorder via [reorderPins]),
 *   followed by recent unpinned items newest-first.
 * - Enforces Free (10 recent items, no pins) vs Pro (unlimited history + pinned clips) via
 *   [FeatureGate], plus optional age-based retention expiry.
 */
class ClipboardHistoryEngine(
    private val store: ClipboardHistoryStore,
    private val featureGate: FeatureGate,
    private val privacyPolicy: ClipboardPrivacyPolicy = ClipboardPrivacyPolicy(),
    private val nowMillis: () -> Long,
    private val retentionMillis: Long? = null,
) {
    private val _items = MutableStateFlow<List<ClipboardHistoryItem>>(emptyList())
    val items: StateFlow<List<ClipboardHistoryItem>> = _items.asStateFlow()

    private val _incognitoMode = MutableStateFlow(false)
    val incognitoMode: StateFlow<Boolean> = _incognitoMode.asStateFlow()

    fun setIncognito(enabled: Boolean) {
        _incognitoMode.value = enabled
    }

    /** Loads persisted clips from [store], purges expired entries, and enforces tier limits. */
    suspend fun hydrate() {
        val loaded = store.loadAll()
        applyAndPersistEvictions(loaded)
    }

    /**
     * Records a clip if permitted by [privacyPolicy]. Returns true when stored, or false
     * when suppressed by sensitive/OTP/incognito/excluded-app rules.
     */
    suspend fun record(item: ClipboardHistoryItem, isSensitive: Boolean = false, incognitoOverride: Boolean? = null): Boolean {
        val decision = privacyPolicy.evaluate(
            ClipboardCaptureContext(
                text = item.text,
                mimeType = item.mimeType,
                byteSize = item.byteSize,
                isSensitive = isSensitive,
                sourceApp = item.sourceApp,
                isIncognito = incognitoOverride ?: _incognitoMode.value,
            ),
        )
        if (!decision.allowHistory) return false

        val now = nowMillis()
        val computedExpires = item.expiresAtMillis ?: retentionMillis?.let { item.createdAtMillis + it }
        val enrichedChips = if (item.chips.isEmpty() && item.kind == ClipboardItemKind.TEXT && !item.text.isNullOrBlank()) {
            SmartContextChipParser.parse(item.text)
        } else {
            item.chips
        }

        val current = _items.value
        val duplicate = current.firstOrNull { existing ->
            existing.id != item.id && isSameContent(existing, item)
        }

        val toUpsert = if (duplicate != null) {
            duplicate.copy(
                createdAtMillis = item.createdAtMillis,
                expiresAtMillis = computedExpires,
                sourceDeviceFingerprint = item.sourceDeviceFingerprint,
                sourceDeviceAlias = item.sourceDeviceAlias.ifBlank { duplicate.sourceDeviceAlias },
                sourceApp = item.sourceApp ?: duplicate.sourceApp,
                chips = enrichedChips.ifEmpty { duplicate.chips },
            )
        } else {
            item.copy(
                pinned = item.pinned && featureGate.canPinClipboardItems(),
                expiresAtMillis = computedExpires,
                chips = enrichedChips,
            )
        }

        store.upsert(toUpsert)
        val merged = current.filterNot { it.id == toUpsert.id } + toUpsert
        applyAndPersistEvictions(merged, now)
        return true
    }

    /** Pins [id] to the top section (Pro feature). */
    suspend fun pin(id: String): FeatureAccessDecision {
        val access = featureGate.evaluate(GatedFeature.CLIPBOARD_HISTORY_UNLIMITED)
        if (access !is FeatureAccessDecision.Allowed) return access

        val target = _items.value.firstOrNull { it.id == id } ?: return FeatureAccessDecision.Allowed
        if (target.pinned) return FeatureAccessDecision.Allowed

        val nextOrder = (_items.value.filter { it.pinned }.maxOfOrNull { it.pinOrder } ?: -1) + 1
        val updated = target.copy(pinned = true, pinOrder = nextOrder)
        store.upsert(updated)
        publishSorted(_items.value.map { if (it.id == id) updated else it })
        return FeatureAccessDecision.Allowed
    }

    /** Unpins [id] and returns it to the time-ordered recent section. */
    suspend fun unpin(id: String): Boolean {
        val target = _items.value.firstOrNull { it.id == id } ?: return false
        if (!target.pinned) return false

        val updated = target.copy(pinned = false, pinOrder = 0)
        store.upsert(updated)
        val updatedList = _items.value.map { if (it.id == id) updated else it }
        applyAndPersistEvictions(updatedList)
        return true
    }

    /** Reorders pinned clips according to [orderedPinnedIds]. */
    suspend fun reorderPins(orderedPinnedIds: List<String>): Boolean {
        val current = _items.value
        val pinnedById = current.filter { it.pinned }.associateBy { it.id }
        if (pinnedById.isEmpty()) return false

        val finalOrder = mutableListOf<String>()
        val seen = HashSet<String>()
        for (id in orderedPinnedIds) {
            if (id in pinnedById && seen.add(id)) {
                finalOrder.add(id)
            }
        }
        for (item in current.filter { it.pinned }.sortedBy { it.pinOrder }) {
            if (seen.add(item.id)) {
                finalOrder.add(item.id)
            }
        }

        val updatedPins = finalOrder.mapIndexed { idx, id ->
            pinnedById.getValue(id).copy(pinOrder = idx)
        }
        store.upsertAll(updatedPins)
        val updatedMap = updatedPins.associateBy { it.id }
        publishSorted(current.map { updatedMap[it.id] ?: it })
        return true
    }

    /** Searches history by query, optional kind, and optional source device fingerprint. */
    fun search(query: String = "", kindFilter: ClipboardItemKind? = null, deviceFingerprint: String? = null): List<ClipboardHistoryItem> {
        val tokens = query.trim().lowercase().split(Regex("""\s+""")).filter { it.isNotEmpty() }
        return _items.value.filter { item ->
            if (kindFilter != null && item.kind != kindFilter) return@filter false
            if (!deviceFingerprint.isNullOrBlank() && item.sourceDeviceFingerprint != deviceFingerprint) return@filter false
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
            tokens.all { token -> haystack.contains(token) }
        }
    }

    suspend fun delete(id: String): Boolean {
        if (_items.value.none { it.id == id }) return false
        store.delete(id)
        publishSorted(_items.value.filterNot { it.id == id })
        return true
    }

    /** Removes clips older than `nowMillis() - maxAgeMillis`, optionally preserving pinned items. */
    suspend fun clearByAge(maxAgeMillis: Long, keepPinned: Boolean = true): Int {
        val cutoff = nowMillis() - maxAgeMillis.coerceAtLeast(0L)
        val toRemove = _items.value.filter { item ->
            (!keepPinned || !item.pinned) && item.createdAtMillis <= cutoff
        }
        if (toRemove.isEmpty()) return 0

        val removeIds = toRemove.map { it.id }.toSet()
        store.deleteAll(removeIds)
        publishSorted(_items.value.filterNot { it.id in removeIds })
        return toRemove.size
    }

    /** Clears history, preserving pinned clips by default. */
    suspend fun clearAll(keepPinned: Boolean = true): Int {
        val toRemove = _items.value.filter { !keepPinned || !it.pinned }
        if (toRemove.isEmpty()) return 0

        if (!keepPinned) {
            store.clear()
            _items.value = emptyList()
        } else {
            val removeIds = toRemove.map { it.id }.toSet()
            store.deleteAll(removeIds)
            publishSorted(_items.value.filterNot { it.id in removeIds })
        }
        return toRemove.size
    }

    /** Evicts expired clips and enforces current tier cap. Returns number of removed items. */
    suspend fun purgeExpired(): Int {
        val before = _items.value.size
        applyAndPersistEvictions(_items.value)
        return (before - _items.value.size).coerceAtLeast(0)
    }

    private suspend fun applyAndPersistEvictions(candidates: List<ClipboardHistoryItem>, now: Long = nowMillis()) {
        val expiredIds = candidates
            .filter { !it.pinned && it.expiresAtMillis != null && now >= it.expiresAtMillis }
            .map { it.id }
            .toSet()

        val live = candidates.filterNot { it.id in expiredIds }
        val pinned = live.filter { it.pinned }.sortedBy { it.pinOrder }
        val unpinned = live.filterNot { it.pinned }.sortedByDescending { it.createdAtMillis }

        val limit = featureGate.clipboardHistoryLimit()
        val (keptUnpinned, evictedUnpinned) = if (limit != null && unpinned.size > limit) {
            unpinned.take(limit) to unpinned.drop(limit)
        } else {
            unpinned to emptyList()
        }

        val allRemoved = expiredIds + evictedUnpinned.map { it.id }
        if (allRemoved.isNotEmpty()) {
            store.deleteAll(allRemoved)
        }
        publishSorted(pinned + keptUnpinned)
    }

    private fun publishSorted(list: List<ClipboardHistoryItem>) {
        val pinned = list.filter { it.pinned }.sortedWith(compareBy<ClipboardHistoryItem> { it.pinOrder }.thenByDescending { it.createdAtMillis })
        val unpinned = list.filterNot { it.pinned }.sortedByDescending { it.createdAtMillis }
        _items.value = pinned + unpinned
    }

    private fun isSameContent(a: ClipboardHistoryItem, b: ClipboardHistoryItem): Boolean {
        if (a.kind != b.kind) return false
        return when (a.kind) {
            ClipboardItemKind.TEXT -> a.text != null && a.text == b.text
            ClipboardItemKind.IMAGE -> a.blobRef != null && a.blobRef == b.blobRef
        }
    }
}
