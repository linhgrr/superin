package com.superin.apps.todo

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.apps.todo.generated.TodoTaskOut
import com.superin.platform.sdk.toUserMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class TodoViewModel(private val api: TodoApi) : ViewModel() {
    private val _tasks = MutableStateFlow<List<TodoTaskOut>>(emptyList())
    val tasks: StateFlow<List<TodoTaskOut>> = _tasks

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    // Named launchGuarded rather than `run` so it doesn't shadow Kotlin's stdlib `run` scope
    // function inside this class. `onSuccess` runs only after both `block()` and the reload
    // succeed, so a caller (e.g. TodoScreen clearing its text input) can rely on it never
    // firing for a failed operation.
    private inline fun launchGuarded(crossinline onSuccess: () -> Unit = {}, crossinline block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
                _tasks.value = api.list()
                _error.value = null
                onSuccess()
            } catch (e: CancellationException) {
                // Rethrow before the Exception catch below: CancellationException IS an
                // Exception, and Kotlin takes the first matching clause, so reversing this
                // order would silently swallow cancellation and break structured concurrency.
                throw e
            } catch (e: Exception) {
                _error.value = e.toUserMessage()
            }
        }
    }

    fun refresh() = launchGuarded {}
    fun add(title: String, onSuccess: () -> Unit = {}) = launchGuarded(onSuccess) { api.create(title) }
    fun toggle(task: TodoTaskOut) = launchGuarded { api.setDone(task.id, !task.done) }
    fun remove(task: TodoTaskOut) = launchGuarded { api.delete(task.id) }
}
