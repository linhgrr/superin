package com.superin.app.auth

import android.animation.ValueAnimator
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.superin.app.R
import com.superin.app.SignedOutMaxWidth
import com.superin.app.TestAppEntry
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
    @Config(application = android.app.Application::class, qualifiers = "w1000dp-h800dp")
    fun `on a tablet the intro is a centred column of at most 600 dp`() {
        show()

        // Skip and Next sit at the ends of a bar that fills the column, so they pin the column's edges.
        val skip = text(R.string.intro_skip).fetchSemanticsNode().boundsInRoot
        val next = text(R.string.intro_next).fetchSemanticsNode().boundsInRoot
        val density = Density(RuntimeEnvironment.getApplication())
        val cap = with(density) { SignedOutMaxWidth.toPx() }
        val window = with(density) { 1000.dp.toPx() }
        assertTrue("skip left ${skip.left}", skip.left >= (window - cap) / 2 - 1f)
        assertTrue("next right ${next.right}", next.right <= (window + cap) / 2 + 1f)
        // Not just inside: the column is there, so the buttons are not out at the window's edges.
        assertTrue("skip left ${skip.left}", skip.left <= (window - cap) / 2 + with(density) { 48.dp.toPx() })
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

    @Test
    fun `system back on a middle page returns to the previous one`() {
        var owner: OnBackPressedDispatcherOwner? = null
        compose.setContent {
            owner = LocalOnBackPressedDispatcherOwner.current
            SuperinTheme { IntroScreen(SignInUiState.Idle, false, listOf(TestAppEntry()), {}, {}) }
        }
        text(R.string.intro_next).performClick()
        compose.waitForIdle()
        text(R.string.intro_say_title).assertExists()

        compose.runOnUiThread { owner!!.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()

        text(R.string.intro_meet_title).assertExists()
    }

    @Test
    fun `an intro page title is a heading`() {
        show()

        text(R.string.intro_meet_title).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    }

    private fun showDemo(playing: Boolean, entries: List<AppEntry> = listOf(TestAppEntry())) {
        compose.setContent { SuperinTheme { IntroDemo(playing, entries) } }
    }

    private fun card() = compose.onNodeWithTag(DEMO_CARD_TAG)

    private fun visiblePrompt() = compose.onNode(hasText(string(R.string.intro_demo_prompt)), useUnmergedTree = true)

    @Test
    fun `with animators off the demo shows the prompt and the card at once`() {
        setDurationScale(0f)
        try {
            showDemo(playing = true)
            visiblePrompt().assertExists()
            card().assertExists()
        } finally {
            setDurationScale(1f)
        }
    }

    @Test
    fun `a played demo starts without the card and ends with it`() {
        compose.mainClock.autoAdvance = false
        showDemo(playing = true)
        card().assertDoesNotExist()
        visiblePrompt().assertDoesNotExist()

        compose.mainClock.advanceTimeBy(DEMO_TOTAL_MS + 500)

        card().assertExists()
        visiblePrompt().assertExists().assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility))
        compose.onNode(hasDescription(string(R.string.intro_demo_prompt))).assertExists()
    }

    @Test
    fun `a demo that is not playing and never played waits at the start frame`() {
        showDemo(playing = false)
        card().assertDoesNotExist()
        visiblePrompt().assertDoesNotExist()
    }

    @Test
    fun `a demo left mid-typing jumps to the final frame`() {
        var playing by mutableStateOf(true)
        compose.mainClock.autoAdvance = false
        compose.setContent { SuperinTheme { IntroDemo(playing, listOf(TestAppEntry())) } }
        compose.mainClock.advanceTimeBy(5 * 35L)
        card().assertDoesNotExist()
        visiblePrompt().assertDoesNotExist()

        playing = false
        compose.mainClock.advanceTimeBy(500)

        card().assertExists()
        visiblePrompt().assertExists()
    }

    @Test
    fun `the demo card is named for the reminders entry`() {
        compose.mainClock.autoAdvance = false
        showDemo(playing = true, entries = listOf(TestAppEntry("reminders")))
        compose.mainClock.advanceTimeBy(DEMO_TOTAL_MS + 500)
        compose.onNode(hasText(string(R.string.test_app_reminders)), useUnmergedTree = true).assertExists()
    }

    @Test
    fun `swiping to the last page marks the intro seen once`() {
        show()

        repeat(INTRO_PAGES - 1) { swipe ->
            compose.onNode(
                SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange),
            ).performTouchInput {
                swipeLeft()
            }
            compose.waitForIdle()
            if (swipe < INTRO_PAGES - 2) assertEquals(0, introSeenCalls)
        }

        text(R.string.sign_in_google_button).assertExists()
        assertEquals(1, introSeenCalls)
    }

    // The hidden static the system's "remove animations" setting ends up in; see InstallMomentTest.
    private fun setDurationScale(scale: Float) {
        ValueAnimator::class.java.getMethod("setDurationScale", Float::class.javaPrimitiveType).invoke(null, scale)
    }

    private fun hasDescription(d: String) = SemanticsMatcher("description $d") {
        it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(d) == true
    }

    private fun string(@StringRes id: Int, vararg args: Any): String =
        RuntimeEnvironment.getApplication().getString(id, *args)
}
