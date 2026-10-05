package com.superin.apps.habits

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.superin.apps.habits.generated.HabitStats
import com.superin.apps.habits.generated.HabitSummary
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val TODAY = LocalDate.of(2026, 10, 5)

/** A HabitSummary literal; [week] is seven 0/1 digits, oldest first. */
private fun habit(id: String, name: String, streak: Int = 0, week: String = "0000000") = HabitSummary(
    id = id,
    name = name,
    streak = streak,
    checkedToday = week.last() == '1',
    week = week.map { it == '1' },
)

/**
 * The real screen from a state literal, recording what it calls back with. No ViewModel and no
 * transport: [HabitsScreen] takes the deep link and every action as plain data.
 */
@RunWith(RobolectricTestRunner::class)
// Plain Application: this test needs Resources and nothing the real app builds in onCreate().
@Config(application = android.app.Application::class)
class HabitsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()

    private val resources get() = RuntimeEnvironment.getApplication().resources

    private fun string(id: Int) = resources.getString(id)

    private fun plural(id: Int, count: Int, vararg args: Any) = resources.getQuantityString(id, count, *args)

    private val dateFormat
        get() = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(resources.configuration.locales[0])

    /** A dot, by the date its description reads in the test's locale. */
    private fun dot(day: LocalDate) = compose.onNodeWithContentDescription(dateFormat.format(day))

    private var shown: ScreenState<HabitsContent> by mutableStateOf(ScreenState.Loading)

    private fun setScreen(
        habits: List<HabitSummary>,
        openHabitId: String? = null,
        height: Dp = 640.dp,
        // The open sheet, as the ViewModel would hold it.
        detail: HabitDetail? = null,
        onCreate: (String, () -> Unit) -> Unit = { name, done ->
            calls += "create $name"
            done()
        },
    ) {
        shown = ScreenState.Data(HabitsContent(habits, TODAY, detail))
        compose.setContent {
            SuperinTheme {
                Box(Modifier.fillMaxWidth().height(height)) {
                    HabitsScreen(
                        state = shown,
                        openHabitId = openHabitId,
                        onOpenConsumed = { calls += "consumed" },
                        onRefresh = {},
                        onToggle = { id, day, on -> calls += "toggle $id $day $on" },
                        onOpenHabit = { calls += "open $it" },
                        onCloseHabit = { calls += "close" },
                        onCreate = onCreate,
                        onRename = { id, name, done ->
                            calls += "rename $id $name"
                            done()
                        },
                        onDelete = { calls += "delete $it" },
                        onErrorShown = {},
                    )
                }
            }
        }
    }

    private val stats = HabitStats(streak = 3, bestStreak = 5, total = 9, days = listOf("2026-10-04", "2026-10-05"))

    @Test
    fun `an open habit's sheet shows its streak, best and total, and counts the grid's check-ins`() {
        setScreen(listOf(habit("h1", "Read", streak = 3, week = "0000011")), detail = HabitDetail("h1", stats))

        compose.onNode(hasText("3") and hasText(string(R.string.habits_stat_streak))).assertIsDisplayed()
        compose.onNode(hasText("5") and hasText(string(R.string.habits_stat_best))).assertIsDisplayed()
        compose.onNode(hasText("9") and hasText(string(R.string.habits_stat_total))).assertIsDisplayed()
        compose.onNodeWithContentDescription(plural(R.plurals.habits_grid_description, 2, 2)).assertIsDisplayed()
    }

    @Test
    fun `Delete asks first, and only the confirmation deletes`() {
        setScreen(listOf(habit("h1", "Read")), detail = HabitDetail("h1", stats))

        compose.onNodeWithText(string(R.string.habits_delete)).performClick()
        compose.onNodeWithText(string(R.string.habits_cancel)).performClick()
        assertEquals(emptyList<String>(), calls)

        compose.onNodeWithText(string(R.string.habits_delete)).performClick()
        compose.onNodeWithText(string(R.string.habits_delete_confirm)).performClick()
        assertEquals(listOf("delete h1"), calls)
    }

    @Test
    fun `Rename closes the sheet and opens the editor on the habit's name`() {
        setScreen(listOf(habit("h1", "Read")), detail = HabitDetail("h1", stats))

        compose.onNodeWithText(string(R.string.habits_rename)).performClick()

        assertEquals(listOf("close"), calls)
        compose.onNodeWithText(string(R.string.habits_editor_rename)).assertIsDisplayed()
    }

    @Test
    fun `stats that could not load say why inside the sheet`() {
        setScreen(
            listOf(habit("h1", "Read")),
            detail = HabitDetail("h1", error = UserMessage(R.string.habits_not_found)),
        )

        compose.onNodeWithText(string(R.string.habits_not_found)).assertIsDisplayed()
    }

    @Test
    fun `the header counts today's check-ins and each habit shows its name and streak`() {
        setScreen(listOf(habit("h1", "Read", streak = 3, week = "0000111"), habit("h2", "Run")))

        compose.onNodeWithText(plural(R.plurals.habits_done_today, 2, 1, 2)).assertIsDisplayed()
        compose.onNodeWithText("Read", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(plural(R.plurals.habits_streak, 3, 3), useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `each dot toggles its own day`() {
        setScreen(listOf(habit("h1", "Read", streak = 1, week = "0000001")))

        dot(TODAY).assertIsOn()
        dot(TODAY.minusDays(1)).assertIsOff().performClick()
        dot(TODAY).performClick()

        assertEquals(listOf("toggle h1 2026-10-04 true", "toggle h1 2026-10-05 false"), calls)
    }

    @Test
    fun `tapping a habit opens it`() {
        setScreen(listOf(habit("h1", "Read")))

        compose.onNodeWithText("Read", useUnmergedTree = true).performClick()

        assertEquals(listOf("open h1"), calls)
    }

    @Test
    fun `no habits shows the empty state and the add button`() {
        setScreen(emptyList())

        compose.onNodeWithText(string(R.string.habits_empty_title)).assertIsDisplayed()
        compose.onNodeWithContentDescription(string(R.string.habits_add)).assertIsDisplayed()
    }

    @Test
    fun `the add button opens a blank editor whose Save creates the trimmed name`() {
        setScreen(emptyList())
        compose.onNodeWithContentDescription(string(R.string.habits_add)).performClick()
        compose.onNodeWithText(string(R.string.habits_save)).assertIsNotEnabled()

        compose.onNodeWithText(string(R.string.habits_field_name)).performTextInput("  Read  ")
        compose.onNodeWithText(string(R.string.habits_save)).performClick()

        assertEquals(listOf("create Read"), calls)
        compose.onNodeWithText(string(R.string.habits_save)).assertDoesNotExist()
    }

    @Test
    fun `a habit a chat card points at is scrolled to and opened, once`() {
        setScreen((1..30).map { habit("h$it", "Habit $it") }, openHabitId = "h25", height = 320.dp)

        compose.onNodeWithText("Habit 25", useUnmergedTree = true).assertIsDisplayed()
        assertEquals(listOf("open h25", "consumed"), calls)
    }

    @Test
    fun `a card's habit that is not listed is dropped once the list is loaded`() {
        setScreen(listOf(habit("h1", "Read")), openHabitId = "gone")

        compose.waitForIdle()

        assertEquals(listOf("consumed"), calls)
    }

    @Test
    fun `a failed save keeps the editor open and shows its error once`() {
        val failure = UserMessage(R.string.habits_limit_reached)
        setScreen(
            emptyList(),
            onCreate = { name, _ ->
                calls += "create $name"
                shown = ScreenState.Data(HabitsContent(emptyList(), TODAY), error = failure)
            },
        )
        compose.onNodeWithContentDescription(string(R.string.habits_add)).performClick()
        compose.onNodeWithText(string(R.string.habits_field_name)).performTextInput("Read")
        compose.onNodeWithText(string(R.string.habits_save)).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.habits_save)).assertIsDisplayed()
        // Inline in the sheet; the screen's snackbar is suppressed, so it is not drawn twice.
        compose.onAllNodesWithText(string(R.string.habits_limit_reached)).assertCountEquals(1)
    }

    @Test
    fun `a read-only body has inert dots that still state their day`() {
        compose.setContent {
            SuperinTheme {
                HabitBody("Read", streak = 1, week = List(7) { it == 6 }, anchor = TODAY, onToggle = null)
            }
        }

        dot(TODAY).assertHasNoClickAction().assertIsOn()
        dot(TODAY.minusDays(1)).assertHasNoClickAction().assertIsOff()
    }
}
