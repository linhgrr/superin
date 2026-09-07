package com.superin.platform.sdk.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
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
class ScreenChromeTest {
    @get:Rule val compose = createComposeRule()

    // Resolved, not hard-coded: values-vi translates these and a hermetic test must
    // not depend on the JVM's default locale.
    private fun string(id: Int, vararg args: Any) = RuntimeEnvironment.getApplication().getString(id, *args)

    private val network = UserMessage(R.string.superin_error_network)

    @Test
    fun `the error state names the failure and offers a way out`() {
        var retried = 0
        compose.setContent { SuperinTheme { SuperinErrorRetry(network, onRetry = { retried++ }) } }

        compose.onNodeWithText(
            string(R.string.superin_error_prefix, string(R.string.superin_error_network)),
        ).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.superin_action_retry)).performClick()

        assertEquals(1, retried)
    }

    @Test
    fun `an inline error announces itself`() {
        // Announced, not merely present: the row appears over content the user is
        // already reading, so nothing else on the screen changes to reveal it. The
        // shell's chat and profile rows each had to learn this separately; in here it
        // is the default rather than something a plugin author has to know.
        compose.setContent { SuperinTheme { SuperinInlineError(network) } }

        compose.onNodeWithText(
            string(R.string.superin_error_prefix, string(R.string.superin_error_network)),
        ).assert(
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
}
