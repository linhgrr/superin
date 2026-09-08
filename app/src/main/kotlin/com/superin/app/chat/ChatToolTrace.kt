package com.superin.app.chat

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.superin.app.R
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing

/**
 * Turns the icon it is applied to while [spinning], and leaves it still when it is not.
 *
 * The `if` is what stops a resolved trace animating forever: the transition is only
 * remembered inside the taken branch, so it is discarded — not merely ignored — the moment
 * the last call comes back.
 */
@Composable
private fun Modifier.spinning(spinning: Boolean): Modifier {
    if (!spinning) return this
    val transition = rememberInfiniteTransition(label = "tool-spin")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1_000, easing = LinearEasing)),
        label = "tool-angle",
    )
    return graphicsLayer { rotationZ = angle }
}

/** The tool-call trace: a header naming the app, then one row per [ToolStep] in stream order. */
@Composable
internal fun ToolTraceCard(steps: List<ToolStep>, apps: List<StoreAppOut>, noReplyText: Boolean) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    // Both facts the data states, never a guess at intent: a call still running (the
    // spinner is the whole reason to show a trace live), and a bubble with no prose.
    val pinnedOpen = noReplyText || steps.any { it.ok == null }
    val showSteps = pinnedOpen || expanded

    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        // No spacedBy on this Column: AnimatedVisibility keeps a zero-size node while it
        // is hidden, and an arrangement would still charge a gap for it -- leaving a
        // collapsed card padded as though something were under the header.
        Column(Modifier.padding(Spacing.md)) {
            ToolTraceHeader(
                steps = steps,
                apps = apps,
                showSteps = showSteps,
                onToggle = if (pinnedOpen) null else ({ expanded = !expanded }),
            )
            AnimatedVisibility(visible = showSteps) {
                Column(
                    Modifier.padding(top = Spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    steps.forEach { step -> ToolStepRow(step) }
                }
            }
        }
    }
}

/**
 * The one-line summary above the steps: which app was called, how long its finished
 * calls took by the client's own measurement, and -- when there is more than one -- how
 * many steps are behind it, so a collapsed trace still says how much it is holding.
 *
 * Named from the *first* step, not from every step: the header is one sentence and a turn's
 * calls in practice come from the app the request was about. [appNameForTool] falls back to
 * the raw tool name when the catalogue cannot name it, so nothing here invents a name.
 *
 * The elapsed clause is dropped entirely while [elapsedTotalMs] is null rather than rendered
 * as `0 ms` -- a zero would claim a measurement that has not been taken.
 *
 * A null [onToggle] means there is nothing to toggle, because the steps are pinned open.
 * The row is then not clickable and grows no chevron, rather than offering a tap that
 * would do nothing visible.
 */
@Composable
private fun ToolTraceHeader(
    steps: List<ToolStep>,
    apps: List<StoreAppOut>,
    showSteps: Boolean,
    onToggle: (() -> Unit)?,
) {
    val name = appNameForTool(steps.first().tool, apps)
    val elapsed = elapsedTotalMs(steps)
    // The whole row is the control, so it is the row that carries the state TalkBack
    // reads; the chevron is decorative and takes no description of its own.
    val state = stringResource(
        if (showSteps) R.string.chat_trace_steps_shown else R.string.chat_trace_steps_hidden,
    )
    val chevron by animateFloatAsState(if (showSteps) 180f else 0f, label = "trace-chevron")
    Row(
        Modifier
            .fillMaxWidth()
            .then(
                if (onToggle == null) {
                    Modifier
                } else {
                    // heightIn, not padding: this row is the affordance's touch target
                    // and has to clear 48dp on its own (§10).
                    Modifier
                        .clickable(role = Role.Button, onClick = onToggle)
                        .semantics { stateDescription = state }
                        .heightIn(min = 48.dp)
                },
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Icon(
            painterResource(com.superin.platform.sdk.R.drawable.superin_ic_sync),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.spinning(steps.any { it.ok == null }),
        )
        Text(
            if (elapsed == null) {
                stringResource(R.string.chat_trace_header_pending, name)
            } else {
                stringResource(R.string.chat_trace_header, name, elapsed)
            },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (steps.size > 1) {
            Text(
                // A plural although the guard above means English never selects `one`: the
                // `one` class covers 21, 31, ... elsewhere, so the form has to exist to translate.
                pluralStringResource(R.plurals.chat_trace_steps, steps.size, steps.size),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (onToggle != null) {
            Icon(
                painterResource(com.superin.platform.sdk.R.drawable.superin_ic_expand_more),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.rotate(chevron),
            )
        }
    }
}

@Composable
private fun ToolStepRow(step: ToolStep) {
    when (step.ok) {
        null -> Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Icon(
                painterResource(com.superin.platform.sdk.R.drawable.superin_ic_progress_activity),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.spinning(true),
            )
            // tool is the raw tool name the stream sent (e.g. "todo_add"); this
            // app has no catalogue of prose names for tools, so the identifier
            // is framed rather than prettified -- see ToolStep's own doc.
            Text(
                stringResource(R.string.chat_tool_running, step.tool),
                style = MaterialTheme.typography.bodySmall,
            )
        }

        true -> ResolvedStepRow(
            step,
            icon = com.superin.platform.sdk.R.drawable.superin_ic_check_circle,
            accent = MaterialTheme.colorScheme.tertiary,
            container = MaterialTheme.colorScheme.tertiaryFixed,
            onContainer = MaterialTheme.colorScheme.onTertiaryFixed,
            label = R.string.chat_tool_done,
        )

        false -> ResolvedStepRow(
            step,
            icon = com.superin.platform.sdk.R.drawable.superin_ic_error,
            accent = MaterialTheme.colorScheme.error,
            container = MaterialTheme.colorScheme.errorContainer,
            onContainer = MaterialTheme.colorScheme.onErrorContainer,
            label = R.string.chat_tool_failed,
        )
    }
}

/**
 * A call that finished, whichever way it went: the same row, the same fields, one
 * colour role apart.
 *
 * Written once rather than twice because the failed row had drifted into showing
 * only the word "Lỗi" -- no tool name, no timing -- which turns a dropped stream
 * mid-multi-tool-turn into a stack of identical anonymous rows. A shared body makes
 * that divergence impossible rather than merely fixed.
 *
 * [step] carries no elapsed time when the turn ended without resolving it
 * (failUnresolvedSteps), so the timing is omitted rather than invented.
 */
@Composable
private fun ResolvedStepRow(
    step: ToolStep,
    @DrawableRes icon: Int,
    accent: Color,
    container: Color,
    onContainer: Color,
    @StringRes label: Int,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(container.copy(alpha = 0.2f), MaterialTheme.shapes.small)
            .padding(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = accent)
        Text(step.tool, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        step.elapsedMs?.let { elapsed ->
            Text(
                stringResource(R.string.chat_tool_elapsed, elapsed),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            stringResource(label),
            style = MaterialTheme.typography.labelSmall,
            color = onContainer,
            modifier = Modifier
                .background(container, PillShape)
                .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
        )
    }
}
