package com.superin.app.chat

import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.superin.app.PreviewEntry
import com.superin.app.R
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
        var upgrades = 0
        var undos = 0
        var opens = 0
    }

    private fun show(
        app: StoreAppOut,
        installing: Boolean = false,
        canTryAgain: Boolean = true,
        state: SuggestionState = if (app.installed) SuggestionState.Ready else SuggestionState.Offer,
        undoEnabled: Boolean = true,
    ): Calls {
        val calls = Calls()
        compose.setContent {
            SuperinTheme {
                AppSuggestionCard(
                    app = app,
                    entry = PreviewEntry,
                    state = state,
                    installing = installing,
                    undoEnabled = undoEnabled,
                    onInstall = { calls.installs++ },
                    onNotNow = { calls.notNows++ },
                    onUpgrade = { calls.upgrades++ },
                    onUndo = { calls.undos++ },
                    onOpen = { calls.opens++ },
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

    @Test
    fun `an upgrade card names Premium, offers not now and see premium, and never installs`() {
        val calls = show(app(installed = false, premium = true), state = SuggestionState.Upgrade)
        compose.onNodeWithText(
            str(R.string.chat_suggest_upgrade_title, str(PreviewEntry.titleRes)),
            useUnmergedTree = true,
        ).assertExists()
        compose.onNodeWithText(str(R.string.action_install)).assertDoesNotExist()
        compose.onNodeWithText(str(R.string.chat_suggest_not_now)).performClick()
        compose.onNodeWithText(str(R.string.chat_suggest_see_premium)).performClick()
        assertEquals(1, calls.notNows)
        assertEquals(1, calls.upgrades)
        assertEquals(0, calls.installs)
    }

    @Test
    fun `an added card says so and opens the app`() {
        val calls = show(app(installed = true), state = SuggestionState.Added)
        compose.onNodeWithText(
            str(R.string.chat_install_added, str(PreviewEntry.titleRes)),
            useUnmergedTree = true,
        ).assertExists()
        compose.onNodeWithText(str(R.string.chat_suggest_not_now)).assertDoesNotExist()
        compose.onNodeWithText(str(R.string.chat_suggest_try_again)).assertDoesNotExist()
        compose.onNodeWithText(str(R.string.action_open)).performClick()
        assertEquals(1, calls.opens)
    }

    @Test
    fun `undo waits for the turn to end, then uninstalls`() {
        val calls = show(app(installed = true), state = SuggestionState.Added, undoEnabled = false)
        compose.onNodeWithText(str(R.string.chat_install_undo)).assertIsNotEnabled()
        compose.onNodeWithText(str(R.string.chat_install_undo)).performClick()
        assertEquals(0, calls.undos)
    }

    @Test
    fun `an enabled undo calls onUndo`() {
        val calls = show(app(installed = true), state = SuggestionState.Added)
        compose.onNodeWithText(str(R.string.chat_install_undo)).performClick()
        assertEquals(1, calls.undos)
    }

    @Test
    fun `an offer has no see premium and no open`() {
        show(app(installed = false))
        compose.onNodeWithText(str(R.string.chat_suggest_see_premium)).assertDoesNotExist()
        compose.onNodeWithText(str(R.string.action_open)).assertDoesNotExist()
    }

    private fun row(id: String, installed: Boolean = false, premium: Boolean = false, entitled: Boolean? = installed) =
        StoreAppOut(id = id, name = id, icon = "", premium = premium, installed = installed, entitled = entitled)

    private fun reply(suggested: List<String> = emptyList(), installedApps: List<String> = emptyList()) =
        ChatMessage("", fromUser = false, suggestedApps = suggested, installedApps = installedApps)

    @Test
    fun `an install and a suggestion of one app draw one card, the install`() {
        val habits = row("habits", installed = true)
        val shown = shownSuggestions(
            reply(suggested = listOf("habits", "todo"), installedApps = listOf("habits")),
            bundled = mapOf("habits" to PreviewEntry, "todo" to PreviewEntry),
            apps = listOf(habits, row("todo")),
            dismissed = emptySet(),
            premiumActive = false,
        )
        assertEquals(
            listOf(
                ShownSuggestion(habits, SuggestionOrigin.Installed),
                ShownSuggestion(row("todo"), SuggestionOrigin.Suggested),
            ),
            shown,
        )
    }

    @Test
    fun `a dismissal waves off an offer but never an added app`() {
        val habits = row("habits", installed = true)
        val shown = shownSuggestions(
            reply(suggested = listOf("todo"), installedApps = listOf("habits")),
            bundled = mapOf("habits" to PreviewEntry, "todo" to PreviewEntry),
            apps = listOf(habits, row("todo")),
            dismissed = setOf("habits", "todo"),
            premiumActive = false,
        )
        assertEquals(listOf(ShownSuggestion(habits, SuggestionOrigin.Installed)), shown)
    }

    @Test
    fun `not now after an undo hides the card`() {
        val shown = shownSuggestions(
            reply(installedApps = listOf("habits")),
            bundled = mapOf("habits" to PreviewEntry),
            apps = listOf(row("habits")),
            dismissed = setOf("habits"),
            premiumActive = false,
        )
        assertEquals(emptyList<ShownSuggestion>(), shown)
    }

    @Test
    fun `while the plan is unknown no offer or upgrade card draws`() {
        val installed = row("habits", installed = true)
        val shown = shownSuggestions(
            reply(suggested = listOf("todo", "notes", "habits"), installedApps = listOf("habits")),
            bundled = mapOf("habits" to PreviewEntry, "todo" to PreviewEntry, "notes" to PreviewEntry),
            apps = listOf(installed, row("todo"), row("notes", premium = true)),
            dismissed = emptySet(),
            premiumActive = null,
        )
        assertEquals(listOf(ShownSuggestion(installed, SuggestionOrigin.Installed)), shown)
    }

    @Test
    fun `a premium app for a free user is an upgrade, installed or not`() {
        val premiumApp = row("notes", premium = true)
        assertEquals(
            SuggestionState.Upgrade,
            suggestionState(premiumApp, SuggestionOrigin.Suggested, premiumActive = false),
        )
        assertEquals(
            SuggestionState.Upgrade,
            suggestionState(
                premiumApp.copy(installed = true, entitled = false),
                SuggestionOrigin.Installed,
                premiumActive = false,
            ),
        )
    }

    @Test
    fun `an app the agent added is Added, one the user installed from an offer is Ready`() {
        val usable = row("todo", installed = true)
        assertEquals(SuggestionState.Added, suggestionState(usable, SuggestionOrigin.Installed, premiumActive = false))
        assertEquals(SuggestionState.Ready, suggestionState(usable, SuggestionOrigin.Suggested, premiumActive = false))
    }

    @Test
    fun `after undo an added app is offered again`() {
        val undone = row("todo", installed = false)
        assertEquals(SuggestionState.Offer, suggestionState(undone, SuggestionOrigin.Installed, premiumActive = false))
    }

    @Test
    fun `Premium active turns an upgrade into an offer`() {
        val premiumApp = row("notes", premium = true)
        assertEquals(
            SuggestionState.Offer,
            suggestionState(premiumApp, SuggestionOrigin.Suggested, premiumActive = true),
        )
        // An installed row that is still locked stays an upgrade: the plan alone does not unlock it.
        assertEquals(
            SuggestionState.Upgrade,
            suggestionState(
                premiumApp.copy(installed = true, entitled = false),
                SuggestionOrigin.Installed,
                premiumActive = true,
            ),
        )
    }
}
