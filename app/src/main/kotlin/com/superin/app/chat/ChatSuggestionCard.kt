package com.superin.app.chat

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.superin.app.PremiumPill
import com.superin.app.PreviewEntry
import com.superin.app.R
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.ActionCard
import com.superin.platform.sdk.ui.appIconOf
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.semanticsOnlyWhen

/**
 * The app card under a turn (spec section 3.1), one of four [SuggestionState]s: "Install Notes to do this?", "Notes
 * is part of Premium", "Added Notes" (the agent installed it) and "Notes installed" with the one thing left to do,
 * ask again. The header (icon and name) stays still; the body, its words and its buttons, cross-fades between states.
 *
 * A premium app's Install needs no case of its own: it runs the Store's install, which sends a lapsed plan to the
 * paywall. See Premium only navigates there; it never installs or buys.
 *
 * @param state derived from the live catalogue row ([suggestionState]), so an undo redraws it as an Offer.
 * @param undoEnabled false while the turn that added the app is still running: its toolset keeps the unlocked tools.
 * @param onTryAgain null when there is no earlier user message to re-send; no button then.
 */
@Composable
internal fun AppSuggestionCard(
    app: StoreAppOut,
    entry: AppEntry,
    state: SuggestionState,
    installing: Boolean,
    undoEnabled: Boolean,
    onInstall: () -> Unit,
    onNotNow: () -> Unit,
    onUpgrade: () -> Unit,
    onUndo: () -> Unit,
    onOpen: () -> Unit,
    onTryAgain: (() -> Unit)?,
) {
    val name = stringResource(entry.titleRes)
    val undoWait = stringResource(R.string.chat_install_undo_wait)
    ActionCard(
        icon = appIconOf(app.id, mapOf(app.id to entry), app.icon),
        accent = entry.accent,
        appName = name,
        event = null,
    ) {
        AnimatedContent(
            targetState = state,
            transitionSpec = {
                fadeIn(Motion.fast()) togetherWith fadeOut(Motion.fast()) using
                    SizeTransform { _, _ -> Motion.medium(IntSize.VisibilityThreshold) }
            },
            label = "suggestionState",
        ) { shown ->
            // The outgoing body is still composed while it fades: it must not be spoken or tapped.
            Column(
                Modifier.semanticsOnlyWhen(shown == state),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                when (shown) {
                    SuggestionState.Offer -> {
                        Heading(
                            stringResource(R.string.chat_suggest_question, name),
                            pill = app.premium && app.entitled != true,
                        )
                        Description(entry)
                        Actions {
                            TextButton(onNotNow) { Text(stringResource(R.string.chat_suggest_not_now)) }
                            InstallButton(installing, onInstall)
                        }
                    }
                    SuggestionState.Upgrade -> {
                        Heading(stringResource(R.string.chat_suggest_upgrade_title, name), pill = true)
                        Description(entry)
                        Actions {
                            TextButton(onNotNow) { Text(stringResource(R.string.chat_suggest_not_now)) }
                            Button(onUpgrade) { Text(stringResource(R.string.chat_suggest_see_premium)) }
                        }
                    }
                    SuggestionState.Added -> {
                        Heading(stringResource(R.string.chat_install_added, name), pill = false)
                        Actions {
                            TextButton(
                                onUndo,
                                enabled = undoEnabled,
                                modifier = Modifier.semantics { if (!undoEnabled) stateDescription = undoWait },
                            ) {
                                Text(stringResource(R.string.chat_install_undo))
                            }
                            FilledTonalButton(onOpen) { Text(stringResource(R.string.action_open)) }
                        }
                    }
                    SuggestionState.Ready -> {
                        Heading(stringResource(R.string.chat_suggest_installed, name), pill = false)
                        if (onTryAgain != null) {
                            Actions {
                                FilledTonalButton(onTryAgain) { Text(stringResource(R.string.chat_suggest_try_again)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Heading(title: String, pill: Boolean) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (pill) PremiumPill()
    }
}

@Composable
private fun Description(entry: AppEntry) {
    Text(
        stringResource(entry.descriptionRes),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun Actions(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** While only a spinner shows the button keeps its width and its TalkBack name. */
@Composable
private fun InstallButton(installing: Boolean, onInstall: () -> Unit) {
    val install = stringResource(R.string.action_install)
    Button(
        onClick = onInstall,
        enabled = !installing,
        modifier = Modifier.defaultMinSize(minWidth = 88.dp).semantics {
            if (installing) contentDescription = install
        },
    ) {
        if (installing) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        } else {
            Text(install)
        }
    }
}

/** Where a chat card's app came from: the agent proposed it, or the agent already installed it. */
internal enum class SuggestionOrigin { Suggested, Installed }

/** One card to draw under a reply: the catalogue row and how the turn brought it up. */
internal data class ShownSuggestion(val app: StoreAppOut, val origin: SuggestionOrigin)

/** What the card says and offers (spec section 3), derived from the live catalogue row each time, never stored. */
internal enum class SuggestionState { Offer, Upgrade, Added, Ready }

/**
 * The card's state from the row as the Store holds it now, so an install, an undo or a plan change redraws it.
 * An app the user can use is Added when the agent installed it this turn, Ready when they installed it from an
 * offer. A Premium app is an Upgrade for a free user whether or not its row is installed (a locked install stays
 * locked); everything else is an Offer.
 */
internal fun suggestionState(app: StoreAppOut, origin: SuggestionOrigin, premiumActive: Boolean): SuggestionState =
    when {
        app.installed && app.entitled == true ->
            if (origin == SuggestionOrigin.Installed) SuggestionState.Added else SuggestionState.Ready
        app.premium && (app.installed || !premiumActive) -> SuggestionState.Upgrade
        else -> SuggestionState.Offer
    }

/**
 * The cards that will draw under [message]: the apps the agent installed first, then the ones it proposed minus
 * any it also installed (one card per app), each an app this build can draw (it has an entry, and the catalogue
 * knows it). The one rule for both the transcript filter and the bubble, so a turn is never kept for a card that
 * is not drawn.
 *
 * Dismissal ("Not now") hides a card that is an Offer or an Upgrade now, whatever its origin (an undone install
 * is an Offer again); an Added or Ready card stays, it is a record of what happened.
 * [premiumActive] null means the plan is not known yet: no Offer or Upgrade card draws then, since either would
 * promise something about a plan nobody has read; an app already installed and usable still draws.
 *
 * Needs the catalogue ([apps]) loaded: while the Store is loading or failing, a reopened conversation
 * shows no cards, and a turn holding only cards draws no row. Deliberate -- there is
 * no app name to show until the catalogue arrives.
 */
internal fun shownSuggestions(
    message: ChatMessage,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    dismissed: Set<String>,
    premiumActive: Boolean?,
): List<ShownSuggestion> {
    val installed = message.installedApps.map { it to SuggestionOrigin.Installed }
    val suggested = message.suggestedApps
        .filter { it !in message.installedApps }
        .map { it to SuggestionOrigin.Suggested }
    return (installed + suggested).mapNotNull { (id, origin) ->
        val app = apps.firstOrNull { it.id == id }?.takeIf { id in bundled } ?: return@mapNotNull null
        val usable = app.installed && app.entitled == true
        if (id in dismissed && !usable) return@mapNotNull null
        if (premiumActive == null && !usable) return@mapNotNull null
        ShownSuggestion(app, origin)
    }
}

private val PREVIEW_APP =
    StoreAppOut(id = "todo", name = "Todo", icon = "✅", premium = true, installed = false, entitled = false)

@Composable
private fun SuggestionPreview(state: SuggestionState, darkTheme: Boolean, installing: Boolean = false) {
    val usable = state == SuggestionState.Added || state == SuggestionState.Ready
    SuperinTheme(darkTheme = darkTheme) {
        Surface {
            AppSuggestionCard(
                app = PREVIEW_APP.copy(installed = usable, entitled = usable),
                entry = PreviewEntry,
                state = state,
                installing = installing,
                undoEnabled = true,
                onInstall = {},
                onNotNow = {},
                onUpgrade = {},
                onUndo = {},
                onOpen = {},
                onTryAgain = {},
            )
        }
    }
}

@Preview(name = "Offer, light", showBackground = true)
@Composable
private fun OfferLight() = SuggestionPreview(SuggestionState.Offer, darkTheme = false)

@Preview(name = "Offer, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun OfferDark() = SuggestionPreview(SuggestionState.Offer, darkTheme = true)

@Preview(name = "Offer installing, light", showBackground = true)
@Composable
private fun OfferInstallingLight() = SuggestionPreview(SuggestionState.Offer, darkTheme = false, installing = true)

@Preview(name = "Offer installing, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun OfferInstallingDark() = SuggestionPreview(SuggestionState.Offer, darkTheme = true, installing = true)

@Preview(name = "Upgrade, light", showBackground = true)
@Composable
private fun UpgradeLight() = SuggestionPreview(SuggestionState.Upgrade, darkTheme = false)

@Preview(name = "Upgrade, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun UpgradeDark() = SuggestionPreview(SuggestionState.Upgrade, darkTheme = true)

@Preview(name = "Added, light", showBackground = true)
@Composable
private fun AddedLight() = SuggestionPreview(SuggestionState.Added, darkTheme = false)

@Preview(name = "Added, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun AddedDark() = SuggestionPreview(SuggestionState.Added, darkTheme = true)

@Preview(name = "Ready, light", showBackground = true)
@Composable
private fun ReadyLight() = SuggestionPreview(SuggestionState.Ready, darkTheme = false)

@Preview(name = "Ready, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun ReadyDark() = SuggestionPreview(SuggestionState.Ready, darkTheme = true)
