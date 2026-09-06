package com.superin.app

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.platform.sdk.ApiException
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.generated.ChatEvent
import com.superin.platform.sdk.toUserMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * One bubble in the chat transcript.
 *
 * Marked [Immutable] rather than left to the Compose compiler's structural
 * inference: [cards] is a plain `List<ChatCard>`, and `kotlin.collections.List`
 * is always treated as unstable regardless of its element type. The usual fix
 * is `kotlinx.collections.immutable.ImmutableList`, but that dependency is not
 * in this project's version catalog and this task needs no new one, and
 * [ChatCard] itself is generated (platform-sdk/generated) so it cannot carry
 * the annotation either. Marking this wrapper immutable instead is the
 * documented alternative for exactly this situation — every mutation in this
 * file replaces the list (`+`, `mapIndexed { ... m.copy(...) }`), never
 * mutates one in place, so the contract holds in practice.
 */
@Immutable
data class ChatMessage(
    val text: String,
    val fromUser: Boolean,
    val cards: List<ChatCard> = emptyList(),
)

/**
 * Maps a chat stream's terminal `error` event code to a user-facing message.
 *
 * Kept separate from [toUserMessage]: a stream error code is `server/agent`'s
 * own small vocabulary, not the HTTP `ApiError.code` toUserMessage branches
 * on, and the two must not collide by coincidence. Lives here in `:app`
 * rather than `:platform-sdk` because its strings are chat-specific and
 * unprefixed, like the rest of this feature's `chat_*` resources —
 * `:platform-sdk` resources all carry the `superin_` prefix (see
 * ErrorMessages.kt) to avoid colliding with a shell/plugin resource, and
 * `chat_error_*` deliberately does not since it belongs to the shell, not the
 * SDK.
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
    // R here is com.superin.app's own generated R class (this file's package),
    // which has no superin_ prefixed entries -- those live in platform-sdk's R.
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

class ChatViewModel(private val api: ChatApi) : ViewModel() {
    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _streaming = MutableStateFlow(false)
    val streaming: StateFlow<Boolean> = _streaming.asStateFlow()

    private val _error = MutableStateFlow<UserMessage?>(null)
    val error: StateFlow<UserMessage?> = _error.asStateFlow()

    /** Separate from [error]: an exhausted plan is a paywall, not a failure. */
    private val _quotaExhausted = MutableStateFlow(false)
    val quotaExhausted: StateFlow<Boolean> = _quotaExhausted.asStateFlow()

    private var conversationId: String? = null

    fun send(text: String) {
        // One turn at a time: a second stream would interleave its deltas
        // into the same reply bubble.
        if (_streaming.value || text.isBlank()) return
        _error.value = null
        // R-T9a: the server is the only authority on quota. This is a cache of its
        // last answer, not a lock -- clearing it here lets a retry (or a mid-session
        // upgrade) reach the server again; a still-exhausted quota just re-sets it
        // one round trip later, which is the correct cost.
        _quotaExhausted.value = false
        _streaming.value = true
        _messages.value = _messages.value + ChatMessage(text.trim(), fromUser = true)

        viewModelScope.launch {
            // The reply is appended as one message whose text grows, so the
            // UI shows a single bubble filling in rather than one per token.
            // ponytail: every text/card event rebuilds the whole message list via
            // mapIndexed, so a long conversation costs O(n^2) over the session.
            // Left as-is: the backend emits one full model response per `text`
            // event, not per token (see `_stream` in server/agent/loop.py), so a
            // turn does a handful of rebuilds, not hundreds -- not worth an
            // id-keyed map (or holding the streaming reply outside the list)
            // unless a real conversation length makes it show up.
            var replyIndex = -1
            try {
                api.send(text.trim(), conversationId).collect { event ->
                    when (event.type) {
                        ChatEvent.Type.text -> {
                            if (replyIndex < 0) {
                                _messages.value = _messages.value + ChatMessage("", fromUser = false)
                                replyIndex = _messages.value.lastIndex
                            }
                            // Blank line between chunks, not bare concatenation:
                            // the backend emits one `text` event per model
                            // ROUND (server/agent/loop.py streams whole
                            // responses, not token deltas), so a turn that
                            // calls a tool produces two complete sentences.
                            // Gluing them gave "…vào danh sách.Đã thêm việc…"
                            // on the first real end-to-end run. If token-level
                            // streaming is ever added upstream, this has to
                            // become plain concatenation again.
                            _messages.value = _messages.value.mapIndexed { i, m ->
                                if (i != replyIndex) {
                                    m
                                } else {
                                    m.copy(text = joinReplyChunk(m.text, event.text.orEmpty()))
                                }
                            }
                        }
                        ChatEvent.Type.card -> {
                            val card = event.card ?: return@collect
                            if (replyIndex < 0) {
                                _messages.value = _messages.value + ChatMessage("", fromUser = false)
                                replyIndex = _messages.value.lastIndex
                            }
                            _messages.value = _messages.value.mapIndexed { i, m ->
                                if (i == replyIndex) m.copy(cards = m.cards + card) else m
                            }
                        }
                        ChatEvent.Type.done -> conversationId = event.conversationId ?: conversationId
                        ChatEvent.Type.error -> _error.value = chatErrorMessage(event.errorCode)
                        // tool_started / tool_finished are progress signals the
                        // first version does not render; ignored, not an error,
                        // and grouped under `else` so a future event type this
                        // build doesn't know about is ignored the same way.
                        else -> Unit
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
                    _quotaExhausted.value = true
                } else {
                    _error.value = e.toUserMessage()
                }
            } finally {
                _streaming.value = false
            }
        }
    }
}
