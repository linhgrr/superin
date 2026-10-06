package com.superin.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.superin.platform.sdk.ui.theme.Spacing

// Drawn by Chat and by the intro's demo, so owned by neither: the module root (AGENTS.md).

private val BubbleCorner = 19.dp

/** The strip a bubble reserves on its tail side: a Shape cannot paint outside its bounds, so the tail is drawn inside it. */
internal val BubbleTail = 5.dp

// The mock's tail (chat.tpl.html), a 13 x 18 dp path whose outer tip is the bubble's edge.
private const val TAIL_WIDTH = 13f
private const val TAIL_HEIGHT = 18f

/** The bubble's own box (fill, tail and padding), for tests that measure it rather than its text. */
internal const val BUBBLE_TAG = "chat-bubble"

/** A bubble's fill and its text colour. */
internal data class BubbleColors(val container: Color, val content: Color)

/**
 * The two bubbles' roles (spec §1): the user's is the sent bubble (`primaryContainer`, white in
 * both themes), the agent's the received bubble (`surfaceContainer`, label text). Both pairs are
 * pinned in ColorSchemeContrastTest.
 */
@Composable
internal fun bubbleColors(fromUser: Boolean): BubbleColors {
    val scheme = MaterialTheme.colorScheme
    return if (fromUser) {
        BubbleColors(scheme.primaryContainer, scheme.onPrimaryContainer)
    } else {
        BubbleColors(scheme.surfaceContainer, scheme.onSurface)
    }
}

/**
 * iMessage's bubble (spec §3): a [BubbleCorner] rounded rect with a tail at its bottom corner on
 * the end side ([tailAtEnd], the user's) or the start side (the agent's). The rect stops
 * [BubbleTail] short of the tail side and the tail fills that strip.
 */
internal class BubbleShape(private val tailAtEnd: Boolean) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val dp = density.density
        val tail = BubbleTail.value * dp
        val right = tailAtEnd == (layoutDirection == LayoutDirection.Ltr)
        val body = Path().apply {
            addRoundRect(
                RoundRect(
                    left = if (right) 0f else tail,
                    top = 0f,
                    right = if (right) size.width - tail else size.width,
                    bottom = size.height,
                    cornerRadius = CornerRadius(BubbleCorner.value * dp),
                ),
            )
        }
        fun x(u: Float) = if (right) size.width - (TAIL_WIDTH - u) * dp else (TAIL_WIDTH - u) * dp
        fun y(v: Float) = size.height - (TAIL_HEIGHT - v) * dp
        val tailPath = Path().apply {
            moveTo(x(0f), y(0f))
            cubicTo(x(0.5f), y(9f), x(4f), y(15f), x(13f), y(17.6f))
            cubicTo(x(6f), y(18f), x(2.2f), y(17f), x(0f), y(15.2f))
            close()
        }
        return Outline.Generic(Path().apply { op(body, tailPath, PathOperation.Union) })
    }
}

/** A bubble of either side: its fill and tail, its padding (the tail strip included), and its text colour. */
@Composable
internal fun Bubble(fromUser: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val colors = bubbleColors(fromUser)
    val shape = remember(fromUser) { BubbleShape(tailAtEnd = fromUser) }
    Box(
        modifier
            .testTag(BUBBLE_TAG)
            .background(colors.container, shape)
            .padding(
                start = if (fromUser) Spacing.md else Spacing.md + BubbleTail,
                end = if (fromUser) Spacing.md + BubbleTail else Spacing.md,
                // The Markdown renderer leads with a Spacing.xs block spacer; take it off the
                // received bubble's top so the reply sits centred.
                top = if (fromUser) Spacing.sm else Spacing.sm - Spacing.xs,
                bottom = Spacing.sm,
            ),
    ) {
        CompositionLocalProvider(LocalContentColor provides colors.content) { content() }
    }
}

/** The user's bubble, shared with the intro's demo so the two never drift. It pads itself: pass bare text. */
@Composable
internal fun UserBubbleCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) =
    Bubble(fromUser = true, modifier, content)
