package com.superin.app.chat

import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.superin.app.R
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.AppGlyph
import com.superin.platform.sdk.ui.accentOf
import com.superin.platform.sdk.ui.appIconOf
import com.superin.platform.sdk.ui.colors
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.R as SdkR

private const val MAX_TILES = 3

/**
 * What a turn did with the apps: a "Used Reminders · Todo" row that toggles one labelled
 * row per [ToolStep] (spec 2.3). Open while a call is still running or the turn has no
 * prose -- the steps are then the only account of the turn there is -- and togglable
 * otherwise. A step says what happened, never how long it took.
 */
@Composable
internal fun ToolTrace(
    steps: List<ToolStep>,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    noReplyText: Boolean,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val pinnedOpen = noReplyText || steps.any { it.ok == null }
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
            onToggle = if (pinnedOpen) null else ({ expanded = !expanded }),
        )
        AnimatedVisibility(
            visible = showSteps,
            enter = if (animate) fadeIn() + expandVertically() else EnterTransition.None,
            exit = if (animate) fadeOut() + shrinkVertically() else ExitTransition.None,
        ) {
            Column(
                Modifier.padding(bottom = Spacing.xs),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                steps.forEach { StepRow(it, bundled, apps, appIds) }
            }
        }
    }
}

/** An app's display name: the catalogue's, else its entry's title, else [subject] itself (a raw tool). */
@Composable
private fun nameOf(subject: String, bundled: Map<String, AppEntry>, apps: List<StoreAppOut>): String =
    apps.firstOrNull { it.id == subject }?.name
        ?: bundled[subject]?.let { stringResource(it.titleRes) }
        ?: subject

/**
 * A null [onToggle] means the steps are pinned open: the row is then not clickable and
 * grows no chevron, rather than offering a tap that would do nothing.
 */
@Composable
private fun AppsRow(
    subjects: List<String>,
    appIds: Collection<String>,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    showSteps: Boolean,
    animate: Boolean,
    onToggle: (() -> Unit)?,
) {
    // The whole row is the control, so it carries the state TalkBack reads.
    val state = stringResource(
        if (showSteps) R.string.chat_trace_steps_shown else R.string.chat_trace_steps_hidden,
    )
    val chevron by animateFloatAsState(
        if (showSteps) 180f else 0f,
        animationSpec = if (animate) tween() else snap(),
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
        subjects.filter { it in appIds }.take(MAX_TILES).forEach { id ->
            val accent = accentOf(id, bundled).colors()
            Box(
                Modifier.size(20.dp).background(accent.container, MaterialTheme.shapes.small),
                contentAlignment = Alignment.Center,
            ) {
                // The glyph is a 24 dp icon; scaled into the 20 dp tile rather than overflowing it.
                Box(Modifier.scale(0.7f)) {
                    AppGlyph(
                        appIconOf(id, bundled, apps.firstOrNull { it.id == id }?.icon),
                        tint = accent.onContainer,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
        Text(
            stringResource(R.string.chat_apps_used, names.joinToString(" · ")),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (onToggle != null) {
            Icon(
                painterResource(SdkR.drawable.superin_ic_expand_more),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.rotate(chevron),
            )
        }
    }
}

@Composable
private fun StepRow(
    step: ToolStep,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    appIds: Collection<String>,
) {
    val subject = appIdOfTool(step.tool, appIds) ?: step.tool
    val colors = MaterialTheme.colorScheme
    val tint = when (step.ok) {
        null -> colors.primary
        true -> colors.tertiary
        false -> colors.error
    }
    val icon = when (step.ok) {
        null -> SdkR.drawable.superin_ic_progress_activity
        true -> SdkR.drawable.superin_ic_check_circle
        false -> SdkR.drawable.superin_ic_error
    }
    val text = when (step.ok) {
        null -> stringResource(R.string.chat_status_using, nameOf(subject, bundled, apps))
        false -> stringResource(R.string.chat_step_failed, nameOf(subject, bundled, apps))
        true -> when (val label = stepLabel(step.tool, bundled, appIds)) {
            is StepLabel.Known -> stringResource(label.res)
            is StepLabel.UsedApp -> stringResource(R.string.chat_apps_used, nameOf(label.appId, bundled, apps))
            is StepLabel.Raw -> stringResource(R.string.chat_apps_used, label.tool)
        }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Icon(
            painterResource(icon),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(18.dp).spinning(step.ok == null),
        )
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = if (step.ok == false) colors.error else colors.onSurface,
        )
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

/**
 * Three dots whose alpha cycles in sequence while Superin has nothing to show yet. Still
 * dots when animators are off.
 */
@Composable
internal fun ThinkingDots(modifier: Modifier = Modifier) {
    val description = stringResource(R.string.cd_superin_thinking)
    val transition = if (ValueAnimator.areAnimatorsEnabled()) rememberInfiniteTransition(label = "dots") else null
    Row(
        modifier.heightIn(min = 24.dp).semantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        repeat(3) { i ->
            val dotAlpha = transition?.animateFloat(
                initialValue = 0.3f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    tween(450, easing = LinearEasing),
                    RepeatMode.Reverse,
                    initialStartOffset = StartOffset(i * 150),
                ),
                label = "dot$i",
            )
            Box(
                Modifier
                    .size(6.dp)
                    .graphicsLayer { alpha = dotAlpha?.value ?: 1f }
                    .background(MaterialTheme.colorScheme.onSurfaceVariant, CircleShape),
            )
        }
    }
}
