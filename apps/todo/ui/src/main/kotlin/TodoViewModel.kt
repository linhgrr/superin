package com.superin.apps.todo

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.apps.todo.generated.TodoTaskOut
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

/**
 * @param hasMore true while the server has more tasks than [tasks] holds. The cursor
 *   itself stays private to [TodoViewModel] -- a fetch parameter, not something either
 *   TodoScreen or a mutation needs to see -- so this Boolean is the one bit of paging
 *   state the payload carries, the same role `ChatHistoryContent.nextCursor` and
 *   `StoreContent.pending` play for their own screens.
 */
data class TodoContent(val tasks: List<TodoTaskOut>, val hasMore: Boolean = false)

// Todo's own error codes and their messages. The platform SDK maps only its own
// vocabulary; a plugin's codes carry its id as a prefix and it renders them itself.
// tools/lint/check_isolation.py checks that every code the service raises has a string
// of the same name in this module's res/values.
internal val TODO_MESSAGES = mapOf("todo_task_not_found" to UserMessage(R.string.todo_task_not_found))

class TodoViewModel(private val api: TodoApi) : ViewModel() {
    private val _state = MutableStateFlow<ScreenState<TodoContent>>(ScreenState.Loading)
    val state: StateFlow<ScreenState<TodoContent>> = _state

    // The server-issued cursor for the next page. Not part of TodoContent -- see its
    // kdoc -- so reload()/loadMore() can carry it forward without a state write of their
    // own; only the Boolean it implies goes out in the payload.
    private var cursor: String? = null
    private var listGeneration = 0
    private var mutationRevision = 0
    private var refreshJob: Job? = null

    // Named launchGuarded rather than `run` so it doesn't shadow Kotlin's stdlib `run` scope
    // function inside this class. `onSuccess` runs only after `block()` succeeds, so a caller
    // (e.g. TodoScreen clearing its text input) can rely on it never firing for a failed
    // operation.
    private inline fun launchGuarded(
        reload: Boolean = false,
        crossinline onSuccess: () -> Unit = {},
        crossinline block: suspend () -> Unit,
    ): Job = viewModelScope.launch {
        try {
            block()
            onSuccess()
        } catch (e: CancellationException) {
            // Rethrow before the Exception catch below: CancellationException IS an
            // Exception, and Kotlin takes the first matching clause, so reversing this
            // order would silently swallow cancellation and break structured concurrency.
            throw e
        } catch (e: Exception) {
            // failing(), not a bare ScreenState.Error: a failure over a standing list --
            // a failed mutation, or a refresh that finds nothing wrong with what's
            // already on screen -- must not blank it. Only a failure with nothing yet
            // loaded (state is still Loading) becomes Error, which is exactly the
            // transition failing() encodes.
            _state.update { it.failing(e.toUserMessage(TODO_MESSAGES), reload) }
        }
    }

    /** Replaces the list with the first page. Serves [refresh] alone -- a mutation applies
     *  what it already knows locally instead (see [add], [toggle], [remove]), rather than
     *  paying for a request whose answer would drop every page loaded after it. */
    private suspend fun reload(expectedRevision: Int, generation: Int) {
        val page = api.list(cursor = null)
        if (mutationRevision != expectedRevision || listGeneration != generation) return
        cursor = page.nextCursor
        _state.value = ScreenState.Data(TodoContent(page.items, page.nextCursor != null))
    }

    /** Maps a mutation's known result into the standing payload. A mutation cannot succeed
     *  against a screen that never loaded, so any other state is left alone -- provably,
     *  not just assumed: [toggle] and [remove] only ever run on a [TodoTaskOut] taken from
     *  a rendered row, which exists only inside a [ScreenState.Data], and TodoScreen gates
     *  its add button on `state is ScreenState.Data` for exactly this reason. Widen that
     *  gate and a mutation can again land on a screen with nothing to update -- silently,
     *  since this function's no-op branch has no error to surface. */
    private fun update(transform: (TodoContent) -> TodoContent) {
        mutationRevision++
        _state.update { state ->
            if (state is ScreenState.Data) {
                state.copy(value = transform(state.value), refreshing = false)
            } else {
                state
            }
        }
    }

    fun refresh() {
        refreshJob?.cancel()
        val expectedRevision = mutationRevision
        val generation = ++listGeneration
        // Only refresh, not the mutations: each of those applies a result it already has
        // and shows no indicator of its own.
        _state.update { it.refreshing() }
        refreshJob = launchGuarded(reload = true) { reload(expectedRevision, generation) }
    }

    /**
     * Loads the list only if there is nothing loaded yet.
     *
     * For a caller whose effect re-runs while this ViewModel does not. `TodoAppEntry`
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
        val requestGeneration = listGeneration
        launchGuarded {
            val page = api.list(cursor = requestCursor)
            // A refresh landed while this page was in flight and reset the cursor chain,
            // so this response belongs to a pagination sequence that no longer exists.
            // Dropping it is not a lost page: the refreshed first page is what the user
            // is looking at, and appending page three to it would leave page two missing
            // for the session.
            if (cursor != requestCursor || listGeneration != requestGeneration) return@launchGuarded
            // Read fresh, after the await, not captured before launchGuarded started: a
            // mutation racing this load-more must not be clobbered by a stale snapshot.
            val current = (_state.value as? ScreenState.Data)?.value?.tasks.orEmpty()
            // Append rather than replace, and guard against a double-tap
            // appending the same page twice.
            val known = current.mapTo(mutableSetOf()) { it.id }
            val merged = current + page.items.filterNot { it.id in known }
            cursor = page.nextCursor
            _state.value = ScreenState.Data(TodoContent(merged, page.nextCursor != null))
        }
    }

    /** The snackbar that showed [ScreenState.Data.error] has left; forget it. */
    fun errorShown() {
        _state.update { it.errorShown() }
    }

    fun add(title: String, onSuccess: () -> Unit = {}) = launchGuarded(onSuccess = onSuccess) {
        // Prepended, not appended: the server sorts -created_at, so the newest task is the
        // first row. Applied locally rather than by reloading page one, which would drop
        // every page after it.
        val created = api.create(title)
        update { it.copy(tasks = listOf(created) + it.tasks) }
    }

    fun toggle(task: TodoTaskOut) = launchGuarded {
        // In place, by id: a reload of page one would leave a task on any later page
        // showing its old checkbox.
        val updated = api.setDone(task.id, !task.done)
        update { c -> c.copy(tasks = c.tasks.map { if (it.id == task.id) updated else it }) }
    }

    fun setDueAt(task: TodoTaskOut, dueAt: String?) = launchGuarded {
        val updated = api.setDueAt(task.id, dueAt)
        update { c -> c.copy(tasks = c.tasks.map { if (it.id == task.id) updated else it }) }
    }

    fun remove(task: TodoTaskOut) = launchGuarded {
        api.delete(task.id)
        update { c -> c.copy(tasks = c.tasks.filterNot { it.id == task.id }) }
    }
}
