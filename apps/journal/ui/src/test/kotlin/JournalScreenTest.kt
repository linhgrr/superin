package com.superin.apps.journal

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.superin.apps.journal.generated.EntryIn
import com.superin.apps.journal.generated.EntryOut
import com.superin.apps.journal.generated.EntryUpdate
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.LocalChromeInsets
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import com.superin.platform.sdk.R as SdkR

private val TODAY = LocalDate.of(2026, 10, 5)
private val OCTOBER = YearMonth.of(2026, 10)
private val SEPTEMBER = YearMonth.of(2026, 9)

private fun entry(
    id: String,
    text: String,
    day: String = "2026-10-05",
    mood: EntryOut.Mood = EntryOut.Mood.good,
    createdAt: String = "${day}T09:40:00Z",
) = EntryOut(id = id, text = text, mood = mood, day = day, createdAt = createdAt, updatedAt = createdAt)

// One October in the server's order (newest day first). The screen runs in UTC here.
private val RUN = entry("j1", "Finished the project and went for a run", mood = EntryOut.Mood.great)
private val TIRED = entry(
    "j2",
    "Long day, very tired",
    day = "2026-10-04",
    mood = EntryOut.Mood.low,
    createdAt = "2026-10-04T22:10:00Z",
)

// Written on the 5th about the 2nd: its time is not a time on that day, so none is shown.
private val COFFEE = entry(
    "j3",
    "Coffee with Lan",
    day = "2026-10-02",
    mood = EntryOut.Mood.great,
    createdAt = "2026-10-05T08:00:00Z",
)
private val ENTRIES = listOf(RUN, TIRED, COFFEE)

// Thirty September entries, newest first, so "entry 30" (the 1st) starts far below the fold.
private val SEPTEMBER_ENTRIES = (1..30).map { n ->
    entry("s$n", "entry $n", day = LocalDate.of(2026, 9, 31 - n).toString(), mood = EntryOut.Mood.okay)
}

private fun content(month: YearMonth = OCTOBER, entries: List<EntryOut> = ENTRIES) =
    JournalContent(month, OCTOBER, entries)

private fun time(hour: Int, minute: Int): String =
    LocalTime.of(hour, minute).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(Locale.US))

private fun date(day: LocalDate): String =
    day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.US))

/** The real screen from a state literal, as ExpensesScreenUnderTest: no ViewModel, no transport. */
@Composable
private fun JournalScreenUnderTest(
    state: ScreenState<JournalContent>,
    chrome: WindowInsets = WindowInsets(0, 0, 0, 0),
    // The comment keeps ktlint from collapsing these parameters onto one line.
    focusEntryId: String? = null,
    focusMonth: YearMonth? = null,
    onFocusConsumed: () -> Unit = {},
    onRefresh: () -> Unit = {},
    onPreviousMonth: () -> Unit = {},
    onCreate: (EntryIn, () -> Unit) -> Unit = { _, _ -> },
    onUpdate: (String, EntryUpdate, () -> Unit) -> Unit = { _, _, _ -> },
    onDelete: (EntryOut, (EntryOut) -> Unit) -> Unit = { _, _ -> },
    onRestore: (EntryOut) -> Unit = {},
) {
    CompositionLocalProvider(LocalChromeInsets provides chrome) {
        SuperinTheme {
            JournalScreen(
                state = state,
                today = TODAY,
                zone = ZoneOffset.UTC,
                focusEntryId = focusEntryId,
                focusMonth = focusMonth,
                onFocusConsumed = onFocusConsumed,
                onRefresh = onRefresh,
                onPreviousMonth = onPreviousMonth,
                onNextMonth = {},
                onCreate = onCreate,
                onUpdate = onUpdate,
                onDelete = onDelete,
                onRestore = onRestore,
                onErrorShown = {},
            )
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
// Plain Application: resources only. en-rUS pins "October 2026", "Oct 2, 2026" and "9:40 AM"; the
// height lays out the trend card and October's three rows without scrolling.
@Config(application = android.app.Application::class, qualifiers = "en-rUS-h1000dp")
class JournalScreenTest {
    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val compose = createComposeRule(dispatcher)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun string(@StringRes id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    private fun top(text: String): Dp = compose.onAllNodesWithText(text).onFirst().getUnclippedBoundsInRoot().top

    private fun saveButton() = compose.onNodeWithText(string(R.string.journal_save)).performScrollTo()

    @Test
    fun `shows the month, the trend card, then the entries newest first under their mood headings`() {
        compose.setContent { JournalScreenUnderTest(ScreenState.Data(content())) }

        compose.onNodeWithText("October 2026").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.journal_mood_trend)).assertIsDisplayed()
        compose.onNodeWithText("Low day").assertIsDisplayed()
        assertTrue(top(string(R.string.journal_mood_trend)) < top(RUN.text))
        assertTrue(top(RUN.text) < top(TIRED.text))
        assertTrue(top(TIRED.text) < top(COFFEE.text))
    }

    @Test
    fun `the trend reads to TalkBack as the days logged and the most frequent mood`() {
        var state by mutableStateOf<ScreenState<JournalContent>>(ScreenState.Data(content()))
        compose.setContent { JournalScreenUnderTest(state) }

        // Three days with an entry; great twice, low once.
        compose.onNodeWithContentDescription("3 days logged · mostly great").assertIsDisplayed()

        state = ScreenState.Data(content(entries = listOf(TIRED)))
        compose.onNodeWithContentDescription("1 day logged · mostly low").assertIsDisplayed()
    }

    @Test
    fun `a row shows the time only when the entry was written on its own day`() {
        compose.setContent { JournalScreenUnderTest(ScreenState.Data(content())) }

        compose.onNodeWithText("Today · ${time(9, 40)}").assertIsDisplayed()
        compose.onNodeWithText("Yesterday · ${time(22, 10)}").assertIsDisplayed()
        // Exactly the date: no " · 8:00 AM" after it.
        compose.onNodeWithText(date(LocalDate.of(2026, 10, 2))).assertIsDisplayed()
    }

    @Test
    fun `an empty month shows the empty state, keeps the month, and still allows writing`() {
        compose.setContent { JournalScreenUnderTest(ScreenState.Data(content(entries = emptyList()))) }

        compose.onNodeWithText(string(R.string.journal_empty_title)).assertIsDisplayed()
        compose.onNodeWithText("October 2026").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.journal_mood_trend)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.journal_add)).performClick()
        compose.onNodeWithText(string(R.string.journal_editor_new)).assertIsDisplayed()
    }

    @Test
    fun `next month is disabled on the current month`() {
        var previous = 0
        compose.setContent {
            JournalScreenUnderTest(ScreenState.Data(content()), onPreviousMonth = { previous++ })
        }

        compose.onNodeWithContentDescription(string(SdkR.string.superin_month_next)).assertIsNotEnabled()
        compose.onNodeWithContentDescription(string(SdkR.string.superin_month_previous)).performClick()
        assertEquals(1, previous)
    }

    @Test
    fun `tapping an entry opens the editor filled with it, and Save sends every field`() {
        var updated: Pair<String, EntryUpdate>? = null
        compose.setContent {
            JournalScreenUnderTest(
                ScreenState.Data(content()),
                onUpdate = { id, body, onSuccess ->
                    updated = id to body
                    onSuccess()
                },
            )
        }

        compose.onNodeWithText(RUN.text).performClick()
        compose.onNodeWithText(string(R.string.journal_editor_edit)).assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText(RUN.text)).performTextReplacement("Ran 10k instead")
        compose.onNodeWithText("Good").performClick()
        saveButton().performClick()

        val body = EntryUpdate(text = "Ran 10k instead", mood = EntryUpdate.Mood.good, day = "2026-10-05")
        assertEquals("j1" to body, updated)
        // Closed by onSuccess.
        compose.onNodeWithText(string(R.string.journal_editor_edit)).assertDoesNotExist()
    }

    @Test
    fun `the add button opens a blank editor on today and Okay, whose Save waits for text`() {
        var created: EntryIn? = null
        compose.setContent {
            JournalScreenUnderTest(
                ScreenState.Data(content()),
                onCreate = { input, onSuccess ->
                    created = input
                    onSuccess()
                },
            )
        }

        compose.onNodeWithText(string(R.string.journal_add)).performClick()
        // The date row opens a picker, so it is a full touch target.
        compose.onNodeWithText(string(R.string.journal_field_date)).assertHeightIsAtLeast(48.dp)
        saveButton().assertIsNotEnabled()
        compose.onNodeWithText(string(R.string.journal_field_text)).performTextInput("Ran 5k 🏃")
        saveButton().assertIsEnabled().performClick()

        assertEquals(EntryIn(text = "Ran 5k 🏃", mood = EntryIn.Mood.okay, day = "2026-10-05"), created)
        compose.onNodeWithText(string(R.string.journal_editor_new)).assertDoesNotExist()
    }

    @Test
    fun `a save that fails keeps the sheet open and shows the error inside it`() {
        var state by mutableStateOf<ScreenState<JournalContent>>(ScreenState.Data(content()))
        compose.setContent {
            // Never calls onSuccess, which is what a failed update looks like from here.
            JournalScreenUnderTest(state, onUpdate = { _, _, _ -> })
        }
        val errorIcon = string(SdkR.string.superin_cd_error)

        compose.onNodeWithText(RUN.text).performClick()
        saveButton().performClick()
        // What the ViewModel's failing() emits: the month stands, carrying the message.
        state = ScreenState.Data(content(), error = UserMessage(R.string.journal_not_found))

        compose.onNodeWithText(string(R.string.journal_editor_edit)).assertIsDisplayed()
        compose.onAllNodesWithContentDescription(errorIcon, useUnmergedTree = true).assertCountEquals(1)
        // Once, inside the sheet: the snackbar behind the scrim steps aside.
        compose.onAllNodesWithText(string(R.string.journal_not_found)).assertCountEquals(1)
    }

    @Test
    fun `deleting from the editor offers Undo, which restores the row DELETE returned`() {
        var deleted: EntryOut? = null
        var restored: EntryOut? = null
        compose.setContent {
            JournalScreenUnderTest(
                ScreenState.Data(content()),
                onDelete = { entry, onSuccess ->
                    deleted = entry
                    onSuccess(entry.copy(text = "Edited since"))
                },
                onRestore = { restored = it },
            )
        }

        compose.onNodeWithText(TIRED.text).performClick()
        compose.onNodeWithText(string(R.string.journal_delete)).performScrollTo().performClick()

        assertEquals(TIRED, deleted)
        compose.onNodeWithText(string(R.string.journal_editor_edit)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.journal_deleted)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.journal_undo)).performClick()
        assertEquals(TIRED.copy(text = "Edited since"), restored)
    }

    @Test
    fun `a card's entry is scrolled to once its month is on screen, and the focus is spent then`() {
        // October is still showing: the card's jump to September has not landed yet.
        var state by mutableStateOf<ScreenState<JournalContent>>(ScreenState.Data(content()))
        var pending by mutableStateOf<String?>("s30")
        var consumed = 0
        compose.setContent {
            JournalScreenUnderTest(
                state,
                focusEntryId = pending,
                focusMonth = SEPTEMBER,
                onFocusConsumed = {
                    consumed++
                    pending = null
                },
            )
        }
        compose.waitForIdle()
        assertEquals(0, consumed)

        state = ScreenState.Data(content(month = SEPTEMBER, entries = SEPTEMBER_ENTRIES))
        compose.onNodeWithText("entry 30").assertIsDisplayed()
        assertEquals(1, consumed)
    }

    @Test
    fun `a focus whose entry is gone is spent once its month is loaded`() {
        var state by mutableStateOf<ScreenState<JournalContent>>(ScreenState.Loading)
        var pending by mutableStateOf<String?>("deleted-since")
        var consumed = 0
        compose.setContent {
            JournalScreenUnderTest(
                state,
                focusEntryId = pending,
                focusMonth = OCTOBER,
                onFocusConsumed = {
                    consumed++
                    pending = null
                },
            )
        }
        compose.waitForIdle()
        assertEquals(0, consumed)

        state = ScreenState.Data(content())
        compose.waitForIdle()
        assertEquals(1, consumed)
        // A reload delivers a fresh list; nothing is pending any more.
        state = ScreenState.Data(content(entries = ENTRIES.reversed()))
        compose.waitForIdle()
        assertEquals(1, consumed)
    }

    @Test
    fun `the first load failing shows the error with Retry and a disabled add button`() {
        var refreshed = 0
        compose.setContent {
            JournalScreenUnderTest(ScreenState.Error(UserMessage(R.string.journal_not_found)), onRefresh = {
                refreshed++
            })
        }

        compose.onNodeWithText(string(R.string.journal_not_found)).assertIsDisplayed()
        // Present from the first frame, as every plugin's accessory, but dead until a month is in.
        compose.onNodeWithText(string(R.string.journal_add)).assertIsNotEnabled()
        compose.onNodeWithText(string(SdkR.string.superin_action_retry)).performClick()
        assertEquals(1, refreshed)
    }

    /** The shell's bottom chrome in these tests: a navigation bar plus the floating tab bar. */
    private val shellChrome = WindowInsets(bottom = 100.dp)

    @Test
    fun `the large title is the list's first item`() {
        compose.setContent { JournalScreenUnderTest(ScreenState.Data(content())) }

        compose.onNode(hasScrollToIndexAction()).onChildren().onFirst()
            .assert(hasText(string(R.string.journal_title)) and isHeading())
    }

    @Test
    fun `the last entry scrolls clear of the tab bar and the accessory`() {
        compose.setContent {
            JournalScreenUnderTest(
                ScreenState.Data(content(month = SEPTEMBER, entries = SEPTEMBER_ENTRIES)),
                shellChrome,
            )
        }
        compose.onNode(hasScrollToIndexAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        compose.waitForIdle()

        val add = compose.onNodeWithText(string(R.string.journal_add)).getUnclippedBoundsInRoot()
        // Newest first, so the 1st of September's "entry 30" is the last row.
        val last = compose.onNodeWithText("entry 30").getUnclippedBoundsInRoot()
        assertTrue("last entry ends at ${last.bottom}, accessory starts at ${add.top}", last.bottom <= add.top)
    }

    @Test
    fun `the accessory sits on the shell's chrome once, with no imePadding under it`() {
        // Spec §2: the accessory's bottom is ime.union(chrome) -- with no keyboard, the chrome alone.
        compose.setContent { JournalScreenUnderTest(ScreenState.Data(content()), shellChrome) }

        val root = compose.onRoot().getUnclippedBoundsInRoot()
        val add = compose.onNodeWithText(string(R.string.journal_add)).getUnclippedBoundsInRoot()
        assertEquals((root.bottom - 100.dp - Spacing.sm).value, add.bottom.value, 1f)
    }

    @Test
    fun `a month step cross-fades the trend line yet TalkBack hears one summary mid-fade`() {
        var state by mutableStateOf<ScreenState<JournalContent>>(ScreenState.Data(content()))
        compose.setContent { JournalScreenUnderTest(state) }
        compose.mainClock.autoAdvance = false

        state = ScreenState.Data(content(month = SEPTEMBER, entries = SEPTEMBER_ENTRIES))
        repeat(3) { compose.mainClock.advanceTimeByFrame() }

        // The Row's cleared semantics sit outside the Crossfade: the outgoing line adds no second one.
        compose.onAllNodes(hasContentDescription("logged", substring = true)).assertCountEquals(1)
        compose.mainClock.autoAdvance = true
        compose.onNodeWithContentDescription("30 days logged · mostly okay").assertIsDisplayed()
    }
}
