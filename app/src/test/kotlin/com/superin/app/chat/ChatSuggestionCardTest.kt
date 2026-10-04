package com.superin.app.chat

import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.superin.app.R
import com.superin.app.store.PreviewEntry
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class ChatSuggestionCardTest {
    @get:Rule val compose = createComposeRule()

    private fun str(id: Int, vararg args: Any) = RuntimeEnvironment.getApplication().getString(id, *args)

    private fun app(installed: Boolean, premium: Boolean = false) = StoreAppOut(
        id = "todo",
        name = "Todo",
        icon = "",
        premium = premium,
        installed = installed,
        entitled = installed,
    )

    private class Calls {
        var installs = 0
        var notNows = 0
        var tryAgains = 0
    }

    private fun show(app: StoreAppOut, installing: Boolean = false, canTryAgain: Boolean = true): Calls {
        val calls = Calls()
        compose.setContent {
            SuperinTheme {
                AppSuggestionCard(
                    app = app,
                    entry = PreviewEntry,
                    installing = installing,
                    onInstall = { calls.installs++ },
                    onNotNow = { calls.notNows++ },
                    onTryAgain = if (canTryAgain) ({ calls.tryAgains++ }) else null,
                )
            }
        }
        return calls
    }

    @Test
    fun `an app not installed asks, says what it is, and offers install and not now`() {
        val calls = show(app(installed = false))
        compose.onNodeWithText(
            str(R.string.chat_suggest_question, str(PreviewEntry.titleRes)),
            useUnmergedTree = true,
        ).assertExists()
        compose.onNodeWithText(str(R.string.chat_apps_empty_body), useUnmergedTree = true).assertExists()
        compose.onNodeWithText(str(R.string.action_install)).performClick()
        compose.onNodeWithText(str(R.string.chat_suggest_not_now)).performClick()
        assertEquals(1, calls.installs)
        assertEquals(1, calls.notNows)
    }

    @Test
    fun `a premium app wears the premium pill`() {
        show(app(installed = false, premium = true))
        compose.onNodeWithText(str(R.string.store_badge_premium), useUnmergedTree = true).assertExists()
    }

    @Test
    fun `an install in flight shows progress and ignores taps`() {
        val calls = show(app(installed = false), installing = true)
        val button = hasClickAction() and hasAnyDescendant(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate))
        compose.onNode(button).assertIsNotEnabled()
        compose.onNode(button).performClick()
        assertEquals(0, calls.installs)
    }

    @Test
    fun `once installed it says so and offers try again`() {
        val calls = show(app(installed = true))
        compose.onNodeWithText(
            str(R.string.chat_suggest_installed, str(PreviewEntry.titleRes)),
            useUnmergedTree = true,
        ).assertExists()
        compose.onNodeWithText(str(R.string.action_install)).assertDoesNotExist()
        compose.onNodeWithText(str(R.string.chat_suggest_not_now)).assertDoesNotExist()
        compose.onNodeWithText(str(R.string.chat_suggest_try_again)).performClick()
        assertEquals(1, calls.tryAgains)
    }

    @Test
    fun `installed with no earlier message to re-send has no try again`() {
        show(app(installed = true), canTryAgain = false)
        compose.onNodeWithText(str(R.string.chat_suggest_try_again)).assertDoesNotExist()
    }
}
