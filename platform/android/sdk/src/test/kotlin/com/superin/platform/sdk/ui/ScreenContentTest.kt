package com.superin.platform.sdk.ui

import androidx.compose.material3.Text
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.superin.platform.sdk.R
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ScreenContentTest {
    @get:Rule val compose = createComposeRule()

    private fun string(id: Int, vararg args: Any) = RuntimeEnvironment.getApplication().getString(id, *args)

    private val network = UserMessage(R.string.superin_error_network)

    /** Counts invocations, because a slot that runs and draws nothing is invisible. */
    private fun show(state: ScreenState<String>, onRetry: () -> Unit = {}): () -> Int {
        var calls = 0
        compose.setContent {
            SuperinTheme {
                ScreenContent(state, onRetry) { value, _ ->
                    calls++
                    Text(value)
                }
            }
        }
        return { calls }
    }

    @Test
    fun `the content slot is not invoked while loading`() {
        // The whole point of the contract. TodoScreen's `if (tasks.isEmpty())` told a
        // user with tasks they had none for as long as the first request was in
        // flight; a slot that cannot run cannot say it. Asserting on drawn text would
        // pass whether or not the slot ran.
        val calls = show(ScreenState.Loading)
        compose.waitForIdle()

        assertEquals(0, calls())
        // Anchors the assertion to something actually drawn -- without this, a
        // refactor that composed nothing at all would pass just as well.
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertExists()
    }

    @Test
    fun `the content slot is not invoked for a first-load failure`() {
        val calls = show(ScreenState.Error(network))
        compose.waitForIdle()

        assertEquals(0, calls())
        compose.onNodeWithText(
            string(R.string.superin_error_prefix, string(R.string.superin_error_network)),
        ).assertIsDisplayed()
    }

    @Test
    fun `Data hands the payload to the slot`() {
        val calls = show(ScreenState.Data("xin chào"))
        compose.waitForIdle()

        assertEquals(1, calls())
        compose.onNodeWithText("xin chào").assertIsDisplayed()
    }

    @Test
    fun `retry is reachable from the error state`() {
        var retried = 0
        show(ScreenState.Error(network), onRetry = { retried++ })
        compose.onNodeWithText(string(R.string.superin_action_retry)).performClick()

        assertEquals(1, retried)
    }

    @Test
    fun `Data with an error still hands over the payload`() {
        // Data.error is the caller's to draw, so the slot must still run -- the
        // alternative is a failed action blanking the list, which is the bug this
        // type exists to prevent.
        val calls = show(ScreenState.Data("xin chào", error = network))
        compose.waitForIdle()

        assertEquals(1, calls())
        compose.onNodeWithText("xin chào").assertIsDisplayed()
    }

    @Test
    fun `the error reaches the slot as its second parameter`() {
        // The only guard on ScreenContent's second parameter: a slot that ignores it
        // (like `show`'s `{ value, _ -> ... }`) would pass every other test here too.
        var seen: UserMessage? = null
        compose.setContent {
            SuperinTheme {
                ScreenContent(ScreenState.Data("xin chào", error = network), onRetry = {}) { _, error ->
                    seen = error
                }
            }
        }
        compose.waitForIdle()

        assertEquals(network, seen)
    }
}
