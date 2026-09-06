package com.superin.app.ui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.superin.app.R
import com.superin.platform.sdk.ui.theme.SuperinTheme
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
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
}
