package com.superin.app.store

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.ripple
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.app.R
import com.superin.app.activity.ActivityViewModel
import com.superin.app.chat.AppTile
import com.superin.app.chat.doneStepText
import com.superin.app.routeForApp
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.ActivityOut
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.AppTile
import com.superin.platform.sdk.ui.FloatingCircleButton
import com.superin.platform.sdk.ui.IllustratedState
import com.superin.platform.sdk.ui.LargeTitle
import com.superin.platform.sdk.ui.MascotPose
import com.superin.platform.sdk.ui.RaisedCard
import com.superin.platform.sdk.ui.ScreenContent
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.StatusPill
import com.superin.platform.sdk.ui.StatusTone
import com.superin.platform.sdk.ui.SuperinMessageSnackbar
import com.superin.platform.sdk.ui.SuperinScaffold
import com.superin.platform.sdk.ui.accentOf
import com.superin.platform.sdk.ui.appIconOf
import com.superin.platform.sdk.ui.appNameOf
import com.superin.platform.sdk.ui.insetGroupItem
import com.superin.platform.sdk.ui.isRefreshing
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import androidx.compose.ui.semantics.onClick as semanticsOnClick
import com.superin.platform.sdk.R as SdkR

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
    onSheetShown: (appId: String?) -> Unit = {},
) {
    val state = vm.state.collectAsStateWithLifecycle().value
    val notificationPrefs by notifications.prefs.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { notifications.refreshIfUnloaded() }
    // Fresh on every entry (R5-5). Optional (R5-6): only Data with a row shows it, so a failed or
    // empty feed leaves the tab exactly as it was.
    val activityState by activity.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { activity.refresh() }
    val latestActivity = (activityState as? ScreenState.Data)?.value?.items?.firstOrNull()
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
        latestActivity = latestActivity,
        onOpenActivity = onOpenActivity,
        onInstall = vm::install,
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
    latestActivity: ActivityOut?,
    onOpenActivity: () -> Unit,
    onInstall: (appId: String) -> Unit,
) {
    val data = state as? ScreenState.Data
    // The open detail sheet shows the error inline, so the screen's snackbar would only run out unseen.
    val message = data?.error.takeIf { !sheetOpen }
    // Drawn under the floating chrome (spec §2): the scaffold's padding is LocalChromeInsets.
    SuperinScaffold { padding ->
        Box(Modifier.fillMaxSize()) {
            // `modifier` reaches only Loading and Error; Data lays out its own list with contentPadding,
            // so the two paddings never stack.
            ScreenContent(state, onRetry = onRefresh, modifier = Modifier.fillMaxSize().padding(padding)) {
                    content,
                    _,
                ->
                AppsData(
                    content = content,
                    refreshing = state.isRefreshing,
                    bundled = bundled,
                    notificationPrefs = notificationPrefs,
                    osNotificationsAllowed = osNotificationsAllowed,
                    padding = padding,
                    onRefresh = onRefresh,
                    onUninstall = onUninstall,
                    onToggleNotifications = onToggleNotifications,
                    onOpenApp = onOpenApp,
                    onBrowseStore = onBrowseStore,
                    onUpgrade = onUpgrade,
                    onDetails = onDetails,
                    latestActivity = latestActivity,
                    onOpenActivity = onOpenActivity,
                    onInstall = onInstall,
                )
            }
            // Spec §3: the floating "+", level with the large title, opens the Store. Outside
            // ScreenContent, so it does not blink through a refresh's skeleton or an error.
            FloatingCircleButton(
                SdkR.drawable.superin_ic_add,
                contentDescription = stringResource(R.string.apps_action_browse_store),
                onClick = onBrowseStore,
                modifier = Modifier.align(
                    Alignment.TopEnd,
                ).padding(top = padding.calculateTopPadding(), end = FloatingCircleEndInset),
            )
        }
    }
    SuperinMessageSnackbar(
        message,
        snackbarHostState,
        onShown = onErrorShown,
        onRetry = onRefresh.takeIf { data?.reloadFailed == true },
    )
}

private val TileMinWidth = 148.dp

// Mirrors the SDK FloatingCircle: CircleSize 44 dp in a TouchHeight 48 dp box (FloatingChrome.kt).
private val PlusCircleSize = 44.dp
private val PlusTouchSize = 48.dp

/** A tab root's floating circle (Store, My apps): its visible 44 dp edge, not its 48 dp box, sits on screenMargin. */
internal val FloatingCircleEndInset = Spacing.screenMargin - (PlusTouchSize - PlusCircleSize) / 2
private val TileMinHeight = 148.dp
private const val ADD_MORE_KEY = "add-more"

/** As many 148 dp tiles as fit across, never fewer than two: two on every phone (spec §3). */
internal fun tileColumns(width: Dp): Int =
    maxOf(2, ((width - Spacing.screenMargin * 2 + Spacing.md) / (TileMinWidth + Spacing.md)).toInt())

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppsData(
    content: StoreContent,
    refreshing: Boolean,
    bundled: Map<String, AppEntry>,
    notificationPrefs: Map<String, Boolean>,
    osNotificationsAllowed: Boolean,
    padding: PaddingValues,
    onRefresh: () -> Unit,
    onUninstall: (appId: String) -> Unit,
    onToggleNotifications: (appId: String, enabled: Boolean) -> Unit,
    onOpenApp: (appId: String) -> Unit,
    onBrowseStore: () -> Unit,
    onUpgrade: (appId: String) -> Unit,
    onDetails: (appId: String) -> Unit,
    latestActivity: ActivityOut?,
    onOpenActivity: () -> Unit,
    onInstall: (appId: String) -> Unit,
) {
    // Every installed app, locked ones included -- this tab owns Uninstall, and an app
    // that disappears from it the day a subscription lapses is an app nothing can remove.
    val installed = content.installed()
    val refreshState = rememberPullToRefreshState()
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
        state = refreshState,
        indicator = {
            // Under the top chrome, not under the status bar (spec §2).
            PullToRefreshDefaults.Indicator(
                state = refreshState,
                isRefreshing = refreshing,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = padding.calculateTopPadding()),
            )
        },
    ) {
        if (installed.isEmpty()) {
            // PullToRefreshBox only ever sees nested-scroll events, so a non-scrollable empty state
            // swallows the gesture and the pull does nothing, silently. An empty tab is exactly where
            // a user pulls to check whether an install landed.
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding)) {
                LargeTitle(stringResource(R.string.apps_title))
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
            // One LazyColumn, not a grid: the large title and inset rows assume a full-width parent,
            // which a grid's contentPadding would double (plan deviation).
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val columns = tileColumns(maxWidth)
                // The Add more tile rides as the last cell; null marks it.
                val cells: List<StoreAppOut?> = installed + null
                LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
                    item(key = "title") { LargeTitle(stringResource(R.string.apps_title)) }
                    latestActivity?.let { latest ->
                        item(key = "activity") {
                            RecentActivityRow(
                                latest,
                                bundled,
                                content.apps,
                                onOpenActivity,
                                Modifier.padding(bottom = Spacing.md),
                            )
                        }
                    }
                    items(cells.chunked(columns), key = { row -> "row-${row.first()?.id ?: ADD_MORE_KEY}" }) { row ->
                        Row(
                            Modifier
                                .padding(horizontal = Spacing.screenMargin)
                                .padding(bottom = Spacing.md)
                                .height(IntrinsicSize.Min),
                            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                        ) {
                            row.forEach { app ->
                                Box(Modifier.weight(1f).fillMaxHeight()) {
                                    if (app == null) {
                                        AddMoreTile(onClick = onBrowseStore)
                                    } else {
                                        // Ask routeForApp rather than testing the map directly: the bundled
                                        // precondition stays named in exactly one place.
                                        val route = routeForApp(app.id, bundled.keys)
                                        val notificationsEnabled = notificationPrefs[app.id]
                                        InstalledAppCard(
                                            app = app,
                                            bundled = bundled,
                                            status = appStatus(app, notificationsEnabled, osNotificationsAllowed),
                                            busy = app.id in content.pending,
                                            notificationsEnabled = notificationsEnabled,
                                            osNotificationsAllowed = osNotificationsAllowed,
                                            // Two reasons a card cannot open: no destination in this build
                                            // (inert, says to update) and no entitlement (the tap offers the
                                            // upgrade). The server is the authority on the second.
                                            onClick = when {
                                                route == null -> null
                                                app.entitled == true -> ({ onOpenApp(app.id) })
                                                else -> ({ onUpgrade(app.id) })
                                            },
                                            onDetails = { onDetails(app.id) },
                                            onToggleNotifications = { enabled ->
                                                onToggleNotifications(app.id, enabled)
                                            },
                                            onUninstall = { onUninstall(app.id) },
                                        )
                                    }
                                }
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                    // Spec section 3: apps not yet installed, with install capsules; hidden when none.
                    val suggested = content.apps.filter { !it.installed && it.id in bundled }
                    if (suggested.isNotEmpty()) {
                        item(key = "suggested") { StoreSectionTitle(stringResource(R.string.apps_suggested)) }
                        itemsIndexed(suggested, key = { _, app -> "suggested-${app.id}" }) { index, app ->
                            StoreAppRow(
                                app = app,
                                bundled = bundled,
                                index = index,
                                count = suggested.size,
                                busy = app.id in content.pending,
                                onOpenDetails = { onDetails(app.id) },
                                onAction = { onInstall(app.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}

private val ActivityTileSize = 32.dp

/**
 * The Recent activity inset row above the tiles (spec section 3): the newest event -- its card's
 * title, or what was done when it left no card -- and a chevron. The whole row is one button, and it
 * opens Activity; each event's own target is a tap away there.
 */
@Composable
private fun RecentActivityRow(
    latest: ActivityOut,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    onOpenActivity: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = SuperinTheme.colors
    Row(
        modifier
            .insetGroupItem(0, 1)
            .clickable(role = Role.Button, onClick = onOpenActivity)
            .padding(horizontal = Spacing.base, vertical = Spacing.md),
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppTile(latest.appId, bundled, apps, ActivityTileSize)
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.apps_recent_activity),
                style = MaterialTheme.typography.labelMedium,
                color = c.label2,
            )
            Text(
                latest.card?.title ?: doneStepText(latest.tool, bundled, apps),
                style = MaterialTheme.typography.titleMedium,
                color = c.label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(painterResource(SdkR.drawable.superin_ic_chevron_right), contentDescription = null, tint = c.label2)
    }
}

/** The last cell of My apps, drawn as the spec's dashed outline: the Store keeps growing, so there is always more to add. */
@Composable
private fun AddMoreTile(onClick: () -> Unit) {
    val label = stringResource(R.string.apps_add_more)
    val c = SuperinTheme.colors
    val shape = MaterialTheme.shapes.large
    Column(
        Modifier
            .fillMaxSize()
            .heightIn(min = TileMinHeight)
            .clip(shape)
            .clickable(onClickLabel = label, role = Role.Button, onClick = onClick)
            .drawBehind {
                // The stroke is centred on the path, so inset by half of it or clip(shape) cuts it in two.
                val stroke = 1.5.dp.toPx()
                val radius = CornerRadius(shape.topStart.toPx(size, this) - stroke / 2)
                drawRoundRect(
                    color = c.outline,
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
        verticalArrangement = Arrangement.spacedBy(Spacing.sm, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(AddCircleSize).background(c.tintSoft, CircleShape), contentAlignment = Alignment.Center) {
            Icon(painterResource(SdkR.drawable.superin_ic_add), contentDescription = null, tint = c.tint)
        }
        Text(label, style = MaterialTheme.typography.titleMedium, color = c.tint)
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
    val name = appNameOf(app.id, bundled, app.name)
    val content: @Composable () -> Unit = {
        Column(Modifier.padding(Spacing.base), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                AppTile(appIconOf(app.id, bundled, app.icon), accentOf(app.id, bundled), TileIconSize)
                Spacer(Modifier.weight(1f))
                Box {
                    MoreCircle(stringResource(R.string.cd_app_options, name), onClick = { menuOpen = true })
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
                name,
                Modifier.padding(top = Spacing.sm),
                style = MaterialTheme.typography.titleMedium,
                color = SuperinTheme.colors.label,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (app.id in bundled) {
                AppStatusLine(status)
            } else {
                Text(
                    stringResource(R.string.store_needs_update),
                    style = MaterialTheme.typography.bodySmall,
                    color = SuperinTheme.colors.label2,
                )
            }
        }
    }
    val tile = Modifier.fillMaxSize().heightIn(min = TileMinHeight)
    if (onClick != null) {
        // The tap opens the app, or the paywall when locked; say which, for TalkBack.
        val clickLabel = stringResource(storeAction(app, bundled = true)?.labelRes ?: R.string.action_open)
        RaisedCard(
            onClick = onClick,
            enabled = !busy,
            // Busy, the card is disabled and must not advertise a click either.
            modifier = tile.then(
                if (busy) Modifier else Modifier.semantics { semanticsOnClick(label = clickLabel, action = null) },
            ),
            content = { content() },
        )
    } else {
        RaisedCard(tile, content = { content() })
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

private val TileIconSize = 48.dp
private val MoreCircleSize = 30.dp
private val MoreGlyphSize = 18.dp
private val StatusDotSize = 8.dp
private val StatusIconSize = 14.dp
private val AddCircleSize = 40.dp

/** The tile's 30 dp gray "…" circle (spec §3) in a 48 dp touch target, as FloatingCircle is built. */
@Composable
private fun MoreCircle(contentDescription: String, onClick: () -> Unit) {
    val c = SuperinTheme.colors
    Box(
        Modifier
            .semantics { this.contentDescription = contentDescription }
            .clickable(
                interactionSource = null,
                indication = ripple(bounded = false, radius = MoreCircleSize / 2),
                role = Role.Button,
                onClick = onClick,
            )
            .minimumInteractiveComponentSize(),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(MoreCircleSize).background(c.grayFill, CircleShape), contentAlignment = Alignment.Center) {
            Icon(
                painterResource(SdkR.drawable.superin_ic_more_horiz),
                contentDescription = null,
                modifier = Modifier.size(MoreGlyphSize),
                tint = c.label2,
            )
        }
    }
}

/**
 * The tile's one honest status (spec §3): a green dot and "Active", a muted bell and "Notifications
 * off", or the Attention pill when Premium ended -- the one the user can fix. The word carries the
 * meaning; the dot and bell only echo it.
 */
@Composable
private fun AppStatusLine(status: AppStatus) {
    val c = SuperinTheme.colors
    if (status == AppStatus.PremiumEnded) {
        StatusPill(stringResource(R.string.apps_status_premium_ended), StatusTone.Attention)
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        if (status == AppStatus.Active) {
            Box(Modifier.size(StatusDotSize).background(c.activeDot, CircleShape))
        } else {
            Icon(
                painterResource(SdkR.drawable.superin_ic_notifications_off),
                contentDescription = null,
                modifier = Modifier.size(StatusIconSize),
                tint = c.label2,
            )
        }
        Text(
            stringResource(
                if (status == AppStatus.Active) R.string.apps_status_active else R.string.apps_status_notifications_off,
            ),
            style = MaterialTheme.typography.labelMedium,
            color = c.label2,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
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
                    painterResource(SdkR.drawable.superin_ic_delete),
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
    StoreAppOut(id = "habits", name = "Habits", icon = "", premium = false, installed = false),
)

@Preview(name = "Apps, light", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun AppsScreenPreviewLight() = AppsScreenPreview(darkTheme = false, latestActivity = PREVIEW_ACTIVITY.first())

@Preview(name = "Apps, dark", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun AppsScreenPreviewDark() = AppsScreenPreview(darkTheme = true, latestActivity = PREVIEW_ACTIVITY.first())

/** A failed uninstall over the grid it failed on -- the state `mutate`'s error arm produces. */
@Preview(name = "Apps, error over content", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun AppsScreenPreviewFailing() = AppsScreenPreview(
    darkTheme = false,
    error = UserMessage(SdkR.string.superin_error_network),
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
    latestActivity: ActivityOut? = null,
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
            latestActivity = latestActivity,
            onOpenActivity = {},
            onInstall = {},
        )
    }
}
