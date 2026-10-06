package com.superin.platform.sdk.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.IconButtonColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.IntOffset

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
