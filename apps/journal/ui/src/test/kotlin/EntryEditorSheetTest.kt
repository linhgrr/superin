package com.superin.apps.journal

import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.width
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/**
 * The entry editor's mood picker (carry 6): at 360 dp in Vietnamese, at text scale 1.0 and 1.3, the
 * five moods are equal segments on one row with no label cut short; and a tap selects a mood and
 * writes it into the draft. Rendered directly, with no ViewModel, so the plain v1 rule is enough.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class EntryEditorSheetTest {

    @get:Rule
    val compose = createComposeRule()

    private val day = LocalDate.of(2026, 10, 5)

    private fun string(@StringRes id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    private fun show(draft: () -> EntryDraft, onDraft: (EntryDraft) -> Unit = {}) {
        compose.setContent {
            SuperinTheme {
                EntryEditorSheet(
                    editing = false,
                    draft = draft(),
                    onDraft = onDraft,
                    dirty = false,
                    today = day,
                    error = null,
                    onSave = {},
                    onDelete = null,
                    onDismiss = {},
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "vi-w360dp-h640dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // real text layout, so a cut-short label is really cut short
    fun `the five moods share one row of equal segments at 360 dp in Vietnamese, none cut short`() =
        assertMoodsFitOneRow()

    @Test
    @Config(qualifiers = "vi-w360dp-h640dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `the five moods still fit one row at 360 dp in Vietnamese with text at 130 percent`() {
        // A common accessibility setting: the labels grow, and the segments must still hold them.
        RuntimeEnvironment.setFontScale(1.3f)
        assertMoodsFitOneRow()
    }

    @Test
    @Config(qualifiers = "vi-w360dp-h640dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `the five moods still fit one row at 360 dp in Vietnamese with text at 200 percent`() {
        RuntimeEnvironment.setFontScale(2f)
        assertMoodsFitOneRow()
    }

    @Test
    @Config(qualifiers = "en-w360dp-h640dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `the five moods still fit one row at 360 dp in English with text at 200 percent`() {
        RuntimeEnvironment.setFontScale(2f)
        assertMoodsFitOneRow()
    }

    @Test
    fun `the mood is a radio group`() {
        show({ EntryDraft.blank(day) })

        compose.onNodeWithText(string(R.string.journal_mood_bad))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
    }

    private fun assertMoodsFitOneRow() {
        show({ EntryDraft.blank(day) })

        val segments = Mood.entries.map { compose.onNodeWithText(string(it.label)).getUnclippedBoundsInRoot() }
        // Centres, not tops: each label auto-sizes on its own, so at 200 % their line heights, and the
        // segments' touch boxes with them, differ by a dp or two while the row stays one row.
        val centre = { it: DpRect -> (it.top + it.bottom).value / 2 }
        segments.forEach {
            assertEquals("one row", centre(segments.first()), centre(it), 1f)
            assertEquals("equal widths", segments.first().width.value, it.width.value, 1f)
        }
        Mood.entries.forEach { mood ->
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(string(mood.label), useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val label = layouts.single()
            // Not hasVisualOverflow: a centred label is laid out at its segment's full width but
            // reports its own, narrower size, so that flag is set on every segment, cut short or not.
            assertFalse("${string(mood.label)} is cut short", label.isLineEllipsized(0))
            assertTrue(
                "${string(mood.label)} is wider than its segment",
                label.multiParagraph.intrinsics.maxIntrinsicWidth <= label.layoutInput.constraints.maxWidth,
            )
        }
    }

    @Test
    fun `tapping a mood selects it and puts it in the draft`() {
        var draft by mutableStateOf(EntryDraft.blank(day))
        show({ draft }, onDraft = { draft = it })

        compose.onNodeWithText(string(R.string.journal_mood_bad)).performClick()

        compose.onNodeWithText(string(R.string.journal_mood_bad)).assertIsSelected()
        assertEquals(Mood.Bad, draft.mood)
    }
}
