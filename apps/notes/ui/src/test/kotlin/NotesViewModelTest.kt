package com.superin.apps.notes

import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.isRefreshing
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private const val NOTES = "/v1/apps/notes/notes"

// A real server stamp, unlike todo's "now" fixtures: NotesViewModel parses updated_at into
// epoch millis for the card, so a fixture that is not a UtcMillis string would fail every
// load here rather than being ignored.
private const val AT = "2026-09-06T09:00:00+00:00"

private fun note(
    id: String,
    title: String = "n$id",
    tags: List<String> = emptyList(),
    at: String = AT,
    // Separate from `at` so an edited fixture can bump only updated_at, the way an accepted
    // PATCH does -- which is what makes the row's own stamp assertable.
    updatedAt: String = at,
): String {
    val tagsJson = tags.joinToString(",", "[", "]") { "\"$it\"" }
    return """{"id":"$id","title":"$title","body":"","tags":$tagsJson,"created_at":"$at","updated_at":"$updatedAt"}"""
}

private fun page(vararg notes: String, next: String? = null): String =
    """{"items":[${notes.joinToString(",")}],"next_cursor":${next?.let { "\"$it\"" } ?: "null"}}"""

/**
 * What this ViewModel decides, driven through the real [NotesApi] over a Ktor MockEngine so
 * the wire format is covered too (see `TestPlatformHttp`).
 *
 * The screen's own contract -- a first load in flight is a spinner, not an empty list --
 * lives in `NotesScreenTest`, and its empty, error and loaded branches are the previews in
 * `NotesScreen.kt`, which is what the Route/Screen split is for.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NotesViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun data(vm: NotesViewModel) = vm.state.value as ScreenState.Data<NotesContent>

    private fun idle() = dispatcher.scheduler.advanceUntilIdle()

    @Test
    fun `a plain refresh sends neither q nor tag`() = runTest(dispatcher) {
        // Not merely tidy: `q` is declared min_length=1 (apps/notes/service/api.py), so an
        // empty one is a 422 rather than "no search" -- and a blank `tag` would filter on a
        // tag no note can have.
        val sent = mutableListOf<Set<String>>()
        val http = platformHttp(dispatcher) { request ->
            sent += request.url.parameters.names()
            respond(page(), HttpStatusCode.OK, JSON_HEADERS)
        }

        NotesViewModel(NotesApi(http)).refresh()
        idle()

        assertEquals(emptySet<String>(), sent.single())
    }

    @Test
    fun `the search text reaches the request as q`() = runTest(dispatcher) {
        val queries = mutableListOf<String?>()
        val http = platformHttp(dispatcher) { request ->
            queries += request.url.parameters["q"]
            respond(page(note("1")), HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = NotesViewModel(NotesApi(http))
        vm.refresh()
        idle()

        vm.search("bánh mì")
        idle()

        assertEquals(listOf(null, "bánh mì"), queries)
        assertEquals("bánh mì", data(vm).value.query)
    }

    @Test
    fun `a burst of keystrokes costs one request`() = runTest(dispatcher) {
        // A `$text` query behind a text index, once per settled search rather than once per
        // prefix of a word nobody meant to search for. Cancelling the pending job also
        // means only the last query is ever in flight, so a slow early response cannot
        // land after a fast later one and leave the list disagreeing with the box.
        var calls = 0
        val http = platformHttp(dispatcher) {
            calls++
            respond(page(), HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = NotesViewModel(NotesApi(http))
        vm.refresh()
        idle()

        vm.search("b")
        dispatcher.scheduler.advanceTimeBy(100)
        vm.search("bá")
        dispatcher.scheduler.advanceTimeBy(100)
        vm.search("bánh")
        idle()

        // One for the initial refresh, one for the settled search.
        assertEquals(2, calls)
    }

    @Test
    fun `the tag chip combines with the search box in one request`() = runTest(dispatcher) {
        // The endpoint treats them as independent clauses on the same query and ANDs them
        // ("search my #work notes"), so a chip must not throw the search away, nor the
        // other way round.
        val sent = mutableListOf<Pair<String?, String?>>()
        val http = platformHttp(dispatcher) { request ->
            sent += request.url.parameters["q"] to request.url.parameters["tag"]
            respond(page(note("1", tags = listOf("work"))), HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = NotesViewModel(NotesApi(http))
        vm.refresh()
        idle()
        vm.search("standup")
        idle()

        vm.selectTag("work")
        idle()

        assertEquals("standup" to "work", sent.last())
        assertEquals("work", data(vm).value.tag)
    }

    @Test
    fun `a new note lands at the head of the list and keeps the pages already loaded`() = runTest(dispatcher) {
        // Prepended because the server sorts -updated_at and a new note's stamp is now.
        // Applied locally: a reload of page one would drop page two outright.
        val http = platformHttp(dispatcher) { request ->
            val cursor = request.url.parameters["cursor"]
            when {
                request.method == HttpMethod.Get && cursor == null ->
                    respond(page(note("1", "a"), next = "c1"), HttpStatusCode.OK, JSON_HEADERS)
                request.method == HttpMethod.Get && cursor == "c1" ->
                    respond(page(note("2", "b")), HttpStatusCode.OK, JSON_HEADERS)
                request.method == HttpMethod.Post ->
                    respond(note("3", "c"), HttpStatusCode.Created, JSON_HEADERS)
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = NotesViewModel(NotesApi(http))
        vm.refresh()
        idle()
        vm.loadMore()
        idle()

        vm.create("c", "", emptyList())
        idle()

        assertEquals(listOf("c", "a", "b"), data(vm).value.notes.map { it.title })
    }

    @Test
    fun `an edit moves its note to the front, where the next refresh will put it`() = runTest(dispatcher) {
        // Every accepted PATCH bumps updated_at and the list is ordered by it, so swapping
        // the row's fields in place would leave the screen disagreeing with the very next
        // refresh -- the failure this row exists to catch.
        val http = platformHttp(dispatcher) { request ->
            when {
                request.method == HttpMethod.Get ->
                    respond(page(note("1", "a"), note("2", "b")), HttpStatusCode.OK, JSON_HEADERS)
                request.method == HttpMethod.Patch && request.url.encodedPath == "$NOTES/2" ->
                    respond(
                        note("2", "b edited", updatedAt = "2026-09-07T09:00:00+00:00"),
                        HttpStatusCode.OK,
                        JSON_HEADERS,
                    )
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = NotesViewModel(NotesApi(http))
        vm.refresh()
        idle()

        vm.update("2", "b edited", "", emptyList())
        idle()

        assertEquals(listOf("b edited", "a"), data(vm).value.notes.map { it.title })
        // The PATCH response's own stamp is a day later than every other fixture here, and
        // this is what says the row carries it: a refactor that reordered the list while
        // reusing the row already in it would pass the assertion above and leave the card
        // reporting the old "when changed" line for good.
        val (newest, older) = data(vm).value.notes
        assertTrue(newest.updatedAtMillis > older.updatedAtMillis)
    }

    @Test
    fun `deleting a note on page two leaves page one and its sibling alone`() = runTest(dispatcher) {
        var deleted = false
        val http = platformHttp(dispatcher) { request ->
            val cursor = request.url.parameters["cursor"]
            when {
                request.method == HttpMethod.Get && cursor == null ->
                    respond(page(note("1", "a"), next = "c1"), HttpStatusCode.OK, JSON_HEADERS)
                request.method == HttpMethod.Get && cursor == "c1" ->
                    respond(page(note("2", "b"), note("3", "c")), HttpStatusCode.OK, JSON_HEADERS)
                request.method == HttpMethod.Delete && request.url.encodedPath == "$NOTES/3" -> {
                    deleted = true
                    respond("", HttpStatusCode.NoContent)
                }
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = NotesViewModel(NotesApi(http))
        vm.refresh()
        idle()
        vm.loadMore()
        idle()

        vm.delete("3")
        idle()

        assertTrue(deleted)
        // "b" surviving is what distinguishes this from a reload that would coincidentally
        // also drop "c" -- a reload loses "b" too, which this row catches.
        assertEquals(listOf("a", "b"), data(vm).value.notes.map { it.title })
    }

    @Test
    fun `loadMore appends the next page and stops when the cursor runs out`() = runTest(dispatcher) {
        var calls = 0
        val http = platformHttp(dispatcher) { request ->
            calls++
            when (val cursor = request.url.parameters["cursor"]) {
                null -> respond(page(note("1"), next = "c1"), HttpStatusCode.OK, JSON_HEADERS)
                "c1" -> respond(page(note("2")), HttpStatusCode.OK, JSON_HEADERS)
                else -> error("unexpected cursor $cursor")
            }
        }
        val vm = NotesViewModel(NotesApi(http))

        vm.refresh()
        idle()
        assertEquals(listOf("1"), data(vm).value.notes.map { it.id })
        assertTrue(data(vm).value.hasMore)

        vm.loadMore()
        idle()
        // Appended, not replaced -- the bug a first-page-only client would have.
        assertEquals(listOf("1", "2"), data(vm).value.notes.map { it.id })
        assertEquals(false, data(vm).value.hasMore)

        // With no cursor left, loadMore is a no-op rather than a repeat request.
        vm.loadMore()
        idle()
        assertEquals(2, calls)
    }

    @Test
    fun `a page response whose cursor chain a refresh replaced is dropped`() = runTest(dispatcher) {
        // Not merged: the refreshed first page is what the user is looking at, and
        // appending a page from the superseded chain leaves a hole -- page two missing for
        // the session, and the next Load more skipping it.
        val gate = CompletableDeferred<Unit>()
        val http = platformHttp(dispatcher) { request ->
            when (val cursor = request.url.parameters["cursor"]) {
                null -> respond(page(note("1"), next = "c2"), HttpStatusCode.OK, JSON_HEADERS)
                "c2" -> respond(page(note("2"), next = "c3"), HttpStatusCode.OK, JSON_HEADERS)
                "c3" -> {
                    // Held back so the refresh issued right after this request goes out
                    // gets to land first and reset the cursor chain.
                    gate.await()
                    respond(page(note("3"), next = "c4"), HttpStatusCode.OK, JSON_HEADERS)
                }
                else -> error("unexpected cursor $cursor")
            }
        }
        val vm = NotesViewModel(NotesApi(http))
        vm.refresh()
        idle()
        vm.loadMore()
        idle()
        // Setup checkpoint, before the race: both pages loaded and the cursor sits at "c3",
        // so a guard that mis-fires on an ordinary load-more shows up here rather than
        // hiding behind the race below.
        assertEquals(listOf("1", "2"), data(vm).value.notes.map { it.id })

        vm.loadMore()
        idle()
        vm.refresh()
        idle()
        gate.complete(Unit)
        idle()

        assertEquals(listOf("1"), data(vm).value.notes.map { it.id })
    }

    @Test
    fun `a failed edit over a loaded list surfaces Notes' own message without losing the list`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            when {
                request.method == HttpMethod.Get ->
                    respond(page(note("1", "a")), HttpStatusCode.OK, JSON_HEADERS)
                request.method == HttpMethod.Patch -> respond(
                    """{"error":{"code":"notes_note_not_found","params":{}}}""",
                    HttpStatusCode.NotFound,
                    JSON_HEADERS,
                )
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = NotesViewModel(NotesApi(http))
        vm.refresh()
        idle()

        vm.update("1", "a", "", emptyList())
        idle()

        // "error line, list intact" is two clauses. A catch that only guards the second
        // would leave the list assertion alone green while swallowing the failure.
        // The code is this plugin's own, so the resource is too: the SDK maps the
        // platform's vocabulary and would have fallen back to a bare "Server error (404)".
        // A plain JVM unit test cannot render string resources, so this compares the id.
        assertEquals(listOf("a"), data(vm).value.notes.map { it.title })
        assertEquals(R.string.notes_note_not_found, data(vm).error!!.res)
        // A failed edit is an action, not a reload: the snackbar must not offer Retry.
        assertFalse(data(vm).reloadFailed)
    }

    @Test
    fun `a failed refresh over a loaded list is a reload failure, and errorShown clears it`() = runTest(dispatcher) {
        var call = 0
        val http = platformHttp(dispatcher) {
            call++
            if (call == 1) {
                respond(page(note("1", "a")), HttpStatusCode.OK, JSON_HEADERS)
            } else {
                respond("", HttpStatusCode.InternalServerError)
            }
        }
        val vm = NotesViewModel(NotesApi(http))
        vm.refresh()
        idle()

        vm.refresh()
        idle()

        assertTrue(data(vm).reloadFailed)
        assertEquals(listOf("a"), data(vm).value.notes.map { it.title })

        vm.errorShown()

        assertNull(data(vm).error)
        assertFalse(data(vm).reloadFailed)
    }

    @Test
    fun `a failed load-more is an action failure, not a reload`() = runTest(dispatcher) {
        var call = 0
        val http = platformHttp(dispatcher) {
            call++
            if (call == 1) {
                respond(page(note("1", "a"), next = "c"), HttpStatusCode.OK, JSON_HEADERS)
            } else {
                respond("", HttpStatusCode.InternalServerError)
            }
        }
        val vm = NotesViewModel(NotesApi(http))
        vm.refresh()
        idle()

        vm.loadMore()
        idle()

        assertNotNull(data(vm).error)
        assertFalse(data(vm).reloadFailed)
    }

    @Test
    fun `a mutation that succeeds clears the message a failed one left`() = runTest(dispatcher) {
        // Otherwise the row goes on reporting a failure the user has already recovered
        // from, until something refreshes -- the stale-error case StoreViewModel.mutate
        // clears for its own spinner.
        val http = platformHttp(dispatcher) { request ->
            when {
                request.method == HttpMethod.Get ->
                    respond(page(note("1", "a")), HttpStatusCode.OK, JSON_HEADERS)
                request.method == HttpMethod.Patch -> respond(
                    """{"error":{"code":"notes_note_not_found","params":{}}}""",
                    HttpStatusCode.NotFound,
                    JSON_HEADERS,
                )
                request.method == HttpMethod.Delete -> respond("", HttpStatusCode.NoContent)
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = NotesViewModel(NotesApi(http))
        vm.refresh()
        idle()
        vm.update("1", "a", "", emptyList())
        idle()
        assertEquals(R.string.notes_note_not_found, data(vm).error!!.res)

        vm.delete("1")
        idle()

        assertNull(data(vm).error)
    }

    @Test
    fun `the tag row keeps every tag seen while a tag filter narrows the list`() = runTest(dispatcher) {
        // A tag filter narrows the loaded notes to the ones carrying that tag, so a
        // vocabulary recomputed from them alone would collapse to the chip already
        // selected -- leaving the row with no way to reach any other tag.
        val http = platformHttp(dispatcher) { request ->
            val tag = request.url.parameters["tag"]
            if (tag == null) {
                respond(
                    page(note("1", tags = listOf("work")), note("2", tags = listOf("home"))),
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
            } else {
                respond(page(note("1", tags = listOf("work"))), HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = NotesViewModel(NotesApi(http))
        vm.refresh()
        idle()
        assertEquals(listOf("home", "work"), data(vm).value.tags)

        vm.selectTag("work")
        idle()

        assertEquals(listOf("home", "work"), data(vm).value.tags)
        assertEquals(listOf("1"), data(vm).value.notes.map { it.id })
    }

    @Test
    fun `a timestamp the client cannot parse fails the load instead of the composition`() = runTest(dispatcher) {
        // The parse lives in the ViewModel, inside launchGuarded's try, precisely so this
        // is a state the screen renders rather than a throw during composition -- which is
        // why NoteRow carries millis and not the server's string.
        val http = platformHttp(dispatcher) {
            respond(page(note("1", at = "yesterday")), HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = NotesViewModel(NotesApi(http))

        vm.refresh()
        idle()

        // Error, not Data: nothing had loaded, so there is nothing to keep. The message is
        // the SDK's own fallback -- toUserMessage maps backend error codes, and a
        // client-side parse failure has none to offer it.
        assertTrue("expected an error state, got ${vm.state.value}", vm.state.value is ScreenState.Error)
    }

    @Test
    fun `refreshIfUnloaded loads once, then not again over a loaded list`() = runTest(dispatcher) {
        // NotesAppEntry builds this ViewModel with `viewModel { }`, so it is scoped to the
        // NavBackStackEntry and survives a configuration change while the composition
        // around it -- and NotesRoute's LaunchedEffect(Unit) -- is rebuilt, which is what
        // the second call here is. Unguarded it costs a request and paints a pull indicator
        // over a list nobody asked to reload.
        var calls = 0
        val http = platformHttp(dispatcher) {
            calls++
            respond(page(), HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = NotesViewModel(NotesApi(http))

        vm.refreshIfUnloaded()
        idle()
        vm.refreshIfUnloaded()
        idle()

        assertEquals(1, calls)
    }

    @Test
    fun `refreshIfUnloaded loads again after a load that failed`() = runTest(dispatcher) {
        // ScreenState.Error is "a first load that produced nothing to keep" -- equally
        // unloaded. Asking only about Loading would leave a plugin opened offline stuck on
        // its error screen with nothing but the user's own tap to retry.
        var calls = 0
        val http = platformHttp(dispatcher) {
            calls++
            if (calls == 1) {
                respond("", HttpStatusCode.ServiceUnavailable)
            } else {
                respond(page(), HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = NotesViewModel(NotesApi(http))

        vm.refreshIfUnloaded()
        idle()
        vm.refreshIfUnloaded()
        idle()

        assertEquals(2, calls)
    }

    @Test
    fun `a stale search response cannot land after a newer one`() = runTest(dispatcher) {
        // Two keystrokes further apart than the debounce window each reach refresh(), so
        // the timer cannot be what serialises them -- cancelling the load is. Without that
        // guard whichever response lands last wins: the old query's rows under the new
        // query's box.
        val gate = CompletableDeferred<Unit>()
        val http = platformHttp(dispatcher) { request ->
            when (request.url.parameters["q"]) {
                "ba" -> {
                    gate.await()
                    respond(page(note("1", "stale"), next = "stale"), HttpStatusCode.OK, JSON_HEADERS)
                }
                else -> respond(page(note("2", "fresh")), HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = NotesViewModel(NotesApi(http))
        vm.refresh()
        idle()

        vm.search("ba")
        idle()
        vm.search("banh")
        idle()
        gate.complete(Unit)
        idle()

        assertEquals(listOf("fresh"), data(vm).value.notes.map { it.title })
        // The cursor half, and the worse one: a stale chain's cursor becoming the live one
        // makes the next loadMore append page two of a query nobody is looking at.
        assertEquals(false, data(vm).value.hasMore)
    }

    @Test
    fun `a note created outside the tag filter does not join the list`() = runTest(dispatcher) {
        // The list on screen is "work only" and the server's next page one would not return
        // this note at all, so inserting it locally puts up a row that contradicts the
        // filter the user chose and then vanishes on the next refresh.
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Post) {
                respond(note("2", "home thing", tags = listOf("home")), HttpStatusCode.Created, JSON_HEADERS)
            } else {
                respond(page(note("1", "work thing", tags = listOf("work"))), HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = NotesViewModel(NotesApi(http))
        vm.refresh()
        idle()
        vm.selectTag("work")
        idle()

        vm.create("home thing", "", listOf("home"))
        idle()

        assertEquals(listOf("work thing"), data(vm).value.notes.map { it.title })
    }

    @Test
    fun `an edit that drops the filtered tag takes the note out of the list`() = runTest(dispatcher) {
        // The mirror of the create case, and the one the move-to-front rule makes worse: a
        // row that no longer matches would be promoted to the top of the list it has just
        // left.
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Patch) {
                respond(note("2", "b", tags = emptyList()), HttpStatusCode.OK, JSON_HEADERS)
            } else {
                respond(
                    page(note("1", "a", tags = listOf("work")), note("2", "b", tags = listOf("work"))),
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
            }
        }
        val vm = NotesViewModel(NotesApi(http))
        vm.refresh()
        idle()
        vm.selectTag("work")
        idle()

        vm.update("2", "b", "", emptyList())
        idle()

        assertEquals(listOf("a"), data(vm).value.notes.map { it.title })
    }

    @Test
    fun `a page append leaves a refresh in flight still looking like one`() = runTest(dispatcher) {
        // PullToRefreshBox reads state.isRefreshing, so a page append that rebuilds Data
        // from scratch -- taking the default refreshing = false -- retracts the pull
        // indicator while the refresh it belongs to is still on the wire.
        val gate = CompletableDeferred<Unit>()
        var firstPageCalls = 0
        val http = platformHttp(dispatcher) { request ->
            if (request.url.parameters["cursor"] == null) {
                firstPageCalls++
                // The second first-page request is the refresh under test, held back so it
                // is still in flight when the append below lands.
                if (firstPageCalls > 1) gate.await()
                respond(page(note("1"), next = "c1"), HttpStatusCode.OK, JSON_HEADERS)
            } else {
                respond(page(note("2")), HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = NotesViewModel(NotesApi(http))
        vm.refresh()
        idle()

        vm.refresh()
        idle()
        assertTrue("setup: the gated refresh should be in flight", vm.state.value.isRefreshing)
        vm.loadMore()
        idle()

        assertEquals(listOf("n1", "n2"), data(vm).value.notes.map { it.title })
        assertTrue("the append retracted the pull indicator", vm.state.value.isRefreshing)
        gate.complete(Unit)
        idle()
    }

    @Test
    fun `a mutation is not clobbered by a load that was already in flight`() = runTest(dispatcher) {
        // The load's request went out against pre-mutation server state, so reload()'s
        // wholesale write would land over the row the mutation just applied -- the note the
        // user wrote, gone, with the editor already closed behind it.
        val gate = CompletableDeferred<Unit>()
        var gets = 0
        var created = false
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Post) {
                created = true
                respond(note("2", "just written"), HttpStatusCode.Created, JSON_HEADERS)
            } else {
                gets++
                // Snapshotted at request time, the way a server answers from the state it
                // had: the second GET goes out before the POST, so its page cannot hold the
                // new note however late it lands.
                val body = if (created) page(note("2", "just written"), note("1", "a")) else page(note("1", "a"))
                if (gets == 2) gate.await()
                respond(body, HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = NotesViewModel(NotesApi(http))
        vm.refresh()
        idle()

        // A pull-to-refresh, still on the wire when the save lands.
        vm.refresh()
        idle()
        vm.create("just written", "", emptyList())
        idle()
        gate.complete(Unit)
        idle()

        assertEquals(listOf("just written", "a"), data(vm).value.notes.map { it.title })
    }

    @Test
    fun `a load-more from a replaced chain is dropped even when the cursor value repeats`() = runTest(dispatcher) {
        // A cursor encodes only the last row's (updated_at, _id), so two chains whose page
        // one ends on the same row spell their cursors identically -- and a guard comparing
        // the value would then append the unfiltered query's page two to a filtered list.
        val gate = CompletableDeferred<Unit>()
        val http = platformHttp(dispatcher) { request ->
            val cursor = request.url.parameters["cursor"]
            when {
                cursor == null -> respond(page(note("1", "a"), next = "c1"), HttpStatusCode.OK, JSON_HEADERS)
                request.url.parameters["tag"] == null -> {
                    gate.await()
                    respond(page(note("2", "unfiltered")), HttpStatusCode.OK, JSON_HEADERS)
                }
                else -> error("the filtered chain never asks for a second page in this test")
            }
        }
        val vm = NotesViewModel(NotesApi(http))
        vm.refresh()
        idle()

        vm.loadMore()
        idle()
        // The chip tap starts a new chain whose page one happens to end on the same row, so
        // `cursor` reads exactly what the parked load-more asked against.
        vm.selectTag("work")
        idle()
        gate.complete(Unit)
        idle()

        assertEquals(listOf("a"), data(vm).value.notes.map { it.title })
    }
}
