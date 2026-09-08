package com.superin.app

import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.superin.platform.sdk.ui.theme.SuperinTheme
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException
import com.superin.platform.sdk.R as SdkR

/**
 * The profile tab carries the two settings a user changes and the one action they cannot
 * undo. The tab rather than [ProfileScreen], because since the split one of those two
 * settings is written by the Route.
 *
 * Deletion being irreversible is what decides which properties are worth a test: one
 * tap must not delete, cancelling must not delete, an in-flight request must not be
 * tappable twice, and a failure must both say so and leave the screen in a state the
 * user can act from -- including trying again.
 *
 * Six of the seven drive [ProfileScreen], because the delete flow and the sign-out button
 * are the screen's own -- and driving them there means no test but one has to stand an
 * Activity up or touch the process-wide locale. The locale test drives [ProfileRoute],
 * which is what performs that write.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
// Same reason as StoreScreenTest: a screen test has no business booting the app graph.
// SuperinApp would survive being built here now (EncryptedTokenStoreTest covers exactly
// that), but it would still stand up an HTTP client and a device id this screen never
// touches.
@Config(application = android.app.Application::class)
class ProfileScreenTest {

    // The dispatcher-taking overload, matching StoreScreenTest. This screen has
    // no ViewModel, so Dispatchers.setMain is unnecessary; using the same rule
    // signature keeps one idiom in the module.
    @get:Rule val compose = createComposeRule(StandardTestDispatcher())

    // The language pair is fixture noise everywhere except the locale test, which drives
    // the Route instead -- so it is named once here rather than at six call sites. Same
    // idiom as ChatScreenTest.render and AppsScreenTest.show.
    private fun show(onSignOut: () -> Unit = {}, onDeleteAccount: suspend () -> Unit = {}) {
        compose.setContent {
            SuperinTheme {
                ProfileScreen(
                    selectedLanguage = "",
                    onSelectLanguage = {},
                    onSignOut = onSignOut,
                    onDeleteAccount = onDeleteAccount,
                )
            }
        }
    }

    @Test
    fun `sign out button reports the tap`() {
        var signedOut = false
        show(onSignOut = { signedOut = true })

        compose.onNodeWithText(string(R.string.settings_sign_out)).performClick()

        assertTrue(signedOut)
    }

    @Test
    fun `selecting a language row applies that locale`() {
        // AppCompatDelegate only routes get/setApplicationLocales through the real
        // (Robolectric-shadowed) LocaleManager once some AppCompatDelegate is
        // registered — production has MainActivity for that. Compose's own test
        // host is a bare ComponentActivity, so without this the calls are no-ops
        // and every assertion below would read back "" no matter what shipped.
        Robolectric.buildActivity(AppCompatActivity::class.java).setup()

        // The Route, not the Screen: the Route is what reads and writes the
        // process-wide locale, and this test's assertions are about that write.
        //
        // Driving the Route puts the whole chain inside one test's reach, unlike the retry
        // assertions in StoreScreenTest. Measured: dropping `onSelectLanguage(option.tag)`
        // from the Screen's LanguageRow, and dropping `setApplicationLocales` from the
        // Route, each leave 7 tests with this one failing -- so both halves are pinned, and
        // no second test is needed to cover the Route's own link.
        compose.setContent { SuperinTheme { ProfileRoute(onSignOut = {}, onDeleteAccount = {}) } }

        compose.onNodeWithText(string(R.string.settings_language_vi)).performClick()
        assertEquals("vi", AppCompatDelegate.getApplicationLocales().toLanguageTags())

        // System default clears the override rather than setting a locale — an
        // empty LocaleListCompat, not "" as a language tag among others.
        compose.onNodeWithText(string(R.string.settings_language_system)).performClick()
        assertEquals("", AppCompatDelegate.getApplicationLocales().toLanguageTags())
    }

    @Test
    fun `opening the dialog deletes nothing`() {
        var calls = 0
        show(onDeleteAccount = { calls++ })

        // Scrolled to first, because the profile content scrolls and the delete card sits
        // below the fold on a phone-sized window: an un-scrolled click is injected
        // outside the viewport, hits nothing, and looks exactly like a dead button.
        compose.onNodeWithText(string(R.string.settings_delete_account))
            .performScrollTo()
            .performClick()
        compose.waitForIdle()

        assertEquals(0, calls)
        // The confirm label, not the delete label: the delete one is on both the card
        // button and the dialog's title, so it matches two nodes once the dialog is up.
        compose.onNodeWithText(string(R.string.settings_delete_account_confirm)).assertExists()
    }

    @Test
    fun `cancelling closes the dialog and deletes nothing`() {
        // The other way out of the dialog, and the one a user reaches for after opening
        // it by accident. Nothing else asserts that Cancel is wired to the dismiss and
        // not to the confirm -- the two buttons sit four lines apart.
        var calls = 0
        show(onDeleteAccount = { calls++ })

        compose.onNodeWithText(string(R.string.settings_delete_account))
            .performScrollTo()
            .performClick()
        compose.onNodeWithText(string(R.string.action_cancel)).performClick()
        compose.waitForIdle()

        assertEquals(0, calls)
        compose.onNodeWithText(string(R.string.settings_delete_account_confirm)).assertDoesNotExist()
    }

    @Test
    fun `a delete in flight cannot be tapped again`() {
        // Never returns, so "in flight" is a fact about the request rather than an
        // artefact of a scheduler the test declines to advance.
        show(onDeleteAccount = { awaitCancellation() })

        compose.onNodeWithText(string(R.string.settings_delete_account))
            .performScrollTo()
            .performClick()
        compose.onNodeWithText(string(R.string.settings_delete_account_confirm)).performClick()
        compose.waitForIdle()

        // Both buttons dead: the DELETE cannot be fired twice, and the dialog cannot be
        // dismissed out from under a request whose outcome the user still needs.
        compose.onNodeWithText(string(R.string.settings_delete_account_confirm)).assertIsNotEnabled()
        compose.onNodeWithText(string(R.string.action_cancel)).assertIsNotEnabled()
    }

    @Test
    fun `a failed delete is reported and the dialog closes`() {
        show(onDeleteAccount = { throw IOException("offline") })

        compose.onNodeWithText(string(R.string.settings_delete_account))
            .performScrollTo()
            .performClick()
        compose.onNodeWithText(string(R.string.settings_delete_account_confirm)).performClick()
        compose.waitForIdle()

        // toUserMessage maps a non-ApiException to the SDK's network message; asserting
        // the resolved string pins that this screen renders a UserMessage rather than a
        // message of its own invention.
        //
        // And announced, not merely present: the dialog has just closed and this row is the
        // only report of the outcome the user was waiting on, so without a live region a
        // screen reader says nothing at all about a delete that failed -- and nothing
        // visible changes to reveal that the modifier was dropped.
        val expected = string(SdkR.string.superin_error_prefix, string(SdkR.string.superin_error_network))
        compose.onNodeWithText(expected)
            .assertExists()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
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
        show(
            onDeleteAccount = {
                attempts++
                throw IOException("offline")
            },
        )

        repeat(2) {
            compose.onNodeWithText(string(R.string.settings_delete_account))
                .performScrollTo()
                .performClick()
            compose.onNodeWithText(string(R.string.settings_delete_account_confirm)).performClick()
            compose.waitForIdle()
        }

        assertEquals(2, attempts)
    }

    private fun string(@StringRes id: Int, vararg args: Any): String =
        RuntimeEnvironment.getApplication().getString(id, *args)
}
