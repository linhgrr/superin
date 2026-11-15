package com.superin.apps.expenses

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.util.Locale

// Robolectric for android.text.format.DateFormat, which picks each locale's own day-month order.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class PeriodFormatTest {
    private val vi = Locale.forLanguageTag("vi-VN")
    private val today = LocalDate.of(2026, 11, 5)

    @Test
    fun `a range in this year reads day and short month at both ends`() {
        val from = LocalDate.of(2026, 10, 15)
        val to = LocalDate.of(2026, 11, 14)

        assertEquals("15 thg 10 – 14 thg 11", periodLabel(from, to, today, vi))
        assertEquals("Oct 15 – Nov 14", periodLabel(from, to, today, Locale.US))
    }

    @Test
    fun `a range crossing into a new year shows the year at both ends`() {
        val from = LocalDate.of(2026, 12, 15)
        val to = LocalDate.of(2027, 1, 14)

        assertEquals("Dec 15, 2026 – Jan 14, 2027", periodLabel(from, to, today, Locale.US))
        assertEquals("15 thg 12, 2026 – 14 thg 1, 2027", periodLabel(from, to, today, vi))
    }

    @Test
    fun `a range from an earlier year shows its year`() {
        val from = LocalDate.of(2025, 10, 15)
        val to = LocalDate.of(2025, 11, 14)

        assertEquals("Oct 15, 2025 – Nov 14, 2025", periodLabel(from, to, today, Locale.US))
    }

    @Test
    fun `a single day reads like a range end, its year only when not this one`() {
        assertEquals("15 thg 11", periodDay(LocalDate.of(2026, 11, 15), today, vi))
        assertEquals("Nov 15, 2025", periodDay(LocalDate.of(2025, 11, 15), today, Locale.US))
    }
}
