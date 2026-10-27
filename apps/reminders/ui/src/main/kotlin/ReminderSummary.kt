package com.superin.apps.reminders

import android.content.res.Resources
import android.text.format.DateFormat
import com.superin.apps.reminders.generated.ReminderOut
import com.superin.platform.sdk.generated.Repeat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/**
 * One localized line: "Every 2 weeks on Mon, Wed at 7:00 AM", and " until Oct 31" for a repeat
 * that ends. [today] decides whether that end names its year.
 */
fun ReminderOut.summary(resources: Resources, zone: ZoneId, locale: Locale, today: LocalDate): String {
    val repeat = repeat ?: return resources.getString(R.string.reminders_once, nextFireText(zone, locale))
    return repeatSummary(
        resources,
        repeat.every,
        repeat.interval ?: 1,
        repeat.weekdays.orEmpty(),
        repeat.monthDay,
        repeat.time,
        locale,
        repeat.until?.let(LocalDate::parse),
        today,
    )
}

/** The repeat in words, from its fields alone: what both the list row and the chat card show. */
internal fun repeatSummary(
    resources: Resources,
    every: Repeat.Every,
    interval: Int,
    weekdays: List<Int>,
    monthDay: Int?,
    time: String,
    locale: Locale,
    until: LocalDate?,
    today: LocalDate,
): String {
    val at = LocalTime.parse(time).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale))
    val n = interval
    val base = when (every) {
        Repeat.Every.day ->
            if (n == 1) {
                resources.getString(R.string.reminders_every_day, at)
            } else {
                resources.getString(R.string.reminders_every_n_days, n, at)
            }
        Repeat.Every.week -> {
            val days = weekdays.joinToString(", ") {
                DayOfWeek.of(it + 1).getDisplayName(TextStyle.SHORT, locale)
            }
            if (n == 1) {
                resources.getString(R.string.reminders_every_week, days, at)
            } else {
                resources.getString(R.string.reminders_every_n_weeks, n, days, at)
            }
        }
        Repeat.Every.month -> {
            val day = monthDay ?: 1
            if (n == 1) {
                resources.getString(R.string.reminders_every_month, day, at)
            } else {
                resources.getString(R.string.reminders_every_n_months, n, day, at)
            }
        }
    }
    return if (until == null) {
        base
    } else {
        resources.getString(R.string.reminders_repeat_until, base, endDate(until, today, locale))
    }
}

/**
 * A repeat's last day, short: "Oct 31" / "31 thg 10" this year, "Oct 31, 2027" in another. The
 * platform's best pattern for the locale, so the order of day and month is the locale's own.
 */
private fun endDate(date: LocalDate, today: LocalDate, locale: Locale): String {
    val skeleton = if (date.year == today.year) "MMMd" else "yMMMd"
    return date.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale))
}

/** The next fire as a localized local date-time, e.g. "Sep 24, 2026, 7:00 AM". */
fun ReminderOut.nextFireText(zone: ZoneId, locale: Locale): String = serverInstant(nextFireAt).atZone(zone)
    .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(locale))
