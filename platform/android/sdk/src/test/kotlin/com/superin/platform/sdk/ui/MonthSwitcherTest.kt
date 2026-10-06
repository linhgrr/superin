package com.superin.platform.sdk.ui

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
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
    fun `the chevrons keep 48dp touch targets inside the 36dp capsule`() {
        compose.setContent { SuperinTheme { MonthSwitcher(YearMonth.of(2026, 10), {}, {}, canGoNext = true) } }
        compose.onNodeWithContentDescription(string(R.string.superin_month_previous))
            .assertTouchHeightIsEqualTo(48.dp)
            .assertTouchWidthIsEqualTo(48.dp)
    }

    @Test
    @Config(qualifiers = "vi")
    fun `the label reads the Vietnamese way`() {
        // "Tháng 10 năm 2026", not "Tháng 10 2026": v0.3.0 on-device check.
        compose.setContent { SuperinTheme { MonthSwitcher(YearMonth.of(2026, 10), {}, {}, canGoNext = false) } }
        compose.onNodeWithText("Tháng 10 năm 2026").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun `the label reads the English way`() {
        compose.setContent { SuperinTheme { MonthSwitcher(YearMonth.of(2026, 10), {}, {}, canGoNext = false) } }
        compose.onNodeWithText("October 2026").assertExists()
    }
}
