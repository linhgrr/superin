package com.superin.app

import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.generated.ChatEvent
import com.superin.platform.sdk.generated.ChatRequest
import com.superin.platform.sdk.generated.ConversationPage
import com.superin.platform.sdk.generated.MessageOut
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.accept
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.utils.io.readUTF8Line
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.decodeFromString

/**
 * Thrown when a `/v1/chat` SSE stream reaches EOF without either terminal event
 * (`done`/`error`). Per the wire contract (Task 7, R-T7f) the backend always sends
 * exactly one terminal event, so its absence means the connection was dropped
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
     */
    fun send(message: String, conversationId: String?): Flow<ChatEvent>

    suspend fun conversations(cursor: String? = null, limit: Int? = null): ConversationPage

    suspend fun messages(conversationId: String): List<MessageOut>
}

class ChatApiImpl(private val http: PlatformHttp) : ChatApi {
    private val client: HttpClient = http.client

    // Reads the SSE body by hand (a `data:` line per event, blank lines between) rather
    // than through ktor-client-core's own SSE plugin (`install(SSE)` / `client.sse {}`):
    // that plugin unconditionally tags every request it sends with `SSECapability`, and
    // `HttpClientEngine.checkExtensions` then requires the *engine* to declare that same
    // capability -- MockEngine (a final class, fixed capability set) never does, so a
    // client built on the SSE plugin cannot be driven by this project's established
    // MockEngine test shape at all (a known Ktor gap: KTOR-3290, still open against
    // 3.0.3). This backend's contract makes the by-hand version small and correct rather
    // than a partial reimplementation of the plugin: one `data:` line per event (never
    // multi-line -- `to_sse_data()` is a single-line `model_dump_json`), no `id:`/`retry:`/
    // multi-field events, and no reconnection (every stream is one-shot, R-T7f).
    override fun send(message: String, conversationId: String?): Flow<ChatEvent> = flow {
        var sawTerminalEvent = false
        client.preparePost("/v1/chat") {
            accept(ContentType.Text.EventStream)
            setBody(ChatRequest(message = message, conversationId = conversationId))
        }.execute { response ->
            val channel = response.bodyAsChannel()
            while (true) {
                val line = channel.readUTF8Line() ?: break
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
                emit(event)
            }
        }
        if (!sawTerminalEvent) throw ChatStreamTruncatedException()
    }

    override suspend fun conversations(cursor: String?, limit: Int?): ConversationPage =
        client.get("/v1/conversations") {
            cursor?.let { parameter("cursor", it) }
            limit?.let { parameter("limit", it) }
        }.body()

    override suspend fun messages(conversationId: String): List<MessageOut> =
        client.get("/v1/conversations/$conversationId/messages").body()
}
