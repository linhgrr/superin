package com.superin.app

import com.superin.platform.sdk.ApiError
import com.superin.platform.sdk.ApiException
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.generated.ChatEvent
import com.superin.platform.sdk.generated.StoreAppOut
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

// kotlin.test is not on this project's classpath in any module (see ChatApiTest.kt /
// ApiErrorTest.kt) -- org.junit.Assert is the established way here.
private class FakeChatApi(
    private val script: List<ChatEvent>,
    private val fail: Throwable? = null,
    // Never completed by a test that uses it: the fake awaits it after the
    // script, so the flow never reaches its terminal event and a turn stays
    // legitimately in flight all the way to advanceUntilIdle()'s quiescence --
    // matching StoreScreenTest's installNeverAnswers idiom, not a scheduler
    // artefact of declining to advance.
    private val hang: CompletableDeferred<Unit>? = null,
) : ChatApi {
    var lastConversationId: String? = null
        private set
    var calls = 0
        private set

    override fun send(message: String, conversationId: String?): Flow<ChatEvent> = flow {
        calls++
        lastConversationId = conversationId
        fail?.let { throw it }
        script.forEach { emit(it) }
        hang?.await()
    }

    override suspend fun conversations(cursor: String?, limit: Int?) =
        throw NotImplementedError("not exercised by ChatViewModel")

    override suspend fun messages(conversationId: String) = throw NotImplementedError("not exercised by ChatViewModel")
}

// ChatEvent.type is a generated enum (ChatEvent.Type), not a String -- see the
// 2026-09-05 amendment to task-9-brief.md. ChatEvent(type = "text", ...) does not compile.
private fun text(t: String) = ChatEvent(type = ChatEvent.Type.text, text = t)
private fun done(id: String, conv: String) =
    ChatEvent(type = ChatEvent.Type.done, messageId = id, conversationId = conv)

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelTest {
    // Every existing ViewModel test in this module (AuthViewModelTest, StoreViewModelTest)
    // pins viewModelScope to a StandardTestDispatcher via Dispatchers.setMain -- without it,
    // viewModelScope.launch throws "Module with the Main dispatcher had failed to initialize"
    // in a plain JVM unit test. task-9-brief.md's ChatViewModelTest snippet omits this; the
    // repo's established pattern wins (see task-9-report.md).
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `the user message appears immediately and the reply accumulates`() = runTest(dispatcher) {
        // Two COMPLETE chunks, not two halves of one word: the backend emits one
        // `text` event per model ROUND (server/agent/loop.py streams whole
        // responses, not token deltas), so this is what a turn that calls a tool
        // actually puts on the wire. This test used to script "Xin " + "chào"
        // and assert bare concatenation -- a fiction that made the glued output
        // look correct and hid the defect the first real end-to-end run showed:
        // "...vào danh sách.Đã thêm việc...".
        val vm = ChatViewModel(
            FakeChatApi(listOf(text("Đã thêm việc."), text("Còn gì nữa không?"), done("m", "c"))),
        )
        vm.send("hi")
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(
            listOf("hi", "Đã thêm việc.\n\nCòn gì nữa không?"),
            vm.state.value.messages.map { it.text },
        )
        assertEquals(listOf(true, false), vm.state.value.messages.map { it.fromUser })
    }

    @Test
    fun `streaming is true during the turn and false after`() = runTest(dispatcher) {
        val vm = ChatViewModel(FakeChatApi(listOf(text("a"), done("m", "c"))))
        vm.send("hi")
        assertTrue(vm.state.value.streaming)
        dispatcher.scheduler.advanceUntilIdle()
        assertFalse(vm.state.value.streaming)
    }

    @Test
    fun `the conversation id from done is reused on the next turn`() = runTest(dispatcher) {
        // Without this every message starts a new conversation and the agent
        // has no history.
        val api = FakeChatApi(listOf(text("a"), done("m", "conv-1")))
        val vm = ChatViewModel(api)
        vm.send("one")
        dispatcher.scheduler.advanceUntilIdle()
        vm.send("two")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals("conv-1", api.lastConversationId)
    }

    @Test
    fun `a card event is attached to the reply message`() = runTest(dispatcher) {
        val card = ChatCard(appId = "todo", title = "Mua sữa")
        val vm = ChatViewModel(
            FakeChatApi(listOf(ChatEvent(type = ChatEvent.Type.card, card = card), text("Đã thêm"), done("m", "c"))),
        )
        vm.send("x")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf(card), vm.state.value.messages.last().cards)
    }

    @Test
    fun `an exhausted quota sets the paywall flag rather than a generic error`() = runTest(dispatcher) {
        val vm = ChatViewModel(
            FakeChatApi(emptyList(), ApiException(ApiError("quota_exceeded"), 429)),
        )
        vm.send("x")
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.state.value.quotaExhausted)
    }

    @Test
    fun `any other failure becomes a user message and leaves the draft recoverable`() = runTest(dispatcher) {
        val vm = ChatViewModel(FakeChatApi(emptyList(), ApiException(ApiError("internal_error"), 500)))
        vm.send("x")
        dispatcher.scheduler.advanceUntilIdle()
        assertFalse(vm.state.value.quotaExhausted)
        assertTrue(vm.state.value.error != null)
    }

    @Test
    fun `a second send while streaming is ignored`() = runTest(dispatcher) {
        val api = FakeChatApi(listOf(text("a"), done("m", "c")))
        val vm = ChatViewModel(api)
        vm.send("one")
        vm.send("two")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(1, api.calls)
    }

    @Test
    fun `an error event in the stream ends the turn with an error`() = runTest(dispatcher) {
        val vm = ChatViewModel(
            FakeChatApi(listOf(text("partial"), ChatEvent(type = ChatEvent.Type.error, errorCode = "llm_unavailable"))),
        )
        vm.send("x")
        dispatcher.scheduler.advanceUntilIdle()
        assertFalse(vm.state.value.streaming)
        assertTrue(vm.state.value.error != null)
    }

    // fix-1 / F2: chatErrorMessage's per-code mapping had zero coverage of *which*
    // resource each code resolves to -- a mutation collapsing every branch into the
    // generic fallback left the whole suite green (task-9-review.md finding T2). These
    // three pin each branch to its own resource id, so a collapse or a swap fails here.
    @Test
    fun `llm_unavailable maps to its own specific message, not the generic fallback`() = runTest(dispatcher) {
        val vm = ChatViewModel(
            FakeChatApi(listOf(ChatEvent(type = ChatEvent.Type.error, errorCode = "llm_unavailable"))),
        )
        vm.send("x")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(R.string.chat_error_llm_unavailable, vm.state.value.error?.res)
    }

    @Test
    fun `conversation_not_found maps to its own specific message, not the generic fallback`() = runTest(dispatcher) {
        val vm = ChatViewModel(
            FakeChatApi(listOf(ChatEvent(type = ChatEvent.Type.error, errorCode = "conversation_not_found"))),
        )
        vm.send("x")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(R.string.chat_error_conversation_gone, vm.state.value.error?.res)
    }

    @Test
    fun `an unrecognized stream error code falls back to the generic server message`() = runTest(dispatcher) {
        val vm = ChatViewModel(
            FakeChatApi(listOf(ChatEvent(type = ChatEvent.Type.error, errorCode = "something_new"))),
        )
        vm.send("x")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(com.superin.platform.sdk.R.string.superin_error_server_down, vm.state.value.error?.res)
    }

    // fix-1 / F3: server/agent/loop.py's run_turn emits turn_limit_exceeded when the
    // round cap trips (the model never stopped calling tools), and turn_persist_failed
    // when the DB write that saves the turn fails after the reply already streamed to
    // the client -- the one case where the user must be told their history does NOT
    // have this reply, rather than assuming it saved.
    @Test
    fun `turn_limit_exceeded maps to its own specific message, not the generic fallback`() = runTest(dispatcher) {
        val vm = ChatViewModel(
            FakeChatApi(listOf(ChatEvent(type = ChatEvent.Type.error, errorCode = "turn_limit_exceeded"))),
        )
        vm.send("x")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(R.string.chat_error_too_many_steps, vm.state.value.error?.res)
    }

    @Test
    fun `turn_persist_failed maps to its own specific message, not the generic fallback`() = runTest(dispatcher) {
        val vm = ChatViewModel(
            FakeChatApi(listOf(ChatEvent(type = ChatEvent.Type.error, errorCode = "turn_persist_failed"))),
        )
        vm.send("x")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(R.string.chat_error_not_saved, vm.state.value.error?.res)
    }

    @Test
    fun `a truncated stream ends the turn with an error, not silently`() = runTest(dispatcher) {
        // Amendment point 3: ChatApi.send() throws ChatStreamTruncatedException on a
        // dropped connection rather than emitting an event. The ViewModel's catch (Exception)
        // must treat it like any other failure -- ending the turn with an error -- and, since
        // it is not an ApiException, it can never collide with the internal_error branch.
        val vm = ChatViewModel(FakeChatApi(emptyList(), ChatStreamTruncatedException()))
        vm.send("x")
        dispatcher.scheduler.advanceUntilIdle()
        assertFalse(vm.state.value.streaming)
        assertTrue(vm.state.value.error != null)
        assertFalse(vm.state.value.quotaExhausted)
    }

    @Test
    fun `cancellation is rethrown, not shown as an error`() = runTest(dispatcher) {
        // Amendment point 4, mirroring AuthViewModelTest's "cancellation is rethrown" test:
        // catch (e: CancellationException) { throw e } must run before the general catch, or
        // leaving the screen mid-turn would surface a spurious error instead of just stopping.
        val vm = ChatViewModel(FakeChatApi(emptyList(), CancellationException("cancelled")))
        vm.send("x")
        dispatcher.scheduler.advanceUntilIdle()
        assertFalse(vm.state.value.streaming)
        assertTrue(vm.state.value.error == null)
        assertFalse(vm.state.value.quotaExhausted)
    }

    // fix-1 / F1 (R-T9a): the server is the only authority on quota; the client may
    // cache its last answer but must never turn that cache into a lock.
    @Test
    fun `after a quota refusal, a later send still reaches the api`() = runTest(dispatcher) {
        val api = FakeChatApi(emptyList(), ApiException(ApiError("quota_exceeded"), 429))
        val vm = ChatViewModel(api)
        vm.send("one")
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.state.value.quotaExhausted)

        vm.send("two")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(2, api.calls)
    }

    @Test
    fun `quotaExhausted resets once a later turn succeeds`() = runTest(dispatcher) {
        var calls = 0
        val api = object : ChatApi {
            override fun send(message: String, conversationId: String?): Flow<ChatEvent> = flow {
                calls++
                if (calls == 1) throw ApiException(ApiError("quota_exceeded"), 429)
                emit(done("m", "c"))
            }

            override suspend fun conversations(cursor: String?, limit: Int?) =
                throw NotImplementedError("not exercised by ChatViewModel")

            override suspend fun messages(conversationId: String) =
                throw NotImplementedError("not exercised by ChatViewModel")
        }
        val vm = ChatViewModel(api)
        vm.send("one")
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.state.value.quotaExhausted)

        vm.send("two")
        dispatcher.scheduler.advanceUntilIdle()
        assertFalse(vm.state.value.quotaExhausted)
    }

    @Test
    fun `a started tool becomes an unresolved step while the turn is still in flight`() = runTest(dispatcher) {
        // Never completed: "tool in flight" must be a fact about the server, not an
        // artefact of a scheduler this test declines to advance -- see FakeChatApi's
        // `hang`, matching StoreScreenTest's installNeverAnswers.
        val stillRunning = CompletableDeferred<Unit>()
        val api = FakeChatApi(listOf(ChatEvent(ChatEvent.Type.tool_started, tool = "todo_add")), hang = stillRunning)
        val vm = ChatViewModel(api)

        vm.send("thêm việc")
        advanceUntilIdle()

        val steps = vm.state.value.messages.last().steps
        assertEquals(listOf("todo_add"), steps.map { it.tool })
        assertNull(steps.single().ok)
    }

    @Test
    fun `a turn that reaches done without resolving a tool leaves that step failed`() = runTest(dispatcher) {
        // The regression this guards: `done` ends the turn, so nothing will ever
        // resolve this step -- "still running" past this point is a spinner that
        // would turn forever, not an honest state.
        val api = FakeChatApi(
            listOf(
                ChatEvent(ChatEvent.Type.tool_started, tool = "todo_add"),
                ChatEvent(ChatEvent.Type.text, text = "Đã thêm."),
                ChatEvent(ChatEvent.Type.done),
            ),
        )
        val vm = ChatViewModel(api)

        vm.send("thêm việc")
        advanceUntilIdle()

        assertEquals(false, vm.state.value.messages.last().steps.single().ok)
    }

    @Test
    fun `a finished tool resolves its step and records the elapsed time`() = runTest(dispatcher) {
        val api = FakeChatApi(
            listOf(
                ChatEvent(ChatEvent.Type.tool_started, tool = "todo_add"),
                ChatEvent(ChatEvent.Type.tool_finished, tool = "todo_add", ok = true),
                ChatEvent(ChatEvent.Type.text, text = "Đã thêm."),
                ChatEvent(ChatEvent.Type.done),
            ),
        )
        // 1000, 1120, 1240, ... — one tick per call, so the gap is knowable.
        var tick = 1000L
        val vm = ChatViewModel(api) { tick.also { tick += 120 } }

        vm.send("thêm việc")
        advanceUntilIdle()

        val step = vm.state.value.messages.last().steps.single()
        assertEquals(true, step.ok)
        assertEquals(120L, step.elapsedMs)
    }

    @Test
    fun `a stream that ends mid-tool does not leave a step spinning forever`() = runTest(dispatcher) {
        val api = FakeChatApi(
            listOf(
                ChatEvent(ChatEvent.Type.tool_started, tool = "todo_add"),
                ChatEvent(ChatEvent.Type.error, errorCode = "llm_unavailable"),
            ),
        )
        val vm = ChatViewModel(api)

        vm.send("thêm việc")
        advanceUntilIdle()

        // false, not null: the turn is over, so "still running" is no longer true.
        assertEquals(false, vm.state.value.messages.last().steps.single().ok)
    }

    @Test
    fun `the same tool called twice resolves the calls in order`() {
        val steps = listOf(ToolStep("todo_add"), ToolStep("todo_add"))

        val first = resolveStep(steps, "todo_add", ok = true, elapsedMs = 10)

        assertEquals(listOf(true, null), first.map { it.ok })
        assertEquals(listOf(true, false), resolveStep(first, "todo_add", ok = false, elapsedMs = 20).map { it.ok })
    }

    @Test
    fun `resolving an unknown tool changes nothing`() {
        val steps = listOf(ToolStep("todo_add", ok = true, elapsedMs = 10))

        assertEquals(steps, resolveStep(steps, "notes_add", ok = true, elapsedMs = 5))
    }

    @Test
    fun `a message is stamped with the clock the view model was given`() = runTest(dispatcher) {
        val vm = ChatViewModel(FakeChatApi(listOf(ChatEvent(ChatEvent.Type.done))), now = { 4242L })

        vm.send("chào")
        advanceUntilIdle()

        assertEquals(4242L, vm.state.value.messages.first().at)
    }
}

/**
 * The two pure rules behind the tool-trace header. Both are read by a composable, so a
 * plain unit test is where a wrong answer is cheapest to see -- a Robolectric screen test
 * would prove the same thing an order of magnitude slower.
 */
class ToolTraceHeaderTest {
    private fun app(id: String, name: String) = StoreAppOut(
        id = id,
        name = name,
        description = "",
        icon = "",
        premium = false,
        installed = true,
    )

    @Test
    fun `a plugin tool is named by its app, not by its identifier`() {
        // AGENTS.md requires a plugin's tools to be prefixed with its app id, which is
        // the whole basis of this derivation.
        assertEquals("Viec can lam", appNameForTool("todo_add", listOf(app("todo", "Viec can lam"))))
    }

    @Test
    fun `a tool no app claims keeps its raw name`() {
        // Two ways to get here: a shell tool that belongs to no app, and a catalogue
        // that has not loaded yet. Inventing a name for either would be a lie.
        assertEquals("web_search", appNameForTool("web_search", listOf(app("todo", "Viec can lam"))))
        assertEquals("todo_add", appNameForTool("todo_add", emptyList()))
    }

    @Test
    fun `an app id containing an underscore still matches its own tools`() {
        // substringBefore('_') would read the app id as "my" and fall back; the
        // startsWith test is what keeps this right.
        assertEquals("Ghi chu", appNameForTool("my_notes_add", listOf(app("my_notes", "Ghi chu"))))
    }

    @Test
    fun `a prefix that is not a whole app id does not match`() {
        assertEquals("todolist_add", appNameForTool("todolist_add", listOf(app("todo", "Viec can lam"))))
    }

    @Test
    fun `elapsed is null until something has come back`() {
        // Null, not 0: the header drops its "(N ms)" clause entirely rather than
        // claim a measurement nobody has taken.
        assertNull(elapsedTotalMs(listOf(ToolStep("todo_add"))))
    }

    @Test
    fun `elapsed sums only the calls that reported a time`() {
        // The abandoned step (failUnresolvedSteps) resolved without a time, so it
        // contributes nothing rather than a zero.
        val steps = listOf(
            ToolStep("todo_add", ok = true, elapsedMs = 120),
            ToolStep("todo_list", ok = true, elapsedMs = 40),
            ToolStep("todo_sync", ok = false),
        )

        assertEquals(160L, elapsedTotalMs(steps))
    }
}

/**
 * [joinReplyChunk] on its own -- the rule is pure, and the collector that calls
 * it is a place this project has already shipped invisible bugs into.
 */
class JoinReplyChunkTest {
    @Test
    fun `the first chunk is used as-is`() {
        // A leading blank line here would push every reply down inside its bubble.
        assertEquals("Xin chào", joinReplyChunk("", "Xin chào"))
    }

    @Test
    fun `later chunks are separated by a blank line`() {
        // Bare concatenation gave "...vào danh sách.Đã thêm việc..." on the first
        // real end-to-end run. A blank line is also a Markdown paragraph break,
        // which is what the bubble renders.
        assertEquals(
            "Đã thêm việc.\n\nCòn gì nữa không?",
            joinReplyChunk("Đã thêm việc.", "Còn gì nữa không?"),
        )
    }

    @Test
    fun `an empty chunk adds no separator`() {
        // The server can emit a text event with an empty body (ChatEvent.text is
        // nullable and the collector passes orEmpty()); appending a blank line
        // for it would open a gap in the middle of the reply.
        assertEquals("Đã thêm việc.", joinReplyChunk("Đã thêm việc.", ""))
    }
}
