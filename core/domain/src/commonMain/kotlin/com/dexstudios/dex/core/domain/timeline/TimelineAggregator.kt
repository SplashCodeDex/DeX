package com.dexstudios.dex.core.domain.timeline

import com.dexstudios.dex.core.domain.clipboard.ClipboardHistoryItem
import com.dexstudios.dex.core.domain.clipboard.ClipboardItemKind
import com.dexstudios.dex.core.domain.handoff.ParsedHandoff

/** Pure-KMP Gregorian calendar date (zero JVM `java.time` dependency). */
data class CivilDate(val year: Int, val month: Int, val day: Int) {
    fun toIsoDate(): String {
        val y = year.toString().padStart(4, '0')
        val m = month.toString().padStart(2, '0')
        val d = day.toString().padStart(2, '0')
        return "$y-$m-$d"
    }

    fun toYearMonthPath(): String {
        val y = year.toString().padStart(4, '0')
        val m = month.toString().padStart(2, '0')
        return "$y/$m"
    }
}

/**
 * Pure-KMP civil calendar utilities based on Howard Hinnant's public-domain Gregorian
 * day-count formulas. Exact across leap years and negative timestamps on every KMP target.
 */
object CivilDateUtils {
    private const val MILLIS_PER_DAY = 86_400_000L
    private const val MILLIS_PER_MINUTE = 60_000L

    fun epochMillisToEpochDay(epochMillis: Long, tzOffsetMinutes: Int = 0): Long {
        val adjusted = epochMillis + tzOffsetMinutes * MILLIS_PER_MINUTE
        val quotient = adjusted / MILLIS_PER_DAY
        return if (adjusted < 0L && adjusted % MILLIS_PER_DAY != 0L) quotient - 1L else quotient
    }

    fun epochDayToCivilDate(epochDay: Long): CivilDate {
        val z = epochDay + 719_468L
        val era = (if (z >= 0L) z else z - 146_096L) / 146_097L
        val doe = (z - era * 146_097L).toInt()
        val yoe = (doe - doe / 1_460 + doe / 36_524 - doe / 146_096) / 365
        val y = yoe + era * 400L
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val day = doy - (153 * mp + 2) / 5 + 1
        val month = mp + if (mp < 10) 3 else -9
        val year = (y + if (month <= 2) 1L else 0L).toInt()
        return CivilDate(year = year, month = month, day = day)
    }

    fun epochMillisToCivilDate(epochMillis: Long, tzOffsetMinutes: Int = 0): CivilDate = epochDayToCivilDate(epochMillisToEpochDay(epochMillis, tzOffsetMinutes))
}

enum class TimelineEntryType {
    TRANSFER,
    CLIPBOARD,
    HANDOFF,
}

enum class TimelineDirection {
    SENT,
    RECEIVED,
    LOCAL,
}

/** One entry in the Unified Searchable Timeline (files, clipboard clips, or Handoff links). */
data class TimelineEntry(
    val id: String,
    val type: TimelineEntryType,
    val direction: TimelineDirection,
    val title: String,
    val subtitle: String = "",
    val searchableText: String = "",
    val deviceFingerprint: String,
    val deviceAlias: String,
    val timestampMillis: Long,
    val mimeType: String? = null,
    val byteSize: Long? = null,
    val actionUri: String? = null,
    val payloadRef: String? = null,
)

/** Filter criteria for [TimelineAggregator.aggregate]. Empty [types] matches all categories. */
data class TimelineFilter(val types: Set<TimelineEntryType> = emptySet(), val deviceFingerprint: String? = null, val direction: TimelineDirection? = null, val query: String = "")

sealed interface TimelineDayKey {
    data object Today : TimelineDayKey

    data object Yesterday : TimelineDayKey

    data class CalendarDate(val date: CivilDate) : TimelineDayKey
}

data class TimelineDayGroup(val key: TimelineDayKey, val label: String, val epochDay: Long, val entries: List<TimelineEntry>)

/**
 * Unified Searchable Timeline aggregator (Phase 3 & 10):
 * Merges Transfer History, Clipboard History, and Handoff links into one searchable,
 * day-grouped feed (`Today`, `Yesterday`, or `YYYY-MM-DD`) filterable by type, device,
 * direction, and multi-term search query.
 */
object TimelineAggregator {
    fun fromTransfer(
        id: String,
        fileName: String,
        direction: TimelineDirection,
        deviceFingerprint: String,
        deviceAlias: String,
        timestampMillis: Long,
        byteSize: Long,
        mimeType: String? = null,
        localPath: String? = null,
        statusLabel: String = "",
    ): TimelineEntry = TimelineEntry(
        id = id,
        type = TimelineEntryType.TRANSFER,
        direction = direction,
        title = fileName,
        subtitle = statusLabel.ifBlank { deviceAlias },
        searchableText = "$fileName $deviceAlias ${mimeType.orEmpty()} $statusLabel".trim(),
        deviceFingerprint = deviceFingerprint,
        deviceAlias = deviceAlias,
        timestampMillis = timestampMillis,
        mimeType = mimeType,
        byteSize = byteSize,
        payloadRef = localPath,
    )

    fun fromClipboard(item: ClipboardHistoryItem, direction: TimelineDirection = TimelineDirection.LOCAL): TimelineEntry {
        val title = when (item.kind) {
            ClipboardItemKind.TEXT -> item.text?.trim().orEmpty().ifBlank { "Text clip" }
            ClipboardItemKind.IMAGE -> "Image (${item.mimeType ?: "image/png"})"
        }
        val firstAction = item.chips.firstOrNull()?.actionUri
        val chipText = item.chips.joinToString(" ") { "${it.label} ${it.value}" }
        return TimelineEntry(
            id = item.id,
            type = TimelineEntryType.CLIPBOARD,
            direction = direction,
            title = title,
            subtitle = item.sourceApp ?: item.sourceDeviceAlias,
            searchableText = "$title ${item.sourceApp.orEmpty()} ${item.sourceDeviceAlias} $chipText".trim(),
            deviceFingerprint = item.sourceDeviceFingerprint,
            deviceAlias = item.sourceDeviceAlias,
            timestampMillis = item.createdAtMillis,
            mimeType = item.mimeType,
            byteSize = item.byteSize.takeIf { it > 0L },
            actionUri = firstAction,
            payloadRef = item.blobRef,
        )
    }

    fun fromHandoff(id: String, handoff: ParsedHandoff, direction: TimelineDirection, deviceFingerprint: String, deviceAlias: String, timestampMillis: Long): TimelineEntry = TimelineEntry(
        id = id,
        type = TimelineEntryType.HANDOFF,
        direction = direction,
        title = handoff.title?.ifBlank { null } ?: handoff.url,
        subtitle = handoff.url,
        searchableText = "${handoff.title.orEmpty()} ${handoff.url} ${handoff.kind.wireValue} $deviceAlias".trim(),
        deviceFingerprint = deviceFingerprint,
        deviceAlias = deviceAlias,
        timestampMillis = timestampMillis,
        actionUri = handoff.url,
    )

    /**
     * Merges, deduplicates, filters, sorts newest-first, and groups timeline entries into
     * `Today`, `Yesterday`, and `YYYY-MM-DD` day buckets.
     */
    fun aggregate(
        transfers: List<TimelineEntry> = emptyList(),
        clips: List<TimelineEntry> = emptyList(),
        handoffs: List<TimelineEntry> = emptyList(),
        filter: TimelineFilter = TimelineFilter(),
        nowMillis: Long,
        tzOffsetMinutes: Int = 0,
    ): List<TimelineDayGroup> {
        val mergedByKey = LinkedHashMap<Pair<TimelineEntryType, String>, TimelineEntry>()
        for (entry in transfers + clips + handoffs) {
            val key = entry.type to entry.id
            val existing = mergedByKey[key]
            if (existing == null || entry.timestampMillis >= existing.timestampMillis) {
                mergedByKey[key] = entry
            }
        }

        val queryTokens = filter.query.trim().lowercase()
            .split(Regex("""\s+"""))
            .filter { it.isNotEmpty() }

        val filtered = mergedByKey.values.filter { entry ->
            if (filter.types.isNotEmpty() && entry.type !in filter.types) return@filter false
            if (!filter.deviceFingerprint.isNullOrBlank() && entry.deviceFingerprint != filter.deviceFingerprint) return@filter false
            if (filter.direction != null && entry.direction != filter.direction) return@filter false
            if (queryTokens.isEmpty()) return@filter true

            val haystack = buildString {
                append(entry.title)
                append(' ')
                append(entry.subtitle)
                append(' ')
                append(entry.searchableText)
                append(' ')
                append(entry.deviceAlias)
                append(' ')
                append(entry.actionUri.orEmpty())
            }.lowercase()
            queryTokens.all { token -> haystack.contains(token) }
        }

        if (filtered.isEmpty()) return emptyList()

        val todayEpochDay = CivilDateUtils.epochMillisToEpochDay(nowMillis, tzOffsetMinutes)
        val yesterdayEpochDay = todayEpochDay - 1L

        val grouped = filtered.groupBy { entry ->
            CivilDateUtils.epochMillisToEpochDay(entry.timestampMillis, tzOffsetMinutes)
        }

        return grouped.entries
            .sortedByDescending { it.key }
            .map { (epochDay, dayEntries) ->
                val (dayKey, label) = when (epochDay) {
                    todayEpochDay -> TimelineDayKey.Today to "Today"

                    yesterdayEpochDay -> TimelineDayKey.Yesterday to "Yesterday"

                    else -> {
                        val date = CivilDateUtils.epochDayToCivilDate(epochDay)
                        TimelineDayKey.CalendarDate(date) to date.toIsoDate()
                    }
                }
                val sortedEntries = dayEntries.sortedWith(
                    compareByDescending<TimelineEntry> { it.timestampMillis }.thenBy { it.id },
                )
                TimelineDayGroup(
                    key = dayKey,
                    label = label,
                    epochDay = epochDay,
                    entries = sortedEntries,
                )
            }
    }
}
