package com.superin.platform.sdk.ui

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.superin.platform.sdk.R
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.YearMonth

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rUS")
class MonthSwitcherTest {
    @get:Rule val compose = createComposeRule()

    private fun string(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test
    fun `shows the month and year and steps both ways`() {
        var previous = 0
        var next = 0
        compose.setContent {
            SuperinTheme { MonthSwitcher(YearMonth.of(2026, 10), { previous++ }, { next++ }, canGoNext = true) }
        }
        compose.onNodeWithText("October 2026").assertExists()
        compose.onNodeWithContentDescription(string(R.string.superin_month_previous)).performClick()
        compose.onNodeWithContentDescription(string(R.string.superin_month_next)).performClick()
        assertEquals(1, previous)
        assertEquals(1, next)
    }

    @Test
    fun `next is disabled at the current month`() {
        compose.setContent { SuperinTheme { MonthSwitcher(YearMonth.of(2026, 10), {}, {}, canGoNext = false) } }
        compose.onNodeWithContentDescription(string(R.string.superin_month_next)).assertIsNotEnabled()
        compose.onNodeWithContentDescription(string(R.string.superin_month_previous)).assertIsEnabled()
    }

    @Test
    @Config(qualifiers = "vi")
    fun `the label follows the locale`() {
        compose.setContent { SuperinTheme { MonthSwitcher(YearMonth.of(2026, 10), {}, {}, canGoNext = false) } }
        compose.onNodeWithText("tháng 10 2026", ignoreCase = true).assertExists()
    }
}
