package com.superin.app.chat

import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.superin.app.R
import com.superin.platform.sdk.generated.ChatAsk
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.animatedColor
import kotlinx.coroutines.delay
import com.superin.platform.sdk.R as SdkR

/** Milliseconds between one chip's entrance and the next (ChatAskChips.tsx STAGGER). */
private const val STAGGER_MS = 40L

/** Where a chip's entrance starts: a touch small, and clear. */
private const val ENTER_SCALE = 0.9f

/** A chip that takes no taps reads at the platform's disabled alpha, unless it is the answer the user gave. */
private const val DISABLED_ALPHA = 0.38f

/**
 * An ask's options under its reply (chat-ask spec §4.1; ChatAskChips.tsx): a wrapping row of chips with "Other…"
 * last, and for a multi ask a Send button that comes in once something is picked. [state] comes from the
 * transcript ([askStates]): an answered ask shows its picks selected, and an answered or closed one takes no taps.
 * [enabled] is false while a turn streams.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AskChips(
    ask: ChatAsk,
    state: AskState,
    enabled: Boolean,
    onAnswer: (labels: List<String>, values: List<String>) -> Unit,
    onOther: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val multi = ask.multi == true
    // A multi ask's picks, kept across rotation; keyed on the ask, so another question starts empty.
    var picked by rememberSaveable(ask) { mutableStateOf(emptyList<String>()) }
    val open = state == AskState.Open
    val active = open && enabled
    val chosen = when (state) {
        is AskState.Answered -> state.values
        AskState.Open -> picked
        AskState.Closed -> emptyList()
    }
    val animate = ValueAnimator.areAnimatorsEnabled()
    // Played once per ask: the transcript's LazyColumn saves this as the row scrolls away, so an open ask scrolled
    // back into view draws at rest instead of staggering in again.
    var entered by rememberSaveable(ask) { mutableStateOf(false) }
    // Only an open ask arriving plays the entrance; an answered or closed one in history draws at rest.
    val entering = open && animate && !entered
    // Each chip reads `entering` once, when it first composes, so marking it now leaves this entrance to run.
    LaunchedEffect(ask) { entered = true }
    // No spacedBy: the hidden Send button keeps a zero-size node, and an arrangement would charge a gap for it.
    // The Send button grows the column below the chips, so the chips themselves never move or squash.
    Column(modifier) {
        FlowRow(
            Modifier.semantics {
                contentDescription = ask.question
                isTraversalGroup = true
            },
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            ask.options.forEachIndexed { i, option ->
                // By position: nothing promises an ask's values are unique.
                key(i) {
                    AskChip(
                        label = option.label,
                        index = i,
                        toggle = true,
                        selected = option.value in chosen,
                        destructive = option.destructive == true,
                        active = active,
                        entering = entering,
                        animate = animate,
                        onClick = {
                            if (!multi) {
                                onAnswer(listOf(option.label), listOf(option.value))
                            } else {
                                picked = if (option.value in picked) picked - option.value else picked + option.value
                            }
                        },
                    )
                }
            }
            AskChip(
                label = stringResource(R.string.chat_ask_other),
                index = ask.options.size,
                toggle = false,
                selected = false,
                destructive = false,
                active = active,
                entering = entering,
                animate = animate,
                onClick = onOther,
            )
        }
        AnimatedVisibility(
            visible = multi && active && picked.isNotEmpty(),
            enter = if (animate) Motion.rowEnter else EnterTransition.None,
            exit = if (animate) Motion.rowExit else ExitTransition.None,
        ) {
            // M3's Button is a 40 dp pill inside its own 48 dp touch target.
            Button(
                onClick = {
                    // In the ask's order, whatever order the taps came in.
                    val sent = ask.options.filter { it.value in picked }
                    onAnswer(sent.map { it.label }, sent.map { it.value })
                },
            ) {
                Text(stringResource(R.string.chat_ask_send))
            }
        }
    }
}

/**
 * One chip. An option ([toggle]) is a FilterChip that announces whether it is picked; "Other…" is a plain
 * SuggestionChip, since it only hands over to the composer and has no picked state. A destructive option is
 * outlined and labelled in red, never filled: no accidental emphasis (spec §4.1). Selection and disabling ease
 * through [animatedColor]; the check slides in as the pill grows by its width, so the label never jumps; the
 * entrance is a short staggered fade and scale, played only while [entering] and still when animators are off.
 */
@Composable
private fun AskChip(
    label: String,
    index: Int,
    toggle: Boolean,
    selected: Boolean,
    destructive: Boolean,
    active: Boolean,
    entering: Boolean,
    animate: Boolean,
    onClick: () -> Unit,
) {
    val c = SuperinTheme.colors
    val dimmed = !active && !selected
    val shown = when {
        destructive -> c.red
        selected -> c.tint
        else -> c.label
    }
    val content = animatedColor(shown.dimmedIf(dimmed), "askChipContent")
    val fill = when {
        destructive -> Color.Transparent
        selected -> c.tintSoft
        else -> c.grayFill
    }
    val container = animatedColor(fill.dimmedIf(dimmed), "askChipContainer")
    val entrance = remember { Animatable(if (entering) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (entrance.value < 1f) {
            delay(index * STAGGER_MS)
            entrance.animateTo(1f, Motion.fast())
        }
    }
    val chipModifier = Modifier
        .minimumInteractiveComponentSize()
        .graphicsLayer {
            alpha = entrance.value
            val scale = ENTER_SCALE + (1f - ENTER_SCALE) * entrance.value
            scaleX = scale
            scaleY = scale
        }
    // Unbounded lines: a long label wraps inside the pill rather than running off a narrow screen.
    val text: @Composable () -> Unit = { Text(label, Modifier.padding(vertical = Spacing.xs)) }
    val border = if (destructive) BorderStroke(1.dp, content) else null
    if (toggle) {
        FilterChip(
            selected = selected,
            onClick = onClick,
            enabled = active,
            label = text,
            // Set outside FilterChip's own role, so it wins: a tap answers, it does not toggle a setting.
            modifier = Modifier.semantics { role = Role.Button }.then(chipModifier),
            // Always there, so the pill keeps one padding; the check grows its width in and out.
            leadingIcon = {
                AnimatedVisibility(
                    visible = selected,
                    enter = if (animate) checkEnter else EnterTransition.None,
                    exit = if (animate) checkExit else ExitTransition.None,
                ) {
                    Icon(
                        painterResource(SdkR.drawable.superin_ic_check),
                        contentDescription = null,
                        modifier = Modifier.size(FilterChipDefaults.IconSize),
                    )
                }
            },
            // Every state holds the one eased colour: FilterChip's own selected and disabled switches change nothing.
            colors = FilterChipDefaults.filterChipColors(
                containerColor = container,
                labelColor = content,
                iconColor = content,
                selectedContainerColor = container,
                selectedLabelColor = content,
                selectedLeadingIconColor = content,
                disabledContainerColor = container,
                disabledLabelColor = content,
                disabledLeadingIconColor = content,
                disabledSelectedContainerColor = container,
            ),
            border = border,
        )
    } else {
        SuggestionChip(
            onClick = onClick,
            label = text,
            modifier = chipModifier,
            enabled = active,
            colors = SuggestionChipDefaults.suggestionChipColors(
                containerColor = container,
                labelColor = content,
                disabledContainerColor = container,
                disabledLabelColor = content,
            ),
            border = border,
        )
    }
}

/** A chip that takes no taps fades its pill and label to the disabled alpha; the answer given stays full. */
private fun Color.dimmedIf(dimmed: Boolean): Color = if (dimmed) copy(alpha = alpha * DISABLED_ALPHA) else this

/** The selected check: it fades in while the pill grows by its width. */
private val checkEnter: EnterTransition
    get() = fadeIn(Motion.fast()) + expandHorizontally(Motion.medium(IntSize.VisibilityThreshold))

private val checkExit: ExitTransition
    get() = fadeOut(Motion.fast()) + shrinkHorizontally(Motion.medium(IntSize.VisibilityThreshold))
