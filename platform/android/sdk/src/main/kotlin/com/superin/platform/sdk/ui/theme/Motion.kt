package com.superin.platform.sdk.ui.theme

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

/**
 * The app's two motion specs, so no screen picks its own duration. A plain object, like
 * [Spacing]. Compose scales both by the system animator duration, so "Remove animations"
 * already turns them off; nothing here overrides that.
 */
object Motion {
    private const val FAST_MS = 200

    /** Colour, alpha and content swaps: a 200 ms ease. */
    fun <T> fast(): FiniteAnimationSpec<T> = tween(FAST_MS, easing = FastOutSlowInEasing)

    /**
     * Movement and size: a spring with no bounce, so an interrupted move carries its speed. Pass
     * the type's threshold for pixel values (`IntOffset.VisibilityThreshold`,
     * `IntSize.VisibilityThreshold`), or the spring keeps settling a sub-pixel tail.
     */
    fun <T> medium(visibilityThreshold: T? = null): FiniteAnimationSpec<T> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow,
        visibilityThreshold = visibilityThreshold,
    )

    /** A row coming in: it fades in while the space for it opens. */
    val rowEnter: EnterTransition get() = fadeIn(fast()) + expandVertically(medium(IntSize.VisibilityThreshold))

    /** A row going out: it fades out while its space closes. */
    val rowExit: ExitTransition get() = fadeOut(fast()) + shrinkVertically(medium(IntSize.VisibilityThreshold))
}

/** [color] eased with [Motion.fast], for a colour that follows a state (enabled, selected). */
@Composable
fun animatedColor(color: Color, label: String = "color"): Color =
    animateColorAsState(color, Motion.fast(), label = label).value

/**
 * M3's button colours, but easing between enabled and disabled instead of snapping: both
 * slots hold the one animated colour, so the button's own enabled switch changes nothing.
 */
@Composable
fun ButtonColors.animatedEnabled(enabled: Boolean): ButtonColors {
    val container = animatedColor(if (enabled) containerColor else disabledContainerColor, "container")
    val content = animatedColor(if (enabled) contentColor else disabledContentColor, "content")
    return copy(container, content, container, content)
}

/** [ButtonColors.animatedEnabled] for icon buttons. */
@Composable
fun IconButtonColors.animatedEnabled(enabled: Boolean): IconButtonColors {
    val container = animatedColor(if (enabled) containerColor else disabledContainerColor, "container")
    val content = animatedColor(if (enabled) contentColor else disabledContentColor, "content")
    return copy(container, content, container, content)
}

/**
 * A list row that fades in and out and slides to its new place with the app's motion, for any
 * LazyColumn row that is inserted, removed or reordered. With [exits] false a removed row goes at
 * once instead of fading (Chat's pending turn, whose fade-out lingered as a ghost under the reply).
 * ponytail: fade + placement only; the spec's 8 dp rise is skipped.
 */
fun LazyItemScope.rowMotion(exits: Boolean = true): Modifier = Modifier.animateItem(
    fadeInSpec = Motion.fast(),
    placementSpec = Motion.medium(IntOffset.VisibilityThreshold),
    fadeOutSpec = if (exits) Motion.fast() else null,
)

/**
 * For the child inside any AnimatedContent or Crossfade whose content is read aloud: the outgoing
 * value stays composed while it fades, so without this TalkBack reads old and new together. Pass
 * whether this child is the current value; only that one keeps its semantics. Add properties that
 * must not outlive the swap (a heading) to the current child only: they would survive this.
 * Put it first in the modifier chain: semantics set before it survive the clear.
 */
fun Modifier.semanticsOnlyWhen(current: Boolean): Modifier = if (current) this else clearAndSetSemantics {}

/**
 * A row that is there while [value] is non-null (an inline error, a row a choice brings in),
 * easing in and out with [Motion.rowEnter] / [Motion.rowExit]. The last non-null value is held
 * through the exit, so the row shrinks away showing what it showed instead of vanishing in one
 * frame; the held, exiting row is hidden from accessibility, so a live region is not re-read.
 *
 * [topGap] sits inside the animated part: put the row in a Column without `spacedBy` and give it
 * the gap here, so the gap opens and closes with the row rather than jumping at either end.
 */
@Composable
fun <T : Any> AnimatedRow(
    value: T?,
    modifier: Modifier = Modifier,
    topGap: Dp = 0.dp,
    content: @Composable (T) -> Unit,
) {
    // A plain holder, not state: it only remembers what was last shown, and changing it must not
    // recompose anything.
    val last = remember { Held<T>() }
    if (value != null) last.value = value
    val held = last.value
    AnimatedVisibility(value != null, modifier, enter = Motion.rowEnter, exit = Motion.rowExit) {
        if (held != null) {
            Box(Modifier.padding(top = topGap).semanticsOnlyWhen(value != null)) { content(held) }
        }
    }
}

private class Held<T : Any> {
    var value: T? = null
}

@Preview(name = "Animated row, light", showBackground = true)
@Composable
private fun AnimatedRowLight() = AnimatedRowPreview(darkTheme = false)

@Preview(name = "Animated row, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun AnimatedRowDark() = AnimatedRowPreview(darkTheme = true)

@Composable
private fun AnimatedRowPreview(darkTheme: Boolean) {
    SuperinTheme(darkTheme = darkTheme) {
        Surface(color = SuperinTheme.colors.groupedBackground) {
            Column(Modifier.padding(Spacing.base)) {
                Text("Above") // noqa: i18n
                AnimatedRow("Shown", topGap = Spacing.md) { Text(it) } // noqa: i18n
                AnimatedRow<String>(null, topGap = Spacing.md) { Text(it) }
            }
        }
    }
}
