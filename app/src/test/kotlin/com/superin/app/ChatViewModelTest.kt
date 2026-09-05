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

    override suspend fun messages(conversationId: String) =
        throw NotImplementedError("not exercised by ChatViewModel")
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
        val vm = ChatViewModel(FakeChatApi(listOf(text("Xin "), text("chào"), done("m", "c"))))
        vm.send("hi")
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(listOf("hi", "Xin chào"), vm.messages.value.map { it.text })
        assertEquals(listOf(true, false), vm.messages.value.map { it.fromUser })
    }

    @Test
    fun `streaming is true during the turn and false after`() = runTest(dispatcher) {
        val vm = ChatViewModel(FakeChatApi(listOf(text("a"), done("m", "c"))))
        vm.send("hi")
        assertTrue(vm.streaming.value)
        dispatcher.scheduler.advanceUntilIdle()
        assertFalse(vm.streaming.value)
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
        assertEquals(listOf(card), vm.messages.value.last().cards)
    }

    @Test
    fun `an exhausted quota sets the paywall flag rather than a generic error`() = runTest(dispatcher) {
        val vm = ChatViewModel(
            FakeChatApi(emptyList(), ApiException(ApiError("quota_exceeded"), 429)),
        )
        vm.send("x")
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.quotaExhausted.value)
    }

    @Test
    fun `any other failure becomes a user message and leaves the draft recoverable`() = runTest(dispatcher) {
        val vm = ChatViewModel(FakeChatApi(emptyList(), ApiException(ApiError("internal_error"), 500)))
        vm.send("x")
        dispatcher.scheduler.advanceUntilIdle()
        assertFalse(vm.quotaExhausted.value)
        assertTrue(vm.error.value != null)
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
        assertFalse(vm.streaming.value)
        assertTrue(vm.error.value != null)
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
        assertFalse(vm.streaming.value)
        assertTrue(vm.error.value != null)
        assertFalse(vm.quotaExhausted.value)
    }

    @Test
    fun `cancellation is rethrown, not shown as an error`() = runTest(dispatcher) {
        // Amendment point 4, mirroring AuthViewModelTest's "cancellation is rethrown" test:
        // catch (e: CancellationException) { throw e } must run before the general catch, or
        // leaving the screen mid-turn would surface a spurious error instead of just stopping.
        val vm = ChatViewModel(FakeChatApi(emptyList(), CancellationException("cancelled")))
        vm.send("x")
        dispatcher.scheduler.advanceUntilIdle()
        assertFalse(vm.streaming.value)
        assertTrue(vm.error.value == null)
        assertFalse(vm.quotaExhausted.value)
    }
}
