package com.superin.app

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
    """[{"id":"todo","name":"todo","icon":"x","premium":false,"installed":true}]"""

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
    fun `a catalogue response a newer load superseded is dropped`() = runTest(dispatcher) {
        // The ordering refresh()'s own comment predicted: a pull issued while an install's
        // POST is still in flight asks the server a question whose answer is already out of
        // date, and without the guard that answer lands last and the installed app reads as
        // not installed.
        val installGate = CompletableDeferred<Unit>()
        val pullGate = CompletableDeferred<Unit>()
        var installed = false
        val http = platformHttp(dispatcher) { request ->
            when {
                request.method == HttpMethod.Post && request.url.encodedPath.endsWith("/install") -> {
                    installGate.await()
                    installed = true
                    respond("", HttpStatusCode.NoContent)
                }
                !installed -> {
                    // The pull's own request, issued while the install's POST is still in
                    // flight -- against pre-install server state. Held back so this stale
                    // answer lands after the install's own post-write reload, the losing
                    // order refresh()'s comment predicts.
                    pullGate.await()
                    respond(LIST_BODY_NOT_INSTALLED, HttpStatusCode.OK, JSON_HEADERS)
                }
                else -> respond(LIST_BODY_INSTALLED, HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = storeViewModel(http)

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
    }

    @Test
    fun `a superseded load's failure does not stamp an error over the newer catalogue`() = runTest(dispatcher) {
        // The catch needs the same guard as the success path. An older request failing says
        // nothing about the newer one that replaced it, and `failing()` keeps the payload --
        // so an unguarded catch adds an error line over a catalogue that loaded fine.
        val installGate = CompletableDeferred<Unit>()
        val pullFailure = CompletableDeferred<Unit>()
        var installed = false
        val http = platformHttp(dispatcher) { request ->
            when {
                request.method == HttpMethod.Post && request.url.encodedPath.endsWith("/install") -> {
                    installGate.await()
                    installed = true
                    respond("", HttpStatusCode.NoContent)
                }
                !installed -> {
                    // The pull's own request, issued while the install's POST is still in
                    // flight. It fails, and the failure is held back so it lands after the
                    // install's own post-write reload has already succeeded.
                    pullFailure.await()
                    respond("", HttpStatusCode.InternalServerError)
                }
                else -> respond(LIST_BODY_INSTALLED, HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = storeViewModel(http)

        vm.install("todo")
        dispatcher.scheduler.advanceUntilIdle()
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        installGate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()
        pullFailure.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()

        val state = vm.state.value as ScreenState.Data
        assertNull(state.error)
        assertEquals(true, state.value.apps.single().installed)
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
    }

    @Test
    fun `install failing with no catalog loaded yet is a ScreenState Error`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            when {
                request.method == HttpMethod.Post && request.url.encodedPath == "/v1/store/apps/todo/install" ->
                    respond(
                        """{"error":{"code":"unknown_app","params":{}}}""",
                        HttpStatusCode.NotFound,
                        JSON_HEADERS,
                    )
                request.method == HttpMethod.Get && request.url.encodedPath == "/v1/store/apps" -> respond(
                    LIST_BODY_NOT_INSTALLED,
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                else -> respond("", HttpStatusCode.NotFound)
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
        // Not still disabled: the id has to leave `pending` even on the failure path, or the
        // button stays dead and the user cannot retry.
        assertEquals(emptySet<String>(), failed.value.pending)

        failInstall = false
        vm.install("todo")
        dispatcher.scheduler.advanceUntilIdle()

        // Mid-retry: the error is already gone while the request is still in flight, so the
        // screen never shows last attempt's failure under this attempt's spinner. Only the
        // up-front clear in `mutate` can produce this -- loadCatalog has not run yet.
        val retrying = vm.state.value as ScreenState.Data
        assertNull(retrying.error)
        assertEquals(setOf("todo"), retrying.value.pending)

        retryAnswers.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()
        assertNull((vm.state.value as ScreenState.Data).error)
    }

    @Test
    fun `install posts to the server then refreshes the catalog`() = runTest(dispatcher) {
        var installCalled = false
        val http = platformHttp(dispatcher) { request ->
            when {
                request.method == HttpMethod.Post && request.url.encodedPath == "/v1/store/apps/todo/install" -> {
                    installCalled = true
                    respond("", HttpStatusCode.NoContent)
                }
                request.method == HttpMethod.Get && request.url.encodedPath == "/v1/store/apps" -> respond(
                    if (installCalled) LIST_BODY_INSTALLED else LIST_BODY_NOT_INSTALLED,
                    HttpStatusCode.OK,
                    JSON_HEADERS,
                )
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val vm = storeViewModel(http)

        vm.install("todo")
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(installCalled)
        val state = vm.state.value as ScreenState.Data
        assertEquals(true, state.value.apps.single().installed)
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
     * The catalog answer switches on the same deferred, so the refresh that follows a
     * completed install reports the app as installed.
     */
    private fun installOnDemand(gate: CompletableDeferred<Unit>) = platformHttp(dispatcher) { request ->
        if (request.method == HttpMethod.Post && request.url.encodedPath.endsWith("/install")) {
            gate.await()
            respond("", HttpStatusCode.NoContent)
        } else {
            respond(
                if (gate.isCompleted) LIST_BODY_INSTALLED else LIST_BODY_NOT_INSTALLED,
                HttpStatusCode.OK,
                JSON_HEADERS,
            )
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

        // What folding pending into Data actually buys: every observer reads the list
        // and the in-flight set out of one value, so the refreshed row and the id that
        // is no longer in flight arrive together. mutate() publishes the new catalog and
        // drops the id with no suspension point between the two writes, which is what
        // keeps that true -- open one and this assertion fails.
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
}
