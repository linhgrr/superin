package com.superin.app.store

import com.superin.app.JSON_HEADERS
import com.superin.app.notificationsViewModel
import com.superin.app.platformHttp
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private const val PREFS_BODY =
    """{"prefs":[{"app_id":"todo","enabled":true},{"app_id":"calendar","enabled":false}]}"""

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationsViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `refresh loads preferences from the real json response`() = runTest(dispatcher) {
        val vm = notificationsViewModel(
            platformHttp(dispatcher) { request ->
                assertEquals(HttpMethod.Get, request.method)
                assertEquals("/v1/notifications/prefs", request.url.encodedPath)
                respond(PREFS_BODY, HttpStatusCode.OK, JSON_HEADERS)
            },
        )

        vm.refresh()
        testScheduler.advanceUntilIdle()

        assertEquals(mapOf("todo" to true, "calendar" to false), vm.prefs.value)
    }

    @Test
    fun `setEnabled flips optimistically and sends the requested preference`() = runTest(dispatcher) {
        val putGate = CompletableDeferred<Unit>()
        var putRequest: HttpRequestData? = null
        val vm = notificationsViewModel(
            platformHttp(dispatcher) { request ->
                if (request.method == HttpMethod.Put) {
                    putRequest = request
                    putGate.await()
                    respond("", HttpStatusCode.NoContent)
                } else {
                    respond(PREFS_BODY, HttpStatusCode.OK, JSON_HEADERS)
                }
            },
        )
        vm.refresh()
        testScheduler.advanceUntilIdle()
        val observed = mutableListOf<Map<String, Boolean>>()
        backgroundScope.launch { vm.prefs.collect { observed += it } }
        testScheduler.runCurrent()

        vm.setEnabled("todo", false)
        testScheduler.runCurrent()

        assertTrue(observed.size >= 2)
        assertEquals(false, observed.last().getValue("todo"))
        assertEquals(HttpMethod.Put, putRequest!!.method)
        assertEquals("/v1/notifications/prefs/todo", putRequest!!.url.encodedPath)
        val body = Json.parseToJsonElement((putRequest!!.body as TextContent).text).jsonObject
        assertEquals(false, body.getValue("enabled").jsonPrimitive.boolean)

        putGate.complete(Unit)
        testScheduler.advanceUntilIdle()
    }

    @Test
    fun `a failed preference update reverts the optimistic value`() = runTest(dispatcher) {
        val putGate = CompletableDeferred<Unit>()
        val vm = notificationsViewModel(
            platformHttp(dispatcher) { request ->
                if (request.method == HttpMethod.Put) {
                    putGate.await()
                    respond("""{"error":{"code":"server_error"}}""", HttpStatusCode.InternalServerError, JSON_HEADERS)
                } else {
                    respond(PREFS_BODY, HttpStatusCode.OK, JSON_HEADERS)
                }
            },
        )
        vm.refresh()
        testScheduler.advanceUntilIdle()

        vm.setEnabled("todo", false)
        testScheduler.runCurrent()
        assertEquals(false, vm.prefs.value.getValue("todo"))

        putGate.complete(Unit)
        testScheduler.advanceUntilIdle()

        assertEquals(true, vm.prefs.value.getValue("todo"))
    }

    @Test
    fun `a second toggle for the same app is ignored while its put is pending`() = runTest(dispatcher) {
        val putGate = CompletableDeferred<Unit>()
        var putCalls = 0
        val vm = notificationsViewModel(
            platformHttp(dispatcher) { request ->
                if (request.method == HttpMethod.Put) {
                    putCalls++
                    putGate.await()
                    respond("", HttpStatusCode.NoContent)
                } else {
                    respond(PREFS_BODY, HttpStatusCode.OK, JSON_HEADERS)
                }
            },
        )
        vm.refresh()
        testScheduler.advanceUntilIdle()

        vm.setEnabled("todo", false)
        testScheduler.runCurrent()
        vm.setEnabled("todo", true)
        testScheduler.runCurrent()

        assertEquals(1, putCalls)
        assertEquals(false, vm.prefs.value.getValue("todo"))

        putGate.complete(Unit)
        testScheduler.advanceUntilIdle()
        assertEquals(false, vm.prefs.value.getValue("todo"))
    }
}
