package com.superin.app.chat

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.app.R
import com.superin.platform.sdk.ApiException
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.generated.ChatEvent
import com.superin.platform.sdk.generated.ConversationOut
import com.superin.platform.sdk.generated.ConversationPage
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.toUserMessage
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.failing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import java.util.UUID

/**
 * One tool call inside a turn, as the transcript shows it.
 *
 * `ok == null` means the call is still running: the stream sends `tool_started`
 * and `tool_finished` as a pair, and everything between them is time the user is
 * watching. [elapsedMs] is the client's own measurement of that gap — the server
 * sends no timing, so nothing here claims to be a server-side duration.
 *
 * [tool] is the raw tool name (`todo_add`). The stream sends an identifier and
 * this app has no catalogue of prose names for tools, so the screen frames the
 * identifier rather than inventing a sentence for it.
 */
@Immutable
data class ToolStep(
    val tool: String,
    val ok: Boolean? = null,
    val elapsedMs: Long? = null,
)

/**
 * Resolves the oldest still-running call of [tool], leaving every other step alone.
 *
 * Matched by name and by "still running" rather than just taking the last step,
 * so a turn that interleaves two different tools cannot resolve the wrong one.
 * Pure and top-level for the same reason as [joinReplyChunk]: it is the kind of
 * rule that is easy to get subtly wrong and impossible to see going wrong.
 */
fun resolveStep(steps: List<ToolStep>, tool: String, ok: Boolean, elapsedMs: Long?): List<ToolStep> {
    val index = steps.indexOfFirst { it.tool == tool && it.ok == null }
    if (index < 0) return steps
    return steps.mapIndexed { i, step ->
        if (i == index) step.copy(ok = ok, elapsedMs = elapsedMs) else step
    }
}

/**
 * Marks every still-running step failed, for a turn that ended without resolving them.
 *
 * A stream can die between `tool_started` and `tool_finished`. Without this the
 * screen keeps a spinner turning for a call that will never report — a spinner
 * that lies is worse than an error that does not.
 */
fun failUnresolvedSteps(steps: List<ToolStep>): List<ToolStep> =
    steps.map { if (it.ok == null) it.copy(ok = false) else it }

/**
 * The display name of the app a tool belongs to, or the raw tool name when no app claims it.
 *
 * A plugin's tool is named `<app_id>.<verb>` (README "Tên tool không được chứa dấu chấm trên
 * wire"), so the prefix names the app and the Store catalogue the chat screen already receives
 * supplies its name. Both spellings are matched because both reach this function: the readable
 * `todo.list` is what `_tool_name` resolves for a tool it can find, and the wire form
 * `todo__list` is what it falls back to for one it cannot.
 *
 * Matched with `startsWith("<id><sep>")` rather than `substringBefore('.')`: an app id may
 * itself contain the separator, and the prefix test stays right when it does. It also keeps
 * `todolist.add` from being read as the `todo` app's.
 *
 * Falling back to the identifier is the honest answer, not a placeholder: a shell tool belongs
 * to no app at all, and a catalogue that has not loaded yet knows no names.
 */
fun appNameForTool(tool: String, apps: List<StoreAppOut>): String =
    apps.firstOrNull { tool.startsWith("${it.id}.") || tool.startsWith("${it.id}__") }?.name ?: tool

/**
 * The client-measured time a trace's resolved calls took, or null while none has resolved.
 *
 * Null rather than 0: "nothing has come back yet" and "the calls took no time" are different
 * facts, and the trace header omits its elapsed clause entirely for the first rather than
 * printing `0 ms`. A step the turn abandoned ([failUnresolvedSteps]) resolves without an
 * elapsed time and so contributes nothing here, which is the same rule.
 */
fun elapsedTotalMs(steps: List<ToolStep>): Long? = steps.mapNotNull { it.elapsedMs }.takeIf { it.isNotEmpty() }?.sum()

/**
 * One bubble in the chat transcript.
 *
 * Marked [Immutable] even though nothing forces it. `kotlin.collections.List` is
 * inferred unstable, but that no longer costs skippability: strong skipping is
 * default-on from Kotlin 2.0.20 and its feature flag is deprecated for removal in
 * 2.5, so an unstable parameter is skipped on instance equality anyway. The old
 * remedy — `kotlinx.collections.immutable.ImmutableList` — is therefore not a
 * dependency this project wants rather than one it merely lacks, and [ChatCard] is
 * generated (platform-sdk/generated) so it could not carry the annotation either.
 *
 * What the annotation buys is the stronger promise: structural rather than instance
 * equality, so a rebuilt-but-equal bubble also skips. Every mutation in this file
 * replaces the list (`+`, `map { ... m.copy(...) }`) instead of mutating one
 * in place, so the contract is actually kept, not just asserted.
 */
@Immutable
data class ChatMessage(
    val text: String,
    val fromUser: Boolean,
    val id: String? = null,
    val displayKey: String = id ?: UUID.randomUUID().toString(),
    val cards: List<ChatCard> = emptyList(),
    val steps: List<ToolStep> = emptyList(),
    /**
     * When this bubble happened.
     *
     * The default is the client's clock, which is right for a bubble created live in
     * this session and wrong for every other one. A bubble loaded from history takes
     * [com.superin.platform.sdk.generated.MessageOut.createdAt] instead — the server's
     * own stamp, through [serverTimeMillis] — because "when the transcript was fetched"
     * is not when the message was sent.
     */
    val at: Long = System.currentTimeMillis(),
)

/**
 * A server timestamp (`created_at` / `updated_at`) as epoch milliseconds.
 *
 * [java.time.OffsetDateTime], not `Instant.parse`: the backend's `UtcMillis` fields
 * serialize with an explicit `+00:00` offset (server/sdk/datetime_utils.py), and API 26's
 * `Instant.parse` accepts only the `Z` spelling of the same instant.
 *
 * Deliberately strict, with no fallback. A value this cannot parse is our own backend
 * breaking its own contract, and every alternative lies: `now()` re-stamps history with
 * the moment it was fetched — the exact bug this function exists to prevent — and epoch 0
 * dates every bubble 1970.
 *
 * The throw is safe because every caller is inside a load's `try`: a malformed stamp fails
 * the request that carried it, which is a state the sheet already renders. Nothing parses
 * a server string during composition, where a throw would take the screen down.
 */
fun serverTimeMillis(iso: String): Long = OffsetDateTime.parse(iso).toInstant().toEpochMilli()

/**
 * One row of the history sheet.
 *
 * A UI type rather than the generated [ConversationOut] it is built from, for the same
 * boundary rule the transcript follows: the server's `updated_at` is a string, and parsing
 * it belongs where a bad value can be reported — inside [ChatViewModel.openHistory]'s
 * `try` — not in the composable that draws the row. [title] stays nullable because that is
 * a real fact about a conversation, not a parsing problem; the sheet renders a placeholder.
 */
@Immutable
data class ConversationRow(
    val id: String,
    val title: String?,
    val updatedAtMillis: Long,
)

private fun ConversationPage.rows(): List<ConversationRow> =
    items.map { ConversationRow(it.id, it.title, serverTimeMillis(it.updatedAt)) }

/**
 * @param nextCursor cursor for the next page, or null when the server has no more.
 *   Inside the payload for the same reason the Store's `pending` is: the sheet needs
 *   the rows and the cursor to agree, and one value is what promises it.
 */
data class ChatHistoryContent(val items: List<ConversationRow>, val nextCursor: String? = null)

/**
 * Maps a chat stream's terminal `error` event code to a user-facing message.
 *
 * Kept separate from [toUserMessage]: a stream error code is `server/agent`'s
 * own small vocabulary, not the HTTP `ApiError.code` toUserMessage branches
 * on, and the two must not collide by coincidence. Lives here in `:app`
 * rather than `:platform-sdk` because the messages it reaches for are
 * chat-specific — the `chat_error_*` resources, unprefixed because they belong
 * to the shell, where `:platform-sdk` resources all carry `superin_` to avoid
 * colliding with a shell or plugin resource. The fallback is the SDK's
 * `superin_error_server_down`, since "the server is having trouble" is not a
 * chat-specific thing to say.
 */
private fun chatErrorMessage(code: String?): UserMessage = when (code) {
    "llm_unavailable" -> UserMessage(R.string.chat_error_llm_unavailable)
    "conversation_not_found" -> UserMessage(R.string.chat_error_conversation_gone)
    // run_turn's UsageLimitExceeded handler (server/agent/loop.py) -- the round
    // cap tripped because the model never stopped calling tools. Distinct from
    // a model/provider failure.
    "turn_limit_exceeded" -> UserMessage(R.string.chat_error_too_many_steps)
    // run_turn's post-stream persistence except block (server/agent/loop.py) --
    // the reply already streamed to this client, but the DB write that saves
    // it to history then failed. The user must be told the reply is NOT in
    // their history, not left to assume it saved.
    "turn_persist_failed" -> UserMessage(R.string.chat_error_not_saved)
    // `internal_error` is deliberately absent: run_turn's setup failure has nothing
    // more useful to tell the user than the fallback already says, and an arm
    // identical to `else` is dead code. The decision is recorded where it can be
    // checked -- GENERICALLY_RENDERED_STREAM_CODES in test_error_codes.py -- so a
    // NEW stream code still cannot reach the fallback unnoticed.
    else -> UserMessage(com.superin.platform.sdk.R.string.superin_error_server_down)
}

/**
 * Appends one streamed reply chunk to what the bubble already holds.
 *
 * A blank line between chunks, not bare concatenation: the backend emits one
 * `text` event per model ROUND (`server/agent/loop.py` streams whole responses,
 * not token deltas), so a turn that calls a tool arrives as two complete
 * sentences. Gluing them produced "…vào danh sách.Đã thêm việc…" on the first
 * real end-to-end run. A blank line is also a Markdown paragraph break, which
 * is what the bubble renders.
 *
 * Pure and top-level so the rule is testable — the composable and the collector
 * are both places this project has already shipped invisible bugs into.
 * If token-level streaming is ever added upstream, this becomes plain
 * concatenation again and its tests will say so.
 */
fun joinReplyChunk(existing: String, chunk: String): String = when {
    existing.isEmpty() -> chunk
    chunk.isEmpty() -> existing
    else -> "$existing\n\n$chunk"
}

/**
 * Everything the chat screen renders, in one value.
 *
 * This replaced four independent [StateFlow]s. Each of those emitted on its own, so a
 * recomposition could legitimately observe a combination the ViewModel never intends —
 * `streaming = true` alongside a `quotaExhausted` that the same `send` was in the middle
 * of clearing. One emission per change makes every render a consistent snapshot, and a
 * screen redesign can add a field here without widening the ViewModel's public surface
 * again.
 *
 * Defaults on every property so the initial state is `ChatUiState()` and no caller has
 * to restate "empty transcript, nothing in flight, no error".
 */
@Immutable
data class ChatUiState(
    val messages: List<ChatMessage> = emptyList(),
    val streaming: Boolean = false,
    val error: UserMessage? = null,
    /** Separate from [error]: an exhausted plan is a paywall, not a failure. */
    val quotaExhausted: Boolean = false,
    /**
     * When the exhausted allowance comes back, epoch millis, as the refusal said -- or null
     * when it did not say, or said it in a shape that does not parse: the paywall still
     * shows, just without a date.
     */
    val quotaResetsAt: Long? = null,
    /**
     * The history sheet, or null while it is closed.
     *
     * Here rather than in a StateFlow of its own for the reason this class exists at all:
     * loading a conversation replaces [messages] *and* dismisses the sheet, and as two
     * flows nothing in the types would stop a recomposition observing the new transcript
     * under the old sheet, or the reverse. One emission makes that combination
     * unrepresentable. It also keeps [streaming] — which both top-bar actions read to
     * disable themselves — in the same snapshot as the sheet those actions open.
     */
    val history: ScreenState<ChatHistoryContent>? = null,
    /** Cursor for older messages in the active transcript. */
    val messageCursor: String? = null,
    val loadingOlderMessages: Boolean = false,
    /** Set when another screen asks for the composer's focus; the chat screen clears it once it has. */
    val focusComposer: Boolean = false,
)

class ChatViewModel(
    private val api: ChatApi,
    // Injected so a test can pin both the message stamp and a tool's elapsed
    // time; production always passes the real clock.
    private val now: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    private var conversationId: String? = null
    private var conversationGeneration = 0

    fun send(text: String) {
        // One turn at a time: a second stream would interleave its deltas
        // into the same reply bubble.
        if (_state.value.streaming || text.isBlank()) return

        // The server is the only authority on quota. Clearing quotaExhausted here
        // is what keeps the client's copy a cache of the server's last answer rather than
        // a lock -- a retry (or a mid-session upgrade) reaches the server again, and a
        // still-exhausted quota just re-sets it one round trip later, which is the
        // correct cost. Both it and `error` clear in the same emission that starts the
        // turn, so the screen never shows last turn's failure under this turn's spinner.
        _state.update {
            it.copy(
                messages = it.messages + ChatMessage(text.trim(), fromUser = true, at = now()),
                streaming = true,
                error = null,
                quotaExhausted = false,
                quotaResetsAt = null,
            )
        }

        viewModelScope.launch {
            // The reply is appended as one message whose text grows, so the
            // UI shows a single bubble filling in rather than one per token.
            // ponytail: every text/card event rebuilds the whole message list via
            // map, so a long conversation costs O(n^2) over the session.
            // Left as-is: the backend emits one full model response per `text`
            // event, not per token (see `_stream` in server/agent/loop.py), so a
            // turn does a handful of rebuilds, not hundreds -- not worth an
            // id-keyed map (or holding the streaming reply outside the list)
            // unless a real conversation length makes it show up.
            // The bubble's own [ChatMessage.displayKey], not its index. `loadOlderMessages`
            // prepends a whole page to the same list, so every index after it shifts --
            // and the next `text` event of a turn already in flight would then rewrite
            // somebody else's message. An identity the list cannot renumber is the fix;
            // it also survives any other prepend the transcript grows later.
            var replyKey: String? = null
            // Belongs to the turn, not the ViewModel: one start time per tool
            // name, keyed by name because tool_finished carries no call id.
            val startedAt = mutableMapOf<String, Long>()
            try {
                api.send(text.trim(), conversationId).collect { event ->
                    // Exhaustive on purpose, no `else`: ChatApi already skips (runCatching)
                    // any event whose type this build's enum doesn't decode, so an unknown
                    // type never reaches here. A regenerated ChatEvent.Type with a new value
                    // should fail this build, not silently drop the case.
                    when (event.type) {
                        ChatEvent.Type.text -> {
                            val key = ensureReplyBubble(replyKey).also { replyKey = it }
                            // Blank line between chunks, not bare concatenation --
                            // see joinReplyChunk for why the backend makes that the
                            // right join.
                            updateReply(key) { m ->
                                m.copy(text = joinReplyChunk(m.text, event.text.orEmpty()))
                            }
                        }
                        ChatEvent.Type.card -> {
                            val card = event.card ?: return@collect
                            updateReply(ensureReplyBubble(replyKey).also { replyKey = it }) { m ->
                                m.copy(cards = m.cards + card)
                            }
                        }
                        ChatEvent.Type.done -> conversationId = event.conversationId ?: conversationId
                        ChatEvent.Type.error ->
                            _state.update { it.copy(error = chatErrorMessage(event.errorCode)) }
                        ChatEvent.Type.tool_started -> {
                            val tool = event.tool ?: return@collect
                            val key = ensureReplyBubble(replyKey).also { replyKey = it }
                            // ponytail: one start time per tool name, so two
                            // overlapping calls to the SAME tool would collide.
                            // The agent loop calls tools one at a time
                            // (server/agent/loop.py), so today they cannot
                            // overlap; make this a per-call id if it ever runs
                            // them in parallel.
                            startedAt[tool] = now()
                            updateReply(key) { m -> m.copy(steps = m.steps + ToolStep(tool)) }
                        }
                        ChatEvent.Type.tool_finished -> {
                            val tool = event.tool ?: return@collect
                            val key = replyKey ?: return@collect
                            val elapsed = startedAt.remove(tool)?.let { now() - it }
                            updateReply(key) { m ->
                                m.copy(steps = resolveStep(m.steps, tool, event.ok ?: false, elapsed))
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // ChatStreamTruncatedException (a dropped connection) falls
                // into the `else` branch below exactly like any other
                // non-ApiException failure: it is neither an ApiException
                // nor a SerializationException, so toUserMessage() gives it
                // the generic "connection error" message rather than
                // conflating it with a genuine internal_error.
                if (e is ApiException && e.error.code == "quota_exceeded") {
                    val resetsAt = e.error.paramString("resets_at")?.let {
                        try {
                            serverTimeMillis(it)
                        } catch (_: DateTimeParseException) {
                            null
                        }
                    }
                    _state.update { it.copy(quotaExhausted = true, quotaResetsAt = resetsAt) }
                } else {
                    _state.update { it.copy(error = e.toUserMessage()) }
                }
            } finally {
                val unresolvedIn = replyKey
                _state.update { current ->
                    current.copy(
                        streaming = false,
                        messages = if (unresolvedIn == null) {
                            current.messages
                        } else {
                            current.messages.map { m ->
                                if (m.displayKey == unresolvedIn) m.copy(steps = failUnresolvedSteps(m.steps)) else m
                            }
                        },
                    )
                }
            }
        }
    }

    /**
     * Opens the history sheet on its first page.
     *
     * Also the retry path out of [ScreenState.Error]: a retry is a first load that
     * happens to be the second attempt, so it needs no entry point of its own.
     */
    fun openHistory() {
        _state.update { it.copy(history = ScreenState.Loading) }
        viewModelScope.launch {
            val loaded = try {
                api.conversations().let { ScreenState.Data(ChatHistoryContent(it.rows(), it.nextCursor)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // ScreenState.Error directly, not failing(): this always starts from
                // Loading, so there is never standing content to keep -- failing()
                // would read as though there might be.
                ScreenState.Error(e.toUserMessage())
            }
            _state.update { it.copy(history = loaded) }
        }
    }

    fun closeHistory() {
        _state.update { it.copy(history = null) }
    }

    /**
     * Appends the next page of conversations.
     *
     * By cursor, not page number, and de-duplicated by id exactly as
     * `TodoViewModel.loadMore` does it: two taps a frame apart otherwise append the same
     * page twice. Re-reading the state inside `update` rather than trusting the value
     * read before the request is what makes that guard hold.
     */
    fun loadMoreHistory() {
        val cursor = (_state.value.history as? ScreenState.Data)?.value?.nextCursor ?: return
        viewModelScope.launch {
            try {
                val page = api.conversations(cursor = cursor)
                // Parsed out here, not inside `update`: its lambda runs in a CAS retry
                // loop, and a throw belongs to this `try`, not to a retry.
                val fetched = page.rows()
                _state.update { state ->
                    val data = state.history as? ScreenState.Data ?: return@update state
                    val known = data.value.items.mapTo(mutableSetOf()) { it.id }
                    state.copy(
                        history = ScreenState.Data(
                            ChatHistoryContent(
                                items = data.value.items + fetched.filterNot { it.id in known },
                                nextCursor = page.nextCursor,
                            ),
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // failing(), not ScreenState.Error: this failure is over rows already
                // standing, and blanking them here is the bug this migration fixes.
                showHistoryError(e)
            }
        }
    }

    /**
     * Deletes one conversation from the history sheet.
     *
     * Gone-elsewhere counts as done: the user wanted it gone and it is. The conversation on
     * screen is forgotten when it is the one deleted, so the next turn cannot be sent into
     * an id the server no longer has.
     */
    fun deleteConversation(id: String) {
        viewModelScope.launch {
            try {
                api.deleteConversation(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!(e is ApiException && e.error.code == "conversation_not_found")) {
                    showHistoryError(e)
                    return@launch
                }
            }
            _state.update { state ->
                val data = state.history as? ScreenState.Data ?: return@update state
                state.copy(
                    history = data.copy(
                        value = data.value.copy(
                            items = data.value.items.filterNot {
                                it.id == id
                            },
                        ),
                    ),
                )
            }
            if (conversationId == id) newConversation()
        }
    }

    /**
     * Replaces the transcript with a stored conversation and adopts its id for the next turn.
     *
     * The adoption goes through the same [conversationId] the `done` event writes, so
     * there is one answer to "which conversation is this" rather than two that can drift.
     */
    fun loadConversation(id: String) {
        val generation = ++conversationGeneration
        _state.update { it.copy(loadingOlderMessages = false) }
        viewModelScope.launch {
            try {
                val page = api.messages(id)
                val loaded = page.items.map { message ->
                    ChatMessage(
                        text = message.content,
                        // Only "user" is the user's side. The server's role vocabulary is
                        // wider than this screen's two sides, and anything that is not the
                        // user speaking is something the assistant put in the transcript.
                        fromUser = message.role == "user",
                        id = message.id,
                        // The server's own stamp, never the client clock -- see ChatMessage.at.
                        at = serverTimeMillis(message.createdAt),
                    )
                }
                if (conversationGeneration != generation) return@launch
                conversationId = id
                _state.update {
                    it.copy(
                        messages = loaded,
                        error = null,
                        history = null,
                        messageCursor = page.nextCursor,
                        loadingOlderMessages = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The transcript on screen is left exactly as it was. A conversation
                // deleted from another device answers 404 here, which is a normal
                // outcome, not a reason to blank what the user is reading.
                if (conversationGeneration == generation) showHistoryError(e)
            }
        }
    }

    /** Prepends one older page while preserving messages already received live. */
    fun loadOlderMessages() {
        val id = conversationId ?: return
        val cursor = _state.value.messageCursor ?: return
        if (_state.value.loadingOlderMessages) return
        val generation = conversationGeneration
        _state.update { it.copy(loadingOlderMessages = true) }
        viewModelScope.launch {
            try {
                val page = api.messages(id, cursor = cursor)
                val fetched = page.items.map { message ->
                    ChatMessage(
                        text = message.content,
                        fromUser = message.role == "user",
                        id = message.id,
                        at = serverTimeMillis(message.createdAt),
                    )
                }
                // A conversation switch while this request was in flight must
                // not prepend one transcript into another.
                if (conversationId != id || conversationGeneration != generation) return@launch
                _state.update { state ->
                    val known = state.messages.mapNotNullTo(mutableSetOf()) { it.id }
                    state.copy(
                        messages = fetched.filterNot { it.id in known } + state.messages,
                        messageCursor = page.nextCursor,
                        loadingOlderMessages = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (conversationId == id && conversationGeneration == generation) {
                    _state.update { it.copy(error = e.toUserMessage(), loadingOlderMessages = false) }
                }
            }
        }
    }

    /**
     * Starts a fresh conversation.
     *
     * Sends nothing: `ChatRequest.conversation_id` is nullable, so the next [send] is what
     * creates one server-side. A no-op when there is neither a transcript to clear nor a
     * conversation to forget, so the action cannot manufacture a "change" out of nothing.
     */
    fun newConversation() {
        if (conversationId == null && _state.value.messages.isEmpty()) return
        conversationGeneration++
        conversationId = null
        _state.update {
            it.copy(messages = emptyList(), error = null, messageCursor = null, loadingOlderMessages = false)
        }
    }

    /**
     * Drops a failed turn's message when the screen that was showing it goes away.
     *
     * This ViewModel is Activity-scoped, which is what keeps a transcript alive across a tab
     * switch — but a failed turn is not the conversation, it is one visit's outcome. Left
     * standing it greets the next visit as though it had just happened, and because that row
     * is a live region it would say so out loud, over TalkBack's own tab-change announcement.
     *
     * [ChatUiState.quotaExhausted] is deliberately left alone for the opposite reason: a
     * plan's limit is not conversation state and does outlive the visit it was found in.
     */
    fun clearError() {
        _state.update { it.copy(error = null) }
    }

    /**
     * The plan changed -- a purchase verified -- so the exhausted row described the old one.
     * Cleared, not re-asked: the next send asks the server, and a wrong clear costs that one
     * round trip, the same cache rule [send] follows.
     */
    fun requestComposerFocus() {
        _state.update { it.copy(focusComposer = true) }
    }

    fun composerFocusHandled() {
        _state.update { it.copy(focusComposer = false) }
    }

    fun clearQuota() {
        _state.update { it.copy(quotaExhausted = false, quotaResetsAt = null) }
    }

    /**
     * Drops everything the account that just signed out left behind.
     *
     * This ViewModel is Activity-scoped (see `MainActivity`), which is what keeps a
     * transcript alive across a tab switch — and also across a sign-out, since the
     * shell is torn down but the Activity's ViewModelStore is not. Without this the
     * next account to sign in on the device would open the app on the previous one's
     * conversation.
     *
     * Not [newConversation]: that is a user action inside one account and deliberately
     * leaves [ChatUiState.quotaExhausted] standing, because a plan's limit is not
     * conversation state. Here every field goes, which is what `ChatUiState()` means.
     *
     * The turn in flight is cancelled rather than left to finish: its collector would
     * otherwise append the previous account's reply into the transcript this just
     * cleared. Cancellation lets the turn's `finally` run against the state published
     * here, where the reply bubble it would touch no longer exists. The scope's children
     * only -- `viewModelScope`'s own SupervisorJob survives for the next account -- and
     * cancelling all of them rather than tracking the turn in a field of its own is what
     * makes this and [StoreViewModel.signOut] one rule instead of two.
     */
    fun signOut() {
        viewModelScope.coroutineContext.cancelChildren()
        conversationGeneration++
        conversationId = null
        _state.value = ChatUiState()
    }

    /**
     * Surfaces a history failure inside the sheet, over the list rather than instead of it.
     *
     * `conversation_not_found` is mapped here rather than through [chatErrorMessage]: that
     * one is the *stream's* error vocabulary and this is an HTTP status, and the two are
     * kept apart on purpose. [toUserMessage] has no case for the code and would render
     * "server error (404)" for what is really "someone deleted this conversation elsewhere".
     */
    private fun showHistoryError(e: Exception) {
        val message = if (e is ApiException && e.error.code == "conversation_not_found") {
            UserMessage(R.string.chat_error_conversation_gone)
        } else {
            e.toUserMessage()
        }
        _state.update { state ->
            val history = state.history as? ScreenState.Data ?: return@update state
            state.copy(history = history.failing(message))
        }
    }

    /**
     * [ChatMessage.displayKey] of the bubble this turn's reply grows in, appending it on
     * first use.
     *
     * Returns the key rather than mutating a field: the caller's `replyKey` is a local in
     * the collector, and `text`, `card` and `tool_started` all need the same append-once
     * behaviour. Null means "not created yet".
     */
    private fun ensureReplyBubble(replyKey: String?): String {
        if (replyKey != null) return replyKey
        val bubble = ChatMessage("", fromUser = false, at = now())
        _state.update { it.copy(messages = it.messages + bubble) }
        return bubble.displayKey
    }

    /**
     * Rewrites the one bubble [replyKey] names, wherever the list has moved it to.
     *
     * A no-op when nothing matches, which is the right answer for every way the bubble
     * can legitimately be gone by the time a late event arrives: [signOut] and
     * [newConversation] both replace the transcript, and [loadConversation] does too.
     */
    private fun updateReply(replyKey: String, transform: (ChatMessage) -> ChatMessage) {
        _state.update { current ->
            current.copy(
                messages = current.messages.map { m ->
                    if (m.displayKey == replyKey) transform(m) else m
                },
            )
        }
    }
}
