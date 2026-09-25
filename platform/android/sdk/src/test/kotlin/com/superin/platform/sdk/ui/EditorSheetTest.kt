package com.superin.platform.sdk.ui

import androidx.activity.BackEventCompat
import androidx.activity.ComponentDialog
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import com.superin.platform.sdk.R
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

private const val BODY = "Draft body"

/**
 * [SuperinEditorSheet]'s guard, one dismissal path at a time. `dirty` is handed in rather than
 * derived from a typed field: what counts as an edit is each caller's call, and the callers'
 * own tests (ReminderEditorTest, NotesScreenTest) pin that their edits reach it.
 *
 * No coroutine work of this sheet's own, so the plain one-arg `createComposeRule()` is enough,
 * the choice [ScreenChromeTest] makes for the same reason.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class EditorSheetTest {

    @get:Rule
    val compose = createComposeRule()

    private fun string(@StringRes id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    private var dismissed = 0

    // State, so a test can dirty the sheet after it has opened.
    private val isDirty = mutableStateOf(false)

    private fun showSheet(dirty: Boolean) {
        isDirty.value = dirty
        compose.setContent {
            SuperinTheme {
                SuperinEditorSheet(dirty = isDirty.value, onDismiss = { dismissed++ }) {
                    Text(BODY, Modifier.fillMaxWidth())
                }
            }
        }
    }

    // The scrim tap's own path: M3 gives the drag handle a Dismiss action calling the same
    // animateToDismiss the scrim does, and a Robolectric tap cannot aim at the scrim behind
    // a full-height sheet. It asks confirmValueChange before hiding, as a swipe down does.
    private fun dismissLikeAScrimTap() {
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss))
            .performSemanticsAction(SemanticsActions.Dismiss)
        compose.waitForIdle()
    }

    // A predictive back gesture -- start, drag to the end, release -- on the sheet dialog's own
    // dispatcher, where both M3's callback and the sheet's BackHandler register.
    private fun backGesture() {
        compose.runOnIdle {
            val dispatcher = (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher
            dispatcher.dispatchOnBackStarted(BackEventCompat(0f, 0f, 0f, BackEventCompat.EDGE_LEFT))
            dispatcher.dispatchOnBackProgressed(BackEventCompat(0f, 0f, 1f, BackEventCompat.EDGE_LEFT))
            dispatcher.onBackPressed()
        }
        compose.waitForIdle()
    }

    private fun bodyWidth() = compose.onNodeWithText(BODY).fetchSemanticsNode().boundsInRoot.width

    @Test
    fun `a scrim tap on a dirty sheet asks before discarding it`() {
        showSheet(dirty = true)

        dismissLikeAScrimTap()

        compose.onNodeWithText(string(R.string.superin_discard_title)).assertIsDisplayed()
        assertEquals(0, dismissed)
    }

    @Test
    fun `a sheet dirtied after it opened still vetoes a scrim tap`() {
        // The veto lambda is remembered once, when the sheet opens clean, so it has to read
        // `dirty` as it is now rather than capture the value it was built with.
        showSheet(dirty = false)
        compose.runOnIdle { isDirty.value = true }

        dismissLikeAScrimTap()

        compose.onNodeWithText(string(R.string.superin_discard_title)).assertIsDisplayed()
        // Displayed, not merely present: a veto that let the hide through leaves the node
        // composed in a sheet that has slid away.
        compose.onNodeWithText(BODY).assertIsDisplayed()
        assertEquals(0, dismissed)
    }

    @Test
    fun `system back on a dirty sheet asks before discarding it`() {
        showSheet(dirty = true)

        backGesture()

        compose.onNodeWithText(string(R.string.superin_discard_title)).assertIsDisplayed()
        assertEquals(0, dismissed)
        // The veto leaves the sheet where it was, not merely composed.
        compose.onNodeWithText(BODY).assertIsDisplayed()
    }

    @Test
    fun `a back gesture on a dirty sheet leaves it full size after Keep editing`() {
        // The on-device bug: M3's own predictive-back callback shrinks the sheet as the
        // gesture progresses and never restores it after a vetoed hide.
        showSheet(dirty = true)
        val fullWidth = bodyWidth()

        backGesture()
        compose.onNodeWithText(string(R.string.superin_action_keep_editing)).performClick()
        compose.waitForIdle()

        assertEquals(fullWidth, bodyWidth(), 0.5f)
    }

    @Test
    fun `Discard dismisses the sheet exactly once`() {
        showSheet(dirty = true)
        dismissLikeAScrimTap()

        compose.onNodeWithText(string(R.string.superin_action_discard)).performClick()
        compose.waitForIdle()

        assertEquals(1, dismissed)
        compose.onNodeWithText(string(R.string.superin_discard_title)).assertDoesNotExist()
    }

    @Test
    fun `Keep editing closes the dialog and leaves the sheet in place`() {
        showSheet(dirty = true)
        dismissLikeAScrimTap()

        compose.onNodeWithText(string(R.string.superin_action_keep_editing)).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.superin_discard_title)).assertDoesNotExist()
        // Displayed, not merely present: a sheet that hid anyway would still hold the node.
        compose.onNodeWithText(BODY).assertIsDisplayed()
        assertEquals(0, dismissed)
    }

    @Test
    fun `a scrim tap on a clean sheet dismisses at once, with no dialog`() {
        showSheet(dirty = false)

        dismissLikeAScrimTap()

        assertEquals(1, dismissed)
        compose.onNodeWithText(string(R.string.superin_discard_title)).assertDoesNotExist()
    }

    @Test
    fun `a back gesture on a clean sheet dismisses through the sheet itself, with no dialog`() {
        showSheet(dirty = false)

        backGesture()

        assertEquals(1, dismissed)
        compose.onNodeWithText(string(R.string.superin_discard_title)).assertDoesNotExist()
    }
}
