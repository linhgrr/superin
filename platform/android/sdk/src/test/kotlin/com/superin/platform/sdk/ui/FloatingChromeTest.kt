package com.superin.platform.sdk.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import com.superin.platform.sdk.R
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.rowMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class FloatingChromeTest {
    @get:Rule val rule = createComposeRule()

    @Test fun `a circle button is a 48dp button that clicks`() {
        var clicks = 0
        rule.setContent {
            SuperinTheme { FloatingCircleButton(R.drawable.superin_ic_search, "Search", onClick = { clicks++ }) }
        }
        rule.onNodeWithContentDescription("Search")
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, clicks)
    }

    @Test fun `the search field shows its placeholder, takes text, and is a 48dp target`() {
        rule.setContent {
            SuperinTheme {
                var q by remember { mutableStateOf("") }
                CapsuleSearchField(q, { q = it }, placeholder = "Search apps", modifier = Modifier.testTag("search"))
            }
        }
        rule.onNodeWithText("Search apps").assertExists()
        rule.onNodeWithTag("search").assertHeightIsAtLeast(48.dp).performTextInput("todo")
        rule.onNodeWithTag("search").assert(hasText("todo"))
        rule.onNodeWithText("Search apps").assertDoesNotExist()
        // Throws unless the IME action is Search and wired (Default/None have no action to perform).
        rule.onNodeWithTag("search").performImeAction()
    }

    @Test fun `tapping the capsule's icon focuses the field, and the field is labelled by its placeholder`() {
        rule.setContent {
            SuperinTheme {
                CapsuleSearchField("", {}, placeholder = "Search apps", modifier = Modifier.testTag("search"))
            }
        }
        // Over the magnifier, left of the text: a hit-test, unlike performTextInput.
        rule.onNodeWithTag("search").performTouchInput { click(centerLeft + Offset(24f, 0f)) }
        rule.onNodeWithTag("search").assertIsFocused()
        rule.onNodeWithContentDescription("Search apps").assertExists()
    }

    @Test fun `a disabled circle button does not click`() {
        var clicks = 0
        rule.setContent {
            SuperinTheme {
                FloatingCircleButton(R.drawable.superin_ic_search, "Search", onClick = { clicks++ }, enabled = false)
            }
        }
        rule.onNodeWithContentDescription("Search").performClick()
        assertEquals(0, clicks)
    }

    @Test fun `the large title is a heading`() {
        rule.setContent { SuperinTheme { LargeTitle("Store") } }
        rule.onNodeWithText("Store").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    }

    @Test fun `segments are tabs in one selectable group, and select`() {
        rule.setContent {
            SuperinTheme {
                var selected by remember { mutableIntStateOf(0) }
                CapsuleSegmentedControl(listOf("All", "Installed"), selected, onSelect = { selected = it })
            }
        }
        rule.onNodeWithText("All").assertIsSelected()
        rule.onNodeWithText("Installed").assertIsNotSelected().assertHeightIsAtLeast(48.dp).performClick()
        rule.onNodeWithText("Installed").assertIsSelected()
        rule.onNodeWithText("All").assertIsNotSelected()
    }

    @Test fun `segments carry the Tab role`() {
        rule.setContent { SuperinTheme { CapsuleSegmentedControl(listOf("All", "Installed"), 0, onSelect = {}) } }
        rule.onNodeWithText("All").assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
    }

    @Test fun `an inset group shows every row`() {
        rule.setContent {
            SuperinTheme {
                InsetGroup {
                    Text("Privacy policy")
                    Text("Terms of use")
                }
            }
        }
        rule.onNodeWithText("Privacy policy").assertExists()
        rule.onNodeWithText("Terms of use").assertExists()
    }

    @Test fun `rowMotion is public, so a plugin list can animate its rows`() {
        // Carry 1: it was internal to :app's chat package.
        rule.setContent {
            SuperinTheme {
                LazyColumn { items(3, key = { it }) { Text("Row $it", rowMotion()) } }
            }
        }
        rule.onNodeWithText("Row 2").assertExists()
    }

    @Test fun `the refresh indicator drops from under the top chrome, not from under the status bar`() {
        rule.setContent {
            SuperinTheme {
                SuperinRefreshBox(isRefreshing = true, onRefresh = {}, topInset = 100.dp) {
                    LazyColumn(Modifier.fillMaxSize()) { items(5) { Text("Row $it") } }
                }
            }
        }
        val indicator = rule.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate))
            .getUnclippedBoundsInRoot()
        assertTrue("indicator starts at ${indicator.top}", indicator.top >= 100.dp)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // real drawing, so the corner's pixels are the shape's
    fun `a row's corner eases when the group around it grows`() {
        // Carry 2: an insert or a move changed the radius in one frame.
        var count by mutableIntStateOf(1)
        rule.setContent {
            SuperinTheme(darkTheme = false) {
                Box(Modifier.size(120.dp, 60.dp).background(Color.Black).testTag("frame")) {
                    Box(Modifier.fillMaxSize().insetGroupItem(0, count))
                }
            }
        }
        // Just inside the card's bottom-left: outside a 24 dp corner, inside a square one.
        fun cornerFilled(): Boolean {
            val pixels = rule.onNodeWithTag("frame").captureToImage().toPixelMap()
            val x = with(rule.density) { (Spacing.screenMargin + 1.dp).roundToPx() }
            return pixels[x, pixels.height - 2] != Color.Black
        }
        assertFalse("a lone row is rounded at the bottom", cornerFilled())

        rule.mainClock.autoAdvance = false
        count = 2
        // As the repo's other frame-stepping tests do: hand the write to the recomposer first. Without
        // this the change sits unapplied through both frames, and a snapping corner passes too.
        rule.waitForIdle()
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeByFrame()
        assertFalse("two frames in, the corner is still mostly round", cornerFilled())

        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertTrue("the first of two rows is square at the bottom", cornerFilled())
    }

    @Test fun `an inset field in error keeps an error line, so the error is not colour alone`() {
        // Carry 3 (WCAG 1.4.1): only the label turned red before.
        var colors: TextFieldColors? = null
        var error = Color.Unspecified
        rule.setContent {
            SuperinTheme {
                colors = insetFieldColors()
                error = MaterialTheme.colorScheme.error
            }
        }
        rule.runOnIdle {
            assertEquals(error, colors!!.errorIndicatorColor)
            assertEquals(Color.Transparent, colors!!.unfocusedIndicatorColor)
        }
    }

    @Test fun `a segmented form choice reads as radio buttons, a filter as tabs`() {
        // Carry 4.
        rule.setContent {
            SuperinTheme {
                Column {
                    CapsuleSegmentedControl(listOf("All", "Done"), selectedIndex = 0, onSelect = {})
                    CapsuleSegmentedControl(
                        listOf("Great", "Bad"),
                        selectedIndex = 0,
                        onSelect = {},
                        role = Role.RadioButton,
                    )
                }
            }
        }
        rule.onNodeWithText("All").assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
        rule.onNodeWithText("Great")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assertIsSelected()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // real text measurement, so lines break where they would
    fun `a segment label too long for one line at 200 percent wraps inside the thumb, never cut off`() {
        // Carry 6: a label shrinks toward labelSmall first; past that it wraps and the track grows with it.
        val long = "Quite a good day"
        rule.setContent {
            SuperinTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                    CapsuleSegmentedControl(
                        listOf(long, "Bad"),
                        selectedIndex = 0,
                        onSelect = {},
                        modifier = Modifier.width(300.dp).testTag("control"),
                    )
                }
            }
        }
        val label = rule.onNodeWithText(long, useUnmergedTree = true)
        val results = mutableListOf<TextLayoutResult>()
        label.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        val layout = results.single()
        // An ellipsis does not count as visual overflow, so ask each line.
        assertFalse("the label is cut off", (0 until layout.lineCount).any { layout.isLineEllipsized(it) })
        assertFalse(layout.hasVisualOverflow)
        assertEquals(2, layout.lineCount)

        // The thumb fills the control less the track's 7 dp and its own 2 dp a side: the label sits in that band.
        val control = rule.onNodeWithTag("control").getUnclippedBoundsInRoot()
        val text = label.getUnclippedBoundsInRoot()
        val band = 9.dp
        assertTrue("the track grew: ${control.height}", control.height > 48.dp)
        assertTrue("label top ${text.top} above the thumb", text.top >= control.top + band - 0.5.dp)
        assertTrue("label bottom ${text.bottom} below the thumb", text.bottom <= control.bottom - band + 0.5.dp)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // real text measurement, so lines break where they would
    fun `a label that fits by shrinking stays on one line in a 48 dp control`() {
        // At rest nothing moves: the shrink comes before any wrap.
        rule.setContent {
            SuperinTheme {
                CapsuleSegmentedControl(
                    listOf("Never", "Daily", "Weekdays", "Weekly", "Monthly"),
                    selectedIndex = 0,
                    onSelect = {},
                    modifier = Modifier.width(300.dp).testTag("control"),
                )
            }
        }
        rule.onNodeWithTag("control").assertHeightIsEqualTo(48.dp)
        val results = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText("Weekdays", useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        assertEquals(1, results.single().lineCount)
        assertFalse(results.single().isLineEllipsized(0))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // real text measurement, so lines break where they would
    fun `every label in one control shares one font size, and none overflows its segment`() {
        // Fix round 1: shrinking each label on its own left a long label smaller than its neighbours.
        val labels = listOf("Day", "Weekdays")
        rule.setContent {
            SuperinTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                    CapsuleSegmentedControl(labels, selectedIndex = 0, onSelect = {}, modifier = Modifier.width(240.dp))
                }
            }
        }
        val layouts = labels.associateWith { label ->
            val results = mutableListOf<TextLayoutResult>()
            rule.onNodeWithText(label, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            results.single()
        }
        // The layout's input style is the unsized one, so the size shows in the line it set: one font,
        // one size, one height and baseline.
        val first = layouts.getValue(labels.first())
        layouts.forEach { (label, layout) ->
            assertEquals("$label's height", first.size.height.toFloat(), layout.size.height.toFloat(), 0.01f)
            assertEquals("$label's baseline", first.firstBaseline, layout.firstBaseline, 0.01f)
            assertEquals("$label wrapped", 1, layout.lineCount)
            assertTrue(
                "$label is wider than its segment",
                layout.multiParagraph.intrinsics.maxIntrinsicWidth <= layout.layoutInput.constraints.maxWidth,
            )
        }
    }
}
