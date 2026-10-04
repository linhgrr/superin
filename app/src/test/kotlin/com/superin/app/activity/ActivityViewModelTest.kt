package com.superin.app.activity

import com.superin.app.JSON_HEADERS
import com.superin.app.platformHttp
import com.superin.platform.sdk.ui.ScreenState
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private fun page(id: String, next: String?) =
    """{"items":[{"id":"$id","app_id":"todo","tool":"todo.add","card":{"app_id":"todo","title":"Milk","params":{}},""" +
        """"conversation_id":"c1","created_at":"2026-10-04T01:00:00Z"}],"next_cursor":${next?.let { "\"$it\"" }}}"""

@OptIn(ExperimentalCoroutinesApi::class)
class ActivityViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun vm(handler: io.ktor.client.engine.mock.MockRequestHandler) =
        ActivityViewModel(ActivityApi(platformHttp(dispatcher, handler)))

    private fun ActivityViewModel.data() = state.value as ScreenState.Data

    @Test fun `refresh loads the first page with its cursor`() = runTest(dispatcher) {
        val vm = vm { respond(page("a1", "n1"), HttpStatusCode.OK, JSON_HEADERS) }
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("a1"), vm.data().value.items.map { it.id })
        assertEquals("n1", vm.data().value.nextCursor)
    }

    @Test fun `refresh over standing rows keeps them in flight, then replaces them`() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        var n = 0
        val vm = vm {
            if (n++ > 0) gate.await()
            respond(page(if (n == 1) "a1" else "a2", null), HttpStatusCode.OK, JSON_HEADERS)
        }
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.data().refreshing)
        assertEquals(listOf("a1"), vm.data().value.items.map { it.id })
        gate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(false, vm.data().refreshing)
        assertEquals(listOf("a2"), vm.data().value.items.map { it.id })
    }

    @Test fun `a failed first refresh is Error, a failed refresh over rows keeps them`() = runTest(dispatcher) {
        var fail = true
        val vm = vm {
            if (fail) {
                respond("not json", HttpStatusCode.InternalServerError, JSON_HEADERS)
            } else {
                respond(page("a1", null), HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.state.value is ScreenState.Error)

        fail = false
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        fail = true
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        assertNotNull(vm.data().error)
        assertEquals(listOf("a1"), vm.data().value.items.map { it.id })
    }

    @Test fun `a failed refresh is a reload failure, a failed loadMore is not, and errorShown clears either`() =
        runTest(dispatcher) {
            var fail = false
            val vm = vm { request ->
                if (fail) {
                    respond("not json", HttpStatusCode.InternalServerError, JSON_HEADERS)
                } else {
                    respond(
                        page(
                            "a1",
                            if (request.url.parameters["cursor"] ==
                                null
                            ) {
                                "n1"
                            } else {
                                null
                            },
                        ),
                        HttpStatusCode.OK,
                        JSON_HEADERS,
                    )
                }
            }
            vm.refresh()
            dispatcher.scheduler.advanceUntilIdle()
            fail = true

            vm.loadMore()
            dispatcher.scheduler.advanceUntilIdle()
            assertNotNull(vm.data().error)
            assertEquals(false, vm.data().reloadFailed)
            vm.errorShown()
            assertEquals(null, vm.data().error)

            vm.refresh()
            dispatcher.scheduler.advanceUntilIdle()
            assertNotNull(vm.data().error)
            assertTrue(vm.data().reloadFailed)
            vm.errorShown()
            assertEquals(null, vm.data().error)
            assertEquals(false, vm.data().reloadFailed)
            assertEquals(listOf("a1"), vm.data().value.items.map { it.id })
        }

    @Test fun `loadMore sends the cursor, appends, and two calls do not duplicate`() = runTest(dispatcher) {
        val cursors = mutableListOf<String?>()
        val gate = CompletableDeferred<Unit>()
        val vm = vm { request ->
            val cursor = request.url.parameters["cursor"]
            cursors += cursor
            if (cursor != null) gate.await()
            val first = cursor == null
            respond(page(if (first) "a1" else "a2", if (first) "n1" else null), HttpStatusCode.OK, JSON_HEADERS)
        }
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        vm.loadMore()
        vm.loadMore()
        dispatcher.scheduler.advanceUntilIdle()
        gate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("a1", "a2"), vm.data().value.items.map { it.id })
        assertEquals(null, vm.data().value.nextCursor)
        assertEquals(listOf(null, "n1"), cursors)
    }

    @Test fun `a loadMore in flight when refresh lands is dropped`() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        var firstPages = 0
        val vm = vm { request ->
            if (request.url.parameters["cursor"] != null) {
                gate.await()
                respond(page("stale", "stale-cursor"), HttpStatusCode.OK, JSON_HEADERS)
            } else {
                respond(page("fresh${++firstPages}", "n$firstPages"), HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        vm.loadMore()
        dispatcher.scheduler.advanceUntilIdle()
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        gate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("fresh2"), vm.data().value.items.map { it.id })
        assertEquals("n2", vm.data().value.nextCursor)
    }

    @Test fun `loadMore with no cursor sends no request`() = runTest(dispatcher) {
        var requests = 0
        val vm = vm {
            requests++
            respond(page("a1", null), HttpStatusCode.OK, JSON_HEADERS)
        }
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        vm.loadMore()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(1, requests)
    }

    @Test fun `signOut returns to Loading and a late response is dropped`() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val vm = vm {
            gate.await()
            respond(page("a1", null), HttpStatusCode.OK, JSON_HEADERS)
        }
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        vm.signOut()
        gate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.state.value is ScreenState.Loading)
    }
}
