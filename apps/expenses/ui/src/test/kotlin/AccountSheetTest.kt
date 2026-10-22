package com.superin.apps.expenses

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextRange
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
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
class AccountSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private fun string(@StringRes id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    /** The sheet over its own draft, as ExpensesScreen keeps it. */
    @Composable
    private fun SheetUnderTest(
        start: AccountDraft,
        editing: Boolean = false,
        focusBalance: Boolean = false,
        onChange: (AccountDraft) -> Unit = {},
    ) {
        var draft by remember { mutableStateOf(start) }
        SuperinTheme {
            AccountSheet(
                editing = editing,
                draft = draft,
                onDraft = {
                    draft = it
                    onChange(it)
                },
                dirty = false,
                currencies = listOf("USD"),
                today = TODAY,
                focusBalance = focusBalance,
                error = null,
                onSave = {},
                onDelete = null,
                deleteName = "",
                onDismiss = {},
            )
        }
    }

    @Test
    fun `switching to Debt swaps the type chips and keeps Other`() {
        compose.setContent { SheetUnderTest(AccountDraft.new(ASSET, "USD", TODAY).copy(type = "other")) }
        compose.onNodeWithText(string(R.string.expenses_account_type_cash)).assertIsDisplayed()

        compose.onNodeWithText(string(R.string.expenses_account_kind_debt)).performClick()

        compose.onNodeWithText(string(R.string.expenses_account_type_credit_card)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_account_type_cash)).assertDoesNotExist()
        compose.onNode(hasText(string(R.string.expenses_account_type_other)) and isSelected()).assertIsDisplayed()
    }

    @Test
    fun `the currency field shows only while creating`() {
        var editing by mutableStateOf(false)
        compose.setContent { SheetUnderTest(AccountDraft.new(ASSET, "USD", TODAY), editing = editing) }
        compose.onNodeWithText(string(R.string.expenses_field_currency)).assertIsDisplayed()

        editing = true

        compose.onNodeWithText(string(R.string.expenses_account_edit)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_field_currency)).assertDoesNotExist()
    }

    @Test
    fun `an emoji left empty shows the type's glyph in its place`() {
        compose.setContent { SheetUnderTest(AccountDraft.new(ASSET, "USD", TODAY)) }
        // The Bank chip's glyph, and the empty field's placeholder.
        compose.onAllNodesWithText("🏦", useUnmergedTree = true).assertCountEquals(2)

        compose.onNodeWithContentDescription(string(R.string.expenses_category_field_emoji)).performTextInput("🚗")

        compose.onAllNodesWithText("🏦", useUnmergedTree = true).assertCountEquals(1)
    }

    @Test
    fun `a row opens on its balance selected, so typing replaces it`() {
        var latest: AccountDraft? = null
        compose.setContent {
            SheetUnderTest(
                AccountDraft(ASSET, "bank", "", "VCB", "VND", "12000000", TODAY),
                editing = true,
                focusBalance = true,
                onChange = { latest = it },
            )
        }
        val balance = compose.onNode(hasSetTextAction() and hasText(string(R.string.expenses_account_field_balance)))
        balance.assertIsFocused()
        balance.assert(SemanticsMatcher.expectValue(SemanticsProperties.TextSelectionRange, TextRange(0, 8)))

        balance.performTextInput("5000000")

        assertEquals("5000000", latest?.balance)
        balance.assert(hasText("5,000,000"))
    }
}
