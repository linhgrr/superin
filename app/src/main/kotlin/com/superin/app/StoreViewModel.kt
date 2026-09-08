package com.superin.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.toUserMessage
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.failing
import com.superin.platform.sdk.ui.refreshing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

/**
 * @param pending app ids with an install/uninstall in flight, so the row's button can
 *   disable itself. Inside the payload rather than beside it: the screen needs the list
 *   and the in-flight set to agree, and one value is the only way to promise that.
 */
data class StoreContent(val apps: List<StoreAppOut>, val pending: Set<String> = emptySet())

/** The installed subset of a catalogue. */
fun StoreContent.installed(): List<StoreAppOut> = apps.filter { it.installed }

/**
 * The apps this user has installed (per-user `UserApp` entitlement), or null when that
 * is not known yet.
 *
 * [ScreenState.Loading] and [ScreenState.Error] both yield null, never `emptyList()` --
 * "the Store request hasn't answered" and "the user has installed nothing" are different
 * facts, and a caller that conflated them would treat every app as uninstalled the moment
 * a request is merely slow or fails (see routeForCard's entitledAppIds, which relies on
 * this distinction).
 *
 * One predicate, [StoreContent.installed], with two entry points: this function for a
 * caller holding a [ScreenState] (routing, `entitledAppIds`), and [StoreContent.installed]
 * directly for a caller already holding the payload (a `ScreenContent` slot never sees
 * anything else). Both route through the one filter rather than each re-writing
 * `apps.filter { it.installed }`.
 */
fun installedApps(state: ScreenState<StoreContent>): List<StoreAppOut>? =
    (state as? ScreenState.Data)?.value?.installed()

class StoreViewModel(
    private val api: StoreApi,
    /**
     * The platform's entitlement-rejection signal -- `PlatformHttp.entitlementRejected`,
     * which fires when the backend refuses a call with `app_not_installed` or
     * `premium_required`. Reloading the catalogue then is what heals an uninstall this
     * device has not seen, one done on another device, and a lapsed premium subscription.
     *
     * A `Flow<Unit>` rather than the `PlatformHttp` it comes from: this ViewModel needs the
     * one fact, and taking the client would let it make any call the client can.
     */
    entitlementRejected: Flow<Unit>,
) : ViewModel() {
    private val catalog = MutableStateFlow<ScreenState<StoreContent>>(ScreenState.Loading)

    /**
     * App ids with an install/uninstall in flight.
     *
     * Deliberately not held only inside the catalog's [ScreenState.Data] value: its
     * lifetime is the request's, not the list's. [loadCatalog] replaces the whole state
     * on every refresh and [mutate] can replace it with [ScreenState.Error], and an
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
     * **The adjacency is necessary but not sufficient, and the rest is this dispatcher.**
     * Measured, 500k adjacent write pairs per arm: sharing this `combine` on a
     * single-threaded context produced the violating pair -- a post-write catalogue beside
     * a pre-write `pending` -- **0** times; sharing it on `Dispatchers.Default` produced it
     * **44** times; and a control that opened a suspension point between the two writes
     * produced it ~10% of the time, so the probe detects tearing when it happens. So
     * `viewModelScope` being `Main.immediate` is load-bearing, not incidental: move [state]
     * to any multi-threaded scope -- which is what a repository on `Dispatchers.Default`
     * would be -- and the invariant breaks about once in eleven thousand emissions with
     * nothing going red, because the coherence test drives a single-threaded test
     * dispatcher. Anything that relocates this must first make the pair one value: a single
     * `MutableStateFlow` of (screen, pending) with `map` instead of `combine`, which is the
     * same size as what is here and pins the property structurally.
     *
     * It also removes the second `collectAsStateWithLifecycle` the screen had to hoist
     * out of `items {}` to avoid one collector per visible row, and leaves one public
     * member fewer for a screen redesign to know about.
     *
     * `Eagerly`, matching [entitledAppIds]: both upstreams are in-memory StateFlows, so
     * there is no subscription to release and nothing to pay for keeping it hot.
     */
    val state: StateFlow<ScreenState<StoreContent>> = combine(catalog, inFlight) { snapshot, pending ->
        if (snapshot is ScreenState.Data) snapshot.copy(value = snapshot.value.copy(pending = pending)) else snapshot
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ScreenState.Loading)

    /**
     * Ids of the apps this user is entitled to, or null while that is not yet known.
     *
     * Derived here rather than in the composable that consumes it: it is the input to
     * `routeForCard`, so it is business logic, and a `MainActivity` that computes it
     * inline puts a routing decision inside a UI file that a screen redesign is free to
     * rewrite. Null propagates deliberately -- see [installedApps] for why "not known
     * yet" and "nothing installed" must not collapse into the same value.
     *
     * `Eagerly`: the upstream is an in-memory StateFlow, so there is no subscription to
     * release and nothing to pay for keeping it hot.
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
     *
     * A scope rather than a bare Job handed to each builder: `launch(context: Job)` is
     * deprecated -- "Passing a Job to coroutine builders breaks structured concurrency...
     * will be deprecated with an error in the future" -- and the Job was only ever passed
     * to say which parent a child belonged to, which is what a scope says by being one.
     *
     * Spelled out rather than `viewModelScope + SupervisorJob(...)`: `CoroutineScope.plus`
     * does not resolve on the pinned coroutines 1.11.0.
     */
    private val work = CoroutineScope(
        viewModelScope.coroutineContext + SupervisorJob(viewModelScope.coroutineContext.job),
    )

    private var refreshJob: Job? = null

    /**
     * Bumped by [loadCatalog] as each load starts, so a response can tell whether a newer
     * load has begun since its own request went out.
     *
     * A plain `var` with no synchronisation: every read and write happens on
     * `viewModelScope`'s main-confined dispatcher, so there is no concurrent
     * read-modify-write to lose.
     */
    private var loadEpoch = 0

    init {
        // Below [loadEpoch] on purpose, not merely by convention. Kotlin runs initialisers
        // in declaration order, and this collector starts eagerly on `Main.immediate`: hand
        // this constructor a flow that already has a value at subscription and `refresh()`
        // would run inline, reaching `++loadEpoch` before `loadEpoch = 0` executes and
        // resetting it under the in-flight load, which then drops its own response and
        // leaves the catalogue on Loading for good. Today's flow replays nothing, so it
        // cannot happen -- but the ordering costs nothing and the failure is silent.
        //
        // In `viewModelScope`, deliberately NOT in [work]: [signOut] cancels `work`'s
        // children, and a collector that died there would leave the next signed-in account
        // deaf to every rejection for the life of the Activity.
        //
        // The one-signal buffer on the upstream is sized on `refresh()` not suspending, so
        // this collector can never fall more than a dispatch behind. If it ever gains a
        // suspending step, that buffer starts dropping signals that matter.
        viewModelScope.launch { entitlementRejected.collect { refresh() } }
    }

    fun refresh() {
        // Cancel rather than skip: the caller asking again means the caller
        // wants current data, and a stale in-flight response landing after a
        // newer one would show older state.
        //
        // [mutate]'s post-write reload stays inline and untracked here on purpose. Routing
        // it through a shared job needs `join()`, and `join()` always resumes its waiter
        // through a dispatch -- which opens a suspension point between that reload's
        // catalogue write and [mutate]'s `inFlight` clear, and [state]'s KDoc explains why
        // that is not available: `StoreViewModelTest`'s coherence test pins the adjacency.
        // The interleaving is closed one layer down instead, by [loadCatalog]'s epoch guard.
        //
        // ponytail: one window stays open -- a pull issued *after* an install's reload
        // supersedes it, so the reload's response is dropped and `pending` clears while
        // the pre-install catalogue is still on screen until the pull's response lands.
        // Accepted -- install and uninstall are both idempotent server-side
        // (`server/store.py`), so the cost is one redundant no-op request and a briefly
        // stale button. Upgrade path: move `pending` inside the catalogue state, or apply
        // the mutation locally instead of reloading at all.
        //
        // The window has a second trigger now, and it needs no user: a plugin's entitlement
        // rejection calls this from the init collector, so it can supersede an install's
        // reload mid-flight where before only a deliberate pull could. Same consequence,
        // same reason it is accepted; only the odds change.
        refreshJob?.cancel()
        // Only refresh sets the flag, not mutate: an install's row already shows its own
        // spinner through inFlight -> pending, and two indicators for one action is noise.
        catalog.update { it.refreshing() }
        refreshJob = work.launch { loadCatalog() }
    }

    /**
     * Loads the catalogue only if there is nothing loaded yet.
     *
     * For a caller whose effect re-runs while this ViewModel does not. `Shell`'s
     * `LaunchedEffect(Unit)` is rebuilt on every configuration change -- rotation, fold,
     * split-screen resize, dark-mode toggle -- against a ViewModel that is Activity-scoped
     * and still holding its catalogue; unguarded, each of those costs a request and, since
     * [refresh] sets the refreshing flag, paints a pull indicator over content nobody asked
     * to reload.
     *
     * Here rather than as an `if` at the call site: *when* a load is needed is a fact about
     * this ViewModel's state, and a composable that decides it is a UI file holding a rule
     * that a screen redesign is free to drop. [ScreenState.Data] -- content standing on
     * screen -- is the only state worth protecting from a reload, so it is the whole
     * predicate; see the comment in the body for the two cases that turns on.
     *
     * Accepted ceiling: this carries no staleness policy, so once a load has succeeded the
     * catalogue is not re-read again for the life of the Activity, and an app published
     * meanwhile appears only on a pull. A `stateIn(SharingStarted.WhileSubscribed(t))`
     * shape is what buys that, and it needs [catalog] to become a cold upstream first --
     * it is written imperatively by [loadCatalog] and [mutate] today, and `Eagerly` is
     * load-bearing for [entitledAppIds].
     */
    fun refreshIfUnloaded() {
        // Not `is ScreenState.Loading`: [ScreenState.Error] is "a first load that produced
        // nothing to keep" by its own KDoc, which is equally unloaded. Treating it as loaded
        // would leave an offline launch stuck on the error screen with no retry of its own,
        // and -- the sharper case this class can now reach -- a rejection whose reload lands
        // just after [signOut] fails on a cleared token store, stamping Error over Loading,
        // so the NEXT account would open on the previous session's error and skip its load.
        //
        // [catalog], not [state]: `state` is a `combine(...).stateIn(...)`, so its value
        // trails a write to `catalog` by one dispatch. Reading it here would make a caller
        // that signs out and asks to load in the same turn see the signed-out account's
        // catalogue and skip the load -- and `catalog` is what decides the branch anyway,
        // since the `inFlight` half only ever adds `pending` to a `Data`.
        if (catalog.value !is ScreenState.Data) refresh()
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
        catalog.update { if (it is ScreenState.Data) it.copy(error = null) else it }
        work.launch {
            try {
                block()
                loadCatalog()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // block() (install/uninstall) failed: surface it rather than falling
                // through to loadCatalog with a stale list -- but keep the list. Only a
                // load that left nothing to keep becomes ScreenState.Error.
                //
                // Resolved before the update, not inside it: `update` runs its lambda in
                // a CAS retry loop, and the no-suspension-between-writes property that
                // `state`'s coherence rests on is easiest to keep when the lambda is
                // trivial.
                val message = e.toUserMessage()
                catalog.update { it.failing(message) }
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
     * Back to [ScreenState.Loading], not to an empty list: the next account's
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
        work.coroutineContext.cancelChildren()
        catalog.value = ScreenState.Loading
        inFlight.value = emptySet()
    }

    private suspend fun loadCatalog() {
        val epoch = ++loadEpoch
        try {
            val apps = api.listApps()
            // A newer load started while this request was in flight, so this answer is
            // already out of date -- assigning it would put a pre-install catalogue over a
            // post-install one. Same guard shape as TodoViewModel.loadMore's cursor check.
            if (epoch != loadEpoch) return
            // Assigned, not merged: a fresh catalogue replaces whatever stood before it,
            // so there is nothing here to preserve.
            catalog.value = ScreenState.Data(StoreContent(apps))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Guarded too: an older request failing says nothing about the newer one that
            // replaced it, and `failing()` keeps the payload -- so without this an error
            // line appears over a catalogue that loaded fine.
            if (epoch != loadEpoch) return
            // Outside the request, and with a pure lambda: `update` is a compare-and-set
            // loop that may re-invoke what it is given, which a network call must never be.
            val message = e.toUserMessage()
            catalog.update { it.failing(message) }
        }
    }
}
