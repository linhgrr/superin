package com.superin.app.store

import com.superin.app.JSON_HEADERS
import com.superin.app.platformHttp
import com.superin.app.storeViewModel
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.ScreenState
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private const val LIST_BODY_NOT_INSTALLED =
    """[{"id":"todo","name":"todo","icon":"x","premium":false,"installed":false}]"""
private const val LIST_BODY_INSTALLED =
    """[{"id":"todo","name":"todo","icon":"x","premium":false,"installed":true,"entitled":true}]"""

/** Notes installed, Journal not, both premium; Todo free. Notes' `entitled` is a placeholder. */
private fun premiumCatalogue(notesEntitled: Boolean) =
    """[{"id":"notes","name":"notes","icon":"x","premium":true,"installed":true,"entitled":$notesEntitled},
       {"id":"journal","name":"journal","icon":"x","premium":true,"installed":false,"entitled":false},
       {"id":"todo","name":"todo","icon":"x","premium":false,"installed":true,"entitled":true}]"""

@OptIn(ExperimentalCoroutinesApi::class)
class StoreViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `refresh loads catalog from real json response`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            assertEquals("/v1/store/apps", request.url.encodedPath)
            respond(LIST_BODY_NOT_INSTALLED, HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = storeViewModel(http)

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        val state = vm.state.value
        assertTrue(state is ScreenState.Data)
        assertEquals(false, (state as ScreenState.Data).value.apps.single().installed)
    }

    @Test
    fun `refresh surfaces a server error as ScreenState Error`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) {
            respond("not json", HttpStatusCode.InternalServerError, JSON_HEADERS)
        }
        val vm = storeViewModel(http)

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(vm.state.value is ScreenState.Error)
    }

    @Test
    fun `a pull that raced an install does not land its pre-install catalogue`() = runTest(dispatcher) {
        // A pull issued while an install's POST is in flight asks the server a question
        // whose answer is already out of date. The install's own success is what notices:
        // it re-asks, which cancels that load -- and a cancelled load resumes with
        // CancellationException instead of a value, so its answer can never assign. Those
        // two together are what retired the epoch counter this class used to carry.
        val installGate = CompletableDeferred<Unit>()
        val pullGate = CompletableDeferred<Unit>()
        var installed = false
        var listCalls = 0
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Post) {
                installGate.await()
                installed = true
                respond("", HttpStatusCode.NoContent)
            } else {
                listCalls++
                // Answered against the server state this request saw when it was issued,
                // which is what makes the second one stale rather than merely late.
                val body = if (installed) LIST_BODY_INSTALLED else LIST_BODY_NOT_INSTALLED
                // The pull's own request, held back so that if nothing cancelled it, its
                // pre-install answer would land last of all -- the losing order.
                if (listCalls == 2) pullGate.await()
                respond(body, HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = storeViewModel(http)

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        vm.install("todo")
        dispatcher.scheduler.advanceUntilIdle()
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        installGate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()
        pullGate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()

        val state = vm.state.value as ScreenState.Data
        assertEquals(true, state.value.apps.single().installed)
        // Three: the first load, the pull that raced the install, and the re-ask that
        // superseded it. Drop the re-ask and the pull is never cancelled, so its stale
        // answer lands over the flip -- which the assertion above catches; this one says
        // which mechanism was supposed to have stopped it.
        assertEquals(3, listCalls)
    }

    @Test
    fun `a cancelled load neither reports itself as a failure nor lands its answer`() = runTest(dispatcher) {
        // Cancellation is the whole guard against a stale catalogue landing now, so a
        // cancelled load has to stay both silent and inert. Silent: loadCatalog's
        // CancellationException arm has to come before its Exception arm, or the
        // cancellation is caught as a failure and `failing()` writes it -- Kotlin takes the
        // first matching clause and CancellationException IS an Exception, so that order is
        // the only thing keeping this true. Inert: the response released below has to reach
        // nothing.
        //
        // Sign-out is where both are observable rather than immediately overwritten. A
        // cancelled coroutine resumes at the moment of cancellation, so in a
        // refresh-supersedes-refresh shape the newer load's fresh `Data` replaces whatever
        // the cancelled one wrote before any assertion can see it; signOut resets to Loading
        // and launches nothing after it. The consequence is the one refreshIfUnloaded's
        // comment names: an Error stamped over that reset would open the NEXT account on the
        // previous session's failure.
        val gate = CompletableDeferred<Unit>()
        val http = platformHttp(dispatcher) {
            gate.await()
            respond(LIST_BODY_INSTALLED, HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = storeViewModel(http)

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        vm.signOut()
        dispatcher.scheduler.advanceUntilIdle()
        gate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue("expected Loading, was ${vm.state.value}", vm.state.value is ScreenState.Loading)
        assertNull(vm.entitledAppIds.value)
    }

    @Test
    fun `a failed refresh keeps the catalogue the user is reading`() = runTest(dispatcher) {
        // loadCatalog used to assign Error unconditionally, so a refresh failing over a
        // loaded catalogue blanked it -- against the rule the state's own KDoc states.
        // Shell calls refresh() on sign-in, so this is not a hypothetical path.
        var requestCount = 0
        val http = platformHttp(dispatcher) {
            requestCount++
            if (requestCount == 1) {
                respond(LIST_BODY_NOT_INSTALLED, HttpStatusCode.OK, JSON_HEADERS)
            } else {
                respond("", HttpStatusCode.ServiceUnavailable)
            }
        }
        val vm = storeViewModel(http)

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        val state = vm.state.value
        assertTrue("expected ScreenState.Data, was $state", state is ScreenState.Data)
        assertEquals(1, (state as ScreenState.Data).value.apps.size)
        assertNotNull(state.error)
        assertTrue("a failed catalogue reload offers Retry", state.reloadFailed)

        vm.errorShown()
        dispatcher.scheduler.advanceUntilIdle()

        val cleared = vm.state.value as ScreenState.Data
        assertNull(cleared.error)
        assertEquals(false, cleared.reloadFailed)
        assertEquals(1, cleared.value.apps.size)
    }

    @Test
    fun `install failing with no catalog loaded yet is a ScreenState Error`() = runTest(dispatcher) {
        // No catalogue branch, and the fixture is complete without one: a failed mutation
        // reloads nothing, so a GET reaching here at all would mean this class had regained
        // a reload.
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Post && request.url.encodedPath == "/v1/store/apps/todo/install") {
                respond(
                    """{"error":{"code":"unknown_app","params":{}}}""",
                    HttpStatusCode.NotFound,
                    JSON_HEADERS,
                )
            } else {
                respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = storeViewModel(http)

        vm.install("todo")
        dispatcher.scheduler.advanceUntilIdle()

        // No refresh() first, so there is no list to preserve -- the whole state becoming
        // Error is correct here, and is the only case that still does (see the test below).
        //
        // PlatformHttp's response validator turns the 404 into an ApiException carrying the
        // parsed error code, rather than the response being silently swallowed and treated as
        // a successful install.
        val state = vm.state.value
        assertTrue("expected ScreenState.Error but was $state", state is ScreenState.Error)
        // The fixture above carries a real `unknown_app` envelope, not just a bare 404 — assert
        // the resource id toUserMessage() maps it to, so that fixture is actually load-bearing.
        // A plain JVM unit test cannot render string resources, so this compares the id, never
        // rendered text.
        assertEquals(
            com.superin.platform.sdk.R.string.superin_error_unknown_app,
            (state as ScreenState.Error).message.res,
        )
    }

    @Test
    fun `a failed install keeps the catalog and reports the error beside it`() = runTest(dispatcher) {
        var failInstall = true
        // The retry is gated so the in-flight window is observable. Without that, the only
        // reachable assertion about the error clearing is the one after loadCatalog has
        // already replaced the whole value with a fresh `Data` -- which would hold whether
        // or not `mutate` clears the error up front, i.e. it would not test the clearing.
        val retryAnswers = CompletableDeferred<Unit>()
        val http = platformHttp(dispatcher) { request ->
            when {
                !request.url.encodedPath.endsWith("/install") ->
                    respond(LIST_BODY_NOT_INSTALLED, HttpStatusCode.OK, JSON_HEADERS)
                failInstall -> respond(
                    """{"error":{"code":"unknown_app","params":{}}}""",
                    HttpStatusCode.NotFound,
                    JSON_HEADERS,
                )
                else -> {
                    retryAnswers.await()
                    respond("", HttpStatusCode.NoContent)
                }
            }
        }
        val vm = storeViewModel(http)

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        vm.install("todo")
        dispatcher.scheduler.advanceUntilIdle()

        // The whole point: a network blip on one install used to replace the screen with a
        // full-page error and lose the catalog. The list the user is reading survives, and
        // the failure rides along on it.
        val failed = vm.state.value as ScreenState.Data
        assertEquals(1, failed.value.apps.size)
        assertEquals(
            com.superin.platform.sdk.R.string.superin_error_unknown_app,
            failed.error?.res,
        )
        // Still not installed: the flip belongs to the success path only. Applying it before
        // the response is optimistic UI, and this screen has no way to take it back -- the
        // row would offer Open for an entitlement the server never granted.
        assertEquals(false, failed.value.apps.single().installed)
        assertEquals("a failed action never offers Retry", false, failed.reloadFailed)
        // Not still disabled: the id has to leave `pending` even on the failure path, or the
        // button stays dead and the user cannot retry.
        assertEquals(emptySet<String>(), failed.value.pending)

        failInstall = false
        vm.install("todo")
        dispatcher.scheduler.advanceUntilIdle()

        // Mid-retry: the error is already gone while the request is still in flight, so the
        // screen never shows last attempt's failure under this attempt's spinner. Only the
        // up-front clear in `mutate` can produce this -- nothing else writes the state
        // between the tap and the response.
        val retrying = vm.state.value as ScreenState.Data
        assertNull(retrying.error)
        assertEquals(setOf("todo"), retrying.value.pending)

        retryAnswers.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()
        assertNull((vm.state.value as ScreenState.Data).error)
    }

    @Test
    fun `install posts to the server then flips the row without re-reading the catalogue`() = runTest(dispatcher) {
        var installCalled = false
        var listCalls = 0
        val http = platformHttp(dispatcher) { request ->
            when {
                request.method == HttpMethod.Post && request.url.encodedPath == "/v1/store/apps/todo/install" -> {
                    installCalled = true
                    respond("", HttpStatusCode.NoContent)
                }
                request.method == HttpMethod.Get && request.url.encodedPath == "/v1/store/apps" -> {
                    listCalls++
                    // Not installed, whatever the POST did: the row below can only read
                    // `installed = true` off the local flip, never off this answer.
                    respond(LIST_BODY_NOT_INSTALLED, HttpStatusCode.OK, JSON_HEADERS)
                }
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = storeViewModel(http)

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        vm.install("todo")
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(installCalled)
        val state = vm.state.value as ScreenState.Data
        assertEquals(true, state.value.apps.single().installed)
        // One GET, the refresh's own: a mutation applies what its own response already told
        // it. The reload this used to issue cost a round trip and could only disagree with
        // the POST by being older than it.
        assertEquals(1, listCalls)
    }

    @Test
    fun `an app the agent added shows as installed without a request`() = runTest(dispatcher) {
        val paths = mutableListOf<String>()
        val http = platformHttp(dispatcher) { request ->
            paths += request.url.encodedPath
            respond(LIST_BODY_NOT_INSTALLED, HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = storeViewModel(http)
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        paths.clear()

        vm.installedByAgent("todo")
        dispatcher.scheduler.advanceUntilIdle()

        val row = (vm.state.value as ScreenState.Data).value.apps.single()
        assertEquals(true, row.installed)
        assertEquals(true, row.entitled)
        assertTrue("no request: $paths", paths.isEmpty())
    }

    @Test
    fun `a pull in flight when the agent installs does not land its pre-install catalogue`() = runTest(dispatcher) {
        val pullGate = CompletableDeferred<Unit>()
        var listCalls = 0
        val http = platformHttp(dispatcher) {
            listCalls++
            // The pull (second GET) was issued before the install and answers with the old state, late.
            val body = if (listCalls <= 2) LIST_BODY_NOT_INSTALLED else LIST_BODY_INSTALLED
            if (listCalls == 2) pullGate.await()
            respond(body, HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = storeViewModel(http)
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        vm.installedByAgent("todo")
        dispatcher.scheduler.advanceUntilIdle()
        pullGate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(true, (vm.state.value as ScreenState.Data).value.apps.single().installed)
        // First load, the stale pull, and the re-ask that superseded it.
        assertEquals(3, listCalls)
    }

    @Test
    fun `an agent install leaves a user install of the same app in flight`() = runTest(dispatcher) {
        val installGate = CompletableDeferred<Unit>()
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Post) {
                installGate.await()
                respond("", HttpStatusCode.NoContent)
            } else {
                respond(LIST_BODY_NOT_INSTALLED, HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = storeViewModel(http)
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        vm.install("todo")
        dispatcher.scheduler.advanceUntilIdle()

        vm.installedByAgent("todo")
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue("todo" in (vm.state.value as ScreenState.Data).value.pending)
        installGate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue((vm.state.value as ScreenState.Data).value.pending.isEmpty())
    }

    @Test
    fun `Install on an unentitled premium row opens billing instead of setting an error`() = runTest(dispatcher) {
        // premium_required is the server refusing an Install the user cannot pay for yet
        // -- the billing screen IS the response to that, not a dead error message, so this
        // asserts openBilling fires and that the ordinary failing() path does not.
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Post && request.url.encodedPath == "/v1/store/apps/premium-app/install") {
                respond(
                    """{"error":{"code":"premium_required","params":{}}}""",
                    HttpStatusCode.Forbidden,
                    JSON_HEADERS,
                )
            } else {
                respond(
                    """[{"id":"premium-app","name":"premium-app","icon":"x","premium":true,"installed":false}]""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
            }
        }
        val vm = storeViewModel(http)
        // backgroundScope, so this collector is cancelled with the test -- same idiom as
        // the `pending` collector further down this file.
        val opened = mutableListOf<String>()
        backgroundScope.launch { vm.openBilling.collect { opened += it } }
        dispatcher.scheduler.advanceUntilIdle()

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        vm.install("premium-app")
        dispatcher.scheduler.advanceUntilIdle()
        // A SharedFlow emission to a backgroundScope collector is the same trap as the
        // `pending` test below: advanceUntilIdle() drains the foreground work that calls
        // emit(), but the collector's own resumption is a background task queued at that
        // same virtual time, so it needs one more runCurrent() to actually land in `opened`.
        dispatcher.scheduler.runCurrent()

        assertEquals(listOf("premium-app"), opened)
        val state = vm.state.value as ScreenState.Data
        // The mutation this test exists to catch: `premium_required` still only setting
        // `failing()` looks identical from `opened` alone if the error also happened to be
        // null for some other reason, so `error` is asserted directly.
        assertNull(state.error)
        assertEquals(false, state.value.apps.single().installed)
        assertEquals(emptySet<String>(), state.value.pending)
    }

    @Test
    fun `install on a free app never opens billing`() = runTest(dispatcher) {
        // The other half of the mutation table: the premium_required branch must not
        // fire for the ordinary path every other Install test exercises.
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Post && request.url.encodedPath == "/v1/store/apps/todo/install") {
                respond("", HttpStatusCode.NoContent)
            } else {
                respond(LIST_BODY_NOT_INSTALLED, HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = storeViewModel(http)
        val opened = mutableListOf<String>()
        backgroundScope.launch { vm.openBilling.collect { opened += it } }
        dispatcher.scheduler.advanceUntilIdle()

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        vm.install("todo")
        dispatcher.scheduler.advanceUntilIdle()
        dispatcher.scheduler.runCurrent()

        // The positive half `opened.isEmpty()` needs to be worth anything: the install
        // itself has to have gone through, or an install that silently did nothing at all
        // would pass this test for the wrong reason.
        assertEquals(true, (vm.state.value as ScreenState.Data).value.apps.single().installed)
        assertTrue("a free install should never open billing: $opened", opened.isEmpty())
    }

    @Test
    fun `uninstall drops the row's entitlement, and entitledAppIds with it`() = runTest(dispatcher) {
        // The other direction of the same flip, and the one whose wrong answer looks right:
        // `installed = true` for both would leave an uninstalled app still reading as
        // entitled, which is routeForCard handing out a route the server will refuse.
        var deleted: String? = null
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Delete) {
                deleted = request.url.encodedPath
                respond("", HttpStatusCode.NoContent)
            } else {
                respond(LIST_BODY_INSTALLED, HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = storeViewModel(http)

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(setOf("todo"), vm.entitledAppIds.value)

        vm.uninstall("todo")
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals("/v1/store/apps/todo/install", deleted)
        val state = vm.state.value as ScreenState.Data
        assertEquals(false, state.value.apps.single().installed)
        // Derived off the same holder, so a flip that never reloads still has to reach it.
        assertEquals(emptySet<String>(), vm.entitledAppIds.value)
    }

    @Test
    fun `a second install of the same app while one is in flight is ignored`() = runTest(dispatcher) {
        var installCalls = 0
        val http = platformHttp(dispatcher) { request ->
            when {
                request.url.encodedPath == "/v1/store/apps/todo/install" -> {
                    installCalls++
                    respond("", HttpStatusCode.NoContent)
                }
                else -> respond(LIST_BODY_NOT_INSTALLED, HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = storeViewModel(http)

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        vm.install("todo")
        vm.install("todo")
        dispatcher.scheduler.advanceUntilIdle()

        // Two taps, one request: otherwise the two responses race and the
        // list can settle on the pre-install state.
        assertEquals(1, installCalls)
    }

    @Test
    fun `installing one app does not block installing another`() = runTest(dispatcher) {
        // The guard must be per app id, not a global lock, or the UI feels broken.
        val installs = mutableListOf<String>()
        val http = platformHttp(dispatcher) { request ->
            if (request.url.encodedPath.endsWith("/install")) {
                installs += request.url.encodedPath
                respond("", HttpStatusCode.NoContent)
            } else {
                respond(
                    """[{"id":"todo","name":"todo","icon":"x","premium":false,"installed":false},{"id":"notes","name":"notes","icon":"x","premium":false,"installed":false}]""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
            }
        }
        val vm = storeViewModel(http)

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        vm.install("todo")
        vm.install("notes")
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(2, installs.size)
    }

    /**
     * An install that only answers when the test says so.
     *
     * "In flight" has to be a fact about the server rather than an artefact of a
     * scheduler the test declines to advance: `state` is a `stateIn` flow, so it
     * publishes nothing at all until the scheduler runs, and a test that could not
     * call advanceUntilIdle() could not observe the state under test.
     *
     * The catalogue always answers "not installed", so every `installed = true` the tests
     * below read came from the local flip and from nothing else.
     */
    private fun installOnDemand(gate: CompletableDeferred<Unit>) = platformHttp(dispatcher) { request ->
        if (request.method == HttpMethod.Post && request.url.encodedPath.endsWith("/install")) {
            gate.await()
            respond("", HttpStatusCode.NoContent)
        } else {
            respond(LIST_BODY_NOT_INSTALLED, HttpStatusCode.OK, JSON_HEADERS)
        }
    }

    @Test
    fun `an install in flight is pending on the same snapshot that carries the list`() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val vm = storeViewModel(installOnDemand(gate))

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        vm.install("todo")
        dispatcher.scheduler.advanceUntilIdle()

        // Read off the Data snapshot rather than a flow of its own: an in-flight id
        // only means anything next to a list of rows for it to point at, which is why
        // it lives on Data and not beside it.
        assertEquals(setOf("todo"), (vm.state.value as ScreenState.Data).value.pending)

        gate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()

        val settled = vm.state.value as ScreenState.Data
        assertEquals(emptySet<String>(), settled.value.pending)
        assertEquals(true, settled.value.apps.single().installed)
    }

    @Test
    fun `a refresh landing while an install is in flight leaves it pending`() = runTest(dispatcher) {
        // Reachable with one pull: the row keeps its button while its POST is out, and the
        // catalogue answer can beat that POST home. `pending` belongs to the request, not to
        // the list, so a load that replaces the list has to carry it through -- otherwise the
        // button re-enables under an install that has not answered, and a second tap
        // double-POSTs. Structural while these were two flows; a `copy` that has to say so
        // now.
        val gate = CompletableDeferred<Unit>()
        val vm = storeViewModel(installOnDemand(gate))
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        vm.install("todo")
        dispatcher.scheduler.advanceUntilIdle()

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(setOf("todo"), (vm.state.value as ScreenState.Data).value.pending)
    }

    @Test
    fun `no snapshot reports an app installed while its own install is still pending`() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val vm = storeViewModel(installOnDemand(gate))

        // backgroundScope, so the collector is cancelled with the test rather than
        // keeping runTest waiting on a flow that never completes.
        val seen = mutableListOf<ScreenState<StoreContent>>()
        backgroundScope.launch { vm.state.collect { seen += it } }
        dispatcher.scheduler.advanceUntilIdle()

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        vm.install("todo")
        dispatcher.scheduler.advanceUntilIdle()
        gate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()
        // runCurrent, and not only advanceUntilIdle: advanceUntilIdle drains foreground
        // work and returns, leaving a task already queued at the current virtual time for
        // a backgroundScope coroutine unrun. The collector therefore lags one emission
        // behind, and without this the post-install snapshot -- the only one this test
        // actually cares about -- never reaches `seen`. The installed-app guard below is
        // what caught that; the primary assertion could not.
        dispatcher.scheduler.runCurrent()

        // What one holder actually buys: every observer reads the catalogue and the
        // in-flight set out of one value, and each of mutate()'s outcomes writes that pair
        // in a single update -- so the flipped row and the id that is no longer in flight
        // cannot arrive apart. Split them back into two writes and this assertion is a
        // promise about the dispatcher again rather than about the code: measured, the two
        // adjacent writes it replaced tore about one emission in eleven thousand off
        // `Main.immediate`, and never once on it (see StoreViewModel.Snapshot).
        assertTrue(
            "a snapshot showed a finished install still spinning: $seen",
            seen.none { snapshot ->
                snapshot is ScreenState.Data &&
                    snapshot.value.apps.any { it.installed && it.id in snapshot.value.pending }
            },
        )
        // Both guards exist because the assertion above is a `none {}`: it holds
        // vacuously unless some snapshot actually carried a pending id, and unless some
        // snapshot actually reported an app installed.
        assertTrue(
            "never saw an installed app in $seen",
            seen.any { it is ScreenState.Data && it.value.apps.any { app -> app.installed } },
        )
        assertTrue(
            "never saw a pending install in $seen",
            seen.any {
                it is ScreenState.Data && it.value.pending.isNotEmpty()
            },
        )
    }

    @Test
    fun `overlapping refreshes do not stack`() = runTest(dispatcher) {
        var listCalls = 0
        val http = platformHttp(dispatcher) {
            listCalls++
            respond("[]", HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = storeViewModel(http)

        vm.refresh()
        vm.refresh()
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        // The newest refresh wins; the earlier ones are cancelled rather
        // than all three landing in an arbitrary order.
        assertEquals(1, listCalls)
    }

    @Test
    fun `entitledAppIds is null until the catalog answers, then holds the installed ids`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { respond(LIST_BODY_INSTALLED, HttpStatusCode.OK, JSON_HEADERS) }
        val vm = storeViewModel(http)

        // Null, not emptySet: routeForCard falls back when entitlement is unknown, and
        // conflating the two would treat every app as uninstalled while the request is
        // merely in flight.
        assertNull(vm.entitledAppIds.value)

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(setOf("todo"), vm.entitledAppIds.value)
    }

    @Test
    fun `entitledAppIds excludes an app that is in the catalog but not installed`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { respond(LIST_BODY_NOT_INSTALLED, HttpStatusCode.OK, JSON_HEADERS) }
        val vm = storeViewModel(http)

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        // Empty, not null: the catalog answered, and it said nothing is entitled.
        assertEquals(emptySet<String>(), vm.entitledAppIds.value)
    }

    @Test
    fun `a locked install stays in the catalogue but out of entitledAppIds`() = runTest(dispatcher) {
        // The two readers of this ViewModel need opposite answers about the same row: the
        // Apps tab must keep listing it (it owns Uninstall) and `routeForCard` must stop
        // routing to it (the server would refuse the call). Splitting `installed` from
        // `entitled` is what lets one value serve both, and this pins that both still get
        // the answer they need from it.
        val body = """
            [{"id":"notes","name":"Notes","icon":"y","premium":true,"installed":true,"entitled":false}]
        """.trimIndent()
        val http = platformHttp(dispatcher) { respond(body, HttpStatusCode.OK, JSON_HEADERS) }
        val vm = storeViewModel(http)

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(emptySet<String>(), vm.entitledAppIds.value)
        assertEquals(listOf("notes"), (vm.state.value as ScreenState.Data).value.installed().map { it.id })
    }

    @Test
    fun `signing out leaves nothing of the account behind`() = runTest(dispatcher) {
        // This ViewModel is Activity-scoped, so it outlives the shell a sign-out tears
        // down: whatever survives here is what the NEXT account sees on first launch --
        // including entitledAppIds, which says what someone paid for.
        val http = platformHttp(dispatcher) { respond(LIST_BODY_INSTALLED, HttpStatusCode.OK, JSON_HEADERS) }
        val vm = storeViewModel(http)
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(setOf("todo"), vm.entitledAppIds.value)

        vm.signOut()
        dispatcher.scheduler.advanceUntilIdle()

        // Loading, not an empty list: the next account's entitlement is unknown, and
        // "not known yet" must not collapse into "nothing installed" (see installedApps).
        assertTrue(vm.state.value is ScreenState.Loading)
        assertNull(vm.entitledAppIds.value)
    }

    @Test
    fun `an install in flight when the account signs out cannot land in the next one`() = runTest(dispatcher) {
        // Reachable in two taps: the Profile tab and its sign-out button are both live
        // while an install runs. Without the cancellation the post-install reload would
        // publish the signed-out account's catalogue over the reset.
        val gate = CompletableDeferred<Unit>()
        val vm = storeViewModel(installOnDemand(gate))
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        vm.install("todo")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(setOf("todo"), (vm.state.value as ScreenState.Data).value.pending)

        vm.signOut()
        gate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(vm.state.value is ScreenState.Loading)
        assertNull(vm.entitledAppIds.value)
    }

    @Test
    fun `entitledAppIds stays null when the catalog request fails`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { respond("", HttpStatusCode.InternalServerError, JSON_HEADERS) }
        val vm = storeViewModel(http)

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(vm.state.value is ScreenState.Error)
        assertNull(vm.entitledAppIds.value)
    }

    @Test
    fun `refreshIfUnloaded loads once, then not again over a loaded catalogue`() = runTest(dispatcher) {
        // `Shell`'s LaunchedEffect(Unit) is rebuilt on every configuration change while this
        // Activity-scoped ViewModel is not, so the second call here is what a rotation does.
        // Unguarded it costs a request and paints a pull indicator over standing content.
        var listCalls = 0
        val http = platformHttp(dispatcher) {
            listCalls++
            respond(LIST_BODY_NOT_INSTALLED, HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = storeViewModel(http)

        vm.refreshIfUnloaded()
        dispatcher.scheduler.advanceUntilIdle()
        vm.refreshIfUnloaded()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, listCalls)
    }

    @Test
    fun `refreshIfUnloaded loads again after a load that failed`() = runTest(dispatcher) {
        // ScreenState.Error is "a first load that produced nothing to keep" -- equally
        // unloaded. A predicate that only asked about Loading would leave a launch that
        // failed offline stuck on the error screen: the effect that would have retried it
        // no longer fires on its own, and this is the catalogue's one entry point.
        var listCalls = 0
        val http = platformHttp(dispatcher) {
            listCalls++
            if (listCalls == 1) {
                respond("", HttpStatusCode.ServiceUnavailable)
            } else {
                respond(LIST_BODY_NOT_INSTALLED, HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = storeViewModel(http)

        vm.refreshIfUnloaded()
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.state.value is ScreenState.Error)

        vm.refreshIfUnloaded()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(2, listCalls)
        assertTrue(vm.state.value is ScreenState.Data)
    }

    @Test
    fun `refreshIfUnloaded loads again after a sign-out`() = runTest(dispatcher) {
        // signOut returns the state to Loading precisely so the next account's catalogue is
        // "unknown" rather than "empty", which is what makes Loading the whole predicate:
        // a sign-in after a sign-out has to load, and a rotation must not.
        var listCalls = 0
        val http = platformHttp(dispatcher) {
            listCalls++
            respond(LIST_BODY_NOT_INSTALLED, HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = storeViewModel(http)

        vm.refreshIfUnloaded()
        dispatcher.scheduler.advanceUntilIdle()
        vm.signOut()
        vm.refreshIfUnloaded()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(2, listCalls)
    }

    @Test
    fun `an entitlement rejection reloads the catalogue`() = runTest(dispatcher) {
        // The server re-reads the UserApp row and live premium state on every plugin
        // request, so a refusal is the authority saying this client's picture is wrong.
        // Re-reading it is what stops the Apps tab offering `Open` on a row whose
        // entitlement is gone -- a tap the user can only answer with a 403.
        var listCalls = 0
        val rejections = MutableSharedFlow<Unit>()
        val http = platformHttp(dispatcher) {
            listCalls++
            respond(LIST_BODY_NOT_INSTALLED, HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = StoreViewModel(StoreApi(http), rejections)
        // Drains the init collector's subscription before the emit: this flow buffers
        // nothing for an absent subscriber.
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(0, listCalls)

        rejections.emit(Unit)
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, listCalls)
        assertTrue(vm.state.value is ScreenState.Data)
    }

    @Test
    fun `entitlement rejections still reload after a sign-out`() = runTest(dispatcher) {
        // The collector lives in `viewModelScope`, not in `work`. `signOut` cancels `work`'s
        // children, so a collector parented there would die with the first sign-out and
        // leave every account after it deaf to rejections for the life of the Activity --
        // and this ViewModel is Activity-scoped, so that is until the process dies.
        var listCalls = 0
        val rejections = MutableSharedFlow<Unit>()
        val http = platformHttp(dispatcher) {
            listCalls++
            respond(LIST_BODY_NOT_INSTALLED, HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = StoreViewModel(StoreApi(http), rejections)
        dispatcher.scheduler.advanceUntilIdle()

        vm.signOut()
        rejections.emit(Unit)
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, listCalls)
    }

    @Test
    fun `the catalogue accessor yields every row, installed or not, and none before it loads`() {
        // Two things the Chat tab depends on, and both are easy to get wrong in the same
        // one-line body. It reads this for a card's app name and icon, so it needs the
        // *whole* catalogue: narrowing to installed() would leave a card about an app the
        // user has since uninstalled with no name at all. And Loading has to be empty
        // rather than a throw, because the Chat tab renders before the Store answers --
        // which is the opposite of installedApps' contract one function above, where
        // "unanswered" must stay distinguishable from "installed nothing".
        val loaded = ScreenState.Data(
            StoreContent(
                listOf(
                    StoreAppOut(
                        id = "todo",
                        name = "Todo",
                        icon = "x",
                        premium = false,
                        installed = true,
                        entitled = true,
                    ),
                    StoreAppOut(id = "notes", name = "Notes", icon = "y", premium = false, installed = false),
                ),
            ),
        )

        assertEquals(listOf("todo", "notes"), loaded.apps.map { it.id })
        assertEquals(emptyList<StoreAppOut>(), ScreenState.Loading.apps)
    }

    @Test
    fun `a successful install emits its id once, and uninstall emits nothing`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Post) {
                respond("", HttpStatusCode.NoContent)
            } else {
                respond(LIST_BODY_NOT_INSTALLED, HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = storeViewModel(http)
        val installed = mutableListOf<String>()
        backgroundScope.launch { vm.installed.collect { installed += it } }
        dispatcher.scheduler.advanceUntilIdle()

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        vm.install("todo")
        dispatcher.scheduler.advanceUntilIdle()
        dispatcher.scheduler.runCurrent()
        assertEquals(listOf("todo"), installed)

        vm.uninstall("todo")
        dispatcher.scheduler.advanceUntilIdle()
        dispatcher.scheduler.runCurrent()
        assertEquals(listOf("todo"), installed)
    }

    @Test
    fun `a premium_required refusal opens billing and installs nothing`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Post) {
                respond("""{"error":{"code":"premium_required","params":{}}}""", HttpStatusCode.Forbidden, JSON_HEADERS)
            } else {
                respond(LIST_BODY_NOT_INSTALLED, HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = storeViewModel(http)
        val installed = mutableListOf<String>()
        val billing = mutableListOf<String>()
        backgroundScope.launch { vm.installed.collect { installed += it } }
        backgroundScope.launch { vm.openBilling.collect { billing += it } }
        dispatcher.scheduler.advanceUntilIdle()

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        vm.install("todo")
        dispatcher.scheduler.advanceUntilIdle()
        dispatcher.scheduler.runCurrent()

        assertEquals(emptyList<String>(), installed)
        assertEquals(listOf("todo"), billing)
    }

    @Test
    fun `installs in a row never wait on the installed collector`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Post) {
                respond("", HttpStatusCode.NoContent)
            } else {
                respond(
                    """[{"id":"a","name":"a","icon":"x","premium":false,"installed":false,"entitled":true},
                       {"id":"b","name":"b","icon":"x","premium":false,"installed":false,"entitled":true},
                       {"id":"c","name":"c","icon":"x","premium":false,"installed":false,"entitled":true}]""",
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
            }
        }
        val vm = storeViewModel(http)
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        listOf("a", "b", "c").forEach { vm.install(it) }
        dispatcher.scheduler.advanceUntilIdle()

        val state = vm.state.value as ScreenState.Data
        assertEquals(emptySet<String>(), state.value.pending)
        assertEquals(listOf(true, true, true), state.value.apps.map { it.installed })
    }

    // -- Premium follows the plan (v0.3.0 bug 2) --------------------------------------------
    //
    // Prod 2026-10-06: a 403 reloaded the catalogue mid-renewal (Notes `entitled=false`), the
    // server was premium again seconds later, and nothing reloaded it -- Profile said Premium
    // while My apps said "Premium ended" until each tile was tapped. The plan is the one source.

    private fun premiumStore(notesEntitled: Boolean) = storeViewModel(
        platformHttp(dispatcher) { respond(premiumCatalogue(notesEntitled), HttpStatusCode.OK, JSON_HEADERS) },
    )

    private fun ScreenState<StoreContent>.entitledById() =
        (this as ScreenState.Data).value.apps.associate { it.id to it.entitled }

    @Test
    fun `an active plan unlocks an installed premium app the catalogue still reports locked`() = runTest(dispatcher) {
        val vm = premiumStore(notesEntitled = false)
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        vm.premiumChanged(true)
        dispatcher.scheduler.advanceUntilIdle()

        // Journal stays locked: not installed is not entitled, whatever the plan.
        assertEquals(mapOf("notes" to true, "journal" to false, "todo" to true), vm.state.value.entitledById())
        assertEquals(setOf("notes", "todo"), vm.entitledAppIds.value)
    }

    @Test
    fun `a lapsed plan locks an installed premium app the catalogue reported entitled`() = runTest(dispatcher) {
        val vm = premiumStore(notesEntitled = true)
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        vm.premiumChanged(false)
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(mapOf("notes" to false, "journal" to false, "todo" to true), vm.state.value.entitledById())
        assertEquals(setOf("todo"), vm.entitledAppIds.value)
    }

    @Test
    fun `a catalogue that loads after the plan is known still follows the plan`() = runTest(dispatcher) {
        // The order in the incident: the plan said premium, then a reload answered locked.
        val vm = premiumStore(notesEntitled = false)
        vm.premiumChanged(true)

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(true, vm.state.value.entitledById()["notes"])
    }

    @Test
    fun `an unknown plan leaves the catalogue's own answer`() = runTest(dispatcher) {
        // From a lapsed plan to an unknown one: reading null as "locked" would stay red here.
        val vm = premiumStore(notesEntitled = true)
        vm.refresh()
        vm.premiumChanged(false)
        dispatcher.scheduler.advanceUntilIdle()

        vm.premiumChanged(null)
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(true, vm.state.value.entitledById()["notes"])
    }

    @Test
    fun `a catalogue load asks for the plan to be re-read`() = runTest(dispatcher) {
        val vm = premiumStore(notesEntitled = true)
        var asks = 0
        backgroundScope.launch { vm.planStale.collect { asks++ } }
        dispatcher.scheduler.runCurrent()

        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        dispatcher.scheduler.runCurrent()

        assertEquals(1, asks)
    }

    @Test
    fun `an install asks for the plan to be re-read`() = runTest(dispatcher) {
        // The tile tap that used to unlock a stale tile: the server just answered 204.
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Post) {
                respond("", HttpStatusCode.NoContent)
            } else {
                respond(premiumCatalogue(notesEntitled = false), HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = storeViewModel(http)
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        var asks = 0
        backgroundScope.launch { vm.planStale.collect { asks++ } }
        dispatcher.scheduler.runCurrent()

        vm.install("journal")
        dispatcher.scheduler.advanceUntilIdle()
        dispatcher.scheduler.runCurrent()

        assertEquals(1, asks)
    }
}
