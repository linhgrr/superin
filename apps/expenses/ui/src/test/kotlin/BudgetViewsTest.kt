package com.superin.apps.expenses

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.superin.apps.expenses.generated.BudgetPace
import com.superin.apps.expenses.generated.BudgetRow
import com.superin.apps.expenses.generated.CategoryOut
import com.superin.apps.expenses.generated.CurrencyBudget
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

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
}
