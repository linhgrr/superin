package com.superin.apps.habits

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

class HabitGridTest {
    private val wednesday = LocalDate.of(2026, 10, 7)

    @Test
    fun `twelve weeks end with the week holding today, and the days after today are blank`() {
        val weeks = twelveWeeks(wednesday, DayOfWeek.MONDAY)

        assertEquals(12, weeks.size)
        assertTrue(weeks.all { it.size == 7 })
        assertEquals(LocalDate.of(2026, 7, 20), weeks.first().first())
        assertEquals(LocalDate.of(2026, 10, 5), weeks.last().first())
        assertEquals(listOf(wednesday, null, null, null, null), weeks.last().drop(2))
    }

    @Test
    fun `rows start on the locale's first day, and every day is inside the 84 the stats route returns`() {
        val weeks = twelveWeeks(wednesday, DayOfWeek.SUNDAY)

        assertEquals(LocalDate.of(2026, 10, 4), weeks.last().first())
        assertEquals(LocalDate.of(2026, 7, 19), weeks.first().first())
        assertTrue(weeks.flatten().filterNotNull().all { !it.isBefore(wednesday.minusDays(83)) })
    }
}
