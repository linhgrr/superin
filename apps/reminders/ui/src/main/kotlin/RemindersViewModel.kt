package com.superin.apps.reminders

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.apps.reminders.generated.ReminderIn
import com.superin.apps.reminders.generated.ReminderOut
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.toUserMessage
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.errorShown
import com.superin.platform.sdk.ui.failing
import com.superin.platform.sdk.ui.refreshing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Everything this screen needs: the list alone, unpaginated (≤ 200 rows, the server's
 *  own cap -- see the design doc), so there is no cursor to carry alongside it. */
data class RemindersContent(val items: List<ReminderOut>)

// Reminders' own error codes and their messages. The platform SDK maps only its own
// vocabulary; a plugin's codes carry its id as a prefix and it renders them itself.
// tools/lint/check_isolation.py checks that every code the service raises has a string
// of the same name in this module's res/values.
internal val REMINDERS_MESSAGES = mapOf("reminders_not_found" to UserMessage(R.string.reminders_not_found))

private fun List<ReminderOut>.soonestFirst(): List<ReminderOut> = sortedBy { serverInstant(it.nextFireAt) }

class RemindersViewModel(private val api: RemindersApi) : ViewModel() {
    private val _state = MutableStateFlow<ScreenState<RemindersContent>>(ScreenState.Loading)
    val state: StateFlow<ScreenState<RemindersContent>> = _state

    // Bumped by every mutation (applyItems) so an in-flight refresh can tell it has been
    // overtaken. refreshJob is cancelled at the start of every refresh so a superseded GET
    // can't still land later. Same shape as TodoViewModel's mutationRevision/refreshJob.
    private var mutationRevision = 0
    private var refreshJob: Job? = null

    // Named launchGuarded rather than `run` so it does not shadow Kotlin's stdlib `run`
    // scope function inside this class. Every coroutine this ViewModel starts goes
    // through it, so the two error positions below are decided in exactly one place.
    private inline fun launchGuarded(reload: Boolean = false, crossinline block: suspend () -> Unit): Job =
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
                // encodes.
                _state.update { it.failing(e.toUserMessage(REMINDERS_MESSAGES), reload) }
            }
        }

    /** Replaces the list with the server's own (already sorted) order -- unless a
     *  create/update/delete landed while the GET was in flight, in which case that
     *  mutation's own local result is left standing rather than overwritten by this
     *  now-stale response. */
    fun refresh() {
        refreshJob?.cancel()
        val expectedRevision = mutationRevision
        // Only refresh, not the mutations: each of those applies a result it already has
        // and shows no indicator of its own.
        _state.update { it.refreshing() }
        refreshJob = launchGuarded(reload = true) {
            val page = api.list()
            if (mutationRevision != expectedRevision) return@launchGuarded
            _state.value = ScreenState.Data(RemindersContent(page.items))
        }
    }

    /**
     * Loads the list only if there is nothing loaded yet.
     *
     * For a caller whose effect re-runs while this ViewModel does not. `RemindersAppEntry`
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

    /** The snackbar that showed [ScreenState.Data.error] has left; forget it. */
    fun errorShown() {
        _state.update { it.errorShown() }
    }

    fun create(input: ReminderIn, onSuccess: () -> Unit = {}) = launchGuarded {
        val created = api.create(input)
        applyItems { (it + created).soonestFirst() }
        onSuccess()
    }

    fun update(id: String, input: ReminderIn, onSuccess: () -> Unit = {}) = launchGuarded {
        val updated = api.update(id, input)
        applyItems { items -> items.map { if (it.id == id) updated else it }.soonestFirst() }
        onSuccess()
    }

    fun restore(id: String, input: ReminderIn) = launchGuarded {
        val restored = api.restore(id, input)
        applyItems { items -> (items.filterNot { it.id == id } + restored).soonestFirst() }
    }

    fun delete(id: String, onSuccess: () -> Unit = {}) = launchGuarded {
        api.delete(id)
        applyItems { items -> items.filterNot { it.id == id } }
        onSuccess()
    }

    /** Applies a mutation's own known result locally, never by reloading -- see the class
     *  KDoc on [RemindersContent]. A no-op over anything but a standing [ScreenState.Data]:
     *  a mutation cannot succeed against a screen that never loaded (every affordance that
     *  starts one is gated on `state is ScreenState.Data`), so there is nothing else to
     *  apply it to. */
    private fun applyItems(transform: (List<ReminderOut>) -> List<ReminderOut>) {
        mutationRevision++
        _state.update { state ->
            if (state is ScreenState.Data) ScreenState.Data(RemindersContent(transform(state.value.items))) else state
        }
    }
}
