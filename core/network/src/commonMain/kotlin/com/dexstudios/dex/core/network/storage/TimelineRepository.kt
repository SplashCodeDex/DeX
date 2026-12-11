package com.dexstudios.dex.core.network.storage

import com.dexstudios.dex.core.data.HandoffHistoryStore
import com.dexstudios.dex.core.data.HandoffRecord
import com.dexstudios.dex.core.domain.clipboard.ClipboardHistoryItem
import com.dexstudios.dex.core.domain.handoff.HandoffKind
import com.dexstudios.dex.core.domain.handoff.ParsedHandoff
import com.dexstudios.dex.core.domain.timeline.TimelineAggregator
import com.dexstudios.dex.core.domain.timeline.TimelineDayGroup
import com.dexstudios.dex.core.domain.timeline.TimelineDirection
import com.dexstudios.dex.core.domain.timeline.TimelineEntry
import com.dexstudios.dex.core.domain.timeline.TimelineFilter
import com.dexstudios.dex.core.network.HashUtils
import com.dexstudios.dex.core.network.TransferHistory
import com.dexstudios.dex.core.network.TransferRecord
import com.dexstudios.dex.core.protocol.FieldNames
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine

/**
 * Unified Searchable Timeline repository (Phase 3 & 10):
 * Combines [TransferHistory], Clipboard Hub items, and persisted [HandoffHistoryStore]
 * entries via [TimelineAggregator] into day-grouped (`Today` / `Yesterday` / `YYYY-MM-DD`)
 * filtered feeds.
 */
class TimelineRepository(
    private val clipboardItemsFlow: StateFlow<List<ClipboardHistoryItem>>,
    private val handoffStore: HandoffHistoryStore,
    private val transfersFlow: StateFlow<List<TransferRecord>> = TransferHistory.items,
    private val localFingerprintProvider: () -> String = { "" },
    private val nowMillis: () -> Long = { HashUtils.currentTimeMillis() },
    private val tzOffsetMinutesProvider: () -> Int = { 0 },
) {
    private val _filter = MutableStateFlow(TimelineFilter())
    val filter: StateFlow<TimelineFilter> = _filter.asStateFlow()

    /** Reactive stream of filtered, day-grouped timeline entries. */
    val timelineGroups: Flow<List<TimelineDayGroup>> = combine(
        transfersFlow,
        clipboardItemsFlow,
        handoffStore.records,
        _filter,
    ) { transfers, clips, handoffs, currentFilter ->
        buildGroups(transfers, clips, handoffs, currentFilter)
    }

    suspend fun hydrate() {
        handoffStore.hydrate()
    }

    fun setFilter(filter: TimelineFilter) {
        _filter.value = filter
    }

    fun updateFilter(transform: (TimelineFilter) -> TimelineFilter) {
        _filter.value = transform(_filter.value)
    }

    /** Records a sent or received Handoff link into the persistent store so it appears in Timeline. */
    suspend fun recordHandoff(
        handoff: ParsedHandoff,
        direction: TimelineDirection,
        deviceFingerprint: String,
        deviceAlias: String,
        id: String = HashUtils.generateUUID(),
        timestampMillis: Long = nowMillis(),
    ): HandoffRecord = handoffStore.record(
        HandoffRecord(
            id = id,
            url = handoff.url,
            kind = handoff.kind.wireValue,
            timestampSec = handoff.timestampSec,
            title = handoff.title,
            direction = direction.name,
            deviceFingerprint = deviceFingerprint,
            deviceAlias = deviceAlias,
            timestampMillis = timestampMillis,
        ),
    )

    /** Synchronous snapshot query useful for search bars, tests, and non-Flow callers. */
    fun query(filter: TimelineFilter = _filter.value, now: Long = nowMillis(), tzOffsetMinutes: Int = tzOffsetMinutesProvider()): List<TimelineDayGroup> = buildGroups(
        transfers = transfersFlow.value,
        clips = clipboardItemsFlow.value,
        handoffs = handoffStore.records.value,
        filter = filter,
        now = now,
        tzOffsetMinutes = tzOffsetMinutes,
    )

    private fun buildGroups(
        transfers: List<TransferRecord>,
        clips: List<ClipboardHistoryItem>,
        handoffs: List<HandoffRecord>,
        filter: TimelineFilter,
        now: Long = nowMillis(),
        tzOffsetMinutes: Int = tzOffsetMinutesProvider(),
    ): List<TimelineDayGroup> {
        val localFp = localFingerprintProvider()
        val fingerprintByAlias = buildMap {
            for (clip in clips) {
                val alias = clip.sourceDeviceAlias.trim().lowercase()
                val fp = clip.sourceDeviceFingerprint.trim()
                if (alias.isNotEmpty() && fp.isNotEmpty()) putIfAbsent(alias, fp)
            }
            for (rec in handoffs) {
                val alias = rec.deviceAlias.trim().lowercase()
                val fp = rec.deviceFingerprint.trim()
                if (alias.isNotEmpty() && fp.isNotEmpty()) putIfAbsent(alias, fp)
            }
        }
        val transferEntries = transfers.map { rec ->
            val peer = rec.peerDevice.orEmpty().trim()
            val resolvedFp = fingerprintByAlias[peer.lowercase()] ?: peer
            TimelineAggregator.fromTransfer(
                id = rec.id,
                fileName = rec.name,
                direction = parseTransferDirection(rec.direction),
                deviceFingerprint = resolvedFp,
                deviceAlias = peer,
                timestampMillis = rec.timestamp,
                byteSize = rec.size,
                localPath = rec.uri,
                statusLabel = rec.status,
            )
        }
        val clipEntries = clips.map { clip ->
            val dir = when {
                localFp.isNotBlank() && clip.sourceDeviceFingerprint == localFp -> TimelineDirection.LOCAL
                clip.sourceDeviceFingerprint.isBlank() -> TimelineDirection.LOCAL
                else -> TimelineDirection.RECEIVED
            }
            TimelineAggregator.fromClipboard(clip, direction = dir)
        }
        val handoffEntries = handoffs.map { rec -> rec.toTimelineEntry() }

        return TimelineAggregator.aggregate(
            transfers = transferEntries,
            clips = clipEntries,
            handoffs = handoffEntries,
            filter = filter,
            nowMillis = now,
            tzOffsetMinutes = tzOffsetMinutes,
        )
    }

    private fun HandoffRecord.toTimelineEntry(): TimelineEntry {
        val parsedKind = when (kind.lowercase()) {
            FieldNames.KIND_MAP -> HandoffKind.MAP
            FieldNames.KIND_VIDEO -> HandoffKind.VIDEO
            else -> HandoffKind.WEB
        }
        val parsedDir = runCatching { TimelineDirection.valueOf(direction) }
            .getOrElse { TimelineDirection.RECEIVED }
        return TimelineAggregator.fromHandoff(
            id = id,
            handoff = ParsedHandoff(
                url = url,
                kind = parsedKind,
                timestampSec = timestampSec,
                title = title,
            ),
            direction = parsedDir,
            deviceFingerprint = deviceFingerprint,
            deviceAlias = deviceAlias,
            timestampMillis = timestampMillis,
        )
    }

    private fun parseTransferDirection(raw: String): TimelineDirection = when (raw.trim().lowercase()) {
        "sent", "send", "outbound", "upload" -> TimelineDirection.SENT
        "received", "receive", "inbound", "download" -> TimelineDirection.RECEIVED
        else -> TimelineDirection.LOCAL
    }
}
