package com.superin.apps.expenses

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.platform.sdk.toUserMessage
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.errorShown
import com.superin.platform.sdk.ui.failing
import com.superin.platform.sdk.ui.refreshing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Everything this screen needs alongside its list travels in here, not on
 * [ScreenState]'s branches -- that is what keeps the platform's state type cheap to
 * change. Must be effectively immutable: [ScreenState.Data] is only structurally
 * compared, so a mutated-and-re-emitted list recomposes nothing.
 *
 * @param hasMore true while the server has more items than [items] holds. The cursor
 *   itself stays private to [ExpensesViewModel] -- a fetch parameter, not something the
 *   screen needs -- so this Boolean is the one bit of paging state the payload carries.
 */
data class ExpensesContent(val items: List<ExpensesItemOut>, val hasMore: Boolean = false)

class ExpensesViewModel(private val api: ExpensesApi) : ViewModel() {
    private val _state = MutableStateFlow<ScreenState<ExpensesContent>>(ScreenState.Loading)
    val state: StateFlow<ScreenState<ExpensesContent>> = _state

    // The server-issued cursor for the next page. Deliberately not part of
    // ExpensesContent: refresh() and loadMore() carry it forward without a state write
    // of their own, and only the Boolean it implies goes out in the payload.
    private var cursor: String? = null

    // Named launchGuarded rather than `run` so it does not shadow Kotlin's stdlib `run`
    // scope function inside this class. Every coroutine this ViewModel starts goes
    // through it, so the two error positions below are decided in exactly one place.
    private inline fun launchGuarded(reload: Boolean = false, crossinline block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                // Rethrow before the Exception catch below: CancellationException IS an
                // Exception, and Kotlin takes the first matching clause, so reversing
                // this order would silently swallow cancellation and break structured
                // concurrency.
                throw e
            } catch (e: Exception) {
                // failing(), not a bare ScreenState.Error: a failure over a standing
                // list -- a failed mutation, or a refresh that finds nothing wrong with
                // what is already on screen -- must not blank it. Only a failure with
                // nothing loaded yet becomes Error, which is the transition failing()
                // encodes. Once this plugin raises an AppError("expenses_..."), pass
                // its code -> UserMessage map to toUserMessage(): the SDK maps only the
                // platform's own vocabulary and never learns a plugin's codes.
                // `reload` marks a failed refresh, which the screen's snackbar answers with
                // Retry; a failed action keeps its own control and gets none.
                _state.update { it.failing(e.toUserMessage(), reload) }
            }
        }
    }

    /** The snackbar that showed [ScreenState.Data.error] has left; forget it. */
    fun errorShown() {
        _state.update { it.errorShown() }
    }

    /** Replaces the list with the first page. */
    fun refresh() = launchGuarded(reload = true) {
        // Only refresh, not the mutations: each of those applies a result it already has
        // and shows no indicator of its own.
        _state.update { it.refreshing() }
        val page = api.list(cursor = null)
        cursor = page.nextCursor
        _state.value = ScreenState.Data(ExpensesContent(page.items, page.nextCursor != null))
    }

    /**
     * Loads the list only if there is nothing loaded yet.
     *
     * For a caller whose effect re-runs while this ViewModel does not. `ExpensesAppEntry`
     * builds it with `viewModel { }`, scoping it to the `NavBackStackEntry`, which survives
     * a configuration change -- rotation, fold, split-screen resize, dark-mode toggle --
     * while the composition around it is rebuilt. Unguarded, each of those costs a request
     * and, since [refresh] sets the refreshing flag, paints a pull indicator over a list
     * nobody asked to reload.
     *
     * Here rather than as an `if` in the screen: *when* a load is needed is a fact about
     * this ViewModel's state, not a rendering decision. [ScreenState.Data] -- a list
     * standing on screen -- is the only state a reload would disturb, so it is the whole
     * predicate; see the comment in the body.
     */
    fun refreshIfUnloaded() {
        // Not `is ScreenState.Loading`: [ScreenState.Error] is "a first load that produced
        // nothing to keep" by its own KDoc, which is equally unloaded -- so treating it as
        // loaded would leave a launch that failed offline stuck on the error screen with no
        // retry beyond the user's own tap. [ScreenState.Data] is the only state a reload
        // would disturb, so it is the whole predicate.
        if (state.value !is ScreenState.Data) refresh()
    }

    fun loadMore() {
        val requestCursor = cursor ?: return
        launchGuarded {
            val page = api.list(cursor = requestCursor)
            // A refresh landed while this page was in flight and reset the cursor chain,
            // so this response belongs to a pagination sequence that no longer exists.
            // Dropping it is not a lost page: the refreshed first page is what the user
            // is looking at, and appending page three to it would leave page two missing
            // for the session.
            if (cursor != requestCursor) return@launchGuarded
            // Read fresh, after the await, not captured before launchGuarded started: a
            // mutation racing this load-more must not be clobbered by a stale snapshot.
            val current = (_state.value as? ScreenState.Data)?.value?.items.orEmpty()
            // Append rather than replace, and guard against a double-tap appending the
            // same page twice.
            val known = current.mapTo(mutableSetOf()) { it.id }
            val merged = current + page.items.filterNot { it.id in known }
            cursor = page.nextCursor
            _state.value = ScreenState.Data(ExpensesContent(merged, page.nextCursor != null))
        }
    }

    // No mutation is stamped above on purpose -- this generator only knows a read path --
    // but four rules govern whichever one you add here, because getting them wrong is
    // invisible until a row silently disappears. apps/todo/ui is the worked example.
    //
    // 1. A mutation applies what its own response already told it, locally. It does not
    //    reload.
    // 2. Reloading page one is not merely costly, it is wrong: a row on a later page is
    //    absent from page one, so a merge that keeps the ids it already has keeps a
    //    deleted row forever and shows a stale value for one that changed since. Only a
    //    create prepended to the front is safe that way, and only because the server
    //    sorts newest first.
    // 3. Any affordance that starts a mutation must be gated on `state is
    //    ScreenState.Data`: a helper that applies a mutation's result has nothing to
    //    apply it to otherwise, and typically no error to surface when it silently
    //    no-ops.
    // 4. The new method reaches the UI as one more callback parameter on ExpensesScreen,
    //    filled in by ExpensesRoute with a `vm::` reference. Never by handing the Screen --
    //    or any composable under it -- this ViewModel: the moment one does, every preview
    //    and every state-literal test of that screen needs a live ViewModel, an API and a
    //    transport to exist at all, which is what the ExpensesScreen previews demonstrate
    //    is otherwise free. If the method needs a continuation (a "clear the draft after
    //    the create landed"), give it an `onSuccess: () -> Unit = {}` parameter and let
    //    the callback carry both, rather than moving the screen's own state up here.
}
