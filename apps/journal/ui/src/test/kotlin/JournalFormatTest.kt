package com.superin.apps.journal

import com.superin.apps.journal.generated.EntryOut
import com.superin.apps.journal.generated.EntryRestore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

private fun entry(day: String, mood: EntryOut.Mood, createdAt: String = "${day}T09:00:00Z") = EntryOut(
    id = "e-$day-${mood.value}",
    text = "t",
    mood = mood,
    day = day,
    createdAt = createdAt,
    updatedAt = createdAt,
)

class JournalFormatTest {
    @Test
    fun `trendPoints averages one day's entries and skips days with none, in day order`() {
        // The server's order: newest day first.
        val entries = listOf(
            entry("2026-10-09", EntryOut.Mood.bad),
            entry("2026-10-05", EntryOut.Mood.great),
            entry("2026-10-05", EntryOut.Mood.low),
            entry("2026-10-01", EntryOut.Mood.okay),
        )

        // The 5th is (5 + 2) / 2; the days between are not points.
        assertEquals(listOf(1 to 3f, 5 to 3.5f, 9 to 1f), trendPoints(entries))
    }

    @Test
    fun `trendPoints plots by the entry's day, not the UTC date it was written`() {
        // Written 00:30 on 1 Oct in UTC+7 = 17:30 UTC on 30 Sep: still the 1st's point.
        val late = entry("2026-10-01", EntryOut.Mood.great, createdAt = "2026-09-30T17:30:00Z")

        assertEquals(listOf(1 to 5f), trendPoints(listOf(late)))
    }

    @Test
    fun `a month with no entries has no points`() {
        assertEquals(emptyList<Pair<Int, Float>>(), trendPoints(emptyList()))
    }

    @Test
    fun `dominantMood is the most frequent mood, a tie goes to the better one, and none without entries`() {
        val lows = listOf(
            entry("2026-10-01", EntryOut.Mood.low),
            entry("2026-10-02", EntryOut.Mood.low),
            entry("2026-10-03", EntryOut.Mood.great),
        )
        assertEquals(Mood.Low, dominantMood(lows))
        val tie = listOf(entry("2026-10-01", EntryOut.Mood.low), entry("2026-10-02", EntryOut.Mood.good))
        assertEquals(Mood.Good, dominantMood(tie))
        assertNull(dominantMood(emptyList()))
    }

    @Test
    fun `shownTime is the local time only when the entry was written on its own day`() {
        val vietnam = ZoneId.of("Asia/Ho_Chi_Minh")
        // 17:30 UTC on the 5th is 00:30 on the 6th in Ho Chi Minh City: the 6th's entry, written that night.
        val lateNight = entry("2026-10-06", EntryOut.Mood.okay, createdAt = "2026-10-05T17:30:00Z")
        assertEquals(LocalTime.of(0, 30), shownTime(lateNight, vietnam))
        // In UTC the same instant is still the 5th: not the entry's day, so no time.
        assertNull(shownTime(lateNight, ZoneOffset.UTC))
        // Back-dated: written on the 5th about the 2nd.
        assertNull(shownTime(entry("2026-10-02", EntryOut.Mood.okay, createdAt = "2026-10-05T08:00:00Z"), vietnam))
    }

    @Test
    fun `shownTime reads the +00 00 offset form that Instant parse refuses on API 26`() {
        val written = entry("2026-10-05", EntryOut.Mood.good, createdAt = "2026-10-05T09:40:00+00:00")
        assertEquals(LocalTime.of(9, 40), shownTime(written, ZoneOffset.UTC))
    }

    @Test
    fun `relative day`() {
        val today = LocalDate.of(2026, 10, 5)
        assertEquals(RelativeDay.Today, relativeDay(today, today))
        assertEquals(RelativeDay.Yesterday, relativeDay(today.minusDays(1), today))
        assertEquals(RelativeDay.Other, relativeDay(today.minusDays(2), today))
        assertEquals(RelativeDay.Other, relativeDay(today.plusDays(1), today))
    }

    @Test
    fun `toRestore carries the whole row, its times included`() {
        val row = EntryOut(
            id = "e1",
            text = "Hôm nay 🌤️\nrất ổn",
            mood = EntryOut.Mood.low,
            day = "2026-10-04",
            createdAt = "2026-10-04T21:00:00Z",
            updatedAt = "2026-10-05T08:00:00Z",
        )
        val expected = EntryRestore(
            text = "Hôm nay 🌤️\nrất ổn",
            mood = EntryRestore.Mood.low,
            day = "2026-10-04",
            createdAt = "2026-10-04T21:00:00Z",
            updatedAt = "2026-10-05T08:00:00Z",
        )
        assertEquals(expected, row.toRestore())
    }

    @Test
    fun `every server mood maps to its own entry, scored bad 1 to great 5, and an unknown code to null`() {
        assertEquals(listOf("great", "good", "okay", "low", "bad"), Mood.entries.map { it.wire })
        assertEquals(listOf(5, 4, 3, 2, 1), Mood.entries.map { it.score })
        EntryOut.Mood.entries.forEach { assertEquals(it.value, Mood.of(entry("2026-10-01", it)).wire) }
        assertNull(Mood.of("ecstatic"))
    }
}
