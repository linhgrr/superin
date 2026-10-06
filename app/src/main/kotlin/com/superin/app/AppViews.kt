package com.superin.app

import android.animation.ValueAnimator
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.superin.app.chat.StepLabel
import com.superin.app.chat.nameOf
import com.superin.app.chat.stepLabel
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.AppTile
import com.superin.platform.sdk.ui.accentOf
import com.superin.platform.sdk.ui.appIconOf
import com.superin.platform.sdk.ui.theme.Spacing

// Drawn by Chat, My apps, Activity and the intro alike, so owned by none of them: the module root
// (AGENTS.md -- a feature folder never imports another's).

/** The tile for [appId] from the catalogue and the bundled plugins. */
@Composable
internal fun AppTile(appId: String, bundled: Map<String, AppEntry>, apps: List<StoreAppOut>, size: Dp) = AppTile(
    appIconOf(appId, bundled, apps.firstOrNull { it.id == appId }?.icon),
    accentOf(appId, bundled),
    size,
)

/** A finished step's words (spec §3), shared by Chat's trace and the Activity rows: the plugin's label, else "Used <app>". */
@Composable
internal fun doneStepText(tool: String, bundled: Map<String, AppEntry>, apps: List<StoreAppOut>): String =
    when (val label = stepLabel(tool, bundled, bundled.keys + apps.map { it.id })) {
        is StepLabel.Known -> stringResource(label.res)
        is StepLabel.UsedApp -> stringResource(R.string.chat_apps_used, nameOf(label.appId, bundled, apps))
        is StepLabel.Raw -> stringResource(R.string.chat_apps_used, label.tool)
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
