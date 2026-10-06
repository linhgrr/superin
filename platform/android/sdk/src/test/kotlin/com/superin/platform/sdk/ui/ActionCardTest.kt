package com.superin.platform.sdk.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.InMemoryTokenStore
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.R
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ActionCardTest {
    @get:Rule val compose = createComposeRule()

    private fun string(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test
    fun `the header names the app and what happened`() {
        compose.setContent {
            SuperinTheme {
                ActionCard(AppIcon.Emoji("✅"), AppAccent.Green, "Todo", event = "Task added") { Text("Mua sữa") }
            }
        }
        compose.onNodeWithText("Todo").assertIsDisplayed()
        compose.onNodeWithText("Task added").assertIsDisplayed()
        compose.onNodeWithText("Mua sữa").assertIsDisplayed()
    }

    @Test
    fun `a very long app name ellipsizes and leaves the event at its natural width`() {
        compose.setContent {
            SuperinTheme {
                Column {
                    ActionCard(AppIcon.Emoji("✅"), AppAccent.Green, "Todo", event = "Reminder set") { Text("A") }
                    ActionCard(AppIcon.Emoji("✅"), AppAccent.Green, "Long name ".repeat(12), event = "Reminder set") {
                        Text("B")
                    }
                }
            }
        }
        val events = compose.onAllNodesWithText("Reminder set")
        val natural = events[0].getUnclippedBoundsInRoot().width
        events[1].assertIsDisplayed()
        assertEquals(natural, events[1].getUnclippedBoundsInRoot().width)
        assertTrue(natural > 0.dp)
    }

    @Test
    fun `a card with somewhere to go is one button, and one without is inert`() {
        var opened = 0
        compose.setContent {
            SuperinTheme {
                Column {
                    ActionCard(AppIcon.Emoji("✅"), AppAccent.Iris, "Todo", null, onClick = {
                        opened++
                    }) { Text("A") }
                    ActionCard(AppIcon.Emoji("✅"), AppAccent.Iris, "Todo", null) { Text("B") }
                }
            }
        }
        compose.onNodeWithText("A").performClick()
        assertEquals(1, opened)
        compose.onNode(hasText("B") and hasClickAction()).assertDoesNotExist()
    }

    @Test
    fun `the default card shows the title and subtitle, and Open opens it`() {
        var opened = 0
        compose.setContent {
            SuperinTheme {
                DefaultChatCard(
                    AppIcon.Emoji(
                        "✅",
                    ),
                    AppAccent.Iris,
                    "Todo",
                    ChatCard(appId = "todo", title = "Mua sữa", subtitle = "2"),
                    onOpen = {
                        opened++
                    },
                )
            }
        }
        compose.onNodeWithText("Mua sữa", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("2", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.superin_action_open)).performClick()
        assertEquals(1, opened)
    }

    @Test
    fun `the default card has no Open button where there is nowhere to go`() {
        compose.setContent {
            SuperinTheme {
                DefaultChatCard(
                    AppIcon.Emoji("✅"),
                    AppAccent.Iris,
                    "Todo",
                    ChatCard(appId = "todo", title = "Mua sữa"),
                    onOpen = null,
                )
            }
        }
        compose.onNodeWithText(string(R.string.superin_action_open)).assertDoesNotExist()
    }

    @Test
    fun `the Open button sits under the title, never beside it`() {
        // Carried over from :app's card test: a long app name once squeezed the title to a column of single letters.
        compose.setContent {
            SuperinTheme {
                DefaultChatCard(
                    AppIcon.Emoji(
                        "✅",
                    ),
                    AppAccent.Iris,
                    "A very long app name indeed",
                    ChatCard(
                        appId = "todo",
                        title = "Mua sữa",
                    ),
                    onOpen = {
                    },
                )
            }
        }
        val title = compose.onNodeWithText("Mua sữa", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val button = compose.onNodeWithText(string(R.string.superin_action_open)).getUnclippedBoundsInRoot()
        assertTrue(button.top >= title.bottom)
    }

    @Test
    fun `an app that does not draw its own card gets the default one`() {
        val entry = object : AppEntry {
            override val appId = "todo"
            override val titleRes = R.string.superin_action_open // any string resource the SDK owns
            override val iconRes = R.drawable.superin_ic_extension
            override val descriptionRes = R.string.superin_action_open

            @Composable override fun Content(platform: PlatformContext, params: Map<String, String>) = Unit
        }
        val platform = PlatformContext(PlatformHttp("http://localhost", InMemoryTokenStore()))
        compose.setContent {
            SuperinTheme { entry.ChatCard(ChatCard(appId = "todo", title = "Mua sữa"), platform, onOpen = {}) }
        }
        compose.onNodeWithText("Mua sữa", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `a card action is a 48dp capsule button, destructive or not, and a disabled one does not click`() {
        var edits = 0
        var deletes = 0
        compose.setContent {
            SuperinTheme {
                Row {
                    CardAction("Edit", onClick = { edits++ })
                    CardAction("Delete", onClick = { deletes++ }, destructive = true)
                    CardAction("Undo", onClick = {}, enabled = false)
                }
            }
        }
        compose.onNodeWithText("Edit").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithText("Delete").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithText("Undo").assertIsNotEnabled()
        assertEquals(1, edits)
        assertEquals(1, deletes)
    }
}
