package com.superin.apps.todo

import android.text.format.DateUtils
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.superin.platform.sdk.ui.theme.SuperinTheme
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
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
import java.time.Instant
import com.superin.platform.sdk.R as SdkR

private const val TASKS_PATH = "/v1/apps/todo/tasks"

private fun loadedListBody(title: String) =
    """{"items":[{"id":"1","title":"$title","done":false,"due_at":null,"created_at":"now"}],"next_cursor":null}"""

/**
 * The first Compose screen tests this plugin has ever had, one per row of the migration's
 * behaviour table. Row 1 -- a first load in flight reads as a spinner, not an empty list --
 * is the defect this whole sub-project exists for: `_tasks` started empty and the screen
 * read `if (tasks.isEmpty())`, so a user with tasks was told they had none for as long as
 * the request took, and permanently if it failed. Rows 3-5 are no-regression requirements:
 * `launchGuarded` already kept standing content on a failed mutation or refresh, and a
 * migration copying the wrong prior art would have taken that away.
 *
 * Driven through the real [TodoApi] over a Ktor MockEngine (`TestPlatformHttp.kt`), not a
 * hand-rolled fake -- the same choice `StoreScreenTest.installNeverAnswers` makes for the
 * same reason: a fake at the API layer buys nothing a transport-layer hang/fail doesn't
 * already give a screen test, and it would cost every future plugin (Task 10's generator
 * stamps this module's shape) its wire-format coverage.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class TodoScreenTest {

    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val compose = createComposeRule(dispatcher)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    // Resolved rather than hard-coded: res/values-vi translates these, and the label a
    // hermetic test asserts on must not depend on the JVM's default locale.
    private fun string(@StringRes id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    private fun render(vm: TodoViewModel) {
        compose.setContent { SuperinTheme { TodoRoute(vm) } }
    }

    @Test
    fun `a first load in flight is a spinner, not an empty list`() {
        // The defect this whole sub-project exists for: _tasks started empty and the
        // screen read `if (tasks.isEmpty())`, so a user with tasks was told they had
        // none for as long as the request took -- and for good, if it failed.
        val hang = CompletableDeferred<Unit>()
        val http = platformHttp(dispatcher) {
            hang.await()
            respond(loadedListBody("unreachable"), HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = TodoViewModel(TodoApi(http))
        render(vm)

        // Proves the spinner rendered, not just that the empty claim didn't -- a blank
        // screen would pass the assertDoesNotExist below too.
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertExists()
        compose.onNodeWithText(string(R.string.todo_empty)).assertDoesNotExist()
    }

    @Test
    fun `the add button is disabled while the first load is in flight, enabled once it lands`() {
        // The regression this covers: add() no longer reloads (see TodoViewModel), so a tap
        // that lands before the first refresh() does would create a task the screen never
        // shows -- update() is a no-op against Loading, by design. TodoComposer's button must
        // stay unreachable until then rather than the ViewModel papering over it.
        val hang = CompletableDeferred<Unit>()
        val http = platformHttp(dispatcher) {
            hang.await()
            respond(loadedListBody("unreachable"), HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = TodoViewModel(TodoApi(http))
        render(vm)
        // Blank input alone would already disable the button -- type something first so the
        // assertion below isolates the loading gate, not the isNotBlank() one.
        compose.onNodeWithText(string(R.string.todo_input_placeholder)).performTextInput("Mua sua")

        compose.onNodeWithContentDescription(string(R.string.todo_cd_add)).assertIsNotEnabled()

        hang.complete(Unit)
        compose.waitForIdle()

        compose.onNodeWithContentDescription(string(R.string.todo_cd_add)).assertIsEnabled()
    }

    @Test
    fun `a failed first load offers a way out`() {
        val http = platformHttp(dispatcher) { respond("", HttpStatusCode.InternalServerError) }
        val vm = TodoViewModel(TodoApi(http))
        render(vm)
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.todo_empty)).assertDoesNotExist()
        compose.onNodeWithText(string(SdkR.string.superin_action_retry)).assertIsDisplayed()
    }

    @Test
    fun `a failed refresh over content keeps the content`() {
        // No-regression: launchGuarded already behaved this way, and LaunchedEffect(Unit)
        // makes it reachable on every entry -- a rotation while offline is this case.
        var call = 0
        val http = platformHttp(dispatcher) {
            call++
            if (call == 1) {
                respond(loadedListBody("Mua sữa"), HttpStatusCode.OK, JSON_HEADERS)
            } else {
                respond("", HttpStatusCode.InternalServerError)
            }
        }
        val vm = TodoViewModel(TodoApi(http))
        render(vm)
        compose.waitForIdle()

        vm.refresh()
        compose.waitForIdle()

        compose.onNodeWithText("Mua sữa").assertIsDisplayed()
        // A failed reload over standing content is a snackbar with Retry (spec 9), not an
        // inline row: the Retry is the single-pointer equivalent of the pull gesture.
        compose.onNodeWithText(string(SdkR.string.superin_action_retry)).assertIsDisplayed()
    }

    @Test
    fun `tapping retry after a failed refresh asks the server again`() {
        // The half of the affordance the test above cannot see. Rendering the button proves
        // the Screen passed a retry lambda down; only clicking it proves the lambda the
        // Route passed in reaches the ViewModel. Two links, two tests -- same split, and
        // the same measurement, as StoreScreenTest and AppsScreenTest.
        var call = 0
        val http = platformHttp(dispatcher) {
            call++
            // Only the second load fails, so the retry's own request has something to
            // succeed with and the count can tell a third request from a second. Call one
            // is TodoRoute's own refreshIfUnloaded, which is what puts content on screen
            // for the failure to stand over.
            if (call == 2) {
                respond("", HttpStatusCode.InternalServerError)
            } else {
                respond(loadedListBody("Mua sữa"), HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = TodoViewModel(TodoApi(http))
        render(vm)
        compose.waitForIdle()

        vm.refresh()
        compose.waitForIdle()

        compose.onNodeWithText(string(SdkR.string.superin_action_retry)).performClick()
        compose.waitForIdle()

        assertEquals(3, call)
    }

    @Test
    fun `a failed add keeps the content`() {
        // No-regression, same shape as the failed refresh above: a failed mutation must
        // surface as Data.error over the standing list, never blank it.
        val http = platformHttp(dispatcher) { request ->
            when {
                request.method == HttpMethod.Get && request.url.encodedPath == TASKS_PATH ->
                    respond(loadedListBody("Mua sữa"), HttpStatusCode.OK, JSON_HEADERS)
                request.method == HttpMethod.Post && request.url.encodedPath == TASKS_PATH ->
                    respond("", HttpStatusCode.InternalServerError)
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = TodoViewModel(TodoApi(http))
        render(vm)
        compose.waitForIdle()

        vm.add("Thêm sữa")
        compose.waitForIdle()

        compose.onNodeWithText("Mua sữa").assertIsDisplayed()
        // An action's outcome is a snackbar too, but its own control is still on screen: no Retry.
        compose.onNodeWithText(
            RuntimeEnvironment.getApplication().getString(SdkR.string.superin_error_server, 500),
        ).assertIsDisplayed()
        compose.onNodeWithText(string(SdkR.string.superin_action_retry)).assertDoesNotExist()
    }

    @Test
    fun `a refresh in flight over content does not replace it with a spinner`() {
        // No-regression: the worst thing this migration could ship is a refresh -- which
        // LaunchedEffect(Unit) fires on every entry -- flipping standing content back to
        // a spinner.
        var call = 0
        val hang = CompletableDeferred<Unit>()
        val http = platformHttp(dispatcher) {
            call++
            if (call == 1) {
                respond(loadedListBody("Mua sữa"), HttpStatusCode.OK, JSON_HEADERS)
            } else {
                hang.await()
                respond(loadedListBody("unreachable"), HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = TodoViewModel(TodoApi(http))
        render(vm)
        compose.waitForIdle()

        vm.refresh()
        compose.waitForIdle()

        compose.onNodeWithText("Mua sữa").assertIsDisplayed()
    }

    @Test
    fun `a refresh over a standing list shows the pull indicator`() {
        // Same contract as Store's, on the surface the generator copies.
        var call = 0
        val refreshHangs = CompletableDeferred<Unit>()
        val http = platformHttp(dispatcher) {
            call++
            if (call > 1) refreshHangs.await()
            respond(loadedListBody("Mua sữa"), HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = TodoViewModel(TodoApi(http))
        render(vm)
        compose.waitForIdle()

        vm.refresh()
        compose.waitForIdle()

        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertExists()
    }

    @Test
    fun `an empty list is scrollable, so the pull can reach it`() {
        // PullToRefreshBox only sees nested-scroll events, so a non-scrollable empty
        // state swallows the gesture -- and an empty Todo list is the one place where
        // pulling to check for tasks added on another device is all a user can do.
        val http = platformHttp(dispatcher) {
            respond("""{"items":[],"next_cursor":null}""", HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = TodoViewModel(TodoApi(http))
        render(vm)
        compose.waitForIdle()

        // Scoped to the empty state's own node (by its descendant text) rather than any
        // scrollable node in the tree, so a coincidental scroll action elsewhere in the
        // composition -- e.g. inside TextField -- can't make this pass for the wrong reason.
        compose.onNode(hasScrollAction().and(hasAnyDescendant(hasText(string(R.string.todo_empty)))))
            .assertExists()
    }

    @Test
    // A tall screen: the empty state's own height makes a top-aligned title land mid-screen on a short one.
    @Config(application = android.app.Application::class, qualifiers = "w360dp-h800dp")
    fun `an empty state sits in the vertical middle of the screen`() {
        val http = platformHttp(dispatcher) {
            respond("""{"items":[],"next_cursor":null}""", HttpStatusCode.OK, JSON_HEADERS)
        }
        render(TodoViewModel(TodoApi(http)))
        compose.waitForIdle()

        // IllustratedState is Top-arranged: without the centring Column it sits at the top.
        val title = compose.onNodeWithText(string(R.string.todo_empty)).fetchSemanticsNode().boundsInRoot
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue(title.center.y in root.height / 3..root.height * 2 / 3)
    }

    @Test
    fun `an empty list shows the title and the line that points at Superin`() {
        val http = platformHttp(dispatcher) {
            respond("""{"items":[],"next_cursor":null}""", HttpStatusCode.OK, JSON_HEADERS)
        }
        render(TodoViewModel(TodoApi(http)))
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.todo_empty)).assertExists()
        compose.onNodeWithText(string(R.string.todo_empty_body)).assertExists()
    }

    @Test
    fun `a task with a deadline renders it in the device date and time format`() {
        val dueAt = "2000-01-02T03:04:00Z"
        val http = platformHttp(dispatcher) {
            respond(
                """{"items":[{"id":"1","title":"Mua sữa","done":false,"due_at":"$dueAt","created_at":"now"}],"next_cursor":null}""",
                HttpStatusCode.OK,
                JSON_HEADERS,
            )
        }
        val vm = TodoViewModel(TodoApi(http))
        render(vm)
        compose.waitForIdle()
        val app = RuntimeEnvironment.getApplication()
        val formatted = DateUtils.formatDateTime(
            app,
            Instant.parse(dueAt).toEpochMilli(),
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH,
        )

        compose.onNodeWithText(app.getString(R.string.todo_due_at, formatted)).assertIsDisplayed()
    }
}
