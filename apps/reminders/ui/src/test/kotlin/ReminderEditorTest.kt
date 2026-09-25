package com.superin.apps.reminders

import androidx.activity.BackEventCompat
import androidx.activity.ComponentDialog
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.TextStyle
import com.superin.platform.sdk.R as SdkR

/**
 * The editor's own state machine -- Save's enabled state and the inline error, both driven
 * by [ReminderDraft.problem] -- rendered here directly rather than through [RemindersScreen],
 * so each case needs only the [ReminderDraft] literal that provokes it. No ViewModel and no
 * transport: [ReminderEditor] takes a draft and two callbacks, nothing else.
 *
 * No coroutine work happens inside this sheet (no ViewModel, no network), so the plain
 * `androidx.compose.ui.test.junit4.createComposeRule()` is enough -- the same choice
 * `ScreenContentTest`/`ScreenChromeTest` make for the same reason, rather than the
 * dispatcher-driven `.v2` rule [RemindersScreenTest] needs for its real ViewModel.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class ReminderEditorTest {

    @get:Rule
    val compose = createComposeRule()

    private fun string(@StringRes id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    private fun string(@StringRes id: Int, vararg args: Any): String =
        RuntimeEnvironment.getApplication().getString(id, *args)

    // SuperinInlineError wraps every message in "Error: …" (superin_error_prefix), so the
    // node this sheet actually renders carries that prefix too.
    private fun errorText(@StringRes id: Int) = string(SdkR.string.superin_error_prefix, string(id))

    private fun newDraft(text: String = "") = ReminderDraft(
        text = text,
        kind = RepeatKind.DAY,
        date = LocalDate.of(2030, 1, 1),
        time = LocalTime.of(9, 0),
    )

    @Test
    fun `blank text disables Save`() {
        compose.setContent {
            SuperinTheme { ReminderEditor(initial = newDraft(), isNew = true, onDismiss = {}, onSave = {}) }
        }

        compose.onNodeWithText(string(R.string.reminders_save)).assertIsNotEnabled()
    }

    @Test
    fun `typing text enables Save`() {
        compose.setContent {
            SuperinTheme { ReminderEditor(initial = newDraft(), isNew = true, onDismiss = {}, onSave = {}) }
        }

        compose.onNodeWithText(string(R.string.reminders_field_text)).performTextInput("Take pills")

        compose.onNodeWithText(string(R.string.reminders_save)).assertIsEnabled()
    }

    @Test
    fun `switching to Weekly then deselecting the only day disables Save and shows the weekday error`() {
        // A fixed, safely-daytime "now" -- 14:15, nowhere near ReminderDraft.new's known
        // 23:xx rounding edge -- so the weekday it seeds (Thursday) is deterministic.
        val zone = ZoneId.of("Asia/Ho_Chi_Minh")
        val now = ZonedDateTime.of(2026, 9, 24, 14, 15, 0, 0, zone)
        val draft = ReminderDraft.new(now).copy(text = "Gym")
        compose.setContent {
            SuperinTheme { ReminderEditor(initial = draft, isNew = true, onDismiss = {}, onSave = {}) }
        }

        compose.onNodeWithText(string(R.string.reminders_repeat_week)).performClick()
        val locale = RuntimeEnvironment.getApplication().resources.configuration.locales[0]
        val thursday = DayOfWeek.THURSDAY.getDisplayName(TextStyle.SHORT, locale)
        compose.onNodeWithText(thursday).performClick()

        compose.onNodeWithText(string(R.string.reminders_save)).assertIsNotEnabled()
        compose.onNodeWithText(errorText(R.string.reminders_error_weekdays)).assertIsDisplayed()
    }

    @Test
    fun `a past one-shot date and time shows the past error`() {
        val draft = newDraft(text = "Old").copy(kind = RepeatKind.ONCE, date = LocalDate.of(2000, 1, 1))
        compose.setContent {
            SuperinTheme { ReminderEditor(initial = draft, isNew = true, onDismiss = {}, onSave = {}) }
        }

        compose.onNodeWithText(errorText(R.string.reminders_error_past)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.reminders_save)).assertIsNotEnabled()
    }

    @Test
    fun `a pristine blank form shows no error banner`() {
        compose.setContent {
            SuperinTheme { ReminderEditor(initial = newDraft(), isNew = true, onDismiss = {}, onSave = {}) }
        }

        // Save is still disabled (covered above); EMPTY_TEXT's own banner would otherwise
        // greet an untouched form with "Write 1-200 characters" before the user typed
        // anything at all.
        compose.onNodeWithText(errorText(R.string.reminders_error_text)).assertDoesNotExist()
    }

    @Test
    fun `the interval stepper's minus is disabled at the lower bound`() {
        val draft = newDraft(text = "Stretch").copy(interval = 1)
        compose.setContent {
            SuperinTheme { ReminderEditor(initial = draft, isNew = true, onDismiss = {}, onSave = {}) }
        }

        compose.onNodeWithContentDescription(string(R.string.reminders_decrease)).assertIsNotEnabled()
        compose.onNodeWithContentDescription(string(R.string.reminders_increase)).assertIsEnabled()
    }

    @Test
    fun `the interval stepper's plus is disabled at the upper bound`() {
        val draft = newDraft(text = "Stretch").copy(interval = 99)
        compose.setContent {
            SuperinTheme { ReminderEditor(initial = draft, isNew = true, onDismiss = {}, onSave = {}) }
        }

        compose.onNodeWithContentDescription(string(R.string.reminders_increase)).assertIsNotEnabled()
    }

    @Test
    fun `the month-day stepper's plus is disabled at 31`() {
        // interval = 5, away from its own 99 bound, so only the day-of-month stepper's
        // plus (index 1 -- it renders after the interval stepper, per Monthly's layout)
        // is expected disabled.
        val draft = newDraft(text = "Pay rent").copy(kind = RepeatKind.MONTH, interval = 5, monthDay = 31)
        compose.setContent {
            SuperinTheme { ReminderEditor(initial = draft, isNew = true, onDismiss = {}, onSave = {}) }
        }

        compose.onAllNodesWithContentDescription(string(R.string.reminders_increase))[0].assertIsEnabled()
        compose.onAllNodesWithContentDescription(string(R.string.reminders_increase))[1].assertIsNotEnabled()
    }

    private var dismissed = 0

    private fun showEditor() = compose.setContent {
        SuperinTheme { ReminderEditor(initial = newDraft(), isNew = true, onDismiss = { dismissed++ }, onSave = {}) }
    }

    private fun typeText() =
        compose.onNodeWithText(string(R.string.reminders_field_text)).performTextInput("Take pills")

    // The scrim tap's own path: M3 gives the drag handle a Dismiss action calling the same
    // animateToDismiss the scrim does, and a Robolectric tap cannot aim at the scrim behind
    // a full-height sheet. It asks confirmValueChange before hiding, as a swipe down does.
    private fun dismissLikeAScrimTap() {
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss))
            .performSemanticsAction(SemanticsActions.Dismiss)
        compose.waitForIdle()
    }

    // A predictive back gesture -- start, drag to the end, release -- on the sheet dialog's own
    // dispatcher, where both M3's callback and a BackHandler inside the sheet register.
    private fun backGesture() {
        compose.runOnIdle {
            val dispatcher = (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher
            dispatcher.dispatchOnBackStarted(BackEventCompat(0f, 0f, 0f, BackEventCompat.EDGE_LEFT))
            dispatcher.dispatchOnBackProgressed(BackEventCompat(0f, 0f, 1f, BackEventCompat.EDGE_LEFT))
            dispatcher.onBackPressed()
        }
        compose.waitForIdle()
    }

    private fun draftWidth() = compose.onNodeWithText("Take pills").fetchSemanticsNode().boundsInRoot.width

    @Test
    fun `a scrim tap on an edited draft asks before discarding it`() {
        showEditor()
        typeText()

        dismissLikeAScrimTap()

        compose.onNodeWithText(string(R.string.reminders_discard_title)).assertIsDisplayed()
        assertEquals(0, dismissed)
    }

    @Test
    fun `system back on an edited draft asks before discarding it`() {
        showEditor()
        typeText()

        backGesture()

        compose.onNodeWithText(string(R.string.reminders_discard_title)).assertIsDisplayed()
        assertEquals(0, dismissed)
        // The veto leaves the sheet where it was, not merely composed.
        compose.onNodeWithText("Take pills").assertIsDisplayed()
    }

    @Test
    fun `a back gesture on an edited draft leaves the sheet full size after Keep editing`() {
        // The on-device bug: M3's own predictive-back callback shrinks the sheet as the
        // gesture progresses and never restores it after a vetoed hide.
        showEditor()
        typeText()
        val fullWidth = draftWidth()

        backGesture()
        compose.onNodeWithText(string(R.string.reminders_keep_editing)).performClick()
        compose.waitForIdle()

        assertEquals(fullWidth, draftWidth(), 0.5f)
    }

    @Test
    fun `Discard dismisses the editor exactly once`() {
        showEditor()
        typeText()
        dismissLikeAScrimTap()

        compose.onNodeWithText(string(R.string.reminders_discard)).performClick()
        compose.waitForIdle()

        assertEquals(1, dismissed)
        compose.onNodeWithText(string(R.string.reminders_discard_title)).assertDoesNotExist()
    }

    @Test
    fun `Keep editing closes the dialog and leaves the sheet and its draft in place`() {
        showEditor()
        typeText()
        dismissLikeAScrimTap()

        compose.onNodeWithText(string(R.string.reminders_keep_editing)).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.reminders_discard_title)).assertDoesNotExist()
        // Displayed, not merely present: a sheet that hid anyway would still hold the node.
        compose.onNodeWithText("Take pills").assertIsDisplayed()
        assertEquals(0, dismissed)
    }

    @Test
    fun `an untouched draft dismisses at once, with no dialog`() {
        showEditor()

        dismissLikeAScrimTap()

        assertEquals(1, dismissed)
        compose.onNodeWithText(string(R.string.reminders_discard_title)).assertDoesNotExist()
    }

    @Test
    fun `a back gesture on an untouched draft still dismisses through the sheet itself`() {
        showEditor()

        backGesture()

        assertEquals(1, dismissed)
        compose.onNodeWithText(string(R.string.reminders_discard_title)).assertDoesNotExist()
    }

    @Test
    fun `the typed text and the chosen repeat kind survive a recreation`() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            SuperinTheme { ReminderEditor(initial = newDraft(), isNew = true, onDismiss = {}, onSave = {}) }
        }
        typeText()
        compose.onNodeWithText(string(R.string.reminders_repeat_week)).performClick()

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()

        compose.onNodeWithText("Take pills").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.reminders_repeat_week)).assertIsSelected()
    }
}
