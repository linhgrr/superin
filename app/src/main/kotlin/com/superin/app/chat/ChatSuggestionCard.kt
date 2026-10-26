package com.superin.app.chat

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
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
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.superin.app.PremiumPill
import com.superin.app.PreviewEntry
import com.superin.app.R
import com.superin.app.StoreAction
import com.superin.app.storeAction
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.ActionCard
import com.superin.platform.sdk.ui.appIconOf
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme

/**
 * "Install Notes to do this?" under the turn where the agent proposed an app, and, once the
 * app is in, "Notes installed" with the one thing left to do: ask again.
 *
 * A premium app's Install needs no case of its own: it runs the Store's install, which sends
 * a lapsed plan to the paywall.
 *
 * @param onTryAgain null when there is no earlier user message to re-send; no button then.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AppSuggestionCard(
    app: StoreAppOut,
    entry: AppEntry,
    installing: Boolean,
    onInstall: () -> Unit,
    onNotNow: () -> Unit,
    onTryAgain: (() -> Unit)?,
) {
    val ready = storeAction(app, bundled = true) == StoreAction.Open
    val install = stringResource(R.string.action_install)
    ActionCard(
        icon = appIconOf(app.id, mapOf(app.id to entry), app.icon),
        accent = entry.accent,
        appName = stringResource(entry.titleRes),
        event = null,
        actions = when {
            !ready -> {
                {
                    TextButton(onNotNow) { Text(stringResource(R.string.chat_suggest_not_now)) }
                    // While only a spinner shows the button keeps its width and its TalkBack name.
                    Button(
                        onClick = onInstall,
                        enabled = !installing,
                        modifier = Modifier.defaultMinSize(minWidth = 88.dp).semantics {
                            if (installing) contentDescription = install
                        },
                    ) {
                        if (installing) {
                            CircularProgressIndicator(
                                Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Text(install)
                        }
                    }
                }
            }
            onTryAgain != null -> {
                { FilledTonalButton(onTryAgain) { Text(stringResource(R.string.chat_suggest_try_again)) } }
            }
            else -> null
        },
    ) {
        if (ready) {
            Text(
                stringResource(R.string.chat_suggest_installed, stringResource(entry.titleRes)),
                style = MaterialTheme.typography.titleMedium,
            )
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.chat_suggest_question, stringResource(entry.titleRes)),
                    style = MaterialTheme.typography.titleMedium,
                )
                if (app.premium && app.entitled != true) PremiumPill()
            }
            Text(
                stringResource(entry.descriptionRes),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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
 * Dismissal ("Not now") waves off a suggestion only; an install stays, it is a record of what happened.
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
        .filter { it !in message.installedApps && it !in dismissed }
        .map { it to SuggestionOrigin.Suggested }
    return (installed + suggested).mapNotNull { (id, origin) ->
        val app = apps.firstOrNull { it.id == id }?.takeIf { id in bundled } ?: return@mapNotNull null
        val usable = app.installed && app.entitled == true
        if (premiumActive == null && !usable) return@mapNotNull null
        ShownSuggestion(app, origin)
    }
}

private val PREVIEW_APP =
    StoreAppOut(id = "todo", name = "Todo", icon = "✅", premium = true, installed = false, entitled = false)

@Composable
private fun SuggestionPreview(app: StoreAppOut, installing: Boolean = false, darkTheme: Boolean) {
    SuperinTheme(darkTheme = darkTheme) {
        Surface { AppSuggestionCard(app, PreviewEntry, installing, {}, {}, {}) }
    }
}

@Preview(name = "Suggest, light", showBackground = true)
@Composable
private fun SuggestLight() = SuggestionPreview(PREVIEW_APP, darkTheme = false)

@Preview(name = "Suggest, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun SuggestDark() = SuggestionPreview(PREVIEW_APP, darkTheme = true)

@Preview(name = "Suggest installing, light", showBackground = true)
@Composable
private fun SuggestInstallingLight() = SuggestionPreview(PREVIEW_APP, installing = true, darkTheme = false)

@Preview(name = "Suggest installing, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun SuggestInstallingDark() = SuggestionPreview(PREVIEW_APP, installing = true, darkTheme = true)

@Preview(name = "Suggest installed, light", showBackground = true)
@Composable
private fun SuggestInstalledLight() =
    SuggestionPreview(PREVIEW_APP.copy(installed = true, entitled = true), darkTheme = false)

@Preview(name = "Suggest installed, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun SuggestInstalledDark() =
    SuggestionPreview(PREVIEW_APP.copy(installed = true, entitled = true), darkTheme = true)
