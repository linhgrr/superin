package com.superin.app.store

import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.superin.app.R
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppPrompt
import com.superin.platform.sdk.PlatformContext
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
import com.superin.platform.sdk.R as SdkR

private class DetailEntry : AppEntry {
    override val appId = "todo"
    override val titleRes = R.string.app_name
    override val iconRes = SdkR.drawable.superin_ic_extension
    override val descriptionRes = R.string.store_intro_title
    override val abilities = listOf(R.string.apps_title, R.string.apps_section_active)
    override val prompts =
        listOf(AppPrompt(R.string.apps_action_open, sendNow = true), AppPrompt(R.string.apps_action_browse_store))
    override val dataUse = listOf(R.string.apps_uninstall_body)

    @androidx.compose.runtime.Composable
    override fun Content(platform: PlatformContext, params: Map<String, String>) = Unit
}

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

    private fun show(app: StoreAppOut, busy: Boolean = false, notifications: Boolean? = null): Calls {
        val calls = Calls()
        compose.setContent {
            SuperinTheme {
                AppDetailSheet(
                    app = app,
                    entry = DetailEntry(),
                    busy = busy,
                    notificationsEnabled = notifications,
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
        compose.onNodeWithText("Todo").assertExists()
        compose.onNodeWithText(str(R.string.apps_title)).assertExists()
        compose.onNodeWithText(str(R.string.apps_section_active)).assertExists()
        compose.onNodeWithText(str(R.string.store_prompt_quoted, str(R.string.apps_action_open))).assertExists()
        compose.onNodeWithText(str(R.string.store_prompt_quoted, str(R.string.apps_action_browse_store))).assertExists()
        compose.onNodeWithText(str(R.string.apps_uninstall_body)).assertExists()
    }

    @Test
    fun `tapping a prompt hands back its text and whether to send it`() {
        val calls = show(app(installed = false))
        compose.onNodeWithText(str(R.string.store_prompt_quoted, str(R.string.apps_action_browse_store)))
            .performScrollTo().performClick()
        compose.onNodeWithText(str(R.string.store_prompt_quoted, str(R.string.apps_action_open)))
            .performScrollTo().performClick()
        assertEquals(
            listOf(str(R.string.apps_action_browse_store) to false, str(R.string.apps_action_open) to true),
            calls.prompts,
        )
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
    fun `an installed app without a switch has no notification row`() {
        show(app(installed = true), notifications = null)
        compose.onAllNodesWithText(str(R.string.apps_proactive_notifications)).assertCountEquals(0)
    }

    @Test
    fun `remove asks first and only confirming uninstalls`() {
        val calls = show(app(installed = true))
        compose.onNodeWithText(str(R.string.action_uninstall)).performScrollTo().performClick()
        compose.onNodeWithText(str(R.string.apps_uninstall_title, "Todo")).assertExists()
        assertEquals(0, calls.uninstalls)
        // The sheet's own Remove and the dialog's confirm share a label; the dialog's is last.
        compose.onAllNodesWithText(str(R.string.action_uninstall))[1].performClick()
        assertEquals(1, calls.uninstalls)
        compose.onAllNodesWithText(str(R.string.apps_uninstall_title, "Todo")).assertCountEquals(0)
    }
}
