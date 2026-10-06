package com.superin.platform.sdk.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.superin.platform.sdk.R
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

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
        compose.onNodeWithText(string(R.string.superin_error_network)).assertIsDisplayed()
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

    @Test
    fun `a titled screen shows its large title while the first load is in flight`() {
        // Carry 1: the title popped in with the data on every plugin.
        compose.setContent {
            SuperinTheme { ScreenContent<String>(ScreenState.Loading, onRetry = {}, title = "Todo") { _, _ -> } }
        }

        compose.onNode(hasText("Todo") and isHeading()).assertIsDisplayed()
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertExists()
    }

    @Test
    fun `a titled first-load failure keeps the title over the retry`() {
        compose.setContent {
            SuperinTheme { ScreenContent<String>(ScreenState.Error(network), onRetry = {}, title = "Todo") { _, _ -> } }
        }

        compose.onNode(hasText("Todo") and isHeading()).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.superin_action_retry)).assertIsDisplayed()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // real drawing, so a fading skeleton shows in the pixels
    fun `the first load cross-fades into the content, and mid-fade only the content is spoken`() {
        var state: ScreenState<String> by mutableStateOf(ScreenState.Loading)
        compose.setContent {
            SuperinTheme(darkTheme = false) {
                Box(Modifier.size(320.dp, 400.dp).background(Color.Black).testTag("frame")) {
                    ScreenContent(state, onRetry = {}) { value, _ -> Text(value) }
                }
            }
        }
        // Well below the content's one line, inside the skeleton's third row: black once it has gone.
        fun skeletonDrawn(): Boolean {
            val pixels = compose.onNodeWithTag("frame").captureToImage().toPixelMap()
            return pixels[pixels.width / 2, with(compose.density) { 200.dp.roundToPx() }] != Color.Black
        }
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertExists()
        compose.mainClock.autoAdvance = false

        compose.runOnUiThread { state = ScreenState.Data("Buy milk") }
        // Hand the write to the recomposer first (as FloatingChromeTest does); without it the change
        // sits unapplied through both frames. With the clock held, the fade has not moved yet.
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        // The skeleton is still fading on screen, but it is no longer announced.
        compose.onNodeWithText("Buy milk").assertExists()
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertDoesNotExist()
        // A hard cut passes everything above; only the pixels tell a fade from a swap.
        assertTrue("two frames in, the skeleton is still fading out", skeletonDrawn())

        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithText("Buy milk").assertIsDisplayed()
        assertFalse("the skeleton is gone once the fade ends", skeletonDrawn())
    }

    @Test
    fun `a new payload updates the content in place, with no second copy fading out`() {
        // Keyed on the state's kind: Data -> Data must not cross-fade a list into itself.
        var state: ScreenState<String> by mutableStateOf(ScreenState.Data("Buy milk"))
        var live = 0
        var entered = 0
        compose.setContent {
            SuperinTheme {
                ScreenContent(state, onRetry = {}) { value, _ ->
                    DisposableEffect(Unit) {
                        entered++
                        live++
                        onDispose { live-- }
                    }
                    Text(value)
                }
            }
        }
        compose.mainClock.autoAdvance = false

        compose.runOnUiThread { state = ScreenState.Data("Buy bread") }
        // Hand the write to the recomposer first (as FloatingChromeTest does); without it the change
        // sits unapplied through both frames. With the clock held, the fade has not moved yet.
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()

        assertEquals(1, live)
        // Dispose-and-recreate would also leave one live: the slot must never have been entered again.
        assertEquals(1, entered)
        compose.onNodeWithText("Buy bread").assertExists()
    }

    @Test
    fun `the cross-fade keys on a fixed value per kind, not on a per-process class identity`() {
        // AnimatedContent composes each child under key(contentKey): a KClass key hashes by
        // identity, which differs after process death, so a saved list scroll would not restore.
        assertEquals(ScreenState.Data("Buy milk").contentKey(), ScreenState.Data("Buy bread").contentKey())
        assertEquals(
            listOf(0, 1, 2),
            listOf(
                ScreenState.Loading.contentKey(),
                ScreenState.Data("x").contentKey(),
                ScreenState.Error(network).contentKey(),
            ),
        )
    }

    @Test
    fun `a saveable inside the content slot survives a saved-state restore`() {
        // In one process even a KClass key restores (the key test above pins the cross-process
        // part); this guards the slot's composition key against anything else that would break it.
        val tester = StateRestorationTester(compose)
        var saved: MutableIntState? = null
        tester.setContent {
            SuperinTheme {
                ScreenContent(ScreenState.Data("Buy milk"), onRetry = {}) { value, _ ->
                    saved = rememberSaveable { mutableIntStateOf(0) }
                    Text(value)
                }
            }
        }
        compose.runOnIdle { saved!!.intValue = 7 }
        saved = null

        tester.emulateSavedInstanceStateRestore()

        compose.runOnIdle { assertEquals(7, saved!!.intValue) }
    }
}
