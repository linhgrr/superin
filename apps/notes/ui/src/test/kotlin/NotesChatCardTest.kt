package com.superin.apps.notes

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import com.superin.platform.sdk.R as SdkR

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class NotesChatCardTest {
    @get:Rule
    val compose = createComposeRule()

    private fun string(id: Int, vararg args: Any) = RuntimeEnvironment.getApplication().getString(id, *args)

    @Test
    fun `params become the card`() {
        val card = ChatCard(
            appId = "notes",
            title = "Ý tưởng",
            params = mapOf("noteId" to "n1", "excerpt" to "Viết app", "tags" to "work,ideas"),
        )
        assertEquals(ChatNote("n1", "Ý tưởng", "Viết app", listOf("work", "ideas")), chatNoteOf(card))
        assertEquals(
            ChatNote("n1", "Trống", null, emptyList()),
            chatNoteOf(ChatCard(appId = "notes", title = "Trống", params = mapOf("noteId" to "n1"))),
        )
        assertNull(chatNoteOf(ChatCard(appId = "notes", title = "x", params = emptyMap())))
    }

    @Test
    fun `the card shows the note, its excerpt and its first tags`() {
        val card = ChatNote("n1", "Ý tưởng", "Viết app", listOf("a", "b", "c", "d"))
        compose.setContent { SuperinTheme { NoteChatCard(card, onOpen = {}) } }
        compose.onNodeWithText(string(R.string.notes_card_saved), useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Viết app", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("a", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.notes_tags_more, 1), useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(string(SdkR.string.superin_action_open)).assertIsDisplayed()
    }

    @Test
    fun `blank tag segments are dropped`() {
        fun tagsOf(tags: String) =
            chatNoteOf(ChatCard(appId = "notes", title = "x", params = mapOf("noteId" to "n1", "tags" to tags)))?.tags
        assertEquals(listOf("a", "b"), tagsOf("a,,b"))
        assertEquals(emptyList<String>(), tagsOf(""))
    }

    @Test
    fun `with nothing to open the card has no Open and no click action`() {
        compose.setContent {
            SuperinTheme { NoteChatCard(ChatNote("n1", "Ý tưởng", null, emptyList()), onOpen = null) }
        }
        compose.onNodeWithText(string(SdkR.string.superin_action_open)).assertDoesNotExist()
        compose.onNode(hasClickAction()).assertDoesNotExist()
    }
}
