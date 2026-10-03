package com.superin.app.chat

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.superin.app.R
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppPrompt
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.AgentAvatar
import com.superin.platform.sdk.ui.AppGlyph
import com.superin.platform.sdk.ui.AppIcon
import com.superin.platform.sdk.ui.MascotArt
import com.superin.platform.sdk.ui.MascotPose
import com.superin.platform.sdk.ui.SectionHeader
import com.superin.platform.sdk.ui.SuggestionCard
import com.superin.platform.sdk.ui.accentOf
import com.superin.platform.sdk.ui.appIconOf
import com.superin.platform.sdk.ui.colors
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import java.time.LocalDate
import java.time.LocalTime

private val CROSS_APP_PROMPTS = listOf(
    AppPrompt(R.string.chat_prompt_plan_day, sendNow = true),
    AppPrompt(R.string.chat_prompt_week, sendNow = true),
)

/** An app's rounded accent tile with its glyph at ~60% of the tile. */
@Composable
internal fun AppTile(icon: AppIcon, accent: AppAccent, size: Dp, modifier: Modifier = Modifier) {
    val colors = accent.colors()
    Box(
        modifier.size(size).background(colors.container, MaterialTheme.shapes.medium),
        contentAlignment = Alignment.Center,
    ) {
        AppGlyph(icon, colors.onContainer, MaterialTheme.typography.labelLarge, Modifier.size(size * 0.6f))
    }
}

/** The tile for [appId] from the catalogue and the bundled plugins. */
@Composable
internal fun AppTile(appId: String, bundled: Map<String, AppEntry>, apps: List<StoreAppOut>, size: Dp) = AppTile(
    appIconOf(appId, bundled, apps.firstOrNull { it.id == appId }?.icon),
    accentOf(appId, bundled),
    size,
)

/**
 * The empty conversation (spec §2.6): mascot, a time-of-day greeting, up to four suggestion
 * cards in a two-column grid, and what Superin could do with an app not installed yet.
 * [onPrompt] gets the resolved text; the caller decides whether it fills or sends.
 */
@Composable
internal fun ChatEmptyState(
    installed: List<AppEntry>?,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    pendingInstalls: Set<String>,
    givenName: String?,
    onPrompt: (text: String, sendNow: Boolean) -> Unit,
    onInstall: (appId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val part = remember { partOfDay(LocalTime.now().hour) }
    val greeting = if (givenName.isNullOrBlank()) {
        stringResource(
            when (part) {
                PartOfDay.Morning -> R.string.chat_greeting_morning_plain
                PartOfDay.Afternoon -> R.string.chat_greeting_afternoon_plain
                PartOfDay.Evening -> R.string.chat_greeting_evening_plain
            },
        )
    } else {
        stringResource(
            when (part) {
                PartOfDay.Morning -> R.string.chat_greeting_morning
                PartOfDay.Afternoon -> R.string.chat_greeting_afternoon
                PartOfDay.Evening -> R.string.chat_greeting_evening
            },
            givenName,
        )
    }
    val day = remember { LocalDate.now().dayOfYear }
    val cards = remember(installed, day) { suggestions(installed.orEmpty(), day, CROSS_APP_PROMPTS) }
    val installable = remember(bundled, apps) { installableEntries(bundled, apps) }

    // A Box, not Arrangement.Center on the Column: inside verticalScroll the Column's max
    // height is unbounded, so only the Box can centre content that is shorter than the screen.
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(Spacing.screenMargin),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            MascotArt(
                if (installed.isNullOrEmpty()) MascotPose.Present else MascotPose.Listen,
                Modifier.size(120.dp),
            )
            Spacer(Modifier.height(Spacing.base))
            Text(greeting, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
            Text(
                stringResource(R.string.chat_empty_prompt),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = Spacing.xs),
            )
            Column(
                Modifier.padding(top = Spacing.lg).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                cards.chunked(2).forEach { pair ->
                    Row(
                        Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    ) {
                        pair.forEach { card ->
                            val text = stringResource(card.textRes)
                            SuggestionCard(
                                text,
                                onClick = { onPrompt(text, card.sendNow) },
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                leading = {
                                    if (card.appId == null) {
                                        AgentAvatar(thinking = false, size = 28.dp, contentDescription = null)
                                    } else {
                                        AppTile(card.appId, bundled, apps, 28.dp)
                                    }
                                },
                            )
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
            if (installable.isNotEmpty()) {
                SectionHeader(stringResource(R.string.chat_can_also), Modifier.fillMaxWidth())
                installable.forEach { app ->
                    InstallableRow(app, bundled, apps, installing = app.id in pendingInstalls, onInstall)
                }
            }
        }
    }
}

@Composable
private fun InstallableRow(
    app: StoreAppOut,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    installing: Boolean,
    onInstall: (appId: String) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = Spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppTile(app.id, bundled, apps, 40.dp)
        Column(Modifier.weight(1f)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(app.name, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                if (app.premium) {
                    Surface(shape = PillShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                        Text(
                            stringResource(R.string.store_badge_premium),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xs),
                        )
                    }
                }
            }
            Text(
                stringResource(bundled.getValue(app.id).descriptionRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (installing) {
            CircularProgressIndicator(Modifier.size(24.dp))
        } else {
            FilledTonalButton(onClick = { onInstall(app.id) }) { Text(stringResource(R.string.action_install)) }
        }
    }
}

/** Preview-only: an installed app with two prompts, so the cards and the sheet have something to show. */
internal class PreviewPromptEntry(override val appId: String) : AppEntry {
    override val titleRes = R.string.store_title
    override val iconRes = com.superin.platform.sdk.R.drawable.superin_ic_extension
    override val descriptionRes = R.string.store_intro_body
    override val prompts = CROSS_APP_PROMPTS

    @Composable
    override fun Content(platform: PlatformContext, params: Map<String, String>) = Unit
}

internal val PREVIEW_BUNDLED = listOf("todo", "notes", "reminders").associateWith { PreviewPromptEntry(it) }
internal val PREVIEW_APPS = listOf(
    StoreAppOut(id = "todo", name = "Todo", icon = "", premium = false, installed = true, entitled = true),
    StoreAppOut(id = "notes", name = "Notes", icon = "", premium = false, installed = true, entitled = true),
    StoreAppOut(id = "reminders", name = "Reminders", icon = "", premium = true, installed = false),
)

@Preview(name = "Empty chat", showBackground = true, widthDp = 360, heightDp = 640)
@Preview(name = "Empty chat, dark", showBackground = true, widthDp = 360, heightDp = 640, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun ChatEmptyPreview() = SuperinTheme {
    Surface {
        ChatEmptyState(
            installed = PREVIEW_BUNDLED.values.take(2),
            bundled = PREVIEW_BUNDLED,
            apps = PREVIEW_APPS,
            pendingInstalls = emptySet(),
            givenName = "Linh",
            onPrompt = { _, _ -> },
            onInstall = {},
        )
    }
}

@Preview(name = "Empty chat, no apps", showBackground = true, widthDp = 360, heightDp = 640)
@Preview(
    name = "Empty chat, no apps, dark",
    showBackground = true,
    widthDp = 360,
    heightDp = 640,
    uiMode = UI_MODE_NIGHT_YES,
)
@Composable
private fun ChatEmptyNoAppsPreview() = SuperinTheme {
    Surface {
        ChatEmptyState(
            installed = emptyList(),
            bundled = emptyMap(),
            apps = emptyList(),
            pendingInstalls = emptySet(),
            givenName = null,
            onPrompt = { _, _ -> },
            onInstall = {},
        )
    }
}
