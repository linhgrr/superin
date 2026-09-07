package com.superin.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.toUserMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

sealed interface StoreUiState {
    data object Loading : StoreUiState

    /**
     * @param pending app ids with an install/uninstall in flight, so the row's button
     *   can disable itself. Lives on the state rather than beside it -- see
     *   `StoreViewModel.state`.
     * @param error the last install/uninstall failure, if any. Carried *with* the list
     *   rather than replacing it with [Error]: one failed install must not blank a
     *   catalog the user is still reading. [Error] is for a first load that produced no
     *   list to keep.
     */
    data class Data(
        val apps: List<StoreAppOut>,
        val pending: Set<String> = emptySet(),
        val error: UserMessage? = null,
    ) : StoreUiState

    data class Error(val message: UserMessage) : StoreUiState
}

/**
 * The apps this user has installed (per-user `UserApp` entitlement), or null when that
 * is not known yet.
 *
 * [Loading] and [Error] both yield null, never `emptyList()` -- "the Store request
 * hasn't answered" and "the user has installed nothing" are different facts, and a
 * caller that conflated them would treat every app as uninstalled the moment a request
 * is merely slow or fails (see routeForCard's entitledAppIds, which relies on this
 * distinction).
 *
 * One pure, tested source of truth for this translation rather than two composables
 * (`Shell`, `AppsScreen`) each unwrapping [StoreUiState] the same way: the same class of
 * gap that produced Task 9's bug and Task 10's first two fix rounds is "correct pure
 * logic fed an untested or duplicated value".
 */
fun installedApps(state: StoreUiState): List<StoreAppOut>? =
    (state as? StoreUiState.Data)?.apps?.filter { it.installed }

class StoreViewModel(private val api: StoreApi) : ViewModel() {
    private val catalog = MutableStateFlow<StoreUiState>(StoreUiState.Loading)

    /**
     * App ids with an install/uninstall in flight.
     *
     * Deliberately not held only inside the catalog's [StoreUiState.Data] value: its
     * lifetime is the request's, not the list's. [loadCatalog] replaces the whole state
     * on every refresh and [mutate] can replace it with [StoreUiState.Error], and an
     * in-flight id has to survive both -- otherwise the re-entrancy guard in [mutate]
     * loses its memory and a second tap double-POSTs. It is joined to the list in
     * [state], which is the only place the two are ever read together.
     *
     * No `_` prefix, unlike `AuthViewModel._state`/`ChatViewModel._state`: ktlint's
     * backing-property-naming rule allows `_x` only where a public `x` exists, and
     * neither this nor [catalog] is published under its own name any more. Renaming them
     * back for consistency would fail the build.
     */
    private val inFlight = MutableStateFlow<Set<String>>(emptySet())

    /**
     * Everything the store screen renders, in one snapshot.
     *
     * `combine` rather than two public flows: the screen needs the list and the
     * in-flight set to agree, and one value is the only way to promise it (same reason
     * [ChatUiState] replaced four flows). As two flows, nothing in the *types* stopped
     * an observer pairing this emission's list with the previous emission's in-flight
     * set; that the old shape did not visibly misrender was a property of the two writes
     * in [mutate] happening to be adjacent and Compose happening to batch per frame, not
     * of anything enforced. `StoreViewModelTest`'s coherence test now pins that
     * adjacency -- it fails the moment a suspension point opens between those writes.
     *
     * It also removes the second `collectAsStateWithLifecycle` the screen had to hoist
     * out of `items {}` to avoid one collector per visible row, and leaves one public
     * member fewer for a screen redesign to know about.
     *
     * `Eagerly`, matching [entitledAppIds]: both upstreams are in-memory StateFlows, so
     * there is no subscription to release and nothing to pay for keeping it hot.
     */
    val state: StateFlow<StoreUiState> = combine(catalog, inFlight) { snapshot, pending ->
        if (snapshot is StoreUiState.Data) snapshot.copy(pending = pending) else snapshot
    }.stateIn(viewModelScope, SharingStarted.Eagerly, StoreUiState.Loading)

    /**
     * Ids of the apps this user is entitled to, or null while that is not yet known.
     *
     * Derived here rather than in the composable that consumes it: it is the input to
     * `routeForCard`, so it is business logic, and a `MainActivity` that computes it
     * inline puts a routing decision inside a UI file that a screen redesign is free to
     * rewrite. Null propagates deliberately -- see [installedApps] for why "not known
     * yet" and "nothing installed" must not collapse into the same value.
     *
     * `Eagerly`, matching `TodoViewModel.hasMore`: the upstream is an in-memory
     * StateFlow, so there is no subscription to release and nothing to pay for keeping
     * it hot.
     */
    val entitledAppIds: StateFlow<Set<String>?> = catalog
        .map { snapshot -> installedApps(snapshot)?.mapTo(mutableSetOf()) { it.id } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /**
     * Parents this ViewModel's *work* -- a refresh, an install -- so [signOut] can cancel
     * all of it at once.
     *
     * Not `viewModelScope`'s own children: [state] and [entitledAppIds] are `stateIn`
     * sharing coroutines living in that same scope, and cancelling them would freeze both
     * flows on the signed-out account's last value -- the very leak signOut exists to
     * close, made permanent instead. `StoreViewModelTest` caught exactly that.
     *
     * A SupervisorJob so one failed child cannot take the others down, parented to the
     * scope's job so it still dies with the ViewModel.
     */
    private val work = SupervisorJob(viewModelScope.coroutineContext.job)

    private var refreshJob: Job? = null

    fun refresh() {
        // Cancel rather than skip: the caller asking again means the caller
        // wants current data, and a stale in-flight response landing after a
        // newer one would show older state.
        //
        // ponytail: only refresh-vs-refresh is serialised. [mutate]'s own post-write
        // reload is deliberately NOT tracked here -- it has to be awaited before the
        // in-flight id clears, or the button re-enables before the new list lands, and
        // routing it through this job would make it fire-and-forget. That leaves an
        // install's reload able to interleave with a refresh, last write wins. Today
        // that is unreachable: the only refresh trigger besides first composition is
        // the retry button, which renders only in [StoreUiState.Error], and a failed
        // mutation clears its id in the same dispatch that publishes that error. Add a
        // pull-to-refresh and this needs a shared job with the await kept.
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch(work) { loadCatalog() }
    }

    fun install(appId: String) = mutate(appId) { api.install(appId) }

    fun uninstall(appId: String) = mutate(appId) { api.uninstall(appId) }

    private inline fun mutate(appId: String, crossinline block: suspend () -> Unit) {
        // Per-app-id guard, not a global lock: installing Todo must not block
        // installing Notes. A repeated tap on the same app is dropped, which
        // is what stops two responses racing to set the list.
        if (appId in inFlight.value) return
        inFlight.update { it + appId }
        // Clear the previous attempt's error in the same emission that starts this one,
        // so the screen never shows a stale failure under a fresh spinner (ChatViewModel
        // .send does the same for the same reason).
        catalog.update { if (it is StoreUiState.Data) it.copy(error = null) else it }
        viewModelScope.launch(work) {
            try {
                block()
                loadCatalog()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // block() (install/uninstall) failed: surface it rather than falling
                // through to loadCatalog with a stale list -- but keep the list. Only a
                // load that left nothing to keep becomes StoreUiState.Error.
                //
                // Resolved before the update, not inside it: `update` runs its lambda in
                // a CAS retry loop, and the no-suspension-between-writes property that
                // `state`'s coherence rests on is easiest to keep when the lambda is
                // trivial.
                val message = e.toUserMessage()
                catalog.update { current ->
                    if (current is StoreUiState.Data) current.copy(error = message) else StoreUiState.Error(message)
                }
            } finally {
                // finally, not after the try: a cancelled ViewModel scope must
                // not leave the id stuck in `pending` forever.
                inFlight.update { it - appId }
            }
        }
    }

    /**
     * Drops everything the account that just signed out left behind, exactly as
     * [ChatViewModel.signOut] does and for the same reason: this ViewModel lives in the
     * Activity's store, so it outlives the shell a sign-out tears down. The catalogue is
     * one thing to leak; [entitledAppIds] -- what someone paid for -- is the other, and
     * "only until the next refresh lands" is a network round trip on exactly the
     * connection that is slowest when it matters.
     *
     * Back to [StoreUiState.Loading], not to an empty list: the next account's
     * entitlement is *unknown*, and `installedApps` reads Loading as null rather than
     * "nothing installed", which is the distinction `routeForCard` depends on. `Shell`'s
     * own `refresh()` fills it in on the next sign-in.
     *
     * Cancelling [work]'s children is what stops a refresh or an install already in
     * flight from writing the signed-out account's catalogue back over this reset. It
     * does not depend on the token store having been cleared first: the invariant is
     * local -- after this returns, nothing that account started can write here again.
     */
    fun signOut() {
        work.cancelChildren()
        catalog.value = StoreUiState.Loading
        inFlight.value = emptySet()
    }

    private suspend fun loadCatalog() {
        catalog.value = try {
            StoreUiState.Data(api.listApps())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            StoreUiState.Error(e.toUserMessage())
        }
    }
}
