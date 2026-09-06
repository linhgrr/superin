package com.superin.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.superin.app.ChatApi
import com.superin.app.ChatViewModel
import com.superin.app.R
import com.superin.platform.sdk.generated.ChatEvent
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.theme.SuperinTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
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

/**
 * A copy of ChatViewModelTest's fake rather than a shared one: that file's is
 * `private` and scripts whole turns, this one only ever needs a couple of events
 * and a way to hold the stream open. Sharing it would mean a test helper in main
 * source or a test-fixtures source set for two fields.
 */
private class FakeChatApi(
    private val script: List<ChatEvent>,
    // Never completed. "The tool is still running" is then a fact about the
    // stream, not an artefact of a scheduler the test declines to advance, so
    // waitForIdle() can settle the UI and the spinner is still legitimately up.
    // Same idiom as StoreScreenTest.installNeverAnswers.
    private val hang: CompletableDeferred<Unit>? = null,
) : ChatApi {
    override fun send(message: String, conversationId: String?): Flow<ChatEvent> = flow {
        script.forEach { emit(it) }
        hang?.await()
    }

    override suspend fun conversations(cursor: String?, limit: Int?) =
        throw NotImplementedError("not exercised by ChatScreen")

    override suspend fun messages(conversationId: String) = throw NotImplementedError("not exercised by ChatScreen")
}

/** The catalogue entry the trace header derives "Viec can lam" from, via the `todo_` tool prefix. */
private val todoApp = StoreAppOut(
    id = "todo",
    name = "Viec can lam",
    description = "",
    icon = "",
    premium = false,
    installed = true,
)

/**
 * The tool trace is the one part of a turn that exists to be *looked* at while it
 * happens, and it is reachable by no unit test: `ChatViewModelTest` proves the
 * steps land in `ChatUiState`, and the screen then decided on its own which
 * messages to draw. A steps-only bubble (which is every bubble, for the whole
 * duration of a first-round tool call) was dropped by that filter, so the spinner
 * the trace exists to show was never on screen. Hence a screen test.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class ChatScreenTest {

    private val dispatcher = StandardTestDispatcher()

    @get:Rule val compose = createComposeRule(dispatcher)

    private val toolNeverFinishes = CompletableDeferred<Unit>()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    // Resolved, not hard-coded: res/values-vi translates these and a hermetic
    // test must not depend on the JVM's default locale.
    private fun string(id: Int, vararg args: Any) = RuntimeEnvironment.getApplication().getString(id, *args)

    private fun show(vm: ChatViewModel, apps: List<StoreAppOut> = emptyList()) {
        compose.setContent {
            SuperinTheme {
                ChatScreen(
                    vm,
                    entitledAppIds = emptySet(),
                    bundledAppIds = emptySet(),
                    apps = apps,
                    onOpen = {},
                )
            }
        }
        vm.send("thêm việc")
        compose.waitForIdle()
    }

    private fun runningToolViewModel() = ChatViewModel(
        FakeChatApi(
            listOf(ChatEvent(type = ChatEvent.Type.tool_started, tool = "todo_add")),
            hang = toolNeverFinishes,
        ),
    )

    @Test
    fun `a running tool call is on screen while it runs`() {
        val vm = runningToolViewModel()
        show(vm)

        // The reply bubble holds a step and nothing else -- the backend emits a
        // round's text after that round's tool events, so a first-round tool call
        // has no text to carry the bubble.
        compose.onNodeWithText(string(R.string.chat_tool_running, "todo_add")).assertIsDisplayed()
    }

    @Test
    fun `the trace header names the app, not the tool`() {
        // The point of the derivation: `todo_add` is an identifier the server chose,
        // "Viec can lam" is what the user installed, and the catalogue this screen
        // already receives is the only place the second name exists.
        val vm = runningToolViewModel()
        show(vm, apps = listOf(todoApp))

        // Pending form: nothing has resolved, so the elapsed clause is absent rather
        // than rendered as "0 ms".
        compose.onNodeWithText(string(R.string.chat_trace_header_pending, "Viec can lam")).assertIsDisplayed()
    }

    @Test
    fun `the trace header falls back to the tool name when no app claims it`() {
        // Same screen, empty catalogue -- the state a first composition is genuinely
        // in while the Store request is still in flight.
        val vm = runningToolViewModel()
        show(vm)

        compose.onNodeWithText(string(R.string.chat_trace_header_pending, "todo_add")).assertIsDisplayed()
    }

    @Test
    fun `a tool call the stream abandons is shown as failed`() {
        val vm = ChatViewModel(
            FakeChatApi(
                listOf(
                    ChatEvent(type = ChatEvent.Type.tool_started, tool = "todo_add"),
                    // No text and no card: the turn dies with the call still open,
                    // which is the case failUnresolvedSteps exists for.
                    ChatEvent(type = ChatEvent.Type.error, errorCode = "llm_unavailable"),
                ),
            ),
        )
        show(vm)

        compose.onNodeWithText(string(R.string.chat_tool_failed)).assertIsDisplayed()
        // Named, not anonymous: a dropped stream mid-multi-tool-turn otherwise
        // leaves a stack of identical "Lỗi" rows with nothing to tell them apart.
        compose.onNodeWithText("todo_add").assertIsDisplayed()
    }
}
