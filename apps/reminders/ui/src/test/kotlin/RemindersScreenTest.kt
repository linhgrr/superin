package com.superin.apps.reminders

import androidx.activity.ComponentDialog
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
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
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.superin.apps.reminders.generated.ReminderIn
import com.superin.apps.reminders.generated.ReminderOut
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.Repeat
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
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import com.superin.platform.sdk.R as SdkR

private const val EMPTY_PAGE = "{\"items\":[],\"next_cursor\":null}"

private fun dailyReminder(id: String, text: String) = ReminderOut(
    id = id,
    text = text,
    at = null,
    repeat = Repeat(every = Repeat.Every.day, time = "07:00", start = "2026-09-01", tz = "Asia/Ho_Chi_Minh"),
    nextFireAt = "2026-09-25T00:00:00Z",
)

// A different next-fire instant from the daily reminder above, so the "Next: …" line this
// row must NOT draw is a distinct string from the one the daily row does -- an identical pair
// would let the daily row's line fail the absence check below.
private fun onceReminder(id: String, text: String) = ReminderOut(
    id = id,
    text = text,
    at = "2026-09-26T00:00:00Z",
    repeat = null,
    nextFireAt = "2026-09-26T00:00:00Z",
)

/**
 * The real screen from a state literal, matching NotesScreenUnderTest: no ViewModel and no
 * transport, since [RemindersScreen] is a pure function of the state handed to it.
 */
@Composable
private fun RemindersScreenUnderTest(
    items: List<ReminderOut>,
    error: UserMessage? = null,
    reloadFailed: Boolean = false,
    onRefresh: () -> Unit = {},
    onErrorShown: () -> Unit = {},
    editReminderId: String? = null,
    onCreate: (ReminderIn, () -> Unit) -> Unit = { _, _ -> },
    onUpdate: (String, ReminderIn, () -> Unit) -> Unit = { _, _, _ -> },
    onDelete: (String, () -> Unit) -> Unit = { _, _ -> },
    onRestore: (String, ReminderIn) -> Unit = { _, _ -> },
    today: LocalDate = LocalDate.now(),
    chrome: WindowInsets = WindowInsets(0, 0, 0, 0),
) {
    CompositionLocalProvider(LocalChromeInsets provides chrome) {
        SuperinTheme {
            RemindersScreen(
                state = ScreenState.Data(RemindersContent(items), error = error, reloadFailed = reloadFailed),
                onRefresh = onRefresh,
                onCreate = onCreate,
                onUpdate = onUpdate,
                onDelete = onDelete,
                onRestore = onRestore,
                onErrorShown = onErrorShown,
                today = today,
                editReminderId = editReminderId,
            )
        }
    }
}

/** A one-time reminder due at noon, device time, on [day]: noon so no zone moves it to another day. */
private fun dueOn(id: String, text: String, day: LocalDate): ReminderOut {
    val at = day.atTime(12, 0).atZone(ZoneId.systemDefault()).toOffsetDateTime().toString()
    return ReminderOut(id = id, text = text, at = at, repeat = null, nextFireAt = at)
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
class RemindersScreenTest {

    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val compose = createComposeRule(dispatcher)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    // Resolved rather than hard-coded: values-vi/ translates these, and the label a
    // hermetic test asserts on must not depend on the JVM's default locale.
    private fun string(@StringRes id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    private fun string(@StringRes id: Int, vararg args: Any): String =
        RuntimeEnvironment.getApplication().getString(id, *args)

    @Test
    fun `opening Reminders from a card's reminder opens its editor`() {
        compose.setContent { RemindersScreenUnderTest(listOf(dailyReminder("r1", "Stretch")), editReminderId = "r1") }

        compose.onNodeWithText(string(R.string.reminders_save)).assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("Stretch")).assertIsDisplayed()
    }

    @Test
    fun `a card's reminder that is not in the list opens no editor and the list still shows`() {
        compose.setContent { RemindersScreenUnderTest(listOf(dailyReminder("r1", "Stretch")), editReminderId = "gone") }

        compose.onNodeWithText("Stretch").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.reminders_save)).assertDoesNotExist()
    }

    @Test
    fun `a first load in flight is a spinner, not an empty list`() {
        val hang = CompletableDeferred<Unit>()
        val http = platformHttp(dispatcher) {
            // Never answers while the assertions below run.
            hang.await()
            respond(EMPTY_PAGE, HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = RemindersViewModel(RemindersApi(http))
        // The Route: this test is about the wiring from a real ViewModel to the screen,
        // which is exactly what the Route owns. RemindersScreen itself needs no ViewModel,
        // and is covered from state literals by its previews.
        compose.setContent { SuperinTheme { RemindersRoute(vm) } }

        // Asserts the spinner rendered, not merely that the empty line did not: a
        // blank screen would pass the second assertion on its own.
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertExists()
        compose.onNodeWithText(string(R.string.reminders_empty)).assertDoesNotExist()
        // Present from the start, enabled once a standing Data exists to create against.
        compose.onNodeWithText(string(R.string.reminders_add)).assertIsNotEnabled()
    }

    @Test
    // A tall screen: the empty state's own height makes a top-aligned title land mid-screen on a short one.
    @Config(application = android.app.Application::class, qualifiers = "w360dp-h800dp")
    fun `an empty state sits in the vertical middle of the screen`() {
        compose.setContent { RemindersScreenUnderTest(emptyList()) }
        // IllustratedState is Top-arranged: without the centring Column it sits at the top.
        val title = compose.onNodeWithText(string(R.string.reminders_empty)).fetchSemanticsNode().boundsInRoot
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue(title.center.y in root.height / 3..root.height * 2 / 3)
    }

    @Test
    fun `an empty list shows the empty-state message`() {
        compose.setContent { RemindersScreenUnderTest(emptyList()) }

        compose.onNodeWithText(string(R.string.reminders_empty)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.reminders_empty_body)).assertIsDisplayed()
    }

    @Test
    fun `each reminder shows its text and summary, and only a repeating one its next fire time`() {
        val daily = dailyReminder("id-1", "Stretch")
        val once = onceReminder("id-2", "Pay rent")
        compose.setContent { RemindersScreenUnderTest(listOf(daily, once)) }

        // Resolved through the same functions the screen calls, not re-derived here: this
        // test is about the wiring from ReminderOut to the row, not a second copy of
        // ReminderSummary's formatting rules.
        val resources = RuntimeEnvironment.getApplication().resources
        val zone = ZoneId.systemDefault()
        val locale = resources.configuration.locales[0]

        compose.onNodeWithText("Stretch").assertIsDisplayed()
        compose.onNodeWithText("Pay rent").assertIsDisplayed()
        compose.onNodeWithText(daily.summary(resources, zone, locale, LocalDate.now())).assertIsDisplayed()
        compose.onNodeWithText(once.summary(resources, zone, locale, LocalDate.now())).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.reminders_next, daily.nextFireText(zone, locale))).assertIsDisplayed()
        // The one-time summary already carries the instant; a "Next:" line would repeat it.
        compose.onNodeWithText(string(R.string.reminders_next, once.nextFireText(zone, locale))).assertDoesNotExist()
    }

    @Test
    fun `deleting a row calls onDelete with that reminder's id`() {
        var deletedId: String? = null
        compose.setContent {
            RemindersScreenUnderTest(
                listOf(dailyReminder("id-1", "Stretch"), onceReminder("id-2", "Pay rent")),
                onDelete = { id, _ -> deletedId = id },
            )
        }

        compose.onNodeWithContentDescription(string(R.string.reminders_cd_delete, "Stretch")).performClick()

        assertEquals("id-1", deletedId)
    }

    @Test
    fun `the accessory opens the editor for a new reminder`() {
        compose.setContent { RemindersScreenUnderTest(listOf(dailyReminder("id-1", "Stretch"))) }

        compose.onNodeWithText(string(R.string.reminders_field_text)).assertDoesNotExist()

        compose.onNodeWithText(string(R.string.reminders_add)).performClick()

        compose.onNodeWithText(string(R.string.reminders_field_text)).assertExists()
    }

    @Test
    fun `saving a new reminder from the editor calls onCreate with the typed text`() {
        var created: ReminderIn? = null
        compose.setContent {
            RemindersScreenUnderTest(
                listOf(dailyReminder("id-1", "Stretch")),
                onCreate = { input, onSuccess ->
                    created = input
                    onSuccess()
                },
            )
        }

        compose.onNodeWithText(string(R.string.reminders_add)).performClick()
        compose.onNodeWithText(string(R.string.reminders_field_text)).performTextInput("Take pills")
        compose.onNodeWithText(string(R.string.reminders_save)).performClick()

        assertEquals("Take pills", created?.text)
    }

    @Test
    fun `a failed mutation over standing content still shows the list`() {
        compose.setContent {
            RemindersScreenUnderTest(
                listOf(dailyReminder("id-1", "Stretch")),
                error = UserMessage(R.string.reminders_not_found),
            )
        }

        compose.onNodeWithText("Stretch").assertIsDisplayed()
        // A snackbar, bare: an action's outcome, so no Retry and no "Error:" lead-in.
        compose.onNodeWithText(string(R.string.reminders_not_found)).assertIsDisplayed()
        compose.onNodeWithText(string(SdkR.string.superin_action_retry)).assertDoesNotExist()
    }

    @Test
    fun `a failed reload over standing content offers Retry in the snackbar, and Retry refreshes`() {
        var refreshed = 0
        compose.setContent {
            RemindersScreenUnderTest(
                listOf(dailyReminder("id-1", "Stretch")),
                error = UserMessage(R.string.reminders_not_found),
                reloadFailed = true,
                onRefresh = { refreshed++ },
            )
        }

        compose.onNodeWithText(string(SdkR.string.superin_action_retry)).performClick()
        compose.waitForIdle()

        assertEquals(1, refreshed)
    }

    @Test
    fun `closing the editor untouched leaves a failed refresh's Retry snackbar standing`() {
        var shown = 0
        compose.setContent {
            RemindersScreenUnderTest(
                listOf(dailyReminder("id-1", "Stretch")),
                error = UserMessage(R.string.reminders_not_found),
                reloadFailed = true,
                onErrorShown = { shown++ },
            )
        }
        compose.onNodeWithText("Stretch").performClick()

        compose.runOnIdle {
            (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed()
        }
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.reminders_save)).assertDoesNotExist()
        assertEquals(0, shown)
        compose.onNodeWithText(string(SdkR.string.superin_action_retry)).assertIsDisplayed()
    }

    @Test
    fun `an error replaces a showing Undo instead of queueing behind it`() {
        val error = mutableStateOf<UserMessage?>(null)
        compose.setContent {
            RemindersScreenUnderTest(
                listOf(dailyReminder("id-1", "Stretch")),
                error = error.value,
                onDelete = { _, done -> done() },
            )
        }
        deleteButton(0).performClick()
        compose.onNodeWithText(string(R.string.reminders_undo)).assertIsDisplayed()

        error.value = UserMessage(R.string.reminders_not_found)
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.reminders_undo)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.reminders_not_found)).assertIsDisplayed()
    }

    @Test
    fun `tapping a row opens the editor, and Save calls onUpdate with that reminder's id`() {
        var updatedId: String? = null
        var updatedInput: ReminderIn? = null
        compose.setContent {
            RemindersScreenUnderTest(
                listOf(dailyReminder("id-1", "Stretch")),
                onUpdate = { id, input, onSuccess ->
                    updatedId = id
                    updatedInput = input
                    onSuccess()
                },
            )
        }

        // The whole card opens the editor, same as NoteCard/TodoTaskRow -- the row's own
        // title text is inside the clickable region, per RemindersItemRow.
        compose.onNodeWithText("Stretch").performClick()
        compose.onNodeWithText(string(R.string.reminders_save)).performClick()

        assertEquals("id-1", updatedId)
        assertEquals("Stretch", updatedInput?.text)
    }

    @Test
    fun `a save that never succeeds shows the standing error inside the editor, not before`() {
        val message = string(R.string.reminders_not_found)
        compose.setContent {
            RemindersScreenUnderTest(
                listOf(dailyReminder("id-1", "Stretch")),
                error = UserMessage(R.string.reminders_not_found),
                // Never calls onSuccess -- exactly what a failed update looks like from the
                // Screen's side, since RemindersViewModel.update only clears `target` there.
                onUpdate = { _, _, _ -> },
            )
        }
        val errorIcon = string(SdkR.string.superin_cd_error)
        // The snackbar, from a failure before the editor was even opened: no inline icon.
        compose.onNodeWithText(message).assertIsDisplayed()
        compose.onAllNodesWithContentDescription(errorIcon, useUnmergedTree = true).assertCountEquals(0)

        compose.onNodeWithText("Stretch").performClick()
        // Nothing attempted in this editor yet, so it carries no message of its own.
        compose.onAllNodesWithContentDescription(errorIcon, useUnmergedTree = true).assertCountEquals(0)

        compose.onNodeWithText(string(R.string.reminders_save)).performClick()

        // Now the editor's own inline copy, and the snackbar behind the scrim steps aside
        // so the failure is reported once, where the user is looking.
        compose.onAllNodesWithContentDescription(errorIcon, useUnmergedTree = true).assertCountEquals(1)
        compose.onAllNodesWithText(message).assertCountEquals(1)
    }

    // Each row's description names its reminder ("Delete Stretch"); the shared prefix finds them all, in row order.
    private fun deleteButton(row: Int) =
        compose.onAllNodes(hasContentDescription(string(R.string.reminders_cd_delete, ""), substring = true))[row]

    @Test
    fun `each delete names its own reminder`() {
        // Carry 7: TalkBack read "Delete reminder" on every row.
        compose.setContent {
            RemindersScreenUnderTest(listOf(dailyReminder("id-1", "Stretch"), onceReminder("id-2", "Pay rent")))
        }

        compose.onNodeWithContentDescription(string(R.string.reminders_cd_delete, "Stretch")).assertExists()
        compose.onNodeWithContentDescription(string(R.string.reminders_cd_delete, "Pay rent")).assertExists()
    }

    @Test
    fun `a delete that succeeds says so`() {
        var onSuccess: (() -> Unit)? = null
        compose.setContent {
            RemindersScreenUnderTest(
                listOf(dailyReminder("id-1", "Stretch")),
                onDelete = { _, done -> onSuccess = done },
            )
        }
        deleteButton(0).performClick()

        compose.runOnIdle { onSuccess!!() }

        compose.onNodeWithText(string(R.string.reminders_deleted)).assertIsDisplayed()
    }

    @Test
    fun `the deleted snackbar stays for the long timeout, then goes on its own`() {
        // Long, not M3's default: a snackbar with an action defaults to Indefinite, which would
        // leave "Reminder deleted" on screen for good. Short (4s) would be gone at 9s already.
        compose.setContent {
            RemindersScreenUnderTest(listOf(dailyReminder("id-1", "Stretch")), onDelete = { _, done -> done() })
        }
        deleteButton(0).performClick()

        compose.mainClock.advanceTimeBy(9_000)
        compose.onNodeWithText(string(R.string.reminders_deleted)).assertIsDisplayed()

        compose.mainClock.advanceTimeBy(2_000)
        compose.onNodeWithText(string(R.string.reminders_deleted)).assertDoesNotExist()
    }

    @Test
    fun `a delete that never succeeds shows no snackbar`() {
        // What a failed delete looks like from here: RemindersViewModel.delete never calls
        // onSuccess, and the snackbar is where the failure is reported.
        compose.setContent { RemindersScreenUnderTest(listOf(dailyReminder("id-1", "Stretch"))) }

        deleteButton(0).performClick()

        compose.onNodeWithText(string(R.string.reminders_deleted)).assertDoesNotExist()
    }

    @Test
    fun `Undo restores the deleted reminder as it was, under its own id`() {
        // A zone that is deliberately not the device's, so the input equals the item only if
        // Undo carries `repeat.tz` over rather than rewriting it.
        val tz = if (ZoneId.systemDefault().id == "America/New_York") "Asia/Tokyo" else "America/New_York"
        val stretch = dailyReminder("id-1", "Stretch").let { it.copy(repeat = it.repeat!!.copy(tz = tz)) }
        var restored: Pair<String, ReminderIn>? = null
        compose.setContent {
            RemindersScreenUnderTest(
                listOf(stretch),
                onRestore = { id, input -> restored = id to input },
                onDelete = { _, done -> done() },
            )
        }
        deleteButton(0).performClick()

        compose.onNodeWithText(string(R.string.reminders_undo)).performClick()

        assertEquals("id-1" to ReminderIn(stretch.text, stretch.at, stretch.repeat), restored)
    }

    @Test
    fun `a second delete replaces the first one's snackbar rather than queueing behind it`() {
        val restored = mutableListOf<String>()
        compose.setContent {
            RemindersScreenUnderTest(
                listOf(dailyReminder("id-1", "Stretch"), dailyReminder("id-2", "Read")),
                onRestore = { id, _ -> restored += id },
                onDelete = { _, done -> done() },
            )
        }
        deleteButton(0).performClick()
        deleteButton(1).performClick()

        // Queued, the Undo on screen would still be the first delete's, and bring back Stretch.
        compose.onNodeWithText(string(R.string.reminders_undo)).performClick()

        assertEquals(listOf("id-2"), restored)
    }

    @Test
    fun `the deleted snackbar sits above the accessory, not over it`() {
        compose.setContent {
            RemindersScreenUnderTest(listOf(dailyReminder("id-1", "Stretch")), onDelete = { _, done -> done() })
        }
        deleteButton(0).performClick()

        val accessoryTop = compose.onNodeWithText(string(R.string.reminders_add))
            .fetchSemanticsNode().boundsInRoot.top
        val undoBottom = compose.onNodeWithText(string(R.string.reminders_undo))
            .fetchSemanticsNode().boundsInRoot.bottom
        assertTrue("snackbar bottom $undoBottom is below the accessory's top $accessoryTop", undoBottom <= accessoryTop)
    }

    /** The shell's bottom chrome in these tests: a navigation bar plus the floating tab bar. */
    private val shellChrome = WindowInsets(bottom = 100.dp)

    private val thirty = List(30) { dailyReminder("id-$it", "Reminder $it") }

    @Test
    fun `the large title is the list's first item`() {
        compose.setContent { RemindersScreenUnderTest(listOf(dailyReminder("id-1", "Stretch"))) }

        compose.onNode(hasScrollToIndexAction()).onChildren().onFirst()
            .assert(hasText(string(R.string.reminders_title)) and isHeading())
    }

    @Test
    fun `the last reminder scrolls clear of the tab bar and the accessory`() {
        compose.setContent { RemindersScreenUnderTest(thirty, chrome = shellChrome) }
        compose.onNode(hasScrollToIndexAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        compose.waitForIdle()

        val accessory = compose.onNodeWithText(string(R.string.reminders_add)).getUnclippedBoundsInRoot()
        // The row is one clickable, so its text finds the whole row.
        val last = compose.onNodeWithText("Reminder 29").getUnclippedBoundsInRoot()
        assertTrue(
            "last row ends at ${last.bottom}, accessory starts at ${accessory.top}",
            last.bottom <= accessory.top,
        )
    }

    @Test
    fun `the accessory sits on the shell's chrome once, with no imePadding under it`() {
        // Spec §2: the accessory's bottom is ime.union(chrome) -- with no keyboard, the chrome alone.
        compose.setContent { RemindersScreenUnderTest(listOf(dailyReminder("id-1", "Stretch")), chrome = shellChrome) }

        val root = compose.onRoot().getUnclippedBoundsInRoot()
        val accessory = compose.onNodeWithText(string(R.string.reminders_add)).getUnclippedBoundsInRoot()
        assertEquals((root.bottom - 100.dp - Spacing.sm).value, accessory.bottom.value, 1f)
    }

    @Test
    // A tall screen: on the default one the third day's row is below the fold, so it is never composed.
    @Config(application = android.app.Application::class, qualifiers = "w360dp-h800dp")
    fun `reminders group under their next fire's day -- today, tomorrow, then a date`() {
        val today = LocalDate.of(2026, 9, 25)
        val later = LocalDate.of(2026, 10, 1)
        compose.setContent {
            RemindersScreenUnderTest(
                listOf(
                    dueOn("a", "Pills", today),
                    dueOn("b", "Call mum", today.plusDays(1)),
                    dueOn("c", "Pay rent", later),
                ),
                today = today,
            )
        }
        val locale = RuntimeEnvironment.getApplication().resources.configuration.locales[0]
        val laterLabel = later.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))

        val headers = listOf(string(R.string.reminders_today), string(R.string.reminders_tomorrow), laterLabel)
            .map { compose.onNode(hasText(it) and isHeading()).getUnclippedBoundsInRoot().top }
        val rows = listOf("Pills", "Call mum", "Pay rent")
            .map { compose.onNodeWithText(it).getUnclippedBoundsInRoot().top }
        // Each day's header, then its row, in the ViewModel's soonest-first order.
        assertTrue("headers $headers, rows $rows", headers[0] < rows[0] && rows[0] < headers[1])
        assertTrue("headers $headers, rows $rows", headers[1] < rows[1] && rows[1] < headers[2] && headers[2] < rows[2])
    }
}
