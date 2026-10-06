package com.superin.platform.sdk.ui.theme

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import org.junit.Assert.assertTrue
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

    @Test
    fun `semanticsOnlyWhen clears only the semantics set after it, so it goes first in the chain`() {
        compose.setContent {
            Box(Modifier.testTag("before").semantics { heading() }.semanticsOnlyWhen(false))
            Box(Modifier.testTag("after").semanticsOnlyWhen(false).semantics { heading() })
        }

        // Set before the clear: the heading survives it.
        compose.onNodeWithTag("before").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        // Set after the clear: the heading never reaches the node.
        compose.onNodeWithTag("after").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Heading))
    }

    @Test
    fun `an animated row keeps showing its last value while it exits, unspoken, then leaves`() {
        var message: String? by mutableStateOf("Could not save")
        compose.setContent {
            AnimatedRow(message, Modifier.testTag("row")) { Text(it) }
        }
        compose.waitForIdle()
        val full = compose.onNodeWithTag("row").getBoundsInRoot().height

        compose.mainClock.autoAdvance = false
        message = null
        compose.waitForIdle() // recomposes, but with the clock held the exit has not moved yet
        compose.mainClock.advanceTimeBy(MID_EXIT_MS)

        // Mid-exit the row is shrinking from the message's height, not an empty box already at zero...
        val midExit = compose.onNodeWithTag("row").getBoundsInRoot().height
        assertTrue("mid-exit height $midExit of $full", midExit > 0.dp && midExit < full)
        // ...but no longer says it: an error row is a live region.
        compose.onNodeWithText("Could not save").assertDoesNotExist()

        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithTag("row").assertDoesNotExist()
    }

    private companion object {
        const val MID_EXIT_MS = 100L
    }
}
