package com.superin.apps.expenses

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.superin.apps.expenses.generated.BudgetPace
import com.superin.apps.expenses.generated.BudgetRow
import com.superin.apps.expenses.generated.CategoryOut
import com.superin.apps.expenses.generated.CurrencyBudget
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

private val CATS = listOf(
    CategoryOut("food", null, null, true),
    CategoryOut("bills", null, null, true),
    CategoryOut("other", null, null, true),
)

// $1,000 for October: food 326.50 of 400, bills 290 of 250 (over), other 0 of 350.
private val BUDGET = CurrencyBudget(
    currency = "USD",
    active = true,
    totalLimit = "1000.00",
    totalSpent = "616.50",
    remaining = "383.50",
    rows = listOf(
        BudgetRow(category = "food", limit = "400.00", spent = "326.50"),
        BudgetRow(category = "bills", limit = "250.00", spent = "290.00"),
        BudgetRow(category = "other", limit = "350.00", spent = "0"),
    ),
    fromMonth = "2026-10",
    dailyLeft = "14.20",
    pace = BudgetPace(category = "bills", over = "130.00"),
)

@RunWith(RobolectricTestRunner::class)
// en-rUS pins "$383.50" and the English strings.
@Config(sdk = [36], application = android.app.Application::class, qualifiers = "en-rUS")
class BudgetViewsTest {
    @get:Rule
    val compose = createComposeRule()

    private fun string(id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    @Test
    fun `the hero shows what is left with the ring's description, and opens the editor`() {
        var opened = 0
        compose.setContent {
            SuperinTheme { BudgetHero(BUDGET, isCurrentMonth = true, CATS, Locale.US, onOpen = { opened++ }) }
        }

        // The ring speaks its description in place of the "$383.50 / left" it draws.
        compose.onNodeWithContentDescription("$383.50 left of $1,000.00", useUnmergedTree = true).assertIsDisplayed()
        // In the merged tree, which is what TalkBack reads, the drawn amount is not a second voice.
        compose.onNodeWithText("$383.50").assertDoesNotExist()
        compose.onNodeWithText("$616.50 / $1,000.00", useUnmergedTree = true).assertIsDisplayed()
        // The whole card is the button.
        compose.onNodeWithContentDescription("$383.50 left of $1,000.00").performClick()
        assertEquals(1, opened)
    }

    @Test
    fun `an over budget reads over in the ring`() {
        val over = BUDGET.copy(totalSpent = "1050.00", remaining = "-50.00", dailyLeft = "0")
        compose.setContent { SuperinTheme { BudgetHero(over, isCurrentMonth = true, CATS, Locale.US, onOpen = {}) } }

        compose.onNodeWithContentDescription("$50.00 over $1,000.00", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("left", substring = true).assertDoesNotExist()
        compose.onNodeWithText("$1,050.00 / $1,000.00", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `the per-day line and the pace pill show only in the current month`() {
        var current by mutableStateOf(true)
        compose.setContent { SuperinTheme { BudgetHero(BUDGET, current, CATS, Locale.US, onOpen = {}) } }

        compose.onNodeWithText("$14.20 a day left", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Bills: on pace to go ~$130.00 over", useUnmergedTree = true).assertIsDisplayed()

        // A past month shows its final remaining, and nothing about days or pace.
        current = false
        compose.onNodeWithText("$14.20 a day left", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("Bills: on pace to go ~$130.00 over", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("$383.50 left of $1,000.00", useUnmergedTree = true).assertIsDisplayed()
    }

    private fun contrast(a: Color, b: Color): Float {
        val la = a.luminance() + 0.05f
        val lb = b.luminance() + 0.05f
        return max(la, lb) / min(la, lb)
    }

    @Test
    fun `the pace pill's amber text clears AA on its tint in light and dark`() {
        // (text, the pill's tint laid over the hero card) per theme, read from the real palettes.
        val pairs = mutableMapOf<String, Pair<Color, Color>>()
        compose.setContent {
            for (dark in listOf(false, true)) {
                SuperinTheme(darkTheme = dark) {
                    val c = SuperinTheme.colors
                    pairs[if (dark) "dark" else "light"] =
                        c.amber to c.amber.copy(alpha = PACE_TINT_ALPHA).compositeOver(c.card)
                }
            }
        }
        compose.waitForIdle()

        assertEquals(setOf("light", "dark"), pairs.keys)
        for ((theme, pair) in pairs) {
            val ratio = contrast(pair.first, pair.second)
            assertTrue("$theme pace pill $ratio", ratio >= 4.5f)
        }
    }

    @Test
    fun `a switch between two active budgets cross-fades the hero but exposes one set of figures at a time`() {
        val vnd = BUDGET.copy(
            currency = "VND",
            totalLimit = "10000000",
            totalSpent = "4000000",
            remaining = "6000000",
            dailyLeft = "230000",
        )
        var shown by mutableStateOf(BUDGET)
        compose.setContent { SuperinTheme { BudgetHero(shown, isCurrentMonth = true, CATS, Locale.US, onOpen = {}) } }
        compose.onNodeWithText("$616.50 / $1,000.00").assertExists()
        compose.mainClock.autoAdvance = false

        compose.runOnUiThread { shown = vnd }
        // One frame composes the new figures; reading the tree lays them out; the next starts the fade.
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("$616.50 / $1,000.00").assertExists()
        compose.mainClock.advanceTimeByFrame()

        // Mid-fade the old line is still drawn but no longer spoken: one "spent / limit" at a time.
        val newLine = "${formatMoney("4000000", "VND", Locale.US)} / ${formatMoney("10000000", "VND", Locale.US)}"
        compose.onNodeWithText(newLine).assertExists()
        compose.onNodeWithText("$616.50 / $1,000.00").assertDoesNotExist()
        compose.onNodeWithText("${formatMoney("230000", "VND", Locale.US)} a day left").assertExists()
        compose.onNodeWithText("$14.20 a day left").assertDoesNotExist()
    }

    @Test
    fun `the category card shows spent over limit for every category and Over under an overspent one`() {
        compose.setContent { SuperinTheme { BudgetCategoryCard(BUDGET, CATS, Locale.US) } }

        for (text in listOf("Food", "Bills", "Other", "$326.50 / $400.00", "$290.00 / $250.00", "$0.00 / $350.00")) {
            compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
        }
        compose.onNodeWithText("Over $40.00", useUnmergedTree = true).assertIsDisplayed()
        // Only the overspent row says so.
        compose.onNodeWithText("Over $", substring = true, useUnmergedTree = true).assertIsDisplayed()
    }

    @Composable
    private fun Editor(startDay: Int, fromDay: LocalDate?, onMonthStart: () -> Unit = {}) = SuperinTheme {
        BudgetEditorSheet(
            currency = "USD",
            month = YearMonth.of(2026, 11),
            startDay = startDay,
            fromDay = fromDay,
            today = LocalDate.of(2026, 11, 20),
            budget = BUDGET,
            categories = CATS,
            draft = BudgetDraft.of(BUDGET, CATS),
            onDraft = {},
            dirty = false,
            error = null,
            onSave = {},
            onTurnOff = {},
            onManageCategories = {},
            onMonthStart = onMonthStart,
            onDismiss = {},
        )
    }

    @Test
    fun `the editor's month-start row shows the day under Manage categories and opens the sheet`() {
        var opened = 0
        compose.setContent { Editor(startDay = 15, fromDay = LocalDate.of(2026, 11, 15), onMonthStart = { opened++ }) }

        val manage = compose.onNodeWithText(string(R.string.expenses_categories_manage)).performScrollTo()
        val row = compose.onNodeWithText(string(R.string.expenses_month_start_row)).performScrollTo()
        assertTrue(row.getUnclippedBoundsInRoot().top > manage.getUnclippedBoundsInRoot().top)
        compose.onNodeWithText("15", useUnmergedTree = true).assertIsDisplayed()
        row.performClick()

        assertEquals(1, opened)
    }

    @Test
    @Config(qualifiers = "vi-rVN")
    fun `the editor names the month's first day when the month starts after the 1st`() {
        compose.setContent { Editor(startDay = 15, fromDay = LocalDate.of(2026, 11, 15)) }

        compose.onNodeWithText("Áp dụng từ 15 thg 11 trở đi", substring = true).assertExists()
    }

    @Test
    @Config(qualifiers = "vi-rVN")
    fun `the editor names the month when the month starts on the 1st`() {
        compose.setContent { Editor(startDay = 1, fromDay = LocalDate.of(2026, 11, 1)) }

        compose.onNodeWithText("Áp dụng từ Tháng 11 2026 trở đi", substring = true).assertExists()
    }
}
