package com.superin.app.auth

import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.LinkAnnotation
import com.superin.app.BuildConfig
import com.superin.app.R
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The consent line is the one thing on this screen with a legal job: the documents it names
 * must be the documents it opens, before an account exists.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class SignInScreenTest {

    @get:Rule val compose = createComposeRule()

    @Test
    fun `the consent line links each document name to its own page`() {
        compose.setContent { SuperinTheme { SignInScreen(state = SignInUiState.Idle, onSignIn = {}) } }

        val terms = string(R.string.sign_in_consent_terms)
        val privacy = string(R.string.sign_in_consent_privacy)
        val line = compose.onNodeWithText(string(R.string.sign_in_consent, terms, privacy))
            .fetchSemanticsNode().config[SemanticsProperties.Text].single()

        // Linked text to URL, read off the rendered AnnotatedString: pins the words each link
        // covers as well as where it goes.
        val links = line.getLinkAnnotations(0, line.length).associate { link ->
            line.substring(link.start, link.end) to (link.item as LinkAnnotation.Url).url
        }
        assertEquals(
            mapOf(
                terms to "${BuildConfig.SERVER_BASE_URL}/legal/terms#en",
                privacy to "${BuildConfig.SERVER_BASE_URL}/legal/privacy#en",
            ),
            links,
        )
    }

    @Test
    fun `the brand name is a Title 1 heading`() {
        compose.setContent { SuperinTheme { SignInScreen(state = SignInUiState.Idle, onSignIn = {}) } }

        compose.onNode(hasText(string(R.string.app_name)) and isHeading()).assertExists()
    }

    @Test
    fun `a sign-in failure says why, and the in-flight button speaks one state`() {
        var state by mutableStateOf<SignInUiState>(SignInUiState.Error(UserMessage(R.string.sign_in_no_google_account)))
        compose.setContent { SuperinTheme { SignInScreen(state = state, onSignIn = {}) } }
        val error = string(R.string.sign_in_error, string(R.string.sign_in_no_google_account))
        compose.onNodeWithText(error).assertIsDisplayed()

        compose.runOnUiThread { state = SignInUiState.Loading }
        compose.waitForIdle()
        compose.onNodeWithText(string(R.string.sign_in_google_button)).assertDoesNotExist()
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertExists()
        compose.onNodeWithText(error).assertDoesNotExist()
    }

    private fun string(@StringRes id: Int, vararg args: Any): String =
        RuntimeEnvironment.getApplication().getString(id, *args)
}
