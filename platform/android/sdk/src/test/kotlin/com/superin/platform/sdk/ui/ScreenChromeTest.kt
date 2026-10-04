package com.superin.platform.sdk.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.superin.platform.sdk.R
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class ScreenChromeTest {
    @get:Rule val compose = createComposeRule()

    // Resolved, not hard-coded: values-vi translates these and a hermetic test must
    // not depend on the JVM's default locale.
    private fun string(id: Int, vararg args: Any) = RuntimeEnvironment.getApplication().getString(id, *args)

    private val network = UserMessage(R.string.superin_error_network)

    @Test
    fun `the error state names the failure bare and offers a way out`() {
        var retried = 0
        compose.setContent { SuperinTheme { SuperinErrorRetry(network, onRetry = { retried++ }) } }

        compose.onNodeWithText(string(R.string.superin_error_network)).assertIsDisplayed()
        compose.onNodeWithText("Error: ", substring = true).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.superin_action_retry)).performClick()

        assertEquals(1, retried)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun `the error state sits in the vertical middle of the space it is given`() {
        compose.setContent {
            SuperinTheme { SuperinErrorRetry(network, onRetry = {}, modifier = Modifier.fillMaxSize()) }
        }

        val title = compose.onNodeWithText(string(R.string.superin_error_network)).fetchSemanticsNode().boundsInRoot
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue(title.center.y in root.height / 3..root.height * 2 / 3)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun `in a slot too short for the illustration Retry can still be scrolled to and tapped`() {
        var retried = 0
        compose.setContent {
            SuperinTheme {
                SuperinErrorRetry(network, onRetry = { retried++ }, modifier = Modifier.height(120.dp))
            }
        }

        compose.onNodeWithText(string(R.string.superin_action_retry)).performScrollTo().performClick()

        assertEquals(1, retried)
    }

    @Test
    fun `an inline error announces itself`() {
        // Announced, not merely present: the row appears over content the user is
        // already reading, so nothing else on the screen changes to reveal it. The
        // shell's chat and profile rows each had to learn this separately; in here it
        // is the default rather than something a plugin author has to know.
        compose.setContent { SuperinTheme { SuperinInlineError(network) } }

        compose.onNodeWithText(string(R.string.superin_error_network)).assert(
            SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
        )
    }

    @Test
    fun `the load-more row is labelled from the SDK, not the caller`() {
        var loaded = 0
        compose.setContent { SuperinTheme { SuperinLoadMoreRow(onLoadMore = { loaded++ }) } }

        compose.onNodeWithText(string(R.string.superin_action_load_more)).performClick()

        assertEquals(1, loaded)
    }

    @Test
    fun `an inline failure never offers a retry`() {
        // A failed install or a failed row tap has its own control on screen, and a failed
        // reload is a snackbar: a "Try again" beside the message would be ambiguous.
        compose.setContent { SuperinTheme { SuperinInlineError(network) } }

        compose.onNodeWithText(string(R.string.superin_action_retry)).assertDoesNotExist()
    }

    @Test
    fun `an inline error shows the message bare, with the error icon as its non-colour cue`() {
        compose.setContent { SuperinTheme { SuperinInlineError(network) } }

        compose.onNodeWithText(string(R.string.superin_error_network)).assertIsDisplayed()
        compose.onNodeWithText("Error: ", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription(string(R.string.superin_cd_error), useUnmergedTree = true)
            .assertExists()
    }

    private val other = UserMessage(R.string.superin_error_server_down)

    private fun snackbar(message: MutableState<UserMessage?>, onShown: () -> Unit, onRetry: (() -> Unit)?) {
        val host = SnackbarHostState()
        compose.setContent {
            SuperinTheme {
                Box {
                    SnackbarHost(host)
                    SuperinMessageSnackbar(message.value, host, onShown, onRetry)
                }
            }
        }
    }

    @Test
    fun `a snackbar message shows its text, with no action when there is nothing to retry`() {
        snackbar(mutableStateOf(network), onShown = {}, onRetry = null)

        compose.onNodeWithText(string(R.string.superin_error_network)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.superin_action_retry)).assertDoesNotExist()
    }

    @Test
    fun `retrying from the snackbar calls retry and then reports it shown`() {
        val calls = mutableListOf<String>()
        snackbar(mutableStateOf(network), onShown = { calls += "shown" }, onRetry = { calls += "retry" })

        compose.onNodeWithText(string(R.string.superin_action_retry)).performClick()
        compose.waitUntil { calls.size == 2 }

        assertEquals(listOf("retry", "shown"), calls)
    }

    @Test
    fun `a snackbar reports shown once it times out`() {
        var shown = 0
        compose.mainClock.autoAdvance = false
        snackbar(mutableStateOf(network), onShown = { shown++ }, onRetry = null)

        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText(string(R.string.superin_error_network)).assertIsDisplayed()
        assertEquals(0, shown)

        compose.mainClock.advanceTimeBy(15_000)

        assertEquals(1, shown)
    }

    @Test
    fun `a second message replaces the first at once instead of queueing`() {
        // Virtual time stops well short of the 10 s Long duration, so only a replace can remove the first.
        // waitForIdle applies the state write: with autoAdvance off nothing else would recompose.
        compose.mainClock.autoAdvance = false
        val message = mutableStateOf<UserMessage?>(network)
        snackbar(message, onShown = {}, onRetry = null)
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText(string(R.string.superin_error_network)).assertIsDisplayed()

        message.value = other
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText(string(R.string.superin_error_network)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.superin_error_server_down)).assertIsDisplayed()
    }

    @Test
    fun `a message dismisses another caller's snackbar on the same host`() {
        compose.mainClock.autoAdvance = false
        val host = SnackbarHostState()
        val message = mutableStateOf<UserMessage?>(null)
        compose.setContent {
            SuperinTheme {
                Box {
                    SnackbarHost(host)
                    LaunchedEffect(Unit) { host.showSnackbar("other") }
                    SuperinMessageSnackbar(message.value, host, onShown = {})
                }
            }
        }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("other").assertIsDisplayed()

        message.value = network
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(500)

        compose.onNodeWithText("other").assertDoesNotExist()
        compose.onNodeWithText(string(R.string.superin_error_network)).assertIsDisplayed()
    }
}
