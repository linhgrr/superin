package com.superin.apps.expenses

import com.superin.platform.sdk.NotificationArg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

/**
 * `notification()` words Expenses' budget pushes. The keys come from `apps/expenses/service/triggers.py`
 * as an untyped `Map<String, String>`, so a wrong key or an empty value would drop the push silently in
 * production: pinned here by a plain unit test.
 */
class ExpensesAppEntryTest {
    private val entry = ExpensesAppEntry()
    private val locale = Locale.US

    private fun money(amount: String, currency: String = "USD") =
        NotificationArg.Text(formatMoney(amount, currency, locale))

    private fun warning(type: String, vararg extra: Pair<String, String>) = mapOf(
        "type" to type,
        "currency" to "USD",
        "category" to "food",
        "categoryName" to "",
        "categoryEmoji" to "",
        "spent" to "1500",
        "limit" to "2000",
        "projectedOver" to "",
        "dailyLeft" to "25.50",
    ) + extra

    @Test
    fun `a pace push names the category and says how far over and how much a day`() {
        val data = warning("expenses_budget_pace", "projectedOver" to "300")

        val n = requireNotNull(entry.notification(data, locale))

        assertEquals(R.string.expenses_push_pace_title, n.titleRes)
        assertEquals(R.string.expenses_push_pace_body, n.bodyRes)
        assertEquals(listOf(NotificationArg.Res(R.string.expenses_category_food)), n.titleArgs)
        assertEquals(listOf(money("300"), money("25.50"), money("2000")), n.bodyArgs)
    }

    @Test
    fun `a named category is named by its own words`() {
        val data = warning(
            "expenses_budget_pace",
            "category" to "c1",
            "categoryName" to "Ăn uống",
            "projectedOver" to "300",
        )

        val n = requireNotNull(entry.notification(data, locale))

        assertEquals(listOf(NotificationArg.Text("Ăn uống")), n.titleArgs)
    }

    @Test
    fun `an unknown category key without a name reads as Other`() {
        val n = requireNotNull(entry.notification(warning("expenses_budget_full", "category" to "gone"), locale))

        assertEquals(listOf(NotificationArg.Res(R.string.expenses_category_other)), n.titleArgs)
    }

    @Test
    fun `the eighty percent and full pushes carry spent and limit`() {
        val eighty = requireNotNull(entry.notification(warning("expenses_budget_80"), locale))
        assertEquals(R.string.expenses_push_80_title, eighty.titleRes)
        assertEquals(R.string.expenses_push_80_body, eighty.bodyRes)
        assertEquals(listOf(money("1500"), money("2000"), money("25.50")), eighty.bodyArgs)

        val full = requireNotNull(entry.notification(warning("expenses_budget_full"), locale))
        assertEquals(R.string.expenses_push_full_title, full.titleRes)
        assertEquals(R.string.expenses_push_full_body, full.bodyRes)
        assertEquals(listOf(money("1500"), money("2000")), full.bodyArgs)
    }

    @Test
    fun `the recap picks its body by what it knows`() {
        val base = mapOf(
            "type" to "expenses_weekly_recap",
            "currency" to "USD",
            "weekSpent" to "120",
            "previousWeekSpent" to "90.50",
            "dailyLeft" to "",
            "nearCategory" to "",
            "nearCategoryName" to "",
            "nearPercent" to "",
        )

        val plain = requireNotNull(entry.notification(base, locale))
        assertEquals(R.string.expenses_push_recap_title, plain.titleRes)
        assertEquals(R.string.expenses_push_recap_body, plain.bodyRes)
        assertEquals(listOf(money("120"), money("90.50")), plain.bodyArgs)
        assertTrue(plain.titleArgs.isEmpty())

        val daily = requireNotNull(entry.notification(base + ("dailyLeft" to "25.50"), locale))
        assertEquals(R.string.expenses_push_recap_body_daily, daily.bodyRes)
        assertEquals(listOf(money("120"), money("90.50"), money("25.50")), daily.bodyArgs)

        val near = requireNotNull(
            entry.notification(
                base + mapOf("dailyLeft" to "25.50", "nearCategory" to "food", "nearPercent" to "85"),
                locale,
            ),
        )
        assertEquals(R.string.expenses_push_recap_body_near, near.bodyRes)
        assertEquals(
            listOf(
                money("120"),
                money("90.50"),
                money("25.50"),
                NotificationArg.Res(R.string.expenses_category_food),
                NotificationArg.Text("85"),
            ),
            near.bodyArgs,
        )

        val named = requireNotNull(
            entry.notification(
                base +
                    mapOf(
                        "dailyLeft" to "25.50",
                        "nearCategory" to "c1",
                        "nearCategoryName" to "Cà phê",
                        "nearPercent" to "85",
                    ),
                locale,
            ),
        )
        assertEquals(NotificationArg.Text("Cà phê"), named.bodyArgs[3])
    }

    private val recapBase = mapOf(
        "type" to "expenses_weekly_recap",
        "currency" to "USD",
        "weekSpent" to "120",
        "previousWeekSpent" to "90.50",
    )

    @Test
    fun `an incomplete near falls back to the richest body it can fill`() {
        val noDaily = requireNotNull(
            entry.notification(recapBase + mapOf("nearCategory" to "food", "nearPercent" to "85"), locale),
        )
        assertEquals(R.string.expenses_push_recap_body, noDaily.bodyRes)
        assertEquals(listOf(money("120"), money("90.50")), noDaily.bodyArgs)

        val badPercent = requireNotNull(
            entry.notification(
                recapBase + mapOf("dailyLeft" to "25.50", "nearCategory" to "food", "nearPercent" to "high"),
                locale,
            ),
        )
        assertEquals(R.string.expenses_push_recap_body_daily, badPercent.bodyRes)
        assertEquals(listOf(money("120"), money("90.50"), money("25.50")), badPercent.bodyArgs)
    }

    @Test
    fun `a recap daily amount that is not a decimal is treated as absent`() {
        val n = requireNotNull(entry.notification(recapBase + ("dailyLeft" to "soon"), locale))

        assertEquals(R.string.expenses_push_recap_body, n.bodyRes)
        assertEquals(listOf(money("120"), money("90.50")), n.bodyArgs)
    }

    @Test
    fun `money is written as the device locale writes it`() {
        val n = requireNotNull(
            entry.notification(warning("expenses_budget_pace", "projectedOver" to "300"), locale),
        )

        assertEquals(
            listOf(
                NotificationArg.Text("$300.00"),
                NotificationArg.Text("$25.50"),
                NotificationArg.Text("$2,000.00"),
            ),
            n.bodyArgs,
        )
    }

    @Test
    fun `a push is worded in its own currency`() {
        val data = warning("expenses_budget_full", "currency" to "VND", "spent" to "1500000", "limit" to "2000000")

        val n = requireNotNull(entry.notification(data, locale))

        assertEquals(
            listOf(NotificationArg.Text("₫1,500,000"), NotificationArg.Text("₫2,000,000")),
            n.bodyArgs,
        )
    }

    @Test
    fun `a budget push opens Expenses on the current month`() {
        assertTrue(requireNotNull(entry.notification(warning("expenses_budget_full"), locale)).params.isEmpty())
        val recap = mapOf(
            "type" to "expenses_weekly_recap",
            "currency" to "USD",
            "weekSpent" to "1",
            "previousWeekSpent" to "2",
        )
        assertTrue(requireNotNull(entry.notification(recap, locale)).params.isEmpty())
    }

    @Test
    fun `anything else is not Expenses' push`() {
        assertNull(entry.notification(warning("reminder"), locale))
        assertNull(entry.notification(emptyMap(), locale))
        assertNull(entry.notification(warning("expenses_budget_full") - "spent", locale))
        assertNull(entry.notification(warning("expenses_budget_full", "limit" to ""), locale))
        assertNull(entry.notification(warning("expenses_budget_80", "spent" to "lots"), locale))
        assertNull(entry.notification(warning("expenses_budget_pace"), locale))
        assertNull(entry.notification(warning("expenses_budget_full") - "currency", locale))
        assertNull(
            entry.notification(
                mapOf("type" to "expenses_weekly_recap", "currency" to "USD", "weekSpent" to "1"),
                locale,
            ),
        )
    }

    @Test
    fun `view=assets, an account id or a net-worth card opens the Assets view`() {
        assertEquals(AssetsTarget(account = null, currency = null), assetsTargetOf(mapOf("view" to "assets")))
        assertEquals(AssetsTarget(account = "a1", currency = null), assetsTargetOf(mapOf("account" to "a1")))
        val card = mapOf(
            "currency" to "VND",
            "net" to "8000000",
            "assetsTotal" to "10000000",
            "debtsTotal" to "2000000",
            "change" to "",
            "accountName" to "VCB",
            "accountBalance" to "10000000",
            "event" to "balance_set",
        )
        assertEquals(AssetsTarget(account = null, currency = "VND"), assetsTargetOf(card))
        assertEquals(AssetsTarget(account = null, currency = "VND"), assetsTargetOf(card + ("event" to "net_worth")))
        assertEquals(
            AssetsTarget(account = null, currency = "VND"),
            assetsTargetOf(card + ("event" to "account_updated")),
        )
        assertNull(assetsTargetOf(emptyMap()))
        assertNull(assetsTargetOf(mapOf("expenseId" to "e1", "currency" to "USD", "event" to "logged")))
        assertNull(assetsTargetOf(mapOf("openBudget" to "VND", "currency" to "VND", "event" to "budget_set")))
    }

    private val today = LocalDate.of(2026, 10, 5)

    private fun loanDue(direction: String = "lent", due: String = "2026-10-05") = mapOf(
        "type" to "expenses_loan_due",
        "loanId" to "l1",
        "person" to "Nam",
        "direction" to direction,
        "remaining" to "500000",
        "currency" to "VND",
        "due" to due,
    )

    @Test
    fun `a loan due today is worded by its direction and opens the loan`() {
        val lent = requireNotNull(loanDueNotification(loanDue(), locale, today))
        assertEquals(R.string.expenses_push_loan_due_title, lent.titleRes)
        assertEquals(R.string.expenses_push_loan_due_lent, lent.bodyRes)
        assertEquals(listOf(NotificationArg.Text("Nam"), NotificationArg.Text("₫500,000")), lent.bodyArgs)
        assertEquals(mapOf("view" to "assets", "loan" to "l1", "currency" to "VND"), lent.params)
        val borrowed = requireNotNull(loanDueNotification(loanDue("borrowed"), locale, today))
        assertEquals(R.string.expenses_push_loan_due_borrowed, borrowed.bodyRes)
        // The entry words it against the device's own today. Days away from it, both ways, so that a run crossing
        // midnight cannot change the answer.
        val soon = requireNotNull(entry.notification(loanDue(due = LocalDate.now().plusDays(30).toString()), locale))
        assertEquals(R.string.expenses_push_loan_due_title, soon.titleRes)
        val late = requireNotNull(entry.notification(loanDue(due = LocalDate.now().minusDays(30).toString()), locale))
        assertEquals(R.string.expenses_push_loan_overdue_title, late.titleRes)
    }

    @Test
    fun `an overdue loan counts its days on the device and picks one or many`() {
        val one = requireNotNull(loanDueNotification(loanDue(due = "2026-10-04"), locale, today))
        assertEquals(R.string.expenses_push_loan_overdue_title, one.titleRes)
        assertEquals(R.string.expenses_push_loan_overdue_lent_one, one.bodyRes)
        assertEquals(NotificationArg.Text("1"), one.bodyArgs.last())
        val three = requireNotNull(loanDueNotification(loanDue("borrowed", due = "2026-10-02"), locale, today))
        assertEquals(R.string.expenses_push_loan_overdue_borrowed_other, three.bodyRes)
        assertEquals(
            listOf(NotificationArg.Text("Nam"), NotificationArg.Text("₫500,000"), NotificationArg.Text("3")),
            three.bodyArgs,
        )
    }

    @Test
    fun `a loan push missing what it needs is dropped`() {
        for (key in loanDue().keys - "type") assertNull(key, loanDueNotification(loanDue() - key, locale, today))
        assertNull(loanDueNotification(loanDue("gave"), locale, today))
        assertNull(loanDueNotification(loanDue(due = "soon"), locale, today))
        assertNull(loanDueNotification(loanDue() + ("remaining" to "lots"), locale, today))
    }

    @Test
    fun `a loan link, a loan push or a loan card opens the Assets view on that loan`() {
        val onLoan = AssetsTarget(account = null, currency = "VND", loan = "l1")
        assertEquals(onLoan, assetsTargetOf(mapOf("view" to "assets", "loan" to "l1", "currency" to "VND")))
        assertEquals(onLoan, assetsTargetOf(requireNotNull(loanDueNotification(loanDue(), locale, today)).params))
        val card = mapOf(
            "loanId" to "l1",
            "person" to "Nam",
            "direction" to "lent",
            "amount" to "500000",
            "remaining" to "500000",
            "currency" to "VND",
            "due" to "",
            "event" to "loan_added",
        )
        assertEquals(onLoan, assetsTargetOf(card))
        assertEquals(onLoan, assetsTargetOf(card + ("event" to "repaid")))
        assertEquals(onLoan, assetsTargetOf(card + ("event" to "loan_updated")))
        assertNull(assetsTargetOf(card - "event"))
    }

    @Test
    fun `view=funds, a goal link or a goal card opens the Funds view on that goal`() {
        assertEquals(FundsTarget(goal = null), fundsTargetOf(mapOf("view" to "funds")))
        assertEquals(FundsTarget(goal = "g1"), fundsTargetOf(mapOf("view" to "funds", "goal" to "g1")))
        assertEquals(FundsTarget(goal = "g1"), fundsTargetOf(mapOf("goal" to "g1")))
        val card = mapOf(
            "goalId" to "g1",
            "name" to "Tết",
            "emoji" to "🧧",
            "progress" to "3000000",
            "target" to "10000000",
            "currency" to "VND",
            "due" to "2027-02-06",
            "event" to "goal_created",
        )
        assertEquals(FundsTarget(goal = "g1"), fundsTargetOf(card))
        assertEquals(FundsTarget(goal = "g1"), fundsTargetOf(card + ("event" to "goal_added")))
        assertEquals(FundsTarget(goal = "g1"), fundsTargetOf(card + ("event" to "goal_updated")))
        assertNull(fundsTargetOf(card - "event"))
        // A goal card is no Assets card, and an Assets link is no Funds one.
        assertNull(assetsTargetOf(card))
        assertNull(fundsTargetOf(mapOf("view" to "assets", "loan" to "l1")))
        assertNull(fundsTargetOf(emptyMap()))
    }

    @Test
    fun `an income card opens Spending on its month with its sheet`() {
        val card = mapOf(
            "incomeId" to "i1",
            "title" to "Lương",
            "amount" to "20000000",
            "currency" to "VND",
            "day" to "2026-09-30",
            "left" to "17000000",
            "event" to "income_logged",
        )
        val sep30 = LocalDate.of(2026, 9, 30)
        assertEquals(IncomeTarget(income = "i1", month = YearMonth.of(2026, 9), day = sep30), incomeTargetOf(card))
        assertEquals(
            IncomeTarget("i1", YearMonth.of(2026, 9), sep30),
            incomeTargetOf(card + ("event" to "income_updated")),
        )
        assertNull(incomeTargetOf(card - "event"))
        // Under a month starting on the 15th, a 10/11 income lives in October (pay-period spec §2.6). The day goes along
        // as the anchor that corrects the month once the start day has changed since (final review I1).
        val nov10 = LocalDate.of(2026, 11, 10)
        val shifted = card + ("day" to "2026-11-10") + ("periodFrom" to "2026-10-15") + ("periodTo" to "2026-11-14")
        assertEquals(IncomeTarget("i1", YearMonth.of(2026, 10), nov10), incomeTargetOf(shifted))
        assertEquals(
            IncomeTarget("i1", YearMonth.of(2026, 11), nov10),
            incomeTargetOf(shifted - "periodFrom" - "periodTo"),
        )
        assertNull(incomeTargetOf(card - "day"))
        assertNull(incomeTargetOf(card + ("event" to "logged")))
        // It opens neither Assets nor Funds.
        assertNull(assetsTargetOf(card))
        assertNull(fundsTargetOf(card))
    }

    @Test
    fun `the fund tools are labelled by their new names and by their old goal names`() {
        assertEquals(entry.toolLabel("expenses.goal_add"), entry.toolLabel("expenses.fund_add"))
        assertEquals(entry.toolLabel("expenses.goals"), entry.toolLabel("expenses.funds"))
        assertTrue(entry.toolLabel("expenses.fund_add") != null && entry.toolLabel("expenses.goal_add") != null)
    }
}
