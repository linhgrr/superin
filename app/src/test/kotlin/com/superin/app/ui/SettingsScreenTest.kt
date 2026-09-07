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
 * stop it or explain it: one tap must not delete, cancelling must not delete, an
 * in-flight request must not be tappable twice, and a failure must both say so and
 * leave the screen in a state the user can act from -- including trying again.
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
    fun `cancelling closes the dialog and deletes nothing`() {
        // The other way out of the dialog, and the one a user reaches for after opening
        // it by accident. Nothing else asserts that Cancel is wired to the dismiss and
        // not to the confirm -- the two buttons sit four lines apart.
        var calls = 0
        compose.setContent { SuperinTheme { SettingsScreen(onDeleteAccount = { calls++ }) } }

        compose.onNodeWithText(string(R.string.settings_delete_account)).performClick()
        compose.onNodeWithText(string(R.string.action_cancel)).performClick()
        compose.waitForIdle()

        assertEquals(0, calls)
        compose.onNodeWithText(string(R.string.settings_delete_account_confirm)).assertDoesNotExist()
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
    fun `a failed delete is reported and the dialog closes`() {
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
        // And the dialog is gone, which is the half the catch block has to do: leave it
        // up and the message renders behind a modal the user cannot dismiss, since
        // nothing dismisses it while a request is in flight.
        compose.onNodeWithText(string(R.string.settings_delete_account_confirm)).assertDoesNotExist()
    }

    @Test
    fun `a failed delete can be tried again`() {
        // The other half of that reset. Forget the in-flight flag and the dialog reopens
        // with a permanently disabled confirm button -- one network error would cost the
        // user the ability to delete their account at all, and it would look like a dead
        // button rather than an error.
        var attempts = 0
        compose.setContent {
            SuperinTheme {
                SettingsScreen(
                    onDeleteAccount = {
                        attempts++
                        throw IOException("offline")
                    },
                )
            }
        }

        repeat(2) {
            compose.onNodeWithText(string(R.string.settings_delete_account)).performClick()
            compose.onNodeWithText(string(R.string.settings_delete_account_confirm)).performClick()
            compose.waitForIdle()
        }

        assertEquals(2, attempts)
    }
}
