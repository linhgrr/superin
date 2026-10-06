package com.superin.platform.sdk.ui

import android.animation.ValueAnimator
import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.superin.platform.sdk.R
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.theme.AppIconShape
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.semanticsOnlyWhen

/**
 * Draws the two states a screen cannot draw better than the platform can, and hands
 * over only when there is something to hand over.
 *
 * @param content called for [ScreenState.Data] and nowhere else. That is the contract:
 *   a screen cannot render its list, or its "nothing here yet" message, while the
 *   first request is still in flight. Drawn inside a Column inside the cross-fade, so a slot
 *   may still draw several siblings (an error line over a list) and they sequence; a slot's
 *   root can no longer take a weight from the caller's own Column. The second parameter is
 *   [ScreenState.Data.error] -- the failure that arrived over this content, shown with
 *   `SuperinMessageSnackbar` -- handed to the slot because placement is the caller's.
 * @param modifier applies only to the states the platform draws -- [ScreenState.Loading]
 *   and [ScreenState.Error] -- and not to the content slot.
 * @param title the screen's large title (spec §2). Given, Loading and Error draw it above the
 *   skeleton or the retry, at the place the slot's own first-item title will stand, so the
 *   first load cross-fades with no title popping in. The slot still draws its own. A titled
 *   screen gives [modifier] a bounded height (`fillMaxSize()`), or the retry has no room under
 *   the title.
 *
 * The three states cross-fade with [Motion.fast], keyed on the state's kind: a new payload,
 * or a refresh, updates the content in place. Only the state on screen is spoken. Two
 * identical titles cross-fading dip to about 75 % opacity mid-fade; accepted -- the first-load
 * 10x motion burst on the device is the judge.
 *
 * The empty case is deliberately not here. `Data(emptyList())` is legitimately `Data`,
 * and the sentence for it belongs to the caller ("no tasks yet" is not "no apps yet").
 */
@Composable
fun <T> ScreenContent(
    state: ScreenState<T>,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    content: @Composable (T, UserMessage?) -> Unit,
) {
    AnimatedContent(
        targetState = state,
        contentKey = { it.contentKey() },
        transitionSpec = {
            fadeIn(Motion.fast()) togetherWith fadeOut(Motion.fast()) using
                SizeTransform(clip = false) { _, _ -> Motion.medium(IntSize.VisibilityThreshold) }
        },
        label = "screenContent",
    ) { shown ->
        // First in each chain, so it clears what the state's own modifiers set (the skeleton's
        // progress role among them) while it fades out.
        val spoken = Modifier.semanticsOnlyWhen(shown::class == state::class)
        when (shown) {
            // A skeleton over a spinner: the list screens all load into the same row shape.
            is ScreenState.Loading -> if (title == null) {
                SuperinSkeleton(spoken.then(modifier))
            } else {
                Column(spoken.then(modifier)) {
                    LargeTitle(title)
                    SuperinSkeleton()
                }
            }
            is ScreenState.Error -> if (title == null) {
                SuperinErrorRetry(shown.message, onRetry, spoken.then(modifier))
            } else {
                Column(spoken.then(modifier)) {
                    LargeTitle(title)
                    SuperinErrorRetry(shown.message, onRetry, Modifier.fillMaxWidth().weight(1f))
                }
            }
            is ScreenState.Data -> Column(spoken) { content(shown.value, shown.error) }
        }
    }
}

/**
 * [ScreenContent]'s cross-fade key: one fixed value per kind, so a new payload updates in place.
 * Not `it::class`: AnimatedContent keys each child's composition on it, and a KClass hashes by
 * identity, so a saveable in the slot (a list's scroll) would miss its saved value after process death.
 */
internal fun ScreenState<*>.contentKey(): Int = when (this) {
    ScreenState.Loading -> 0
    is ScreenState.Data -> 1
    is ScreenState.Error -> 2
}

/**
 * The list-loading placeholder: ~4 cards in the Store/Apps/history row shape, each with a
 * shimmer sweeping across it, so the wait reads as "a list is loading here".
 *
 * @param animate off renders the still frame -- for previews, tests, and a system with
 *   "remove animations" on, which is the default. [ValueAnimator.areAnimatorsEnabled] is
 *   the same signal the platform's own animators honour, available since the module's
 *   `minSdk 26` -- and in inspection mode (previews, screenshot tests), so a recorded frame
 *   is the still one (carry 17).
 *
 * A11y: a `CircularProgressIndicator` announces a loading state, and a skeleton must not
 * drop that. `clearAndSetSemantics` collapses the decorative bars into one node carrying
 * an indeterminate progress role plus a "Loading" description, so TalkBack announces the
 * wait once rather than walking every placeholder.
 */
@Composable
fun SuperinSkeleton(
    modifier: Modifier = Modifier,
    animate: Boolean = ValueAnimator.areAnimatorsEnabled() && !LocalInspectionMode.current,
) {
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

/** Carry 1 and 17: a plugin's first load, the title over a still skeleton -- a golden must not catch a sweep. */
@Preview(name = "Screen content, titled loading, light", showBackground = true, widthDp = 360, heightDp = 480)
@Composable
private fun TitledLoadingLight() = TitledLoadingPreview(darkTheme = false)

@Preview(
    name = "Screen content, titled loading, dark",
    showBackground = true,
    widthDp = 360,
    heightDp = 480,
    uiMode = UI_MODE_NIGHT_YES,
)
@Composable
private fun TitledLoadingDark() = TitledLoadingPreview(darkTheme = true)

@Composable
private fun TitledLoadingPreview(darkTheme: Boolean) {
    // Set here as well, so the frame is still whatever the screenshot harness provides.
    CompositionLocalProvider(LocalInspectionMode provides true) {
        SuperinTheme(darkTheme = darkTheme) {
            Surface(color = SuperinTheme.colors.groupedBackground) {
                ScreenContent<String>(
                    ScreenState.Loading,
                    onRetry = {},
                    modifier = Modifier.fillMaxSize(),
                    title = "Todo", // noqa: i18n
                ) { _, _ -> }
            }
        }
    }
}
