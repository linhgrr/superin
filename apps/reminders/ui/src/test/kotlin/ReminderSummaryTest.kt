package com.superin.apps.reminders

import com.superin.apps.reminders.generated.ReminderOut
import com.superin.platform.sdk.generated.Repeat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * The one-line summary the list row shows (Task 8). Pinned here, over real resources
 * and real `java.time` formatting, because a wrong plural or a wrong weekday order is
 * invisible from the Kotlin types alone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, qualifiers = "en")
class ReminderSummaryTest {
    // Asia/Ho_Chi_Minh is UTC+7 with no DST, so 07:00 local is always 00:00 UTC --
    // deterministic regardless of the host's own timezone or the date picked.
    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")
    private val resources = RuntimeEnvironment.getApplication().resources

    private fun reminder(repeat: Repeat?, at: String? = null) = ReminderOut(
        id = "1",
        text = "Shower",
        at = at,
        repeat = repeat,
        nextFireAt = at ?: "2026-09-25T00:00:00Z",
    )

    @Test
    fun `a daily reminder at interval 1 reads as Every day at the localized short time`() {
        val repeat = Repeat(every = Repeat.Every.day, time = "07:00", start = "2026-09-24", tz = zone.id)

        val summary = reminder(repeat).summary(resources, zone, Locale.US)

        // Built from java.time's own SHORT time formatter for Locale.US, not a hard-coded
        // literal: the JDK's CLDR data has changed the exact space character before "AM"
        // between releases, so the summary formatter and this expectation must derive it
        // from the same source rather than the test guessing a byte-for-byte constant.
        val shortTime = LocalTime.of(
            7,
            0,
        ).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(Locale.US))
        assertEquals("Every day at $shortTime", summary)
    }

    @Test
    fun `a daily reminder at interval 3 reads as Every 3 days`() {
        val repeat = Repeat(every = Repeat.Every.day, time = "07:00", start = "2026-09-24", tz = zone.id, interval = 3)

        val summary = reminder(repeat).summary(resources, zone, Locale.US)

        assertTrue(summary, summary.startsWith("Every 3 days at"))
    }

    @Test
    fun `a weekly reminder names its weekdays by their short display name`() {
        val repeat = Repeat(
            every = Repeat.Every.week,
            time = "07:00",
            start = "2026-09-24",
            tz = zone.id,
            weekdays = listOf(0, 2),
        )

        val summary = reminder(repeat).summary(resources, zone, Locale.US)

        assertTrue(summary, summary.contains("Mon"))
        assertTrue(summary, summary.contains("Wed"))
    }

    @Test
    fun `a monthly reminder names its day of month`() {
        val repeat =
            Repeat(every = Repeat.Every.month, time = "09:00", start = "2026-09-15", tz = zone.id, monthDay = 15)

        val summary = reminder(repeat).summary(resources, zone, Locale.US)

        assertTrue(summary, summary.startsWith("Monthly on day 15 at"))
    }

    @Test
    fun `repeatSummary says what the list row says`() {
        val repeat = Repeat(
            every = Repeat.Every.week,
            time = "07:00",
            start = "2026-09-24",
            tz = zone.id,
            interval = 2,
            weekdays = listOf(0, 2),
        )

        assertEquals(
            reminder(repeat).summary(resources, zone, Locale.US),
            repeatSummary(resources, Repeat.Every.week, 2, listOf(0, 2), null, "07:00", Locale.US),
        )
    }

    @Test
    fun `a one-shot reminder starts with Once`() {
        val summary = reminder(repeat = null, at = "2026-09-25T00:00:00Z").summary(resources, zone, Locale.US)

        assertTrue(summary, summary.startsWith("Once · "))
    }

    @Test
    @Config(qualifiers = "vi")
    fun `a daily reminder in Vietnamese starts with the Vietnamese phrase`() {
        val repeat = Repeat(every = Repeat.Every.day, time = "07:00", start = "2026-09-24", tz = zone.id)

        val summary = reminder(repeat).summary(resources, zone, Locale.forLanguageTag("vi"))

        assertTrue(summary, summary.startsWith("Hàng ngày lúc"))
    }

    @Test
    fun `nextFireText renders a non-empty localized local date-time`() {
        val text = reminder(repeat = null, at = "2026-09-25T00:00:00Z").nextFireText(zone, Locale.US)

        assertTrue(text, text.contains("2026"))
    }
}
