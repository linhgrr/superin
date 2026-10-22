package com.superin.apps.expenses

import com.superin.apps.expenses.generated.LoanIn
import com.superin.apps.expenses.generated.LoanOut
import com.superin.apps.expenses.generated.RepayIn
import com.superin.apps.expenses.generated.Repayment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.Locale

private val TODAY = LocalDate.of(2026, 10, 5)

/** 500 lent to Nam on 28 September, 200 repaid on 1 October. */
private fun loan(due: String?, remaining: String = "300", settled: Boolean = false) = LoanOut(
    "l1",
    "Nam",
    LENT,
    "500",
    "VND",
    "2026-09-28",
    due,
    null,
    listOf(Repayment("200", "2026-10-01")),
    remaining,
    settled,
)

class LoanLogicTest {
    @Test
    fun `a typed loan amount is above zero, two decimals at most, and written plain`() {
        assertEquals("500000", parseLoanAmount(" 500000 "))
        assertEquals("12.5", parseLoanAmount("12,5"))
        assertEquals("12", parseLoanAmount("12."))
        assertEquals("1234567890.12", parseLoanAmount("1234567890.12"))
        for (bad in listOf("", "0", "0.00", "-5", "1.234", "12345678901", "5k", "1e3")) {
            assertNull(bad, parseLoanAmount(bad))
        }
    }

    @Test
    fun `the due pill counts down from a week, says today, then counts the days overdue`() {
        assertNull(dueState(loan("2026-10-13"), TODAY))
        assertEquals(DueState.DaysLeft(7), dueState(loan("2026-10-12"), TODAY))
        assertEquals(DueState.DaysLeft(1), dueState(loan("2026-10-06"), TODAY))
        assertEquals(DueState.Today, dueState(loan("2026-10-05"), TODAY))
        assertEquals(DueState.Overdue(3), dueState(loan("2026-10-02"), TODAY))
        assertNull(dueState(loan(null), TODAY))
        assertNull(dueState(loan("2026-10-02", remaining = "0", settled = true), TODAY))
    }

    @Test
    fun `a draft is valid with a person and an amount, and never repays more than it lends or before it`() {
        val draft = LoanDraft.new("VND", TODAY)
        assertFalse(draft.isValid)
        val named = draft.copy(person = "Nam", amount = "500000")
        assertTrue(named.isValid)
        assertFalse(named.copy(person = " ").isValid)
        assertFalse(named.copy(person = "x".repeat(61)).isValid)
        assertFalse(named.copy(note = "x".repeat(201)).isValid)
        assertFalse(named.copy(amount = "0").isValid)
        val paid = named.copy(repayments = listOf(RepaymentDraft("500000", TODAY)))
        assertTrue(paid.isValid)
        assertFalse(paid.copy(repayments = listOf(RepaymentDraft("500001", TODAY))).isValid)
        assertFalse(paid.copy(repayments = listOf(RepaymentDraft("", TODAY))).isValid)
        assertFalse(paid.copy(repayments = listOf(RepaymentDraft("1", TODAY.minusDays(1)))).isValid)
    }

    @Test
    fun `a draft goes out whole, repayments oldest first and an empty note as none`() {
        val draft = LoanDraft(
            BORROWED,
            " Lan ",
            "2000000.50",
            "VND",
            LocalDate.of(2026, 9, 1),
            LocalDate.of(2026, 10, 31),
            " ",
            listOf(RepaymentDraft("500", LocalDate.of(2026, 10, 2)), RepaymentDraft("1,5", LocalDate.of(2026, 9, 15))),
        )
        assertEquals(
            LoanIn(
                "Lan",
                BORROWED,
                "2000000.50",
                "VND",
                "2026-09-01",
                "2026-10-31",
                null,
                listOf(Repayment("1.5", "2026-09-15"), Repayment("500", "2026-10-02")),
            ),
            draft.toInput(),
        )
    }

    @Test
    fun `a loan opens in the sheet as it stands, and puts back the same`() {
        val l = loan("2026-10-08").copy(amount = "500.00", note = "rent")
        assertEquals(
            LoanDraft(
                LENT,
                "Nam",
                "500",
                "VND",
                LocalDate.of(2026, 9, 28),
                LocalDate.of(2026, 10, 8),
                "rent",
                listOf(RepaymentDraft("200", LocalDate.of(2026, 10, 1))),
            ),
            LoanDraft.of(l),
        )
        assertEquals(
            LoanIn(
                "Nam",
                LENT,
                "500.00",
                "VND",
                "2026-09-28",
                "2026-10-08",
                "rent",
                listOf(Repayment("200", "2026-10-01")),
            ),
            l.toInput(),
        )
    }

    @Test
    fun `Add repayment fills in what remains, dated today, and nothing once it is all repaid`() {
        val draft = LoanDraft.new("VND", TODAY).copy(
            person = "Nam",
            amount = "500000",
            repayments = listOf(RepaymentDraft("200000", TODAY)),
        )
        val added = draft.withRepaymentAdded(TODAY)
        assertEquals(RepaymentDraft("300000", TODAY), added.repayments.last())
        assertEquals(RepaymentDraft("", TODAY), added.withRepaymentAdded(TODAY).repayments.last())
        assertEquals(listOf(RepaymentDraft("300000", TODAY)), added.withoutRepayment(0).repayments)
        assertEquals(RepaymentDraft("1", TODAY), added.withRepayment(1, RepaymentDraft("1", TODAY)).repayments[1])
    }

    @Test
    fun `Repaid sends all that remains as of today, and a row says what was repaid of what`() {
        val l = loan("2026-10-08")
        assertEquals(RepayIn("300", "2026-10-05"), repayAll(l, TODAY))
        assertEquals("200", repaidOf(l))
        assertTrue(partlyRepaid(l))
        assertFalse(partlyRepaid(l.copy(repayments = emptyList(), remaining = "500")))
        assertFalse(partlyRepaid(l.copy(remaining = "0", settled = true)))
    }

    @Test
    fun `open loans keep the server's order and settled ones come apart`() {
        val a = loan("2026-10-02").copy(id = "a")
        val b = loan(null).copy(id = "b")
        val done = loan(null, remaining = "0", settled = true).copy(id = "c")
        assertEquals(listOf("a", "b"), openLoans(listOf(a, b, done)).map { it.id })
        assertEquals(listOf("c"), settledLoans(listOf(a, b, done)).map { it.id })
    }

    @Test
    fun `a typed name suggests at most four people who hold it, ignoring case and accents`() {
        val people = listOf("Nam", "Hoàng Nam", "Lan", "Nâm", "Nam Anh", "Bé Nam")
        assertEquals(listOf("Nam", "Hoàng Nam", "Nâm", "Nam Anh"), personSuggestions(people, "nam"))
        // The name exactly as typed is no suggestion.
        assertEquals(listOf("Hoàng Nam", "Nâm", "Nam Anh", "Bé Nam"), personSuggestions(people, "Nam"))
        assertEquals(emptyList<String>(), personSuggestions(people, " "))
        assertEquals(listOf("Lan"), personSuggestions(people, "LAN "))
        assertEquals("duc an", foldName("  Đức   Ân "))
    }

    @Test
    fun `a row's tile is the person's first letter`() {
        assertEquals("N", initialOf("nam", Locale.US))
        assertEquals("Đ", initialOf(" đức", Locale.forLanguageTag("vi")))
    }

    @Test
    fun `days overdue are counted from the due date to today`() {
        assertEquals(0L, overdueDays(TODAY, TODAY))
        assertEquals(3L, overdueDays(LocalDate.of(2026, 10, 2), TODAY))
        assertEquals(-1L, overdueDays(LocalDate.of(2026, 10, 6), TODAY))
    }
}
