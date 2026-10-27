package com.superin.apps.reminders

import com.superin.apps.reminders.generated.ReminderIn
import com.superin.apps.reminders.generated.ReminderOut
import com.superin.platform.sdk.generated.Repeat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.Locale

enum class RepeatKind { ONCE, DAY, WEEK, MONTH }

enum class DraftProblem { EMPTY_TEXT, TEXT_TOO_LONG, IN_PAST, NO_WEEKDAYS, ENDS_BEFORE_START }

private const val MAX_TEXT = 200

/**
 * What the reminder form edits, independent of Compose. [weekdays] uses the server's
 * numbering, 0 = Monday .. 6 = Sunday; [date] is the day of a one-time reminder and the
 * start of a repeating one. [until] is a repeat's last day, inclusive, or null for no end; a
 * one-time draft keeps it (switching kinds back and forth loses nothing) but never sends it.
 */
data class ReminderDraft(
    val text: String = "",
    val kind: RepeatKind = RepeatKind.DAY,
    val interval: Int = 1,
    val weekdays: Set<Int> = emptySet(),
    val monthDay: Int = 1,
    val date: LocalDate,
    val time: LocalTime,
    val until: LocalDate? = null,
) {
    fun problem(now: ZonedDateTime): DraftProblem? = when {
        text.isBlank() -> DraftProblem.EMPTY_TEXT
        text.trim().length > MAX_TEXT -> DraftProblem.TEXT_TOO_LONG
        kind == RepeatKind.ONCE && !ZonedDateTime.of(date, time, now.zone).isAfter(now) -> DraftProblem.IN_PAST
        kind == RepeatKind.WEEK && weekdays.isEmpty() -> DraftProblem.NO_WEEKDAYS
        kind != RepeatKind.ONCE && until != null && until < date -> DraftProblem.ENDS_BEFORE_START
        else -> null
    }

    fun toInput(zone: ZoneId): ReminderIn = when (kind) {
        RepeatKind.ONCE -> ReminderIn(
            text = text.trim(),
            at = ZonedDateTime.of(date, time, zone).toInstant().toString(),
        )
        else -> ReminderIn(text = text.trim(), repeat = toRepeat(zone))
    }

    private fun toRepeat(zone: ZoneId): Repeat = Repeat(
        every = when (kind) {
            RepeatKind.DAY -> Repeat.Every.day
            RepeatKind.WEEK -> Repeat.Every.week
            else -> Repeat.Every.month
        },
        interval = interval,
        weekdays = if (kind == RepeatKind.WEEK) weekdays.sorted() else null,
        monthDay = if (kind == RepeatKind.MONTH) monthDay else null,
        // Locale.ROOT: a wire value, and a locale with non-ASCII digits would corrupt it.
        time = String.format(Locale.ROOT, "%02d:%02d", time.hour, time.minute),
        start = date.toString(),
        tz = zone.id,
        // LocalDate.toString is ISO yyyy-MM-dd whatever the locale, as `start` above.
        until = until?.toString(),
    )

    companion object {
        fun new(now: ZonedDateTime): ReminderDraft {
            // Rounded up as one ZonedDateTime, not date and time separately: a time-only
            // round-up (23:30 -> 00:00) paired back with today's date would leave the
            // draft already in the past, since the rollover into tomorrow was dropped.
            val next = now.truncatedTo(ChronoUnit.HOURS).plusHours(1)
            return ReminderDraft(
                weekdays = setOf(next.dayOfWeek.value - 1),
                monthDay = next.dayOfMonth,
                date = next.toLocalDate(),
                time = next.toLocalTime(),
            )
        }

        fun from(r: ReminderOut, zone: ZoneId): ReminderDraft {
            val repeat = r.repeat
            if (repeat == null) {
                val at = OffsetDateTime.parse(requireNotNull(r.at)).atZoneSameInstant(zone)
                return ReminderDraft(
                    text = r.text,
                    kind = RepeatKind.ONCE,
                    date = at.toLocalDate(),
                    time = at.toLocalTime(),
                )
            }
            val start = LocalDate.parse(repeat.start)
            return ReminderDraft(
                text = r.text,
                kind = when (repeat.every) {
                    Repeat.Every.day -> RepeatKind.DAY
                    Repeat.Every.week -> RepeatKind.WEEK
                    Repeat.Every.month -> RepeatKind.MONTH
                },
                interval = repeat.interval ?: 1,
                weekdays = repeat.weekdays?.toSet() ?: setOf(start.dayOfWeek.value - 1),
                monthDay = repeat.monthDay ?: start.dayOfMonth,
                date = start,
                time = LocalTime.parse(repeat.time),
                until = repeat.until?.let(LocalDate::parse),
            )
        }
    }
}

internal fun serverInstant(iso: String): Instant = OffsetDateTime.parse(iso).toInstant()
