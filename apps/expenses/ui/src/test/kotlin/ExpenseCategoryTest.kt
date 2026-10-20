package com.superin.apps.expenses

import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.superin.apps.expenses.generated.CategoryOut
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** lookOf's rules, read straight off the function: what a key reads as, with which glyph. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class, qualifiers = "en-rUS")
class ExpenseCategoryTest {
    @get:Rule
    val compose = createComposeRule()

    private val cats = listOf(
        CategoryOut("food", "Eating out", "🍜", true),
        CategoryOut("bills", null, null, true),
        CategoryOut("c1", "Coffee", "☕", false),
        CategoryOut("c2", "Pets", null, false),
        CategoryOut("other", null, null, true),
    )

    private fun look(key: String, categories: List<CategoryOut> = cats): CategoryLook {
        var look: CategoryLook? = null
        compose.setContent { look = lookOf(key, categories) }
        compose.waitForIdle()
        return look!!
    }

    @Test
    fun `a renamed default shows its own name and emoji`() {
        assertEquals(CategoryLook("Eating out", "🍜", R.drawable.expenses_ic_food), look("food"))
    }

    @Test
    fun `an untouched default reads as its own label and glyph`() {
        assertEquals(CategoryLook("Bills", null, R.drawable.expenses_ic_bills), look("bills"))
    }

    @Test
    fun `a custom category with an emoji shows both`() {
        assertEquals(CategoryLook("Coffee", "☕", R.drawable.expenses_ic_other), look("c1"))
    }

    @Test
    fun `a custom category without an emoji takes Other's glyph`() {
        assertEquals(CategoryLook("Pets", null, R.drawable.expenses_ic_other), look("c2"))
    }

    @Test
    fun `a key missing from the list reads as Other`() {
        assertEquals(CategoryLook("Other", null, R.drawable.expenses_ic_other), look("gone"))
    }

    @Test
    fun `a key missing from the list reads as Other as the user named it`() {
        val renamedOther = cats.dropLast(1) + CategoryOut("other", "Misc", "📦", true)
        assertEquals(CategoryLook("Misc", "📦", R.drawable.expenses_ic_other), look("gone", renamedOther))
    }
}
