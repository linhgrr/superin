package com.superin.app.chat

import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.superin.app.AppTile
import com.superin.app.R
import com.superin.app.doneStepText
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.AgentAvatar
import com.superin.platform.sdk.ui.AppIcon
import com.superin.platform.sdk.ui.AppTile
import com.superin.platform.sdk.ui.colors
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.R as SdkR

private const val MAX_TILES = 3

/** The avatar that opens every turn: alone, or leading the trace row. */
internal val TraceAvatarSize: Dp = 22.dp
private val TraceChipSize: Dp = 18.dp
private val TraceChevronSize: Dp = 16.dp

/**
 * What a turn did with the apps: a "Used Reminders · Todo" row that toggles one labelled
 * row per [ToolStep] (spec §3). Open while a call is still running or the turn has no
 * prose -- the steps are then the only account of the turn there is -- and togglable
 * otherwise. A step says what happened, never how long it took.
 */
@Composable
internal fun ToolTrace(
    steps: List<ToolStep>,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    noReplyText: Boolean,
    avatarThinking: Boolean,
    // The question these steps waited on was answered or passed: waiting steps read "Asked you".
    asked: Boolean = false,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    // A waiting step is settled: only a running one keeps the steps pinned open.
    val pinnedOpen = noReplyText || steps.any { it.ok == null && !it.waiting }
    val showSteps = pinnedOpen || expanded
    val animate = ValueAnimator.areAnimatorsEnabled()
    val appIds = bundled.keys + apps.map { it.id }

    // No spacedBy: AnimatedVisibility keeps a zero-size node while hidden, and an
    // arrangement would still charge a gap for it.
    Column {
        AppsRow(
            subjects = appsUsed(steps, appIds),
            appIds = appIds,
            bundled = bundled,
            apps = apps,
            showSteps = showSteps,
            animate = animate,
            avatarThinking = avatarThinking,
            onToggle = if (pinnedOpen) null else ({ expanded = !expanded }),
        )
        AnimatedVisibility(
            visible = showSteps,
            enter = if (animate) Motion.rowEnter else EnterTransition.None,
            exit = if (animate) Motion.rowExit else ExitTransition.None,
        ) {
            Column(
                Modifier.padding(bottom = Spacing.xs),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                steps.forEach { StepRow(it, bundled, apps, appIds, asked) }
            }
        }
    }
}

/** An app's display name, else [subject] itself (a raw tool). */
@Composable
internal fun nameOf(subject: String, bundled: Map<String, AppEntry>, apps: List<StoreAppOut>): String =
    appLabel(subject, bundled, apps) ?: subject

/**
 * The turn's opening row (spec §3): Superin's avatar, the chips of the apps it used, then "Used
 * Reminders · Todo ›". A null [onToggle] means the steps are pinned open: the row is then not
 * clickable and grows no chevron, rather than offering a tap that would do nothing.
 */
@Composable
private fun AppsRow(
    subjects: List<String>,
    appIds: Collection<String>,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    showSteps: Boolean,
    animate: Boolean,
    avatarThinking: Boolean,
    onToggle: (() -> Unit)?,
) {
    // The whole row is the control, so it carries the state TalkBack reads.
    val state = stringResource(
        if (showSteps) R.string.chat_trace_steps_shown else R.string.chat_trace_steps_hidden,
    )
    val chevron by animateFloatAsState(
        if (showSteps) 90f else 0f,
        animationSpec = if (animate) Motion.fast() else snap(),
        label = "trace-chevron",
    )
    val names = subjects.map { nameOf(it, bundled, apps) }
    Row(
        Modifier
            .fillMaxWidth()
            .then(
                if (onToggle == null) {
                    Modifier
                } else {
                    Modifier.clickable(role = Role.Button, onClick = onToggle).semantics { stateDescription = state }
                },
            )
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        // Its default description, Superin, is TalkBack's speaker attribution for the turn.
        AgentAvatar(thinking = avatarThinking, size = TraceAvatarSize)
        subjects.filter { it in appIds || it == TRASH_SUBJECT }.take(MAX_TILES).forEach { id ->
            if (id == TRASH_SUBJECT) {
                // No app owns the trash: the standard delete glyph on the default accent an unbundled app wears.
                AppTile(AppIcon.Drawable(SdkR.drawable.superin_ic_delete), AppAccent.Iris, TraceChipSize)
            } else {
                AppTile(id, bundled, apps, TraceChipSize)
            }
        }
        Text(
            stringResource(R.string.chat_apps_used, names.joinToString(" · ")),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (onToggle != null) {
            Icon(
                painterResource(SdkR.drawable.superin_ic_chevron_right),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(TraceChevronSize).rotate(chevron),
            )
        }
    }
}

/** How a step reads. A miss still streaming is Running: the model may correct it (tool contract v2 §1.3). */
private enum class StepLook { Running, Done, Failed, Waiting, Asked }

private fun ToolStep.look(asked: Boolean): StepLook = when {
    waiting -> if (asked) StepLook.Asked else StepLook.Waiting
    ok == null -> StepLook.Running
    ok == true -> StepLook.Done
    else -> StepLook.Failed
}

@Composable
private fun StepRow(
    step: ToolStep,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    appIds: Collection<String>,
    asked: Boolean,
) {
    val subject = appIdOfTool(step.tool, appIds) ?: step.tool
    val colors = MaterialTheme.colorScheme
    // Keyed on the look: running, done, failed and waiting cross-fade as a unit (icon, tint and words), like the
    // web trace. A miss adopted back to running stays Running, so it is no change at all.
    Crossfade(targetState = step.look(asked), animationSpec = Motion.fast(), label = "step-outcome") { look ->
        val tint = when (look) {
            StepLook.Running -> colors.primary
            StepLook.Done -> colors.tertiary
            StepLook.Failed -> colors.error
            // Waiting is neutral: no error colour (chat-ask spec §2).
            StepLook.Waiting, StepLook.Asked -> colors.onSurfaceVariant
        }
        val icon = when (look) {
            StepLook.Running -> SdkR.drawable.superin_ic_progress_activity
            StepLook.Done -> SdkR.drawable.superin_ic_check_circle
            StepLook.Failed -> SdkR.drawable.superin_ic_error
            StepLook.Waiting -> SdkR.drawable.superin_ic_hourglass_empty
            StepLook.Asked -> SdkR.drawable.superin_ic_chat
        }
        val text = when (look) {
            StepLook.Running -> usingText(step.tool, bundled, apps)
            StepLook.Done -> doneStepText(step.tool, bundled, apps)
            StepLook.Failed -> stringResource(R.string.chat_step_failed, nameOf(subject, bundled, apps))
            StepLook.Waiting -> stringResource(R.string.chat_step_waiting, nameOf(subject, bundled, apps))
            StepLook.Asked -> stringResource(R.string.chat_step_asked, nameOf(subject, bundled, apps))
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Icon(
                painterResource(icon),
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(18.dp).spinning(look == StepLook.Running),
            )
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                color = if (look == StepLook.Failed) colors.error else colors.onSurface,
            )
        }
    }
}

/**
 * Turns the icon while [spinning], and leaves it still when it is not or when animators
 * are off (reduced motion): the transition is only remembered inside the taken branch.
 */
@Composable
private fun Modifier.spinning(spinning: Boolean): Modifier {
    if (!spinning || !ValueAnimator.areAnimatorsEnabled()) return this
    val transition = rememberInfiniteTransition(label = "tool-spin")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1_000, easing = LinearEasing)),
        label = "tool-angle",
    )
    return graphicsLayer { rotationZ = angle }
}
