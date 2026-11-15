package com.superin.apps.expenses

import com.superin.apps.expenses.generated.AccountEdit
import com.superin.apps.expenses.generated.AccountIn
import com.superin.apps.expenses.generated.AccountOut
import com.superin.apps.expenses.generated.BalanceIn
import com.superin.apps.expenses.generated.MonthNet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

private val TODAY = LocalDate.of(2026, 10, 5)
private val VCB = AccountOut("a1", "VCB", null, "asset", "bank", "VND", "12000000.00", "2026-10-01")

// Robolectric for android.text.format.DateFormat, which the change line's day goes through.
/** The Assets view's pure logic: what the sheet sends, what a row shows, how the hero draws. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class AssetsLogicTest {
    private fun assertNear(expected: List<Float>, actual: List<Float>) {
        assertEquals(expected.size, actual.size)
        expected.zip(actual).forEach { (e, a) -> assertEquals(e, a, 1e-6f) }
    }

    @Test
    fun `a balance is a number of at least 0 with up to two decimals`() {
        assertEquals("12.5", parseBalance(" 12,5 "))
        assertEquals("0", parseBalance("0"))
        assertEquals("12.50", parseBalance("12.50"))
        assertEquals("7", parseBalance("007"))
        assertEquals("1234567890123.45", parseBalance("1234567890123.45"))
        assertNull(parseBalance("12345678901234"))
        assertNull(parseBalance("-1"))
        assertNull(parseBalance("1.234"))
        assertNull(parseBalance(""))
        assertNull(parseBalance("12tr"))
    }

    @Test
    fun `a new account starts as a bank asset as of today`() {
        assertEquals(AccountDraft("asset", "bank", "", "", "VND", "", TODAY), AccountDraft.new("asset", "VND", TODAY))
        assertEquals("credit_card", AccountDraft.new("debt", "VND", TODAY).type)
    }

    @Test
    fun `switching the kind resets a type the new kind does not have, and keeps other`() {
        val bank = AccountDraft.new("asset", "VND", TODAY)
        assertEquals("credit_card", bank.withKind("debt").type)
        assertEquals("bank", bank.withKind("debt").withKind("asset").type)
        val other = bank.copy(type = "other").withKind("debt")
        assertEquals("debt" to "other", other.kind to other.type)
    }

    @Test
    fun `a draft needs a name, a balance and a type of its kind`() {
        val ok = AccountDraft("asset", "bank", "", "VCB", "VND", "12000000", TODAY)
        assertTrue(ok.isValid)
        assertFalse(ok.copy(name = "  ").isValid)
        assertFalse(ok.copy(name = "x".repeat(41)).isValid)
        assertFalse(ok.copy(balance = "").isValid)
        assertFalse(ok.copy(balance = "-5").isValid)
        assertFalse(ok.copy(type = "loan").isValid)
        assertTrue(ok.copy(kind = "debt", type = "loan").isValid)
    }

    @Test
    fun `an account opens on its own fields and today's date, with the balance without trailing zeros`() {
        assertEquals(AccountDraft("asset", "bank", "", "VCB", "VND", "12000000", TODAY), AccountDraft.of(VCB, TODAY))
        val cash = AccountDraft.of(VCB.copy(emoji = "💰", balance = "0.50"), TODAY)
        assertEquals("💰" to "0.5", cash.emoji to cash.balance)
    }

    @Test
    fun `only changed details or a changed balance or date count as changes`() {
        val seed = AccountDraft.of(VCB, TODAY)
        assertFalse(seed.detailsChanged(seed))
        assertFalse(seed.balanceChanged(seed))
        assertFalse(seed.copy(name = "VCB ").detailsChanged(seed))
        assertTrue(seed.copy(name = "VCB Gold").detailsChanged(seed))
        assertTrue(seed.copy(emoji = "💳").detailsChanged(seed))
        assertTrue(seed.withKind("debt").detailsChanged(seed))
        assertFalse(seed.copy(balance = "12000000.00").balanceChanged(seed))
        assertTrue(seed.copy(balance = "13000000").balanceChanged(seed))
        assertTrue(seed.copy(asOf = TODAY.minusDays(1)).balanceChanged(seed))
        assertFalse(seed.copy(balance = "13000000").detailsChanged(seed))
    }

    @Test
    fun `the body sends the trimmed name, a missing emoji as null, and a plain balance`() {
        val draft = AccountDraft("debt", "credit_card", "", " Visa ", "USD", "1,5", TODAY)
        assertEquals(AccountIn("Visa", null, "debt", "credit_card", "USD", "1.5", "2026-10-05"), draft.toInput())
        assertEquals(AccountEdit("Visa", null, "debt", "credit_card"), draft.toEdit())
        assertEquals(BalanceIn("1.5", "2026-10-05"), draft.toBalance())
        assertEquals("💳", draft.copy(emoji = "💳").toEdit().emoji)
    }

    @Test
    fun `saved details become the seed's, so only the balance still differs`() {
        val seed = AccountDraft.of(VCB, TODAY)
        val typed = seed.copy(name = "VCB Gold", emoji = "💳", balance = "13000000").withKind("debt")
        val after = seed.withDetailsOf(typed)
        assertFalse(typed.detailsChanged(after))
        assertTrue(typed.balanceChanged(after))
        assertEquals(seed.balance to seed.asOf, after.balance to after.asOf)
    }

    @Test
    fun `each type has its own glyph, and an emoji wins over it`() {
        assertEquals(listOf("💵", "🏦", "📱", "🐷", "📈", "🏠", "💼"), ASSET_TYPES.map { accountGlyph("asset", it) })
        assertEquals(listOf("💳", "🧾", "📄"), DEBT_TYPES.map { accountGlyph("debt", it) })
        assertEquals("🚗", accountGlyph("asset", "other", "🚗"))
        assertEquals("💼", accountGlyph("asset", "crypto"))
    }

    @Test
    fun `the sparkline spreads the months evenly and scales between the lowest and highest net`() {
        val points = sparkline(listOf("-100", "0", "100", "300")).map { requireNotNull(it) }
        assertNear(listOf(0f, 1f / 3, 2f / 3, 1f), points.map { it.x })
        assertNear(listOf(0f, 0.25f, 0.5f, 1f), points.map { it.y })
    }

    @Test
    fun `a flat sparkline sits in the middle, and months before the first point have none`() {
        val points = sparkline(listOf(null, null, "5", "5"))
        assertNull(points[0])
        assertNull(points[1])
        assertNear(listOf(2f / 3, 1f), listOf(points[2]!!.x, points[3]!!.x))
        assertNear(listOf(0.5f, 0.5f), listOf(points[2]!!.y, points[3]!!.y))
        assertEquals(listOf<SparkPoint?>(null, null), sparkline(listOf(null, null)))
    }

    @Test
    fun `the counted figure moves from the old net to the new one in the currency's own digits`() {
        assertEquals(
            listOf("1000000", "1250000", "1500000", "2000000"),
            listOf(0f, 0.25f, 0.5f, 1f).map { countedAmount("1000000", "2000000", it, "VND") },
        )
        assertEquals("10.02", countedAmount("10.00", "10.05", 0.5f, "USD"))
        assertEquals("12000000.50", countedAmount("0", "12000000.50", 1f, "VND"))
    }

    @Test
    fun `a rise is signed with a plus, a fall keeps its minus`() {
        assertEquals("+₫1,200,000", signedMoney("1200000", "VND", Locale.US))
        assertEquals("-$30.00", signedMoney("-30", "USD", Locale.US))
        assertEquals("$0.00", signedMoney("0", "USD", Locale.US))
    }

    @Test
    fun `a month mid-sentence keeps the Vietnamese tháng lowercase`() {
        val september = YearMonth.of(2026, 9)
        assertEquals("September", monthInSentence(september, Locale.US))
        assertEquals("tháng 9", monthInSentence(september, Locale.forLanguageTag("vi-VN")))
    }

    @Test
    fun `the view lists asset accounts, then debt accounts, in the server's order`() {
        val visa = VCB.copy(id = "a2", name = "Visa", kind = "debt", type = "credit_card")
        val cash = VCB.copy(id = "a3", name = "Cash", type = "cash")
        val all = listOf(VCB, visa, cash)
        assertEquals(listOf("VCB", "Cash"), assetAccounts(all).map { it.name })
        assertEquals(listOf("Visa"), debtAccounts(all).map { it.name })
    }

    @Test
    fun `a new account's currency is the Assets chip, else the Spending one, else the locale's`() {
        assertEquals("EUR", newAccountCurrency("EUR", "USD", Locale.US))
        assertEquals("USD", newAccountCurrency(null, "USD", Locale.forLanguageTag("vi-VN")))
        assertEquals("VND", newAccountCurrency(null, null, Locale.forLanguageTag("vi-VN")))
        assertEquals("USD", newAccountCurrency(null, null, Locale.US))
    }

    @Test
    fun `the change line names the previous point's day when the month starts after the 1st`() {
        val previous = MonthNet("2026-10", "100", "2026-11-14")
        val today = LocalDate.of(2026, 11, 20)

        assertEquals("Nov 14", changeSinceDay(15, previous, today, Locale.US))
        assertEquals("14 thg 11", changeSinceDay(15, previous, today, Locale.forLanguageTag("vi-VN")))
        // Another year's day carries its year.
        assertEquals("Nov 14, 2026", changeSinceDay(15, previous, LocalDate.of(2027, 1, 3), Locale.US))
    }

    @Test
    fun `the change line keeps the month wording on day 1, an older server or a point without a day`() {
        val previous = MonthNet("2026-10", "100", "2026-10-31")

        assertNull(changeSinceDay(1, previous, TODAY, Locale.US))
        assertNull(changeSinceDay(null, previous, TODAY, Locale.US))
        assertNull(changeSinceDay(15, previous.copy(day = null), TODAY, Locale.US))
        assertNull(changeSinceDay(15, previous.copy(day = "soon"), TODAY, Locale.US))
        assertNull(changeSinceDay(15, null, TODAY, Locale.US))
    }
}
