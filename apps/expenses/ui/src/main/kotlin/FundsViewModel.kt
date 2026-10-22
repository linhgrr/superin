package com.superin.apps.expenses

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.apps.expenses.generated.GoalDeleted
import com.superin.apps.expenses.generated.GoalIn
import com.superin.apps.expenses.generated.GoalsOut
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
import java.time.LocalDate

/**
 * The Funds view (spec §4.2): every goal with its progress, pace and link, as the server derives them, and the asset
 * accounts the goal sheet may link. Nothing is derived here: a write reloads the view.
 */
class FundsViewModel(private val api: ExpensesApi, private val today: () -> LocalDate = LocalDate::now) :
    ViewModel() {
    private val _state = MutableStateFlow<ScreenState<GoalsOut>>(ScreenState.Loading)
    val state: StateFlow<ScreenState<GoalsOut>> = _state

    // Cancelled by every newer load, so a slower, older GET can never land last.
    private var loadJob: Job? = null

    // The write in flight, if any; see mutate().
    private var mutation: Job? = null

    private inline fun launchGuarded(reload: Boolean = false, crossinline block: suspend () -> Unit): Job =
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.failing(e.toUserMessage(EXPENSES_MESSAGES), reload) }
            }
        }

    /**
     * The view came on screen (deviation 11). A balance set on Assets or in chat moves a linked fund, so a return
     * reloads quietly over the list; the first open loads from nothing. Nothing while a load is in flight.
     */
    fun open() {
        if (loadJob?.isActive == true) return
        if (state.value is ScreenState.Data) load(reload = false) else refresh()
    }

    fun refresh() {
        _state.update { it.refreshing() }
        load(reload = true)
    }

    fun errorShown() {
        _state.update { it.errorShown() }
    }

    fun createGoal(input: GoalIn, onSuccess: () -> Unit = {}) = mutate(onSuccess) { api.createGoal(input) }

    /** The whole goal, contributions included (deviation 4). */
    fun saveGoal(id: String, input: GoalIn, onSuccess: () -> Unit = {}) = mutate(onSuccess) { api.saveGoal(id, input) }

    /** [onDeleted] gets what DELETE returned; Undo restores exactly that. */
    fun deleteGoal(id: String, onDeleted: (GoalDeleted) -> Unit = {}) =
        mutate(onSuccess = {}) { onDeleted(api.deleteGoal(id)) }

    fun restoreGoal(deleted: GoalDeleted) = mutate(onSuccess = {}) { api.restoreGoal(deleted) }

    private fun load(reload: Boolean) {
        loadJob?.cancel()
        loadJob = launchGuarded(reload) {
            val page = api.goals(today())
            // Keep an error a mutation raised while this load was in flight.
            _state.update { ScreenState.Data(page, error = (it as? ScreenState.Data)?.error) }
        }
    }

    // As AssetsViewModel's: never cancelled (the write may have happened), one at a time (a double tap on Save sends
    // one), and the reload goes through load(), so the newest view wins. A failed write reloads nothing.
    private fun mutate(onSuccess: () -> Unit, call: suspend () -> Unit) {
        if (mutation?.isActive == true) return
        mutation = launchGuarded {
            call()
            onSuccess()
            load(reload = false)
        }
    }
}
