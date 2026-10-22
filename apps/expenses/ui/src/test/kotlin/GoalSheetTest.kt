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
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.superin.apps.expenses.generated.AccountOut
import com.superin.apps.expenses.generated.GoalIn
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
private val VCB = AccountOut("a1", "VCB", null, ASSET, "bank", "USD", "1200", "2026-10-01")

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class, qualifiers = "en-rUS-h1000dp")
class GoalSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private fun string(@StringRes id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    /** The sheet over its own draft, as ExpensesScreen keeps it. */
    @Composable
    private fun SheetUnderTest(
        start: GoalDraft,
        accounts: List<AccountOut> = emptyList(),
        onChange: (GoalDraft) -> Unit = {},
        onSave: (GoalDraft) -> Unit = {},
        onDelete: (() -> Unit)? = null,
        spent: String? = null,
    ) {
        var draft by remember { mutableStateOf(start) }
        SuperinTheme {
            GoalSheet(
                editing = onDelete != null,
                draft = draft,
                onDraft = {
                    draft = it
                    onChange(it)
                },
                dirty = false,
                accounts = accounts,
                currencies = listOf("USD"),
                today = TODAY,
                error = null,
                onSave = onSave,
                onDelete = onDelete,
                deleteName = draft.name,
                onDismiss = {},
                spent = spent,
            )
        }
    }

    private fun save() = compose.onNodeWithText(string(R.string.expenses_save)).performScrollTo()

    @Test
    fun `the sheet says what the fund paid for under either source, and nothing while it paid for none`() {
        var spent by mutableStateOf<String?>("12.50")
        val start = GoalDraft.new("USD").copy(name = "Laptop", target = "1000")
        compose.setContent { SheetUnderTest(start, accounts = listOf(VCB), spent = spent) }
        val line = "Spent from this fund $12.50"

        compose.onNodeWithText(line).performScrollTo().assertIsDisplayed()
        // A linked fund still says it (ruling 4).
        compose.onNodeWithText(string(R.string.expenses_goal_source_account)).performClick()
        compose.onNodeWithText(line).performScrollTo().assertIsDisplayed()
        spent = null
        compose.onNodeWithText(line).assertDoesNotExist()
    }

    @Test
    fun `a new fund needs a name and a target, and the Tết chip fills the name, the emoji and the next Tết`() {
        var latest: GoalDraft? = null
        var saved = 0
        compose.setContent { SheetUnderTest(GoalDraft.new("USD"), onChange = { latest = it }, onSave = { saved++ }) }
        save().assertIsNotEnabled()

        compose.onNodeWithText("$TET_GLYPH Tết").performClick()
        compose.onNodeWithText("Feb 6, 2027").assertIsDisplayed()
        // The name is filled: the chip has done its work and leaves.
        compose.onNodeWithText("$TET_GLYPH Tết").assertDoesNotExist()
        compose.onNodeWithText(string(R.string.expenses_goal_field_target)).performTextInput("2000")
        save().assertIsEnabled().performClick()

        assertEquals(1, saved)
        assertEquals(GoalIn("Tết", TET_GLYPH, "USD", "2000", "2027-02-06", null, emptyList()), latest?.toInput())
    }

    @Test
    fun `Add and Take out add signed rows, and taking out more than was put in turns Save off with the reason`() {
        var latest: GoalDraft? = null
        val start = GoalDraft.new("USD").copy(name = "Laptop", target = "1000")
        compose.setContent { SheetUnderTest(start, onChange = { latest = it }) }

        compose.onNodeWithText("＋ " + string(R.string.expenses_goal_put_in)).performScrollTo().performClick()
        compose.onNodeWithText(string(R.string.expenses_field_amount)).performTextInput("100")
        compose.onNodeWithText("− " + string(R.string.expenses_goal_take_out)).performScrollTo().performClick()
        compose.onAllNodesWithText(string(R.string.expenses_field_amount))[1].performTextInput("150")

        assertEquals(listOf("100", "-150"), latest?.contributions?.map { it.signed()?.toPlainString() })
        save().assertIsNotEnabled()
        compose.onNodeWithText(string(R.string.expenses_goal_overdrawn_reason)).assertIsDisplayed()

        compose.onAllNodesWithText("150")[0].performTextReplacement("100")
        save().assertIsEnabled()
        compose.onNodeWithText(string(R.string.expenses_goal_overdrawn_reason)).assertDoesNotExist()
    }

    @Test
    fun `From an account shows the account row and hides the entries, and Manual brings them back`() {
        var latest: GoalDraft? = null
        val start = GoalDraft.new("USD").copy(name = "Nhà", target = "5000")
        compose.setContent { SheetUnderTest(start, accounts = listOf(VCB), onChange = { latest = it }) }

        compose.onNodeWithText(string(R.string.expenses_goal_source_account)).performClick()

        assertEquals("a1", latest?.accountId)
        compose.onNodeWithText("VCB").assertIsDisplayed()
        // The contributions are Manual's: hidden while the link is on.
        compose.onNodeWithText("＋ " + string(R.string.expenses_goal_put_in)).assertDoesNotExist()

        compose.onNodeWithText(string(R.string.expenses_goal_source_manual)).performClick()
        compose.onNodeWithText("＋ " + string(R.string.expenses_goal_put_in)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `with no asset account in the fund's currency the account row says so`() {
        compose.setContent {
            SheetUnderTest(GoalDraft.new("EUR").copy(name = "Nhà", target = "5000"), accounts = listOf(VCB))
        }

        compose.onNodeWithText(string(R.string.expenses_goal_source_account)).performClick()

        compose.onNodeWithText(string(R.string.expenses_goal_no_accounts)).assertIsDisplayed()
        save().assertIsNotEnabled()
    }

    @Test
    fun `removing the first of two entries leaves the second, amount and all`() {
        var latest: GoalDraft? = null
        val start = GoalDraft.new("USD").copy(
            name = "Laptop",
            target = "1000",
            contributions = listOf(
                ContributionDraft("100", false, TODAY, null),
                ContributionDraft("200", false, TODAY, null),
            ),
        )
        compose.setContent { SheetUnderTest(start, onChange = { latest = it }) }

        compose.onAllNodesWithContentDescription(string(R.string.expenses_goal_contribution_remove))
            .onFirst()
            .performScrollTo()
            .performClick()
        compose.waitForIdle()

        assertEquals(listOf(ContributionDraft("200", false, TODAY, null)), latest?.contributions)
        compose.onNodeWithText("100").assertDoesNotExist()
        compose.onNodeWithText("200").assertIsDisplayed()
    }

    @Test
    fun `a Save tapped while a removed entry is still leaving sends the fund without it`() {
        var saved: GoalDraft? = null
        val start = GoalDraft.new("USD").copy(
            name = "Laptop",
            target = "1000",
            contributions = listOf(
                ContributionDraft("100", false, TODAY, null),
                ContributionDraft("200", false, TODAY, null),
            ),
        )
        compose.setContent { SheetUnderTest(start, onSave = { saved = it }) }
        compose.mainClock.autoAdvance = false

        compose.onAllNodesWithContentDescription(string(R.string.expenses_goal_contribution_remove))
            .onFirst()
            .performScrollTo()
            .performClick()
        // The exit has begun and not finished: the row is still drawn.
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("100").assertExists()
        save().performClick()

        assertEquals(listOf("200"), saved?.toInput()?.contributions?.map { it.amount })
    }

    @Test
    fun `the due date is optional, and once set it can be taken off`() {
        var latest: GoalDraft? = null
        val start = GoalDraft.new("USD").copy(name = "Laptop", target = "1000", due = LocalDate.of(2026, 12, 31))
        compose.setContent { SheetUnderTest(start, onChange = { latest = it }) }
        compose.onNodeWithText("Dec 31, 2026").assertIsDisplayed()

        compose.onNodeWithContentDescription(string(R.string.expenses_goal_due_remove)).performClick()

        assertNull(latest?.due)
        compose.onNodeWithText(string(R.string.expenses_loan_due_none)).assertIsDisplayed()
    }

    @Test
    fun `an edit has no currency field nor Tết chip, and deleting asks first, naming the fund`() {
        var deleted = 0
        val start = GoalDraft.new("USD").copy(name = "Laptop", target = "1000")
        compose.setContent { SheetUnderTest(start, onDelete = { deleted++ }) }
        compose.onNodeWithText(string(R.string.expenses_field_currency)).assertDoesNotExist()
        compose.onNodeWithText("$TET_GLYPH Tết").assertDoesNotExist()

        compose.onNodeWithText(string(R.string.expenses_goal_delete)).performScrollTo().performClick()
        assertEquals(0, deleted)
        compose.onNodeWithText("Delete “Laptop”?").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_delete)).performClick()

        assertEquals(1, deleted)
    }
}
