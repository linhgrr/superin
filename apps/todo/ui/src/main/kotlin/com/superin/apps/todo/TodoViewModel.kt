package com.superin.apps.todo

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.apps.todo.generated.TodoTaskOut
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class TodoViewModel(private val api: TodoApi) : ViewModel() {
    private val _tasks = MutableStateFlow<List<TodoTaskOut>>(emptyList())
    val tasks: StateFlow<List<TodoTaskOut>> = _tasks

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private inline fun run(crossinline block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
                _tasks.value = api.list()
                _error.value = null
            } catch (e: CancellationException) {
                // Rethrow before the Exception catch below: CancellationException IS an
                // Exception, and Kotlin takes the first matching clause, so reversing this
                // order would silently swallow cancellation and break structured concurrency.
                throw e
            } catch (e: Exception) {
                _error.value = e.message ?: "network error"
            }
        }
    }

    fun refresh() = run {}
    fun add(title: String) = run { api.create(title) }
    fun toggle(task: TodoTaskOut) = run { api.setDone(task.id, !task.done) }
    fun remove(task: TodoTaskOut) = run { api.delete(task.id) }
}
