package com.superin.apps.shopping

import com.superin.apps.shopping.generated.ShoppingItemOut
import com.superin.apps.shopping.generated.ShoppingItemPatch
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.ScreenState
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private const val ITEMS = "/v1/apps/shopping/items"
private const val NOT_FOUND = """{"error":{"code":"shopping_not_found","params":{},"request_id":"r"}}"""
private const val LIST_FULL = """{"error":{"code":"shopping_list_full","params":{},"request_id":"r"}}"""
private const val ADDED = """{"added":["n1"],"already_listed":[],"restored":[]}"""

/** A ShoppingItemOut as the server writes it. */
private fun item(
    id: String,
    name: String = "Item $id",
    aisle: String = "other",
    checked: Boolean = false,
    quantity: String? = null,
) = """{"id":"$id","name":"$name","quantity":${quantity?.let { "\"$it\"" }},"aisle":"$aisle",""" +
    """"checked":$checked,"created_at":"2026-10-05T09:00:00Z"}"""

private fun page(vararg rows: String) = rows.joinToString(",", """{"items":[""", "]}")

private fun json(text: String) = Json.parseToJsonElement(text)

/** One request as the fake backend saw it; [path] is relative to /v1/apps/shopping/items. */
private data class Call(
    val method: String,
    val path: String,
    val body: String,
) {
    override fun toString() = "$method $path".trim()
}

@OptIn(ExperimentalCoroutinesApi::class)
class ShoppingViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun idle() = dispatcher.scheduler.advanceUntilIdle()

    private fun data(vm: ShoppingViewModel): ScreenState.Data<ShoppingContent> {
        val state = vm.state.value
        check(state is ScreenState.Data) { "expected Data, was $state" }
        return state
    }

    private fun ids(vm: ShoppingViewModel) = data(vm).value.items.map { it.id }

    /**
     * A fake Shopping backend over the real ShoppingApi. GET answers [listed], POST /items answers
     * ADDED, clear-checked answers two removed, every other write answers [write]. A method in
     * [failing] answers [failure]. A request of [hold]'s method waits for its gate.
     */
    private inner class Backend {
        var listed = page(item("i1"))
        var write = item("i1")
        var failing = emptySet<HttpMethod>()
        var failure = HttpStatusCode.NotFound to NOT_FOUND
        var hold: Pair<HttpMethod, CompletableDeferred<Unit>>? = null
        val calls = mutableListOf<Call>()

        fun vm(): ShoppingViewModel {
            val http = platformHttp(dispatcher) { request ->
                val path = request.url.encodedPath.removePrefix(ITEMS)
                calls += Call(request.method.value, path, request.body.toByteArray().decodeToString())
                // Read before any hold, so a held request answers what was true when it was sent.
                val (status, answer) = when {
                    request.method in failing -> failure
                    request.method == HttpMethod.Get -> HttpStatusCode.OK to listed
                    path.isEmpty() -> HttpStatusCode.OK to ADDED
                    path == "/clear-checked" -> HttpStatusCode.OK to """{"removed":2}"""
                    else -> HttpStatusCode.OK to write
                }
                hold?.let { (method, gate) -> if (request.method == method) gate.await() }
                respond(answer, status, JSON_HEADERS)
            }
            return ShoppingViewModel(ShoppingApi(http))
        }

        /** A ViewModel whose first load has landed. */
        fun loaded(): ShoppingViewModel = vm().also {
            it.refresh()
            idle()
        }
    }

    @Test
    fun `the list loads, what is left to buy grouped by aisle in shelf order and bought items apart`() =
        runTest(dispatcher) {
            val backend = Backend().apply {
                listed = page(
                    item("i1", "Soap", aisle = "household"),
                    item("i2", "Apples", aisle = "produce"),
                    item("i3", "Milk", aisle = "dairy_eggs", quantity = "2 l"),
                    item("i4", "Pears", aisle = "produce"),
                    item("i5", "Bread", aisle = "bakery", checked = true),
                )
            }
            val vm = backend.loaded()

            val content = data(vm).value
            assertEquals(
                listOf(
                    ShoppingAisle.Produce to listOf("i2", "i4"),
                    ShoppingAisle.DairyEggs to listOf("i3"),
                    ShoppingAisle.Household to listOf("i1"),
                ),
                content.toBuy.map { (aisle, rows) -> aisle to rows.map { it.id } },
            )
            assertEquals(listOf("i5"), content.bought.map { it.id })
            assertEquals("2 l", content.items.first { it.id == "i3" }.quantity)
        }

    @Test
    fun `splitItems splits on commas and newlines, trims, drops blanks and cuts a name at 80`() {
        assertEquals(listOf("eggs", "milk", "bread"), splitItems(" eggs, milk\nbread ,, \n"))
        assertEquals(listOf("x".repeat(ITEM_NAME_MAX)), splitItems("x".repeat(81)))
        assertEquals(emptyList<String>(), splitItems(" , \n "))
    }

    @Test
    fun `add sends the pieces to aisle other in one request, then reloads, and a double tap adds once`() =
        runTest(dispatcher) {
            val backend = Backend()
            val vm = backend.loaded()
            var done = 0

            vm.add("eggs, milk") { done++ }
            vm.add("eggs, milk") { done++ }
            idle()

            assertEquals(listOf("GET", "POST", "GET"), backend.calls.map { it.toString() })
            assertEquals(
                json("""{"items":[{"name":"eggs","aisle":"other"},{"name":"milk","aisle":"other"}]}"""),
                json(backend.calls[1].body),
            )
            assertEquals(1, done)
        }

    @Test
    fun `more than 30 pieces go in batches of 30, and blank text sends nothing`() = runTest(dispatcher) {
        val backend = Backend()
        val vm = backend.loaded()

        vm.add(" , \n ")
        idle()
        vm.add((1..31).joinToString(",") { "thing $it" })
        idle()

        val posts = backend.calls.filter { it.method == "POST" }
        assertEquals(listOf(ADD_BATCH, 1), posts.map { json(it.body).jsonObject.getValue("items").jsonArray.size })
    }

    @Test
    fun `ticking an item sends only checked and shows the answer before the reload lands`() = runTest(dispatcher) {
        val backend = Backend()
        val vm = backend.loaded()
        val reload = CompletableDeferred<Unit>()
        backend.hold = HttpMethod.Get to reload
        backend.write = item("i1", checked = true)

        vm.setChecked("i1", true)
        idle()

        assertEquals(Call("PATCH", "/i1", """{"checked":true}"""), backend.calls[1])
        assertTrue(data(vm).value.items.single().checked)
        reload.complete(Unit)
        idle()
    }

    @Test
    fun `a second write on an item while one is in flight is dropped, another item's is not`() = runTest(dispatcher) {
        val backend = Backend().apply { listed = page(item("i1"), item("i2")) }
        val vm = backend.loaded()
        val patch = CompletableDeferred<Unit>()
        backend.hold = HttpMethod.Patch to patch

        vm.setChecked("i1", true)
        dispatcher.scheduler.runCurrent()
        vm.setChecked("i1", false)
        vm.delete(data(vm).value.items.first())
        vm.setChecked("i2", true)
        dispatcher.scheduler.runCurrent()
        patch.complete(Unit)
        idle()

        assertEquals(
            listOf("PATCH /i1", "PATCH /i2"),
            backend.calls.filter { it.method != "GET" }.map { it.toString() },
        )
        // The dropped delete did not take the row off either.
        assertEquals(listOf("i1", "i2"), ids(vm))
        // Released once it lands: the next write on i1 goes through.
        backend.hold = null
        vm.setChecked("i1", false)
        idle()
        assertEquals(3, backend.calls.count { it.method == "PATCH" })
    }

    @Test
    fun `a write in flight survives a refresh, and its own reload has the last word`() = runTest(dispatcher) {
        val backend = Backend()
        val vm = backend.loaded()
        val patch = CompletableDeferred<Unit>()
        backend.hold = HttpMethod.Patch to patch
        backend.write = item("i1", checked = true)

        vm.setChecked("i1", true)
        dispatcher.scheduler.runCurrent()
        vm.refresh()
        idle()
        backend.listed = page(item("i1", checked = true))
        patch.complete(Unit)
        idle()

        assertEquals(listOf("GET", "PATCH /i1", "GET", "GET"), backend.calls.map { it.toString() })
        assertTrue(data(vm).value.items.single().checked)
    }

    @Test
    fun `a failed update keeps the list, carries the plugin message and frees the item for a retry`() =
        runTest(dispatcher) {
            val backend = Backend()
            val vm = backend.loaded()
            backend.failing = setOf(HttpMethod.Patch)
            val patch = ShoppingItemPatch(name = "Oat milk", quantity = "", aisle = ShoppingItemPatch.Aisle.drinks)
            var done = 0

            vm.update("i1", patch) { done++ }
            idle()

            assertEquals(json("""{"name":"Oat milk","quantity":"","aisle":"drinks"}"""), json(backend.calls[1].body))
            assertEquals(UserMessage(R.string.shopping_not_found), data(vm).error)
            assertEquals(listOf("i1"), ids(vm))
            assertEquals(0, done)
            backend.failing = emptySet()
            vm.update("i1", patch) { done++ }
            idle()
            assertEquals(1, done)
        }

    @Test
    fun `delete takes the row off at once and hands back the row DELETE returned`() = runTest(dispatcher) {
        val backend = Backend().apply { listed = page(item("i1", "Milk"), item("i2")) }
        val vm = backend.loaded()
        // Edited elsewhere since this list was read: DELETE answers the row as it was deleted.
        backend.write = item("i1", "Milk", quantity = "2 l")
        backend.listed = page(item("i2"))
        var removed: ShoppingItemOut? = null

        vm.delete(data(vm).value.items.first()) { removed = it }
        assertEquals(listOf("i2"), ids(vm))
        idle()

        assertEquals(Call("DELETE", "/i1", ""), backend.calls[1])
        assertEquals("2 l", removed?.quantity)
        assertEquals(listOf("i2"), ids(vm))
    }

    @Test
    fun `a failed delete puts the row back and says why`() = runTest(dispatcher) {
        val backend = Backend()
        val vm = backend.loaded()
        backend.failing = setOf(HttpMethod.Delete)
        var removed: ShoppingItemOut? = null

        vm.delete(data(vm).value.items.single()) { removed = it }
        assertEquals(emptyList<String>(), ids(vm))
        idle()

        assertEquals(listOf("i1"), ids(vm))
        assertEquals(UserMessage(R.string.shopping_not_found), data(vm).error)
        assertNull(removed)
    }

    @Test
    fun `restore posts exactly the row DELETE returned to that row's restore path`() = runTest(dispatcher) {
        val row = item("i1", "Milk", aisle = "dairy_eggs", checked = true)
        val backend = Backend().apply {
            listed = page(row)
            write = row
        }
        val vm = backend.loaded()
        var removed: ShoppingItemOut? = null
        vm.delete(data(vm).value.items.single()) { removed = it }
        idle()

        vm.restore(checkNotNull(removed))
        idle()

        val post = backend.calls.single { it.method == "POST" }
        assertEquals("/i1/restore", post.path)
        // Every field, quantity's null included: the server's restore body is the whole row.
        assertEquals(json(row), json(post.body))
        assertEquals(listOf("i1"), ids(vm))
    }

    @Test
    fun `clearChecked drops the bought items, and a double tap clears once`() = runTest(dispatcher) {
        val backend = Backend().apply { listed = page(item("i1"), item("i2", checked = true)) }
        val vm = backend.loaded()
        backend.listed = page(item("i1"))

        vm.clearChecked()
        vm.clearChecked()
        idle()

        assertEquals(listOf("GET", "POST /clear-checked", "GET"), backend.calls.map { it.toString() })
        assertEquals(listOf("i1"), ids(vm))
    }

    @Test
    fun `an add to a full list carries the plugin message and does not call onSuccess`() = runTest(dispatcher) {
        val backend = Backend().apply {
            failing = setOf(HttpMethod.Post)
            failure = HttpStatusCode.Conflict to LIST_FULL
        }
        val vm = backend.loaded()
        var done = 0

        vm.add("eggs") { done++ }
        idle()

        assertEquals(UserMessage(R.string.shopping_list_full), data(vm).error)
        assertEquals(0, done)
    }

    @Test
    fun `a first load that fails is Error, and refreshIfUnloaded retries it`() = runTest(dispatcher) {
        val backend = Backend().apply { failing = setOf(HttpMethod.Get) }
        val vm = backend.vm()

        vm.refreshIfUnloaded()
        idle()
        assertTrue(vm.state.value is ScreenState.Error)

        backend.failing = emptySet()
        vm.refreshIfUnloaded()
        idle()
        assertEquals(listOf("i1"), ids(vm))
    }

    @Test
    fun `a failed reload over a standing list keeps the list, offers Retry, and is not redone on return`() =
        runTest(dispatcher) {
            val backend = Backend()
            val vm = backend.loaded()
            backend.failing = setOf(HttpMethod.Get)

            vm.refresh()
            idle()
            vm.refreshIfUnloaded()
            idle()

            assertEquals(listOf("i1"), ids(vm))
            assertEquals(UserMessage(R.string.shopping_not_found), data(vm).error)
            assertTrue(data(vm).reloadFailed)
            assertEquals(2, backend.calls.size)
        }

    @Test
    fun `a reload that lands after a newer one is dropped`() = runTest(dispatcher) {
        val backend = Backend().apply { listed = page(item("old")) }
        val vm = backend.vm()
        val first = CompletableDeferred<Unit>()
        backend.hold = HttpMethod.Get to first

        vm.refresh()
        dispatcher.scheduler.runCurrent()
        backend.hold = null
        backend.listed = page(item("new"))
        vm.refresh()
        idle()
        first.complete(Unit)
        idle()

        assertEquals(listOf("new"), ids(vm))
    }

    @Test
    fun `an error a write raised while a reload was in flight survives that reload`() = runTest(dispatcher) {
        val backend = Backend()
        val vm = backend.loaded()
        val get = CompletableDeferred<Unit>()
        backend.hold = HttpMethod.Get to get
        backend.failing = setOf(HttpMethod.Patch)

        vm.refresh()
        dispatcher.scheduler.runCurrent()
        vm.setChecked("i1", true)
        idle()
        get.complete(Unit)
        idle()

        assertEquals(UserMessage(R.string.shopping_not_found), data(vm).error)
        assertEquals(listOf("i1"), ids(vm))
    }

    @Test
    fun `a write's reload cancels an older GET still in flight, so the stale list never lands last`() =
        runTest(dispatcher) {
            val backend = Backend().apply { listed = page(item("stale")) }
            val vm = backend.vm()
            val g1 = CompletableDeferred<Unit>()
            backend.hold = HttpMethod.Get to g1

            vm.refresh()
            dispatcher.scheduler.runCurrent()
            // g1 read STALE before it was held. The write's reload reads FRESH.
            backend.hold = null
            backend.listed = page(item("fresh"))
            vm.setChecked("i1", true)
            idle()
            assertEquals(listOf("fresh"), ids(vm))
            g1.complete(Unit)
            idle()

            assertEquals(listOf("fresh"), ids(vm))
        }

    @Test
    fun `every generated aisle maps to itself, and an unknown one falls back to Other`() {
        assertTrue(ShoppingItemOut.Aisle.entries.all { ShoppingAisle.of(it.value).wire == it.value })
        assertEquals(ShoppingAisle.Other, ShoppingAisle.of("nope"))
    }
}
