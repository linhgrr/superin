package com.superin.apps.expenses

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.superin.apps.expenses.generated.LoanIn
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate

private val TODAY = LocalDate.of(2026, 10, 5)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class, qualifiers = "en-rUS-h1000dp")
class LoanSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private fun string(@StringRes id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    /** The sheet over its own draft, as ExpensesScreen keeps it. */
    @Composable
    private fun SheetUnderTest(
        start: LoanDraft,
        people: List<String> = emptyList(),
        onChange: (LoanDraft) -> Unit = {},
        onSave: (LoanDraft) -> Unit = {},
        onDelete: (() -> Unit)? = null,
    ) {
        var draft by remember { mutableStateOf(start) }
        SuperinTheme {
            LoanSheet(
                editing = onDelete != null,
                draft = draft,
                onDraft = {
                    draft = it
                    onChange(it)
                },
                dirty = false,
                currencies = listOf("USD"),
                people = people,
                today = TODAY,
                error = null,
                onSave = onSave,
                onDelete = onDelete,
                deleteName = draft.person,
                onDismiss = {},
            )
        }
    }

    @Test
    fun `a new loan needs a person and an amount, and Borrow turns it around`() {
        var latest: LoanDraft? = null
        var saved = 0
        compose.setContent {
            SheetUnderTest(LoanDraft.new("USD", TODAY), onChange = { latest = it }, onSave = { saved++ })
        }
        compose.onNodeWithText(string(R.string.expenses_save)).performScrollTo().assertIsNotEnabled()

        compose.onNodeWithText(string(R.string.expenses_loan_field_person)).performTextInput("Lan")
        compose.onNodeWithText(string(R.string.expenses_field_amount)).performTextInput("200")
        compose.onNodeWithText(string(R.string.expenses_loan_direction_borrow)).performClick()
        compose.onNodeWithText(string(R.string.expenses_save)).performScrollTo().assertIsEnabled().performClick()

        assertEquals(1, saved)
        assertEquals(LoanIn("Lan", BORROWED, "200", "USD", "2026-10-05", null, null, emptyList()), latest?.toInput())
    }

    @Test
    fun `typing a name suggests the people who hold it, and a tap fills it in`() {
        var latest: LoanDraft? = null
        compose.setContent {
            SheetUnderTest(
                LoanDraft.new("USD", TODAY),
                people = listOf("Nam", "Lan", "Hoàng Nam"),
                onChange = { latest = it },
            )
        }

        compose.onNodeWithText(string(R.string.expenses_loan_field_person)).performTextInput("nam")

        compose.onNodeWithText("Nam").assertIsDisplayed()
        compose.onNodeWithText("Lan").assertDoesNotExist()
        compose.onNodeWithText("Hoàng Nam").performClick()
        assertEquals("Hoàng Nam", latest?.person)
    }

    @Test
    fun `Add repayment fills in what remains, and a repayment can be removed`() {
        var latest: LoanDraft? = null
        val start = LoanDraft.new("USD", TODAY).copy(
            person = "Nam",
            amount = "500",
            repayments = listOf(RepaymentDraft("200", TODAY)),
        )
        compose.setContent { SheetUnderTest(start, onChange = { latest = it }) }

        compose.onNodeWithText("＋ " + string(R.string.expenses_loan_repayment_add)).performScrollTo().performClick()
        assertEquals(listOf(RepaymentDraft("200", TODAY), RepaymentDraft("300", TODAY)), latest?.repayments)

        compose.onAllNodesWithContentDescription(string(R.string.expenses_loan_repayment_remove))
            .onFirst()
            .performScrollTo()
            .performClick()
        // The row eases out first; the draft loses it when that is done.
        compose.waitForIdle()
        assertEquals(listOf(RepaymentDraft("300", TODAY)), latest?.repayments)
    }

    @Test
    fun `removing the first of two repayments leaves the second, amount and all`() {
        var latest: LoanDraft? = null
        val start = LoanDraft.new("USD", TODAY).copy(
            person = "Nam",
            amount = "500",
            repayments = listOf(RepaymentDraft("100", TODAY), RepaymentDraft("200", TODAY)),
        )
        compose.setContent { SheetUnderTest(start, onChange = { latest = it }) }

        compose.onAllNodesWithContentDescription(string(R.string.expenses_loan_repayment_remove))
            .onFirst()
            .performScrollTo()
            .performClick()
        compose.waitForIdle()

        assertEquals(listOf(RepaymentDraft("200", TODAY)), latest?.repayments)
        compose.onNodeWithText("100").assertDoesNotExist()
        compose.onNodeWithText("200").assertIsDisplayed()
    }

    @Test
    fun `a Save tapped while a removed repayment is still leaving sends the loan without it`() {
        var saved: LoanDraft? = null
        val start = LoanDraft.new("USD", TODAY).copy(
            person = "Nam",
            amount = "500",
            repayments = listOf(RepaymentDraft("100", TODAY), RepaymentDraft("200", TODAY)),
        )
        compose.setContent { SheetUnderTest(start, onSave = { saved = it }) }
        compose.mainClock.autoAdvance = false

        compose.onAllNodesWithContentDescription(string(R.string.expenses_loan_repayment_remove))
            .onFirst()
            .performScrollTo()
            .performClick()
        // The exit has begun and not finished: the row is still drawn.
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("100").assertExists()
        compose.onNodeWithText(string(R.string.expenses_save)).performScrollTo().performClick()

        assertEquals(listOf(RepaymentDraft("200", TODAY)), saved?.repayments)
        assertEquals(listOf("200"), saved?.toInput()?.repayments?.map { it.amount })
    }

    @Test
    fun `removing a second repayment while the first is still leaving keeps both leaving`() {
        var saved: LoanDraft? = null
        val start = LoanDraft.new("USD", TODAY).copy(
            person = "Nam",
            amount = "500",
            repayments = listOf(RepaymentDraft("100", TODAY), RepaymentDraft("200", TODAY)),
        )
        compose.setContent { SheetUnderTest(start, onSave = { saved = it }) }
        compose.mainClock.autoAdvance = false
        val remove = string(R.string.expenses_loan_repayment_remove)

        compose.onAllNodesWithContentDescription(remove).onFirst().performScrollTo().performClick()
        compose.mainClock.advanceTimeByFrame()
        compose.onAllNodesWithContentDescription(remove)[1].performScrollTo().performClick()
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText(string(R.string.expenses_save)).performScrollTo().performClick()

        assertEquals(emptyList<RepaymentDraft>(), saved?.repayments)
    }

    @Test
    fun `the due date is optional, and once set it can be taken off`() {
        var latest: LoanDraft? = null
        val start = LoanDraft.new("USD", TODAY).copy(person = "Nam", amount = "500", due = LocalDate.of(2026, 10, 31))
        compose.setContent { SheetUnderTest(start, onChange = { latest = it }) }
        compose.onNodeWithText("Oct 31, 2026").assertIsDisplayed()

        compose.onNodeWithContentDescription(string(R.string.expenses_loan_due_remove)).performClick()

        assertNull(latest?.due)
        compose.onNodeWithText(string(R.string.expenses_loan_due_none)).assertIsDisplayed()
        compose.onNodeWithContentDescription(string(R.string.expenses_loan_due_remove)).assertDoesNotExist()
    }

    @Test
    fun `deleting asks first, naming the person`() {
        var deleted = 0
        val start = LoanDraft.new("USD", TODAY).copy(person = "Nam", amount = "500")
        compose.setContent { SheetUnderTest(start, onDelete = { deleted++ }) }

        compose.onNodeWithText(string(R.string.expenses_loan_delete)).performScrollTo().performClick()
        assertEquals(0, deleted)
        compose.onNodeWithText("Delete the loan with “Nam”?").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_delete)).performClick()

        assertEquals(1, deleted)
    }
}
