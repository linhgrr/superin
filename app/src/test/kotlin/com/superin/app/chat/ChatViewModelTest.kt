package com.superin.app.chat

import com.superin.app.R
import com.superin.platform.sdk.ApiError
import com.superin.platform.sdk.ApiException
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.generated.ChatEvent
import com.superin.platform.sdk.generated.ConversationOut
import com.superin.platform.sdk.generated.ConversationPage
import com.superin.platform.sdk.generated.MessageOut
import com.superin.platform.sdk.generated.MessagePage
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.ScreenState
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
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

// kotlin.test is not on this project's classpath in any module (see ChatApiTest.kt /
// ApiErrorTest.kt) -- org.junit.Assert is the established way here.
private class FakeChatApi(
    private val script: List<ChatEvent> = emptyList(),
    private val fail: Throwable? = null,
    // Never completed by a test that uses it: the fake awaits it after the
    // script, so the flow never reaches its terminal event and a turn stays
    // legitimately in flight all the way to advanceUntilIdle()'s quiescence --
    // matching StoreScreenTest's installNeverAnswers idiom, not a scheduler
    // artefact of declining to advance.
    private val hang: CompletableDeferred<Unit>? = null,
    // Emitted after `hang` completes, so a test can hold a turn open, do something to the
    // transcript underneath it, and then let the rest of the stream arrive. Empty keeps
    // `hang`'s original "never completed" shape for every test that only needs to pause.
    private val tail: List<ChatEvent> = emptyList(),
    // One entry per conversations() call, in order: the history sheet's paging is
    // by cursor, so a page's identity is "the answer to the Nth request", not a
    // page number the client could compute.
    private val pages: List<ConversationPage> = emptyList(),
    // Thrown once `pages` runs out, so a test can script "the first N pages load, then
    // the call after that fails" without a separate index parameter.
    private val conversationsFail: Throwable? = null,
    private val transcripts: Map<String, List<MessageOut>> = emptyMap(),
    private val messagesFail: Throwable? = null,
    private val pendingMessages: Map<String, CompletableDeferred<MessagePage>> = emptyMap(),
    private val messagePages: Map<Pair<String, String?>, MessagePage> = emptyMap(),
    // Thrown by every deleteConversation() call, after it is recorded.
    private val deleteFail: Throwable? = null,
) : ChatApi {
    var lastConversationId: String? = null
        private set
    var calls = 0
        private set
    var cursors = mutableListOf<String?>()
        private set
    val messageCursors = mutableListOf<String?>()
    val deleted = mutableListOf<String>()

    private var page = 0

    override fun send(message: String, conversationId: String?): Flow<ChatEvent> = flow {
        calls++
        lastConversationId = conversationId
        fail?.let { throw it }
        script.forEach { emit(it) }
        hang?.await()
        tail.forEach { emit(it) }
    }

    override suspend fun conversations(cursor: String?, limit: Int?): ConversationPage {
        cursors += cursor
        if (page >= pages.size) conversationsFail?.let { throw it }
        return pages[page++]
    }

    override suspend fun messages(conversationId: String, cursor: String?, limit: Int?): MessagePage {
        pendingMessages[conversationId]?.let { return it.await() }
        messagesFail?.let { throw it }
        messageCursors += cursor
        return messagePages[conversationId to cursor] ?: MessagePage(transcripts.getValue(conversationId))
    }

    override suspend fun deleteConversation(conversationId: String) {
        deleted += conversationId
        deleteFail?.let { throw it }
    }
}

// internal, not private: ChatScreenTest builds the same rows and sits in this package.
internal fun conversation(id: String, title: String? = null, updatedAt: String = "2026-01-05T02:15:00+00:00") =
    ConversationOut(id = id, createdAt = updatedAt, updatedAt = updatedAt, title = title)

private fun message(id: String, role: String, content: String, createdAt: String) =
    MessageOut(id = id, role = role, content = content, createdAt = createdAt)

// ChatEvent.type is a generated enum (ChatEvent.Type), not a String, so
// ChatEvent(type = "text", ...) does not compile.
private fun text(t: String) = ChatEvent(type = ChatEvent.Type.text, text = t)
private fun done(id: String, conv: String) =
    ChatEvent(type = ChatEvent.Type.done, messageId = id, conversationId = conv)

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelTest {
    // Every existing ViewModel test in this module (AuthViewModelTest, StoreViewModelTest)
    // pins viewModelScope to a StandardTestDispatcher via Dispatchers.setMain -- without it,
    // viewModelScope.launch throws "Module with the Main dispatcher had failed to
    // initialize" in a plain JVM unit test.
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
    fun `a composer focus request stays up until it is handled`() {
        val vm = ChatViewModel(FakeChatApi(emptyList()))
        assertFalse(vm.state.value.focusComposer)

        vm.requestComposerFocus()
        assertTrue(vm.state.value.focusComposer)

        vm.composerFocusHandled()
        assertFalse(vm.state.value.focusComposer)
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
        // No reset time in the refusal: the paywall still shows, just without a date.
        assertNull(vm.state.value.quotaResetsAt)
    }

    @Test
    fun `a quota refusal carries when the messages come back`() = runTest(dispatcher) {
        val refusal = ApiError("quota_exceeded", mapOf("resets_at" to JsonPrimitive("2026-10-25T12:00:00+00:00")))
        val vm = ChatViewModel(FakeChatApi(emptyList(), ApiException(refusal, 429)))

        vm.send("x")
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(serverTimeMillis("2026-10-25T12:00:00+00:00"), vm.state.value.quotaResetsAt)
    }

    @Test
    fun `a plan change clears the exhausted row`() = runTest(dispatcher) {
        val refusal = ApiError("quota_exceeded", mapOf("resets_at" to JsonPrimitive("2026-10-25T12:00:00+00:00")))
        val vm = ChatViewModel(FakeChatApi(emptyList(), ApiException(refusal, 429)))
        vm.send("x")
        dispatcher.scheduler.advanceUntilIdle()

        vm.clearQuota()

        assertFalse(vm.state.value.quotaExhausted)
        assertNull(vm.state.value.quotaResetsAt)
    }

    @Test
    fun `a reset time that does not parse drops the date, not the paywall`() = runTest(dispatcher) {
        val refusal = ApiError("quota_exceeded", mapOf("resets_at" to JsonPrimitive("soon")))
        val vm = ChatViewModel(FakeChatApi(emptyList(), ApiException(refusal, 429)))

        vm.send("x")
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(vm.state.value.quotaExhausted)
        assertNull(vm.state.value.quotaResetsAt)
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

    // chatErrorMessage's per-code mapping needs coverage of *which* resource each
    // code resolves to, not just that some message appears: a mutation collapsing
    // every branch into the generic fallback otherwise leaves the suite green. These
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

    @Test
    fun `internal_error reaches the fallback on purpose, and still ends the turn`() = runTest(dispatcher) {
        // A code the loop really emits (run_turn's setup failure) that chatErrorMessage
        // deliberately does NOT name: a turn that died before the model was asked has
        // nothing more useful to say than the fallback already says, and an arm
        // identical to `else` would be dead code. Asserted here so "falls back" stays a
        // decision rather than an oversight -- server/tests/test_error_codes.py holds
        // the other half, that no NEW stream code can join it unnoticed.
        val vm = ChatViewModel(
            FakeChatApi(listOf(ChatEvent(type = ChatEvent.Type.error, errorCode = "internal_error"))),
        )
        vm.send("x")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(com.superin.platform.sdk.R.string.superin_error_server_down, vm.state.value.error?.res)
        assertFalse(vm.state.value.streaming)
    }

    // server/agent/loop.py's run_turn emits turn_limit_exceeded when the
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
        // ChatApi.send() throws ChatStreamTruncatedException on a dropped connection
        // rather than emitting an event. The ViewModel's catch (Exception)
        // must treat it like any other failure -- ending the turn with an error -- and,
        // since it is not an ApiException, it never reaches toUserMessage's code mapping.
        val vm = ChatViewModel(FakeChatApi(emptyList(), ChatStreamTruncatedException()))
        vm.send("x")
        dispatcher.scheduler.advanceUntilIdle()
        assertFalse(vm.state.value.streaming)
        assertTrue(vm.state.value.error != null)
        assertFalse(vm.state.value.quotaExhausted)
    }

    @Test
    fun `cancellation is rethrown, not shown as an error`() = runTest(dispatcher) {
        // Mirrors AuthViewModelTest's "cancellation is rethrown" test:
        // catch (e: CancellationException) { throw e } must run before the general catch, or
        // leaving the screen mid-turn would surface a spurious error instead of just stopping.
        val vm = ChatViewModel(FakeChatApi(emptyList(), CancellationException("cancelled")))
        vm.send("x")
        dispatcher.scheduler.advanceUntilIdle()
        assertFalse(vm.state.value.streaming)
        assertTrue(vm.state.value.error == null)
        assertFalse(vm.state.value.quotaExhausted)
    }

    // The server is the only authority on quota; the client may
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

            override suspend fun messages(conversationId: String, cursor: String?, limit: Int?) =
                throw NotImplementedError("not exercised by ChatViewModel")

            override suspend fun deleteConversation(conversationId: String) = Unit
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
        val api = FakeChatApi(listOf(ChatEvent(ChatEvent.Type.tool_started, tool = "todo.add")), hang = stillRunning)
        val vm = ChatViewModel(api)

        vm.send("thêm việc")
        advanceUntilIdle()

        val steps = vm.state.value.messages.last().steps
        assertEquals(listOf("todo.add"), steps.map { it.tool })
        assertNull(steps.single().ok)
    }

    @Test
    fun `a turn that reaches done without resolving a tool leaves that step failed`() = runTest(dispatcher) {
        // The regression this guards: `done` ends the turn, so nothing will ever
        // resolve this step -- "still running" past this point is a spinner that
        // would turn forever, not an honest state.
        val api = FakeChatApi(
            listOf(
                ChatEvent(ChatEvent.Type.tool_started, tool = "todo.add"),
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
                ChatEvent(ChatEvent.Type.tool_started, tool = "todo.add"),
                ChatEvent(ChatEvent.Type.tool_finished, tool = "todo.add", ok = true),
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
                ChatEvent(ChatEvent.Type.tool_started, tool = "todo.add"),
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
        val steps = listOf(ToolStep("todo.add"), ToolStep("todo.add"))

        val first = resolveStep(steps, "todo.add", ok = true, elapsedMs = 10)

        assertEquals(listOf(true, null), first.map { it.ok })
        assertEquals(listOf(true, false), resolveStep(first, "todo.add", ok = false, elapsedMs = 20).map { it.ok })
    }

    @Test
    fun `resolving an unknown tool changes nothing`() {
        val steps = listOf(ToolStep("todo.add", ok = true, elapsedMs = 10))

        assertEquals(steps, resolveStep(steps, "notes_add", ok = true, elapsedMs = 5))
    }

    @Test
    fun `a message is stamped with the clock the view model was given`() = runTest(dispatcher) {
        val vm = ChatViewModel(FakeChatApi(listOf(ChatEvent(ChatEvent.Type.done))), now = { 4242L })

        vm.send("chào")
        advanceUntilIdle()

        assertEquals(4242L, vm.state.value.messages.first().at)
    }

    @Test
    fun `a loaded transcript takes its roles and its stamps from the server`() = runTest(dispatcher) {
        // now = { 4242L } is the trap: if any of these bubbles came back stamped 4242
        // the client re-stamped history with the moment it was fetched.
        val api = FakeChatApi(
            transcripts = mapOf(
                "c1" to listOf(
                    message("m1", "user", "thêm việc", "2026-01-05T02:15:00+00:00"),
                    message("m2", "assistant", "đã thêm", "2026-01-05T09:40:00+00:00"),
                    // Not a role this screen has a side for. Anything that is not the
                    // user speaking belongs on the assistant's side.
                    message("m3", "tool", "todo_add ok", "2026-01-05T09:41:00+00:00"),
                ),
            ),
        )
        val vm = ChatViewModel(api, now = { 4242L })

        vm.loadConversation("c1")
        advanceUntilIdle()

        assertEquals(listOf(true, false, false), vm.state.value.messages.map { it.fromUser })
        assertEquals(
            listOf(1767579300000L, 1767606000000L, 1767606060000L),
            vm.state.value.messages.map { it.at },
        )
    }

    @Test
    fun `older transcript pages prepend without replacing the latest page`() = runTest(dispatcher) {
        val api = FakeChatApi(
            messagePages = mapOf(
                ("c1" to null) to MessagePage(
                    items = listOf(
                        message("m3", "user", "three", "2026-01-05T03:00:00+00:00"),
                        message("m4", "assistant", "four", "2026-01-05T04:00:00+00:00"),
                    ),
                    nextCursor = "older",
                ),
                ("c1" to "older") to MessagePage(
                    items = listOf(
                        message("m1", "user", "one", "2026-01-05T01:00:00+00:00"),
                        message("m2", "assistant", "two", "2026-01-05T02:00:00+00:00"),
                    ),
                ),
            ),
        )
        val vm = ChatViewModel(api)

        vm.loadConversation("c1")
        advanceUntilIdle()
        vm.loadOlderMessages()
        advanceUntilIdle()

        assertEquals(listOf("one", "two", "three", "four"), vm.state.value.messages.map { it.text })
        assertEquals(listOf(null, "older"), api.messageCursors)
        assertNull(vm.state.value.messageCursor)
    }

    @Test
    fun `an older page arriving mid-turn leaves history alone and keeps the reply in its own bubble`() =
        runTest(dispatcher) {
            // The two halves of the transcript move independently: `loadOlderMessages`
            // prepends a whole page to `messages`, while a turn already streaming keeps
            // writing into the bubble it created. Name that bubble by position and the
            // prepend renumbers it -- every later `text`, `card` and `tool_finished` event
            // of the turn then rewrites one of the messages that were just prepended.
            val resume = CompletableDeferred<Unit>()
            val api = FakeChatApi(
                script = listOf(text("Đang tìm..."), ChatEvent(ChatEvent.Type.tool_started, tool = "todo.list")),
                hang = resume,
                tail = listOf(
                    ChatEvent(ChatEvent.Type.tool_finished, tool = "todo.list", ok = true),
                    text("Xong."),
                    done("m9", "c1"),
                ),
                messagePages = mapOf(
                    ("c1" to null) to MessagePage(
                        items = listOf(
                            message("m3", "user", "three", "2026-01-05T03:00:00+00:00"),
                            message("m4", "assistant", "four", "2026-01-05T04:00:00+00:00"),
                        ),
                        nextCursor = "older",
                    ),
                    ("c1" to "older") to MessagePage(
                        items = listOf(
                            message("m1", "user", "one", "2026-01-05T01:00:00+00:00"),
                            message("m2", "assistant", "two", "2026-01-05T02:00:00+00:00"),
                        ),
                    ),
                ),
            )
            val vm = ChatViewModel(api)
            vm.loadConversation("c1")
            advanceUntilIdle()

            vm.send("còn gì nữa")
            advanceUntilIdle() // the reply bubble and its running tool step now exist

            vm.loadOlderMessages()
            advanceUntilIdle() // two more messages in front of it; every index has moved

            resume.complete(Unit)
            advanceUntilIdle()

            assertEquals(
                listOf("one", "two", "three", "four", "còn gì nữa", joinReplyChunk("Đang tìm...", "Xong.")),
                vm.state.value.messages.map { it.text },
            )
            // The prepended page is untouched, and the turn's own bubble carries the whole
            // turn -- both halves, because writing into the wrong bubble breaks both.
            assertTrue(vm.state.value.messages.take(4).all { it.steps.isEmpty() })
            val step = vm.state.value.messages.last().steps.single()
            assertEquals("todo.list", step.tool)
            assertEquals(true, step.ok)
            assertFalse(vm.state.value.streaming)
        }

    @Test
    fun `a failed stale conversation load cannot report over the newer transcript`() = runTest(dispatcher) {
        val oldAnswer = CompletableDeferred<MessagePage>()
        val newAnswer = CompletableDeferred<MessagePage>()
        val vm = ChatViewModel(
            FakeChatApi(
                pages = listOf(ConversationPage(items = listOf(conversation("new")))),
                pendingMessages = mapOf("old" to oldAnswer, "new" to newAnswer),
            ),
        )
        vm.loadConversation("old")
        vm.loadConversation("new")
        newAnswer.complete(
            MessagePage(
                items = listOf(message("m-new", "assistant", "new transcript", "2026-01-05T02:15:00Z")),
            ),
        )
        advanceUntilIdle()

        // A sheet opened since, which is where a stale failure would actually land:
        // showHistoryError writes into `history`, never into `state.error`, so asserting
        // on the latter asserted nothing about this guard at all.
        vm.openHistory()
        advanceUntilIdle()

        oldAnswer.completeExceptionally(ApiException(ApiError("conversation_not_found"), 404))
        advanceUntilIdle()

        assertEquals(listOf("new transcript"), vm.state.value.messages.map { it.text })
        val sheet = vm.state.value.history as ScreenState.Data
        assertNull(sheet.error)
        assertNull(vm.state.value.error)
    }

    @Test
    fun `a loaded conversation is the one the next turn continues`() = runTest(dispatcher) {
        val api = FakeChatApi(
            script = listOf(ChatEvent(ChatEvent.Type.done)),
            transcripts = mapOf("c1" to listOf(message("m1", "user", "thêm việc", "2026-01-05T02:15:00+00:00"))),
        )
        val vm = ChatViewModel(api)

        vm.loadConversation("c1")
        advanceUntilIdle()
        vm.send("còn gì nữa")
        advanceUntilIdle()

        // The one conversationId the `done` event also writes -- not a second field
        // that could disagree with it.
        assertEquals("c1", api.lastConversationId)
    }

    @Test
    fun `a conversation deleted elsewhere is an error, not a blanked transcript`() = runTest(dispatcher) {
        val api = FakeChatApi(
            script = listOf(text("Đã thêm việc."), done("m1", "c9")),
            pages = listOf(ConversationPage(items = listOf(conversation("c1")), nextCursor = null)),
            messagesFail = ApiException(ApiError("conversation_not_found"), 404),
        )
        val vm = ChatViewModel(api)
        vm.send("thêm việc")
        advanceUntilIdle()
        vm.openHistory()
        advanceUntilIdle()

        vm.loadConversation("c1")
        advanceUntilIdle()

        assertEquals(listOf("thêm việc", "Đã thêm việc."), vm.state.value.messages.map { it.text })
        val history = vm.state.value.history as ScreenState.Data
        // Its own message, not toUserMessage's "server error (404)": the conversation
        // was deleted from another device, which is a fact worth naming.
        assertEquals(UserMessage(R.string.chat_error_conversation_gone), history.error)
        // The list under the error survives too.
        assertEquals(listOf("c1"), history.value.items.map { it.id })
    }

    private fun twoRows() = listOf(
        ConversationPage(items = listOf(conversation("c1"), conversation("c2")), nextCursor = null),
    )

    @Test
    fun `deleting a conversation drops its row from the open sheet`() = runTest(dispatcher) {
        val api = FakeChatApi(pages = twoRows())
        val vm = ChatViewModel(api)
        vm.openHistory()
        advanceUntilIdle()

        vm.deleteConversation("c1")
        advanceUntilIdle()

        assertEquals(listOf("c1"), api.deleted)
        val history = vm.state.value.history as ScreenState.Data
        assertEquals(listOf("c2"), history.value.items.map { it.id })
    }

    @Test
    fun `deleting the conversation on screen starts a fresh one`() = runTest(dispatcher) {
        val api = FakeChatApi(
            script = listOf(done("m", "c9")),
            pages = twoRows(),
            transcripts = mapOf("c1" to listOf(message("m1", "user", "hi", "2026-01-05T02:15:00+00:00"))),
        )
        val vm = ChatViewModel(api)
        vm.openHistory()
        advanceUntilIdle()
        vm.loadConversation("c1")
        advanceUntilIdle()
        assertEquals(listOf("hi"), vm.state.value.messages.map { it.text })

        vm.deleteConversation("c1")
        advanceUntilIdle()
        assertTrue(vm.state.value.messages.isEmpty())

        vm.send("next")
        advanceUntilIdle()
        assertNull(api.lastConversationId)
    }

    @Test
    fun `a conversation already gone elsewhere still leaves the sheet`() = runTest(dispatcher) {
        val api = FakeChatApi(
            pages = twoRows(),
            deleteFail = ApiException(ApiError("conversation_not_found"), 404),
        )
        val vm = ChatViewModel(api)
        vm.openHistory()
        advanceUntilIdle()

        vm.deleteConversation("c1")
        advanceUntilIdle()

        val history = vm.state.value.history as ScreenState.Data
        assertEquals(listOf("c2"), history.value.items.map { it.id })
        assertNull(history.error)
    }

    @Test
    fun `a failed delete keeps the row and says why`() = runTest(dispatcher) {
        val api = FakeChatApi(pages = twoRows(), deleteFail = java.io.IOException("offline"))
        val vm = ChatViewModel(api)
        vm.openHistory()
        advanceUntilIdle()

        vm.deleteConversation("c1")
        advanceUntilIdle()

        val history = vm.state.value.history as ScreenState.Data
        assertEquals(listOf("c1", "c2"), history.value.items.map { it.id })
        assertNotNull(history.error)
    }

    @Test
    fun `a stamp the client cannot parse fails the load instead of the screen`() = runTest(dispatcher) {
        // updated_at is parsed here, inside this load's try, and not in the composable
        // that draws the row -- so a backend that broke its own UtcMillis contract costs
        // an error message rather than taking down the sheet mid-composition.
        val vm = ChatViewModel(
            FakeChatApi(
                pages = listOf(
                    ConversationPage(items = listOf(conversation("c1", updatedAt = "hôm qua")), nextCursor = null),
                ),
            ),
        )

        vm.openHistory()
        advanceUntilIdle()

        assertTrue(vm.state.value.history is ScreenState.Error)
    }

    @Test
    fun `a failed first page of history is an error state, not an empty list`() = runTest(dispatcher) {
        // Empty means "this account has no conversations" and is a real state a
        // first-run user is in. A failed request must not be shown as that.
        val vm = ChatViewModel(FakeChatApi())

        vm.openHistory()
        advanceUntilIdle()

        assertTrue(vm.state.value.history is ScreenState.Error)
    }

    @Test
    fun `history pages by cursor and a double tap does not duplicate a page`() = runTest(dispatcher) {
        val api = FakeChatApi(
            pages = listOf(
                ConversationPage(items = listOf(conversation("c1")), nextCursor = "cur1"),
                ConversationPage(items = listOf(conversation("c2")), nextCursor = null),
                ConversationPage(items = listOf(conversation("c2")), nextCursor = null),
            ),
        )
        val vm = ChatViewModel(api)
        vm.openHistory()
        advanceUntilIdle()

        // Two taps before the first answer lands -- the case the id de-duplication in
        // loadMoreHistory exists for.
        vm.loadMoreHistory()
        vm.loadMoreHistory()
        advanceUntilIdle()

        val history = vm.state.value.history as ScreenState.Data
        assertEquals(listOf("c1", "c2"), history.value.items.map { it.id })
        assertNull(history.value.nextCursor)
        assertEquals(listOf(null, "cur1", "cur1"), api.cursors)
    }

    @Test
    fun `a failed load-more keeps the rows already on screen`() = runTest(dispatcher) {
        // The load-more failure is over standing rows, not a first load -- so it must
        // attach as ScreenState.Data.error, not replace the sheet with ScreenState.Error
        // and lose the page already fetched.
        val api = FakeChatApi(
            pages = listOf(ConversationPage(items = listOf(conversation("c1")), nextCursor = "cur1")),
            conversationsFail = ApiException(ApiError("internal_error"), 500),
        )
        val vm = ChatViewModel(api)
        vm.openHistory()
        advanceUntilIdle()

        vm.loadMoreHistory()
        advanceUntilIdle()

        val history = vm.state.value.history as ScreenState.Data
        assertEquals(listOf("c1"), history.value.items.map { it.id })
        assertEquals(UserMessage(com.superin.platform.sdk.R.string.superin_error_server_down), history.error)
    }

    @Test
    fun `a new conversation clears the transcript and the id, without a request`() = runTest(dispatcher) {
        val api = FakeChatApi(script = listOf(text("Đã thêm việc."), done("m1", "c9")))
        val vm = ChatViewModel(api)
        vm.send("thêm việc")
        advanceUntilIdle()

        vm.newConversation()

        assertEquals(emptyList<ChatMessage>(), vm.state.value.messages)
        // One call, from the send: starting a conversation sends nothing, because
        // ChatRequest.conversation_id is nullable and the next send creates one.
        assertEquals(1, api.calls)

        vm.send("việc mới")
        advanceUntilIdle()

        assertNull(api.lastConversationId)
    }

    @Test
    fun `a new conversation with nothing to clear changes nothing`() = runTest(dispatcher) {
        val vm = ChatViewModel(FakeChatApi())

        vm.newConversation()

        assertEquals(ChatUiState(), vm.state.value)
    }

    @Test
    fun `signing out leaves nothing of the account behind`() = runTest(dispatcher) {
        // This ViewModel is Activity-scoped, so it outlives the shell a sign-out tears
        // down: whatever survives here is what the NEXT account sees on first launch.
        val api = FakeChatApi(script = listOf(text("Đã thêm việc."), done("m1", "c9")))
        val vm = ChatViewModel(api)
        vm.send("thêm việc")
        advanceUntilIdle()

        vm.signOut()

        assertEquals(ChatUiState(), vm.state.value)

        vm.send("việc mới")
        advanceUntilIdle()

        // The conversation id is private, so it is read the only way it is ever used:
        // the next turn must open a new conversation rather than resume the last one.
        assertNull(api.lastConversationId)
    }

    @Test
    fun `a turn in flight when the account signs out cannot land in the next one`() = runTest(dispatcher) {
        // Reachable in two taps: the Profile tab and its sign-out button are both live
        // while a turn streams. Without the cancellation the collector would append the
        // signed-out account's reply into the transcript signOut() just cleared.
        val api = FakeChatApi(script = listOf(text("Đã thêm việc.")), hang = CompletableDeferred())
        val vm = ChatViewModel(api)
        vm.send("thêm việc")
        advanceUntilIdle()
        assertTrue(vm.state.value.streaming)

        vm.signOut()
        advanceUntilIdle()

        assertEquals(ChatUiState(), vm.state.value)
    }
}

/**
 * [serverTimeMillis] on its own. It is the whole of the "a loaded bubble is not
 * re-stamped" rule, and it is read from a composable where a wrong answer is invisible.
 */
class ServerTimeMillisTest {
    @Test
    fun `an explicit offset parses`() {
        // The spelling the backend actually emits: Pydantic serializes a tz-aware UTC
        // datetime with +00:00, which API 26's Instant.parse rejects.
        assertEquals(1767579300000L, serverTimeMillis("2026-01-05T02:15:00+00:00"))
    }

    @Test
    fun `the Z spelling is the same instant`() {
        assertEquals(serverTimeMillis("2026-01-05T02:15:00+00:00"), serverTimeMillis("2026-01-05T02:15:00Z"))
    }

    @Test
    fun `milliseconds survive`() {
        // UtcMillis truncates to BSON's millisecond precision, so this is the finest
        // the wire ever carries -- and it must not be rounded away.
        assertEquals(1767579300250L, serverTimeMillis("2026-01-05T02:15:00.250+00:00"))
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
        icon = "",
        premium = false,
        installed = true,
    )

    @Test
    fun `a plugin tool is named by its app, not by its identifier`() {
        // A plugin's tool is named `<app_id>.<verb>` -- the real todo plugin declares
        // `todo.add`, `todo.list`, `todo.complete`. That prefix is the whole basis of
        // this derivation, and this is the spelling that actually arrives on the wire.
        assertEquals("Viec can lam", appNameForTool("todo.add", listOf(app("todo", "Viec can lam"))))
    }

    @Test
    fun `the wire spelling of a tool name matches too`() {
        // A provider rejects dots, so the platform sends `todo__add` as the wire name
        // (README). `_tool_name` maps it back for a tool it can find and falls through
        // to the wire form for one it cannot -- so both spellings reach this function.
        assertEquals("Viec can lam", appNameForTool("todo__add", listOf(app("todo", "Viec can lam"))))
    }

    @Test
    fun `a tool no app claims keeps its raw name`() {
        // Two ways to get here: a shell tool that belongs to no app, and a catalogue
        // that has not loaded yet. Inventing a name for either would be a lie.
        assertEquals("web_search", appNameForTool("web_search", listOf(app("todo", "Viec can lam"))))
        assertEquals("todo.add", appNameForTool("todo.add", emptyList()))
    }

    @Test
    fun `an app id containing the separator still matches its own tools`() {
        // substringBefore('.') would read the app id as "my" and fall back; the
        // startsWith test is what keeps this right.
        assertEquals("Ghi chu", appNameForTool("my.notes.add", listOf(app("my.notes", "Ghi chu"))))
    }

    @Test
    fun `a prefix that is not a whole app id does not match`() {
        assertEquals("todolist.add", appNameForTool("todolist.add", listOf(app("todo", "Viec can lam"))))
    }

    @Test
    fun `elapsed is null until something has come back`() {
        // Null, not 0: the header drops its "(N ms)" clause entirely rather than
        // claim a measurement nobody has taken.
        assertNull(elapsedTotalMs(listOf(ToolStep("todo.add"))))
    }

    @Test
    fun `elapsed sums only the calls that reported a time`() {
        // The abandoned step (failUnresolvedSteps) resolved without a time, so it
        // contributes nothing rather than a zero.
        val steps = listOf(
            ToolStep("todo.add", ok = true, elapsedMs = 120),
            ToolStep("todo.list", ok = true, elapsedMs = 40),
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
