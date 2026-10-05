package com.superin.apps.journal

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.apps.journal.generated.EntryIn
import com.superin.apps.journal.generated.EntryMonth
import com.superin.apps.journal.generated.EntryOut
import com.superin.apps.journal.generated.EntryUpdate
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
import java.time.YearMonth

/**
 * One month of entries in the server's order. Never re-sorted or patched here: a write reloads the
 * month (<= 300 rows, unpaginated), so the screen and the server cannot disagree.
 */
data class JournalContent(
    val month: YearMonth,
    val currentMonth: YearMonth,
    val entries: List<EntryOut>,
) {
    val canGoNext: Boolean get() = month < currentMonth
}

class JournalViewModel(private val api: JournalApi, private val today: () -> LocalDate = LocalDate::now) :
    ViewModel() {
    private val _state = MutableStateFlow<ScreenState<JournalContent>>(ScreenState.Loading)
    val state: StateFlow<ScreenState<JournalContent>> = _state

    private var month: YearMonth = YearMonth.from(today())

    // Cancelled by every newer load or mutation, so a slower, older GET can never land last.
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
                _state.update { it.failing(e.toUserMessage(JOURNAL_MESSAGES), reload) }
            }
        }

    fun refresh() {
        _state.update { it.refreshing() }
        load(reload = true)
    }

    fun refreshIfUnloaded() {
        if (state.value !is ScreenState.Data) refresh()
    }

    fun showMonth(target: YearMonth) {
        val clamped = minOf(target, YearMonth.from(today()))
        if (clamped == month && state.value is ScreenState.Data) return
        month = clamped
        refresh()
    }

    fun previousMonth() = showMonth(month.minusMonths(1))

    fun nextMonth() = showMonth(month.plusMonths(1))

    fun errorShown() {
        _state.update { it.errorShown() }
    }

    fun create(input: EntryIn, onSuccess: () -> Unit = {}) = mutate(onSuccess) { api.create(input) }

    fun update(id: String, input: EntryUpdate, onSuccess: () -> Unit = {}) = mutate(onSuccess) { api.update(id, input) }

    /** [onDeleted] gets the row DELETE returned; Undo restores that one, not [entry]. */
    fun delete(entry: EntryOut, onDeleted: (EntryOut) -> Unit = {}) =
        mutate(onSuccess = {}) { onDeleted(api.delete(entry.id)) }

    fun restore(entry: EntryOut) = mutate(onSuccess = {}) { api.restore(entry.id, entry.toRestore()) }

    private fun load(reload: Boolean) {
        loadJob?.cancel()
        val target = month
        loadJob = launchGuarded(reload) {
            try {
                show(target, api.month(target))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A failed switch leaves the old month on screen; month must keep matching it.
                (_state.value as? ScreenState.Data)?.let { month = it.value.month }
                throw e
            }
        }
    }

    // A mutation is never cancelled: the write may already have happened. Its reload goes
    // through load(), which cancels any older in-flight GET so that the newest month wins.
    // One at a time: a write while another is in flight is dropped, so a double tap on Save
    // cannot POST the same entry twice. A failed write ends the job, which releases the guard.
    private fun mutate(onSuccess: () -> Unit, call: suspend () -> Unit) {
        if (mutation?.isActive == true) return
        mutation = launchGuarded {
            call()
            onSuccess()
            load(reload = false)
        }
    }

    // Not `apply`: a member by that name would shadow the stdlib scope function in this class.
    private fun show(target: YearMonth, page: EntryMonth) {
        val content = JournalContent(target, YearMonth.from(today()), page.items)
        // Keep an error a mutation raised while this load was in flight.
        _state.update { ScreenState.Data(content, error = (it as? ScreenState.Data)?.error) }
    }
}
