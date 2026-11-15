package com.superin.platform.sdk.ui

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.superin.platform.sdk.R
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.animatedColor
import com.superin.platform.sdk.ui.theme.semanticsOnlyWhen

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
            style = MaterialTheme.typography.headlineSmall,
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

/**
 * A group's label above an inset group (spec §4): an uppercase footnote in label2, announced as a
 * heading in the caller's own case -- a screen reader can spell an all-caps word letter by letter.
 *
 * Its frame is the kit's: a full-width parent, the one [InsetGroup] and [insetGroupItem] assume.
 * The 32 dp start (the group's 16 dp margin plus a [SettingsRow]'s 16 dp padding) lines it up with
 * the text of the rows it labels.
 */
@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    val locale = LocalConfiguration.current.locales[0]
    Text(
        text.uppercase(locale),
        modifier
            .padding(start = Spacing.screenMargin + Spacing.base, top = Spacing.lg, bottom = Spacing.sm)
            // Replaces the Text's own (uppercased) semantics: same node, cleared from here inward.
            .clearAndSetSemantics {
                heading()
                this.text = AnnotatedString(text)
            },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * A settings line (spec §4 Profile), the whole row one 48 dp button, padded 16 dp each side. It is
 * meant to sit inside a full-width [InsetGroup] frame, where its text lines up with the
 * [SectionHeader] above that group. [value] trails in label2 ("Light", "System default") and takes
 * at most half the row; [chevron] marks a row that opens something.
 */
@Composable
fun SettingsRow(
    headline: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    headlineColor: Color = Color.Unspecified,
    value: String? = null,
    chevron: Boolean = false,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = Spacing.base, vertical = Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Column(Modifier.weight(1f)) {
            Text(headline, style = MaterialTheme.typography.bodyLarge, color = headlineColor)
            if (supporting != null) {
                Text(
                    supporting,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (value != null) {
            // A pick cross-fades "Light" to "Dark"; only the current value is spoken with the row.
            AnimatedContent(
                value,
                // At most half the row, measured before the headline takes the rest. A weight would split
                // the row in two and leave the value's unused half as a gap, so it would not sit trailing.
                Modifier.layout { measurable, constraints ->
                    val cap = if (constraints.hasBoundedWidth) constraints.maxWidth / 2 else Constraints.Infinity
                    val text = measurable.measure(constraints.copy(maxWidth = cap))
                    layout(text.width, text.height) { text.placeRelative(0, 0) }
                },
                transitionSpec = {
                    fadeIn(Motion.fast()) togetherWith fadeOut(Motion.fast()) using
                        SizeTransform { _, _ -> Motion.medium(IntSize.VisibilityThreshold) }
                },
                contentAlignment = Alignment.CenterEnd,
                label = "settingsValue",
            ) { shown ->
                Text(
                    shown,
                    Modifier.semanticsOnlyWhen(shown == value),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                )
            }
        }
        if (chevron) {
            Icon(
                painterResource(R.drawable.superin_ic_chevron_right),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(ChevronSize),
            )
        }
    }
}

private val ChevronSize = 20.dp

/**
 * Flat raised content: card fill on the grouped background, 24 dp corners, no border, no shadow (spec §2).
 * [enabled] only matters with an [onClick]: a busy card keeps its click node but is disabled.
 */
@Composable
fun RaisedCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    containerColor: Color = SuperinTheme.colors.card,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = CardDefaults.cardColors(containerColor = containerColor)
    val elevation = CardDefaults.cardElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp, 0.dp)
    if (onClick == null) {
        Card(modifier, shape = MaterialTheme.shapes.large, colors = colors, elevation = elevation, content = content)
    } else {
        Card(
            onClick,
            modifier,
            enabled,
            shape = MaterialTheme.shapes.large,
            colors = colors,
            elevation = elevation,
            content = content,
        )
    }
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
    // Neutral reads `label`, not label2: label2 on grayFill is 4.13:1, under AA.
    val colors = SuperinTheme.colors
    val (container, content) = when (tone) {
        StatusTone.Neutral -> colors.grayFill to colors.label
        StatusTone.Positive -> colors.tintSoft to colors.tint
        StatusTone.Attention -> colors.redSoft to colors.red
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

/**
 * A chip as spec §4 draws it: a capsule (shapes.small) with a gray fill, tint-soft with tint text
 * when selected, and no outline. The two colours ease rather than snap. M3's FilterChip underneath
 * keeps its selected semantics and its leading icon slot; the 48 dp touch target is added here.
 * The 48 dp layout box keeps wrapped rows apart; a FlowRow may add `Spacing.xs`.
 * Multi-select by default (FilterChip: a toggle). With [singleChoice] it reads as a radio button: one
 * category, aisle, currency or tag of several. Put `selectableGroup()` on the row that holds them.
 * With [enabled] false it takes no tap and its text eases to M3's disabled alpha, keeping its selection.
 */
@Composable
fun CapsuleChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null,
    singleChoice: Boolean = false,
    enabled: Boolean = true,
) {
    val c = SuperinTheme.colors
    val container = animatedColor(if (selected) c.tintSoft else c.grayFill, "chipContainer")
    val ink = if (selected) c.tint else c.label
    val content = animatedColor(if (enabled) ink else ink.copy(alpha = DISABLED_ALPHA), "chipContent")
    FilterChip(
        selected = selected,
        onClick = onClick,
        enabled = enabled,
        label = { Text(label, maxLines = 1) },
        // Set outside FilterChip's own role, so it wins: one choice of several is a radio, not a toggle.
        modifier = modifier
            .then(if (singleChoice) Modifier.semantics { role = Role.RadioButton } else Modifier)
            .minimumInteractiveComponentSize(),
        leadingIcon = leadingIcon,
        // Every state holds the one eased colour, so FilterChip's own selected and enabled switches change nothing.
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
        border = null,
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
        color = SuperinTheme.colors.card,
    ) {
        Column(Modifier.padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            leading?.invoke()
            Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Preview(name = "Components, light", widthDp = 360, heightDp = 640, showBackground = true)
@Composable
private fun ComponentsLight() = ComponentsPreview()

@Preview(name = "Components, dark", widthDp = 360, heightDp = 640, showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun ComponentsDark() = ComponentsPreview()

@Composable
private fun ComponentsPreview() {
    SuperinTheme {
        // Surface, not a bare background: it also sets the content colour the text reads.
        Surface(color = SuperinTheme.colors.groupedBackground) {
            Column(Modifier.padding(Spacing.sm)) {
                IllustratedState(MascotPose.Rest, "Nothing yet", body = "Ask Superin to do something")
                SectionHeader("Today")
                SuggestionCard("Plan my day tomorrow", onClick = {})
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    StatusPill("Not installed", StatusTone.Neutral)
                    StatusPill("Active", StatusTone.Positive)
                    StatusPill("Premium ended", StatusTone.Attention)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    CapsuleChip(selected = true, onClick = {}, label = "Food") // noqa: i18n
                    CapsuleChip(selected = false, onClick = {}, label = "Bills") // noqa: i18n
                }
                InsetGroup {
                    SettingsRow("Appearance", onClick = {}, value = "Light", chevron = true) // noqa: i18n
                    InsetSeparator()
                    SettingsRow("Sign out", onClick = {}, headlineColor = MaterialTheme.colorScheme.error) // noqa: i18n
                }
            }
        }
    }
}
