package com.superin.app.auth

import androidx.annotation.StringRes
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.superin.app.R
import com.superin.app.TestAppEntry
import com.superin.platform.sdk.UserMessage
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
class IntroScreenTest {

    @get:Rule val compose = createComposeRule()

    private var introSeenCalls = 0

    private fun show(state: SignInUiState = SignInUiState.Idle, introSeen: Boolean = false) {
        introSeenCalls = 0
        compose.setContent {
            SuperinTheme {
                IntroScreen(state, introSeen, listOf(TestAppEntry()), onSignIn = {}, onIntroSeen = { introSeenCalls++ })
            }
        }
    }

    private fun text(id: Int) = compose.onNodeWithText(string(id))

    @Test
    fun `a first launch opens on the meet page with skip and next, and no sign-in button`() {
        show()

        text(R.string.intro_meet_title).assertExists()
        text(R.string.intro_skip).assertExists()
        text(R.string.intro_next).assertExists()
        text(R.string.sign_in_google_button).assertDoesNotExist()
    }

    @Test
    fun `next advances a page at a time and the last page marks the intro seen once`() {
        show()

        text(R.string.intro_next).performClick()
        compose.waitForIdle()
        text(R.string.intro_say_title).assertExists()
        text(R.string.intro_next).performClick()
        compose.waitForIdle()
        text(R.string.intro_apps_title).assertExists()
        text(R.string.intro_next).performClick()
        compose.waitForIdle()

        text(R.string.sign_in_google_button).assertExists()
        text(R.string.intro_skip).assertDoesNotExist()
        text(R.string.intro_next).assertDoesNotExist()
        assertEquals(1, introSeenCalls)
    }

    @Test
    fun `skip lands on sign-in and marks the intro seen`() {
        show()

        text(R.string.intro_skip).performClick()
        compose.waitForIdle()

        text(R.string.sign_in_google_button).assertExists()
        assertEquals(1, introSeenCalls)
    }

    @Test
    fun `a device that has seen the intro opens on sign-in and does not mark it again`() {
        show(introSeen = true)
        compose.waitForIdle()

        text(R.string.sign_in_google_button).assertExists()
        assertEquals(0, introSeenCalls)
    }

    @Test
    fun `sign-in in flight disables the button`() {
        show(SignInUiState.Loading, introSeen = true)

        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).assertIsNotEnabled()
    }

    @Test
    fun `a sign-in error shows its message`() {
        show(SignInUiState.Error(UserMessage(R.string.sign_in_no_google_account)), introSeen = true)

        compose.onNodeWithText(
            string(R.string.sign_in_error, string(R.string.sign_in_no_google_account)),
        ).assertExists()
    }

    @Test
    fun `the page indicator is one node naming the page and the total`() {
        show()

        compose.onNode(hasDescription(string(R.string.intro_page, 1, INTRO_PAGES))).assertExists()
        text(R.string.intro_next).performClick()
        compose.waitForIdle()
        compose.onNode(hasDescription(string(R.string.intro_page, 2, INTRO_PAGES))).assertExists()
    }

    private fun hasDescription(d: String) = SemanticsMatcher("description $d") {
        it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(d) == true
    }

    private fun string(@StringRes id: Int, vararg args: Any): String =
        RuntimeEnvironment.getApplication().getString(id, *args)
}
