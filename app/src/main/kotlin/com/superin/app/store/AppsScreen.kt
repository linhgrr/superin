package com.superin.app.store

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.app.R
import com.superin.app.routeForApp
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.AppGlyph
import com.superin.platform.sdk.ui.AppIcon
import com.superin.platform.sdk.ui.ScreenContent
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.SuperinEmpty
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.accentOf
import com.superin.platform.sdk.ui.appIconOf
import com.superin.platform.sdk.ui.colors
import com.superin.platform.sdk.ui.isRefreshing
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme

/**
 * The Apps tab's integration half. Same shape as [StoreRoute], and over the same
 * ViewModel: the two tabs are two views of one catalogue, which is why installing in one
 * is visible in the other without either asking.
 *
 * @param vm received, never created -- see [StoreRoute] for why the shell owns it.
 * @param bundled see [AppsScreen].
 */
@Composable
fun AppsRoute(
    vm: StoreViewModel,
    notifications: NotificationsViewModel,
    bundled: Map<String, AppEntry>,
    onOpenApp: (appId: String) -> Unit,
    onBrowseStore: () -> Unit,
) {
    val notificationPrefs by notifications.prefs.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { notifications.refreshIfUnloaded() }
    AppsScreen(
        state = vm.state.collectAsStateWithLifecycle().value,
        bundled = bundled,
        notificationPrefs = notificationPrefs,
        onRefresh = vm::refresh,
        onUninstall = vm::uninstall,
        // Install, on a row that is already installed. Not a mislabelled call: the server
        // re-checks entitlement on every install (`server/store.py` ->
        // `require_app_entitlement`), so this asks it the one question the tap means --
        // may I use this yet? An unentitled answer is `premium_required`, which
        // `StoreViewModel.mutate` turns into the billing screen; an entitled one (they
        // subscribed on another device since) simply unlocks the row. No client-side
        // decision about entitlement is added anywhere, which is the point.
        onUpgrade = vm::install,
        onToggleNotifications = notifications::setEnabled,
        onOpenApp = onOpenApp,
        onBrowseStore = onBrowseStore,
    )
}

/**
 * @param bundled app id -> that plugin's `AppEntry`, for the plugins this build ships.
 *   An installed app absent from the map has no nav destination registered, so its row
 *   must not be openable — see [routeForApp] — and it has no `descriptionRes` to read
 *   either, so it is told to update instead of being described.
 * @param onUpgrade the locked row's one action besides Uninstall. This list is every
 *   installed app, not the launchable subset, precisely so a premium install whose
 *   subscription lapsed stays here to be uninstalled; that row cannot offer Open, so it
 *   offers the way out of being locked instead.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppsScreen(
    state: ScreenState<StoreContent>,
    bundled: Map<String, AppEntry>,
    notificationPrefs: Map<String, Boolean>,
    onRefresh: () -> Unit,
    onUninstall: (appId: String) -> Unit,
    onToggleNotifications: (appId: String, enabled: Boolean) -> Unit,
    onOpenApp: (appId: String) -> Unit,
    onBrowseStore: () -> Unit,
    onUpgrade: (appId: String) -> Unit,
) {
    ScreenContent(
        state,
        onRetry = onRefresh,
        modifier = Modifier.fillMaxSize().padding(horizontal = Spacing.screenMargin),
    ) { content, error ->
        AppsData(
            content = content,
            error = error,
            // The slot hands down `value` and `error` only, so the flag is read from the
            // state here. Widening the slot to pass the whole ScreenState would give every
            // screen back the branch matching that ScreenContent exists to remove -- which
            // is also why the Route hands the whole ScreenState down rather than unwrapping
            // it: that match belongs to ScreenContent, once, not to every Route.
            refreshing = state.isRefreshing,
            bundled = bundled,
            notificationPrefs = notificationPrefs,
            onRefresh = onRefresh,
            onUninstall = onUninstall,
            onToggleNotifications = onToggleNotifications,
            onOpenApp = onOpenApp,
            onBrowseStore = onBrowseStore,
            onUpgrade = onUpgrade,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppsData(
    content: StoreContent,
    error: UserMessage?,
    refreshing: Boolean,
    bundled: Map<String, AppEntry>,
    notificationPrefs: Map<String, Boolean>,
    onRefresh: () -> Unit,
    onUninstall: (appId: String) -> Unit,
    onToggleNotifications: (appId: String, enabled: Boolean) -> Unit,
    onOpenApp: (appId: String) -> Unit,
    onBrowseStore: () -> Unit,
    onUpgrade: (appId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Every installed app, locked ones included -- this tab owns Uninstall, and an app
    // that disappears from it the day a subscription lapses is an app nothing can remove.
    val installed = content.installed()

    Column(modifier) {
        TopAppBar(title = { Text(stringResource(R.string.apps_title)) })

        // Inline and above the list, not instead of it -- `mutate` sets Data.error for
        // uninstall same as install, and uninstall is this tab's own action. This
        // screen's root Column has no inset of its own -- same as StoreScreen's, unlike
        // ChatHistorySheet's -- so the margin is passed in here too.
        error?.let {
            SuperinInlineError(
                it,
                onRetry = onRefresh,
                modifier = Modifier.padding(horizontal = Spacing.screenMargin),
            )
        }

        if (installed.isEmpty()) {
            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = onRefresh,
                modifier = Modifier.weight(1f),
            ) {
                Column(
                    // PullToRefreshBox only ever sees nested-scroll events, so a
                    // non-scrollable empty state swallows the gesture and the pull does
                    // nothing, silently. An empty Apps tab is exactly where a user pulls
                    // to check whether an install landed.
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                        .padding(Spacing.screenMargin),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        painterResource(com.superin.platform.sdk.R.drawable.superin_ic_extension),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SuperinEmpty(stringResource(R.string.apps_empty))
                    Button(onClick = onBrowseStore, modifier = Modifier.padding(top = Spacing.base)) {
                        Text(stringResource(R.string.apps_action_browse_store))
                    }
                }
            }
        } else {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Spacing.screenMargin, vertical = Spacing.base),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.apps_section_active), style = MaterialTheme.typography.titleSmall)
                Text(
                    installed.size.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryFixed,
                    modifier = Modifier
                        .padding(start = Spacing.sm)
                        .background(MaterialTheme.colorScheme.primaryFixed, PillShape)
                        .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
                )
            }

            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = onRefresh,
                modifier = Modifier.weight(1f),
            ) {
                LazyColumn(
                    contentPadding = PaddingValues(Spacing.screenMargin),
                    verticalArrangement = Arrangement.spacedBy(Spacing.md),
                ) {
                    items(installed, key = { it.id }) { app ->
                        // Ask routeForApp rather than testing the map directly: the bundled
                        // precondition stays named in exactly one place, and the card offers
                        // Open only when a destination really is registered.
                        val route = routeForApp(app.id, bundled.keys)
                        InstalledAppCard(
                            app = app,
                            icon = appIconOf(app.id, bundled, app.icon),
                            accent = accentOf(app.id, bundled),
                            // Null == this build has no code for the app, so there is no
                            // description resource to read and nothing to open.
                            descriptionRes = bundled[app.id]?.descriptionRes,
                            busy = app.id in content.pending,
                            notificationsEnabled = notificationPrefs[app.id],
                            // Two independent reasons a row cannot be opened, kept apart
                            // because they call for different answers: no destination in
                            // this build (tell the user to update) and no entitlement
                            // (offer the upgrade). The server is the authority on the
                            // second -- this only agrees with the `entitled` flag it sent.
                            onOpenApp = if (route == null || app.entitled != true) null else onOpenApp,
                            onUpgrade = if (app.entitled == true) {
                                null
                            } else {
                                { onUpgrade(app.id) }
                            },
                            onToggleNotifications = { enabled -> onToggleNotifications(app.id, enabled) },
                            onUninstall = { onUninstall(app.id) },
                        )
                    }
                }
            }
        }
    }
}

/**
 * @param descriptionRes the plugin's own one-line description, or null when this build
 *   does not bundle the app — the row then says to update instead.
 * @param onOpenApp null when there is nothing to open: either no destination registered
 *   in this build, or no live entitlement. The action is dropped rather than disabled --
 *   a disabled Open reads as "try again later" -- and each case says what to do instead,
 *   the first in its supporting line and the second through [onUpgrade].
 * @param onUpgrade non-null exactly when the app is installed but locked. Uninstall stays
 *   in the menu either way: the row exists so that a lapsed subscription leaves something
 *   the user can still act on.
 */
@Composable
private fun InstalledAppCard(
    app: StoreAppOut,
    icon: AppIcon,
    accent: AppAccent,
    @StringRes descriptionRes: Int?,
    busy: Boolean,
    notificationsEnabled: Boolean?,
    onOpenApp: ((appId: String) -> Unit)?,
    onUpgrade: (() -> Unit)?,
    onToggleNotifications: ((Boolean) -> Unit)?,
    onUninstall: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    // Saveable, like ProfileScreen's delete dialog: a rotation must not drop a modal the user
    // deliberately opened.
    var confirmUninstall by rememberSaveable { mutableStateOf(false) }

    Card(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(Spacing.base)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val colors = accent.colors()
                Box(
                    Modifier.size(
                        48.dp,
                    ).background(colors.container, MaterialTheme.shapes.large),
                    contentAlignment = Alignment.Center,
                ) {
                    AppGlyph(
                        icon,
                        tint = colors.onContainer,
                        style = MaterialTheme.typography.headlineSmall,
                    )
                }

                Column(Modifier.weight(1f).padding(horizontal = Spacing.base)) {
                    // Wrapping, not sharing: the name keeps the whole line and the badge drops under it
                    // when the two do not fit. Sharing broke one of them whichever gave way -- the badge to
                    // "Premiu" / "m" (F-B2), then the name to "No…" (F-Q2). The ellipsis only guards a name
                    // wider than the whole row.
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            app.name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        // The same badge the Store row carries, on the same palette pair,
                        // so "this one is premium" reads identically in both tabs. Only on
                        // a locked row here: an entitled premium app is just an app, and
                        // the badge is what tells a locked one apart from a broken one.
                        if (onUpgrade != null) {
                            Text(
                                stringResource(R.string.store_badge_premium),
                                maxLines = 1,
                                softWrap = false,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onTertiaryFixed,
                                modifier = Modifier
                                    .background(MaterialTheme.colorScheme.tertiaryFixed, PillShape)
                                    .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
                            )
                        }
                    }
                    Text(
                        stringResource(descriptionRes ?: R.string.store_needs_update),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(
                            painterResource(com.superin.platform.sdk.R.drawable.superin_ic_more_vert),
                            contentDescription = stringResource(R.string.cd_app_options, app.name),
                        )
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        if (notificationsEnabled != null) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.apps_proactive_notifications)) },
                                trailingIcon = {
                                    // A real onCheckedChange (not null) so the switch exposes a
                                    // toggleable state; onClick toggles too, so tapping the row or
                                    // the switch both flip it (the standard settings-row affordance).
                                    Switch(
                                        checked = notificationsEnabled,
                                        onCheckedChange = { onToggleNotifications?.invoke(it) },
                                    )
                                },
                                onClick = { onToggleNotifications?.invoke(!notificationsEnabled) },
                            )
                        }
                        DropdownMenuItem(
                            text = {
                                Text(stringResource(R.string.action_uninstall), color = MaterialTheme.colorScheme.error)
                            },
                            leadingIcon = {
                                Icon(
                                    painterResource(com.superin.platform.sdk.R.drawable.superin_ic_delete),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            },
                            // Asks first: one mis-tap in a menu should not remove an app.
                            onClick = {
                                menuOpen = false
                                confirmUninstall = true
                            },
                        )
                    }
                }
            }

            // At most one of the two, and never both: `onUpgrade` is non-null exactly
            // when entitlement is missing, which is also one of the two conditions that
            // nulls `onOpenApp`. A row with neither is an installed app this build has no
            // code for -- its supporting line already says to update, and Uninstall is
            // still in the menu.
            if (onOpenApp != null) {
                FilledTonalButton(
                    onClick = { onOpenApp(app.id) },
                    enabled = !busy,
                    shape = PillShape,
                    // padding BEFORE height: the other order applies the gap inside the
                    // fixed height and leaves a 32dp button with a clipped label.
                    modifier = Modifier.fillMaxWidth().padding(top = Spacing.base).height(48.dp),
                ) {
                    Icon(
                        painterResource(com.superin.platform.sdk.R.drawable.superin_ic_open_in_new),
                        contentDescription = null,
                    )
                    Text(stringResource(R.string.apps_action_open), Modifier.padding(start = Spacing.sm))
                }
            } else if (onUpgrade != null) {
                Button(
                    onClick = onUpgrade,
                    enabled = !busy,
                    shape = PillShape,
                    modifier = Modifier.fillMaxWidth().padding(top = Spacing.base).height(48.dp),
                ) {
                    Icon(
                        painterResource(com.superin.platform.sdk.R.drawable.superin_ic_auto_awesome),
                        contentDescription = null,
                    )
                    Text(stringResource(R.string.action_upgrade), Modifier.padding(start = Spacing.sm))
                }
            }
        }
    }

    if (confirmUninstall) {
        AlertDialog(
            onDismissRequest = { confirmUninstall = false },
            title = { Text(stringResource(R.string.apps_uninstall_title, app.name)) },
            // True, not reassurance: the server's uninstall drops only the install row
            // (`DELETE /v1/store/apps/{id}/install`), never the app's data.
            text = { Text(stringResource(R.string.apps_uninstall_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmUninstall = false
                        onUninstall()
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(stringResource(R.string.action_uninstall)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmUninstall = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

/**
 * One bundled app, one installed app this build has no code for (see [routeForApp]), and
 * one premium install whose subscription has lapsed -- the three shapes a row takes.
 */
private val PREVIEW_INSTALLED_APPS = listOf(
    StoreAppOut(id = "todo", name = "Todo", icon = "", premium = false, installed = true, entitled = true),
    StoreAppOut(id = "wallet", name = "Wallet", icon = "👛", premium = false, installed = true, entitled = true),
    StoreAppOut(id = "notes", name = "Notes", icon = "", premium = true, installed = true, entitled = false),
)

@Preview(name = "Apps, light", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun AppsScreenPreviewLight() = AppsScreenPreview(darkTheme = false)

@Preview(name = "Apps, dark", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun AppsScreenPreviewDark() = AppsScreenPreview(darkTheme = true)

/** A failed uninstall over the list it failed on -- the state `mutate`'s error arm produces. */
@Preview(name = "Apps, error over content", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun AppsScreenPreviewFailing() = AppsScreenPreview(
    darkTheme = false,
    error = UserMessage(com.superin.platform.sdk.R.string.superin_error_network),
)

/**
 * The branch a signed-in user with nothing installed sees, and the one the list previews
 * cannot show: its own scrollable empty state, so the pull gesture still reaches it.
 */
@Preview(name = "Apps, nothing installed", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun AppsScreenPreviewEmpty() = AppsScreenPreview(darkTheme = false, apps = emptyList())

@Composable
private fun AppsScreenPreview(
    darkTheme: Boolean,
    apps: List<StoreAppOut> = PREVIEW_INSTALLED_APPS,
    error: UserMessage? = null,
) {
    SuperinTheme(darkTheme = darkTheme) {
        AppsScreen(
            state = ScreenState.Data(StoreContent(apps), error = error),
            bundled = mapOf("todo" to PreviewAppEntry, "notes" to PreviewAppEntry),
            notificationPrefs = mapOf("todo" to true),
            onRefresh = {},
            onUninstall = {},
            onToggleNotifications = { _, _ -> },
            onOpenApp = {},
            onBrowseStore = {},
            onUpgrade = {},
        )
    }
}
