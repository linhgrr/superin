package com.superin.app.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import com.superin.app.BUBBLE_TAG
import com.superin.app.BubbleColors
import com.superin.app.bubbleColors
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
    fun `a long sent bubble stays within three quarters of the transcript`() =
        assertWithinThreeQuarters(fromUser = true)

    @Test
    fun `a long received bubble stays within three quarters of the transcript`() =
        assertWithinThreeQuarters(fromUser = false)

    /** Measures the bubble itself, tail and padding included: its text alone leaves slack for both. */
    private fun assertWithinThreeQuarters(fromUser: Boolean) {
        val long = List(80) { "word" }.joinToString(" ")
        compose.setContent {
            SuperinTheme {
                // requiredWidth, not width: Robolectric's default window is narrower than 400 dp.
                Box(Modifier.requiredWidth(400.dp)) {
                    ChatBubble(
                        ChatMessage(long, fromUser = fromUser),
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
        // Markdown parses off the main thread: the received bubble is only its padding until then.
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onNodeWithTag(BUBBLE_TAG).getBoundsInRoot().width >= 100.dp
        }
        val bubble = compose.onNodeWithTag(BUBBLE_TAG).getBoundsInRoot()
        assertTrue("bubble is ${bubble.width} wide", bubble.width <= 300.dp)
        // Long enough to fill the cap: a bubble that merely shrank would pass the line above.
        assertTrue("bubble is ${bubble.width} wide", bubble.width >= 280.dp)
    }
}
