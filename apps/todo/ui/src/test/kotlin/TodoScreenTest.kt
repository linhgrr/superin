package com.superin.apps.todo

import androidx.annotation.StringRes
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.superin.apps.todo.generated.TodoTaskOut
import com.superin.apps.todo.generated.TodoTaskPage
import com.superin.platform.sdk.ui.theme.SuperinTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException
import com.superin.platform.sdk.R as SdkR

/** One page of tasks, keyed by title -- the only thing these tests distinguish rows by. */
private fun page(vararg titles: String, nextCursor: String? = null): TodoTaskPage = TodoTaskPage(
    items = titles.map { TodoTaskOut(id = it, title = it, done = false, createdAt = "2026-09-06T09:00:00Z") },
    nextCursor = nextCursor,
)

/**
 * A hand-rolled fake, not MockEngine over the real [TodoApiImpl]: this suite is about
 * TodoScreen's own state handling -- loading, error, retry, list-intact-under-a-failure --
 * which needs no real wire format (TodoViewModelTest already covers that). No MockK in
 * this repo (AGENTS.md); every other ViewModel/screen suite here rolls its own fake for
 * the same reason (`FakeChatApi` in `:app`).
 *
 * @param pages answers to successive [list] calls, in order, holding the last once
 *   exhausted -- a refresh after the seeded pages just re-answers the latest one.
 * @param hang never completed by a test that wants a call to stay in flight forever,
 *   matching `StoreScreenTest.installNeverAnswers` -- a `var` because a test scripts a
 *   hang starting *after* an initial load already landed, not only from construction.
 * @param fail thrown by every call, for a first load that fails outright. [failNext]
 *   is the one-shot version, for a failure over content already standing.
 */
private class FakeTodoApi(
    private val pages: List<TodoTaskPage> = listOf(page()),
    var hang: CompletableDeferred<Unit>? = null,
    private val fail: Exception? = null,
) : TodoApi {
    private var callIndex = 0
    private var failOnce: Exception? = null

    fun failNext(e: Exception) {
        failOnce = e
    }

    private suspend fun gate() {
        hang?.await()
        (failOnce ?: fail)?.let {
            failOnce = null
            throw it
        }
    }

    override suspend fun list(limit: Int, cursor: String?): TodoTaskPage {
        gate()
        val result = pages.getOrElse(callIndex) { pages.last() }
        callIndex++
        return result
    }

    override suspend fun create(title: String): TodoTaskOut {
        gate()
        return TodoTaskOut(id = title, title = title, done = false, createdAt = "2026-09-06T09:00:00Z")
    }

    override suspend fun setDone(id: String, done: Boolean): TodoTaskOut {
        gate()
        return TodoTaskOut(id = id, title = id, done = done, createdAt = "2026-09-06T09:00:00Z")
    }

    override suspend fun delete(id: String) {
        gate()
    }
}

/**
 * The first Compose screen tests this plugin has ever had, one per row of the migration's
 * behaviour table. Row 1 -- a first load in flight reads as a spinner, not an empty list --
 * is the defect this whole sub-project exists for: `_tasks` started empty and the screen
 * read `if (tasks.isEmpty())`, so a user with tasks was told they had none for as long as
 * the request took, and permanently if it failed. Rows 3-5 are no-regression requirements:
 * `launchGuarded` already kept standing content on a failed mutation or refresh, and a
 * migration copying the wrong prior art would have taken that away.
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
        compose.setContent { SuperinTheme { TodoScreen(vm) } }
    }

    @Test
    fun `a first load in flight is a spinner, not an empty list`() {
        // The defect this whole sub-project exists for: _tasks started empty and the
        // screen read `if (tasks.isEmpty())`, so a user with tasks was told they had
        // none for as long as the request took -- and for good, if it failed.
        val vm = TodoViewModel(FakeTodoApi(hang = CompletableDeferred()))
        render(vm)

        compose.onNodeWithText(string(R.string.todo_empty)).assertDoesNotExist()
    }

    @Test
    fun `a failed first load offers a way out`() {
        val vm = TodoViewModel(FakeTodoApi(fail = IOException("offline")))
        render(vm)
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.todo_empty)).assertDoesNotExist()
        compose.onNodeWithText(string(SdkR.string.superin_action_retry)).assertIsDisplayed()
    }

    @Test
    fun `a failed refresh over content keeps the content`() {
        // No-regression: launchGuarded already behaved this way, and LaunchedEffect(Unit)
        // makes it reachable on every entry -- a rotation while offline is this case.
        val api = FakeTodoApi(pages = listOf(page("Mua sữa")))
        val vm = TodoViewModel(api)
        render(vm)
        compose.waitForIdle()

        api.failNext(IOException("offline"))
        vm.refresh()
        compose.waitForIdle()

        compose.onNodeWithText("Mua sữa").assertIsDisplayed()
    }

    @Test
    fun `a failed add keeps the content`() {
        // No-regression, same shape as the failed refresh above: a failed mutation must
        // surface as Data.error over the standing list, never blank it.
        val api = FakeTodoApi(pages = listOf(page("Mua sữa")))
        val vm = TodoViewModel(api)
        render(vm)
        compose.waitForIdle()

        api.failNext(IOException("offline"))
        vm.add("Thêm sữa")
        compose.waitForIdle()

        compose.onNodeWithText("Mua sữa").assertIsDisplayed()
    }

    @Test
    fun `a refresh in flight over content does not replace it with a spinner`() {
        // No-regression: the worst thing this migration could ship is a refresh -- which
        // LaunchedEffect(Unit) fires on every entry -- flipping standing content back to
        // a spinner.
        val api = FakeTodoApi(pages = listOf(page("Mua sữa")))
        val vm = TodoViewModel(api)
        render(vm)
        compose.waitForIdle()

        api.hang = CompletableDeferred()
        vm.refresh()
        compose.waitForIdle()

        compose.onNodeWithText("Mua sữa").assertIsDisplayed()
    }
}
