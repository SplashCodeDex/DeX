package com.dexstudios.dex.core.domain.timeline

import com.dexstudios.dex.core.domain.clipboard.ClipboardHistoryItem
import com.dexstudios.dex.core.domain.clipboard.ClipboardItemKind
import com.dexstudios.dex.core.domain.handoff.HandoffKind
import com.dexstudios.dex.core.domain.handoff.ParsedHandoff
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class TimelineAggregatorTest {

    @Test
    fun `civil date math handles epoch leap year and calendar dates accurately`() {
        assertEquals(CivilDate(1970, 1, 1), CivilDateUtils.epochDayToCivilDate(0L))
        assertEquals("1970-01-01", CivilDateUtils.epochDayToCivilDate(0L).toIsoDate())

        // 2024-02-29 is epoch day 19782 (leap day).
        assertEquals(CivilDate(2024, 2, 29), CivilDateUtils.epochDayToCivilDate(19_782L))
        assertEquals("2024/02", CivilDateUtils.epochDayToCivilDate(19_782L).toYearMonthPath())

        // 2026-12-10 UTC noon
        val dec10 = 20_797L * 86_400_000L + 12L * 3_600_000L
        assertEquals(CivilDate(2026, 12, 10), CivilDateUtils.epochMillisToCivilDate(dec10))
    }

    @Test
    fun `aggregates transfers clips and handoffs grouped into Today Yesterday and CalendarDate`() {
        val dayMs = 86_400_000L
        // Anchor: 2026-12-10 15:00 UTC (epochDay = 20797)
        val now = 20_797L * dayMs + 15L * 3_600_000L

        val transferToday = TimelineAggregator.fromTransfer(
            id = "t-1",
            fileName = "QuarterlyReport.pdf",
            direction = TimelineDirection.RECEIVED,
            deviceFingerprint = "fp-phone",
            deviceAlias = "Pixel 9",
            timestampMillis = now - 60_000L,
            byteSize = 409_600L,
            mimeType = "application/pdf",
        )
        val clipToday = TimelineAggregator.fromClipboard(
            item = ClipboardHistoryItem(
                id = "c-1",
                kind = ClipboardItemKind.TEXT,
                text = "https://kotlinlang.org",
                sourceDeviceFingerprint = "fp-mac",
                sourceDeviceAlias = "MacBook Pro",
                createdAtMillis = now - 30_000L,
            ),
            direction = TimelineDirection.SENT,
        )
        val handoffYesterday = TimelineAggregator.fromHandoff(
            id = "h-1",
            handoff = ParsedHandoff(
                url = "https://youtu.be/abc?t=45",
                kind = HandoffKind.VIDEO,
                timestampSec = 45L,
                title = "Compose Talk",
            ),
            direction = TimelineDirection.SENT,
            deviceFingerprint = "fp-phone",
            deviceAlias = "Pixel 9",
            timestampMillis = now - dayMs,
        )
        val transferOlder = TimelineAggregator.fromTransfer(
            id = "t-old",
            fileName = "Vacation.jpg",
            direction = TimelineDirection.RECEIVED,
            deviceFingerprint = "fp-phone",
            deviceAlias = "Pixel 9",
            timestampMillis = now - 3L * dayMs,
            byteSize = 1_500_000L,
        )

        val groups = TimelineAggregator.aggregate(
            transfers = listOf(transferToday, transferOlder),
            clips = listOf(clipToday),
            handoffs = listOf(handoffYesterday),
            nowMillis = now,
        )

        assertEquals(3, groups.size)
        assertEquals("Today", groups[0].label)
        assertIs<TimelineDayKey.Today>(groups[0].key)
        // Newest-first inside Today: clipToday before transferToday.
        assertEquals(listOf("c-1", "t-1"), groups[0].entries.map { it.id })

        assertEquals("Yesterday", groups[1].label)
        assertIs<TimelineDayKey.Yesterday>(groups[1].key)
        assertEquals(listOf("h-1"), groups[1].entries.map { it.id })

        assertEquals("2026-12-07", groups[2].label)
        assertIs<TimelineDayKey.CalendarDate>(groups[2].key)
        assertEquals(listOf("t-old"), groups[2].entries.map { it.id })

        // Filter by type + device + multi-word query.
        val filtered = TimelineAggregator.aggregate(
            transfers = listOf(transferToday, transferOlder),
            clips = listOf(clipToday),
            handoffs = listOf(handoffYesterday),
            filter = TimelineFilter(
                types = setOf(TimelineEntryType.TRANSFER, TimelineEntryType.HANDOFF),
                deviceFingerprint = "fp-phone",
                query = "compose pixel",
            ),
            nowMillis = now,
        )
        assertEquals(1, filtered.size)
        assertEquals(listOf("h-1"), filtered.single().entries.map { it.id })
    }
}
