package com.superin.app

import com.superin.platform.sdk.ApiError
import com.superin.platform.sdk.ApiException
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.generated.ChatEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

// kotlin.test is not on this project's classpath in any module (see ChatApiTest.kt /
// ApiErrorTest.kt) -- org.junit.Assert is the established way here.
private class FakeChatApi(private val script: List<ChatEvent>, private val fail: Throwable? = null) : ChatApi {
    var lastConversationId: String? = null
        private set
    var calls = 0
        private set

    override fun send(message: String, conversationId: String?): Flow<ChatEvent> = flow {
        calls++
        lastConversationId = conversationId
        fail?.let { throw it }
        script.forEach { emit(it) }
    }

    override suspend fun conversations(cursor: String?, limit: Int?) =
        throw NotImplementedError("not exercised by ChatViewModel")

    override suspend fun messages(conversationId: String) = throw NotImplementedError("not exercised by ChatViewModel")
}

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
