package com.superin.apps.reminders

import androidx.activity.ComponentDialog
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale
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

    // SuperinInlineError draws the message bare, with the error icon as its cue.
    private fun errorText(@StringRes id: Int) = string(id)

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

    @Test
    fun `an edited draft makes the sheet ask before a back discards it`() {
        // SuperinEditorSheet's own tests cover every dismissal path; this pins only that a
        // keystroke here reaches its `dirty`.
        var dismissed = 0
        compose.setContent {
            SuperinTheme {
                ReminderEditor(initial = newDraft(), isNew = true, onDismiss = { dismissed++ }, onSave = {})
            }
        }
        typeText()

        compose.runOnIdle {
            (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed()
        }

        compose.onNodeWithText(string(SdkR.string.superin_discard_title)).assertIsDisplayed()
        assertEquals(0, dismissed)
    }

    private fun typeText() =
        compose.onNodeWithText(string(R.string.reminders_field_text)).performTextInput("Take pills")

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

    @Test
    fun `the repeat kinds are one capsule segmented control with the draft's kind selected`() {
        val draft = newDraft()
        compose.setContent {
            SuperinTheme { ReminderEditor(initial = draft, isNew = true, onDismiss = {}, onSave = {}) }
        }
        // A form choice, so radios rather than tabs (carry 4).
        val radio = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)

        val segments = compose.onAllNodes(radio).assertCountEquals(RepeatKind.entries.size)
        // The segments run in RepeatKind order, so the draft's own kind names the one selected.
        segments[draft.kind.ordinal].assertIsSelected()
    }

    @Test
    fun `a label that changes in place cross-fades, and only the new text is spoken mid-fade`() {
        compose.setContent {
            SuperinTheme { ReminderEditor(initial = newDraft(), isNew = true, onDismiss = {}, onSave = {}) }
        }
        compose.mainClock.autoAdvance = false

        // Daily to Weekly: the stepper's label swaps in place.
        compose.onNodeWithText(string(R.string.reminders_repeat_week)).performClick()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(MID_FADE_MS)
        compose.onNodeWithText(string(R.string.reminders_interval_weeks, 1)).assertExists()
        compose.onNodeWithText(string(R.string.reminders_interval_days, 1)).assertDoesNotExist()
        compose.mainClock.advanceTimeBy(SETTLED_MS)

        // Weekly to Once: the date row's label swaps from "Starts on" to "Date".
        compose.onNodeWithText(string(R.string.reminders_repeat_once)).performClick()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(MID_FADE_MS)
        compose.onNodeWithText(string(R.string.reminders_field_date)).assertExists()
        compose.onNodeWithText(string(R.string.reminders_field_start)).assertDoesNotExist()
    }

    @Test
    fun `a one-time draft has no Ends row, and a daily one shows it under Start reading Never`() {
        compose.setContent {
            SuperinTheme {
                ReminderEditor(initial = newDraft(text = "Stretch"), isNew = true, onDismiss = {}, onSave = {})
            }
        }

        compose.onNodeWithText(string(R.string.reminders_field_ends)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.reminders_ends_never)).assertIsDisplayed()
        // Under Start and above Time: Start and Ends read as one date range.
        val start = compose.onNodeWithText(string(R.string.reminders_field_start)).getBoundsInRoot()
        val ends = compose.onNodeWithText(string(R.string.reminders_field_ends)).getBoundsInRoot()
        val time = compose.onNodeWithText(string(R.string.reminders_field_time)).getBoundsInRoot()
        assertTrue("$start / $ends", ends.top >= start.bottom)
        assertTrue("$ends / $time", time.top >= ends.bottom)

        compose.onNodeWithText(string(R.string.reminders_repeat_once)).performClick()

        compose.onNodeWithText(string(R.string.reminders_field_ends)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.reminders_ends_never)).assertDoesNotExist()
    }

    @Test
    fun `a draft that opens as Once shows only its date and time rows`() {
        val draft = newDraft(text = "Pay rent").copy(kind = RepeatKind.ONCE)
        compose.setContent {
            SuperinTheme { ReminderEditor(initial = draft, isNew = true, onDismiss = {}, onSave = {}) }
        }

        compose.onNodeWithText(string(R.string.reminders_field_date)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.reminders_field_ends)).assertDoesNotExist()
    }

    @Test
    fun `tapping Ends then Never clears the end day`() {
        val end = LocalDate.of(2030, 2, 1)
        val draft = newDraft(text = "Stretch").copy(until = end)
        var saved: ReminderDraft? = null
        compose.setContent {
            SuperinTheme { ReminderEditor(initial = draft, isNew = false, onDismiss = {}, onSave = { saved = it }) }
        }
        val locale = RuntimeEnvironment.getApplication().resources.configuration.locales[0]
        val endText = end.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
        compose.onNodeWithText(endText).assertIsDisplayed()

        compose.onNodeWithText(string(R.string.reminders_field_ends)).performClick()
        // Never, Cancel, Save: one line, in that order, all inside the dialog.
        val clear = compose.onNodeWithText(string(R.string.reminders_ends_clear)).getBoundsInRoot()
        // onLast: the sheet underneath has its own Cancel and Save.
        val cancel = compose.onAllNodesWithText(string(R.string.reminders_cancel)).onLast().getBoundsInRoot()
        val confirm = compose.onAllNodesWithText(string(R.string.reminders_save)).onLast().getBoundsInRoot()
        assertTrue("$clear / $cancel", clear.left >= 0.dp && clear.right <= cancel.left && clear.top == cancel.top)
        assertTrue("$cancel / $confirm", cancel.right <= confirm.left && cancel.top == confirm.top)
        compose.onNodeWithText(string(R.string.reminders_ends_clear)).performClick()

        compose.onNodeWithText(endText).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.reminders_ends_never)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.reminders_save)).performClick()
        assertEquals(null, saved?.until)
        assertEquals("Stretch", saved?.text)
    }

    @Test
    fun `the end picker cannot pick a day before the start`() {
        val draft = newDraft(text = "Stretch").copy(date = LocalDate.of(2030, 1, 15))
        compose.setContent {
            SuperinTheme { ReminderEditor(initial = draft, isNew = true, onDismiss = {}, onSave = {}) }
        }

        compose.onNodeWithText(string(R.string.reminders_field_ends)).performClick()

        // The picker opens on the start's month; its day cells are buttons named by their full date.
        compose.onNode(hasClickAction() and hasText("January 14, 2030", substring = true)).assertIsNotEnabled()
        compose.onNode(hasClickAction() and hasText("January 15, 2030", substring = true))
            .assertIsEnabled()
            .assertIsSelected()
    }

    @Test
    fun `an end picked in the picker is saved and sent`() {
        var saved: ReminderDraft? = null
        compose.setContent {
            SuperinTheme {
                ReminderEditor(
                    initial = newDraft(text = "Stretch"),
                    isNew = true,
                    onDismiss = {},
                    onSave = { saved = it },
                )
            }
        }

        compose.onNodeWithText(string(R.string.reminders_field_ends)).performClick()
        compose.onNode(hasClickAction() and hasText("January 20, 2030", substring = true)).performClick()
        // The picker's Save, drawn above the sheet's own.
        compose.onAllNodesWithText(string(R.string.reminders_save)).onLast().performClick()
        compose.onNodeWithText(string(R.string.reminders_save)).performClick()

        assertEquals(LocalDate.of(2030, 1, 20), saved?.until)
        assertEquals("2030-01-20", saved?.toInput(ZoneId.of("Asia/Ho_Chi_Minh"))?.repeat?.until)
    }

    @Test
    fun `an end that is now before the start opens the picker on the start`() {
        val draft =
            newDraft(text = "Stretch").copy(date = LocalDate.of(2030, 1, 15), until = LocalDate.of(2030, 1, 10))
        compose.setContent {
            SuperinTheme { ReminderEditor(initial = draft, isNew = false, onDismiss = {}, onSave = {}) }
        }

        compose.onNodeWithText(string(R.string.reminders_field_ends)).performClick()

        compose.onNode(hasClickAction() and hasText("January 15, 2030", substring = true)).assertIsSelected()
        compose.onNode(hasClickAction() and hasText("January 10, 2030", substring = true)).assertIsNotEnabled()
    }

    @Test
    fun `a repeat that started in the past opens its end picker on today, with no past day to pick`() {
        val draft = newDraft(text = "Stretch").copy(date = LocalDate.of(2020, 3, 1))
        compose.setContent {
            SuperinTheme { ReminderEditor(initial = draft, isNew = false, onDismiss = {}, onSave = {}) }
        }
        val today = LocalDate.now(ZoneId.systemDefault())
        val dayText = DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.US)

        compose.onNodeWithText(string(R.string.reminders_field_ends)).performClick()

        compose.onNode(hasClickAction() and hasText(today.format(dayText), substring = true)).assertIsSelected()
        // The day before today, unless today is the 1st: the picker shows today's month only.
        if (today.dayOfMonth > 1) {
            compose.onNode(hasClickAction() and hasText(today.minusDays(1).format(dayText), substring = true))
                .assertIsNotEnabled()
        }
    }

    @Test
    fun `switching a repeat to Once and back brings its end back`() {
        val end = LocalDate.of(2030, 2, 1)
        compose.setContent {
            SuperinTheme {
                ReminderEditor(
                    initial = newDraft(text = "Stretch").copy(until = end),
                    isNew = false,
                    onDismiss = {},
                    onSave = {},
                )
            }
        }
        val locale = RuntimeEnvironment.getApplication().resources.configuration.locales[0]
        val endText = end.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))

        compose.onNodeWithText(string(R.string.reminders_repeat_once)).performClick()
        compose.onNodeWithText(endText).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.reminders_repeat_day)).performClick()

        compose.onNodeWithText(endText).assertIsDisplayed()
    }

    @Test
    fun `an end before the start shows the ends-before-start error and disables Save`() {
        val draft = newDraft(text = "Stretch").copy(until = LocalDate.of(2029, 12, 31))
        compose.setContent {
            SuperinTheme { ReminderEditor(initial = draft, isNew = false, onDismiss = {}, onSave = {}) }
        }

        compose.onNodeWithText(errorText(R.string.reminders_error_ends_before_start)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.reminders_save)).assertIsNotEnabled()
    }

    @Test
    fun `the end day survives a recreation`() {
        val end = LocalDate.of(2030, 2, 1)
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            SuperinTheme {
                ReminderEditor(initial = newDraft().copy(until = end), isNew = true, onDismiss = {}, onSave = {})
            }
        }

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()

        val locale = RuntimeEnvironment.getApplication().resources.configuration.locales[0]
        compose.onNodeWithText(end.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)))
            .assertIsDisplayed()
    }

    private companion object {
        const val MID_FADE_MS = 100L
        const val SETTLED_MS = 2_000L
    }
}
