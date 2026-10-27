package com.superin.apps.habits

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.superin.apps.habits.generated.HabitStats
import com.superin.apps.habits.generated.HabitSummary
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.LocalChromeInsets
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.TimeZone

private val TODAY = LocalDate.of(2026, 10, 5)

/** The test's frame around the screen: the bounds the frame tests measure against. */
private const val FRAME = "frame"

/** The shell's bottom chrome in the frame tests: a navigation bar plus the floating tab bar. */
private val SHELL_CHROME = WindowInsets(bottom = 100.dp)

/** A HabitSummary literal; [week] and [weekPaused] are seven 0/1 digits, oldest first. */
private fun habit(
    id: String,
    name: String,
    streak: Int = 0,
    week: String = "0000000",
    paused: Boolean = false,
    resumeOn: String? = null,
    weekPaused: String = if (paused) "0000001" else "0000000",
) = HabitSummary(
    id = id,
    name = name,
    streak = streak,
    checkedToday = week.last() == '1',
    week = week.map { it == '1' },
    paused = paused,
    resumeOn = resumeOn,
    weekPaused = weekPaused.map { it == '1' },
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
        // The shell's chrome around the plugin: zero unless a test is about the frame.
        chrome: WindowInsets = WindowInsets(0, 0, 0, 0),
        onCreate: (String, () -> Unit) -> Unit = { name, done ->
            calls += "create $name"
            done()
        },
        onPause: (String, LocalDate?, () -> Unit) -> Boolean = { id, back, done ->
            calls += "pause $id $back"
            done()
            true
        },
        // Set through this instead, for a test of what survives a recreation.
        restoration: StateRestorationTester? = null,
    ) {
        shown = ScreenState.Data(HabitsContent(habits, TODAY, detail))
        val content: @Composable () -> Unit = {
            CompositionLocalProvider(LocalChromeInsets provides chrome) {
                SuperinTheme {
                    Box(Modifier.fillMaxWidth().height(height).testTag(FRAME)) {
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
                            onPause = onPause,
                            onResume = { calls += "resume $it" },
                            onErrorShown = {},
                        )
                    }
                }
            }
        }
        if (restoration != null) restoration.setContent(content) else compose.setContent(content)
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

        // The sheet scrolls: on Robolectric's 470 dp screen, Delete sits below the fold.
        compose.onNodeWithText(string(R.string.habits_delete)).performScrollTo().performClick()
        compose.onNodeWithText(string(R.string.habits_cancel)).performClick()
        assertEquals(emptyList<String>(), calls)

        compose.onNodeWithText(string(R.string.habits_delete)).performScrollTo().performClick()
        compose.onNodeWithText(string(R.string.habits_delete_confirm)).performClick()
        assertEquals(listOf("delete h1"), calls)
    }

    @Test
    fun `Rename closes the sheet and opens the editor on the habit's name`() {
        setScreen(listOf(habit("h1", "Read")), detail = HabitDetail("h1", stats))

        compose.onNodeWithText(string(R.string.habits_rename)).performScrollTo().performClick()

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
        compose.onNodeWithText(string(R.string.habits_add)).assertIsDisplayed().assertIsEnabled()
    }

    @Test
    fun `the add button opens a blank editor whose Save creates the trimmed name`() {
        setScreen(emptyList())
        compose.onNodeWithText(string(R.string.habits_add)).performClick()
        compose.onNodeWithText(string(R.string.habits_save)).assertIsNotEnabled()

        compose.onNodeWithText(string(R.string.habits_field_name)).performTextInput("  Read  ")
        compose.onNodeWithText(string(R.string.habits_save)).performClick()

        assertEquals(listOf("create Read"), calls)
        compose.onNodeWithText(string(R.string.habits_save)).assertDoesNotExist()
    }

    @Test
    fun `a habit a chat card points at is scrolled to and opened, once`() {
        setScreen((1..30).map { habit("h$it", "Habit $it") }, openHabitId = "h25", height = 320.dp)

        val name = compose.onNodeWithText("Habit 25", useUnmergedTree = true).assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        // The row's top edge, plus its 16 dp padding: the habit is the first row on screen.
        assertTrue("Habit 25 starts at ${name.top}", name.top < Spacing.xxl)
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
        compose.onNodeWithText(string(R.string.habits_add)).performClick()
        compose.onNodeWithText(string(R.string.habits_field_name)).performTextInput("Read")
        compose.onNodeWithText(string(R.string.habits_save)).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.habits_save)).assertIsDisplayed()
        // Inline in the sheet; the screen's snackbar is suppressed, so it is not drawn twice.
        compose.onAllNodesWithText(string(R.string.habits_limit_reached)).assertCountEquals(1)
    }

    @Test
    fun `the add button is there but disabled until the first load lands`() {
        // A create before the list loads would land nowhere: the ViewModel only updates a loaded list.
        setScreen(emptyList())
        shown = ScreenState.Loading

        compose.onNodeWithText(string(R.string.habits_add)).assertIsDisplayed().assertIsNotEnabled()
    }

    @Test
    fun `the large title is the list's first item`() {
        setScreen(listOf(habit("h1", "Read")))

        compose.onNode(hasScrollToIndexAction()).onChildren().onFirst()
            .assert(hasText(string(R.string.habits_title)) and isHeading())
    }

    @Test
    fun `the last habit scrolls clear of the tab bar and the accessory`() {
        setScreen((1..30).map { habit("h$it", "Habit $it") }, chrome = SHELL_CHROME)
        compose.onNode(hasScrollToIndexAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        compose.waitForIdle()

        val accessory = compose.onNodeWithText(string(R.string.habits_add)).getUnclippedBoundsInRoot()
        // Today's dot is the bottom of a habit's row, and the last one composed is Habit 30's.
        val last = compose.onAllNodesWithContentDescription(
            dateFormat.format(TODAY),
        ).onLast().getUnclippedBoundsInRoot()
        assertTrue(
            "last habit ends at ${last.bottom}, accessory starts at ${accessory.top}",
            last.bottom <= accessory.top,
        )
    }

    @Test
    fun `the accessory sits on the shell's chrome once, with no imePadding under it`() {
        // Spec section 2: the accessory's bottom is ime.union(chrome); with no keyboard, that is the chrome alone.
        setScreen(listOf(habit("h1", "Read")), chrome = SHELL_CHROME)

        val frame = compose.onNodeWithTag(FRAME).getUnclippedBoundsInRoot()
        val accessory = compose.onNodeWithText(string(R.string.habits_add)).getUnclippedBoundsInRoot()
        assertEquals((frame.bottom - 100.dp - Spacing.sm).value, accessory.bottom.value, 1f)
    }

    @Test
    fun `a check-in cross-fades the done-today line and speaks only the new count`() {
        setScreen(listOf(habit("h1", "Read"), habit("h2", "Run")))
        val before = plural(R.plurals.habits_done_today, 2, 0, 2)
        val after = plural(R.plurals.habits_done_today, 2, 1, 2)
        compose.onNodeWithText(before).assertExists()
        compose.mainClock.autoAdvance = false

        compose.runOnUiThread {
            shown =
                ScreenState.Data(HabitsContent(listOf(habit("h1", "Read", 1, "0000001"), habit("h2", "Run")), TODAY))
        }
        // One frame composes the new line; reading the tree lays it out, and the next frame starts its fade.
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText(before).assertExists()
        compose.mainClock.advanceTimeByFrame()
        // Mid-fade the old line is still drawn but no longer spoken: one count.
        compose.onNodeWithText(after).assertExists()
        compose.onNodeWithText(before).assertDoesNotExist()

        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithText(after).assertExists()
    }

    @Test
    fun `the stats cross-fade in over the spinner, and mid-fade only the stats are spoken`() {
        setScreen(listOf(habit("h1", "Read", streak = 3)), detail = HabitDetail("h1"))
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertExists()
        compose.mainClock.autoAdvance = false

        compose.runOnUiThread {
            shown =
                ScreenState.Data(
                    HabitsContent(listOf(habit("h1", "Read", streak = 3)), TODAY, HabitDetail("h1", stats)),
                )
        }
        compose.mainClock.advanceTimeByFrame()
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertExists()
        compose.mainClock.advanceTimeByFrame()
        // Mid-fade the spinner is still drawn but no longer spoken; the stats are.
        compose.onNode(hasText("9") and hasText(string(R.string.habits_stat_total))).assertExists()
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertDoesNotExist()

        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNode(hasText("9") and hasText(string(R.string.habits_stat_total))).assertIsDisplayed()
    }

    @Test
    fun `stats that fail mid-load take the spinner away, and it is not spoken while it leaves`() {
        setScreen(listOf(habit("h1", "Read", streak = 3)), detail = HabitDetail("h1"))
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertExists()
        compose.mainClock.autoAdvance = false

        compose.runOnUiThread {
            shown = ScreenState.Data(
                HabitsContent(
                    listOf(habit("h1", "Read", streak = 3)),
                    TODAY,
                    HabitDetail("h1", error = UserMessage(R.string.habits_not_found)),
                ),
            )
        }
        // Frame by frame until the sheet's own window shows the failure; the block's exit has only begun.
        compose.mainClock.advanceTimeUntil {
            compose.onAllNodesWithText(string(R.string.habits_not_found)).fetchSemanticsNodes().isNotEmpty()
        }
        // The block is still shrinking away on screen, but its spinner no longer announces a load.
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertDoesNotExist()

        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithText(string(R.string.habits_not_found)).assertIsDisplayed()
    }

    @Test
    fun `a dot keeps a 48 dp touch target at 360 dp`() {
        compose.setContent {
            SuperinTheme {
                // 360 dp less the group's margins and the row's padding: seven columns of about 42 dp. The
                // toggleable's own touch bounds already reach 48 dp, so no extra modifier is needed; this pins it.
                Box(Modifier.width(296.dp)) {
                    HabitBody("Read", streak = 1, week = List(7) { it == 6 }, anchor = TODAY, onToggle = { _, _ -> })
                }
            }
        }

        val touch = dot(TODAY).fetchSemanticsNode().touchBoundsInRoot
        val min = with(compose.density) { 48.dp.toPx() }
        assertTrue("touch width ${touch.width} px, needs $min", touch.width >= min - 1f)
        assertTrue("touch height ${touch.height} px, needs $min", touch.height >= min - 1f)
    }

    @Test
    fun `stats that failed to load leave the error alone in the sheet, with no spinner`() {
        setScreen(
            listOf(habit("h1", "Read")),
            detail = HabitDetail("h1", error = UserMessage(R.string.habits_not_found)),
        )

        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.habits_not_found)).assertIsDisplayed()
    }

    /** A paused, unchecked dot: its description adds "paused" to the date. */
    private fun pausedDot(day: LocalDate) =
        compose.onNodeWithContentDescription(resources.getString(R.string.habits_dot_paused, dateFormat.format(day)))

    @Test
    fun `a paused habit says when it is back, offers Resume, and its dots still toggle`() {
        setScreen(listOf(habit("h1", "Read", streak = 4, paused = true, resumeOn = "2026-11-03")))

        compose.onNodeWithText("Paused · back Tue, Nov 3", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(plural(R.plurals.habits_streak, 4, 4), useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.habits_resume)).performClick()
        pausedDot(TODAY).assertIsOff().performClick()

        assertEquals(listOf("resume h1", "toggle h1 2026-10-05 true"), calls)
    }

    @Test
    fun `an open-ended pause reads Paused alone, and an active habit offers no Resume`() {
        setScreen(listOf(habit("h1", "Read", paused = true), habit("h2", "Run")))

        compose.onNodeWithText(string(R.string.habits_paused), useUnmergedTree = true).assertIsDisplayed()
        compose.onAllNodesWithText(string(R.string.habits_resume)).assertCountEquals(1)
    }

    @Test
    fun `a checked-in paused day draws as checked, not as a dash`() {
        setScreen(listOf(habit("h1", "Read", week = "0000001", paused = true, weekPaused = "0000011")))

        dot(TODAY).assertIsOn()
        pausedDot(TODAY).assertDoesNotExist()
        pausedDot(TODAY.minusDays(1)).assertIsOff()
    }

    @Test
    fun `the done-today line leaves paused habits out, and hides once every habit is paused`() {
        setScreen(listOf(habit("h1", "Read", week = "0000001"), habit("h2", "Run", paused = true)))
        compose.onNodeWithText(plural(R.plurals.habits_done_today, 1, 1, 1)).assertIsDisplayed()

        compose.runOnUiThread {
            shown = ScreenState.Data(
                HabitsContent(listOf(habit("h1", "Read", paused = true), habit("h2", "Run", paused = true)), TODAY),
            )
        }
        compose.waitForIdle()

        compose.onNodeWithText(plural(R.plurals.habits_done_today, 1, 1, 1)).assertDoesNotExist()
        compose.onNodeWithText(plural(R.plurals.habits_done_today, 0, 0, 0)).assertDoesNotExist()
    }

    @Test
    fun `an active habit's sheet offers Pause above Rename, and Pause hands over to the pause choices`() {
        setScreen(listOf(habit("h1", "Read")), detail = HabitDetail("h1", stats))
        val pause = compose.onNodeWithText(string(R.string.habits_pause)).getUnclippedBoundsInRoot()
        val rename = compose.onNodeWithText(string(R.string.habits_rename)).getUnclippedBoundsInRoot()
        assertTrue("Pause ends at ${pause.bottom}, Rename starts at ${rename.top}", pause.bottom <= rename.top)
        compose.onNodeWithText(string(R.string.habits_resume)).assertDoesNotExist()

        compose.onNodeWithText(string(R.string.habits_pause)).performClick()

        assertEquals(listOf("close"), calls)
        compose.onNodeWithText(string(R.string.habits_pause_open)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.habits_pause_until_date)).assertIsDisplayed()
    }

    @Test
    fun `Until I resume pauses with no day back and closes the choices`() {
        setScreen(listOf(habit("h1", "Read")), detail = HabitDetail("h1", stats))
        compose.onNodeWithText(string(R.string.habits_pause)).performClick()

        compose.onNodeWithText(string(R.string.habits_pause_open)).performClick()
        compose.waitForIdle()

        assertEquals(listOf("close", "pause h1 null"), calls)
        compose.onNodeWithText(string(R.string.habits_pause_open)).assertDoesNotExist()
    }

    @Test
    fun `Until a date opens a picker for the day back`() {
        setScreen(listOf(habit("h1", "Read")), detail = HabitDetail("h1", stats))
        compose.onNodeWithText(string(R.string.habits_pause)).performClick()

        compose.onNodeWithText(string(R.string.habits_pause_until_date)).performClick()

        compose.onNodeWithText(string(R.string.habits_pause_back_on)).assertIsDisplayed()
        assertEquals(listOf("close"), calls)
    }

    @Test
    fun `only days after today can be picked as the day back`() {
        val selectable = afterToday(TODAY)
        fun millis(d: LocalDate) = d.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

        assertFalse(selectable.isSelectableDate(millis(TODAY)))
        assertFalse(selectable.isSelectableDate(millis(TODAY.minusDays(1))))
        assertTrue(selectable.isSelectableDate(millis(TODAY.plusDays(1))))
        assertTrue(selectable.isSelectableYear(TODAY.year + 1))
        assertFalse(selectable.isSelectableYear(TODAY.year - 1))
    }

    @Test
    fun `a refused pause keeps the choices open and shows its error once`() {
        val failure = UserMessage(R.string.habits_invalid_resume_on)
        setScreen(
            listOf(habit("h1", "Read")),
            detail = HabitDetail("h1", stats),
            onPause = { id, back, _ ->
                calls += "pause $id $back"
                shown = ScreenState.Data(HabitsContent(listOf(habit("h1", "Read")), TODAY), error = failure)
                true
            },
        )
        compose.onNodeWithText(string(R.string.habits_pause)).performClick()

        compose.onNodeWithText(string(R.string.habits_pause_open)).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.habits_pause_open)).assertIsDisplayed()
        compose.onAllNodesWithText(string(R.string.habits_invalid_resume_on)).assertCountEquals(1)
    }

    @Test
    fun `a paused habit's sheet says when it is back and offers Resume instead of Pause`() {
        setScreen(
            listOf(habit("h1", "Read", paused = true, resumeOn = "2026-11-03")),
            detail = HabitDetail("h1", stats),
        )

        compose.onNodeWithText(string(R.string.habits_pause)).assertDoesNotExist()
        // The row behind the sheet says it too: one on the row, one in the sheet.
        compose.onAllNodesWithText("Paused · back Tue, Nov 3", useUnmergedTree = true).assertCountEquals(2)
        compose.onAllNodesWithText(string(R.string.habits_resume)).assertCountEquals(2)
        // The sheet's: inside its plain scroll, not the list's lazy one.
        compose.onNode(
            hasText(string(R.string.habits_resume)) and
                hasAnyAncestor(hasScrollAction() and !hasScrollToIndexAction()),
        ).performScrollTo().performClick()

        assertEquals(listOf("resume h1"), calls)
    }

    @Test
    fun `the pause sheet names the habit, and a pause in flight disables both choices behind a progress`() {
        // A write that has not landed: the screen never hears back.
        setScreen(
            listOf(habit("h1", "Read")),
            detail = HabitDetail("h1", stats),
            onPause = { id, back, _ ->
                calls += "pause $id $back"
                true
            },
        )
        compose.onNodeWithText(string(R.string.habits_pause)).performClick()
        compose.onNodeWithText(resources.getString(R.string.habits_pause_title, "Read")).assertIsDisplayed()
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertDoesNotExist()

        compose.onNodeWithText(string(R.string.habits_pause_open)).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.habits_pause_open)).assertIsNotEnabled()
        compose.onNodeWithText(string(R.string.habits_pause_until_date)).assertIsNotEnabled()
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertExists()
        assertEquals(listOf("close", "pause h1 null"), calls)
    }

    @Test
    fun `a pause that did not start leaves the choices usable, and a second tap goes through`() {
        // The first try is dropped (another write on the habit is in flight); the second starts.
        var started = false
        setScreen(
            listOf(habit("h1", "Read")),
            detail = HabitDetail("h1", stats),
            onPause = { id, back, _ ->
                calls += "pause $id $back"
                started.also { started = true }
            },
        )
        compose.onNodeWithText(string(R.string.habits_pause)).performClick()

        compose.onNodeWithText(string(R.string.habits_pause_open)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(string(R.string.habits_pause_open)).assertIsEnabled()
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertDoesNotExist()

        compose.onNodeWithText(string(R.string.habits_pause_open)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(string(R.string.habits_pause_open)).assertIsNotEnabled()
        assertEquals(listOf("close", "pause h1 null", "pause h1 null"), calls)
    }

    @Test
    fun `the pause choices and the day-back picker survive a recreation`() {
        val restoration = StateRestorationTester(compose)
        setScreen(listOf(habit("h1", "Read")), detail = HabitDetail("h1", stats), restoration = restoration)
        compose.onNodeWithText(string(R.string.habits_pause)).performClick()
        compose.onNodeWithText(string(R.string.habits_pause_until_date)).performClick()

        restoration.emulateSavedInstanceStateRestore()

        compose.onNodeWithText(string(R.string.habits_pause_back_on)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.habits_cancel)).performClick()
        compose.onNodeWithText(string(R.string.habits_pause_back_on)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.habits_pause_open)).assertIsDisplayed().assertIsEnabled()
    }

    @Test
    fun `a picked day is the UTC midnight's own date, whatever the device's zone`() {
        val millis = LocalDate.of(2026, 11, 3).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val saved = TimeZone.getDefault()
        try {
            // West of UTC, the same instant is still Nov 2 locally: the pick must not slip a day.
            TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))
            assertEquals(LocalDate.of(2026, 11, 3), pickedDay(millis))
        } finally {
            TimeZone.setDefault(saved)
        }
    }

    @Test
    fun `the row's Resume is compact with a 48 dp touch target, and does nothing once the habit is back`() {
        var paused by mutableStateOf(true)
        compose.setContent {
            SuperinTheme {
                Box(Modifier.width(296.dp)) {
                    HabitBody(
                        "Read",
                        streak = 1,
                        week = List(7) { false },
                        anchor = TODAY,
                        pausedLabel = if (paused) string(R.string.habits_paused) else null,
                        onResume = { calls += "resume" },
                        onToggle = { _, _ -> },
                    )
                }
            }
        }
        val resume = compose.onNodeWithText(string(R.string.habits_resume)).fetchSemanticsNode()
        val touch = resume.touchBoundsInRoot
        val min = with(compose.density) { 48.dp.toPx() }
        assertTrue("touch height ${touch.height} px, needs $min", touch.height >= min - 1f)
        assertTrue("touch width ${touch.width} px, needs $min", touch.width >= min - 1f)
        assertTrue("drawn ${resume.boundsInRoot.height} px tall", resume.boundsInRoot.height < min)
        val center = resume.boundsInRoot.center
        compose.mainClock.autoAdvance = false

        compose.runOnUiThread { paused = false }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        // Mid-fade the old button is still there under the finger.
        compose.onRoot().performTouchInput { click(center) }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()

        assertEquals(emptyList<String>(), calls)
        compose.onNodeWithText(string(R.string.habits_resume)).assertDoesNotExist()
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
