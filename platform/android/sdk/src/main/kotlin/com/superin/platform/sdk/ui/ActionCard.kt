package com.superin.platform.sdk.ui

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.R
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.animatedEnabled

/**
 * A result card in chat (spec §3): which app, what happened, the thing itself, and at most two
 * actions. Plugins build their [com.superin.platform.sdk.AppEntry.ChatCard] on this so every
 * app's result reads alike.
 *
 * @param event what the agent did ("Reminder set"), after the app name with a check; null for none.
 * @param onClick the whole card, when the thing it shows can be opened; null leaves it inert.
 * @param actions the footer: at most two [CardAction]s -- tinted, or red-soft for a destructive one.
 */
@Composable
fun ActionCard(
    icon: AppIcon,
    accent: AppAccent,
    appName: String,
    event: String?,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = MaterialTheme.shapes.large
    val label2 = SuperinTheme.colors.label2
    val colors = CardDefaults.cardColors(containerColor = SuperinTheme.colors.card)
    val body: @Composable ColumnScope.() -> Unit = {
        Column(
            Modifier.padding(horizontal = Spacing.base, vertical = Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                AppTile(icon, accent, HEADER_TILE)
                Text(
                    appName,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = label2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    // Takes the slack, so only the name ellipsizes and the event stays at the end.
                    modifier = Modifier.weight(1f),
                )
                if (event != null) {
                    Icon(
                        painterResource(R.drawable.superin_ic_check),
                        contentDescription = null,
                        modifier = Modifier.size(EVENT_CHECK),
                        tint = label2,
                    )
                    Text(
                        event,
                        style = MaterialTheme.typography.labelMedium,
                        color = label2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            content()
            if (actions != null) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                    content = actions,
                )
            }
        }
    }
    if (onClick != null) {
        Card(
            onClick = onClick,
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            colors = colors,
            content = body,
        )
    } else {
        Card(
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            colors = colors,
            content = body,
        )
    }
}

private val HEADER_TILE = 26.dp
private val EVENT_CHECK = 14.dp

/**
 * Today's card on the new scaffold: the title, the subtitle when there is one, and Open. What
 * an app gets until it draws its own ([com.superin.platform.sdk.AppEntry.ChatCard]), and what a
 * card from an app this build does not bundle gets, with no Open since there is nowhere to go.
 */
@Composable
fun DefaultChatCard(icon: AppIcon, accent: AppAccent, appName: String, card: ChatCard, onOpen: (() -> Unit)?) {
    ActionCard(
        icon = icon,
        accent = accent,
        appName = appName,
        event = null,
        onClick = onOpen,
        actions = onOpen?.let { open -> { CardAction(stringResource(R.string.superin_action_open), open) } },
    ) {
        Text(card.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        card.subtitle?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * A chat card's footer action (spec §3 Cards): a tinted capsule ("Edit", "Open"), or with
 * [destructive] a red-soft one ("Delete"). [ActionCard]'s footer right-aligns them. M3 gives the
 * button its 48 dp touch height; enabling or disabling it eases its colours.
 */
@Composable
fun CardAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
) {
    val c = SuperinTheme.colors
    val colors = if (destructive) {
        ButtonDefaults.filledTonalButtonColors(containerColor = c.redSoft, contentColor = c.red)
    } else {
        ButtonDefaults.filledTonalButtonColors()
    }
    FilledTonalButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = PillShape,
        colors = colors.animatedEnabled(enabled),
    ) { Text(label) }
}

@Preview(name = "Action cards, light", showBackground = true)
@Composable
private fun ActionCardsLight() = ActionCardsPreview()

@Preview(name = "Action cards, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun ActionCardsDark() = ActionCardsPreview()

@Composable
private fun ActionCardsPreview() {
    SuperinTheme {
        Column(Modifier.padding(Spacing.base), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            ActionCard(AppIcon.Emoji("⏰"), AppAccent.Teal, "Reminders", event = "Reminder set", onClick = {
            }, actions = {
                CardAction("Edit", onClick = {}) // noqa: i18n
                CardAction("Delete", onClick = {}, destructive = true) // noqa: i18n
            }) {
                Text("Call the dentist", style = MaterialTheme.typography.titleLarge) // noqa: i18n
                Text("Tomorrow, 9:00", style = MaterialTheme.typography.bodyMedium) // noqa: i18n
            }
            val card = ChatCard(appId = "todo", title = "Buy milk", subtitle = "2 left")
            DefaultChatCard(AppIcon.Emoji("✅"), AppAccent.Green, "Todo", card, onOpen = {})
            DefaultChatCard(AppIcon.Emoji("✅"), AppAccent.Green, "Todo", card, onOpen = null)
        }
    }
}
