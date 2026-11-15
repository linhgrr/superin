package com.superin.apps.expenses

import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.superin.apps.expenses.generated.BudgetFrom
import com.superin.apps.expenses.generated.ExpenseSettingsChange
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

private val NOV_20 = LocalDate.of(2026, 11, 20)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class, qualifiers = "en-rUS-h1000dp")
class MonthStartSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private fun string(@StringRes id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    private fun range(from: String, to: String) = LocalDate.parse(from) to LocalDate.parse(to)

    // Fixtures: the pure rules.

    @Test
    fun `the fallback month is the first from today's on that is shorter than the start day`() {
        // November has 30 days.
        assertEquals(YearMonth.of(2026, 11), nextFallback(31, NOV_20))
        // December and January have 31: February 2027 is the first under 30.
        assertEquals(YearMonth.of(2027, 2), nextFallback(30, NOV_20))
        // February 2028 has 29, which is not shorter than 29.
        assertEquals(YearMonth.of(2029, 2), nextFallback(29, LocalDate.of(2027, 3, 1)))
        assertNull(nextFallback(15, NOV_20))
        assertNull(nextFallback(28, NOV_20))
    }

    @Test
    fun `the preview is the month holding today, its last day inclusive`() {
        assertEquals(range("2026-11-15", "2026-12-14"), periodPreview(15, NOV_20))
        assertEquals(range("2026-11-30", "2026-12-30"), periodPreview(31, LocalDate.of(2026, 11, 30)))
        // Day 1 is the calendar month.
        assertEquals(range("2026-11-01", "2026-11-30"), periodPreview(1, NOV_20))
    }

    @Test
    fun `the preview matches the server's table`() {
        // Spec §1.1: 14/11 belongs to 2026-10 and 15/11 to 2026-11 with the month starting on the 15th.
        assertEquals(range("2026-10-15", "2026-11-14"), periodPreview(15, LocalDate.of(2026, 11, 14)))
        assertEquals(range("2026-11-15", "2026-12-14"), periodPreview(15, LocalDate.of(2026, 11, 15)))
        // Start 31: 2026-12, 2027-01 and 2027-02.
        assertEquals(range("2026-12-31", "2027-01-30"), periodPreview(31, LocalDate.of(2026, 12, 31)))
        assertEquals(range("2027-01-31", "2027-02-27"), periodPreview(31, LocalDate.of(2027, 2, 1)))
        assertEquals(range("2027-02-28", "2027-03-30"), periodPreview(31, LocalDate.of(2027, 3, 1)))
        // Start 30 in a leap February, start 29 in a common one.
        assertEquals(range("2028-02-29", "2028-03-29"), periodPreview(30, LocalDate.of(2028, 3, 1)))
        assertEquals(range("2027-02-28", "2027-03-28"), periodPreview(29, LocalDate.of(2027, 3, 1)))
        // Starts 30 and 31 both start November on 30/11; December's start tells them apart.
        assertEquals(range("2026-11-30", "2026-12-29"), periodPreview(30, LocalDate.of(2026, 11, 30)))
    }

    // The sheet.

    private fun sheet(current: Int = 1, saving: Boolean = false, onSave: (Int) -> Unit = {}) {
        compose.setContent {
            SuperinTheme { MonthStartSheet(current, NOV_20, null, saving, onSave, onDismiss = {}) }
        }
    }

    private fun save() = compose.onNodeWithText(string(R.string.expenses_save))

    @Test
    fun `Save is disabled on the stored day, and tapping 15 enables it and saves 15`() {
        var saved: Int? = null
        sheet(current = 1, onSave = { saved = it })
        compose.onNodeWithText(string(R.string.expenses_month_start_title)).assertIsDisplayed()
        compose.onNodeWithText("1").assertIsSelected()
        save().assertIsNotEnabled()

        compose.onNodeWithText("15").performClick()
        compose.onNodeWithText("15").assertIsSelected()
        compose.onNodeWithText("1").assertIsNotSelected()
        save().assertIsEnabled().performClick()

        assertEquals(15, saved)
    }

    @Test
    fun `the save state is enabled only for a changed day with nothing in flight`() {
        fun state(enabled: Boolean, busy: Boolean, dirty: Boolean, picking: Boolean) =
            MonthStartSaveState(enabled, busy, dirty, picking)
        assertEquals(state(false, false, false, true), monthStartSaveState(15, 15, false))
        assertEquals(state(true, false, true, true), monthStartSaveState(20, 15, false))
        // Pending: disabled and busy, no longer a draft to discard, and no new pick a Save on its way would drop.
        assertEquals(state(false, true, false, false), monthStartSaveState(20, 15, true))
    }

    @Test
    fun `Save is disabled and busy while saving, though the day changed`() {
        var saving by mutableStateOf(false)
        compose.setContent {
            SuperinTheme { MonthStartSheet(1, NOV_20, null, saving, onSave = {}, onDismiss = {}) }
        }
        compose.onNodeWithText("15").performClick()
        saving = true

        save().assertIsNotEnabled()
        compose.onNodeWithTag(MONTH_START_SAVING_TAG, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `the days and Last day take no pick while saving, so none is silently dropped`() {
        sheet(current = 1, saving = true)

        compose.onNodeWithText("15").assertIsNotEnabled().performClick()
        compose.onNodeWithText("15").assertIsNotSelected()
        compose.onNodeWithText("1").assertIsSelected()
        compose.onNodeWithText(string(R.string.expenses_month_start_last_day)).assertIsNotEnabled()
    }

    @Test
    fun `the days and Last day take picks when not saving`() {
        sheet(current = 1)
        compose.onNodeWithText("15").assertIsEnabled()
        compose.onNodeWithText(string(R.string.expenses_month_start_last_day)).assertIsEnabled()
    }

    @Test
    fun `no busy mark when not saving`() {
        sheet(current = 1)
        compose.onNodeWithTag(MONTH_START_SAVING_TAG, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `tapping the stored day again disables Save`() {
        sheet(current = 15)
        compose.onNodeWithText("20").performClick()
        save().assertIsEnabled()
        compose.onNodeWithText("15").performClick()
        save().assertIsNotEnabled()
    }

    @Test
    fun `Last day selects 31, and shows selected whenever 31 is`() {
        sheet(current = 15)
        val lastDay = compose.onNodeWithText(string(R.string.expenses_month_start_last_day))
        lastDay.assertIsNotSelected().performClick()
        compose.onNodeWithText("31").assertIsSelected()
        lastDay.assertIsSelected()

        compose.onNodeWithText("10").performClick()
        lastDay.assertIsNotSelected()
        compose.onNodeWithText("31").performClick()
        lastDay.assertIsSelected()
    }

    @Test
    fun `with 30 selected the note names the month that falls back, and the preview follows the selection`() {
        sheet(current = 1)
        compose.onNodeWithText(string(R.string.expenses_month_start_note)).assertIsDisplayed()
        compose.onNodeWithText("This month: Nov 1 – Nov 30").assertIsDisplayed()

        compose.onNodeWithText("30").performClick()
        compose.onNodeWithText("February will start on day 28.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_month_start_note)).assertDoesNotExist()
        // 20 November with the month starting on the 30th: 30 October to 29 November.
        compose.onNodeWithText("This month: Oct 30 – Nov 29").assertIsDisplayed()

        compose.onNodeWithText("15").performClick()
        compose.onNodeWithText(string(R.string.expenses_month_start_note)).assertIsDisplayed()
        compose.onNodeWithText("This month: Nov 15 – Dec 14").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "vi-h1000dp")
    fun `the fallback reads the Vietnamese month name`() {
        sheet(current = 31)
        compose.onNodeWithText("Tháng 11 sẽ bắt đầu ngày 30.").assertIsDisplayed()
    }

    private fun change(day: Int, vararg later: BudgetFrom) =
        ExpenseSettingsChange(day, 1, "2026-11", null, null, later.toList())

    private fun saved(day: Int, vararg later: BudgetFrom) =
        startDaySavedText(change(day, *later), RuntimeEnvironment.getApplication().resources, NOV_20, Locale.US)

    @Test
    fun `the snackbar names the day, 31 as the last day, and the first budget that starts later`() {
        assertEquals("Your month now starts on day 15", saved(15))
        assertEquals("Your month now starts on the last day", saved(31))
        val vnd = BudgetFrom("VND", "2026-11-15")
        assertEquals("Your month now starts on day 15. VND budget applies from Nov 15", saved(15, vnd))
        assertEquals(
            "Your month now starts on the last day. VND budget applies from Nov 15",
            saved(31, vnd, BudgetFrom("USD", "2026-12-15")),
        )
    }

    @Test
    @Config(qualifiers = "vi-h1000dp")
    fun `the snackbar reads the Vietnamese way`() {
        val vnd = BudgetFrom("VND", "2026-11-15")
        val vi = Locale.forLanguageTag("vi-VN")
        val res = RuntimeEnvironment.getApplication().resources
        assertEquals("Tháng giờ bắt đầu ngày cuối tháng", startDaySavedText(change(31), res, NOV_20, vi))
        assertEquals(
            "Tháng giờ bắt đầu ngày 15. Ngân sách VND áp dụng từ 15 thg 11",
            startDaySavedText(change(15, vnd), res, NOV_20, vi),
        )
    }
}
