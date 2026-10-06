package com.superin.platform.sdk.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertLeftPositionInRootIsEqualTo
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ComponentsTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `a settings row is one 48dp button with its supporting line`() {
        var clicks = 0
        compose.setContent { SuperinTheme { SettingsRow("Appearance", onClick = { clicks++ }, supporting = "System") } }
        compose.onNodeWithText("Appearance").assertExists()
        compose.onNodeWithText("System").assertExists()
        compose.onNode(hasClickAction()).assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun `a settings row draws its headline in the colour it is given`() {
        var clicks = 0
        compose.setContent {
            SuperinTheme { SettingsRow("Delete", onClick = { clicks++ }, headlineColor = Color.Red) }
        }
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("Delete").performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        assertEquals(Color.Red, results.single().layoutInput.style.color)
        compose.onNodeWithText("Delete").performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun `a raised card is clickable only when given a click`() {
        compose.setContent {
            SuperinTheme {
                Column {
                    RaisedCard { Text("Still") }
                    RaisedCard(onClick = {}) { Text("Tap") }
                }
            }
        }
        compose.onNodeWithText("Still").assertExists()
        compose.onAllNodes(hasClickAction()).assertCountEquals(1)
    }

    @Test
    fun `a disabled raised card keeps its click node but is not enabled`() {
        compose.setContent { SuperinTheme { RaisedCard(onClick = {}, enabled = false) { Text("Off") } } }
        compose.onNodeWithText("Off").assertExists()
        compose.onNode(hasClickAction()).assertIsNotEnabled()
    }

    @Test
    fun `an illustrated state shows its title, body and action`() {
        var tapped = false
        compose.setContent {
            SuperinTheme {
                IllustratedState(
                    pose = MascotPose.Rest,
                    title = "Nothing yet",
                    body = "Ask Superin to do something",
                    action = { TextButton(onClick = { tapped = true }) { Text("Go") } },
                )
            }
        }
        compose.onNodeWithText("Nothing yet").assertIsDisplayed()
        compose.onNodeWithText("Ask Superin to do something").assertIsDisplayed()
        compose.onNodeWithText("Go").performClick()
        assertTrue(tapped)
    }

    @Test
    fun `a section header shows uppercase but reads its own words, as a heading`() {
        compose.setContent { SuperinTheme { SectionHeader("Today") } }
        // Exact case: TalkBack can spell an all-caps word letter by letter, so the node keeps the caller's text.
        compose.onNodeWithText("Today").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        compose.onNodeWithText("TODAY").assertDoesNotExist()
    }

    @Test
    fun `a settings row insets its text by a row's padding, as a row of an inset group`() {
        compose.setContent { SuperinTheme { SettingsRow("Appearance", onClick = {}) } }
        compose.onNodeWithText("Appearance", useUnmergedTree = true).assertLeftPositionInRootIsEqualTo(16.dp)
    }

    @Test
    fun `a status pill shows its text`() {
        compose.setContent { SuperinTheme { StatusPill("Active", StatusTone.Positive) } }
        compose.onNodeWithText("Active").assertIsDisplayed()
    }

    @Test
    fun `status pill tones keep their text`() {
        compose.setContent {
            SuperinTheme {
                Column {
                    StatusPill("Active", StatusTone.Positive)
                    StatusPill("Premium ended", StatusTone.Attention)
                    StatusPill("Not installed", StatusTone.Neutral)
                }
            }
        }
        listOf("Active", "Premium ended", "Not installed").forEach { compose.onNodeWithText(it).assertExists() }
    }

    @Test
    fun `a suggestion card is one button that reads its text`() {
        var tapped = false
        compose.setContent { SuperinTheme { SuggestionCard("Plan my day tomorrow", onClick = { tapped = true }) } }
        compose.onNodeWithText("Plan my day tomorrow").performClick()
        assertTrue(tapped)
        compose.onNode(hasClickAction() and hasText("Plan my day tomorrow")).assertExists()
    }

    @Test
    fun `an avatar reads as Superin, the turn's speaker, not as an image of it`() {
        compose.setContent { SuperinTheme { AgentAvatar(thinking = false, animate = false) } }
        compose.onNodeWithContentDescription("Superin").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Role))
    }

    @Test
    fun `an avatar beside its own label can be made silent`() {
        compose.setContent {
            SuperinTheme { AgentAvatar(thinking = false, animate = false, contentDescription = null) }
        }
        compose.onAllNodesWithContentDescription("Superin").assertCountEquals(0)
    }

    @Test
    fun `a capsule chip is a 48dp selectable that reports its state and clicks`() {
        var selected by mutableStateOf(false)
        compose.setContent {
            SuperinTheme { CapsuleChip(selected, onClick = { selected = !selected }, label = "Food") }
        }

        compose.onNodeWithText("Food").assertTouchHeightIsEqualTo(48.dp).assertIsNotSelected().performClick()

        compose.onNodeWithText("Food").assertIsSelected()
    }

    @Test
    fun `a single-choice chip reads as a radio button, a filter chip does not`() {
        // Carry 5: one category of ten is a radio group, not ten toggles.
        compose.setContent {
            SuperinTheme {
                Row {
                    CapsuleChip(selected = true, onClick = {}, label = "Food", singleChoice = true)
                    CapsuleChip(selected = false, onClick = {}, label = "Work")
                }
            }
        }
        compose.onNodeWithText("Food")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assertIsSelected()
        compose.onNodeWithText("Work").assert(
            SemanticsMatcher("not a radio button") {
                it.config.getOrNull(SemanticsProperties.Role) != Role.RadioButton
            },
        )
    }

    @Test
    fun `a settings row reads its value with its name, as one 48 dp button`() {
        compose.setContent { SuperinTheme { SettingsRow("Appearance", onClick = {}, value = "Light", chevron = true) } }

        compose.onNode(hasText("Appearance") and hasText("Light") and hasClickAction())
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun `a settings row's value sits trailing, against its chevron`() {
        // Spec §4: "Appearance ........ Light ›", not "Appearance  Light ›" from the middle of the row.
        compose.setContent { SuperinTheme { SettingsRow("Appearance", onClick = {}, value = "Light", chevron = true) } }

        val row = compose.onNode(hasClickAction()).getUnclippedBoundsInRoot()
        val value = compose.onNodeWithText("Light", useUnmergedTree = true).getUnclippedBoundsInRoot()
        // Only the end padding, the 20 dp chevron and the gap before it sit after the value.
        val end = row.right - Spacing.base - 20.dp - Spacing.sm
        assertEquals(end.value, value.right.value, 1f)
    }

    @Test
    fun `a settings row's value cross-fades, and the row reads only the new value`() {
        var value by mutableStateOf("Light")
        compose.setContent { SuperinTheme { SettingsRow("Appearance", onClick = {}, value = value) } }
        compose.mainClock.autoAdvance = false

        compose.runOnUiThread { value = "Dark" }
        // Same idiom as MonthSwitcherTest: one frame composes the new value, the next starts its fade.
        compose.mainClock.advanceTimeByFrame()
        compose.onNode(hasText("Light") and hasClickAction()).assertExists()
        compose.mainClock.advanceTimeByFrame()
        // Mid-fade the outgoing value is still drawn but no longer spoken: "Appearance, Dark", once.
        compose.onNode(hasText("Appearance") and hasText("Dark") and hasClickAction()).assertExists()
        compose.onNode(hasText("Light")).assertDoesNotExist()
        // ...and it is there to fade: a plain Text would have swapped and left no silent copy behind.
        compose.onAllNodes(silenced, useUnmergedTree = true).assertCountEquals(1)

        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithText("Light", useUnmergedTree = true).assertDoesNotExist()
        compose.onAllNodes(silenced, useUnmergedTree = true).assertCountEquals(0)
    }

    /** What [com.superin.platform.sdk.ui.theme.semanticsOnlyWhen] leaves of an outgoing child. */
    private val silenced = SemanticsMatcher("cleared semantics") { it.config.isClearingSemantics }

    @Test
    fun `a dialog is 28 dp on the dialog surface, a snackbar an opaque inverse capsule`() {
        // Spec §4: dialogs and snackbars come from the role mapping; this pins that nothing overrides it.
        var checks: () -> Unit = {}
        compose.setContent {
            SuperinTheme(darkTheme = true) {
                val shape = AlertDialogDefaults.shape
                val container = AlertDialogDefaults.containerColor
                val snackbar = SnackbarDefaults.color
                val scheme = MaterialTheme.colorScheme
                checks = {
                    assertEquals(RoundedCornerShape(28.dp), shape)
                    assertEquals(scheme.surfaceContainerHigh, container)
                    assertEquals(scheme.inverseSurface, snackbar)
                    assertEquals(1f, snackbar.alpha)
                }
            }
        }
        compose.runOnIdle { checks() }
    }
}
