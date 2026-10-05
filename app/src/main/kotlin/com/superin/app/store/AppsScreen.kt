package com.superin.app.store

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.app.R
import com.superin.app.activity.ActivityRow
import com.superin.app.activity.ActivityTarget
import com.superin.app.activity.ActivityViewModel
import com.superin.app.activity.activityTarget
import com.superin.app.routeForApp
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.ActivityOut
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.AppTile
import com.superin.platform.sdk.ui.IllustratedState
import com.superin.platform.sdk.ui.MascotPose
import com.superin.platform.sdk.ui.RaisedCard
import com.superin.platform.sdk.ui.ScreenContent
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.StatusPill
import com.superin.platform.sdk.ui.StatusTone
import com.superin.platform.sdk.ui.SuperinMessageSnackbar
import com.superin.platform.sdk.ui.accentOf
import com.superin.platform.sdk.ui.appIconOf
import com.superin.platform.sdk.ui.appNameOf
import com.superin.platform.sdk.ui.isRefreshing
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import androidx.compose.ui.semantics.onClick as semanticsOnClick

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
    activity: ActivityViewModel,
    bundled: Map<String, AppEntry>,
    snackbarHostState: SnackbarHostState,
    onOpenApp: (appId: String) -> Unit,
    onBrowseStore: () -> Unit,
    onPrompt: (text: String, sendNow: Boolean) -> Unit,
    onToggleNotifications: (appId: String, enabled: Boolean) -> Unit,
    onOpenActivity: () -> Unit,
    onOpenActivityTarget: (ActivityTarget) -> Unit,
    onSheetShown: (appId: String?) -> Unit = {},
) {
    val state = vm.state.collectAsStateWithLifecycle().value
    val notificationPrefs by notifications.prefs.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { notifications.refreshIfUnloaded() }
    // Fresh on every entry (R5-5). The strip is optional (R5-6): only Data with rows shows it,
    // so a failed or empty feed leaves the tab exactly as it was.
    val activityState by activity.state.collectAsStateWithLifecycle()
    val entitledAppIds by vm.entitledAppIds.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { activity.refresh() }
    val recent = (activityState as? ScreenState.Data)?.value?.items.orEmpty().take(RECENT_ACTIVITY_ROWS)
    // The OS switch is the user's to flip in Settings, so it is re-read on every resume.
    val context = LocalContext.current
    val osNotifications = remember(context) { NotificationManagerCompat.from(context) }
    var osAllowed by remember { mutableStateOf(osNotifications.areNotificationsEnabled()) }
    LifecycleResumeEffect(osNotifications) {
        osAllowed = osNotifications.areNotificationsEnabled()
        onPauseOrDispose {}
    }
    var detailsFor by rememberSaveable { mutableStateOf<String?>(null) }
    val sheetOpen = shownDetail(detailsFor, state.apps, bundled) != null
    // A failed reload is not a failed tap: it keeps the screen's snackbar, Retry and all.
    val detailsError = (state as? ScreenState.Data)?.takeIf { sheetOpen && !it.reloadFailed }?.error
    AppsScreen(
        state = state,
        bundled = bundled,
        snackbarHostState = snackbarHostState,
        notificationPrefs = notificationPrefs,
        osNotificationsAllowed = osAllowed,
        recentActivity = recent,
        onSeeAllActivity = onOpenActivity,
        onActivityRow = { row -> onOpenActivityTarget(activityTarget(row, entitledAppIds, bundled.keys)) },
        onRefresh = {
            vm.refresh()
            activity.refresh()
        },
        onUninstall = vm::uninstall,
        onErrorShown = vm::errorShown,
        sheetOpen = sheetOpen,
        // Install, on a row that is already installed. Not a mislabelled call: the server
        // re-checks entitlement on every install (`server/store.py` ->
        // `require_app_entitlement`), so this asks it the one question the tap means --
        // may I use this yet? An unentitled answer is `premium_required`, which
        // `StoreViewModel.mutate` turns into the billing screen; an entitled one (they
        // subscribed on another device since) simply unlocks the row. No client-side
        // decision about entitlement is added anywhere, which is the point.
        onUpgrade = vm::install,
        onToggleNotifications = onToggleNotifications,
        onOpenApp = onOpenApp,
        onBrowseStore = onBrowseStore,
        onDetails = { detailsFor = it },
    )
    AppDetailSheetHost(
        detailsFor = detailsFor,
        error = detailsError,
        reloadFailed = (state as? ScreenState.Data)?.reloadFailed == true,
        onErrorShown = vm::errorShown,
        apps = state.apps,
        pending = state.pending,
        bundled = bundled,
        prefs = notificationPrefs,
        onOpenApp = onOpenApp,
        onInstall = vm::install,
        onUninstall = vm::uninstall,
        onToggleNotifications = onToggleNotifications,
        onPrompt = onPrompt,
        popping = null,
        onPopped = {},
        onSheetShown = onSheetShown,
        onDismiss = { detailsFor = null },
    )
}

/**
 * @param bundled app id -> that plugin's `AppEntry`, for the plugins this build ships.
 *   An installed app absent from the map has no nav destination registered, so its card
 *   must not be openable -- see [routeForApp] -- and it is told to update instead.
 * @param osNotificationsAllowed the OS-level notification switch, for the status pill.
 * @param onUpgrade a locked card's tap. This list is every installed app, not the
 *   launchable subset, precisely so a premium install whose subscription lapsed stays here
 *   to be uninstalled; that card cannot open, so tapping it offers the way out of being
 *   locked instead.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppsScreen(
    state: ScreenState<StoreContent>,
    bundled: Map<String, AppEntry>,
    snackbarHostState: SnackbarHostState,
    notificationPrefs: Map<String, Boolean>,
    osNotificationsAllowed: Boolean,
    onRefresh: () -> Unit,
    onUninstall: (appId: String) -> Unit,
    onErrorShown: () -> Unit,
    sheetOpen: Boolean = false,
    onToggleNotifications: (appId: String, enabled: Boolean) -> Unit,
    onOpenApp: (appId: String) -> Unit,
    onBrowseStore: () -> Unit,
    onUpgrade: (appId: String) -> Unit,
    onDetails: (appId: String) -> Unit,
    recentActivity: List<ActivityOut>,
    onSeeAllActivity: () -> Unit,
    onActivityRow: (ActivityOut) -> Unit,
) {
    val data = state as? ScreenState.Data
    // The open detail sheet shows the error inline, so the screen's snackbar would only run out unseen.
    val message = data?.error.takeIf { !sheetOpen }
    Box(Modifier.fillMaxSize()) {
        ScreenContent(
            state,
            onRetry = onRefresh,
            // No side margin here: the grid's contentPadding is its margin (a second one cost a column).
            modifier = Modifier.fillMaxSize(),
        ) { content, _ ->
            AppsData(
                content = content,
                refreshing = state.isRefreshing,
                bundled = bundled,
                notificationPrefs = notificationPrefs,
                osNotificationsAllowed = osNotificationsAllowed,
                onRefresh = onRefresh,
                onUninstall = onUninstall,
                onToggleNotifications = onToggleNotifications,
                onOpenApp = onOpenApp,
                onBrowseStore = onBrowseStore,
                onUpgrade = onUpgrade,
                onDetails = onDetails,
                recentActivity = recentActivity,
                onSeeAllActivity = onSeeAllActivity,
                onActivityRow = onActivityRow,
                modifier = Modifier.fillMaxSize(),
            )
        }
        SuperinMessageSnackbar(
            message,
            snackbarHostState,
            onShown = onErrorShown,
            onRetry = onRefresh.takeIf { data?.reloadFailed == true },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppsData(
    content: StoreContent,
    refreshing: Boolean,
    bundled: Map<String, AppEntry>,
    notificationPrefs: Map<String, Boolean>,
    osNotificationsAllowed: Boolean,
    onRefresh: () -> Unit,
    onUninstall: (appId: String) -> Unit,
    onToggleNotifications: (appId: String, enabled: Boolean) -> Unit,
    onOpenApp: (appId: String) -> Unit,
    onBrowseStore: () -> Unit,
    onUpgrade: (appId: String) -> Unit,
    onDetails: (appId: String) -> Unit,
    recentActivity: List<ActivityOut>,
    onSeeAllActivity: () -> Unit,
    onActivityRow: (ActivityOut) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Every installed app, locked ones included -- this tab owns Uninstall, and an app
    // that disappears from it the day a subscription lapses is an app nothing can remove.
    val installed = content.installed()

    Column(modifier) {
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = onRefresh,
            modifier = Modifier.weight(1f),
        ) {
            if (installed.isEmpty()) {
                Column(
                    // PullToRefreshBox only ever sees nested-scroll events, so a
                    // non-scrollable empty state swallows the gesture and the pull does
                    // nothing, silently. An empty Apps tab is exactly where a user pulls
                    // to check whether an install landed.
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.Center,
                ) {
                    IllustratedState(
                        pose = MascotPose.Present,
                        title = stringResource(R.string.apps_empty_title),
                        body = stringResource(R.string.apps_empty_body),
                        action = {
                            Button(onClick = onBrowseStore) { Text(stringResource(R.string.apps_action_browse_store)) }
                        },
                    )
                }
            } else {
                LazyVerticalGrid(
                    // 148dp is two columns on a 360dp phone ((328 + 12) / (148 + 12) = 2.1) and three at 600dp.
                    columns = GridCells.Adaptive(minSize = 148.dp),
                    contentPadding = PaddingValues(Spacing.base),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                    verticalArrangement = Arrangement.spacedBy(Spacing.md),
                ) {
                    item(span = { GridItemSpan(maxLineSpan) }) { AppsHeader(installed.size) }
                    if (recentActivity.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            RecentActivityCard(
                                recentActivity,
                                bundled,
                                content.apps,
                                onRow = onActivityRow,
                                onSeeAll = onSeeAllActivity,
                            )
                        }
                    }
                    items(installed, key = { it.id }) { app ->
                        // Ask routeForApp rather than testing the map directly: the bundled
                        // precondition stays named in exactly one place, and the card is
                        // tappable only when a destination really is registered.
                        val route = routeForApp(app.id, bundled.keys)
                        val notificationsEnabled = notificationPrefs[app.id]
                        InstalledAppCard(
                            app = app,
                            bundled = bundled,
                            status = appStatus(app, notificationsEnabled, osNotificationsAllowed),
                            busy = app.id in content.pending,
                            notificationsEnabled = notificationsEnabled,
                            osNotificationsAllowed = osNotificationsAllowed,
                            // Two independent reasons a card cannot open, kept apart because
                            // they call for different answers: no destination in this build
                            // (inert, says to update) and no entitlement (the tap offers the
                            // upgrade). The server is the authority on the second -- this
                            // only agrees with the `entitled` flag it sent.
                            onClick = when {
                                route == null -> null
                                app.entitled == true -> ({ onOpenApp(app.id) })
                                else -> ({ onUpgrade(app.id) })
                            },
                            onDetails = { onDetails(app.id) },
                            onToggleNotifications = { enabled -> onToggleNotifications(app.id, enabled) },
                            onUninstall = { onUninstall(app.id) },
                        )
                    }
                    item(key = "add-more") { AddMoreTile(onClick = onBrowseStore) }
                }
            }
        }
    }
}

/** The strip shows the latest few; the rest is one tap away on the Activity screen. */
private const val RECENT_ACTIVITY_ROWS = 3

/** Same border and container as [InstalledAppCard], so the strip reads as one of the tab's own cards. */
@Composable
private fun RecentActivityCard(
    rows: List<ActivityOut>,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    onRow: (ActivityOut) -> Unit,
    onSeeAll: () -> Unit,
) {
    RaisedCard(Modifier.fillMaxWidth()) {
        Text(
            stringResource(R.string.apps_recent_activity),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(Spacing.base).semantics { heading() },
        )
        rows.forEach { row -> ActivityRow(row, bundled, apps, onClick = { onRow(row) }) }
        TextButton(onClick = onSeeAll, modifier = Modifier.align(Alignment.End)) {
            Text(stringResource(R.string.apps_see_all_activity))
        }
    }
}

/** The last cell of My apps, drawn as the spec's dashed outline: the Store keeps growing, so there is always more to add. */
@Composable
private fun AddMoreTile(onClick: () -> Unit) {
    val label = stringResource(R.string.apps_add_more)
    val outline = MaterialTheme.colorScheme.outline
    val shape = MaterialTheme.shapes.large
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 148.dp)
            .clip(shape)
            .clickable(onClickLabel = label, role = Role.Button, onClick = onClick)
            .drawBehind {
                // The stroke is centred on the path, so inset by half of it or clip(shape) cuts it in two.
                val stroke = 1.5.dp.toPx()
                val radius = CornerRadius(shape.topStart.toPx(size, this) - stroke / 2)
                drawRoundRect(
                    color = outline,
                    topLeft = Offset(stroke / 2, stroke / 2),
                    size = Size(size.width - stroke, size.height - stroke),
                    cornerRadius = radius,
                    style = Stroke(
                        width = stroke,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())),
                    ),
                )
            }
            .padding(Spacing.base),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(painterResource(com.superin.platform.sdk.R.drawable.superin_ic_add), contentDescription = null)
        Text(label, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun AppsHeader(count: Int) {
    Column {
        Text(stringResource(R.string.apps_title), style = MaterialTheme.typography.headlineSmall)
        Text(
            pluralStringResource(R.plurals.apps_count, count, count),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * @param onClick null when there is nothing to do with the card: this build has no code for
 *   the app. Dropped rather than disabled -- a disabled card reads as "try again later" -- and
 *   the card says to update instead. Uninstall stays in the menu either way: the card exists
 *   so that a lapsed subscription leaves something the user can still act on.
 */
@Composable
private fun InstalledAppCard(
    app: StoreAppOut,
    bundled: Map<String, AppEntry>,
    status: AppStatus,
    busy: Boolean,
    notificationsEnabled: Boolean?,
    osNotificationsAllowed: Boolean,
    onClick: (() -> Unit)?,
    onDetails: () -> Unit,
    onToggleNotifications: (Boolean) -> Unit,
    onUninstall: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    // Saveable, like ProfileScreen's delete dialog: a rotation must not drop a modal the user
    // deliberately opened.
    var confirmUninstall by rememberSaveable { mutableStateOf(false) }
    val content: @Composable () -> Unit = {
        Column(Modifier.padding(Spacing.base), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                AppTile(appIconOf(app.id, bundled, app.icon), accentOf(app.id, bundled), 48.dp)
                Box(Modifier.weight(1f), contentAlignment = Alignment.TopEnd) {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(
                            painterResource(com.superin.platform.sdk.R.drawable.superin_ic_more_vert),
                            contentDescription = stringResource(
                                R.string.cd_app_options,
                                appNameOf(app.id, bundled, app.name),
                            ),
                        )
                    }
                    AppMenu(
                        expanded = menuOpen,
                        canShowDetails = app.id in bundled,
                        notificationsEnabled = notificationsEnabled,
                        osNotificationsAllowed = osNotificationsAllowed,
                        onDismiss = { menuOpen = false },
                        onDetails = onDetails,
                        onToggleNotifications = onToggleNotifications,
                        onUninstall = { confirmUninstall = true },
                    )
                }
            }
            Text(
                appNameOf(app.id, bundled, app.name),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (app.id in bundled) {
                val (label, tone) = when (status) {
                    AppStatus.Active -> R.string.apps_status_active to StatusTone.Positive
                    AppStatus.NotificationsOff -> R.string.apps_status_notifications_off to StatusTone.Neutral
                    AppStatus.PremiumEnded -> R.string.apps_status_premium_ended to StatusTone.Attention
                }
                StatusPill(stringResource(label), tone)
            } else {
                Text(
                    stringResource(R.string.store_needs_update),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    if (onClick != null) {
        // The tap opens the app, or the paywall when locked; say which, for TalkBack.
        val clickLabel = stringResource(storeAction(app, bundled = true)?.labelRes ?: R.string.action_open)
        RaisedCard(
            onClick = onClick,
            enabled = !busy,
            // Busy, the card is disabled and must not advertise a click either.
            modifier = Modifier.fillMaxWidth().then(
                if (busy) Modifier else Modifier.semantics { semanticsOnClick(label = clickLabel, action = null) },
            ),
            content = { content() },
        )
    } else {
        RaisedCard(Modifier.fillMaxWidth(), content = { content() })
    }

    if (confirmUninstall) {
        UninstallConfirmDialog(
            appName = appNameOf(app.id, bundled, app.name),
            onConfirm = {
                confirmUninstall = false
                onUninstall()
            },
            onDismiss = { confirmUninstall = false },
        )
    }
}

@Composable
private fun AppMenu(
    expanded: Boolean,
    canShowDetails: Boolean,
    notificationsEnabled: Boolean?,
    osNotificationsAllowed: Boolean,
    onDismiss: () -> Unit,
    onDetails: () -> Unit,
    onToggleNotifications: (Boolean) -> Unit,
    onUninstall: () -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        // The sheet describes what a bundled app gives Superin; there is nothing to describe
        // for one this build has no code for.
        if (canShowDetails) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.apps_action_details)) },
                onClick = {
                    onDismiss()
                    onDetails()
                },
            )
        }
        if (notificationsEnabled != null) {
            // The switch shows the EFFECTIVE state: a pref of on still reads off while the OS
            // notification permission is denied -- the same thing the card's pill says -- so the
            // two never disagree. Flipping it on from there goes through onToggleNotifications,
            // which asks for the OS permission, so one tap is enough (no off-then-on dance).
            val on = notificationsEnabled && osNotificationsAllowed
            DropdownMenuItem(
                text = { Text(stringResource(R.string.apps_proactive_notifications)) },
                trailingIcon = {
                    // A real onCheckedChange (not null) so the switch exposes a
                    // toggleable state; onClick toggles too, so tapping the row or
                    // the switch both flip it (the standard settings-row affordance).
                    Switch(checked = on, onCheckedChange = onToggleNotifications)
                },
                onClick = { onToggleNotifications(!on) },
            )
        }
        DropdownMenuItem(
            text = { Text(stringResource(R.string.action_uninstall), color = MaterialTheme.colorScheme.error) },
            leadingIcon = {
                Icon(
                    painterResource(com.superin.platform.sdk.R.drawable.superin_ic_delete),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )
            },
            // Asks first: one mis-tap in a menu should not remove an app.
            onClick = {
                onDismiss()
                onUninstall()
            },
        )
    }
}

/** One app per status -- muted, active and lapsed -- the three shapes a card takes. */
private val PREVIEW_INSTALLED_APPS = listOf(
    StoreAppOut(
        id = "todo",
        name = "Todo",
        icon = "",
        premium = false,
        installed = true,
        entitled = true,
        notifications = true,
    ),
    StoreAppOut(id = "wallet", name = "Wallet", icon = "👛", premium = false, installed = true, entitled = true),
    StoreAppOut(id = "notes", name = "Notes", icon = "", premium = true, installed = true, entitled = false),
)

@Preview(name = "Apps, light", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun AppsScreenPreviewLight() = AppsScreenPreview(darkTheme = false, recentActivity = PREVIEW_ACTIVITY)

@Preview(name = "Apps, dark", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun AppsScreenPreviewDark() = AppsScreenPreview(darkTheme = true, recentActivity = PREVIEW_ACTIVITY)

/** A failed uninstall over the grid it failed on -- the state `mutate`'s error arm produces. */
@Preview(name = "Apps, error over content", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun AppsScreenPreviewFailing() = AppsScreenPreview(
    darkTheme = false,
    error = UserMessage(com.superin.platform.sdk.R.string.superin_error_network),
)

/**
 * The branch a signed-in user with nothing installed sees, and the one the grid previews
 * cannot show: its own scrollable empty state, so the pull gesture still reaches it.
 */
@Preview(name = "Apps, nothing installed, light", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun AppsScreenPreviewEmptyLight() = AppsScreenPreview(darkTheme = false, apps = emptyList())

@Preview(name = "Apps, nothing installed, dark", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun AppsScreenPreviewEmptyDark() = AppsScreenPreview(darkTheme = true, apps = emptyList())

private val PREVIEW_ACTIVITY = (1..2).map {
    ActivityOut(
        id = "a$it",
        appId = "todo",
        tool = "todo.add",
        card = ChatCard(appId = "todo", title = "Task $it"),
        conversationId = "c$it",
        createdAt = "2026-10-04T0$it:00:00Z",
    )
}

@Composable
private fun AppsScreenPreview(
    darkTheme: Boolean,
    apps: List<StoreAppOut> = PREVIEW_INSTALLED_APPS,
    error: UserMessage? = null,
    recentActivity: List<ActivityOut> = emptyList(),
) {
    SuperinTheme(darkTheme = darkTheme) {
        AppsScreen(
            state = ScreenState.Data(StoreContent(apps), error = error),
            bundled = apps.associate { it.id to PreviewEntry },
            snackbarHostState = remember { SnackbarHostState() },
            notificationPrefs = mapOf("todo" to false),
            osNotificationsAllowed = true,
            onRefresh = {},
            onUninstall = {},
            onErrorShown = {},
            onToggleNotifications = { _, _ -> },
            onOpenApp = {},
            onBrowseStore = {},
            onUpgrade = {},
            onDetails = {},
            recentActivity = recentActivity,
            onSeeAllActivity = {},
            onActivityRow = {},
        )
    }
}
