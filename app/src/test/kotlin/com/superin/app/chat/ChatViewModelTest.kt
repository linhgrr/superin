package com.superin.app.chat

import com.superin.app.R
import com.superin.app.serverTimeMillis
import com.superin.platform.sdk.ApiError
import com.superin.platform.sdk.ApiException
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.ChatAnswer
import com.superin.platform.sdk.generated.ChatAsk
import com.superin.platform.sdk.generated.ChatAskOption
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.generated.ChatEvent
import com.superin.platform.sdk.generated.ConversationOut
import com.superin.platform.sdk.generated.ConversationPage
import com.superin.platform.sdk.generated.MessageOut
import com.superin.platform.sdk.generated.MessagePage
import com.superin.platform.sdk.generated.ReportRequest
import com.superin.platform.sdk.generated.ToolCallOut
import com.superin.platform.sdk.toUserMessage
import com.superin.platform.sdk.ui.ScreenState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
    // Thrown by every report() call, after it is recorded.
    private val reportFail: Throwable? = null,
) : ChatApi {
    var lastConversationId: String? = null
        private set
    var calls = 0
        private set
    var cursors = mutableListOf<String?>()
        private set
    val messageCursors = mutableListOf<String?>()
    val deleted = mutableListOf<String>()

    /** Each send's message and answer, in order: what the server was told the user said and tapped. */
    val sent = mutableListOf<Pair<String, ChatAnswer?>>()

    private var page = 0

    override fun send(
        message: String,
        conversationId: String?,
        clientMessageId: String?,
        answer: ChatAnswer?,
    ): Flow<ChatEvent> = flow {
        sent += message to answer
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

    val reports = mutableListOf<Triple<String, ReportRequest.Reason, String?>>()

    override suspend fun report(messageId: String, reason: ReportRequest.Reason, note: String?) {
        reports += Triple(messageId, reason, note)
        reportFail?.let { throw it }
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

/** Refuses every send with [refusal]; the first read of a transcript is [before], every later one [after]. */
private class StaleAskChatApi(
    private val refusal: Throwable,
    private val before: List<MessageOut>,
    private val after: List<MessageOut>,
) : ChatApi {
    val reads = mutableListOf<String>()

    override fun send(
        message: String,
        conversationId: String?,
        clientMessageId: String?,
        answer: ChatAnswer?,
    ): Flow<ChatEvent> = flow { throw refusal }

    override suspend fun conversations(cursor: String?, limit: Int?): ConversationPage = ConversationPage(emptyList())

    override suspend fun messages(conversationId: String, cursor: String?, limit: Int?): MessagePage {
        reads += conversationId
        return MessagePage(if (reads.size == 1) before else after)
    }

    override suspend fun deleteConversation(conversationId: String) = Unit

    override suspend fun report(messageId: String, reason: ReportRequest.Reason, note: String?) = Unit
}

/** One attempt at a turn: these events, then [fail] if given. */
private class Attempt(val events: List<ChatEvent>, val fail: Throwable? = null)

/** Answers the Nth send() with the Nth [Attempt], recording each send's key and conversation. */
private class AttemptsChatApi(vararg attempts: Attempt) : ChatApi {
    private val attempts = attempts.toList()
    val keys = mutableListOf<String?>()
    val conversationIds = mutableListOf<String?>()
    val answers = mutableListOf<ChatAnswer?>()

    override fun send(
        message: String,
        conversationId: String?,
        clientMessageId: String?,
        answer: ChatAnswer?,
    ): Flow<ChatEvent> = flow {
        val attempt = attempts[keys.size]
        keys += clientMessageId
        conversationIds += conversationId
        answers += answer
        attempt.events.forEach { emit(it) }
        attempt.fail?.let { throw it }
    }

    override suspend fun conversations(cursor: String?, limit: Int?) =
        throw NotImplementedError("not exercised by these tests")

    override suspend fun messages(conversationId: String, cursor: String?, limit: Int?) =
        throw NotImplementedError("not exercised by these tests")

    override suspend fun deleteConversation(conversationId: String) = Unit

    override suspend fun report(messageId: String, reason: ReportRequest.Reason, note: String?) = Unit
}

private fun toolStarted(tool: String) = ChatEvent(type = ChatEvent.Type.tool_started, tool = tool)
private fun toolFinished(tool: String) = ChatEvent(type = ChatEvent.Type.tool_finished, tool = tool, ok = true)
private fun toolMissed(tool: String) = ChatEvent(type = ChatEvent.Type.tool_finished, tool = tool, ok = false)
private fun askEvent(ask: ChatAsk) = ChatEvent(type = ChatEvent.Type.ask, ask = ask)

private val deleteAsk = ChatAsk(
    question = "Xoa Luong?",
    options = listOf(ChatAskOption("Xoa", "tok", destructive = true), ChatAskOption("Thoi", "keep")),
)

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
    fun `a turn still streaming when another conversation loads does not move the next send`() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val api = FakeChatApi(
            hang = gate,
            tail = listOf(done("m", "a")),
            transcripts = mapOf("b" to emptyList()),
        )
        val vm = ChatViewModel(api)
        vm.send("first")
        advanceUntilIdle()

        vm.loadConversation("b")
        advanceUntilIdle()
        gate.complete(Unit)
        advanceUntilIdle()
        vm.send("second")
        advanceUntilIdle()

        assertEquals("b", api.lastConversationId)
    }

    @Test
    fun `a stale turn's reply does not land in the conversation switched to`() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val api = FakeChatApi(
            hang = gate,
            tail = listOf(text("stale reply"), done("m", "a")),
            transcripts = mapOf("b" to listOf(message("m1", "user", "hello b", "2026-01-05T02:15:00+00:00"))),
        )
        val vm = ChatViewModel(api)
        vm.send("first")
        advanceUntilIdle()
        vm.loadConversation("b")
        advanceUntilIdle()

        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf("hello b"), vm.state.value.messages.map { it.text })
    }

    @Test
    fun `the composer is not left streaming after the switch`() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val api = FakeChatApi(hang = gate, tail = listOf(done("m", "a")), transcripts = mapOf("b" to emptyList()))
        val vm = ChatViewModel(api)
        vm.send("first")
        advanceUntilIdle()
        vm.loadConversation("b")
        gate.complete(Unit)
        advanceUntilIdle()

        assertFalse(vm.state.value.streaming)
    }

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
    fun `dismissing a suggestion remembers it until the transcript is replaced`() = runTest(dispatcher) {
        val api = FakeChatApi(
            transcripts = mapOf("c1" to listOf(message("m1", "user", "x", "2026-01-05T02:15:00+00:00"))),
        )
        val vm = ChatViewModel(api)
        vm.send("hi")
        advanceUntilIdle()

        vm.dismissSuggestion("notes")
        assertEquals(setOf("notes"), vm.state.value.dismissedSuggestions)

        vm.newConversation()
        assertTrue(vm.state.value.dismissedSuggestions.isEmpty())

        vm.dismissSuggestion("notes")
        vm.loadConversation("c1")
        advanceUntilIdle()
        assertTrue(vm.state.value.dismissedSuggestions.isEmpty())
    }

    @Test
    fun `a prompt that is not sent now waits as a prefill until it is consumed`() = runTest(dispatcher) {
        val api = FakeChatApi()
        val vm = ChatViewModel(api)

        vm.requestPrompt("Plan my day", sendNow = false)
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals("Plan my day", vm.state.value.prefill)
        assertEquals(0, api.calls)
        vm.consumePrefill()
        assertNull(vm.state.value.prefill)
    }

    @Test
    fun `a prompt sent now starts one turn with that text`() = runTest(dispatcher) {
        val api = FakeChatApi(listOf(text("ok"), done("m", "c")))
        val vm = ChatViewModel(api)

        vm.requestPrompt("Plan my day", sendNow = true)
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, api.calls)
        assertEquals("Plan my day", vm.state.value.messages.first().text)
        assertNull(vm.state.value.prefill)
    }

    @Test
    fun `a prompt sent now during a turn is handed over as a prefill, not a second turn`() = runTest(dispatcher) {
        val api = FakeChatApi(listOf(text("a")), hang = CompletableDeferred())
        val vm = ChatViewModel(api)
        vm.send("one")
        dispatcher.scheduler.advanceUntilIdle()

        vm.requestPrompt("Plan my day", sendNow = true)

        assertEquals(1, api.calls)
        assertEquals("Plan my day", vm.state.value.prefill)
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
    fun `done names the live reply, so it can be reported before any reload`() = runTest(dispatcher) {
        val vm = ChatViewModel(FakeChatApi(listOf(text("a"), done("m-1", "conv-1"))))
        vm.send("one")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals("m-1", vm.state.value.messages.last().id)
    }

    @Test
    fun `a report sends a trimmed note and thanks the user`() = runTest(dispatcher) {
        val api = FakeChatApi()
        val vm = ChatViewModel(api)
        vm.report("m-1", ReportRequest.Reason.offensive, "  rude  ")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf(Triple("m-1", ReportRequest.Reason.offensive, "rude")), api.reports)
        assertEquals(UserMessage(R.string.chat_report_sent), vm.state.value.notice)
        vm.clearNotice()
        assertNull(vm.state.value.notice)
    }

    @Test
    fun `a blank note is sent as no note`() = runTest(dispatcher) {
        val api = FakeChatApi()
        ChatViewModel(api).report("m-1", ReportRequest.Reason.other, "   ")
        dispatcher.scheduler.advanceUntilIdle()
        assertNull(api.reports.single().third)
    }

    @Test
    fun `a failed report says why instead of thanking`() = runTest(dispatcher) {
        val failure = ApiException(ApiError("not_found"), 404)
        val vm = ChatViewModel(FakeChatApi(reportFail = failure))
        vm.report("m-1", ReportRequest.Reason.misleading, "")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(failure.toUserMessage(), vm.state.value.notice)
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
    fun `an app_installed event lands on the reply once and tells the store`() = runTest(dispatcher) {
        val installed = ChatEvent(type = ChatEvent.Type.app_installed, appId = "habits")
        val vm = ChatViewModel(FakeChatApi(listOf(installed, installed, text("Added Habits."), done("m", "c"))))
        val told = mutableListOf<String>()
        // Unconfined: the collector must be subscribed before the turn emits, or the event has no listener.
        backgroundScope.launch(UnconfinedTestDispatcher(dispatcher.scheduler)) {
            vm.appsInstalled.collect { told += it }
        }

        vm.send("track my habits")
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(listOf("habits"), vm.state.value.messages.last().installedApps)
        assertEquals(listOf("habits"), told)
    }

    @Test
    fun `an app suggestion lands on the reply once, however often it repeats`() = runTest(dispatcher) {
        val suggestion = ChatEvent(type = ChatEvent.Type.app_suggestion, appId = "notes")
        val vm = ChatViewModel(FakeChatApi(listOf(suggestion, suggestion, text("Notes can do that."), done("m", "c"))))
        vm.send("save this idea")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("notes"), vm.state.value.messages.last().suggestedApps)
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
            override fun send(
                message: String,
                conversationId: String?,
                clientMessageId: String?,
                answer: ChatAnswer?,
            ): Flow<ChatEvent> = flow {
                calls++
                if (calls == 1) throw ApiException(ApiError("quota_exceeded"), 429)
                emit(done("m", "c"))
            }

            override suspend fun conversations(cursor: String?, limit: Int?) =
                throw NotImplementedError("not exercised by ChatViewModel")

            override suspend fun messages(conversationId: String, cursor: String?, limit: Int?) =
                throw NotImplementedError("not exercised by ChatViewModel")

            override suspend fun deleteConversation(conversationId: String) = Unit

            override suspend fun report(messageId: String, reason: ReportRequest.Reason, note: String?) = Unit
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
    fun `a finished tool resolves its step`() = runTest(dispatcher) {
        val api = FakeChatApi(
            listOf(
                ChatEvent(ChatEvent.Type.tool_started, tool = "todo.add"),
                ChatEvent(ChatEvent.Type.tool_finished, tool = "todo.add", ok = true),
                ChatEvent(ChatEvent.Type.text, text = "Đã thêm."),
                ChatEvent(ChatEvent.Type.done),
            ),
        )
        val vm = ChatViewModel(api)

        vm.send("thêm việc")
        advanceUntilIdle()

        val step = vm.state.value.messages.last().steps.single()
        assertEquals(true, step.ok)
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

        val first = resolveStep(steps, "todo.add", ok = true)

        assertEquals(listOf(true, null), first.map { it.ok })

        // A failure is a miss while the turn streams: still drawn running, red only once the turn ends.
        val second = resolveStep(first, "todo.add", ok = false)
        assertEquals(listOf(true, null), second.map { it.ok })
        assertTrue(second[1].missed)
        assertEquals(listOf(true, false), failUnresolvedSteps(second).map { it.ok })
    }

    @Test
    fun `resolving an unknown tool changes nothing`() {
        val steps = listOf(ToolStep("todo.add", ok = true))

        assertEquals(steps, resolveStep(steps, "notes_add", ok = true))
    }

    @Test
    fun `a miss the same tool corrects is one row, and an uncorrected one turns red when the turn ends`() =
        runTest(dispatcher) {
            val gate = CompletableDeferred<Unit>()
            val api = FakeChatApi(
                listOf(toolStarted("expenses.goal_add"), toolMissed("expenses.goal_add")),
                hang = gate,
                tail = listOf(
                    toolStarted("expenses.goal_add"),
                    toolFinished("expenses.goal_add"),
                    toolStarted("expenses.log"),
                    toolMissed("expenses.log"),
                    text("Quỹ nào?"),
                    done("m", "c"),
                ),
            )
            val vm = ChatViewModel(api)

            vm.send("de danh 2tr")
            advanceUntilIdle()
            // While the turn streams, a miss is drawn running, never red.
            assertEquals(listOf<Boolean?>(null), vm.state.value.messages.last().steps.map { it.ok })

            gate.complete(Unit)
            advanceUntilIdle()
            val live = vm.state.value.messages.last().steps
            assertEquals(listOf("expenses.goal_add" to true, "expenses.log" to false), live.map { it.tool to it.ok })

            // A reopened conversation draws the same rows from the stored calls.
            val stored = listOf(
                ToolCallOut(tool = "expenses.goal_add", ok = false),
                ToolCallOut(tool = "expenses.goal_add", ok = true),
                ToolCallOut(tool = "expenses.log", ok = false),
            )
            assertEquals(live, stepsOf(stored))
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
    fun `a reopened conversation brings back each turn's cards and steps`() = runTest(dispatcher) {
        val api = FakeChatApi(
            messagePages = mapOf(
                ("c1" to null) to MessagePage(
                    items = listOf(
                        MessageOut(
                            id = "m1",
                            role = "user",
                            content = "thêm mua sữa",
                            createdAt = "2026-10-03T10:00:00Z",
                        ),
                        MessageOut(
                            id = "m2",
                            role = "assistant",
                            content = "Đã thêm",
                            createdAt = "2026-10-03T10:00:01Z",
                            toolCalls = listOf(ToolCallOut(tool = "todo.add", ok = true)),
                            cards = listOf(
                                ChatCard(appId = "todo", title = "Mua sữa", params = mapOf("taskId" to "t1")),
                            ),
                            suggestedApps = listOf("notes"),
                        ),
                    ),
                ),
            ),
        )
        val vm = ChatViewModel(api)

        vm.loadConversation("c1")
        advanceUntilIdle()

        val reply = vm.state.value.messages.last()
        assertEquals(listOf(ToolStep("todo.add", ok = true)), reply.steps)
        assertEquals("Mua sữa", reply.cards.single().title)
        assertEquals(listOf("notes"), reply.suggestedApps)
    }

    @Test
    fun `a reloaded turn keeps the apps the agent added`() = runTest(dispatcher) {
        val api = FakeChatApi(
            transcripts = mapOf(
                "c1" to listOf(
                    MessageOut(
                        id = "m2",
                        role = "assistant",
                        content = "Added Habits.",
                        createdAt = "2026-10-03T10:00:01Z",
                        installedApps = listOf("habits"),
                    ),
                ),
            ),
        )
        val vm = ChatViewModel(api)
        val told = mutableListOf<String>()
        // Unconfined: the collector must be subscribed before the turn emits, or the event has no listener.
        backgroundScope.launch(UnconfinedTestDispatcher(dispatcher.scheduler)) {
            vm.appsInstalled.collect { told += it }
        }

        vm.loadConversation("c1")
        advanceUntilIdle()

        assertEquals(listOf("habits"), vm.state.value.messages.last().installedApps)
        assertTrue("a history load never tells the store", told.isEmpty())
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
            pages = twoRows(),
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
        // The rest of the list survives under the error; the row the server no longer has
        // does not, or the next tap on it would fail the same way.
        assertEquals(listOf("c2"), history.value.items.map { it.id })
    }

    @Test
    fun `a failed load with no sheet open says so on the chat screen`() = runTest(dispatcher) {
        // Activity opens a conversation straight into Chat, with no history sheet to carry the line.
        val vm = ChatViewModel(FakeChatApi(messagesFail = ApiException(ApiError("conversation_not_found"), 404)))

        vm.loadConversation("c1")
        advanceUntilIdle()

        assertNull(vm.state.value.history)
        assertEquals(UserMessage(R.string.chat_error_conversation_gone), vm.state.value.error)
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
    fun `choosing a conversation closes the sheet at once, before the answer arrives`() = runTest(dispatcher) {
        val answer = CompletableDeferred<MessagePage>()
        val vm = ChatViewModel(
            FakeChatApi(
                pages = listOf(ConversationPage(items = listOf(conversation("c1")))),
                pendingMessages = mapOf(
                    "c1" to answer,
                ),
            ),
        )
        vm.openHistory()
        advanceUntilIdle()

        vm.loadConversation("c1")

        assertNull(vm.state.value.history)
    }

    @Test
    fun `a failed conversation load brings the sheet back with its rows and the error, every time`() =
        runTest(dispatcher) {
            val vm = ChatViewModel(
                FakeChatApi(
                    pages = listOf(ConversationPage(items = listOf(conversation("c1"), conversation("c2")))),
                    messagesFail = ApiException(ApiError("internal_error"), 500),
                ),
            )
            vm.openHistory()
            advanceUntilIdle()

            repeat(2) {
                vm.loadConversation("c1")
                assertNull(vm.state.value.history)
                advanceUntilIdle()

                val sheet = vm.state.value.history as ScreenState.Data
                assertEquals(listOf("c1", "c2"), sheet.value.items.map { it.id })
                assertEquals(UserMessage(com.superin.platform.sdk.R.string.superin_error_server_down), sheet.error)
            }
        }

    @Test
    fun `a successful conversation load leaves the sheet closed`() = runTest(dispatcher) {
        val vm = ChatViewModel(
            FakeChatApi(
                pages = listOf(ConversationPage(items = listOf(conversation("c1")))),
                transcripts = mapOf("c1" to listOf(message("m1", "user", "hi", "2026-01-05T02:15:00+00:00"))),
            ),
        )
        vm.openHistory()
        advanceUntilIdle()

        vm.loadConversation("c1")
        advanceUntilIdle()

        assertNull(vm.state.value.history)
        assertEquals(listOf("hi"), vm.state.value.messages.map { it.text })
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

    // The three below close the sheet before advanceUntilIdle(): StandardTestDispatcher has not
    // run the launched load yet, so its page lands after the close, as a slow network's would.
    @Test
    fun `a history page that lands after the sheet was closed does not reopen it`() = runTest(dispatcher) {
        val vm = ChatViewModel(FakeChatApi(pages = listOf(ConversationPage(items = listOf(conversation("c1"))))))
        vm.openHistory()
        vm.closeHistory()
        advanceUntilIdle()

        assertNull(vm.state.value.history)
    }

    @Test
    fun `a failed history page that lands after the sheet was closed does not reopen it`() = runTest(dispatcher) {
        val vm = ChatViewModel(FakeChatApi(conversationsFail = ApiException(ApiError("internal_error"), 500)))
        vm.openHistory()
        vm.closeHistory()
        advanceUntilIdle()

        assertNull(vm.state.value.history)
    }

    @Test
    fun `a load-more page that lands after the sheet was closed does not reopen it`() = runTest(dispatcher) {
        val vm = ChatViewModel(
            FakeChatApi(
                pages = listOf(
                    ConversationPage(items = listOf(conversation("c1")), nextCursor = "cur1"),
                    ConversationPage(items = listOf(conversation("c2"))),
                ),
            ),
        )
        vm.openHistory()
        advanceUntilIdle()

        vm.loadMoreHistory()
        vm.closeHistory()
        advanceUntilIdle()

        assertNull(vm.state.value.history)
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

    // --- One message, one turn: the key a retry carries -----------------------------------
    //
    // The reported bug: the stream dropped after the server had already logged an expense, the
    // user sent the message again, and it was logged twice. Every attempt at one message must
    // carry that message's key, so the server can answer a repeat with the turn it already ran.

    @Test
    fun `a dropped stream asks again once under the same key and shows the answer`() = runTest(dispatcher) {
        val api = AttemptsChatApi(
            Attempt(listOf(toolStarted("expenses.add")), fail = java.io.IOException("reset")),
            Attempt(listOf(toolStarted("expenses.add"), toolFinished("expenses.add"), text("Logged"), done("m", "c"))),
        )
        val vm = ChatViewModel(api)

        vm.send("Spent \$14 on lunch")
        advanceUntilIdle()

        assertEquals(2, api.keys.size)
        assertNotNull(api.keys[0])
        assertEquals(api.keys[0], api.keys[1])
        val state = vm.state.value
        assertNull(state.error)
        assertFalse(state.retryable)
        // The first attempt's half-drawn reply is gone, not left beside the answer.
        assertEquals(listOf(true, false), state.messages.map { it.fromUser })
        assertEquals("Logged", state.messages.last().text)
        assertEquals(listOf(ToolStep("expenses.add", ok = true)), state.messages.last().steps)
    }

    @Test
    fun `an install announced before a stream drop is not announced again by the re-attach`() = runTest(dispatcher) {
        val installed = ChatEvent(type = ChatEvent.Type.app_installed, appId = "habits")
        val api = AttemptsChatApi(
            Attempt(listOf(installed), fail = java.io.IOException("reset")),
            Attempt(listOf(installed, text("Added Habits."), done("m", "c"))),
        )
        val vm = ChatViewModel(api)
        val told = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(dispatcher.scheduler)) {
            vm.appsInstalled.collect { told += it }
        }

        vm.send("track my habits")
        advanceUntilIdle()

        assertEquals(2, api.keys.size)
        assertEquals(listOf("habits"), vm.state.value.messages.last().installedApps)
        assertEquals(listOf("habits"), told)
    }

    @Test
    fun `when asking again fails too, retry sends the same key and keeps one user bubble`() = runTest(dispatcher) {
        val api = AttemptsChatApi(
            Attempt(emptyList(), fail = ChatStreamTruncatedException()),
            Attempt(listOf(toolStarted("expenses.add")), fail = ChatStreamTruncatedException()),
            Attempt(listOf(text("Logged"), done("m", "c"))),
        )
        val vm = ChatViewModel(api)

        vm.send("Spent \$14 on lunch")
        advanceUntilIdle()
        assertTrue(vm.state.value.retryable)
        assertEquals(com.superin.platform.sdk.R.string.superin_error_network, vm.state.value.error?.res)

        vm.retry()
        advanceUntilIdle()

        assertEquals(3, api.keys.size)
        assertEquals(1, api.keys.toSet().size)
        val state = vm.state.value
        assertNull(state.error)
        assertFalse(state.retryable)
        assertEquals(listOf(true, false), state.messages.map { it.fromUser })
        assertEquals("Logged", state.messages.last().text)
    }

    @Test
    fun `a refusal is not asked again and offers no retry`() = runTest(dispatcher) {
        val api = AttemptsChatApi(Attempt(emptyList(), fail = ApiException(ApiError("internal_error"), 500)))
        val vm = ChatViewModel(api)

        vm.send("x")
        advanceUntilIdle()
        vm.retry()
        advanceUntilIdle()

        assertEquals(1, api.keys.size)
        assertNotNull(vm.state.value.error)
        assertFalse(vm.state.value.retryable)
    }

    @Test
    fun `a lost turn says so and offers no retry`() = runTest(dispatcher) {
        // The server went down mid-turn: its tools may have run, so the same key cannot be
        // sent again into a run, and a fresh one could repeat them. The user is told to look.
        val api = AttemptsChatApi(Attempt(listOf(ChatEvent(type = ChatEvent.Type.error, errorCode = "turn_lost"))))
        val vm = ChatViewModel(api)

        vm.send("x")
        advanceUntilIdle()
        vm.retry()
        advanceUntilIdle()

        assertEquals(R.string.chat_error_lost, vm.state.value.error?.res)
        assertFalse(vm.state.value.retryable)
        assertEquals(1, api.keys.size)
    }

    @Test
    fun `asking again goes to the turn's own conversation, not the one loaded meanwhile`() = runTest(dispatcher) {
        val api = AttemptsChatApi(
            Attempt(listOf(done("m1", "a"))),
            Attempt(emptyList(), fail = java.io.IOException("reset")),
            Attempt(listOf(done("m2", "a"))),
        )
        val vm = ChatViewModel(api)
        vm.send("one")
        advanceUntilIdle()

        vm.send("two")
        // The first attempt fails; the re-attach waits out its delay. The user starts a new
        // conversation inside that second.
        dispatcher.scheduler.runCurrent()
        vm.newConversation()
        advanceUntilIdle()

        assertEquals(listOf(null, "a", "a"), api.conversationIds)
    }

    @Test
    fun `a new message gets a key of its own`() = runTest(dispatcher) {
        val api = AttemptsChatApi(Attempt(listOf(done("m1", "c"))), Attempt(listOf(done("m2", "c"))))
        val vm = ChatViewModel(api)

        vm.send("one")
        advanceUntilIdle()
        vm.send("two")
        advanceUntilIdle()

        assertEquals(2, api.keys.toSet().size)
    }

    @Test
    fun `a new conversation forgets the failed turn`() = runTest(dispatcher) {
        val api = AttemptsChatApi(
            Attempt(emptyList(), fail = ChatStreamTruncatedException()),
            Attempt(emptyList(), fail = ChatStreamTruncatedException()),
        )
        val vm = ChatViewModel(api)
        vm.send("x")
        advanceUntilIdle()

        vm.newConversation()
        vm.retry()
        advanceUntilIdle()

        assertEquals(2, api.keys.size)
        assertFalse(vm.state.value.retryable)
        assertFalse(vm.state.value.streaming)
    }

    @Test
    fun `an ask event lands on the reply and its unresolved steps end waiting, not failed`() = runTest(dispatcher) {
        val vm = ChatViewModel(
            FakeChatApi(
                listOf(
                    toolStarted("expenses.income_delete"),
                    toolMissed("expenses.income_delete"),
                    text("Xoa Luong?"),
                    askEvent(deleteAsk),
                    done("m2", "c1"),
                ),
            ),
        )

        vm.send("xoa luong")
        advanceUntilIdle()

        val reply = vm.state.value.messages.last()
        assertEquals(deleteAsk, reply.ask)
        assertEquals(listOf(ToolStep("expenses.income_delete", waiting = true)), reply.steps)
    }

    @Test
    fun `answering sends the labels as the message and the values as the answer to the ask`() = runTest(dispatcher) {
        val api = FakeChatApi(listOf(done("m3", "c1")))
        val vm = ChatViewModel(api)

        vm.answer("m2", listOf("Xoa"), listOf("tok"))
        advanceUntilIdle()

        val answer = ChatAnswer(to = "m2", propertyValues = listOf("tok"))
        assertEquals(listOf("Xoa" to answer), api.sent)
        val mine = vm.state.value.messages.first()
        assertTrue(mine.fromUser)
        assertEquals("Xoa" to answer, mine.text to mine.answer)
    }

    @Test
    fun `a multi answer joins the labels with a comma`() = runTest(dispatcher) {
        val api = FakeChatApi(listOf(done("m3", "c1")))
        val vm = ChatViewModel(api)

        vm.answer("m2", listOf("Sua", "Trung"), listOf("i1", "i2"))
        advanceUntilIdle()

        assertEquals(listOf("Sua, Trung" to ChatAnswer(to = "m2", propertyValues = listOf("i1", "i2"))), api.sent)
    }

    @Test
    fun `a retry of an answer sends the same answer again`() = runTest(dispatcher) {
        val api = AttemptsChatApi(
            Attempt(emptyList(), fail = ChatStreamTruncatedException()),
            Attempt(emptyList(), fail = ChatStreamTruncatedException()),
            Attempt(listOf(done("m3", "c1"))),
        )
        val vm = ChatViewModel(api)

        vm.answer("m2", listOf("Xoa"), listOf("tok"))
        advanceUntilIdle()
        assertTrue(vm.state.value.retryable)
        vm.retry()
        advanceUntilIdle()

        assertEquals(List(3) { ChatAnswer(to = "m2", propertyValues = listOf("tok")) }, api.answers)
        assertEquals(1, vm.state.value.messages.count { it.fromUser })
    }

    @Test
    fun `a refused answer leaves its ask open`() = runTest(dispatcher) {
        val refusals = listOf(
            ApiException(ApiError("invalid_answer"), 422),
            ApiException(ApiError("quota_exceeded"), 429),
        )
        refusals.forEach { refusal ->
            val vm = ChatViewModel(
                FakeChatApi(
                    fail = refusal,
                    transcripts = mapOf(
                        "c1" to listOf(
                            message("m1", "user", "xoa luong", "2026-10-26T10:00:00Z"),
                            message("m2", "assistant", "Xoa Luong?", "2026-10-26T10:00:01Z").copy(ask = deleteAsk),
                        ),
                    ),
                ),
            )
            vm.loadConversation("c1")
            advanceUntilIdle()

            vm.answer("m2", listOf("Xoa"), listOf("tok"))
            advanceUntilIdle()

            val state = vm.state.value
            // The tap is gone, not shown as sent: the ask is open again, and the error or quota row says why.
            assertEquals(listOf("xoa luong", "Xoa Luong?"), state.messages.map { it.text })
            assertEquals(mapOf("m2" to AskState.Open), askStates(state.messages))
            assertTrue(state.error != null || state.quotaExhausted)
            assertFalse(state.retryable)
        }
    }

    @Test
    fun `an answer to a stale ask reloads the conversation`() = runTest(dispatcher) {
        // Another device answered the ask, so the server refuses this tap; the transcript it now has closes the ask.
        val asking = listOf(
            message("m1", "user", "xoa luong", "2026-10-26T10:00:00Z"),
            message("m2", "assistant", "Xoa Luong?", "2026-10-26T10:00:01Z").copy(ask = deleteAsk),
        )
        val answered = asking + listOf(
            message("m3", "user", "Thoi", "2026-10-26T10:00:05Z").copy(
                answer = ChatAnswer(to = "m2", propertyValues = listOf("keep")),
            ),
            message("m4", "assistant", "Da giu Luong.", "2026-10-26T10:00:06Z"),
        )
        val api = StaleAskChatApi(ApiException(ApiError("invalid_answer"), 422), asking, answered)
        val vm = ChatViewModel(api)
        vm.loadConversation("c1")
        advanceUntilIdle()

        vm.answer("m2", listOf("Xoa"), listOf("tok"))
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(listOf("c1", "c1"), api.reads)
        assertEquals(listOf("xoa luong", "Xoa Luong?", "Thoi", "Da giu Luong."), state.messages.map { it.text })
        assertEquals(mapOf("m2" to AskState.Answered(listOf("keep"))), askStates(state.messages))
        // The refusal's error row stays up.
        assertNotNull(state.error)
    }

    @Test
    fun `a refusal other than a stale ask does not reload the conversation`() = runTest(dispatcher) {
        val asking = listOf(message("m2", "assistant", "Xoa Luong?", "2026-10-26T10:00:01Z").copy(ask = deleteAsk))
        // A refusal that takes the same branch as invalid_answer (withdrawn, error row): only the code tells them apart.
        val api = StaleAskChatApi(ApiException(ApiError("validation_error"), 422), asking, asking)
        val vm = ChatViewModel(api)
        vm.loadConversation("c1")
        advanceUntilIdle()

        vm.answer("m2", listOf("Xoa"), listOf("tok"))
        advanceUntilIdle()

        assertEquals(listOf("c1"), api.reads)
        assertNotNull(vm.state.value.error)
    }

    @Test
    fun `a reopened conversation brings back an ask, its answer and its waiting steps`() = runTest(dispatcher) {
        val api = FakeChatApi(
            transcripts = mapOf(
                "c1" to listOf(
                    message("m1", "user", "xoa luong", "2026-10-26T10:00:00Z"),
                    message("m2", "assistant", "Xoa Luong?", "2026-10-26T10:00:01Z").copy(
                        toolCalls = listOf(ToolCallOut(tool = "expenses.income_delete", ok = false)),
                        ask = deleteAsk,
                    ),
                    message("m3", "user", "Xoa", "2026-10-26T10:00:05Z").copy(
                        answer = ChatAnswer(to = "m2", propertyValues = listOf("tok")),
                    ),
                ),
            ),
        )
        val vm = ChatViewModel(api)

        vm.loadConversation("c1")
        advanceUntilIdle()

        val (_, asking, answering) = vm.state.value.messages
        assertEquals(deleteAsk, asking.ask)
        assertEquals(listOf(ToolStep("expenses.income_delete", waiting = true)), asking.steps)
        assertEquals(ChatAnswer(to = "m2", propertyValues = listOf("tok")), answering.answer)
    }

    @Test
    fun `a turn that ended on a question leaves its unresolved steps waiting, its finished ones as they were`() {
        val steps = listOf(ToolStep("a"), ToolStep("b", ok = true), ToolStep("c", missed = true))

        val asked = failUnresolvedSteps(steps, asked = true)

        assertEquals(
            listOf(ToolStep("a", waiting = true), ToolStep("b", ok = true), ToolStep("c", waiting = true)),
            asked,
        )
        // Waiting is settled: ending the turn again does not turn it red.
        assertEquals(asked, failUnresolvedSteps(asked))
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
