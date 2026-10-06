package com.superin.platform.sdk.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import com.superin.platform.sdk.R
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class ScaffoldAccessoryTest {
    @get:Rule val rule = createComposeRule()

    @Test fun `the accessory button clicks and is a 48dp target`() {
        var clicks = 0
        rule.setContent {
            SuperinTheme { AccessoryButton(R.drawable.superin_ic_add_circle, "Add expense", onClick = { clicks++ }) }
        }
        rule.onNodeWithText("Add expense").assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, clicks)
    }

    @Test fun `the accessory field takes text and shows its placeholder`() {
        rule.setContent {
            SuperinTheme {
                var v by remember { mutableStateOf(TextFieldValue("")) }
                AccessoryField(v, { v = it }, placeholder = "Add a task…", fieldModifier = Modifier.testTag("field"))
            }
        }
        rule.onNodeWithText("Add a task…").assertExists()
        rule.onNodeWithTag("field").performTextInput("Buy milk")
        rule.onNodeWithText("Buy milk").assertExists()
    }

    @Test fun `the last list item scrolls clear of the accessory`() {
        rule.setContent {
            SuperinTheme {
                SuperinScaffold(accessory = {
                    AccessoryButton(R.drawable.superin_ic_add_circle, "Add", onClick = {
                    }, modifier = Modifier.testTag("acc"))
                }) { padding ->
                    LazyColumn(Modifier.testTag("list"), contentPadding = padding) {
                        items(40) { Text("Row $it", Modifier.testTag("row$it").padding(8.dp)) }
                    }
                }
            }
        }
        rule.onNodeWithTag("list").performScrollToIndex(39)
        val last = rule.onNodeWithTag("row39").getBoundsInRoot()
        val accessory = rule.onNodeWithTag("acc").getBoundsInRoot()
        assertTrue("last row ${last.bottom} overlaps accessory ${accessory.top}", last.bottom <= accessory.top)
    }

    @Test fun `with chrome insets the accessory sits above the tab bar and the list clears it`() {
        rule.setContent {
            SuperinTheme {
                CompositionLocalProvider(LocalChromeInsets provides WindowInsets(0.dp, 0.dp, 0.dp, 80.dp)) {
                    SuperinScaffold(accessory = {
                        AccessoryButton(R.drawable.superin_ic_add_circle, "Add", onClick = {
                        }, modifier = Modifier.testTag("acc"))
                    }) { padding ->
                        LazyColumn(Modifier.testTag("list"), contentPadding = padding) {
                            items(40) { Text("Row $it", Modifier.testTag("row$it").padding(8.dp)) }
                        }
                    }
                }
            }
        }
        rule.onNodeWithTag("list").performScrollToIndex(39)
        val root = rule.onRoot().getBoundsInRoot()
        val last = rule.onNodeWithTag("row39").getBoundsInRoot()
        val accessory = rule.onNodeWithTag("acc").getBoundsInRoot()
        assertTrue("accessory ${accessory.bottom} not above the 80dp chrome", accessory.bottom <= root.bottom - 80.dp)
        assertTrue("last row ${last.bottom} overlaps accessory ${accessory.top}", last.bottom <= accessory.top)
    }

    @Test fun `a scaffold snackbar shows`() {
        rule.setContent {
            SuperinTheme {
                val host = remember { SnackbarHostState() }
                LaunchedEffect(Unit) { host.showSnackbar("Saved") }
                SuperinScaffold(snackbarHostState = host) { Box(Modifier.fillMaxSize()) }
            }
        }
        rule.onNodeWithText("Saved").assertExists()
    }

    @Test
    fun `a blank field shows its empty trailing, and words swap in the trailing`() {
        var value by mutableStateOf(TextFieldValue(""))
        rule.setContent {
            SuperinTheme {
                AccessoryField(
                    value,
                    { value = it },
                    placeholder = "Message",
                    fieldModifier = Modifier.testTag("field"),
                    trailing = { FloatingCircleButton(R.drawable.superin_ic_send, "Send", onClick = {}) },
                    emptyTrailing = { FloatingCircleButton(R.drawable.superin_ic_mic, "Dictate", onClick = {}) },
                )
            }
        }
        rule.onNodeWithContentDescription("Dictate").assertExists()
        rule.onNodeWithContentDescription("Send").assertDoesNotExist()

        rule.onNodeWithTag("field").performTextInput("milk")
        rule.onNodeWithContentDescription("Send").assertExists()
        rule.onNodeWithContentDescription("Dictate").assertDoesNotExist()

        // Blank, not only empty: spaces alone are nothing to send.
        value = TextFieldValue("  ")
        rule.onNodeWithContentDescription("Dictate").assertExists()
        rule.onNodeWithContentDescription("Send").assertDoesNotExist()
    }

    private fun centreY(node: SemanticsNodeInteraction) = node.getBoundsInRoot().let { (it.top + it.bottom) / 2 }

    @Composable
    private fun FieldWithCircles(text: String) {
        AccessoryField(
            TextFieldValue(text),
            onValueChange = {},
            placeholder = "Message",
            fieldModifier = Modifier.testTag("field"),
            leading = { FloatingCircleButton(R.drawable.superin_ic_add, "Add", onClick = {}) },
            trailing = { FloatingCircleButton(R.drawable.superin_ic_send, "Send", onClick = {}) },
        )
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE) // real text layout: legacy mode measures bodyLarge 36 dp tall, not 22
    @Test
    fun `a one-line field is 48dp and shares one midline with its circle and its trailing button`() {
        // Carry 3: M3's TextField is at least 56 dp, so a bottom-aligned 48 dp circle sat 4 dp low.
        rule.setContent { SuperinTheme { FieldWithCircles("") } }
        val field = rule.onNodeWithTag("field").assertHeightIsEqualTo(48.dp)
        val mid = centreY(field).value
        assertEquals(mid, centreY(rule.onNodeWithContentDescription("Add")).value, 0.5f)
        assertEquals(mid, centreY(rule.onNodeWithContentDescription("Send")).value, 0.5f)
    }

    @Test fun `the field is named by its placeholder for TalkBack`() {
        // On a BasicTextField the placeholder is a sibling Text, not the field's label.
        rule.setContent { SuperinTheme { FieldWithCircles("") } }
        rule.onNodeWithTag("field").assert(hasContentDescription("Message"))
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE) // real text layout, so three lines really are taller than one
    @Test
    fun `a grown field keeps its circle and its trailing button on the last line`() {
        rule.setContent { SuperinTheme { FieldWithCircles("one\ntwo\nthree") } }
        val field = rule.onNodeWithTag("field").getBoundsInRoot()
        assertTrue("field is ${field.height}", field.height > 48.dp)
        assertEquals(field.bottom.value, rule.onNodeWithContentDescription("Add").getBoundsInRoot().bottom.value, 0.5f)
        assertEquals(field.bottom.value, rule.onNodeWithContentDescription("Send").getBoundsInRoot().bottom.value, 0.5f)
    }
}
