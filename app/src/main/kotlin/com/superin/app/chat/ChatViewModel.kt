package com.superin.app.chat

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.app.R
import com.superin.app.serverTimeMillis
import com.superin.platform.sdk.ApiException
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.ChatAnswer
import com.superin.platform.sdk.generated.ChatAsk
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.generated.ChatEvent
import com.superin.platform.sdk.generated.ConversationOut
import com.superin.platform.sdk.generated.ConversationPage
import com.superin.platform.sdk.generated.MessageOut
import com.superin.platform.sdk.generated.ReportRequest
import com.superin.platform.sdk.generated.ToolCallOut
import com.superin.platform.sdk.toUserMessage
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.failing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.format.DateTimeParseException
import java.util.UUID

/**
 * One tool call inside a turn, as the transcript shows it.
 *
 * `ok == null` means the call is still running: the stream sends `tool_started`
 * and `tool_finished` as a pair, and everything between them is time the user is
 * watching.
 *
 * [missed] marks a call that answered an error while its turn still streams (tool contract v2 §1.3). It keeps
 * `ok == null`, so the trace draws it running, never red: a later call of the same tool adopts the row
 * ([startStep]), and a row nothing adopted turns red when the turn ends ([failUnresolvedSteps]).
 *
 * [waiting] marks a step of a turn that ended on a question (chat-ask spec §2): the user's answer is what it waits
 * for, so it is neither running nor failed, and nothing resolves or adopts it.
 *
 * [tool] is the raw tool name (`todo.add`, `todo__add` on the wire); the screen labels it through [stepLabel],
 * so the user reads their own language, not the identifier.
 */
@Immutable
data class ToolStep(
    val tool: String,
    val ok: Boolean? = null,
    val missed: Boolean = false,
    val waiting: Boolean = false,
)

/**
 * A `tool_started`: the same tool's latest missed row becomes this call's row, running again in place, so a miss
 * and the call that corrects it are one row. Otherwise a running row is appended.
 *
 * In place, at the same index: the trace's rows animate exactly as before, with nothing appearing and vanishing.
 */
fun startStep(steps: List<ToolStep>, tool: String): List<ToolStep> {
    val index = steps.indexOfLast { it.tool == tool && it.missed }
    if (index < 0) return steps + ToolStep(tool)
    return steps.mapIndexed { i, step -> if (i == index) ToolStep(tool) else step }
}

/**
 * Resolves the oldest still-running call of [tool], leaving every other step alone.
 *
 * Matched by name and by "still running" rather than just taking the last step,
 * so a turn that interleaves two different tools cannot resolve the wrong one.
 * Pure and top-level for the same reason as [joinReplyChunk]: it is the kind of
 * rule that is easy to get subtly wrong and impossible to see going wrong.
 *
 * A failure becomes [ToolStep.missed], not red: the model may correct it with its next call.
 */
fun resolveStep(steps: List<ToolStep>, tool: String, ok: Boolean): List<ToolStep> {
    val index = steps.indexOfFirst { it.tool == tool && it.ok == null && !it.missed && !it.waiting }
    if (index < 0) return steps
    val resolved = if (ok) ToolStep(tool, ok = true) else ToolStep(tool, missed = true)
    return steps.mapIndexed { i, step -> if (i == index) resolved else step }
}

/**
 * Marks every step still running, or missed and never corrected, failed: the turn is over.
 *
 * A stream can die between `tool_started` and `tool_finished`. Without this the
 * screen keeps a spinner turning for a call that will never report — a spinner
 * that lies is worse than an error that does not. A miss nothing corrected (an
 * `ask_currency` the user still has to answer, a not_found the model gave up on)
 * turns red here too. A turn that ended on a question ([asked]) leaves them waiting instead (chat-ask spec §2),
 * and a waiting step stays waiting.
 */
fun failUnresolvedSteps(steps: List<ToolStep>, asked: Boolean = false): List<ToolStep> = steps.map {
    when {
        it.ok != null || it.waiting -> it
        asked -> ToolStep(it.tool, waiting = true)
        else -> ToolStep(it.tool, ok = false)
    }
}

/** A stored turn's calls replayed through the live rules, so a reopened conversation shows the rows it streamed. */
fun stepsOf(calls: List<ToolCallOut>, asked: Boolean = false): List<ToolStep> = failUnresolvedSteps(
    calls.fold(emptyList()) { steps, call -> resolveStep(startStep(steps, call.tool), call.tool, call.ok) },
    asked,
)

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
    /** Ids of apps the agent proposed installing in this turn (§2.7). */
    val suggestedApps: List<String> = emptyList(),
    /** Ids of apps the agent installed in this turn (`app_installed`), live or stored. */
    val installedApps: List<String> = emptyList(),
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
    /** The question this reply ended on (chat-ask spec §1.3), or null. */
    val ask: ChatAsk? = null,
    /** The tap this user message answered an ask with (spec §1.4); null for a typed message. */
    val answer: ChatAnswer? = null,
)

/** A stored message as the transcript shows it, cards and steps included (spec §8.2). */
internal fun MessageOut.toChatMessage(): ChatMessage = ChatMessage(
    text = content,
    // Only "user" is the user's side. The server's role vocabulary is
    // wider than this screen's two sides, and anything that is not the
    // user speaking is something the assistant put in the transcript.
    fromUser = role == "user",
    id = id,
    // The server's own stamp, never the client clock -- see ChatMessage.at.
    at = serverTimeMillis(createdAt),
    cards = cards.orEmpty(),
    steps = stepsOf(toolCalls.orEmpty(), asked = ask != null),
    suggestedApps = suggestedApps.orEmpty(),
    installedApps = installedApps.orEmpty(),
    ask = ask,
    answer = answer,
)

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
    // run_turn's _replay (server/agent/loop.py): this message's turn never stored an answer -- the
    // server went down mid-turn. Its tools may have run, so the user is told to look, not to resend.
    "turn_lost" -> UserMessage(R.string.chat_error_lost)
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
    /** [error] lost a turn's answer rather than refusing it: [ChatViewModel.retry] can fetch it. */
    val retryable: Boolean = false,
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
    /** A prompt another tab handed over, filled into an empty composer once (spec §4.1 *Try saying…*). */
    val prefill: String? = null,
    /** Suggestion cards the user waved off ("Not now") in this transcript. */
    val dismissedSuggestions: Set<String> = emptySet(),
    /** A one-off snackbar: a report's outcome. Cleared once shown. */
    val notice: UserMessage? = null,
)

/**
 * One user message's turn: its text, the key the server knows it by (the same on every retry, so
 * the server never runs it twice), the conversation it was sent into, and the reply bubble the
 * current attempt draws into. The conversation is the turn's own, not the screen's: a re-attach a
 * second after another conversation loaded must not carry the message into that one.
 */
private class Turn(
    val text: String,
    val key: String,
    val conversationId: String?,
    /**
     * Apps already announced on [ChatViewModel.appsInstalled] for this message, kept across a re-attach and a
     * [ChatViewModel.retry] (they share it): the server replays the turn's events into a fresh bubble, and the
     * store must hear each install once.
     */
    val announced: MutableSet<String> = mutableSetOf(),
    /** The tap this message answers an ask with (chat-ask spec §1.4), sent again on every attempt; null when typed. */
    val answer: ChatAnswer? = null,
    /** The user bubble's [ChatMessage.displayKey]: a refused answer takes it away, so its ask opens again. */
    val userKey: String? = null,
) {
    /**
     * The reply bubble's [ChatMessage.displayKey], not its index: `loadOlderMessages` prepends a
     * whole page to the same list, so every index after it shifts, and the next event of a turn
     * in flight would rewrite somebody else's message. Null until the first event draws it.
     */
    var replyKey: String? = null
}

/** How long a dropped stream waits before asking again: long enough for a network blip to pass. */
private const val REATTACH_DELAY_MS = 1_000L

class ChatViewModel(
    private val api: ChatApi,
    // Injected so a test can pin the message stamp; production always passes the real clock.
    private val now: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    /**
     * Each app id the agent installs, once, live only (never on a history load): the shell tells the Store so its
     * catalogue follows. A SharedFlow, not state: it is an event, and a re-subscribe must not replay it.
     */
    private val _appsInstalled = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val appsInstalled: SharedFlow<String> = _appsInstalled.asSharedFlow()

    private var conversationId: String? = null
    private var conversationGeneration = 0

    /** The turn whose answer was lost, for [retry]; null once retried or left. */
    private var failedTurn: Turn? = null

    fun send(text: String) {
        start(text, answer = null)
    }

    /**
     * Answers an ask (chat-ask spec §1.4): the labels, joined by ", ", are the message the user sees and sends;
     * [values] go as the answer to [to], the asking reply's stored id.
     */
    fun answer(to: String, labels: List<String>, values: List<String>) {
        if (labels.isEmpty() || values.isEmpty()) return
        start(labels.joinToString(", "), ChatAnswer(to = to, propertyValues = values))
    }

    private fun start(text: String, answer: ChatAnswer?) {
        // One turn at a time: a second stream would interleave its deltas
        // into the same reply bubble.
        if (_state.value.streaming || text.isBlank()) return
        val mine = ChatMessage(text.trim(), fromUser = true, at = now(), answer = answer)

        // The server is the only authority on quota. Clearing quotaExhausted here
        // is what keeps the client's copy a cache of the server's last answer rather than
        // a lock -- a retry (or a mid-session upgrade) reaches the server again, and a
        // still-exhausted quota just re-sets it one round trip later, which is the
        // correct cost. Both it and `error` clear in the same emission that starts the
        // turn, so the screen never shows last turn's failure under this turn's spinner.
        _state.update {
            it.copy(
                messages = it.messages + mine,
                streaming = true,
                error = null,
                retryable = false,
                quotaExhausted = false,
                quotaResetsAt = null,
            )
        }
        failedTurn = null
        runTurn(
            Turn(
                text.trim(),
                key = UUID.randomUUID().toString(),
                conversationId,
                answer = answer,
                userKey = mine.displayKey,
            ),
        )
    }

    /**
     * Sends the failed turn again under its own key. The server answers with the turn it already
     * ran, or runs it now if the message never reached it -- never twice. The user's bubble stays;
     * the failed reply goes, since the answer brings all of it again.
     */
    fun retry() {
        val turn = failedTurn ?: return
        if (_state.value.streaming) return
        failedTurn = null
        _state.update {
            it.copy(
                messages = it.messages.filterNot { m -> m.displayKey == turn.replyKey },
                streaming = true,
                error = null,
                retryable = false,
            )
        }
        runTurn(Turn(turn.text, turn.key, turn.conversationId, turn.announced, turn.answer, turn.userKey))
    }

    private fun runTurn(turn: Turn) {
        viewModelScope.launch {
            // Activity can load another conversation while this turn streams. A turn that
            // outlived its conversation must write nothing into the one now on screen; the
            // `finally` below is deliberately not gated, so `streaming` still clears when it ends.
            val generation = conversationGeneration
            try {
                try {
                    stream(turn, generation)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // A refusal is the server's answer, not a lost one.
                    if (e is ApiException || conversationGeneration != generation) throw e
                    // The stream dropped, and the server carries on with the turn
                    // (server/agent/api.py): the same key again brings its answer, never a second
                    // run. Once, quietly; a second failure is the user's to retry.
                    dropReply(turn)
                    delay(REATTACH_DELAY_MS)
                    stream(turn, generation)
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
                if (conversationGeneration != generation) {
                    // stale turn: its failure belongs to a conversation the user left
                } else if (e is ApiException && e.error.code == "quota_exceeded") {
                    withdrawAnswer(turn)
                    val resetsAt = e.error.paramString("resets_at")?.let {
                        try {
                            serverTimeMillis(it)
                        } catch (_: DateTimeParseException) {
                            null
                        }
                    }
                    _state.update { it.copy(quotaExhausted = true, quotaResetsAt = resetsAt) }
                } else {
                    // Only a lost answer is worth the same key again: a refusal would refuse again.
                    val lost = e !is ApiException
                    if (lost) failedTurn = turn else withdrawAnswer(turn)
                    _state.update { it.copy(error = e.toUserMessage(), retryable = lost) }
                    // A stale ask (answered on another device, or a later reply superseded it): the server's
                    // transcript closes it.
                    val staleIn = turn.conversationId
                    if (e is ApiException && e.error.code == "invalid_answer" && staleIn != null) {
                        reloadMessages(staleIn, generation)
                    }
                }
            } finally {
                val unresolvedIn = turn.replyKey
                _state.update { current ->
                    current.copy(
                        streaming = false,
                        messages = if (unresolvedIn == null) {
                            current.messages
                        } else {
                            current.messages.map { m ->
                                if (m.displayKey == unresolvedIn) {
                                    m.copy(steps = failUnresolvedSteps(m.steps, asked = m.ask != null))
                                } else {
                                    m
                                }
                            }
                        },
                    )
                }
            }
        }
    }

    /** One attempt at [turn]'s stream, written into its reply bubble. */
    private suspend fun stream(turn: Turn, generation: Int) {
        // The reply is appended as one message whose text grows, so the
        // UI shows a single bubble filling in rather than one per token.
        // ponytail: every text/card event rebuilds the whole message list via
        // map, so a long conversation costs O(n^2) over the session.
        // Left as-is: the backend emits one full model response per `text`
        // event, not per token (see `_stream` in server/agent/loop.py), so a
        // turn does a handful of rebuilds, not hundreds -- not worth an
        // id-keyed map (or holding the streaming reply outside the list)
        // unless a real conversation length makes it show up.
        api.send(turn.text, turn.conversationId, turn.key, turn.answer).collect { event ->
            if (conversationGeneration != generation) return@collect
            // Exhaustive on purpose, no `else`: ChatApi already skips (runCatching)
            // any event whose type this build's enum doesn't decode, so an unknown
            // type never reaches here. A regenerated ChatEvent.Type with a new value
            // should fail this build, not silently drop the case.
            when (event.type) {
                ChatEvent.Type.text -> {
                    // Blank line between chunks, not bare concatenation --
                    // see joinReplyChunk for why the backend makes that the
                    // right join.
                    updateReply(replyBubble(turn)) { m ->
                        m.copy(text = joinReplyChunk(m.text, event.text.orEmpty()))
                    }
                }
                ChatEvent.Type.card -> {
                    val card = event.card ?: return@collect
                    updateReply(replyBubble(turn)) { m -> m.copy(cards = m.cards + card) }
                }
                ChatEvent.Type.app_suggestion -> event.appId?.let { id ->
                    updateReply(replyBubble(turn)) { m ->
                        if (id in m.suggestedApps) m else m.copy(suggestedApps = m.suggestedApps + id)
                    }
                }
                ChatEvent.Type.app_installed -> event.appId?.let { id ->
                    updateReply(replyBubble(turn)) { m ->
                        if (id in m.installedApps) m else m.copy(installedApps = m.installedApps + id)
                    }
                    // From the turn's own set, outside the state update (which may re-run on a CAS retry).
                    if (turn.announced.add(id)) _appsInstalled.tryEmit(id)
                }
                ChatEvent.Type.done -> {
                    conversationId = event.conversationId ?: conversationId
                    // The stored reply's id: what a report of this bubble names, before any reload.
                    val messageId = event.messageId
                    val key = turn.replyKey
                    if (messageId != null && key != null) updateReply(key) { m -> m.copy(id = messageId) }
                }
                ChatEvent.Type.error ->
                    _state.update { it.copy(error = chatErrorMessage(event.errorCode)) }
                ChatEvent.Type.tool_started -> {
                    val tool = event.tool ?: return@collect
                    updateReply(replyBubble(turn)) { m -> m.copy(steps = startStep(m.steps, tool)) }
                }
                ChatEvent.Type.tool_finished -> {
                    val tool = event.tool ?: return@collect
                    val key = turn.replyKey ?: return@collect
                    updateReply(key) { m ->
                        m.copy(steps = resolveStep(m.steps, tool, event.ok ?: false))
                    }
                }
                ChatEvent.Type.ask -> {
                    val ask = event.ask ?: return@collect
                    updateReply(replyBubble(turn)) { m -> m.copy(ask = ask) }
                }
            }
        }
    }

    /**
     * A refused answer (a stale or spent ask, the quota) stored nothing, so its bubble goes: left standing, it would
     * draw the ask as answered and locked, and a delete would look confirmed. The ask opens again, and the error or
     * quota row says why. A lost answer keeps its bubble for Retry; a typed message keeps it too.
     */
    private fun withdrawAnswer(turn: Turn) {
        if (turn.answer == null) return
        _state.update { it.copy(messages = it.messages.filterNot { m -> m.displayKey == turn.userKey }) }
    }

    /**
     * Reads the open conversation's latest page again after an answer to a stale ask was refused, so the ask shows as
     * the server has it (closed or answered) instead of open for another tap that would be refused too. The refusal's
     * error row stays. Skipped when the user moved to another conversation or started a turn meanwhile.
     */
    private fun reloadMessages(id: String, generation: Int) {
        viewModelScope.launch {
            try {
                val page = api.messages(id)
                val loaded = page.items.map { it.toChatMessage() }
                if (conversationGeneration != generation || conversationId != id || _state.value.streaming) {
                    return@launch
                }
                _state.update {
                    it.copy(messages = loaded, messageCursor = page.nextCursor, loadingOlderMessages = false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The error row already says the answer was refused; the next load shows the ask as it stands.
            }
        }
    }

    /** Takes a lost attempt's half-drawn reply away; the next attempt draws all of it again. */
    private fun dropReply(turn: Turn) {
        val key = turn.replyKey ?: return
        turn.replyKey = null
        _state.update { it.copy(messages = it.messages.filterNot { m -> m.displayKey == key }) }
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
            // A sheet closed while the page was in flight stays closed.
            _state.update { if (it.history == null) it else it.copy(history = loaded) }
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
        // The sheet closes now, not on success: it exists only while `history` does, so a slow
        // load never leaves an invisible window eating the first tap. The rows are kept to put
        // back if the load fails, where the error line lives.
        val kept = _state.value.history as? ScreenState.Data
        _state.update { it.copy(loadingOlderMessages = false, history = null) }
        viewModelScope.launch {
            try {
                val page = api.messages(id)
                val loaded = page.items.map { it.toChatMessage() }
                if (conversationGeneration != generation) return@launch
                conversationId = id
                failedTurn = null
                _state.update {
                    it.copy(
                        messages = loaded,
                        error = null,
                        retryable = false,
                        history = null,
                        messageCursor = page.nextCursor,
                        loadingOlderMessages = false,
                        dismissedSuggestions = emptySet(),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The transcript on screen is left exactly as it was. A conversation
                // deleted from another device answers 404 here, which is a normal
                // outcome, not a reason to blank what the user is reading.
                if (conversationGeneration == generation) showHistoryError(e, fallback = kept, loadingId = id)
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
                val fetched = page.items.map { it.toChatMessage() }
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
        failedTurn = null
        _state.update {
            it.copy(
                messages = emptyList(),
                error = null,
                retryable = false,
                messageCursor = null,
                loadingOlderMessages = false,
                dismissedSuggestions = emptySet(),
            )
        }
    }

    fun dismissSuggestion(appId: String) {
        _state.update { it.copy(dismissedSuggestions = it.dismissedSuggestions + appId) }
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
        _state.update { it.copy(error = null, retryable = false) }
    }

    /** Reports an assistant reply (Play's AI-content policy); the outcome comes back as [ChatUiState.notice]. */
    fun report(messageId: String, reason: ReportRequest.Reason, note: String) {
        viewModelScope.launch {
            val notice = try {
                api.report(messageId, reason, note.trim().ifEmpty { null })
                UserMessage(R.string.chat_report_sent)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.toUserMessage()
            }
            _state.update { it.copy(notice = notice) }
        }
    }

    fun clearNotice() {
        _state.update { it.copy(notice = null) }
    }

    /** Asks the Chat screen to focus its composer once ("Ask Superin" from a plugin screen). */
    fun requestComposerFocus() {
        _state.update { it.copy(focusComposer = true) }
    }

    /**
     * A prompt from another tab ("Try saying…" on an app). [sendNow] sends it as a turn -- unless
     * one is already streaming, when [send] would drop it, so it waits in the composer instead.
     */
    fun requestPrompt(text: String, sendNow: Boolean) {
        if (sendNow && !_state.value.streaming) send(text) else _state.update { it.copy(prefill = text) }
    }

    /** The composer took the [ChatUiState.prefill]; the hand-over is spent. */
    fun consumePrefill() {
        _state.update { it.copy(prefill = null) }
    }

    /** The composer took the focus [requestComposerFocus] asked for; the request is spent. */
    fun composerFocusHandled() {
        _state.update { it.copy(focusComposer = false) }
    }

    /**
     * The plan changed -- a purchase verified -- so the exhausted row described the old one.
     * Cleared, not re-asked: the next send asks the server, and a wrong clear costs that one
     * round trip, the same cache rule [send] follows.
     */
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
        failedTurn = null
        _state.value = ChatUiState()
    }

    /**
     * Surfaces a history failure inside the sheet, over the list rather than instead of it.
     *
     * `conversation_not_found` is mapped here rather than through [chatErrorMessage]: that
     * one is the *stream's* error vocabulary and this is an HTTP status, and the two are
     * kept apart on purpose. [toUserMessage] has no case for the code and would render
     * "server error (404)" for what is really "someone deleted this conversation elsewhere".
     *
     * [fallback] is the rows to bring the sheet back with when it is closed: a failed
     * [loadConversation] closed it at the tap. [loadingId] is the conversation that load was
     * opening, else null.
     */
    private fun showHistoryError(
        e: Exception,
        fallback: ScreenState.Data<ChatHistoryContent>? = null,
        loadingId: String? = null,
    ) {
        val gone = e is ApiException && e.error.code == "conversation_not_found"
        val message = if (gone) UserMessage(R.string.chat_error_conversation_gone) else e.toUserMessage()
        _state.update { state ->
            // The sheet reopened since (current history) wins over the rows kept at the tap.
            val history = (state.history ?: fallback) as? ScreenState.Data
                // A load opened from Activity has no sheet to carry the line; the chat's own error row does.
                ?: return@update if (loadingId != null) state.copy(error = message) else state
            // A row the server no longer has leaves with its failed tap, or the next tap fails the same way.
            val rows = history.value.items.filterNot { gone && it.id == loadingId }
            state.copy(history = history.copy(value = history.value.copy(items = rows)).failing(message))
        }
    }

    /**
     * [ChatMessage.displayKey] of the bubble [turn]'s reply grows in, appending it on first use:
     * `text`, `card` and `tool_started` all need the same append-once behaviour.
     */
    private fun replyBubble(turn: Turn): String {
        turn.replyKey?.let { return it }
        val bubble = ChatMessage("", fromUser = false, at = now())
        _state.update { it.copy(messages = it.messages + bubble) }
        turn.replyKey = bubble.displayKey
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
