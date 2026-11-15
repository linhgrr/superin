package com.superin.platform.sdk.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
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

    @Test
    fun `a given label replaces the month name and is not clickable without onLabelClick`() {
        compose.setContent {
            SuperinTheme { MonthSwitcher(YearMonth.of(2026, 10), {}, {}, canGoNext = false, label = "Oct 15 – Nov 14") }
        }
        compose.onNodeWithText("October 2026").assertDoesNotExist()
        compose.onNodeWithText("Oct 15 – Nov 14").assertExists().assertHasNoClickAction()
        compose.onAllNodes(isHeading()).assertCountEquals(1)
    }

    @Test
    fun `with onLabelClick the label is a button that speaks its own description`() {
        var taps = 0
        compose.setContent {
            SuperinTheme {
                MonthSwitcher(
                    YearMonth.of(2026, 10),
                    {},
                    {},
                    canGoNext = false,
                    label = "Oct 15 – Nov 14",
                    onLabelClick = { taps++ },
                    labelDescription = "Oct 15 – Nov 14, change the month's start day",
                )
            }
        }
        compose.onNodeWithContentDescription("Oct 15 – Nov 14, change the month's start day")
            .assertHasClickAction()
            .performClick()
        assertEquals(1, taps)
    }

    @Test
    fun `a clickable label touches at 48dp while its pill, the ripple's bounds, stays inside the 36dp capsule`() {
        compose.setContent {
            SuperinTheme {
                MonthSwitcher(
                    YearMonth.of(2026, 10),
                    {},
                    {},
                    canGoNext = false,
                    label = "Oct 15 – Nov 14",
                    onLabelClick = {},
                    labelDescription = "Oct 15 – Nov 14, change the month's start day",
                )
            }
        }
        compose.onNodeWithContentDescription("Oct 15 – Nov 14, change the month's start day")
            .assertHeightIsEqualTo(32.dp)
            .assertTouchHeightIsEqualTo(48.dp)
    }

    @Test
    fun `becoming clickable swaps the plain label for the button, leaving one heading`() {
        var click by mutableStateOf<(() -> Unit)?>(null)
        compose.setContent {
            SuperinTheme {
                MonthSwitcher(YearMonth.of(2026, 10), {}, {}, false, label = "Oct 15 – Nov 14", onLabelClick = click)
            }
        }
        compose.onNodeWithText("Oct 15 – Nov 14").assertHasNoClickAction()

        click = {}
        compose.waitForIdle()
        compose.onAllNodes(isHeading()).assertCountEquals(1)
        compose.onNodeWithText("Oct 15 – Nov 14").assertHasClickAction()
        compose.onAllNodes(hasText("Oct 15 – Nov 14"), useUnmergedTree = true).assertCountEquals(1)
    }

    @Test
    fun `a label change cross-fades like a month change`() {
        var label by mutableStateOf("Sep 15 – Oct 14")
        compose.setContent { SuperinTheme { MonthSwitcher(YearMonth.of(2026, 9), {}, {}, true, label = label) } }
        compose.mainClock.autoAdvance = false

        compose.runOnUiThread { label = "Oct 15 – Nov 14" }
        // As a month change: one frame composes, reading the tree lays out, the next frame starts the fade.
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("Sep 15 – Oct 14").assertExists()
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("Oct 15 – Nov 14").assertExists()
        compose.onNodeWithText("Sep 15 – Oct 14").assertDoesNotExist()
        compose.onAllNodes(isHeading()).assertCountEquals(1)

        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithText("Sep 15 – Oct 14").assertDoesNotExist()
    }

    @Test
    fun `a month change cross-fades the label instead of swapping it`() {
        var month by mutableStateOf(YearMonth.of(2026, 10))
        compose.setContent { SuperinTheme { MonthSwitcher(month, {}, {}, canGoNext = true) } }
        compose.mainClock.autoAdvance = false

        compose.runOnUiThread { month = YearMonth.of(2026, 11) }
        // One frame composes the new label; reading the tree lays it out, and the next frame starts its fade.
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("October 2026").assertExists()
        compose.mainClock.advanceTimeByFrame()
        // Mid-fade the outgoing label is still drawn but no longer spoken: one month, one heading.
        compose.onNodeWithText("November 2026").assertExists()
        compose.onNodeWithText("October 2026").assertDoesNotExist()
        compose.onAllNodes(isHeading()).assertCountEquals(1)

        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithText("October 2026").assertDoesNotExist()
    }
}
