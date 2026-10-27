package com.superin.app.chat

import com.superin.app.JSON_HEADERS
import com.superin.platform.sdk.ApiException
import com.superin.platform.sdk.InMemoryTokenStore
import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.generated.ChatAnswer
import com.superin.platform.sdk.generated.ChatEvent
import com.superin.platform.sdk.generated.TokenPair
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.TimeZone

// Real serialization + real HTTP wire format through the real PlatformHttp/ChatApiImpl (see
// PlatformHttpTest.kt / ApiErrorTest.kt / StoreViewModelTest.kt for the same shape), not a
// hand-built stand-in. kotlin.test is deliberately not used here: it is not on this project's
// classpath in any module (see ApiErrorTest.kt) -- org.junit.Assert.assertThrows is the
// established way to capture a thrown exception's fields.
private val SSE_HEADERS = headersOf(HttpHeaders.ContentType, ContentType.Text.EventStream.toString())

private fun chatApi(
    body: String,
    status: HttpStatusCode = HttpStatusCode.OK,
    headers: Headers = SSE_HEADERS,
    is24Hour: () -> Boolean = { false },
    onRequest: (HttpRequestData) -> Unit = {},
): ChatApi = ChatApiImpl(
    PlatformHttp(
        baseUrl = "http://test",
        tokenStore = InMemoryTokenStore(TokenPair("test-access", "test-refresh")),
        engine = MockEngine { request ->
            onRequest(request)
            respond(body, status, headers)
        },
    ),
    is24Hour,
)

@OptIn(ExperimentalCoroutinesApi::class)
class ChatApiTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a chat request carries the message's key`() = runTest {
        val sent = mutableListOf<String>()
        val api = chatApi(
            body = """data: {"type":"done","message_id":"m","conversation_id":"c"}""" + "\n\n",
            onRequest = { request ->
                val body = (request.body as TextContent).text
                sent += Json.parseToJsonElement(body).jsonObject.getValue("client_message_id").jsonPrimitive.content
            },
        )

        api.send("hi", null, "k-1").toList()

        assertEquals(listOf("k-1"), sent)
    }

    @Test
    fun `each chat request carries the current system timezone`() = runTest {
        val originalTimezone = TimeZone.getDefault()
        val sentTimezones = mutableListOf<String>()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            val api = chatApi(
                body = """data: {"type":"done","message_id":"m","conversation_id":"c"}""" + "\n\n",
                onRequest = { request ->
                    val body = (request.body as TextContent).text
                    sentTimezones += Json.parseToJsonElement(body).jsonObject.getValue("timezone").jsonPrimitive.content
                },
            )

            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Ho_Chi_Minh"))
            api.send("first", null).toList()
            TimeZone.setDefault(TimeZone.getTimeZone("Europe/Berlin"))
            api.send("second", null).toList()

            assertEquals(listOf("Asia/Ho_Chi_Minh", "Europe/Berlin"), sentTimezones)
        } finally {
            TimeZone.setDefault(originalTimezone)
        }
    }

    @Test
    fun `each chat request carries the device 12 or 24 hour setting at send time`() = runTest {
        var is24Hour = false
        val sentClocks = mutableListOf<String>()
        val api = chatApi(
            body = """data: {"type":"done","message_id":"m","conversation_id":"c"}""" + "\n\n",
            onRequest = { request ->
                val body = (request.body as TextContent).text
                sentClocks += Json.parseToJsonElement(body).jsonObject.getValue("clock").jsonPrimitive.content
            },
            is24Hour = { is24Hour },
        )

        api.send("first", null).toList()
        is24Hour = true
        api.send("second", null).toList()

        assertEquals(listOf("12h", "24h"), sentClocks)
    }

    @Test
    fun `text events are emitted in order and the stream ends at done`() = runTest {
        val events = chatApi(
            """data: {"type":"text","text":"Xin "}""" + "\n\n" +
                """data: {"type":"text","text":"chào"}""" + "\n\n" +
                """data: {"type":"done","message_id":"m1","conversation_id":"c1"}""" + "\n\n",
        ).send("hi", null).toList()

        assertEquals(
            listOf("text", "text", "done"),
            events.map { it.type.value },
        )
        assertEquals(
            "Xin chào",
            events.filter { it.type == ChatEvent.Type.text }.joinToString("") { it.text!! },
        )
        assertEquals("m1", events.last().messageId)
        assertEquals("c1", events.last().conversationId)
    }

    @Test
    fun `a card event carries the app id so the client can route to it`() = runTest {
        val events = chatApi(
            """data: {"type":"card","card":{"app_id":"todo","title":"Mua sữa"}}""" + "\n\n" +
                """data: {"type":"done","message_id":"m","conversation_id":"c"}""" + "\n\n",
        ).send("x", null).toList()

        val card = events.first { it.type == ChatEvent.Type.card }.card!!
        assertEquals("todo", card.appId)
    }

    @Test
    fun `an unknown event type is skipped without breaking the stream`() = runTest {
        // Forward compatibility: a backend that learns a new event type must not
        // crash an older app -- the whole `data:` line fails to decode (an
        // unrecognized enum value), and that line is dropped, not the connection.
        val events = chatApi(
            """data: {"type":"something_new"}""" + "\n\n" +
                """data: {"type":"done","message_id":"m","conversation_id":"c"}""" + "\n\n",
        ).send("x", null).toList()

        assertEquals(listOf(ChatEvent.Type.done), events.map { it.type })
    }

    @Test
    fun `a 429 before the stream surfaces as an ApiException with the quota code`() {
        // The paywall path: the quota refusal is a normal JSON envelope (not SSE),
        // decided before the stream opens -- PlatformHttp's response validator
        // already turns it into an ApiException, and it must not be swallowed or
        // reinterpreted as a ChatEvent.
        val api = chatApi(
            """{"error":{"code":"quota_exceeded","params":{"limit":50}}}""",
            HttpStatusCode.TooManyRequests,
        )

        val thrown = assertThrows(ApiException::class.java) {
            runBlocking { api.send("x", null).toList() }
        }

        assertEquals("quota_exceeded", thrown.error.code)
        assertEquals(50, thrown.error.paramInt("limit"))
    }

    @Test
    fun `deleting a conversation issues DELETE and a 404 envelope surfaces as an ApiException`() {
        var seen: HttpRequestData? = null
        val api = chatApi(
            """{"error":{"code":"conversation_not_found"}}""",
            HttpStatusCode.NotFound,
            headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
        ) { seen = it }

        val thrown = assertThrows(ApiException::class.java) {
            runBlocking { api.deleteConversation("c1") }
        }

        assertEquals("conversation_not_found", thrown.error.code)
        assertEquals(HttpMethod.Delete, seen?.method)
        assertEquals("/v1/conversations/c1", seen?.url?.encodedPath)
    }

    @Test
    fun `a stream that ends without done or error throws instead of completing silently`() {
        // Wire contract: every stream ends with exactly one terminal event.
        // A dropped connection reaching EOF after only a partial event must not
        // look like the assistant answering with nothing.
        val api = chatApi(
            """data: {"type":"text","text":"partial"}""" + "\n\n",
        )

        assertThrows(ChatStreamTruncatedException::class.java) {
            runBlocking { api.send("x", null).toList() }
        }
    }

    @Test
    fun `a stream terminated by error is complete, not truncated`() = runTest {
        // `error` is a terminal event just as much as `done`, and every code path in
        // loop.py that ends a turn badly -- round cap, model failure, persistence failure --
        // ends it this way. Without this test, dropping `|| type == error` from the terminal
        // check leaves the whole suite green while every real failed turn gains a spurious
        // ChatStreamTruncatedException on top of the error the user should be shown.
        val events = chatApi(
            """data: {"type":"text","text":"partial"}""" + "\n\n" +
                """data: {"type":"error","error_code":"llm_unavailable"}""" + "\n\n",
        ).send("x", null).toList()

        assertEquals(listOf(ChatEvent.Type.text, ChatEvent.Type.error), events.map { it.type })
        assertEquals("llm_unavailable", events.last().errorCode)
    }

    @Test
    fun `a keep-alive comment line is skipped, not parsed as an event`() = runTest {
        // sse-starlette pings an idle stream with SSE comment lines while the model is
        // thinking. They are not `data:` lines and must never reach the decoder.
        val events = chatApi(
            ": ping - 2026-09-05 10:00:00" + "\n\n" +
                """data: {"type":"text","text":"hi"}""" + "\n\n" +
                ": ping - 2026-09-05 10:00:15" + "\n\n" +
                """data: {"type":"done","message_id":"m","conversation_id":"c"}""" + "\n\n",
        ).send("x", null).toList()

        assertEquals(listOf(ChatEvent.Type.text, ChatEvent.Type.done), events.map { it.type })
    }

    @Test
    fun `an event arriving after the terminal one does not turn the turn into a failure`() = runTest {
        // Pins the deliberate choice not to `break` at the terminal event (see ChatApi.kt):
        // the client reads to EOF, so a backend that wrongly kept talking after `done` is
        // tolerated rather than crashing the turn. The guarantee being locked in is "no
        // exception", not "the extra event is delivered" -- if a future version does break
        // early, this test must still pass.
        val events = chatApi(
            """data: {"type":"done","message_id":"m","conversation_id":"c"}""" + "\n\n" +
                """data: {"type":"text","text":"should not be here"}""" + "\n\n",
        ).send("x", null).toList()

        assertEquals(ChatEvent.Type.done, events.first { it.type == ChatEvent.Type.done }.type)
    }

    @Test
    fun `conversations sends cursor and limit as query params and decodes the page`() = runTest {
        var seenCursor: String? = null
        var seenLimit: String? = null
        val api = chatApi(
            body = """{"items":[{"id":"c1","created_at":"t1","updated_at":"t2","title":"Hi"}],"next_cursor":"n1"}""",
            headers = JSON_HEADERS,
            onRequest = { request ->
                seenCursor = request.url.parameters["cursor"]
                seenLimit = request.url.parameters["limit"]
            },
        )

        val page = api.conversations(cursor = "cur1", limit = 20)

        assertEquals("cur1", seenCursor)
        assertEquals("20", seenLimit)
        assertEquals("c1", page.items.single().id)
        assertEquals("n1", page.nextCursor)
    }

    @Test
    fun `messages decodes a bounded page for a conversation`() = runTest {
        var seenPath: String? = null
        val api = chatApi(
            body = """{"items":[{"id":"m1","role":"user","content":"hi","created_at":"t1"}],"next_cursor":"older"}""",
            headers = JSON_HEADERS,
            onRequest = { request -> seenPath = request.url.encodedPath },
        )

        val messages = api.messages("c1")

        assertEquals("/v1/conversations/c1/messages", seenPath)
        assertEquals("m1", messages.items.single().id)
        assertEquals("older", messages.nextCursor)
        assertTrue(messages.items.single().toolCalls.isNullOrEmpty())
    }

    @Test
    fun `an ask event decodes its question and options`() = runTest {
        val events = chatApi(
            """data: {"type":"ask","ask":{"question":"Xoa Luong?","options":[""" +
                """{"label":"Xoa","value":"tok","destructive":true},{"label":"Thoi","value":"keep"}]}}""" + "\n\n" +
                """data: {"type":"done","message_id":"m","conversation_id":"c"}""" + "\n\n",
        ).send("x", null).toList()

        val ask = events.first { it.type == ChatEvent.Type.ask }.ask!!
        assertEquals("Xoa Luong?", ask.question)
        assertEquals(listOf("tok" to true, "keep" to false), ask.options.map { it.value to (it.destructive == true) })
    }

    @Test
    fun `a chat request carries an answer only when there is one`() = runTest {
        val bodies = mutableListOf<JsonObject>()
        val api = chatApi(
            body = """data: {"type":"done","message_id":"m","conversation_id":"c"}""" + "\n\n",
            onRequest = { request -> bodies += Json.parseToJsonElement((request.body as TextContent).text).jsonObject },
        )

        api.send("hi", "c", "k-1").toList()
        api.send("Xoa", "c", "k-2", ChatAnswer(to = "m2", propertyValues = listOf("tok"))).toList()

        // A typed message sends no answer at all: the generated default is null and PlatformJson leaves defaults out.
        assertFalse("answer" in bodies[0])
        assertEquals(Json.parseToJsonElement("""{"to":"m2","values":["tok"]}"""), bodies[1].getValue("answer"))
    }
}
