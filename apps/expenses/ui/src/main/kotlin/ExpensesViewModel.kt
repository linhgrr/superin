package com.superin.apps.expenses

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.apps.expenses.generated.BudgetIn
import com.superin.apps.expenses.generated.CategoryDeleted
import com.superin.apps.expenses.generated.CategoryIn
import com.superin.apps.expenses.generated.CategoryOut
import com.superin.apps.expenses.generated.CurrencyBudget
import com.superin.apps.expenses.generated.CurrencyTotal
import com.superin.apps.expenses.generated.ExpenseIn
import com.superin.apps.expenses.generated.ExpenseMonth
import com.superin.apps.expenses.generated.ExpenseOut
import com.superin.apps.expenses.generated.ExpenseSettingsChange
import com.superin.apps.expenses.generated.ExpenseUpdate
import com.superin.apps.expenses.generated.FundOption
import com.superin.apps.expenses.generated.IncomeIn
import com.superin.apps.expenses.generated.IncomeOut
import com.superin.apps.expenses.generated.MonthFigures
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
 * One month of expenses as the server sums it. Totals are never recomputed here: a mutation
 * reloads the month (<= 500 rows, unpaginated), so the screen and the server cannot disagree
 * about a sum.
 */
data class ExpensesContent(
    val month: YearMonth,
    val currentMonth: YearMonth,
    val items: List<ExpenseOut>,
    val totals: List<CurrencyTotal>,
    val previousTotals: List<CurrencyTotal>,
    val selectedCurrency: String?,
    // The user's categories in their order, and whether they may add one (categories.py CUSTOM_CATEGORIES).
    val categories: List<CategoryOut> = emptyList(),
    val customCategories: Boolean = false,
    // Every currency the server budgets for, active or not, with the month's numbers against it.
    val budgets: List<CurrencyBudget> = emptyList(),
    // Every goal of the user's, for the editor's fund chips (spec §4.5); none from a server older than plan 2.
    val funds: List<FundOption> = emptyList(),
    // The month's incomes, newest first (Phase 4 spec §3); none from a server older than Phase 4.
    val incomes: List<IncomeOut> = emptyList(),
    // Each currency's four figures; null only from a server older than Phase 4, which has no /incomes, so the screen
    // then shows no month card at all (spec §4.2).
    val figures: List<MonthFigures>? = null,
    // The day the user's months start on (pay-period spec §1); 1 from a server that has no such setting.
    val startDay: Int = 1,
    // The month's first and last day, the last inclusive; null from a server older than the start day.
    val fromDay: LocalDate? = null,
    val toDay: LocalDate? = null,
) {
    // A chip per currency the server budgets for: spent this month or last, or with an active budget.
    val currencies: List<String> get() = budgets.map { it.currency }
    val selectedBudget: CurrencyBudget? get() = budgets.firstOrNull { it.currency == selectedCurrency }
    val isCurrentMonth: Boolean get() = month == currentMonth
    val selectedTotal: CurrencyTotal? get() = totals.firstOrNull { it.currency == selectedCurrency }
    val previousTotal: CurrencyTotal? get() = previousTotals.firstOrNull { it.currency == selectedCurrency }
    val canGoNext: Boolean get() = month < currentMonth

    /** Whether [day] is in this month; true for no day, or with no days from an older server, which cannot say. */
    internal fun holds(day: LocalDate?): Boolean =
        day == null || fromDay == null || toDay == null || day in fromDay..toDay
}

class ExpensesViewModel(private val api: ExpensesApi, private val today: () -> LocalDate = LocalDate::now) :
    ViewModel() {
    private val _state = MutableStateFlow<ScreenState<ExpensesContent>>(ScreenState.Loading)
    val state: StateFlow<ScreenState<ExpensesContent>> = _state

    // Null until the first answer names it: the server works out the current month from the user's start day.
    private var month: YearMonth? = null

    // A chat card's day, until a load lands: its key is a snapshot of the start day then in force, and the day says
    // which month holds it now (final review I1); see settled().
    private var anchor: LocalDate? = null
    private var chosenCurrency: String? = null

    // Cancelled by every newer load or mutation, so a slower, older GET can never land last.
    private var loadJob: Job? = null

    // The write in flight, if any; see mutate().
    private var mutation: Job? = null

    // The start-day PUT in flight, if any; see setStartDay().
    private var startDayJob: Job? = null

    private val _startDaySaving = MutableStateFlow(false)

    /** True from the Save tap until the start-day answer lands or fails: the month-start sheet's busy Save. */
    val startDaySaving: StateFlow<Boolean> = _startDaySaving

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

    fun refresh() {
        _state.update { it.refreshing() }
        load(reload = true)
    }

    fun refreshIfUnloaded() {
        if (state.value !is ScreenState.Data) refresh()
    }

    /**
     * The Spending view came back on screen (ruling 10). A fund made, renamed or deleted on Funds changes the editor's
     * chips and the rows' marks, so a return reloads quietly over the month. Nothing before the first load, which the
     * Route starts, and nothing while a load is in flight.
     */
    fun open() {
        if (loadJob?.isActive == true || state.value !is ScreenState.Data) return
        load(reload = false)
    }

    /**
     * Clamped up front to the later of the loaded current month and today's calendar month, then by the answer. The
     * loaded one alone goes stale once the user's month rolls over while this ViewModel lives, and would swallow a
     * card's month that has since begun; no current key is ever past today's calendar month, so that one never does.
     * With nothing loaded yet (a chat card's month on arrival) the key goes out as given, and the answer clamps it.
     *
     * [anchor] is a card's own day: the answer for the key is checked against it, and the month before or after is read
     * instead when it does not hold the day. The month already on screen is asked again unless it holds it.
     */
    fun showMonth(target: YearMonth, anchor: LocalDate? = null) {
        val loaded = (state.value as? ScreenState.Data)?.value
        val clamped = loaded?.let { minOf(target, maxOf(it.currentMonth, YearMonth.from(today()))) } ?: target
        if (clamped == month && loaded != null && loaded.holds(anchor)) return
        month = clamped
        this.anchor = anchor
        refresh()
    }

    fun previousMonth() {
        month?.let { showMonth(it.minusMonths(1)) }
    }

    fun nextMonth() {
        val shown = month ?: return
        // At or past the loaded current month there is no next one: asking would send a GET the answer clamps back, and
        // the screen would reload the month it already shows (the user's month lags the calendar's before their day).
        val current = (state.value as? ScreenState.Data)?.value?.currentMonth
        if (current != null && shown >= current) return
        showMonth(shown.plusMonths(1))
    }

    fun selectCurrency(code: String) {
        chosenCurrency = code
        _state.update { s -> if (s is ScreenState.Data) s.copy(value = s.value.copy(selectedCurrency = code)) else s }
    }

    fun errorShown() {
        _state.update { it.errorShown() }
    }

    fun create(input: ExpenseIn, onSuccess: () -> Unit = {}) = mutate(onSuccess) { api.create(input) }

    fun update(id: String, input: ExpenseUpdate, onSuccess: () -> Unit = {}) =
        mutate(onSuccess) { api.update(id, input) }

    /** [onDeleted] gets the row DELETE returned; Undo restores that one, not [expense]. */
    fun delete(expense: ExpenseOut, onDeleted: (ExpenseOut) -> Unit = {}) =
        mutate(onSuccess = {}) { onDeleted(api.delete(expense.id)) }

    fun restore(expense: ExpenseOut) = mutate(onSuccess = {}) { api.restore(expense.id, expense.toInput()) }

    fun createCategory(input: CategoryIn, onCreated: (CategoryOut) -> Unit = {}) =
        mutate(onSuccess = {}) { onCreated(api.createCategory(input)) }

    fun updateCategory(key: String, input: CategoryIn, onSuccess: () -> Unit = {}) =
        mutate(onSuccess) { api.updateCategory(key, input) }

    /** [onDeleted] gets what DELETE returned; Undo restores that, not anything kept on screen. */
    fun deleteCategory(key: String, onDeleted: (CategoryDeleted) -> Unit = {}) =
        mutate(onSuccess = {}) { onDeleted(api.deleteCategory(key)) }

    fun restoreCategory(deleted: CategoryDeleted) = mutate(onSuccess = {}) { api.restoreCategory(deleted) }

    /**
     * Every category's limit from [month] onward (spec §2.3). The screen passes the month on screen; Undo
     * passes the month the budget was turned off in, which the user may since have stepped away from.
     */
    fun saveBudget(currency: String, limits: Map<String, String>, month: YearMonth, onSuccess: () -> Unit = {}) =
        mutate(onSuccess) { api.putBudget(currency, month, BudgetIn(limits = limits)) }

    /**
     * Off from [month] onward. [onOff] gets the limits DELETE returned; Undo saves exactly those back
     * with [saveBudget] to the same [month], which the screen captures once for both.
     */
    fun turnOffBudget(currency: String, month: YearMonth, onOff: (BudgetIn) -> Unit = {}) =
        mutate(onSuccess = {}) { onOff(api.deleteBudget(currency, month)) }

    fun createIncome(input: IncomeIn, onSuccess: () -> Unit = {}) = mutate(onSuccess) { api.createIncome(input) }

    /** The whole income (spec §3). */
    fun saveIncome(id: String, input: IncomeIn, onSuccess: () -> Unit = {}) =
        mutate(onSuccess) { api.saveIncome(id, input) }

    /** [onDeleted] gets what DELETE returned; Undo restores that. */
    fun deleteIncome(id: String, onDeleted: (IncomeOut) -> Unit = {}) =
        mutate(onSuccess = {}) { onDeleted(api.deleteIncome(id)) }

    fun restoreIncome(income: IncomeOut) = mutate(onSuccess = {}) { api.restoreIncome(income.id, income.toInput()) }

    /**
     * A new day the user's months start on (pay-period spec §5.3), then the current month again: every key now names
     * other days, so the server names the current one afresh. [onDone] gets the change, only once it landed; Undo sends
     * its `previousStartDay` back through here.
     *
     * Not dropped behind another write the way [mutate] drops one: the sheet stays open until [onDone], so a dropped
     * Save would leave it standing with nothing said. It waits for that write instead. A second call while one of its own
     * is in flight is the same Save tapped twice, and is ignored: the first answer closes the sheet.
     */
    fun setStartDay(day: Int, onDone: (ExpenseSettingsChange) -> Unit = {}) {
        if (startDayJob?.isActive == true) return
        val before = mutation
        // Saving from the tap: the wait for that write is part of it, as the PUT is.
        _startDaySaving.value = true
        val job = launchGuarded {
            try {
                before?.join()
                val change = api.putSettings(day, today())
                month = null
                onDone(change)
            } finally {
                _startDaySaving.value = false
            }
            load(reload = false)
        }
        startDayJob = job
        mutation = job
    }

    private fun load(reload: Boolean) {
        loadJob?.cancel()
        val target = month
        val anchor = anchor
        loadJob = launchGuarded(reload) {
            try {
                var asked = target
                var page = api.month(asked, today())
                // One more GET at most: the month the answer says to read instead.
                val settled = page.settled(asked, anchor)
                if (settled != page.key(asked)) {
                    asked = settled
                    page = api.month(asked, today())
                }
                val shown = page.key(asked)
                month = shown
                this.anchor = null
                show(shown, page.current(), page)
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
    // cannot POST the same expense twice.
    private fun mutate(onSuccess: () -> Unit, call: suspend () -> Unit) {
        if (mutation?.isActive == true) return
        mutation = launchGuarded {
            call()
            onSuccess()
            load(reload = false)
        }
    }

    // The month an answer is for. It names it, the first load's too; a server older than the start day names none and
    // read the calendar month asked for, or today's.
    private fun ExpenseMonth.key(asked: YearMonth?): YearMonth =
        this.month?.let(YearMonth::parse) ?: asked ?: YearMonth.from(today())

    private fun ExpenseMonth.current(): YearMonth = currentMonth?.let(YearMonth::parse) ?: YearMonth.from(today())

    /**
     * The key to read instead of this answer's, or the answer's own. A card's month asked before anything loaded can lie
     * past the user's current one: that one instead. A card's [anchor] before the answer's first day is the month
     * before's, after its last day the month after's, never past the current one (final review I1). A server older than
     * the start day sends no days, and the anchor goes unchecked.
     */
    private fun ExpenseMonth.settled(asked: YearMonth?, anchor: LocalDate?): YearMonth {
        val key = key(asked)
        val from = fromDay?.let(LocalDate::parse)
        val to = toDay?.let(LocalDate::parse)
        val step = when {
            anchor == null || from == null || to == null -> key
            anchor < from -> key.minusMonths(1)
            anchor > to -> key.plusMonths(1)
            else -> key
        }
        return minOf(step, current())
    }

    // Not `apply`: a member by that name would shadow the stdlib scope function in this class.
    private fun show(shown: YearMonth, current: YearMonth, page: ExpenseMonth) {
        val currencies = page.budgets.map { it.currency }
        val selected = chosenCurrency?.takeIf { it in currencies }
            ?: page.items.groupingBy { it.currency }.eachCount().maxByOrNull { it.value }?.key
            // The newest income's (the server sends them newest first), when it has a chip.
            ?: page.incomes?.firstOrNull()?.currency?.takeIf { it in currencies }
            ?: page.budgets.firstOrNull { it.active }?.currency
            ?: currencies.firstOrNull()
        val content = ExpensesContent(
            shown,
            current,
            page.items,
            page.totals,
            page.previousTotals,
            selected,
            page.categories,
            page.customCategories,
            page.budgets,
            funds = page.funds.orEmpty(),
            incomes = page.incomes.orEmpty(),
            figures = page.figures,
            startDay = page.startDay ?: 1,
            fromDay = page.fromDay?.let(LocalDate::parse),
            toDay = page.toDay?.let(LocalDate::parse),
        )
        // Keep an error a mutation raised while this load was in flight.
        _state.update { ScreenState.Data(content, error = (it as? ScreenState.Data)?.error) }
    }
}
