package com.superin.platform.sdk.ui

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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

/**
 * A result card in chat (spec §3): which app, what happened, the thing itself, and at most two
 * actions. Plugins build their [com.superin.platform.sdk.AppEntry.ChatCard] on this so every
 * app's result reads alike.
 *
 * @param event what the agent did ("Reminder set"), after the app name with a check; null for none.
 * @param onClick the whole card, when the thing it shows can be opened; null leaves it inert.
 * @param actions the footer: at most two `TextButton`/`FilledTonalButton`s (each 48 dp tall).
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
                )
                // The event sits at the row's end; both texts ellipsize rather than push it off.
                Spacer(Modifier.weight(1f))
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
        actions = onOpen?.let { open ->
            {
                FilledTonalButton(onClick = open, shape = PillShape, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.superin_action_open))
                }
            }
        },
    ) {
        Text(card.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        card.subtitle?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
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
                TextButton(onClick = {}, modifier = Modifier.heightIn(min = 48.dp)) { Text("Undo") } // noqa: i18n
                FilledTonalButton(onClick = {
                }, shape = PillShape, modifier = Modifier.heightIn(min = 48.dp)) { Text("Snooze") } // noqa: i18n
            }) {
                Text("Call the dentist", style = MaterialTheme.typography.titleMedium) // noqa: i18n
                Text("Tomorrow, 9:00", style = MaterialTheme.typography.bodyMedium) // noqa: i18n
            }
            val card = ChatCard(appId = "todo", title = "Buy milk", subtitle = "2 left")
            DefaultChatCard(AppIcon.Emoji("✅"), AppAccent.Green, "Todo", card, onOpen = {})
            DefaultChatCard(AppIcon.Emoji("✅"), AppAccent.Green, "Todo", card, onOpen = null)
        }
    }
}
