package com.superin.app.chat

import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.generated.ChatAnswer
import com.superin.platform.sdk.generated.ChatEvent
import com.superin.platform.sdk.generated.ChatRequest
import com.superin.platform.sdk.generated.ConversationPage
import com.superin.platform.sdk.generated.MessagePage
import com.superin.platform.sdk.generated.ReportRequest
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.accept
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.utils.io.LineEnding
import io.ktor.utils.io.readLine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.serialization.decodeFromString
import java.time.ZoneId

/**
 * Thrown when a `/v1/chat` SSE stream reaches EOF without either terminal event
 * (`done`/`error`). Per the wire contract the backend always sends exactly one
 * terminal event, so its absence means the connection was dropped
 * mid-turn, not that the assistant answered with nothing.
 *
 * Reported as a thrown exception rather than a synthesized `error` ChatEvent in the
 * flow: that is how [send] already reports the *other* stream-adjacent failure (a
 * pre-stream refusal surfaces as [com.superin.platform.sdk.ApiException]), and it
 * lets a ViewModel handle both with the one
 * `catch (e: CancellationException) { throw e } catch (e: Exception) { e.toUserMessage() }`
 * shape every ViewModel in this app already uses (see StoreViewModel, AuthViewModel) —
 * no new branch for "an error that arrived as data instead of as a throw."
 */
class ChatStreamTruncatedException : Exception("Chat stream ended before a done/error event")

interface ChatApi {
    /**
     * One chat turn. The flow completes when the server sends `done`; a refusal
     * before the stream opens (quota, auth, no model configured) is thrown as an
     * ApiException by PlatformHttp's response validator rather than arriving as an
     * event. A stream that ends without `done` or `error` throws
     * [ChatStreamTruncatedException].
     *
     * [clientMessageId] names the message, the same on every retry of it: the server runs a
     * message's turn once, and answers a retry by replaying it.
     *
     * [answer] is the tap that answers an ask (chat-ask spec §1.4), sent again on every retry; null for a typed
     * message, which then carries no `answer` at all.
     */
    fun send(
        message: String,
        conversationId: String?,
        clientMessageId: String? = null,
        answer: ChatAnswer? = null,
    ): Flow<ChatEvent>

    suspend fun conversations(cursor: String? = null, limit: Int? = null): ConversationPage

    suspend fun messages(conversationId: String, cursor: String? = null, limit: Int? = null): MessagePage

    suspend fun deleteConversation(conversationId: String)

    /** Flags an assistant reply for review. Idempotent: reporting it again is not an error. */
    suspend fun report(messageId: String, reason: ReportRequest.Reason, note: String?)
}

/**
 * [is24Hour] is the device's 12/24-hour setting, read per turn: the cards draw their times with it,
 * so the reply's clock times are asked to match.
 */
class ChatApiImpl(private val http: PlatformHttp, private val is24Hour: () -> Boolean) : ChatApi {
    private val client: HttpClient = http.client

    // Reads the SSE body by hand (a `data:` line per event, blank lines between) rather
    // than through ktor-client-core's own SSE plugin (`install(SSE)` / `client.sse {}`),
    // because the plugin cannot be tested here. It tags every request with
    // `SSECapability`, and `HttpClientEngine.checkExtensions` then requires the *engine*
    // to declare it; `MockEngine.supportedCapabilities` is
    // `HttpTimeout`/`WebSocket`/`WebSocketExtensions` and has never included SSE, in any
    // released version or in `main` (KTOR-8177, Submitted, no fix version). So this is
    // not a "bump Ktor and switch back" situation -- there is no version to bump to.
    //
    // The backend's contract keeps the by-hand version small rather than a partial
    // reimplementation of the plugin: one `data:` line per event (never multi-line --
    // `to_sse_data()` is a single-line `model_dump_json`), no `id:`/`retry:`/multi-field
    // events, and no reconnection -- every stream is one-shot.
    //
    // `channelFlow`, not `flow`: `HttpStatement.execute` runs its block inside
    // `BuildersKt.withContext(...)` (verified in the 3.5.2 bytecode --
    // `HttpStatement$execute$2$1` is the lambda handed to it), so an `emit()` from in
    // there is a "Flow invariant is violated" crash. `channelFlow`'s `send` is
    // context-agnostic by construction and survives whatever dispatcher Ktor picks.
    //
    // Do not expect the tests to defend this: MockEngine answers on whatever context the
    // test drives it with, so the suite stays green either way. It has to be checked by
    // reading Ktor, which is worth doing whenever Ktor moves.
    override fun send(
        message: String,
        conversationId: String?,
        clientMessageId: String?,
        answer: ChatAnswer?,
    ): Flow<ChatEvent> = channelFlow {
        // The loop deliberately reads on past a terminal event instead of breaking. The
        // contract only obliges the client to notice EOF *without* one, and breaking
        // early would race `execute`'s unconditional `rawContent.cancel()` against OkHttp
        // returning the connection to its pool -- forfeiting connection reuse on every turn
        // to guard against a backend misbehaviour that does not exist (`server/agent/api.py`
        // sends nothing after `done`/`error`).
        var sawTerminalEvent = false
        client.preparePost("/v1/chat") {
            accept(ContentType.Text.EventStream)
            setBody(
                ChatRequest(
                    message = message,
                    conversationId = conversationId,
                    timezone = ZoneId.systemDefault().id,
                    clock = if (is24Hour()) ChatRequest.Clock._24h else ChatRequest.Clock._12h,
                    clientMessageId = clientMessageId,
                    answer = answer,
                ),
            )
        }.execute { response ->
            // Named `body`, not `channel`: `send` below is ProducerScope's, and having a
            // local called `channel` next to it invites a misreading.
            val body = response.bodyAsChannel()
            while (true) {
                val line = body.readLine(LineEnding.Lenient) ?: break
                if (!line.startsWith("data:")) continue
                val data = line.removePrefix("data:").trim()
                // An event this app version does not understand is skipped, not
                // fatal: the backend may learn new event types before this build is
                // updated. ignoreUnknownKeys on PlatformJson covers new *fields*;
                // this covers a new `type` (an unrecognized enum value fails
                // decoding entirely, so the whole event -- not just the field --
                // is dropped).
                val event = runCatching {
                    http.json.decodeFromString<ChatEvent>(data)
                }.getOrNull() ?: continue
                if (event.type == ChatEvent.Type.done || event.type == ChatEvent.Type.error) {
                    sawTerminalEvent = true
                }
                send(event)
            }
        }
        if (!sawTerminalEvent) throw ChatStreamTruncatedException()
    }

    override suspend fun conversations(cursor: String?, limit: Int?): ConversationPage =
        client.get("/v1/conversations") {
            cursor?.let { parameter("cursor", it) }
            limit?.let { parameter("limit", it) }
        }.body()

    override suspend fun messages(conversationId: String, cursor: String?, limit: Int?): MessagePage =
        client.get("/v1/conversations/$conversationId/messages") {
            cursor?.let { parameter("cursor", it) }
            limit?.let { parameter("limit", it) }
        }.body()

    override suspend fun deleteConversation(conversationId: String) {
        client.delete("/v1/conversations/$conversationId")
    }

    override suspend fun report(messageId: String, reason: ReportRequest.Reason, note: String?) {
        client.post("/v1/chat/messages/$messageId/report") { setBody(ReportRequest(reason, note)) }
    }
}
