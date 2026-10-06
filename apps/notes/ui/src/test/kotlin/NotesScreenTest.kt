package com.superin.apps.notes

import androidx.activity.ComponentDialog
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasProgressBarRangeInfo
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
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.LocalChromeInsets
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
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
import org.robolectric.shadows.ShadowDialog
import com.superin.platform.sdk.R as SdkR

private const val EMPTY_PAGE = "{\"items\":[],\"next_cursor\":null}"

private fun rows(count: Int) = (1..count).map {
    NoteRow(id = "id$it", title = "Note $it", body = "", tags = emptyList(), updatedAtMillis = 0L)
}

/**
 * The real screen from a state literal, in a box short enough that a thirty-note list does
 * not fit -- which is what makes "was it scrolled to" an assertion rather than a coincidence.
 * No ViewModel and no transport, because [NotesScreen] takes the deep link as plain data.
 */
@Composable
private fun NotesScreenUnderTest(
    notes: List<NoteRow>,
    highlighted: String?,
    // The comment keeps ktlint from collapsing three parameters onto one line.
    error: UserMessage? = null,
    reloadFailed: Boolean = false,
    onRefresh: () -> Unit = {},
    onErrorShown: () -> Unit = {},
    onSearch: (String) -> Unit = {},
    query: String = "",
    tag: String? = null,
    // 320 dp is too short to lay the empty state out at all; its test passes a roomy screen.
    height: Dp = 320.dp,
    // The shell's floating chrome the screen lays out under; none, unless a test is about it.
    chrome: WindowInsets = WindowInsets(0, 0, 0, 0),
) {
    CompositionLocalProvider(LocalChromeInsets provides chrome) {
        SuperinTheme {
            Box(Modifier.fillMaxWidth().height(height)) {
                NotesScreen(
                    state = ScreenState.Data(
                        NotesContent(notes, query = query, tag = tag),
                        error = error,
                        reloadFailed = reloadFailed,
                    ),
                    highlightedNoteId = highlighted,
                    onRefresh = onRefresh,
                    onSearch = onSearch,
                    onSelectTag = {},
                    onCreate = { _, _, _, _ -> },
                    onUpdate = { _, _, _, _, _ -> },
                    onDelete = { _, _ -> },
                    onLoadMore = {},
                    onErrorShown = onErrorShown,
                )
            }
        }
    }
}

/**
 * The one row of the platform's behaviour table that a plugin cannot get right by
 * accident: a first load still in flight must read as a spinner, never as an empty
 * list. A screen that starts from an empty payload and asks `if (items.isEmpty())`
 * tells a user with data that they have none for as long as the request takes, and
 * for good if it fails -- which is why the platform draws Loading and Error itself
 * and runs this screen's slot only for Data.
 *
 * Plugin discovery is deliberately not tested here: :app's AppEntryConformanceTest
 * covers every bundled plugin at once, and a per-plugin copy is the duplication it
 * replaced.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
// Plain Application: this test needs Resources and nothing the real app builds in
// onCreate(), so a failure there would otherwise surface as a broken screen test.
@Config(application = android.app.Application::class)
class NotesScreenTest {

    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val compose = createComposeRule(dispatcher)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    // Resolved rather than hard-coded: values-vi/ translates these, and the label a
    // hermetic test asserts on must not depend on the JVM's default locale.
    private fun string(@StringRes id: Int, vararg args: Any): String =
        RuntimeEnvironment.getApplication().getString(id, *args)

    private fun notFound() = UserMessage(R.string.notes_note_not_found)

    /** The shell's bottom chrome in these tests: a navigation bar plus the floating tab bar. */
    private val shellChrome = WindowInsets(bottom = 100.dp)

    @Test
    fun `the large title is the list's first item`() {
        compose.setContent { NotesScreenUnderTest(rows(3), highlighted = null) }

        compose.onNode(hasScrollToIndexAction()).onChildren().onFirst()
            .assert(hasText(string(R.string.notes_title)) and isHeading())
    }

    @Test
    fun `the search field keeps its name once it holds text, and every edit searches`() {
        // WCAG 3.3.2: the capsule's placeholder is gone once there is text, so the field's name
        // has to live in its semantics, where TalkBack still finds it with "milk" typed.
        val searched = mutableListOf<String>()
        compose.setContent {
            NotesScreenUnderTest(rows(3), highlighted = null, query = "milk", onSearch = {
                searched +=
                    it
            })
        }

        compose.onNodeWithContentDescription(string(R.string.notes_search_placeholder)).assertExists()
        compose.onNode(hasSetTextAction()).performTextReplacement("bread")

        assertEquals("bread", searched.last())
    }

    @Test
    fun `the last note scrolls clear of the tab bar and the accessory`() {
        compose.setContent { NotesScreenUnderTest(rows(30), highlighted = null, chrome = shellChrome) }
        compose.onNode(hasScrollToIndexAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        compose.waitForIdle()

        val accessory = compose.onNodeWithText(string(R.string.notes_action_new)).getUnclippedBoundsInRoot()
        // The row's clickable merges its texts, so this is the whole row, padding included.
        val last = compose.onNodeWithText("Note 30").getUnclippedBoundsInRoot()
        assertTrue(
            "last note ends at ${last.bottom}, accessory starts at ${accessory.top}",
            last.bottom <= accessory.top,
        )
    }

    @Test
    fun `the accessory sits on the shell's chrome once, with no imePadding under it`() {
        // Spec §2: the accessory's bottom is ime.union(chrome) -- with no keyboard, the chrome alone.
        // Measured against the list, not the root: the helper's box is shorter than the window,
        // and the list fills the scaffold, so its bottom is the screen's.
        compose.setContent { NotesScreenUnderTest(rows(3), highlighted = null, chrome = shellChrome) }

        val screen = compose.onNode(hasScrollToIndexAction()).getUnclippedBoundsInRoot()
        val accessory = compose.onNodeWithText(string(R.string.notes_action_new)).getUnclippedBoundsInRoot()
        assertEquals((screen.bottom - 100.dp - Spacing.sm).value, accessory.bottom.value, 1f)
    }

    @Test
    fun `a first load in flight is a spinner, not an empty list`() {
        val hang = CompletableDeferred<Unit>()
        val http = platformHttp(dispatcher) {
            // Never answers while the assertions below run.
            hang.await()
            respond(EMPTY_PAGE, HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = NotesViewModel(NotesApi(http))
        // The Route: this test is about the wiring from a real ViewModel to the screen,
        // which is exactly what the Route owns. NotesScreen itself needs no ViewModel,
        // and is covered from state literals by its previews.
        compose.setContent { SuperinTheme { NotesRoute(vm) } }

        // Asserts the spinner rendered, not merely that the empty line did not: a
        // blank screen would pass the second assertion on its own.
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertExists()
        compose.onNodeWithText(string(R.string.notes_empty)).assertDoesNotExist()
    }

    @Test
    fun `an empty notebook shows the title and the line that points at Superin`() {
        compose.setContent { NotesScreenUnderTest(emptyList(), highlighted = null) }

        compose.onNodeWithText(string(R.string.notes_empty)).assertExists()
        compose.onNodeWithText(string(R.string.notes_empty_body)).assertExists()
    }

    @Test
    // A tall screen: the empty state's own height makes a top-aligned title land mid-screen on a short one.
    @Config(application = android.app.Application::class, qualifiers = "w360dp-h800dp")
    fun `an empty state sits in the vertical middle of the screen`() {
        compose.setContent { NotesScreenUnderTest(emptyList(), highlighted = null, height = 800.dp) }
        // IllustratedState is Top-arranged: without the centring Column it sits at the top.
        val title = compose.onNodeWithText(string(R.string.notes_empty)).fetchSemanticsNode().boundsInRoot
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue("$title in $root", title.center.y in root.height / 3..root.height * 2 / 3)
    }

    @Test
    fun `a search that finds nothing says so and adds no body line`() {
        compose.setContent { NotesScreenUnderTest(emptyList(), highlighted = null, query = "zzz") }

        compose.onNodeWithText(string(R.string.notes_empty_search, "zzz")).assertExists()
        compose.onNodeWithText(string(R.string.notes_empty_body)).assertDoesNotExist()
    }

    @Test
    fun `a tag filter that finds nothing says so and adds no body line`() {
        compose.setContent { NotesScreenUnderTest(emptyList(), highlighted = null, tag = "work") }

        compose.onNodeWithText(string(R.string.notes_empty_tag, "work")).assertExists()
        compose.onNodeWithText(string(R.string.notes_empty_body)).assertDoesNotExist()
    }

    @Test
    fun `the note a chat card pointed at is scrolled into view`() {
        // Requirement 10 of the brief, and the half of the deep link a preview cannot show:
        // the tint is visible in NotesScreen's previews, the scroll is only observable
        // against a list taller than the viewport.
        compose.setContent { NotesScreenUnderTest(rows(30), highlighted = "id25") }

        // Both halves, because without the scroll the pair inverts exactly: the target on
        // screen, and the top of the list no longer composed.
        compose.onNodeWithText("Note 25").assertIsDisplayed()
        compose.onNodeWithText("Note 1").assertDoesNotExist()
    }

    @Test
    fun `writing a note does not pull the viewport back to the deep-linked one`() {
        // create() and update() both put a row at the head, so every index below it moves.
        // An effect keyed on the highlighted row's *position* re-fires on that and yanks the
        // list back to whatever the chat card pointed at -- away from the note just written,
        // and again on every write for the rest of the session.
        val notes = mutableStateOf(rows(30))
        compose.setContent { NotesScreenUnderTest(notes.value, highlighted = "id25") }
        compose.onNodeWithText("Note 25").assertIsDisplayed()

        // What the user does next: scrolls somewhere of their own choosing.
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        compose.onNodeWithText("Note 1").assertIsDisplayed()

        // What a create does to the payload.
        notes.value = listOf(NoteRow("new", "Just written", "", emptyList(), 0L)) + notes.value

        compose.onNodeWithText("Note 1").assertIsDisplayed()
        compose.onNodeWithText("Note 25").assertDoesNotExist()
    }

    @Test
    fun `the editor does not present a failure it did not cause`() {
        // The payload's `error` is whatever last failed -- a pull-to-refresh, from before
        // the sheet was even open. The sheet draws it because the scrim hides the screen's
        // own error row, so what it draws has to be this save's failure or nothing at all.
        val message = string(R.string.notes_note_not_found)
        compose.setContent { NotesScreenUnderTest(rows(3), highlighted = null, error = notFound()) }
        val errorIcon = string(SdkR.string.superin_cd_error)
        // The screen's own report is a snackbar: no inline icon.
        compose.onNodeWithText(message).assertIsDisplayed()

        compose.onNodeWithText(string(R.string.notes_action_new)).performClick()

        // The sheet is open -- its Save button says so -- and carries no message of its own.
        compose.onNodeWithText(string(R.string.notes_action_save)).assertExists()
        compose.onAllNodesWithContentDescription(errorIcon, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `a delete that fails says why, in the sheet the user is looking at`() {
        // An onDelete that never calls onSuccess is exactly a failed delete: the sheet stays
        // open, and its one error slot is the only report the user can reach -- the screen's
        // own error row is behind the scrim. Delete is also this plugin's only delete
        // affordance, so silence here is a button that does nothing, on every retry.
        val message = string(R.string.notes_note_not_found)
        compose.setContent { NotesScreenUnderTest(rows(3), highlighted = null, error = notFound()) }

        compose.onNodeWithText("Note 1").performClick()
        val errorIcon = string(SdkR.string.superin_cd_error)
        // Just the screen's snackbar so far: nothing has been attempted in this editor.
        compose.onAllNodesWithContentDescription(errorIcon, useUnmergedTree = true).assertCountEquals(0)

        // Scrolled to first: Delete sits at the far end of a sheet taller than the window,
        // and a click on a node outside the root's bounds lands nowhere -- silently, which
        // is how this test first "passed" the code it was written to catch.
        compose.onNodeWithText(string(R.string.notes_action_delete)).performScrollTo().performClick()

        // The sheet's inline copy, and the snackbar behind the scrim steps aside.
        compose.onAllNodesWithContentDescription(errorIcon, useUnmergedTree = true).assertCountEquals(1)
        compose.onAllNodesWithText(message).assertCountEquals(1)
    }

    @Test
    fun `a failed reload over standing content offers Retry in the snackbar, and Retry refreshes`() {
        var refreshed = 0
        compose.setContent {
            NotesScreenUnderTest(rows(3), highlighted = null, error = notFound(), reloadFailed = true, onRefresh = {
                refreshed++
            })
        }

        compose.onNodeWithText(string(SdkR.string.superin_action_retry)).performClick()
        compose.waitForIdle()

        assertEquals(1, refreshed)
    }

    @Test
    fun `closing the editor untouched leaves a failed refresh's Retry snackbar standing`() {
        var shown = 0
        compose.setContent {
            NotesScreenUnderTest(
                rows(3),
                highlighted = null,
                error = notFound(),
                reloadFailed = true,
                onErrorShown = { shown++ },
            )
        }
        compose.onNodeWithText("Note 1").performClick()

        pressBack()

        compose.onNodeWithText(string(R.string.notes_action_save)).assertDoesNotExist()
        assertEquals(0, shown)
        compose.onNodeWithText(string(SdkR.string.superin_action_retry)).assertIsDisplayed()
    }

    @Test
    fun `a failed action over standing content is a snackbar with no Retry`() {
        compose.setContent { NotesScreenUnderTest(rows(3), highlighted = null, error = notFound()) }

        compose.onNodeWithText(string(R.string.notes_note_not_found)).assertIsDisplayed()
        compose.onNodeWithText(string(SdkR.string.superin_action_retry)).assertDoesNotExist()
    }

    // System back, on the editor sheet's own dialog: where both M3's callback and the
    // SuperinEditorSheet's BackHandler register.
    private fun pressBack() {
        compose.runOnIdle {
            (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed()
        }
        compose.waitForIdle()
    }

    private fun discardPrompt() = compose.onNodeWithText(string(SdkR.string.superin_discard_title))

    @Test
    fun `a title typed into a new note makes back ask before discarding it`() {
        compose.setContent { NotesScreenUnderTest(rows(3), highlighted = null) }
        compose.onNodeWithText(string(R.string.notes_action_new)).performClick()

        compose.onNodeWithText(string(R.string.notes_field_title)).performTextInput("Groceries")
        pressBack()

        discardPrompt().assertIsDisplayed()
        compose.onNodeWithText(string(R.string.notes_action_save)).assertIsDisplayed()
    }

    @Test
    fun `backing out of an untouched existing note closes it with no prompt`() {
        compose.setContent { NotesScreenUnderTest(rows(3), highlighted = null) }
        compose.onNodeWithText("Note 1").performClick()
        compose.onNodeWithText(string(R.string.notes_action_save)).assertIsDisplayed()

        pressBack()

        discardPrompt().assertDoesNotExist()
        compose.onNodeWithText(string(R.string.notes_action_save)).assertDoesNotExist()
    }

    @Test
    fun `an edited body on an existing note makes back ask before discarding it`() {
        compose.setContent { NotesScreenUnderTest(rows(3), highlighted = null) }
        compose.onNodeWithText("Note 1").performClick()

        compose.onNodeWithText(string(R.string.notes_field_body)).performTextInput("Call the landlord")
        pressBack()

        discardPrompt().assertIsDisplayed()
        compose.onNodeWithText(string(R.string.notes_action_save)).assertIsDisplayed()
    }

    @Test
    fun `tapping a tag filters by it, tapping it again or All clears the filter, and the chips are radios`() {
        val picked = mutableListOf<String?>()
        var tag by mutableStateOf<String?>(null)
        compose.setContent {
            SuperinTheme {
                NotesScreen(
                    state = ScreenState.Data(NotesContent(rows(1), tag = tag, tags = listOf("work", "home"))),
                    highlightedNoteId = null,
                    onRefresh = {},
                    onSearch = {},
                    onSelectTag = {
                        picked += it
                        tag = it
                    },
                    onCreate = { _, _, _, _ -> },
                    onUpdate = { _, _, _, _, _ -> },
                    onDelete = { _, _ -> },
                    onLoadMore = {},
                    onErrorShown = {},
                )
            }
        }

        compose.onNodeWithText("work").assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .performClick()
        compose.onNodeWithText("work").assertIsSelected().performClick()
        compose.onNodeWithText("home").performClick()
        compose.onNodeWithText(string(R.string.notes_filter_all)).performClick()

        assertEquals(listOf("work", null, "home", null), picked)
    }
}
