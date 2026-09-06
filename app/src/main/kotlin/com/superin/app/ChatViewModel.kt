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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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
 * replaces the list (`+`, `mapIndexed { ... m.copy(...) }`) instead of mutating one
 * in place, so the contract is actually kept, not just asserted.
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
    // run_turn's setup except block: the turn failed before the model was even
    // asked. Named rather than left to `else` so server/tests/test_error_codes.py
    // can hold this list equal to what loop.py emits; the message is the same.
    // R here is com.superin.app's own generated R class (this file's package),
    // which has no superin_ prefixed entries -- those live in platform-sdk's R.
    "internal_error" -> UserMessage(com.superin.platform.sdk.R.string.superin_error_server_down)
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
)

class ChatViewModel(private val api: ChatApi) : ViewModel() {
    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    private var conversationId: String? = null

    fun send(text: String) {
        // One turn at a time: a second stream would interleave its deltas
        // into the same reply bubble.
        if (_state.value.streaming || text.isBlank()) return

        // R-T9a: the server is the only authority on quota. Clearing quotaExhausted here
        // is what keeps the client's copy a cache of the server's last answer rather than
        // a lock -- a retry (or a mid-session upgrade) reaches the server again, and a
        // still-exhausted quota just re-sets it one round trip later, which is the
        // correct cost. Both it and `error` clear in the same emission that starts the
        // turn, so the screen never shows last turn's failure under this turn's spinner.
        _state.update {
            it.copy(
                messages = it.messages + ChatMessage(text.trim(), fromUser = true),
                streaming = true,
                error = null,
                quotaExhausted = false,
            )
        }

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
                            replyIndex = ensureReplyBubble(replyIndex)
                            // Blank line between chunks, not bare concatenation --
                            // see joinReplyChunk for why the backend makes that the
                            // right join.
                            updateReply(replyIndex) { m ->
                                m.copy(text = joinReplyChunk(m.text, event.text.orEmpty()))
                            }
                        }
                        ChatEvent.Type.card -> {
                            val card = event.card ?: return@collect
                            replyIndex = ensureReplyBubble(replyIndex)
                            updateReply(replyIndex) { m -> m.copy(cards = m.cards + card) }
                        }
                        ChatEvent.Type.done -> conversationId = event.conversationId ?: conversationId
                        ChatEvent.Type.error ->
                            _state.update { it.copy(error = chatErrorMessage(event.errorCode)) }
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
                    _state.update { it.copy(quotaExhausted = true) }
                } else {
                    _state.update { it.copy(error = e.toUserMessage()) }
                }
            } finally {
                _state.update { it.copy(streaming = false) }
            }
        }
    }

    /**
     * Index of the bubble this turn's reply grows in, appending it on first use.
     *
     * Returns the index rather than mutating a field: the caller's `replyIndex` is a
     * local in the collector, and `text` and `card` events both need the same
     * append-once behaviour. -1 means "not created yet".
     */
    private fun ensureReplyBubble(replyIndex: Int): Int {
        if (replyIndex >= 0) return replyIndex
        _state.update { it.copy(messages = it.messages + ChatMessage("", fromUser = false)) }
        return _state.value.messages.lastIndex
    }

    private fun updateReply(replyIndex: Int, transform: (ChatMessage) -> ChatMessage) {
        _state.update { current ->
            current.copy(
                messages = current.messages.mapIndexed { i, m ->
                    if (i == replyIndex) transform(m) else m
                },
            )
        }
    }
}
