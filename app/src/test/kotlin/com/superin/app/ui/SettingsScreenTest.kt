package com.superin.app.ui

import androidx.annotation.StringRes
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.superin.app.R
import com.superin.app.ui.theme.SuperinTheme
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException
import com.superin.platform.sdk.R as SdkR

/**
 * Account deletion is irreversible, so the properties worth a test are the ones that
 * stop it or explain it: one tap must not delete, an in-flight request must not be
 * tappable twice, and a failure must leave the user on a screen that says so.
 *
 * Runs on the JVM under Robolectric, in the ordinary `test` gate — see StoreScreenTest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class SettingsScreenTest {

    @get:Rule
    val compose = createComposeRule(StandardTestDispatcher())

    private fun string(@StringRes id: Int, vararg args: Any): String =
        RuntimeEnvironment.getApplication().getString(id, *args)

    @Test
    fun `opening the dialog deletes nothing`() {
        var calls = 0
        compose.setContent { SuperinTheme { SettingsScreen(onDeleteAccount = { calls++ }) } }

        compose.onNodeWithText(string(R.string.settings_delete_account)).performClick()
        compose.waitForIdle()

        assertEquals(0, calls)
        compose.onNodeWithText(string(R.string.settings_delete_account_confirm)).assertExists()
    }

    @Test
    fun `a delete in flight cannot be tapped again`() {
        // Never returns, so "in flight" is a fact about the request rather than an
        // artefact of a scheduler the test declines to advance.
        compose.setContent { SuperinTheme { SettingsScreen(onDeleteAccount = { awaitCancellation() }) } }

        compose.onNodeWithText(string(R.string.settings_delete_account)).performClick()
        compose.onNodeWithText(string(R.string.settings_delete_account_confirm)).performClick()
        compose.waitForIdle()

        // Both buttons dead: the DELETE cannot be fired twice, and the dialog cannot be
        // dismissed out from under a request whose outcome the user still needs.
        compose.onNodeWithText(string(R.string.settings_delete_account_confirm)).assertIsNotEnabled()
        compose.onNodeWithText(string(R.string.action_cancel)).assertIsNotEnabled()
    }

    @Test
    fun `a failed delete is reported and the session UI stays`() {
        compose.setContent {
            SuperinTheme { SettingsScreen(onDeleteAccount = { throw IOException("offline") }) }
        }

        compose.onNodeWithText(string(R.string.settings_delete_account)).performClick()
        compose.onNodeWithText(string(R.string.settings_delete_account_confirm)).performClick()
        compose.waitForIdle()

        // toUserMessage maps a non-ApiException to the SDK's network message; asserting
        // the resolved string pins that this screen renders a UserMessage rather than a
        // message of its own invention.
        val expected = string(R.string.error_prefix, string(SdkR.string.superin_error_network))
        compose.onNodeWithText(expected).assertExists()
        // Still signed in: the sign-out button is the session's presence on this screen.
        compose.onNodeWithText(string(R.string.settings_sign_out)).assertExists()
    }
}
