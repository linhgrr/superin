package com.superin.platform.sdk.ui.theme

import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class MotionTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `semanticsOnlyWhen exposes the current value and hides the outgoing one`() {
        compose.setContent {
            Text("now", Modifier.semanticsOnlyWhen(true))
            Text("gone", Modifier.semanticsOnlyWhen(false))
        }

        compose.onNodeWithText("now").assertExists()
        compose.onNodeWithText("gone").assertDoesNotExist()
    }
}
