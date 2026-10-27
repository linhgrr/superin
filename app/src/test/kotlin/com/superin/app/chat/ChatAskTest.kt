package com.superin.app.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import com.superin.app.R
import com.superin.platform.sdk.generated.ChatAsk
import com.superin.platform.sdk.generated.ChatAskOption
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Not paired with a web file (check_parity.py): the web's chips are checked as static markup, and their rules are
// presentation.test.ts's askStates titles, which ChatPresentationTest.kt ports.
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class ChatAskTest {
    @get:Rule val compose = createComposeRule()

    private fun str(id: Int, vararg args: Any) = RuntimeEnvironment.getApplication().getString(id, *args)

    private val confirm = ChatAsk(
        question = "Xoa Luong?",
        options = listOf(ChatAskOption("Xoa", "tok", destructive = true), ChatAskOption("Thoi", "keep")),
    )
    private val items = ChatAsk(
        question = "Xoa mon nao?",
        options = listOf(ChatAskOption("Sua", "i1"), ChatAskOption("Trung", "i2"), ChatAskOption("Duong", "i3")),
        multi = true,
    )

    private class Calls {
        val answers = mutableListOf<Pair<List<String>, List<String>>>()
        var others = 0
    }

    private fun show(ask: ChatAsk, state: AskState = AskState.Open, enabled: Boolean = true): Calls {
        val calls = Calls()
        compose.setContent {
            SuperinTheme {
                AskChips(
                    ask = ask,
                    state = state,
                    enabled = enabled,
                    onAnswer = { labels, values -> calls.answers += labels to values },
                    onOther = { calls.others++ },
                )
            }
        }
        return calls
    }

    @Test
    fun `a single choice answers at once with its label and value`() {
        val calls = show(confirm)

        compose.onNodeWithText("Xoa").performClick()

        assertEquals(listOf(listOf("Xoa") to listOf("tok")), calls.answers)
    }

    @Test
    fun `a multi choice answers only on Send, in the ask's order`() {
        val calls = show(items)
        compose.onNodeWithText(str(R.string.chat_ask_send)).assertDoesNotExist()

        compose.onNodeWithText("Duong").performClick()
        compose.onNodeWithText("Sua").performClick()
        compose.onNodeWithText("Duong").assertIsSelected()
        assertEquals(emptyList<Pair<List<String>, List<String>>>(), calls.answers)
        compose.onNodeWithText(str(R.string.chat_ask_send)).performClick()

        assertEquals(listOf(listOf("Sua", "Duong") to listOf("i1", "i3")), calls.answers)
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE) // real text layout: legacy mode makes the label, so the button, too tall
    @Test
    fun `Send has a full touch target`() {
        show(items)

        compose.onNodeWithText("Sua").performClick()

        compose.onNodeWithText(str(R.string.chat_ask_send)).assertTouchHeightIsEqualTo(48.dp)
    }

    @Test
    fun `Other answers nothing and hands over to the composer`() {
        val calls = show(confirm)

        compose.onNodeWithText(str(R.string.chat_ask_other)).performClick()

        assertEquals(1, calls.others)
        assertEquals(emptyList<Pair<List<String>, List<String>>>(), calls.answers)
    }

    @Test
    fun `an option announces whether it is picked, Other has no picked state`() {
        show(confirm)

        // A button that carries a selected state, as the web's aria-pressed: a tap answers, it toggles no setting.
        compose.onNodeWithText("Thoi")
            .assertIsNotSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        val other = compose.onNodeWithText(str(R.string.chat_ask_other))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
            .fetchSemanticsNode()
        // At least, not exactly: a label that wraps grows the chip past its 48 dp target.
        val touch = with(compose.density) { other.touchBoundsInRoot.height.toDp() }
        assertTrue("touch height $touch", touch >= 48.dp)
    }

    @Test
    fun `an answered ask shows its pick selected and takes no taps`() {
        show(confirm, AskState.Answered(listOf("tok")))

        compose.onNodeWithText("Xoa").assertIsSelected().assertIsNotEnabled()
        compose.onNodeWithText("Thoi").assertIsNotSelected().assertIsNotEnabled()
        compose.onNodeWithText(str(R.string.chat_ask_other)).assertIsNotEnabled()
    }

    @Test
    fun `a closed ask takes no taps and shows nothing selected`() {
        show(confirm, AskState.Closed)

        compose.onNodeWithText("Xoa").assertIsNotSelected().assertIsNotEnabled()
        compose.onNodeWithText("Thoi").assertIsNotSelected().assertIsNotEnabled()
    }

    @Test
    fun `an open ask takes no taps while a turn streams`() {
        show(confirm, enabled = false)

        compose.onNodeWithText("Xoa").assertIsNotEnabled()
        compose.onNodeWithText(str(R.string.chat_ask_other)).assertIsNotEnabled()
    }

    @Test
    fun `the chips are one group named by the question`() {
        show(confirm)

        compose.onNodeWithContentDescription("Xoa Luong?").assertExists()
        compose.onNodeWithText("Xoa").assertIsEnabled()
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE) // real text layout: legacy text is too narrow to ever wrap
    @Test
    fun `a long label wraps inside its chip rather than running off the screen`() {
        val long = "Xoa ca khoan luong thang muoi va thang mot"
        compose.setContent {
            SuperinTheme {
                Box(Modifier.width(200.dp)) {
                    AskChips(
                        ask = ChatAsk("?", listOf(ChatAskOption(long, "a"), ChatAskOption("Thoi", "b"))),
                        state = AskState.Open,
                        enabled = true,
                        onAnswer = { _, _ -> },
                        onOther = {},
                    )
                }
            }
        }

        val wrapped = compose.onNodeWithText(long).getBoundsInRoot()
        val single = compose.onNodeWithText("Thoi").getBoundsInRoot()
        assertTrue("within the screen: $wrapped", wrapped.right <= 200.dp)
        assertTrue("on more than one line: $wrapped vs $single", wrapped.height > single.height)
    }

    @Test
    fun `a waiting step reads as waiting for the user, never as failed`() {
        compose.setContent {
            SuperinTheme {
                ToolTrace(
                    listOf(ToolStep("expenses.delete", waiting = true)),
                    emptyMap(),
                    emptyList(),
                    noReplyText = true,
                    avatarThinking = false,
                )
            }
        }

        compose.onNodeWithText(str(R.string.chat_step_waiting, "expenses.delete")).assertExists()
        compose.onNodeWithText(str(R.string.chat_step_failed, "expenses.delete")).assertDoesNotExist()
    }

    @Test
    fun `once its question is answered a waiting step reads as asked`() {
        compose.setContent {
            SuperinTheme {
                ToolTrace(
                    listOf(ToolStep("expenses.delete", waiting = true)),
                    emptyMap(),
                    emptyList(),
                    noReplyText = true,
                    avatarThinking = false,
                    asked = true,
                )
            }
        }

        compose.onNodeWithText(str(R.string.chat_step_asked, "expenses.delete")).assertExists()
        compose.onNodeWithText(str(R.string.chat_step_waiting, "expenses.delete")).assertDoesNotExist()
    }

    private fun bubble(id: String?, answers: MutableList<Triple<String, List<String>, List<String>>>) {
        compose.setContent {
            SuperinTheme {
                ChatBubble(
                    ChatMessage("Xoa Luong?", fromUser = false, id = id, ask = confirm),
                    entitledAppIds = emptySet(),
                    bundled = emptyMap(),
                    platform = PreviewPlatform,
                    apps = emptyList(),
                    onOpen = {},
                    thinking = false,
                    askState = AskState.Open,
                    askEnabled = true,
                    onAnswer = { to, labels, values -> answers += Triple(to, labels, values) },
                )
            }
        }
    }

    @Test
    fun `a stored reply's open ask answers that reply`() {
        val answers = mutableListOf<Triple<String, List<String>, List<String>>>()
        bubble("m2", answers)

        compose.onNodeWithText("Xoa").performClick()

        assertEquals(listOf(Triple("m2", listOf("Xoa"), listOf("tok"))), answers)
    }

    @Test
    fun `a live ask with no stored id yet draws no chips`() {
        bubble(null, mutableListOf())

        compose.onNodeWithText("Xoa").assertDoesNotExist()
    }
}
