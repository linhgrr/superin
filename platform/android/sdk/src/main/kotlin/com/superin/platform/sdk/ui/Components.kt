package com.superin.platform.sdk.ui

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme

/**
 * The shared empty / first-run / full-screen-error layout: mascot, title, optional body and action.
 *
 * [artSize] defaults to 120 dp and should not exceed it: the listen, rest, happy and present art
 * is only 345-392 px, so a larger hero upscales visibly on xxxhdpi.
 */
@Composable
fun IllustratedState(
    pose: MascotPose,
    title: String,
    modifier: Modifier = Modifier,
    body: String? = null,
    artSize: Dp = 120.dp,
    action: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier.fillMaxWidth().padding(Spacing.screenMargin),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        MascotArt(pose, Modifier.size(artSize))
        Text(
            title,
            Modifier.padding(top = Spacing.base),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        if (body != null) {
            Text(
                body,
                Modifier.padding(top = Spacing.sm),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (action != null) Column(Modifier.padding(top = Spacing.base)) { action() }
    }
}

/** A small group label in a list; announced as a heading. */
@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.padding(top = Spacing.base, bottom = Spacing.sm).semantics { heading() },
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** How loudly a [StatusPill] speaks: a quiet fact, a good state, or something that needs the user. */
enum class StatusTone { Neutral, Positive, Attention }

/**
 * A small capsule naming a state. Three uses: [StatusTone.Neutral] for a plain fact
 * ("Not installed"), [StatusTone.Positive] for a good or earned state ("Active", "Premium"),
 * [StatusTone.Attention] for one the user should act on ("Premium ended").
 */
@Composable
fun StatusPill(text: String, tone: StatusTone, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val (container, content) = when (tone) {
        StatusTone.Neutral -> scheme.surfaceContainerHigh to scheme.onSurfaceVariant
        StatusTone.Positive -> scheme.tertiaryFixed to scheme.onTertiaryFixed
        StatusTone.Attention -> scheme.errorContainer to scheme.onErrorContainer
    }
    Text(
        text,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        style = MaterialTheme.typography.labelSmall,
        color = content,
        modifier = modifier
            .background(container, PillShape)
            .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
    )
}

/** One tappable prompt card with an optional leading glyph; a single button to accessibility. */
@Composable
fun SuggestionCard(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
) {
    // Surface(onClick) clips the ripple to the rounded shape and publishes Role.Button itself.
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 88.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            leading?.invoke()
            Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Preview(name = "Components, light", showBackground = true)
@Composable
private fun ComponentsLight() = ComponentsPreview()

@Preview(name = "Components, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun ComponentsDark() = ComponentsPreview()

@Composable
private fun ComponentsPreview() {
    SuperinTheme {
        Column(Modifier.background(MaterialTheme.colorScheme.surface).padding(Spacing.sm)) {
            IllustratedState(MascotPose.Rest, "Nothing yet", body = "Ask Superin to do something")
            SectionHeader("Today")
            SuggestionCard("Plan my day tomorrow", onClick = {})
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                StatusPill("Not installed", StatusTone.Neutral)
                StatusPill("Active", StatusTone.Positive)
                StatusPill("Premium ended", StatusTone.Attention)
            }
        }
    }
}
