package com.superin.apps.habits

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.apps.habits.generated.HabitPatch
import com.superin.apps.habits.generated.HabitStats
import com.superin.apps.habits.generated.HabitSummary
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
import java.time.LocalDate

/** The write key of a habit not created yet: a stored id is a Mongo ObjectId, never empty. */
private const val NEW = ""

/** The open detail sheet: which habit, and its stats once they land or why they did not. */
data class HabitDetail(
    val habitId: String,
    val stats: HabitStats? = null,
    val error: UserMessage? = null,
)

/**
 * The habits as the server summarised them for [today]. Streaks and dots are never computed here
 * (spec §3.2): a write shows the row the server answered with, then reloads.
 */
data class HabitsContent(
    val habits: List<HabitSummary>,
    val today: LocalDate,
    val detail: HabitDetail? = null,
) {
    /** The habits not paused: the done-today line counts these only (plan 2c ruling 9). */
    val activeCount: Int get() = habits.count { !it.paused }

    val doneToday: Int get() = habits.count { !it.paused && it.checkedToday }
}

class HabitsViewModel(private val api: HabitsApi, private val today: () -> LocalDate = LocalDate::now) :
    ViewModel() {
    private val _state = MutableStateFlow<ScreenState<HabitsContent>>(ScreenState.Loading)
    val state: StateFlow<ScreenState<HabitsContent>> = _state

    // Cancelled by every newer load, so a slower, older GET can never land last.
    private var loadJob: Job? = null
    private var statsJob: Job? = null

    // Writes in flight, by habit id (NEW for a create). A second write on a habit while one is in
    // flight is dropped: a double tap on Save cannot create two habits, and two check-ins on one
    // habit never race each other's streak recompute on the server (streaks.py `_recompute`).
    private val writing = mutableSetOf<String>()

    private inline fun launchGuarded(reload: Boolean = false, crossinline block: suspend () -> Unit): Job =
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.failing(e.toUserMessage(HABITS_MESSAGES), reload) }
            }
        }

    fun refresh() {
        _state.update { it.refreshing() }
        load(reload = true)
    }

    /** On arrival and on every return: also reloads a list read on an earlier day, whose dots are a day off. */
    fun refreshIfUnloaded() {
        val shown = state.value
        if (shown !is ScreenState.Data || shown.value.today != today()) refresh()
    }

    fun errorShown() {
        _state.update { it.errorShown() }
    }

    fun create(name: String, onSuccess: () -> Unit = {}) {
        mutate(NEW, onSuccess) { put(api.create(name, it)) }
    }

    fun rename(id: String, name: String, onSuccess: () -> Unit = {}) {
        mutate(id, onSuccess) { put(api.rename(id, name, it)) }
    }

    /**
     * Pauses from today; [resumeOn] is the first day back (after today), null until [resume].
     *
     * @return whether the write started. False when another write on this habit is still in flight
     *   (a check-in, say): nothing is sent, so the pause sheet stays usable and a second tap goes through.
     */
    fun pause(id: String, resumeOn: LocalDate?, onSuccess: () -> Unit = {}): Boolean = mutate(id, onSuccess) {
        put(api.patch(id, HabitPatch(paused = true, resumeOn = resumeOn?.toString()), it))
    }

    /** Ends the pause: today counts as active again. */
    fun resume(id: String) {
        mutate(id, onSuccess = {}) { put(api.patch(id, HabitPatch(paused = false), it)) }
    }

    /** Checks [day] in when [checked], out otherwise. */
    fun toggle(id: String, day: LocalDate, checked: Boolean) {
        mutate(id, onSuccess = {}) { put(if (checked) api.checkIn(id, day, it) else api.undoCheckIn(id, day, it)) }
    }

    fun delete(id: String) {
        mutate(id, onSuccess = {}) {
            api.delete(id)
            edit { c ->
                c.copy(
                    habits = c.habits.filterNot { h -> h.id == id },
                    detail = c.detail?.takeIf { d -> d.habitId != id },
                )
            }
        }
    }

    fun openHabit(id: String) {
        statsJob?.cancel()
        edit { it.copy(detail = HabitDetail(id)) }
        statsJob = viewModelScope.launch {
            val detail = try {
                HabitDetail(id, stats = api.stats(id, today()))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                HabitDetail(id, error = e.toUserMessage(HABITS_MESSAGES))
            }
            edit { c -> if (c.detail?.habitId == id) c.copy(detail = detail) else c }
        }
    }

    fun closeHabit() {
        statsJob?.cancel()
        edit { it.copy(detail = null) }
    }

    private fun load(reload: Boolean) {
        loadJob?.cancel()
        loadJob = launchGuarded(reload) {
            val day = today()
            show(api.list(day), day)
        }
    }

    // A write is never cancelled: it may already have happened. Its reload goes through load(),
    // which cancels any older in-flight GET, so the list ends on what the server holds. Answers whether
    // the write started: false when one on the same key was already in flight, and nothing was sent.
    private fun mutate(key: String, onSuccess: () -> Unit, call: suspend (LocalDate) -> Unit): Boolean {
        if (!writing.add(key)) return false
        launchGuarded {
            try {
                call(today())
            } finally {
                writing.remove(key)
            }
            onSuccess()
            load(reload = false)
        }
        return true
    }

    /** The row a write answered with, in its place, or appended for a new habit. The reload settles the rest. */
    private fun put(row: HabitSummary) = edit { c ->
        val at = c.habits.indexOfFirst { it.id == row.id }
        c.copy(habits = if (at < 0) c.habits + row else c.habits.toMutableList().apply { set(at, row) })
    }

    private inline fun edit(crossinline change: (HabitsContent) -> HabitsContent) {
        _state.update { s -> if (s is ScreenState.Data) s.copy(value = change(s.value)) else s }
    }

    // Not `apply`: a member by that name would shadow the stdlib scope function in this class.
    private fun show(habits: List<HabitSummary>, day: LocalDate) {
        _state.update { s ->
            val shown = s as? ScreenState.Data
            // An open sheet stays while its habit is still listed. An error a write raised while
            // this load was in flight stays too.
            val detail = shown?.value?.detail?.takeIf { d -> habits.any { it.id == d.habitId } }
            ScreenState.Data(HabitsContent(habits, day, detail), error = shown?.error)
        }
    }
}
