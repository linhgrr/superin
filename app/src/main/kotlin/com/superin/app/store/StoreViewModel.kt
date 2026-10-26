package com.superin.app.store

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.platform.sdk.ApiException
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.toUserMessage
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.errorShown
import com.superin.platform.sdk.ui.failing
import com.superin.platform.sdk.ui.refreshing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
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

/**
 * Every app this user has installed, locked ones included.
 *
 * The *management* set, and deliberately wider than [entitled]: a premium subscription
 * that lapses leaves the `UserApp` row exactly where it was, and an app that vanishes
 * from the one tab that can uninstall it is an app the user cannot get rid of. The Store
 * meanwhile offers the only other button there is -- Install -- which the backend answers
 * with `premium_required`, so the two tabs together made a lapsed install unmanageable.
 */
fun StoreContent.installed(): List<StoreAppOut> = apps.filter { it.installed }

/**
 * The subset of [installed] the user may actually open right now.
 *
 * Entitlement is the server's answer and re-read on every plugin request
 * (`server/entitlements.py`); this is the client agreeing with it about what is
 * launchable, never about what exists. Keeping the two apart is what lets a locked
 * install stay listed and uninstallable without becoming tappable.
 */
fun StoreContent.entitled(): List<StoreAppOut> = installed().filter { it.entitled == true }

/**
 * The apps this user has installed and is currently entitled to use, or null when that
 * is not known yet.
 *
 * [ScreenState.Loading] and [ScreenState.Error] both yield null, never `emptyList()` --
 * "the Store request hasn't answered" and "the user has installed nothing" are different
 * facts, and a caller that conflated them would treat every app as uninstalled the moment
 * a request is merely slow or fails (see routeForCard's entitledAppIds, which relies on
 * this distinction).
 *
 * One predicate, [StoreContent.entitled], with two entry points: this function for a
 * caller holding a [ScreenState] (routing, `entitledAppIds`), and [StoreContent.entitled]
 * directly for a caller already holding the payload (a `ScreenContent` slot never sees
 * anything else). Both route through the one filter rather than each re-writing it.
 */
fun entitledApps(state: ScreenState<StoreContent>): List<StoreAppOut>? = (state as? ScreenState.Data)?.value?.entitled()

/**
 * The whole catalogue, or none of it while the first load is in flight or has failed.
 *
 * Empty and not null, deliberately the opposite of [entitledApps] one function up: the
 * only reader is the Chat tab, which looks a card's app up by id for a name and an icon,
 * and "no answer yet" and "no such row" are the same answer to that question. The
 * distinction [entitledApps] protects is about *entitlement*, where treating an unanswered
 * request as "installed nothing" would deny the user a plugin they own.
 *
 * Here rather than as a match in `Shell`: which rows exist is a fact about the catalogue,
 * and `ScreenContent` exists precisely so no composable writes that match by hand. Not a
 * second `StateFlow` either -- `Shell` already collects this state for two other readers,
 * and a derived flow beside it would be a second thing to keep in step for no gain.
 */
val ScreenState<StoreContent>.apps: List<StoreAppOut>
    get() = (this as? ScreenState.Data)?.value?.apps.orEmpty()

/** The ids with an install or uninstall in flight; empty off [ScreenState.Data]. */
val ScreenState<StoreContent>.pending: Set<String>
    get() = (this as? ScreenState.Data)?.value?.pending.orEmpty()

/**
 * The catalogue with one row's entitlement replaced by what a mutation just confirmed --
 * the local half of "apply the result rather than re-read it".
 *
 * A no-op off [ScreenState.Data]. The two on-screen affordances that start a mutation --
 * `StoreScreen`'s Install button and `AppsScreen`'s Uninstall item -- render only inside a
 * `ScreenContent` data slot (rule 3 of the three mutation rules `tools/new_app.py` stamps
 * into every new plugin). The third caller, Shell's install-after-purchase, can run while
 * the Store is still loading (a restored paywall re-verifying after process death); the
 * flip is lost there but not the fact, because [mutate] re-asks a load still in flight.
 */
private fun ScreenState<StoreContent>.withInstalled(appId: String, installed: Boolean): ScreenState<StoreContent> =
    if (this is ScreenState.Data) {
        val apps = value.apps.map {
            if (it.id == appId) it.copy(installed = installed, entitled = installed) else it
        }
        copy(value = value.copy(apps = apps))
    } else {
        this
    }

/** Drops a previous attempt's failure message, disturbing nothing else it stands over. */
private fun ScreenState<StoreContent>.clearingError(): ScreenState<StoreContent> =
    if (this is ScreenState.Data) copy(error = null) else this

class StoreViewModel(
    private val api: StoreApi,
    /**
     * The platform's entitlement-rejection signal -- `PlatformHttp.entitlementRejected`,
     * which fires when the backend refuses a call with `app_not_installed` or
     * `premium_required`. Reloading the catalogue then is what heals an uninstall this
     * device has not seen and one done on another device; a lapsed premium subscription
     * heals through the plan re-read that reload asks for (see [planStale]).
     *
     * A `Flow<Unit>` rather than the `PlatformHttp` it comes from: this ViewModel needs the
     * one fact, and taking the client would let it make any call the client can.
     */
    entitlementRejected: Flow<Unit>,
) : ViewModel() {
    /**
     * Everything this ViewModel holds, in one value.
     *
     * `pending` beside the screen state rather than inside it: its lifetime is the
     * request's, not the list's. [loadCatalog] replaces the whole screen on every refresh
     * and a failed mutation can replace it with [ScreenState.Error], and an in-flight id
     * has to survive both -- otherwise the re-entrancy guard in [mutate] loses its memory
     * and a second tap double-POSTs.
     *
     * One holder rather than the two flows joined by `combine` that this replaced. The
     * screen needs the catalogue and the in-flight set to agree, and that agreement is a
     * property of *how many things can be written*: with two flows nothing in the types
     * stopped an observer pairing this emission's catalogue with the previous emission's
     * `pending`, and measurement said it happened. 500k adjacent write pairs per arm: the
     * old `combine` shared on a single-threaded context produced the violating pair 0
     * times, on `Dispatchers.Default` 44 times, and a control that opened a suspension
     * point between the two writes ~10% of the time -- so its coherence was a property of
     * `viewModelScope` being `Main.immediate`, about one torn pair in eleven thousand
     * emissions off it, with nothing going red because the coherence test drives a
     * single-threaded dispatcher. Here every outcome writes the pair in one
     * [MutableStateFlow.update], so there is nothing left to tear.
     */
    private data class Snapshot(
        val screen: ScreenState<StoreContent>,
        val pending: Set<String>,
        /**
         * The plan as billing last read it (`EntitlementOut.premiumActive`), null while not
         * known. The one source of an installed premium row's `entitled`: the catalogue's own
         * copy is only as fresh as its last load, and nothing reloads it when the plan moves.
         */
        val premium: Boolean? = null,
    ) {
        /**
         * What the screen reads: the payload carrying the in-flight set, so a row and its
         * spinner come out of one value, and every installed premium row unlocked or locked
         * by [premium] when it is known. `StoreContent.pending` is empty everywhere else
         * in here -- this is the only place it is ever filled in.
         */
        fun published(): ScreenState<StoreContent> {
            if (screen !is ScreenState.Data) return screen
            val apps = if (premium == null) {
                screen.value.apps
            } else {
                screen.value.apps.map { if (it.premium && it.installed) it.copy(entitled = premium) else it }
            }
            return screen.copy(value = screen.value.copy(apps = apps, pending = pending))
        }
    }

    private val store = MutableStateFlow(Snapshot(ScreenState.Loading, emptySet()))

    /**
     * Everything the store screen renders, in one snapshot.
     *
     * A `map` over one holder, not a `combine` of two -- see [Snapshot] for the measurement
     * that decided that. It also removes the second `collectAsStateWithLifecycle` the
     * screen had to hoist out of `items {}` to avoid one collector per visible row, and
     * leaves one public member fewer for a screen redesign to know about.
     *
     * `Eagerly`, matching [entitledAppIds]: the upstream is an in-memory StateFlow, so
     * there is no subscription to release and nothing to pay for keeping it hot.
     */
    val state: StateFlow<ScreenState<StoreContent>> = store
        .map { it.published() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ScreenState.Loading)

    /**
     * Ids of the apps this user is entitled to, or null while that is not yet known.
     *
     * Derived here rather than in the composable that consumes it: it is the input to
     * `routeForCard`, so it is business logic, and a `MainActivity` that computes it
     * inline puts a routing decision inside a UI file that a screen redesign is free to
     * rewrite. Null propagates deliberately -- see [entitledApps] for why "not known
     * yet" and "nothing installed" must not collapse into the same value.
     *
     * Mapped off [Snapshot.published], the very value [state] shows, so a chat card and a My
     * apps tile never disagree about what is entitled. It re-runs when only `pending` moved
     * -- `stateIn` conflates the equal result, so nothing downstream ever sees it.
     *
     * `Eagerly`: the upstream is an in-memory StateFlow, so there is no subscription to
     * release and nothing to pay for keeping it hot.
     */
    val entitledAppIds: StateFlow<Set<String>?> = store
        .map { snapshot ->
            entitledApps(snapshot.published())?.mapTo(mutableSetOf()) { it.id }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /**
     * Fires once per Install tapped on a row the user is not entitled to, carrying the
     * appId so the paywall can finish that install once the purchase verifies -- see
     * [mutate]'s `premium_required` arm. A [SharedFlow], not a field on [state]: this
     * is a one-shot navigation event, the same shape as `BillingViewModel.purchased` -- a
     * StateFlow would re-navigate on every re-subscribe (a config change) off a tap
     * already handled.
     */
    private val _openBilling = MutableSharedFlow<String>()
    val openBilling: SharedFlow<String> = _openBilling.asSharedFlow()

    /**
     * The app id, once per successful install -- never an uninstall or a refused upgrade. What
     * the shell hangs the "Superin can now use it" moment on. Drop-oldest with `tryEmit`, so the emit never waits
     * on a collector: a missed banner is acceptable, a stuck mutation is not.
     */
    private val _installed =
        MutableSharedFlow<String>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val installed: SharedFlow<String> = _installed.asSharedFlow()

    /**
     * Fires whenever this ViewModel asks the server something the plan decides -- a catalogue
     * load, an install -- so billing re-reads the plan [premiumChanged] applies. Without it a
     * plan read inside a renewal gap would override every fresher answer the Store got (a
     * pull, a tapped tile, a plugin's 403) until the next foreground. Drop-oldest with
     * `tryEmit`, as [installed]: one pending re-read answers any number of asks.
     */
    private val _planStale =
        MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val planStale: SharedFlow<Unit> = _planStale.asSharedFlow()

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

    /**
     * The catalogue load [refresh] started, if any -- the only loader this class has.
     *
     * A plain `var` with no synchronisation: every read and write happens on
     * `viewModelScope`'s main-confined dispatcher, so there is no concurrent
     * read-modify-write to lose. This is now the one thing here that depends on that
     * confinement; [Snapshot] no longer does.
     */
    private var refreshJob: Job? = null

    init {
        // Below [refreshJob] on purpose, not merely by convention. Kotlin runs initialisers
        // in declaration order, and this collector starts eagerly on `Main.immediate`: hand
        // this constructor a flow that already has a value at subscription and `refresh()`
        // would run inline, storing its job before `refreshJob = null` executes and so
        // losing the handle -- after which no later refresh could cancel that load. Today's
        // flow replays nothing, so it cannot happen -- but the ordering costs nothing and
        // the failure is silent.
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
        // Cancel rather than skip: the caller asking again means the caller wants current
        // data, and a stale in-flight response landing after a newer one would show older
        // state. Cancelling is the whole guard -- a load suspended in `api.listApps()`
        // resumes with CancellationException instead of a value, and no suspension point
        // stands between a value arriving and the write below it, so a cancelled load can
        // never assign. That is what retired the epoch counter this class used to carry:
        // with [mutate] no longer reloading, this job is the only loader there is.
        refreshJob?.cancel()
        // Only refresh sets the flag, not mutate: an install's row already shows its own
        // spinner through `pending`, and two indicators for one action is noise.
        store.update { it.copy(screen = it.screen.refreshing()) }
        refreshJob = work.launch { loadCatalog() }
        _planStale.tryEmit(Unit)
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
     * shape is what buys that, and it needs [store] to become a cold upstream first -- it
     * is written imperatively by [loadCatalog] and [mutate] today, and `Eagerly` is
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
        // [store], not [state]: `state` is a `map(...).stateIn(...)`, so its value trails a
        // write to the holder by one dispatch. Reading it here would make a caller that
        // signs out and asks to load in the same turn see the signed-out account's
        // catalogue and skip the load.
        if (store.value.screen !is ScreenState.Data) refresh()
    }

    /**
     * The plan billing reads, pushed in by the Shell on every change: every installed premium
     * row follows it at once (see [Snapshot.premium]). Null -- signed out, not read yet --
     * falls back to what the catalogue said.
     */
    fun premiumChanged(active: Boolean?) {
        store.update { it.copy(premium = active) }
    }

    fun install(appId: String) = mutate(appId, installed = true) { api.install(appId) }

    fun uninstall(appId: String) = mutate(appId, installed = false) { api.uninstall(appId) }

    /**
     * The agent installed [appId] server-side (the chat's `app_installed` event): the row becomes installed
     * exactly as a successful [install] applies its result, with no request -- the server already did it.
     * A no-op off [ScreenState.Data], like [withInstalled]; the next catalogue load carries the fact.
     */
    fun installedByAgent(appId: String) = applyInstalled(appId, installed = true, settlesPending = false)

    /**
     * The one place a confirmed install/uninstall lands in the catalogue, for [mutate] and [installedByAgent] alike.
     *
     * @param settlesPending true when this applies the result of a request this ViewModel itself made, so the id's
     *   in-flight mark clears in the same emission; false for a fact learned elsewhere (the agent), where a user's
     *   own request for the same app may still be in flight and keeps its spinner and guard.
     */
    private fun applyInstalled(appId: String, installed: Boolean, settlesPending: Boolean) {
        store.update {
            it.copy(
                screen = it.screen.withInstalled(appId, installed),
                pending = if (settlesPending) it.pending - appId else it.pending,
            )
        }
        // A pull issued while the server changed has a request out against pre-change state, and its answer would
        // land over the flip. Ask again rather than drop it: [refresh] cancels the stale load.
        if (refreshJob?.isActive == true) refresh()
    }

    /**
     * Runs one install/uninstall and applies its result to the standing catalogue.
     *
     * @param installed what the row is entitled to once [block] returns.
     *
     * ponytail: both endpoints answer 204 with no body, so the flip has to be stated by the
     * caller rather than read off the response -- this applies what the request *asked for*
     * and trusts the server to have agreed. The same fact today (`server/store.py` is an
     * idempotent entitlement toggle), but only while install stays exactly that. Upgrade
     * path: have install return the store row and copy that in instead.
     */
    private inline fun mutate(appId: String, installed: Boolean, crossinline block: suspend () -> Unit) {
        // Per-app-id guard, not a global lock: installing Todo must not block installing
        // Notes. A repeated tap on the same app is dropped, which is what stops two
        // responses racing to set the row.
        if (appId in store.value.pending) return
        // One update carrying both halves, as every write below does: claiming the id and
        // clearing the previous attempt's error in the same emission is what keeps the
        // screen from showing a stale failure under a fresh spinner (ChatViewModel.send
        // does the same for the same reason).
        store.update { it.copy(screen = it.screen.clearingError(), pending = it.pending + appId) }
        work.launch {
            try {
                block()
                // The result applied here rather than re-read: the response has already said
                // what changed, and the GET this used to issue could only disagree with it
                // by being older. Nothing can land in between either: `block()` throws on
                // cancellation, so no suspension point separates its return from this write.
                // Also re-asks a pull that was in flight (see [applyInstalled]).
                applyInstalled(appId, installed, settlesPending = true)
                if (installed) {
                    _installed.tryEmit(appId)
                    _planStale.tryEmit(Unit)
                }
            } catch (e: CancellationException) {
                // Rethrown before the Exception arm below: CancellationException IS an
                // Exception and Kotlin takes the first matching clause.
                //
                // Nothing to undo. The only thing that cancels this is [signOut], which
                // resets the whole holder on its very next line, so the id a `finally` would
                // drop from `pending` is already gone -- and a ViewModel whose scope died
                // has no observers left. A `finally` would only add a third writer of a pair
                // this class deliberately keeps in one hand.
                throw e
            } catch (e: Exception) {
                if (e is ApiException && e.error.code == "premium_required") {
                    // The billing screen IS the response here, not a dead error message:
                    // an unentitled Install on a premium row means "go buy it", which is a
                    // place to send the user, not a string to show them. `pending` still has
                    // to clear or the row's button stays dead after the user backs out.
                    store.update { it.copy(pending = it.pending - appId) }
                    _openBilling.emit(appId)
                } else {
                    // block() failed: surface it and keep the catalogue. Only a failure with
                    // nothing to keep becomes ScreenState.Error, which is what failing() encodes.
                    //
                    // Resolved before the update, not inside it: `update` is a compare-and-set
                    // loop that may re-invoke what it is given, so its lambda has to be pure --
                    // trivially so once the message is already in hand.
                    val message = e.toUserMessage()
                    store.update { it.copy(screen = it.screen.failing(message), pending = it.pending - appId) }
                }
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
     * entitlement is *unknown*, and `entitledApps` reads Loading as null rather than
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
        store.value = Snapshot(ScreenState.Loading, emptySet())
    }

    private suspend fun loadCatalog() {
        try {
            val apps = api.listApps()
            // The catalogue replaced, `pending` kept: a mutation still in flight is not this
            // response's business, and dropping its id here would re-enable a button whose
            // own request has not answered yet.
            store.update { it.copy(screen = ScreenState.Data(StoreContent(apps))) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // failing(), so a refresh that fails over a standing catalogue keeps it. Outside
            // the update and with a pure lambda, for the reason [mutate]'s catch gives.
            val message = e.toUserMessage()
            store.update { it.copy(screen = it.screen.failing(message, reload = true)) }
        }
    }

    /** The snackbar showing [ScreenState.Data.error] has gone; forget it so it is not shown again. */
    fun errorShown() {
        store.update { it.copy(screen = it.screen.errorShown()) }
    }
}
