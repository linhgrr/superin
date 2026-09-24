package com.superin.apps.reminders

import androidx.annotation.StringRes
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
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
}
