package com.superin.apps.expenses

import com.superin.platform.sdk.NotificationArg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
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
        assertNull(assetsTargetOf(emptyMap()))
        assertNull(assetsTargetOf(mapOf("expenseId" to "e1", "currency" to "USD", "event" to "logged")))
        assertNull(assetsTargetOf(mapOf("openBudget" to "VND", "currency" to "VND", "event" to "budget_set")))
    }
}
