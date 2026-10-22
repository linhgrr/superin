package com.superin.apps.expenses

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.apps.expenses.generated.AccountDeleted
import com.superin.apps.expenses.generated.AccountEdit
import com.superin.apps.expenses.generated.AccountIn
import com.superin.apps.expenses.generated.AssetsOut
import com.superin.apps.expenses.generated.BalanceIn
import com.superin.apps.expenses.generated.LoanDeleted
import com.superin.apps.expenses.generated.LoanIn
import com.superin.apps.expenses.generated.RepayIn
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
 * The Assets view (spec §4.1): one currency's net worth, accounts and loans, as the server computes them. Nothing is
 * summed here: a write reloads the view, so the screen and the server cannot disagree about a net.
 */
class AssetsViewModel(private val api: ExpensesApi, private val today: () -> LocalDate = LocalDate::now) :
    ViewModel() {
    private val _state = MutableStateFlow<ScreenState<AssetsOut>>(ScreenState.Loading)
    val state: StateFlow<ScreenState<AssetsOut>> = _state

    // The currency asked for: the first open's, then the one the view shows or the user picked.
    private var currency: String? = null
    private var opened = false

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
     * The view came on screen. The first open asks for [preferred] (the Spending view's currency, or a card's);
     * a later one keeps the view's own. Loads unless content stands or a load is in flight.
     */
    fun open(preferred: String?) {
        if (!opened) {
            opened = true
            currency = preferred
        }
        if (state.value !is ScreenState.Data && loadJob?.isActive != true) refresh()
    }

    fun refresh() {
        _state.update { it.refreshing() }
        load(reload = true)
    }

    fun selectCurrency(code: String) {
        currency = code
        refresh()
    }

    fun errorShown() {
        _state.update { it.errorShown() }
    }

    /** The view then shows the new account's currency. */
    fun createAccount(input: AccountIn, onSuccess: () -> Unit = {}) = mutate(onSuccess) {
        api.createAccount(input)
        currency = input.currency
    }

    /**
     * Only what changed (spec §4.3): [edit] for the details, [balance] for a new balance or as-of date, each
     * null when unchanged. Neither changed is a save that succeeds without a request.
     *
     * @param onDetailsSaved runs once the details PUT went through, before the balance PUT: if that one fails, the
     *   sheet knows the details are stored, so its retry sends only the balance.
     */
    fun saveAccount(
        id: String,
        edit: AccountEdit?,
        balance: BalanceIn?,
        onDetailsSaved: () -> Unit = {},
        onSuccess: () -> Unit = {},
    ) {
        if (edit == null && balance == null) return onSuccess()
        mutate(onSuccess) {
            edit?.let {
                api.editAccount(id, it)
                onDetailsSaved()
            }
            balance?.let {
                try {
                    api.setBalance(id, it)
                } catch (e: Exception) {
                    // The details are stored: reload, so the row shows them while the sheet offers the retry.
                    // The failure still lands (launchGuarded), and the reload keeps it.
                    if (edit != null) load(reload = false)
                    throw e
                }
            }
        }
    }

    /** [onDeleted] gets what DELETE returned; Undo restores exactly that. */
    fun deleteAccount(id: String, onDeleted: (AccountDeleted) -> Unit = {}) =
        mutate(onSuccess = {}) { onDeleted(api.deleteAccount(id)) }

    fun restoreAccount(deleted: AccountDeleted) = mutate(onSuccess = {}) { api.restoreAccount(deleted) }

    /** The view then shows the new loan's currency. */
    fun createLoan(input: LoanIn, onSuccess: () -> Unit = {}) = mutate(onSuccess) {
        api.createLoan(input)
        currency = input.currency
    }

    /** The whole loan (spec §4.4). Its currency may have changed (plan 2 deviation 10): the view follows it. */
    fun saveLoan(id: String, input: LoanIn, onSuccess: () -> Unit = {}) = mutate(onSuccess) {
        api.saveLoan(id, input)
        currency = input.currency
    }

    /**
     * One repayment more: the one-tap Repaid sends what remains, as of the device's today. A tap while a write or the
     * reload after it is pending is ignored: the row still offers Repaid until the reload lands, and a second repayment
     * of the same remainder would come back as "over what remains" and replace the Undo.
     *
     * A call is also ignored unless the loaded view still holds that loan, open, with exactly [input]'s amount left:
     * a row that is animating out keeps the Repaid of its old remainder, and a tap on it must not reach the server.
     */
    fun repayLoan(id: String, input: RepayIn, onSuccess: () -> Unit = {}) {
        if (loadJob?.isActive == true) return
        if (!stillOwes(id, input.amount)) return
        mutate(onSuccess) { api.repayLoan(id, input) }
    }

    // Compared as numbers: "300000" and "300000.00" are the same remainder.
    private fun stillOwes(id: String, amount: String): Boolean {
        val loans = (_state.value as? ScreenState.Data)?.value?.loans.orEmpty()
        val asked = amount.toBigDecimalOrNull() ?: return false
        return loans.any { !it.settled && it.id == id && it.remaining.toBigDecimalOrNull()?.compareTo(asked) == 0 }
    }

    /** [onDeleted] gets what DELETE returned; Undo restores exactly that. */
    fun deleteLoan(id: String, onDeleted: (LoanDeleted) -> Unit = {}) =
        mutate(onSuccess = {}) { onDeleted(api.deleteLoan(id)) }

    fun restoreLoan(deleted: LoanDeleted) = mutate(onSuccess = {}) { api.restoreLoan(deleted) }

    private fun load(reload: Boolean) {
        loadJob?.cancel()
        val asked = currency
        loadJob = launchGuarded(reload) {
            val page = api.assets(asked, today())
            // The server may answer another currency (none left in the asked one): the view follows it.
            currency = page.currency
            // Keep an error a mutation raised while this load was in flight.
            _state.update { ScreenState.Data(page, error = (it as? ScreenState.Data)?.error) }
        }
    }

    // As ExpensesViewModel's: never cancelled (the write may have happened), one at a time (a double tap on
    // Save sends one), and the reload goes through load(), so the newest view wins. A failed write reloads
    // nothing, except a save whose details went through before its balance failed (see saveAccount).
    private fun mutate(onSuccess: () -> Unit, call: suspend () -> Unit) {
        if (mutation?.isActive == true) return
        mutation = launchGuarded {
            call()
            onSuccess()
            load(reload = false)
        }
    }
}
