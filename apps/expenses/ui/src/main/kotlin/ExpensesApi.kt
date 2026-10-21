package com.superin.apps.expenses

import com.superin.apps.expenses.generated.BudgetIn
import com.superin.apps.expenses.generated.CategoryDeleted
import com.superin.apps.expenses.generated.CategoryIn
import com.superin.apps.expenses.generated.CategoryOut
import com.superin.apps.expenses.generated.CurrencyBudget
import com.superin.apps.expenses.generated.ExpenseIn
import com.superin.apps.expenses.generated.ExpenseMonth
import com.superin.apps.expenses.generated.ExpenseOut
import com.superin.apps.expenses.generated.ExpenseUpdate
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
)

// Always built from the PlatformHttp that AppEntry.Content() hands down. No status handling:
// PlatformHttp turns a non-2xx into an ApiException carrying the backend code.
class ExpensesApi(http: PlatformHttp) {
    private val client: HttpClient = http.client

    /** One month, unpaginated (<= 500 rows server-side), with its totals, the previous month's, the user's
     *  categories and every currency's budget. [today] is the device's day: it makes the current month's
     *  per-day and pace numbers. */
    suspend fun month(month: YearMonth, today: LocalDate): ExpenseMonth = client.get(EXPENSES_PATH) {
        url {
            parameters.append("month", month.toString())
            parameters.append("today", today.toString())
        }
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
}
