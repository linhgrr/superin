package com.superin.apps.reminders

import com.superin.apps.reminders.generated.ReminderIn
import com.superin.apps.reminders.generated.ReminderOut
import com.superin.platform.sdk.generated.Repeat
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * The form's pure model -- no Compose, no ViewModel, no transport -- so every rule the
 * editor enforces (Task 8) is pinned here instead of by driving a screen.
 */
class ReminderDraftTest {
    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")
    private val now = ZonedDateTime.of(2026, 9, 24, 14, 15, 0, 0, zone)

    @Test
    fun `new defaults to a daily repeat starting now, rounded up to the next hour`() {
        val draft = ReminderDraft.new(now)

        assertEquals(RepeatKind.DAY, draft.kind)
        assertEquals(1, draft.interval)
        assertEquals(setOf(now.dayOfWeek.value - 1), draft.weekdays)
        assertEquals(now.dayOfMonth, draft.monthDay)
        assertEquals(now.toLocalDate(), draft.date)
        assertEquals(LocalTime.of(15, 0), draft.time)
    }

    @Test
    fun `new rounds an exact hour up to the next one rather than keeping it`() {
        val onTheHour = now.withHour(14).withMinute(0)

        assertEquals(LocalTime.of(15, 0), ReminderDraft.new(onTheHour).time)
    }

    @Test
    fun `new at 23h30 rolls the date to tomorrow instead of pairing today's date with midnight`() {
        val lateNow = now.withHour(23).withMinute(30)

        val draft = ReminderDraft.new(lateNow).copy(text = "Take pills", kind = RepeatKind.ONCE)

        assertEquals(lateNow.toLocalDate().plusDays(1), draft.date)
        assertEquals(LocalTime.MIDNIGHT, draft.time)
        assertNull(draft.problem(lateNow))
    }

    @Test
    fun `blank text is a problem even when everything else is valid`() {
        val draft = validOnce().copy(text = "   ")

        assertEquals(DraftProblem.EMPTY_TEXT, draft.problem(now))
    }

    @Test
    fun `text over 200 characters is too long`() {
        val draft = validOnce().copy(text = "a".repeat(201))

        assertEquals(DraftProblem.TEXT_TOO_LONG, draft.problem(now))
    }

    @Test
    fun `text of exactly 200 characters is not too long`() {
        val draft = validOnce().copy(text = "a".repeat(200))

        assertNull(draft.problem(now))
    }

    @Test
    fun `a one-shot at or before now is in the past`() {
        val atNow = validOnce().copy(date = now.toLocalDate(), time = now.toLocalTime())
        val before = validOnce().copy(date = now.toLocalDate().minusDays(1), time = now.toLocalTime())

        assertEquals(DraftProblem.IN_PAST, atNow.problem(now))
        assertEquals(DraftProblem.IN_PAST, before.problem(now))
    }

    @Test
    fun `a one-shot after now is not in the past`() {
        val draft = validOnce().copy(date = now.toLocalDate(), time = now.toLocalTime().plusHours(1))

        assertNull(draft.problem(now))
    }

    @Test
    fun `a weekly repeat with no weekdays chosen is a problem`() {
        val draft = validWeek().copy(weekdays = emptySet())

        assertEquals(DraftProblem.NO_WEEKDAYS, draft.problem(now))
    }

    @Test
    fun `a valid draft of every kind has no problem`() {
        assertNull(validOnce().problem(now))
        assertNull(validDay().problem(now))
        assertNull(validWeek().problem(now))
        assertNull(validMonth().problem(now))
    }

    @Test
    fun `toInput for a one-shot carries the trimmed text and no repeat`() {
        val draft = ReminderDraft(
            text = "  Wake up  ",
            kind = RepeatKind.ONCE,
            date = LocalDate.of(2026, 9, 25),
            time = LocalTime.of(7, 0),
        )

        val input = draft.toInput(zone)

        assertEquals("Wake up", input.text)
        assertNull(input.repeat)
        val at = requireNotNull(input.at) { "expected an ISO instant, got null" }
        assertTrue("expected an ISO instant, got $at", at.endsWith("Z"))
        // 07:00 in Asia/Ho_Chi_Minh (UTC+7, no DST) is 00:00 UTC the same day.
        assertEquals(Instant.parse("2026-09-25T00:00:00Z"), Instant.parse(at))
    }

    @Test
    fun `toInput for a daily repeat sends every, time, start and tz but no weekdays or month_day`() {
        val draft = ReminderDraft(
            text = "  Stretch  ",
            kind = RepeatKind.DAY,
            interval = 3,
            date = LocalDate.of(2026, 9, 24),
            time = LocalTime.of(7, 5),
        )

        val repeat = draft.toInput(zone).repeat!!

        assertEquals("Stretch", draft.toInput(zone).text)
        assertEquals(Repeat.Every.day, repeat.every)
        assertEquals(3, repeat.interval)
        assertEquals("07:05", repeat.time)
        assertEquals("2026-09-24", repeat.start)
        assertEquals("Asia/Ho_Chi_Minh", repeat.tz)
        assertNull(repeat.weekdays)
        assertNull(repeat.monthDay)
    }

    @Test
    fun `toInput for a weekly repeat sends sorted weekdays and no month_day`() {
        val draft = validWeek().copy(weekdays = setOf(3, 1))

        val repeat = draft.toInput(zone).repeat!!

        assertEquals(Repeat.Every.week, repeat.every)
        assertEquals(listOf(1, 3), repeat.weekdays)
        assertNull(repeat.monthDay)
    }

    @Test
    fun `toInput for a monthly repeat sends month_day and no weekdays`() {
        val draft = validMonth().copy(monthDay = 15)

        val repeat = draft.toInput(zone).repeat!!

        assertEquals(Repeat.Every.month, repeat.every)
        assertEquals(15, repeat.monthDay)
        assertNull(repeat.weekdays)
    }

    @Test
    fun `from round-trips a one-shot reminder's instant through toInput`() {
        val at = "2026-09-25T00:00:00Z"
        val out = reminderOut(at = at, repeat = null)

        val roundTripped = ReminderDraft.from(out, zone).toInput(zone)

        assertEquals(out.text, roundTripped.text)
        assertNull(roundTripped.repeat)
        assertEquals(Instant.parse(at), Instant.parse(roundTripped.at!!))
    }

    @Test
    fun `from round-trips a daily repeat through toInput`() {
        val repeat = Repeat(
            every = Repeat.Every.day,
            time = "07:00",
            start = "2026-09-24",
            tz = "Asia/Ho_Chi_Minh",
            interval = 3,
        )
        val out = reminderOut(at = null, repeat = repeat)

        val roundTripped = ReminderDraft.from(out, zone).toInput(zone).repeat!!

        assertEquals(repeat, roundTripped)
    }

    @Test
    fun `from round-trips a weekly repeat through toInput`() {
        val repeat = Repeat(
            every = Repeat.Every.week,
            time = "18:30",
            start = "2026-09-24",
            tz = "Asia/Ho_Chi_Minh",
            interval = 2,
            weekdays = listOf(0, 2),
        )
        val out = reminderOut(at = null, repeat = repeat)

        val roundTripped = ReminderDraft.from(out, zone).toInput(zone).repeat!!

        assertEquals(repeat, roundTripped)
    }

    @Test
    fun `from round-trips a monthly repeat through toInput`() {
        val repeat = Repeat(
            every = Repeat.Every.month,
            time = "09:00",
            start = "2026-09-24",
            tz = "Asia/Ho_Chi_Minh",
            interval = 1,
            monthDay = 15,
        )
        val out = reminderOut(at = null, repeat = repeat)

        val roundTripped = ReminderDraft.from(out, zone).toInput(zone).repeat!!

        assertEquals(repeat, roundTripped)
    }

    @Test
    fun `from defaults a missing interval and weekdays to the server's own defaults`() {
        val repeat = Repeat(
            every = Repeat.Every.week,
            time = "07:00",
            // A Monday, so the fallback weekday below is checkable independent of ReminderDraft.
            start = "2026-09-21",
            tz = "Asia/Ho_Chi_Minh",
            interval = null,
            weekdays = null,
        )
        val out = reminderOut(at = null, repeat = repeat)

        val draft = ReminderDraft.from(out, zone)

        assertEquals(1, draft.interval)
        assertEquals(setOf(0), draft.weekdays)
    }

    @Test
    fun `an end day round-trips through toInput and from`() {
        val repeat = Repeat(
            every = Repeat.Every.day,
            time = "08:00",
            start = "2026-09-24",
            tz = "Asia/Ho_Chi_Minh",
            interval = 1,
            until = "2026-09-28",
        )
        val out = reminderOut(at = null, repeat = repeat)

        val draft = ReminderDraft.from(out, zone)

        assertEquals(LocalDate.of(2026, 9, 28), draft.until)
        assertEquals(repeat, draft.toInput(zone).repeat)
    }

    @Test
    fun `a repeat with no end sends no until`() {
        assertNull(validDay().toInput(zone).repeat!!.until)
    }

    @Test
    fun `a one-time draft drops its end day`() {
        val draft = validOnce().copy(until = now.toLocalDate().plusDays(3))

        // The body the server receives, so a stray end anywhere in it would show.
        val body = Json.encodeToString(ReminderIn.serializer(), draft.toInput(zone))

        assertFalse(body, body.contains("until"))
        assertNull(draft.problem(now))
    }

    @Test
    fun `an end before the start is a problem, an end on the start day is not`() {
        val start = validDay().date

        assertEquals(DraftProblem.ENDS_BEFORE_START, validDay().copy(until = start.minusDays(1)).problem(now))
        assertNull(validDay().copy(until = start).problem(now))
        assertNull(validDay().copy(until = start.plusDays(4)).problem(now))
    }

    @Test
    fun `an end before the start is checked after the missing weekdays`() {
        val draft = validWeek().copy(weekdays = emptySet(), until = validWeek().date.minusDays(1))

        assertEquals(DraftProblem.NO_WEEKDAYS, draft.problem(now))
    }

    private fun validOnce() = ReminderDraft(
        text = "Take pills",
        kind = RepeatKind.ONCE,
        date = now.toLocalDate(),
        time = now.toLocalTime().plusHours(1),
    )

    private fun validDay() =
        ReminderDraft(text = "Stretch", kind = RepeatKind.DAY, date = now.toLocalDate(), time = LocalTime.of(7, 0))

    private fun validWeek() = ReminderDraft(
        text = "Gym",
        kind = RepeatKind.WEEK,
        weekdays = setOf(0, 2),
        date = now.toLocalDate(),
        time = LocalTime.of(7, 0),
    )

    private fun validMonth() = ReminderDraft(
        text = "Pay rent",
        kind = RepeatKind.MONTH,
        monthDay = 1,
        date = now.toLocalDate(),
        time = LocalTime.of(9, 0),
    )

    private fun reminderOut(at: String?, repeat: Repeat?) =
        ReminderOut(id = "1", text = "Shower", at = at, repeat = repeat, nextFireAt = at ?: "2026-09-24T00:00:00Z")
}
