package com.superin.apps.journal

import com.superin.apps.journal.generated.EntryOut
import com.superin.apps.journal.generated.EntryRestore
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * The mood-trend line (spec §5.4): x is the day of the month and y the mood score. A day with
 * several entries plots their average, and a day with none is no point, so the line joins the
 * logged days. In day order, whatever order [entries] came in.
 */
internal fun trendPoints(entries: List<EntryOut>): List<Pair<Int, Float>> = entries
    .groupBy { LocalDate.parse(it.day).dayOfMonth }
    .map { (day, onDay) -> day to onDay.map { Mood.of(it).score }.average().toFloat() }
    .sortedBy { it.first }

/** The "mostly {mood}" of the trend's TalkBack line: the mood with the most entries, a tie going to the better one. */
internal fun dominantMood(entries: List<EntryOut>): Mood? = entries
    .groupingBy { Mood.of(it) }
    .eachCount()
    .maxWithOrNull(compareBy<Map.Entry<Mood, Int>> { it.value }.thenBy { it.key.score })
    ?.key

/**
 * When [entry] was written, in [zone], but only if that was on the entry's own day (spec §5.4): a
 * back-dated entry's time is when it was written, not a time on that day. OffsetDateTime, not
 * `Instant.parse`, which refuses the "+00:00" form on API 26 (NotesViewModel).
 */
internal fun shownTime(entry: EntryOut, zone: ZoneId): LocalTime? {
    val written = OffsetDateTime.parse(entry.createdAt).atZoneSameInstant(zone)
    return written.toLocalTime().takeIf { written.toLocalDate() == LocalDate.parse(entry.day) }
}

internal enum class RelativeDay { Today, Yesterday, Other }

internal fun relativeDay(day: LocalDate, today: LocalDate): RelativeDay = when (day) {
    today -> RelativeDay.Today
    today.minusDays(1) -> RelativeDay.Yesterday
    else -> RelativeDay.Other
}

/** The whole row as the restore body: Undo puts back exactly what DELETE returned, its times included. */
internal fun EntryOut.toRestore(): EntryRestore = EntryRestore(
    text = text,
    mood = EntryRestore.Mood.entries.first { it.value == mood.value },
    day = day,
    createdAt = createdAt,
    updatedAt = updatedAt,
)
