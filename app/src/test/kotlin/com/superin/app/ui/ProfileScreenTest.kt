package com.superin.app.ui

import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.superin.app.R
import com.superin.platform.sdk.ui.theme.SuperinTheme
import kotlinx.coroutines.ExperimentalCoroutinesApi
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

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
// Same reason as StoreScreenTest: the real Application builds AppGraph, which
// needs an AndroidKeyStore Robolectric does not shadow.
@Config(application = android.app.Application::class)
class ProfileScreenTest {

    // The dispatcher-taking overload, matching StoreScreenTest. This screen has
    // no ViewModel, so Dispatchers.setMain is unnecessary; using the same rule
    // signature keeps one idiom in the module.
    @get:Rule val compose = createComposeRule(StandardTestDispatcher())

    @Test
    fun `sign out button reports the tap`() {
        var signedOut = false
        compose.setContent { SuperinTheme { ProfileScreen(onSignOut = { signedOut = true }) } }

        compose
            .onNodeWithText(RuntimeEnvironment.getApplication().getString(R.string.settings_sign_out))
            .performClick()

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

        compose.setContent { SuperinTheme { ProfileScreen(onSignOut = {}) } }
        val app = RuntimeEnvironment.getApplication()

        compose.onNodeWithText(app.getString(R.string.settings_language_vi)).performClick()
        assertEquals("vi", AppCompatDelegate.getApplicationLocales().toLanguageTags())

        // System default clears the override rather than setting a locale — an
        // empty LocaleListCompat, not "" as a language tag among others.
        compose.onNodeWithText(app.getString(R.string.settings_language_system)).performClick()
        assertEquals("", AppCompatDelegate.getApplicationLocales().toLanguageTags())
    }
}
