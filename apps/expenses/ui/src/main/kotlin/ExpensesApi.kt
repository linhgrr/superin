package com.superin.apps.expenses

import com.superin.apps.expenses.generated.AccountDeleted
import com.superin.apps.expenses.generated.AccountEdit
import com.superin.apps.expenses.generated.AccountIn
import com.superin.apps.expenses.generated.AccountOut
import com.superin.apps.expenses.generated.AssetsOut
import com.superin.apps.expenses.generated.BalanceIn
import com.superin.apps.expenses.generated.BudgetIn
import com.superin.apps.expenses.generated.CategoryDeleted
import com.superin.apps.expenses.generated.CategoryIn
import com.superin.apps.expenses.generated.CategoryOut
import com.superin.apps.expenses.generated.CurrencyBudget
import com.superin.apps.expenses.generated.ExpenseIn
import com.superin.apps.expenses.generated.ExpenseMonth
import com.superin.apps.expenses.generated.ExpenseOut
import com.superin.apps.expenses.generated.ExpenseSettingsChange
import com.superin.apps.expenses.generated.ExpenseSettingsIn
import com.superin.apps.expenses.generated.ExpenseSettingsOut
import com.superin.apps.expenses.generated.ExpenseUpdate
import com.superin.apps.expenses.generated.GoalDeleted
import com.superin.apps.expenses.generated.GoalIn
import com.superin.apps.expenses.generated.GoalOut
import com.superin.apps.expenses.generated.GoalsOut
import com.superin.apps.expenses.generated.IncomeIn
import com.superin.apps.expenses.generated.IncomeOut
import com.superin.apps.expenses.generated.LoanDeleted
import com.superin.apps.expenses.generated.LoanIn
import com.superin.apps.expenses.generated.LoanOut
import com.superin.apps.expenses.generated.RepayIn
import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.UserMessage
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import java.time.LocalDate
import java.time.YearMonth

private const val EXPENSES_PATH = "/v1/apps/expenses/expenses"
private const val CATEGORIES_PATH = "/v1/apps/expenses/categories"
private const val BUDGETS_PATH = "/v1/apps/expenses/budgets"
private const val ASSETS_PATH = "/v1/apps/expenses/assets"
private const val ACCOUNTS_PATH = "/v1/apps/expenses/accounts"
private const val LOANS_PATH = "/v1/apps/expenses/loans"
private const val GOALS_PATH = "/v1/apps/expenses/goals"
private const val INCOMES_PATH = "/v1/apps/expenses/incomes"
private const val SETTINGS_PATH = "/v1/apps/expenses/settings"

// Expenses' own error codes (apps/expenses/service/api.py). The SDK maps only the platform's.
internal val EXPENSES_MESSAGES = mapOf(
    "expenses_not_found" to UserMessage(R.string.expenses_not_found),
    "expenses_unknown_category" to UserMessage(R.string.expenses_unknown_category),
    "expenses_budget_incomplete" to UserMessage(R.string.expenses_budget_incomplete),
    "expenses_bad_day" to UserMessage(R.string.expenses_bad_day),
    "expenses_no_budget" to UserMessage(R.string.expenses_no_budget),
    "expenses_custom_categories_off" to UserMessage(R.string.expenses_custom_categories_off),
    "expenses_category_name_required" to UserMessage(R.string.expenses_category_name_required),
    "expenses_category_limit" to UserMessage(R.string.expenses_category_limit),
    "expenses_category_locked" to UserMessage(R.string.expenses_category_locked),
    "expenses_bad_account_type" to UserMessage(R.string.expenses_bad_account_type),
    "expenses_account_limit" to UserMessage(R.string.expenses_account_limit),
    "expenses_future_date" to UserMessage(R.string.expenses_future_date),
    "expenses_date_too_old" to UserMessage(R.string.expenses_date_too_old),
    "expenses_history_full" to UserMessage(R.string.expenses_history_full),
    "expenses_repay_over" to UserMessage(R.string.expenses_repay_over),
    "expenses_repay_before_loan" to UserMessage(R.string.expenses_repay_before_loan),
    "expenses_repayments_full" to UserMessage(R.string.expenses_repayments_full),
    "expenses_goal_limit" to UserMessage(R.string.expenses_goal_limit),
    "expenses_contributions_full" to UserMessage(R.string.expenses_contributions_full),
    "expenses_goal_overdrawn" to UserMessage(R.string.expenses_goal_overdrawn),
    "expenses_goal_account" to UserMessage(R.string.expenses_goal_account),
    "expenses_goal_linked" to UserMessage(R.string.expenses_goal_linked),
    "expenses_goal_currency" to UserMessage(R.string.expenses_goal_currency),
    "expenses_bad_fund" to UserMessage(R.string.expenses_bad_fund),
)

// Always built from the PlatformHttp that AppEntry.Content() hands down. No status handling:
// PlatformHttp turns a non-2xx into an ApiException carrying the backend code.
class ExpensesApi(http: PlatformHttp) {
    private val client: HttpClient = http.client

    /** One month, unpaginated (<= 500 rows server-side), with its totals, the previous month's, the user's
     *  categories and every currency's budget. [today] is the device's day: it makes the current month's
     *  per-day and pace numbers. [month] is the key of a month that starts on the user's day (pay-period spec §1.1);
     *  null asks for the user's current one, which the server works out from [today] and names in the answer. */
    suspend fun month(month: YearMonth?, today: LocalDate): ExpenseMonth = client.get(EXPENSES_PATH) {
        url {
            month?.let { parameters.append("month", it.toString()) }
            parameters.append("today", today.toString())
        }
    }.body()

    /** The day of the month the user's months start on, 1-31 (31 is each month's last day). */
    suspend fun settings(): ExpenseSettingsOut = client.get(SETTINGS_PATH).body()

    /** A new start day. [today] makes the answer's current month and which budgets move (spec §1.3). */
    suspend fun putSettings(startDay: Int, today: LocalDate): ExpenseSettingsChange = client.put(SETTINGS_PATH) {
        url { parameters.append("today", today.toString()) }
        setBody(ExpenseSettingsIn(startDay = startDay))
    }.body()

    /** Every category's limit, for [month] onward. */
    suspend fun putBudget(currency: String, month: YearMonth, input: BudgetIn): CurrencyBudget =
        client.put("$BUDGETS_PATH/$currency") {
            url { parameters.append("month", month.toString()) }
            setBody(input)
        }.body()

    /** Off from [month] on; answers the limits that were in force, which Undo saves back. */
    suspend fun deleteBudget(currency: String, month: YearMonth): BudgetIn =
        client.delete("$BUDGETS_PATH/$currency") { url { parameters.append("month", month.toString()) } }.body()

    suspend fun create(input: ExpenseIn): ExpenseOut = client.post(EXPENSES_PATH) { setBody(input) }.body()

    suspend fun update(id: String, input: ExpenseUpdate): ExpenseOut =
        client.patch("$EXPENSES_PATH/$id") { setBody(input) }.body()

    /** The row as it was when deleted, edits included: the only body [restore] may be given. */
    suspend fun delete(id: String): ExpenseOut = client.delete("$EXPENSES_PATH/$id").body()

    /** Undo of a delete: back under [id], so a chat card that names it stays right. */
    suspend fun restore(id: String, input: ExpenseIn): ExpenseOut =
        client.post("$EXPENSES_PATH/$id/restore") { setBody(input) }.body()

    suspend fun createCategory(input: CategoryIn): CategoryOut = client.post(CATEGORIES_PATH) { setBody(input) }.body()

    /** Both fields, always: null puts a default's name or emoji back. */
    suspend fun updateCategory(key: String, input: CategoryIn): CategoryOut =
        client.put("$CATEGORIES_PATH/$key") { setBody(input) }.body()

    /** What came off, moved expense ids included: the only body [restoreCategory] may be given. */
    suspend fun deleteCategory(key: String): CategoryDeleted = client.delete("$CATEGORIES_PATH/$key").body()

    suspend fun restoreCategory(deleted: CategoryDeleted): CategoryOut =
        client.post("$CATEGORIES_PATH/${deleted.category.key}/restore") { setBody(deleted) }.body()

    /** One currency's Assets view: the net, its change, the 12 month-ends and the accounts. [currency] is the one
     *  asked for, null for the user's first; the server falls back to that one when the user has none in it.
     *  [today] is the device's day, which ends the twelve months. */
    suspend fun assets(currency: String?, today: LocalDate): AssetsOut = client.get(ASSETS_PATH) {
        url {
            currency?.let { parameters.append("currency", it) }
            parameters.append("today", today.toString())
        }
    }.body()

    suspend fun createAccount(input: AccountIn): AccountOut = client.post(ACCOUNTS_PATH) { setBody(input) }.body()

    /** The details only: the currency is fixed, and the balance has its own write. */
    suspend fun editAccount(id: String, input: AccountEdit): AccountOut =
        client.put("$ACCOUNTS_PATH/$id") { setBody(input) }.body()

    /** The balance as of a day; the server keeps the latest-dated one as the account's balance. */
    suspend fun setBalance(id: String, input: BalanceIn): AccountOut =
        client.put("$ACCOUNTS_PATH/$id/balance") { setBody(input) }.body()

    /** The account with its whole history: the only body [restoreAccount] may be given. */
    suspend fun deleteAccount(id: String): AccountDeleted = client.delete("$ACCOUNTS_PATH/$id").body()

    suspend fun restoreAccount(deleted: AccountDeleted): AccountOut =
        client.post("$ACCOUNTS_PATH/${deleted.id}/restore") { setBody(deleted) }.body()

    suspend fun createLoan(input: LoanIn): LoanOut = client.post(LOANS_PATH) { setBody(input) }.body()

    /** The whole loan, repayments included (spec §4.4): the server replaces it. */
    suspend fun saveLoan(id: String, input: LoanIn): LoanOut = client.put("$LOANS_PATH/$id") { setBody(input) }.body()

    /** One repayment more; the server refuses one over what remains (`expenses_repay_over`). */
    suspend fun repayLoan(id: String, input: RepayIn): LoanOut =
        client.post("$LOANS_PATH/$id/repay") { setBody(input) }.body()

    /** The loan as it was: the only body [restoreLoan] may be given. */
    suspend fun deleteLoan(id: String): LoanDeleted = client.delete("$LOANS_PATH/$id").body()

    suspend fun restoreLoan(deleted: LoanDeleted): LoanOut =
        client.post("$LOANS_PATH/${deleted.id}/restore") { setBody(deleted) }.body()

    /** Every goal in the view's order (spec §2) and every asset account the sheet may link. [today] is the device's
     *  day, which dates each pace and overdue count. */
    suspend fun goals(today: LocalDate): GoalsOut =
        client.get(GOALS_PATH) { url { parameters.append("today", today.toString()) } }.body()

    suspend fun createGoal(input: GoalIn): GoalOut = client.post(GOALS_PATH) { setBody(input) }.body()

    /** The whole goal, contributions included (deviation 4): the server replaces it. */
    suspend fun saveGoal(id: String, input: GoalIn): GoalOut = client.put("$GOALS_PATH/$id") { setBody(input) }.body()

    /** The goal as it was: the only body [restoreGoal] may be given. */
    suspend fun deleteGoal(id: String): GoalDeleted = client.delete("$GOALS_PATH/$id").body()

    suspend fun restoreGoal(deleted: GoalDeleted): GoalOut =
        client.post("$GOALS_PATH/${deleted.id}/restore") { setBody(deleted) }.body()

    suspend fun createIncome(input: IncomeIn): IncomeOut = client.post(INCOMES_PATH) { setBody(input) }.body()

    /** The whole income (spec §3): the server replaces it. */
    suspend fun saveIncome(id: String, input: IncomeIn): IncomeOut =
        client.put("$INCOMES_PATH/$id") { setBody(input) }.body()

    /** The income as it was: what [restoreIncome] sends back. */
    suspend fun deleteIncome(id: String): IncomeOut = client.delete("$INCOMES_PATH/$id").body()

    suspend fun restoreIncome(id: String, input: IncomeIn): IncomeOut =
        client.post("$INCOMES_PATH/$id/restore") { setBody(input) }.body()
}
