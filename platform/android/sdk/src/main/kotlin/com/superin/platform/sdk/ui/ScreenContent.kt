package com.superin.platform.sdk.ui

import android.animation.ValueAnimator
import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.superin.platform.sdk.R
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.theme.AppIconShape
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme

/**
 * Draws the two states a screen cannot draw better than the platform can, and hands
 * over only when there is something to hand over.
 *
 * @param content called for [ScreenState.Data] and nowhere else. That is the contract:
 *   a screen cannot render its list, or its "nothing here yet" message, while the
 *   first request is still in flight. Emitted directly in the caller's own layout
 *   scope, not wrapped in a `Box` -- a slot may draw several siblings, such as a
 *   header above a pull-to-refresh box, and a `Box` would stack them instead of sequencing
 *   them. A caller that needs a weight or a fill applies it to the slot's own root,
 *   not to [modifier]. The second parameter is [ScreenState.Data.error] -- the failure
 *   that arrived over this content, shown with `SuperinMessageSnackbar` -- handed to the
 *   slot rather than drawn by this function, because a caller's own header (a
 *   `TopAppBar`, say) may need to sit above it; placement is the caller's, not the
 *   platform's. A slot with nothing to draw for it ignores it: `{ value, _ -> ... }`.
 * @param modifier applies only to the states the platform draws -- [ScreenState.Loading]
 *   and [ScreenState.Error] -- and not to the content slot, which is drawn by [content].
 *
 * The empty case is deliberately not here. `Data(emptyList())` is legitimately `Data`,
 * and the sentence for it belongs to the caller ("no tasks yet" is not "no apps yet").
 * Callers draw it with [SuperinEmpty] inside the slot.
 */
@Composable
fun <T> ScreenContent(
    state: ScreenState<T>,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (T, UserMessage?) -> Unit,
) {
    when (state) {
        // A skeleton over a spinner: the list screens all load into the same card
        // shape, so a placeholder of that shape reads as "this is filling in" and
        // does not jump the layout when data arrives. SuperinLoading stays for the
        // non-list callers that reach for it directly.
        is ScreenState.Loading -> SuperinSkeleton(modifier)
        is ScreenState.Error -> SuperinErrorRetry(state.message, onRetry, modifier)
        is ScreenState.Data -> content(state.value, state.error)
    }
}

/**
 * The list-loading placeholder: ~4 cards in the Store/Apps/history row shape, each with a
 * shimmer sweeping across it, so the wait reads as "a list is loading here".
 *
 * @param animate off renders the still frame -- for previews, tests, and a system with
 *   "remove animations" on, which is the default. [ValueAnimator.areAnimatorsEnabled] is
 *   the same signal the platform's own animators honour, available since the module's
 *   `minSdk 26`.
 *
 * A11y: a `CircularProgressIndicator` announces a loading state, and a skeleton must not
 * drop that. `clearAndSetSemantics` collapses the decorative bars into one node carrying
 * an indeterminate progress role plus a "Loading" description, so TalkBack announces the
 * wait once rather than walking every placeholder.
 */
@Composable
fun SuperinSkeleton(modifier: Modifier = Modifier, animate: Boolean = ValueAnimator.areAnimatorsEnabled()) {
    val base = MaterialTheme.colorScheme.surfaceVariant
    val highlight = MaterialTheme.colorScheme.surfaceBright
    val brush = if (animate) {
        val transition = rememberInfiniteTransition(label = "skeleton")
        val sweep by transition.animateFloat(
            initialValue = 0f,
            targetValue = SKELETON_SWEEP,
            animationSpec = infiniteRepeatable(tween(durationMillis = 1200, easing = LinearEasing)),
            label = "skeletonSweep",
        )
        Brush.linearGradient(
            colors = listOf(base, highlight, base),
            start = Offset(sweep - SKELETON_SWEEP / 2f, 0f),
            end = Offset(sweep, 0f),
        )
    } else {
        SolidColor(base)
    }

    val loadingLabel = stringResource(R.string.superin_cd_loading)
    Column(
        modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.sm)
            .clearAndSetSemantics {
                contentDescription = loadingLabel
                progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
            },
    ) {
        // Button only on the first couple, matching a real Store list where the top rows
        // carry an Install/Open action.
        repeat(SKELETON_CARDS) { index -> SkeletonCard(brush, index, showButton = index < 2) }
    }
}

/** One placeholder row of an inset group, in the shape of a Store/Apps row: tile, two text lines, an action. */
@Composable
private fun SkeletonCard(brush: Brush, index: Int, showButton: Boolean) {
    Column(Modifier.fillMaxWidth().insetGroupItem(index, SKELETON_CARDS)) {
        if (index > 0) InsetSeparator(startIndent = SKELETON_SEPARATOR_INDENT)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.base, vertical = Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(SKELETON_TILE).background(brush, AppIconShape))
            Column(
                Modifier.weight(1f).padding(start = Spacing.md),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                Box(Modifier.fillMaxWidth(0.55f).height(14.dp).background(brush, MaterialTheme.shapes.small))
                Box(Modifier.fillMaxWidth(0.8f).height(12.dp).background(brush, MaterialTheme.shapes.small))
            }
            if (showButton) {
                Box(Modifier.size(SKELETON_BUTTON_WIDTH, SKELETON_BUTTON_HEIGHT).background(brush, PillShape))
            }
        }
    }
}

private val SKELETON_TILE = 52.dp
private val SKELETON_BUTTON_WIDTH = 68.dp
private val SKELETON_BUTTON_HEIGHT = 30.dp

/** Row inset + tile + gap: where the text starts, so the separator lines up with it (spec §2). */
private val SKELETON_SEPARATOR_INDENT = Spacing.base + SKELETON_TILE + Spacing.md

private const val SKELETON_CARDS = 4

/** Gradient travel in px; half of it is the highlight band's width. */
private const val SKELETON_SWEEP = 1200f

@Preview(name = "Skeleton, light", showBackground = true, widthDp = 360)
@Composable
private fun SuperinSkeletonPreviewLight() = SuperinSkeletonPreview(darkTheme = false)

@Preview(name = "Skeleton, dark", showBackground = true, widthDp = 360, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun SuperinSkeletonPreviewDark() = SuperinSkeletonPreview(darkTheme = true)

@Composable
private fun SuperinSkeletonPreview(darkTheme: Boolean) {
    SuperinTheme(darkTheme = darkTheme) {
        // animate off so the still frame is deterministic.
        Surface(color = SuperinTheme.colors.groupedBackground) { SuperinSkeleton(animate = false) }
    }
}
