package com.superin.apps.expenses

import com.superin.apps.expenses.generated.AccountOut
import com.superin.apps.expenses.generated.Contribution
import com.superin.apps.expenses.generated.GoalIn
import com.superin.apps.expenses.generated.GoalOut
import com.superin.apps.expenses.generated.GoalPace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

private val TODAY = LocalDate.of(2026, 10, 22)

/** Tết as the server answers it: 3,500,000 put in and 170,000 taken out of 10,000,000, due 6 February. */
private fun tet(
    reached: Boolean = false,
    ratio: String = "0.3330",
    pace: GoalPace? = GoalPace("1334000", 5),
    overdue: Int? = null,
    due: String? = "2027-02-06",
    accountId: String? = null,
) = GoalOut(
    id = "g1",
    name = "Tết",
    emoji = "🧧",
    currency = "VND",
    target = "10000000.00",
    due = due,
    accountId = accountId,
    accountName = accountId?.let { "VCB" },
    contributions = listOf(
        Contribution("3500000", "2026-10-01", "lương"),
        Contribution("-170000", "2026-10-15", null),
    ),
    progress = "3330000",
    ratio = ratio,
    reached = reached,
    pace = pace,
    overdueMonths = overdue,
    spent = "0",
)

private val VCB = AccountOut("a1", "VCB", null, ASSET, "bank", "VND", "12000000", "2026-10-01")
private val CHASE = AccountOut("a2", "Chase", null, ASSET, "bank", "USD", "300", "2026-10-01")
private val MOMO = AccountOut("a3", "MoMo", null, ASSET, "ewallet", "VND", "500000", "2026-10-01")

class GoalLogicTest {
    @Test
    fun `the next Tết is the first one after today, and there is none after the table's last`() {
        assertEquals(LocalDate.of(2027, 2, 6), nextTet(TODAY))
        // On Tết itself the chip offers next year's (deviation 16).
        assertEquals(LocalDate.of(2028, 1, 26), nextTet(LocalDate.of(2027, 2, 6)))
        // Vietnam's, not China's (deviation 1).
        assertEquals(LocalDate.of(2030, 2, 2), nextTet(LocalDate.of(2030, 1, 1)))
        assertNull(nextTet(LocalDate.of(2036, 1, 28)))
        assertEquals(10, TET_DAYS.size)
        assertEquals(TET_DAYS.sorted(), TET_DAYS)
    }

    @Test
    fun `the Tết chip fills the name, the red envelope and the next Tết`() {
        val tet = GoalDraft.new("VND").withTet("Tết", TODAY)
        assertEquals(listOf("Tết", TET_GLYPH), listOf(tet?.name, tet?.emoji))
        assertEquals(LocalDate.of(2027, 2, 6), tet?.due)
        assertNull(GoalDraft.new("VND").withTet("Tết", LocalDate.of(2036, 2, 1)))
    }

    @Test
    fun `a draft is valid with a name and a target, and never takes out more than it puts in`() {
        val draft = GoalDraft.new("VND")
        assertFalse(draft.isValid)
        val named = draft.copy(name = "Laptop", target = "20000000")
        assertTrue(named.isValid)
        assertFalse(named.copy(name = " ").isValid)
        assertFalse(named.copy(name = "x".repeat(41)).isValid)
        assertFalse(named.copy(target = "0").isValid)
        assertFalse(named.copy(currency = "vnd").isValid)
        val saved = named.copy(
            contributions = listOf(
                ContributionDraft("500000", false, TODAY, null),
                ContributionDraft("500000", true, TODAY, null),
            ),
        )
        assertTrue(saved.isValid)
        assertFalse(saved.overdrawn)
        val over = saved.withContribution(1, ContributionDraft("500001", true, TODAY, null))
        assertTrue(over.overdrawn)
        assertFalse(over.isValid)
        // A row still being typed is no amount yet: not valid, and not overdrawn either.
        val typing = saved.withContribution(1, ContributionDraft("", true, TODAY, null))
        assertFalse(typing.isValid)
        assertFalse(typing.overdrawn)
        // From an account needs an account.
        assertFalse(named.copy(linked = true).isValid)
        assertTrue(named.copy(linked = true, accountId = "a1").isValid)
    }

    @Test
    fun `a draft goes out whole, contributions oldest first and signed, an empty emoji as none`() {
        val draft = GoalDraft(
            " Tết ",
            " ",
            "VND",
            "10000000.50",
            LocalDate.of(2027, 2, 6),
            false,
            "a1",
            listOf(
                ContributionDraft("200", true, LocalDate.of(2026, 10, 15), null),
                ContributionDraft("250,5", false, LocalDate.of(2026, 10, 1), "lương"),
            ),
        )
        assertEquals(
            GoalIn(
                "Tết",
                null,
                "VND",
                "10000000.50",
                "2027-02-06",
                null,
                listOf(Contribution("250.5", "2026-10-01", "lương"), Contribution("-200", "2026-10-15", null)),
            ),
            draft.toInput(),
        )
        // From an account sends the account and keeps the contributions (spec §1.1).
        val linked = draft.copy(linked = true).toInput()
        assertEquals("a1", linked.accountId)
        assertEquals(2, linked.contributions.size)
    }

    @Test
    fun `a linked draft ignores a half-typed contribution row and drops it from the save`() {
        val named = GoalDraft.new("VND").copy(name = "Laptop", target = "20000000")
        val half = named.copy(contributions = listOf(ContributionDraft("", false, TODAY, null)))
        // On Manual the empty row blocks Save; From an account keeps it but ignores it.
        assertFalse(half.isValid)
        val linked = half.copy(linked = true, accountId = "a1")
        assertTrue(linked.isValid)
        assertEquals(0, linked.toInput().contributions.size)
        // A row that parses is still sent, kept for an unlink later; the half-typed one is dropped.
        val kept = linked.copy(contributions = linked.contributions + ContributionDraft("200", true, TODAY, null))
        assertEquals(listOf(Contribution("-200", TODAY.toString(), null)), kept.toInput().contributions)
        // An overdraw among the parseable rows still blocks, as the server's check does.
        assertTrue(kept.overdrawn)
        assertFalse(kept.isValid)
    }

    @Test
    fun `a goal opens in the sheet as it stands, and an unresolved link opens as Manual`() {
        assertEquals(
            GoalDraft(
                "Tết",
                "🧧",
                "VND",
                "10000000",
                LocalDate.of(2027, 2, 6),
                false,
                null,
                listOf(
                    ContributionDraft("3500000", false, LocalDate.of(2026, 10, 1), "lương"),
                    ContributionDraft("170000", true, LocalDate.of(2026, 10, 15), null),
                ),
            ),
            GoalDraft.of(tet()),
        )
        val linked = GoalDraft.of(tet(accountId = "a1"))
        assertTrue(linked.linked)
        assertEquals("a1", linked.accountId)
        // The server answers a link that no longer resolves as none (deviation 15): Manual, and Save clears it.
        assertNull(GoalDraft.of(tet()).toInput().accountId)
        // An unchanged goal goes back as it came, its note kept (deviation 10).
        assertEquals(tet().contributions, GoalDraft.of(tet()).toInput().contributions)
    }

    @Test
    fun `Add and Take out add an empty row of their sign, dated today, and a row can be removed`() {
        val draft = GoalDraft.new("VND")
            .withContributionAdded(out = false, TODAY)
            .withContributionAdded(out = true, TODAY)
        assertEquals(
            listOf(ContributionDraft("", false, TODAY, null), ContributionDraft("", true, TODAY, null)),
            draft.contributions,
        )
        assertEquals(listOf(ContributionDraft("", true, TODAY, null)), draft.withoutContribution(0).contributions)
        assertEquals("5", draft.withContribution(1, draft.contributions[1].copy(amount = "5")).contributions[1].amount)
    }

    @Test
    fun `From an account picks the first asset account in the goal's currency, and Manual keeps the pick unsent`() {
        val accounts = listOf(CHASE, VCB, MOMO)
        assertEquals(listOf(VCB, MOMO), linkableAccounts(accounts, "VND"))
        val linked = GoalDraft.new("VND").copy(name = "Nhà", target = "1").withLinked(true, accounts)
        assertEquals("a1", linked.accountId)
        val manual = linked.withLinked(false, accounts)
        assertEquals("a1", manual.accountId)
        assertNull(manual.toInput().accountId)
        // Back on From an account, the pick stands.
        val picked = linked.copy(accountId = "a3")
        assertEquals("a3", picked.withLinked(false, accounts).withLinked(true, accounts).accountId)
        // With no account in the currency there is nothing to pick.
        assertNull(GoalDraft.new("EUR").withLinked(true, accounts).accountId)
    }

    @Test
    fun `a currency change drops a link in the old currency`() {
        val accounts = listOf(VCB, CHASE)
        val linked = GoalDraft.new("VND").withLinked(true, accounts)
        assertEquals("a2", linked.withCurrency("USD", accounts).accountId)
        assertNull(GoalDraft.new("VND").withCurrency("USD", accounts).accountId)
        assertEquals(linked, linked.withCurrency("VND", accounts))
    }

    @Test
    fun `a row says the pace, the months overdue, the percent, or reached`() {
        assertEquals(GoalLine.Pace("1334000", LocalDate.of(2027, 2, 6)), goalLine(tet()))
        assertEquals(GoalLine.Overdue(2), goalLine(tet(pace = null, overdue = 2, due = "2026-08-31")))
        assertEquals(GoalLine.Percent(33), goalLine(tet(pace = null, due = null)))
        assertEquals(GoalLine.Reached, goalLine(tet(reached = true, ratio = "1.0000", pace = null)))
    }

    @Test
    fun `the percent is floored, so a fund never reads 100 before it is reached`() {
        assertEquals(99, percentOf("0.9999"))
        assertEquals(100, percentOf("1.0000"))
        assertEquals(20, percentOf("0.2"))
        assertEquals(0, percentOf("0"))
        assertEquals(0, percentOf("lots"))
    }

    @Test
    fun `the bar fills to the ratio, and a reached goal's bar is full`() {
        assertEquals(0.333f, fillOf(tet()), 0.0001f)
        assertEquals(1f, fillOf(tet(reached = true, ratio = "1.0000", pace = null)), 0f)
        assertEquals(0f, fillOf(tet(ratio = "lots")), 0f)
    }

    @Test
    fun `open goals keep the server's order and reached ones come apart`() {
        val a = tet().copy(id = "a")
        val b = tet(due = null, pace = null).copy(id = "b")
        val done = tet(reached = true, ratio = "1.0000", pace = null).copy(id = "c")
        assertEquals(listOf("a", "b"), openGoals(listOf(a, b, done)).map { it.id })
        assertEquals(listOf("c"), reachedGoals(listOf(a, b, done)).map { it.id })
    }

    @Test
    fun `the pace date shows its year only beyond twelve months`() {
        assertFalse(paceShowsYear(LocalDate.of(2027, 2, 6), TODAY))
        assertFalse(paceShowsYear(LocalDate.of(2027, 10, 22), TODAY))
        assertTrue(paceShowsYear(LocalDate.of(2027, 10, 23), TODAY))
    }

    @Test
    fun `the spent line shows only what a fund has paid for`() {
        assertEquals("1500000", spentShown(tet().copy(spent = "1500000")))
        assertNull(spentShown(tet()))
        assertNull(spentShown(tet().copy(spent = "0.00")))
        assertNull(spentShown(null))
    }
}
