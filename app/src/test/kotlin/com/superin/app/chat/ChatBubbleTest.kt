package com.superin.app.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import com.superin.platform.sdk.ui.theme.SuperinColors
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class ChatBubbleTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `a sent bubble is iris with white text, a reply the received bubble with label text, in both themes`() {
        // Carry 1: light used to be primaryFixed with Iris text.
        val seen = mutableMapOf<Boolean, Triple<BubbleColors, BubbleColors, SuperinColors>>()
        compose.setContent {
            listOf(false, true).forEach { dark ->
                SuperinTheme(darkTheme = dark) {
                    seen[dark] =
                        Triple(bubbleColors(fromUser = true), bubbleColors(fromUser = false), SuperinTheme.colors)
                }
            }
        }
        compose.waitForIdle()
        listOf(false, true).forEach { dark ->
            val (sent, received, c) = seen.getValue(dark)
            assertEquals("dark=$dark", BubbleColors(c.sentBubble, Color.White), sent)
            assertEquals("dark=$dark", BubbleColors(c.receivedBubble, c.label), received)
        }
    }

    @Test
    fun `a long message's bubble stays within three quarters of the transcript`() {
        val long = List(80) { "word" }.joinToString(" ")
        compose.setContent {
            SuperinTheme {
                // requiredWidth, not width: Robolectric's default window is narrower than 400 dp.
                Box(Modifier.requiredWidth(400.dp)) {
                    ChatBubble(
                        ChatMessage(long, fromUser = true),
                        entitledAppIds = emptySet(),
                        bundled = emptyMap(),
                        platform = PreviewPlatform,
                        apps = emptyList(),
                        onOpen = {},
                        thinking = false,
                    )
                }
            }
        }
        val text = compose.onNodeWithText(long).getBoundsInRoot()
        assertTrue("text is ${text.width} wide", text.width <= 300.dp)
    }
}
