package com.superin.apps.expenses

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.superin.apps.expenses.generated.CategoryIn
import com.superin.apps.expenses.generated.CategoryOut
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class, qualifiers = "en-rUS")
class CategoriesSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private fun string(id: Int, vararg args: Any) = RuntimeEnvironment.getApplication().getString(id, *args)

    private val cats = listOf(
        CategoryOut("food", null, null, true),
        CategoryOut("c1a2b3c4", "Coffee", "☕", false),
        CategoryOut("other", null, null, true),
    )

    private fun show(
        categories: List<CategoryOut> = cats,
        canAdd: Boolean = true,
        onUpdate: (String, CategoryIn, () -> Unit) -> Unit = { _, _, _ -> },
        onDelete: (CategoryOut) -> Unit = {},
        budgetActive: Boolean = false,
    ) = compose.setContent {
        SuperinTheme {
            CategoriesSheet(
                categories,
                canAdd,
                null,
                { _, _ -> },
                onUpdate,
                onDelete,
                {},
                onPageChange = {},
                budgetActive = budgetActive,
            )
        }
    }

    @Test
    fun `the list shows every category, marks custom ones, and Other says it cannot be deleted`() {
        show()
        val texts = listOf(
            "Food",
            "Coffee",
            "Other",
            string(R.string.expenses_category_custom),
            string(R.string.expenses_category_locked_hint),
        )
        for (text in texts) compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `Add is absent while new categories are not allowed`() {
        show(canAdd = false)
        compose.onNodeWithText("＋ " + string(R.string.expenses_category_add)).assertDoesNotExist()
    }

    @Test
    fun `a default's Restore default name saves a null name and keeps the emoji`() {
        var sent: Pair<String, CategoryIn>? = null
        show(
            categories = listOf(CategoryOut("food", "Eating out", "🍜", true)) + cats.drop(1),
            onUpdate = { k, i, _ -> sent = k to i },
        )
        compose.onNodeWithText("Eating out", useUnmergedTree = true).performClick()
        compose.onNodeWithText(string(R.string.expenses_category_restore_name)).performClick()
        // The blank field still says what the name falls back to, focused or not.
        compose.onNodeWithText(string(R.string.expenses_category_default_name, "Food"), useUnmergedTree = true)
            .assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_save)).performClick()
        assertEquals("food" to CategoryIn(name = null, emoji = "🍜"), sent)
    }

    @Test
    fun `a custom category's Save is disabled with an empty name`() {
        show()
        compose.onNodeWithText("Coffee", useUnmergedTree = true).performClick()
        compose.onNode(hasSetTextAction() and hasText("Coffee")).performTextReplacement("")
        compose.onNodeWithText(string(R.string.expenses_save)).assertIsNotEnabled()
    }

    @Test
    fun `Delete asks first, names Other, and only the dialog's Delete calls onDelete`() {
        var deleted: CategoryOut? = null
        show(onDelete = { deleted = it })
        compose.onNodeWithText("Coffee", useUnmergedTree = true).performClick()
        compose.onNodeWithText(string(R.string.expenses_category_delete)).performScrollTo().performClick()
        assertNull(deleted)
        compose.onNodeWithText(string(R.string.expenses_category_delete_body, "Other")).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_delete)).performClick()
        assertEquals("c1a2b3c4", deleted?.key)
    }

    @Test
    fun `with a budget on, Delete also says the category's limit moves to Other`() {
        show(budgetActive = true)
        compose.onNodeWithText("Coffee", useUnmergedTree = true).performClick()
        compose.onNodeWithText(string(R.string.expenses_category_delete)).performScrollTo().performClick()
        compose.onNodeWithText(string(R.string.expenses_category_delete_body_budget, "Other")).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_category_delete_body, "Other")).assertDoesNotExist()
    }

    @Test
    fun `Other's edit page has no Delete`() {
        show()
        compose.onNodeWithText("Other", useUnmergedTree = true).performClick()
        compose.onNodeWithText(string(R.string.expenses_category_delete)).assertDoesNotExist()
    }

    @Test
    fun `Add opens a blank page whose Save creates the category`() {
        var created: CategoryIn? = null
        compose.setContent {
            SuperinTheme {
                CategoriesSheet(cats, true, null, { input, _ ->
                    created = input
                }, { _, _, _ -> }, {}, {}, onPageChange = {}, budgetActive = false)
            }
        }
        compose.onNodeWithText("＋ " + string(R.string.expenses_category_add)).performClick()
        compose.onNodeWithText(string(R.string.expenses_category_new)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_save)).assertIsNotEnabled()
        compose.onNode(hasSetTextAction() and hasText(string(R.string.expenses_category_field_name)))
            .performTextInput(" Pets ")
        compose.onNodeWithText(string(R.string.expenses_save)).performClick()
        assertEquals(CategoryIn(name = "Pets", emoji = null), created)
    }

    @Test
    fun `typing a second emoji replaces the first`() {
        var sent: CategoryIn? = null
        show(onUpdate = { _, input, _ -> sent = input })
        compose.onNodeWithText("Coffee", useUnmergedTree = true).performClick()
        compose.onNode(hasSetTextAction() and hasText("☕")).performTextReplacement("☕🍜")
        compose.onNodeWithText(string(R.string.expenses_save)).performClick()
        assertEquals(CategoryIn(name = "Coffee", emoji = "🍜"), sent)
    }

    @Test
    fun `a category deleted elsewhere while its page is open sends the sheet back to the list`() {
        var categories by mutableStateOf(cats)
        compose.setContent {
            SuperinTheme {
                CategoriesSheet(
                    categories,
                    true,
                    null,
                    { _, _ -> },
                    { _, _, _ -> },
                    {},
                    {},
                    onPageChange = {},
                    budgetActive = false,
                )
            }
        }
        compose.onNodeWithText("Coffee", useUnmergedTree = true).performClick()
        compose.onNodeWithText(string(R.string.expenses_category_edit)).assertIsDisplayed()

        categories = cats.filterNot { it.key == "c1a2b3c4" }
        compose.onNodeWithText(string(R.string.expenses_categories_title)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_category_edit)).assertDoesNotExist()
    }

    @Test
    fun `firstGrapheme keeps one emoji whole`() {
        assertEquals("👍🏽", firstGrapheme("👍🏽x"))
        assertEquals("🇻🇳", firstGrapheme("🇻🇳🍜"))
        assertEquals("", firstGrapheme(""))
    }
}
