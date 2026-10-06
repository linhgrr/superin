package com.superin.apps.shopping

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import com.superin.apps.shopping.generated.ShoppingItemOut
import com.superin.apps.shopping.generated.ShoppingItemPatch
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.LocalChromeInsets
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

private fun item(
    id: String,
    name: String,
    aisle: ShoppingItemOut.Aisle,
    checked: Boolean = false,
    quantity: String? = null,
) = ShoppingItemOut(
    id = id,
    name = name,
    quantity = quantity,
    aisle = aisle,
    checked = checked,
    createdAt = "2026-10-05T09:00:00Z",
)

private val APPLES = item("i1", "Apples", ShoppingItemOut.Aisle.produce)
private val MILK = item("i2", "Milk", ShoppingItemOut.Aisle.dairy_eggs, quantity = "2 l")
private val SOAP = item("i3", "Soap", ShoppingItemOut.Aisle.household)
private val BREAD = item("i4", "Bread", ShoppingItemOut.Aisle.bakery, checked = true)
private val LIST = listOf(SOAP, APPLES, MILK, BREAD)

/**
 * The real screen from a state literal, recording what it calls back with. No ViewModel and no
 * transport: [ShoppingScreen] takes every action as plain data.
 */
@RunWith(RobolectricTestRunner::class)
// Plain Application: resources only. en-rUS pins the uppercase headers; the height lays the
// whole list out without scrolling.
@Config(application = android.app.Application::class, qualifiers = "en-rUS-h1000dp")
class ShoppingScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private var updated: ShoppingItemPatch? = null
    private var restored: ShoppingItemOut? = null
    private var shown: ScreenState<ShoppingContent> by mutableStateOf(ScreenState.Loading)

    private val resources get() = RuntimeEnvironment.getApplication().resources

    private fun string(id: Int, vararg args: Any) = resources.getString(id, *args)

    private fun plural(id: Int, count: Int) = resources.getQuantityString(id, count, count)

    private fun header(id: Int, vararg args: Any) = string(id, *args)

    private fun checkbox(name: String) = compose.onNode(hasContentDescription(name) and isToggleable())

    private fun setScreen(
        items: List<ShoppingItemOut> = LIST,
        // Whether an add or a save calls back as landed; false leaves it as a failed one would.
        succeed: Boolean = true,
        // What DELETE answered, from the row the screen asked to delete.
        deleted: (ShoppingItemOut) -> ShoppingItemOut = { it },
        // The shell's chrome under the screen: zero, or a navigation bar plus the floating tab bar.
        chrome: WindowInsets = WindowInsets(0, 0, 0, 0),
    ) {
        shown = ScreenState.Data(ShoppingContent(items))
        compose.setContent {
            CompositionLocalProvider(LocalChromeInsets provides chrome) {
                SuperinTheme {
                    ShoppingScreen(
                        state = shown,
                        onRefresh = {},
                        onAdd = { text, done ->
                            calls += "add $text"
                            if (succeed) done()
                        },
                        onToggle = { id, on -> calls += "toggle $id $on" },
                        onUpdate = { id, patch, done ->
                            calls += "update $id"
                            updated = patch
                            if (succeed) done()
                        },
                        onDelete = { row, done ->
                            calls += "delete ${row.id}"
                            done(deleted(row))
                        },
                        onRestore = { restored = it },
                        onClearChecked = { calls += "clear" },
                        onErrorShown = {},
                    )
                }
            }
        }
    }

    @Test
    fun `items sit under their aisles in shelf order, empty aisles hidden, bought ones under Bought`() {
        setScreen()

        val produce = compose.onNodeWithText(header(R.string.shopping_aisle_produce)).assertIsDisplayed()
        val dairy = compose.onNodeWithText(header(R.string.shopping_aisle_dairy_eggs)).assertIsDisplayed()
        val household = compose.onNodeWithText(header(R.string.shopping_aisle_household)).assertIsDisplayed()
        compose.onNodeWithText(header(R.string.shopping_aisle_bakery)).assertDoesNotExist()
        compose.onNodeWithText(header(R.string.shopping_bought, 1)).assertIsDisplayed()
        compose.onNodeWithText("2 l").assertIsDisplayed()
        val tops = listOf(produce, dairy, household).map { it.getUnclippedBoundsInRoot().top }
        assertEquals(tops.sorted(), tops)
    }

    @Test
    fun `a row's checkbox ticks that item, and a bought row's unticks it`() {
        setScreen()

        checkbox("Milk").performClick()
        checkbox("Bread").performClick()

        assertEquals(listOf("toggle i2 true", "toggle i4 false"), calls)
    }

    @Test
    fun `the add field sends what was typed and clears once the add lands`() {
        setScreen()
        val send = compose.onNodeWithContentDescription(string(R.string.shopping_add))
        send.assertIsNotEnabled()

        compose.onNode(hasSetTextAction()).performTextInput("eggs, milk")
        send.assertIsEnabled().performClick()

        assertEquals(listOf("add eggs, milk"), calls)
        compose.onNode(hasSetTextAction() and hasText("eggs, milk")).assertDoesNotExist()
        send.assertIsNotEnabled()
    }

    @Test
    fun `an add that fails keeps what was typed`() {
        setScreen(succeed = false)

        compose.onNode(hasSetTextAction()).performTextInput("eggs")
        compose.onNodeWithContentDescription(string(R.string.shopping_add)).performClick()

        compose.onNode(hasSetTextAction() and hasText("eggs")).assertIsDisplayed()
    }

    @Test
    fun `tapping a row opens its editor, and Save sends every field with a cleared quantity as blank`() {
        setScreen()
        compose.onNodeWithText("Milk").performClick()

        compose.onNodeWithText(string(R.string.shopping_editor_title)).assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("Milk")).assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("2 l")).performTextReplacement("")
        compose.onNodeWithText(string(R.string.shopping_aisle_drinks)).performScrollTo().performClick()
        compose.onNodeWithText(string(R.string.shopping_save)).performScrollTo().performClick()

        assertEquals(listOf("update i2"), calls)
        assertEquals(
            ShoppingItemPatch(name = "Milk", quantity = "", aisle = ShoppingItemPatch.Aisle.drinks),
            updated,
        )
        compose.onNodeWithText(string(R.string.shopping_editor_title)).assertDoesNotExist()
    }

    @Test
    fun `a save that fails keeps the editor open and shows the error inside it, not twice`() {
        setScreen(succeed = false)
        compose.onNodeWithText("Milk").performClick()
        compose.onNodeWithText(string(R.string.shopping_save)).performScrollTo().performClick()

        shown = ScreenState.Data(ShoppingContent(LIST), error = UserMessage(R.string.shopping_not_found))

        compose.onNodeWithText(string(R.string.shopping_editor_title)).assertIsDisplayed()
        // One node: the snackbar does not repeat what the sheet shows.
        compose.onNodeWithText(string(R.string.shopping_not_found)).assertIsDisplayed()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `deleting a row offers Undo, which restores the row DELETE returned`() {
        setScreen(deleted = { it.copy(quantity = "3 l") })

        compose.onNodeWithText("Milk").performCustomAccessibilityActionWithLabel(string(R.string.shopping_delete))

        assertEquals(listOf("delete i2"), calls)
        compose.onNodeWithText(string(R.string.shopping_deleted)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.shopping_undo)).performClick()
        assertEquals(MILK.copy(quantity = "3 l"), restored)
    }

    @Test
    fun `Clear asks first, and only Clear all clears`() {
        setScreen()

        compose.onNodeWithText(string(R.string.shopping_clear)).performClick()
        compose.onNodeWithText(plural(R.plurals.shopping_clear_title, 1)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.shopping_cancel)).performClick()
        assertEquals(emptyList<String>(), calls)

        compose.onNodeWithText(string(R.string.shopping_clear)).performClick()
        compose.onNodeWithText(string(R.string.shopping_clear_confirm)).performClick()
        assertEquals(listOf("clear"), calls)
    }

    @Test
    fun `an empty list shows the empty state, and the add field stays`() {
        setScreen(items = emptyList())

        compose.onNodeWithText(string(R.string.shopping_empty_title)).assertIsDisplayed()
        compose.onNode(hasSetTextAction()).assertIsDisplayed()
    }

    /** The shell's bottom chrome in these tests: a navigation bar plus the floating tab bar. */
    private val shellChrome = WindowInsets(bottom = 100.dp)

    /** Enough rows in one aisle to scroll past the 1000 dp window. */
    private val longList = List(30) { item("n$it", "Item $it", ShoppingItemOut.Aisle.produce) }

    @Test
    fun `the large title is the list's first item`() {
        setScreen()

        compose.onNode(hasScrollToIndexAction()).onChildren().onFirst()
            .assert(hasText(string(R.string.shopping_title)) and isHeading())
    }

    @Test
    fun `the last row scrolls clear of the tab bar and the accessory`() {
        setScreen(items = longList, chrome = shellChrome)
        compose.onNode(hasScrollToIndexAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        compose.waitForIdle()

        val field = compose.onNode(hasSetTextAction()).getUnclippedBoundsInRoot()
        val last = compose.onNodeWithText("Item 29").getUnclippedBoundsInRoot()
        assertTrue("last row ends at ${last.bottom}, accessory starts at ${field.top}", last.bottom <= field.top)
    }

    @Test
    fun `the accessory sits on the shell's chrome once, with no imePadding under it`() {
        // Spec §2: the accessory's bottom is ime.union(chrome) -- with no keyboard, the chrome alone.
        setScreen(chrome = shellChrome)

        val root = compose.onRoot().getUnclippedBoundsInRoot()
        val field = compose.onNode(hasSetTextAction()).getUnclippedBoundsInRoot()
        assertEquals((root.bottom - 100.dp - Spacing.sm).value, field.bottom.value, 1f)
    }

    @Test
    fun `an aisle header is a heading spoken as written, not spelled out in capitals`() {
        setScreen()

        compose.onNode(hasText(string(R.string.shopping_aisle_produce)) and isHeading()).assertExists()
        compose.onNodeWithText(string(R.string.shopping_aisle_produce).uppercase(Locale.US)).assertDoesNotExist()
    }

    @Test
    fun `Clear says what it clears`() {
        setScreen()

        compose.onNodeWithContentDescription(string(R.string.shopping_cd_clear)).assert(hasClickAction())
    }

    @Test
    fun `the add field cannot add before the list has loaded`() {
        setScreen()
        compose.runOnUiThread { shown = ScreenState.Loading }
        compose.waitForIdle()

        compose.onNode(hasSetTextAction()).performTextInput("Milk")
        compose.onNodeWithContentDescription(string(R.string.shopping_add)).assertIsNotEnabled()
    }
}
