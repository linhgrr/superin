package com.superin.apps.reminders

import android.content.res.Resources
import com.superin.apps.reminders.generated.ReminderOut
import com.superin.platform.sdk.generated.Repeat
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/** One localized line: "Every 2 weeks on Mon, Wed at 7:00 AM". */
fun ReminderOut.summary(resources: Resources, zone: ZoneId, locale: Locale): String {
    val repeat = repeat ?: return resources.getString(R.string.reminders_once, nextFireText(zone, locale))
    val time = LocalTime.parse(
        repeat.time,
    ).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale))
    val n = repeat.interval ?: 1
    return when (repeat.every) {
        Repeat.Every.day ->
            if (n == 1) {
                resources.getString(R.string.reminders_every_day, time)
            } else {
                resources.getString(R.string.reminders_every_n_days, n, time)
            }
        Repeat.Every.week -> {
            val days = repeat.weekdays.orEmpty().joinToString(", ") {
                DayOfWeek.of(it + 1).getDisplayName(TextStyle.SHORT, locale)
            }
            if (n == 1) {
                resources.getString(R.string.reminders_every_week, days, time)
            } else {
                resources.getString(R.string.reminders_every_n_weeks, n, days, time)
            }
        }
        Repeat.Every.month -> {
            val day = repeat.monthDay ?: 1
            if (n == 1) {
                resources.getString(R.string.reminders_every_month, day, time)
            } else {
                resources.getString(R.string.reminders_every_n_months, n, day, time)
            }
        }
    }
}

/** The next fire as a localized local date-time, e.g. "Sep 24, 2026, 7:00 AM". */
fun ReminderOut.nextFireText(zone: ZoneId, locale: Locale): String = serverInstant(nextFireAt).atZone(zone)
    .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(locale))
