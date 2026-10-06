package com.superin.app.store

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.superin.app.R
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppPrompt
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.InsetGroup
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.SectionHeader
import com.superin.platform.sdk.ui.SettingsRow
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.SuperinSheet
import com.superin.platform.sdk.ui.appIconOf
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import kotlinx.coroutines.launch
import com.superin.platform.sdk.R as SdkR

/**
 * What an app lets Superin do, with the one action to take. Shared by the Store and My apps
 * so both answer "what do I get?" the same way; the caller supplies the effects.
 *
 * Open, a prompt and Uninstall each leave the sheet: the effect runs, the sheet slides away
 * through its own state (the M3-documented `hide()`), and only then is [onDismiss] called.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppDetailSheet(
    app: StoreAppOut,
    entry: AppEntry,
    busy: Boolean,
    notificationsEnabled: Boolean?,
    onAction: (StoreAction) -> Unit,
    onPrompt: (text: String, sendNow: Boolean) -> Unit,
    onToggleNotifications: (Boolean) -> Unit,
    onUninstall: () -> Unit,
    onDismiss: () -> Unit,
    osNotificationsAllowed: Boolean = true,
    error: UserMessage? = null,
    popKey: String? = null,
    onPopped: () -> Unit = {},
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    // invokeOnCompletion also runs if the sheet leaves the composition mid-slide (Open navigates
    // away), so the caller's state is cleared either way.
    //
    // The sheet stays tappable while it slides, so once it is leaving a second tap is a no-op: it
    // must not send a prompt twice or navigate twice.
    var leaving by remember { mutableStateOf(false) }
    val slideAway = { effect: () -> Unit ->
        if (!leaving) {
            leaving = true
            effect()
            scope.launch { sheetState.hide() }.invokeOnCompletion { onDismiss() }
        }
        Unit
    }
    SuperinSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        AppDetailContent(
            app, entry, busy, notificationsEnabled,
            osNotificationsAllowed = osNotificationsAllowed,
            error = error,
            onAction = { action ->
                if (action == StoreAction.Open) slideAway { onAction(action) } else onAction(action)
            },
            onPrompt = { text, sendNow -> slideAway { onPrompt(text, sendNow) } },
            onToggleNotifications = onToggleNotifications,
            onUninstall = { slideAway(onUninstall) },
            popKey = popKey,
            onPopped = onPopped,
        )
    }
}

private val HeroTileSize = 72.dp
private val CheckIconSize = 20.dp
private val RowMinHeight = 48.dp

/** Where an ability's text starts inside its card, so the separator under it starts there too. */
private val CheckRowTextIndent = Spacing.base + CheckIconSize + Spacing.md

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppDetailContent(
    app: StoreAppOut,
    entry: AppEntry,
    busy: Boolean,
    notificationsEnabled: Boolean?,
    onAction: (StoreAction) -> Unit,
    onPrompt: (text: String, sendNow: Boolean) -> Unit,
    onToggleNotifications: (Boolean) -> Unit,
    onUninstall: () -> Unit,
    error: UserMessage?,
    osNotificationsAllowed: Boolean = true,
    popKey: String? = null,
    onPopped: () -> Unit = {},
) {
    var confirmUninstall by rememberSaveable { mutableStateOf(false) }
    val c = SuperinTheme.colors
    // Full width: InsetGroup brings its own margin, and SectionHeader lines up with its rows' text.
    Column(Modifier.verticalScroll(rememberScrollState())) {
        // Spec §3: a 72 dp squircle, the name in Title 2, and the capsule action.
        Row(
            Modifier.padding(horizontal = Spacing.screenMargin),
            horizontalArrangement = Arrangement.spacedBy(Spacing.base),
            verticalAlignment = Alignment.Top,
        ) {
            PoppingAppTile(
                appIconOf(app.id, mapOf(app.id to entry), app.icon),
                entry.accent,
                HeroTileSize,
                popKey,
                onPopped = onPopped,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(entry.titleRes),
                        style = MaterialTheme.typography.headlineMedium,
                        color = c.label,
                    )
                    if (app.premium) PremiumPill()
                }
                Text(
                    stringResource(entry.descriptionRes),
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.label2,
                )
                // This sheet only opens for an app the build bundles, so the rule never returns null here.
                storeAction(app, bundled = true)?.let {
                    StoreActionButton(it, busy, onAction, Modifier.padding(top = Spacing.xs))
                }
            }
        }

        // Inline, not a snackbar: this sheet is its own window, so the screen's snackbar would draw
        // under its scrim. No Retry: the button above is still there.
        error?.let { SuperinInlineError(it, Modifier.padding(horizontal = Spacing.screenMargin)) }

        SectionHeader(stringResource(R.string.store_detail_abilities))
        InsetGroup {
            entry.abilities.forEachIndexed { i, ability ->
                if (i > 0) InsetSeparator(startIndent = CheckRowTextIndent)
                Row(
                    Modifier.fillMaxWidth().heightIn(
                        min = RowMinHeight,
                    ).padding(horizontal = Spacing.base, vertical = Spacing.md),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painterResource(SdkR.drawable.superin_ic_check),
                        contentDescription = null,
                        modifier = Modifier.size(CheckIconSize),
                        tint = c.tint,
                    )
                    Text(stringResource(ability), style = MaterialTheme.typography.bodyLarge, color = c.label)
                }
            }
        }

        SectionHeader(stringResource(R.string.store_detail_prompts))
        InsetGroup {
            // Tinted capsules: FilledTonalButton is the tint-soft capsule through the role mapping (spec §2).
            FlowRow(
                Modifier.padding(Spacing.md),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                entry.prompts.forEach { prompt ->
                    val text = stringResource(prompt.textRes)
                    FilledTonalButton(onClick = { onPrompt(text, prompt.sendNow) }, shape = PillShape) {
                        Text(stringResource(R.string.store_prompt_quoted, text))
                    }
                }
            }
        }

        SectionHeader(stringResource(R.string.store_detail_data))
        InsetGroup {
            entry.dataUse.forEachIndexed { i, line ->
                if (i > 0) InsetSeparator()
                Text(
                    stringResource(line),
                    Modifier.padding(horizontal = Spacing.base, vertical = Spacing.md),
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.label2,
                )
            }
        }

        if (app.installed) {
            if (notificationsEnabled != null) {
                // Effective state: a pref of on still reads off while the OS notification
                // permission is denied, matching the My apps status. Turning it on from there
                // routes through onToggleNotifications, which asks for that permission.
                val on = notificationsEnabled && osNotificationsAllowed
                InsetGroup(Modifier.padding(top = Spacing.xl)) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = RowMinHeight)
                            .toggleable(on, role = Role.Switch, onValueChange = onToggleNotifications)
                            .padding(horizontal = Spacing.base),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(R.string.apps_proactive_notifications),
                            style = MaterialTheme.typography.bodyLarge,
                            color = c.label,
                        )
                        Switch(checked = on, onCheckedChange = null)
                    }
                }
            }
            InsetGroup(Modifier.padding(top = Spacing.xl)) {
                SettingsRow(stringResource(R.string.action_uninstall), onClick = {
                    confirmUninstall = true
                }, headlineColor = c.red)
            }
        }
        Spacer(Modifier.navigationBarsPadding().height(Spacing.xl))
    }

    if (confirmUninstall) {
        UninstallConfirmDialog(
            appName = stringResource(entry.titleRes),
            onConfirm = {
                confirmUninstall = false
                onUninstall()
            },
            onDismiss = { confirmUninstall = false },
        )
    }
}

/** Also the test fake: one app with two abilities, two prompts and one data-use line. */
internal object PreviewEntry : AppEntry {
    override val appId = "todo"
    override val titleRes = R.string.app_name
    override val iconRes = SdkR.drawable.superin_ic_extension
    override val descriptionRes = R.string.chat_apps_empty_body
    override val abilities = listOf(R.string.apps_title, R.string.apps_status_active)
    override val prompts =
        listOf(AppPrompt(R.string.apps_action_details, sendNow = true), AppPrompt(R.string.apps_action_browse_store))
    override val dataUse = listOf(R.string.apps_uninstall_body)

    @Composable
    override fun Content(platform: PlatformContext, params: Map<String, String>) = Unit
}

private val PREVIEW_UNINSTALLED =
    StoreAppOut(id = "todo", name = "Todo", icon = "✅", premium = true, installed = false, entitled = false)
private val PREVIEW_INSTALLED = PREVIEW_UNINSTALLED.copy(installed = true, entitled = true)

@Composable
private fun DetailPreview(app: StoreAppOut, busy: Boolean = false, notifications: Boolean? = null, darkTheme: Boolean) {
    SuperinTheme(darkTheme = darkTheme) {
        Surface { AppDetailContent(app, PreviewEntry, busy, notifications, {}, { _, _ -> }, {}, {}, error = null) }
    }
}

@Preview(name = "Detail uninstalled, light", showBackground = true)
@Composable
private fun DetailUninstalledLight() = DetailPreview(PREVIEW_UNINSTALLED, darkTheme = false)

@Preview(name = "Detail uninstalled, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun DetailUninstalledDark() = DetailPreview(PREVIEW_UNINSTALLED, darkTheme = true)

@Preview(name = "Detail installed, light", showBackground = true)
@Composable
private fun DetailInstalledLight() = DetailPreview(PREVIEW_INSTALLED, notifications = true, darkTheme = false)

@Preview(name = "Detail installed, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun DetailInstalledDark() = DetailPreview(PREVIEW_INSTALLED, notifications = true, darkTheme = true)

@Preview(name = "Detail busy, light", showBackground = true)
@Composable
private fun DetailBusyLight() = DetailPreview(PREVIEW_UNINSTALLED, busy = true, darkTheme = false)

@Preview(name = "Detail busy, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun DetailBusyDark() = DetailPreview(PREVIEW_UNINSTALLED, busy = true, darkTheme = true)
