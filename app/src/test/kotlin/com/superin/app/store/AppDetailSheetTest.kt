package com.superin.app.store

import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.superin.app.PreviewEntry
import com.superin.app.R
import com.superin.app.StoreAction
import com.superin.platform.sdk.generated.StoreAppOut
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
@Config(application = android.app.Application::class)
class AppDetailSheetTest {
    @get:Rule val compose = createComposeRule()

    private fun str(id: Int, vararg args: Any) = RuntimeEnvironment.getApplication().getString(id, *args)

    private fun app(installed: Boolean, entitled: Boolean = true) =
        StoreAppOut(id = "todo", name = "Todo", icon = "✅", premium = false, installed = installed, entitled = entitled)

    private class Calls {
        val actions = mutableListOf<StoreAction>()
        val prompts = mutableListOf<Pair<String, Boolean>>()
        val toggles = mutableListOf<Boolean>()
        var uninstalls = 0
    }

    private fun show(
        app: StoreAppOut,
        busy: Boolean = false,
        notifications: Boolean? = null,
        osAllowed: Boolean = true,
    ): Calls {
        val calls = Calls()
        compose.setContent {
            SuperinTheme {
                AppDetailSheet(
                    app = app,
                    entry = PreviewEntry,
                    busy = busy,
                    notificationsEnabled = notifications,
                    osNotificationsAllowed = osAllowed,
                    onAction = { calls.actions += it },
                    onPrompt = { text, now -> calls.prompts += text to now },
                    onToggleNotifications = { calls.toggles += it },
                    onUninstall = { calls.uninstalls++ },
                    onDismiss = {},
                )
            }
        }
        return calls
    }

    @Test
    fun `the sheet shows the name, every ability, every prompt quoted and the data use`() {
        show(app(installed = false))
        compose.onNodeWithText(str(PreviewEntry.titleRes)).assertExists()
        compose.onNodeWithText(str(R.string.apps_title)).assertExists()
        compose.onNodeWithText(str(R.string.apps_status_active)).assertExists()
        compose.onNodeWithText(str(R.string.store_prompt_quoted, str(R.string.apps_action_details))).assertExists()
        compose.onNodeWithText(str(R.string.store_prompt_quoted, str(R.string.apps_action_browse_store))).assertExists()
        compose.onNodeWithText(str(R.string.apps_uninstall_body)).assertExists()
    }

    @Test
    fun `tapping a prompt hands back its text and whether to send it, and the sheet leaves after the first`() {
        val calls = show(app(installed = false))
        compose.onNodeWithText(str(R.string.store_prompt_quoted, str(R.string.apps_action_browse_store)))
            .performScrollTo().performClick()
        assertEquals(listOf(str(R.string.apps_action_browse_store) to false), calls.prompts)
    }

    @Test
    fun `a second tap while the sheet slides away does nothing`() {
        val calls = show(app(installed = false))
        val chip = compose.onNodeWithText(str(R.string.store_prompt_quoted, str(R.string.apps_action_details)))
        chip.performScrollTo().performClick()
        chip.performClick()
        assertEquals(listOf(str(R.string.apps_action_details) to true), calls.prompts)
    }

    @Test
    fun `an uninstalled app offers install and nothing else`() {
        val calls = show(app(installed = false))
        compose.onNodeWithText(str(R.string.action_install)).performClick()
        assertEquals(listOf(StoreAction.Install), calls.actions)
        compose.onAllNodesWithText(str(R.string.action_uninstall)).assertCountEquals(0)
        compose.onAllNodesWithText(str(R.string.apps_proactive_notifications)).assertCountEquals(0)
    }

    @Test
    fun `an installed entitled app offers open`() {
        val calls = show(app(installed = true))
        compose.onNodeWithText(str(R.string.action_open)).performClick()
        assertEquals(listOf(StoreAction.Open), calls.actions)
    }

    @Test
    fun `a busy primary button shows progress, no label and ignores taps`() {
        val calls = show(app(installed = false), busy = true)
        compose.onAllNodesWithText(str(R.string.action_install)).assertCountEquals(0)
        val button = hasClickAction() and hasAnyDescendant(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate))
        compose.onNode(button).assertIsNotEnabled()
        compose.onNode(hasContentDescription(str(R.string.action_install))).assertExists()
        assertTrue(calls.actions.isEmpty())
    }

    @Test
    fun `the notification row shows only when the app has a switch and toggles it`() {
        val calls = show(app(installed = true), notifications = false)
        compose.onNodeWithText(str(R.string.apps_proactive_notifications)).performScrollTo()
        compose.onNode(isToggleable()).performClick()
        assertEquals(listOf(true), calls.toggles)
    }

    @Test
    fun `notifications on but OS permission denied reads off, and one tap asks to enable`() {
        // The pref is on, yet the OS switch is off: the row must read off (matching the My apps
        // pill), and a single tap must try to enable -- which is where the OS permission is asked.
        val calls = show(app(installed = true), notifications = true, osAllowed = false)
        compose.onNodeWithText(str(R.string.apps_proactive_notifications)).performScrollTo()
        val switch = compose.onNode(isToggleable())
        switch.assertIsOff()
        switch.performClick()
        assertEquals(listOf(true), calls.toggles)
    }

    @Test
    fun `an installed app without a switch has no notification row`() {
        show(app(installed = true), notifications = null)
        compose.onAllNodesWithText(str(R.string.apps_proactive_notifications)).assertCountEquals(0)
    }

    @Test
    fun `remove asks first and only confirming uninstalls`() {
        val calls = show(app(installed = true))
        compose.onNodeWithText(str(R.string.action_uninstall)).performScrollTo().performClick()
        compose.onNodeWithText(str(R.string.apps_uninstall_title, str(PreviewEntry.titleRes))).assertExists()
        assertEquals(0, calls.uninstalls)
        compose.onNode(
            hasText(str(R.string.action_uninstall)) and hasAnySibling(hasText(str(R.string.action_cancel))),
        ).performClick()
        assertEquals(1, calls.uninstalls)
        compose.onAllNodesWithText(str(R.string.apps_uninstall_title, str(PreviewEntry.titleRes))).assertCountEquals(0)
    }
}
