package com.superin.apps.todo

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.apps.todo.generated.TodoTaskOut
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.toUserMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class TodoViewModel(private val api: TodoApi) : ViewModel() {
    // Todo's own error codes and their messages. The platform SDK maps only its own
    // vocabulary; a plugin's codes carry its id as a prefix and it renders them itself.
    // tools/lint/check_isolation.py checks that every code the service raises has a string
    // of the same name in this module's res/values.
    private val messages = mapOf("todo_task_not_found" to UserMessage(R.string.todo_task_not_found))

    private val _tasks = MutableStateFlow<List<TodoTaskOut>>(emptyList())
    val tasks: StateFlow<List<TodoTaskOut>> = _tasks

    private val nextCursor = MutableStateFlow<String?>(null)

    /** True while the server has more tasks than the client has loaded. */
    val hasMore: StateFlow<Boolean> = nextCursor.map { it != null }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _error = MutableStateFlow<UserMessage?>(null)
    val error: StateFlow<UserMessage?> = _error

    // Named launchGuarded rather than `run` so it doesn't shadow Kotlin's stdlib `run` scope
    // function inside this class. `onSuccess` runs only after both `block()` and the reload
    // succeed, so a caller (e.g. TodoScreen clearing its text input) can rely on it never
    // firing for a failed operation.
    private inline fun launchGuarded(crossinline onSuccess: () -> Unit = {}, crossinline block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
                _error.value = null
                onSuccess()
            } catch (e: CancellationException) {
                // Rethrow before the Exception catch below: CancellationException IS an
                // Exception, and Kotlin takes the first matching clause, so reversing this
                // order would silently swallow cancellation and break structured concurrency.
                throw e
            } catch (e: Exception) {
                _error.value = e.toUserMessage(messages)
            }
        }
    }

    /** Replaces the list with the first page. Any mutation ends here, which is
     *  why a mutation returns the user to the top of a paged list. */
    private suspend fun reload() {
        val page = api.list(cursor = null)
        _tasks.value = page.items
        nextCursor.value = page.nextCursor
    }

    fun refresh() = launchGuarded { reload() }

    fun loadMore() {
        val cursor = nextCursor.value ?: return
        launchGuarded {
            val page = api.list(cursor = cursor)
            // Append rather than replace, and guard against a double-tap
            // appending the same page twice.
            val known = _tasks.value.mapTo(mutableSetOf()) { it.id }
            _tasks.value = _tasks.value + page.items.filterNot { it.id in known }
            nextCursor.value = page.nextCursor
        }
    }

    fun add(title: String, onSuccess: () -> Unit = {}) = launchGuarded(onSuccess) {
        api.create(title)
        reload()
    }

    fun toggle(task: TodoTaskOut) = launchGuarded {
        api.setDone(task.id, !task.done)
        reload()
    }

    fun remove(task: TodoTaskOut) = launchGuarded {
        api.delete(task.id)
        reload()
    }
}
