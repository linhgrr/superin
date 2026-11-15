package com.superin.apps.expenses

import android.text.format.DateFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A month that does not start on the 1st, as its days (pay-period spec §5.2): "15 thg 10 – 14 thg 11",
 * "Oct 15 – Nov 14". [to] is the last day, inclusive. Both ends carry the year when the range crosses one or is not in
 * [today]'s, so a past year's month never reads as this one.
 */
internal fun periodLabel(from: LocalDate, to: LocalDate, today: LocalDate, locale: Locale): String {
    val format = dayFormat(withYear = from.year != to.year || to.year != today.year, locale)
    return "${from.format(format)} – ${to.format(format)}"
}

/** One end of a [periodLabel] alone, e.g. the day a budget applies from: its year only when not [today]'s. */
internal fun periodDay(day: LocalDate, today: LocalDate, locale: Locale): String =
    day.format(dayFormat(withYear = day.year != today.year, locale))

/**
 * What the month switcher shows in place of the month's name: the range when the user's month starts after the 1st,
 * null (the name, "Tháng 11 năm 2026") when it starts on the 1st or the server sent no days.
 */
internal fun ExpensesContent.switcherLabel(today: LocalDate, locale: Locale): String? {
    val from = fromDay ?: return null
    val to = toDay ?: return null
    return if (startDay == 1) null else periodLabel(from, to, today, locale)
}

// The locale's own day-and-short-month skeleton, never a hand-built order.
private fun dayFormat(withYear: Boolean, locale: Locale): DateTimeFormatter =
    DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, if (withYear) "dMMMyyyy" else "dMMM"), locale)
