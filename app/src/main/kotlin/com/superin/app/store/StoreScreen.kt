package com.superin.app.store

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.app.R
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.ScreenContent
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.accentOf
import com.superin.platform.sdk.ui.appIconOf
import com.superin.platform.sdk.ui.isRefreshing
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme

/**
 * The Store tab's integration half: the ViewModel's state collected here, its methods
 * handed on as callbacks, so [StoreScreen] itself stays a pure function of that state
 * and can be previewed and tested without one.
 *
 * @param vm received, never created. It is Activity-scoped and shared with the Apps tab
 *   because a destination-scoped one dies on every tab switch -- see `openTab`'s KDoc in
 *   [com.superin.app.MainActivity] for the navigation decision that forces it. No Route in
 *   this repo creates its own ViewModel: the shell's four receive one it owns, and a
 *   plugin's arrives from `viewModel {}` at the `AppEntry.Content` call site.
 * @param bundled see [StoreScreen].
 */
@Composable
fun StoreRoute(
    vm: StoreViewModel,
    notifications: NotificationsViewModel,
    bundled: Map<String, AppEntry>,
    onOpenApp: (appId: String) -> Unit,
    onPrompt: (text: String, sendNow: Boolean) -> Unit,
    onToggleNotifications: (appId: String, enabled: Boolean) -> Unit,
) {
    val state = vm.state.collectAsStateWithLifecycle().value
    // The app whose tile pops: the last one installed, kept until the next install so a
    // recomposition with the same key does not replay.
    var popping by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(vm) { vm.installed.collect { popping = it } }
    val notificationPrefs by notifications.prefs.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { notifications.refreshIfUnloaded() }
    var detailsFor by rememberSaveable { mutableStateOf<String?>(null) }
    StoreScreen(
        state = state,
        bundled = bundled,
        onRefresh = vm::refresh,
        onInstall = vm::install,
        onOpenApp = onOpenApp,
        onOpenDetails = { detailsFor = it },
        popping = popping,
        onPopped = { popping = null },
    )

    AppDetailSheetHost(
        detailsFor = detailsFor,
        apps = state.apps,
        pending = state.pending,
        bundled = bundled,
        prefs = notificationPrefs,
        onOpenApp = onOpenApp,
        onInstall = vm::install,
        onUninstall = vm::uninstall,
        onToggleNotifications = onToggleNotifications,
        onPrompt = onPrompt,
        popping = popping,
        onPopped = { popping = null },
        onDismiss = { detailsFor = null },
    )
}

/**
 * @param bundled app id -> that plugin's `AppEntry`, for the plugins this build actually
 *   ships. An id absent from the map is an app the server offers and this APK has no
 *   code for; it gets no description (there is no resource to read) and cannot be
 *   installed or opened, because installing would grant an entitlement for code the user
 *   does not have. Told to update rather than hidden: a user who heard about a feature
 *   should learn why it is missing instead of finding nothing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StoreScreen(
    state: ScreenState<StoreContent>,
    bundled: Map<String, AppEntry>,
    onRefresh: () -> Unit,
    onInstall: (appId: String) -> Unit,
    onOpenApp: (appId: String) -> Unit,
    onOpenDetails: (appId: String) -> Unit,
    popping: String? = null,
    onPopped: () -> Unit = {},
) {
    ScreenContent(
        state,
        onRetry = onRefresh,
        modifier = Modifier.fillMaxSize().padding(horizontal = Spacing.screenMargin),
    ) { content, error ->
        StoreData(
            content = content,
            error = error,
            // The slot hands down `value` and `error` only, so the flag is read from the
            // state here. Widening the slot to pass the whole ScreenState would give every
            // screen back the branch matching that ScreenContent exists to remove -- which
            // is also why the Route hands the whole ScreenState down rather than unwrapping
            // it: that match belongs to ScreenContent, once, not to every Route.
            refreshing = state.isRefreshing,
            bundled = bundled,
            onRefresh = onRefresh,
            onInstall = onInstall,
            onOpenApp = onOpenApp,
            onOpenDetails = onOpenDetails,
            popping = popping,
            onPopped = onPopped,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StoreData(
    content: StoreContent,
    error: UserMessage?,
    refreshing: Boolean,
    bundled: Map<String, AppEntry>,
    onRefresh: () -> Unit,
    onInstall: (appId: String) -> Unit,
    onOpenApp: (appId: String) -> Unit,
    onOpenDetails: (appId: String) -> Unit,
    popping: String?,
    onPopped: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Saveable: a rotation must not silently drop the user back to "All".
    var showInstalledOnly by rememberSaveable { mutableStateOf(false) }

    Column(modifier) {
        Column(Modifier.padding(Spacing.base)) {
            Text(stringResource(R.string.store_title), style = MaterialTheme.typography.headlineSmall)
            Text(
                stringResource(R.string.store_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // Inline and above the list, not instead of it: a failed install must not
        // blank a catalog the user is still reading. ChatScreen surfaces its errors
        // the same way, over a transcript that likewise survives.
        error?.let {
            SuperinInlineError(
                it,
                onRetry = onRefresh,
                modifier = Modifier.padding(horizontal = Spacing.screenMargin),
            )
        }

        val installedCount = content.apps.count { it.installed }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.screenMargin),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            FilterChip(
                selected = !showInstalledOnly,
                onClick = { showInstalledOnly = false },
                label = { Text(stringResource(R.string.store_filter_all, content.apps.size)) },
                modifier = Modifier.minimumInteractiveComponentSize(),
            )
            FilterChip(
                selected = showInstalledOnly,
                onClick = { showInstalledOnly = true },
                label = { Text(stringResource(R.string.store_filter_installed, installedCount)) },
                modifier = Modifier.minimumInteractiveComponentSize(),
            )
        }

        val visibleApps = if (showInstalledOnly) content.apps.filter { it.installed } else content.apps
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = onRefresh,
            modifier = Modifier.weight(1f),
        ) {
            LazyColumn(
                contentPadding = PaddingValues(Spacing.screenMargin),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                items(visibleApps, key = { it.id }) { app ->
                    StoreAppCard(
                        app = app,
                        // Absent from the map == this build has no code for the app.
                        entry = bundled[app.id],
                        bundled = bundled,
                        busy = app.id in content.pending,
                        popKey = popping.takeIf { it == app.id },
                        onPopped = onPopped,
                        onOpenDetails = { onOpenDetails(app.id) },
                        onAction = { action ->
                            if (action == StoreAction.Open) onOpenApp(app.id) else onInstall(app.id)
                        },
                    )
                }
            }
        }
    }
}

/**
 * @param entry the plugin's own entry, or null when this build does not bundle the app. Null
 *   also drops the card's action and its click: there is nothing to open, and installing would
 *   grant an entitlement for code the user does not have. Dropped rather than disabled -- a
 *   disabled Install reads as "try later", and the supporting line already says what to do instead.
 */
@Composable
private fun StoreAppCard(
    app: StoreAppOut,
    entry: AppEntry?,
    bundled: Map<String, AppEntry>,
    busy: Boolean,
    popKey: String?,
    onPopped: () -> Unit,
    onOpenDetails: () -> Unit,
    onAction: (StoreAction) -> Unit,
) {
    val border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    val colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest)
    val content: @Composable () -> Unit = {
        Column(Modifier.padding(Spacing.base), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.base)) {
                PoppingAppTile(
                    appIconOf(app.id, bundled, app.icon),
                    accentOf(app.id, bundled),
                    52.dp,
                    popKey,
                    onPopped = onPopped,
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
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
                        if (app.premium) {
                            PremiumPill()
                        }
                    }
                    Text(
                        stringResource(entry?.descriptionRes ?: R.string.store_needs_update),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    entry?.prompts?.take(2)?.forEach { prompt ->
                        Text(
                            stringResource(R.string.store_prompt_quoted, stringResource(prompt.textRes)),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontStyle = FontStyle.Italic,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            storeAction(app, bundled = entry != null)?.let { action ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    CardAction(action, busy, onAction)
                }
            }
        }
    }
    if (entry != null) {
        OutlinedCard(
            onClick = onOpenDetails,
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            colors = colors,
            border = border,
            content = { content() },
        )
    } else {
        OutlinedCard(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            colors = colors,
            border = border,
            content = { content() },
        )
    }
}

@Composable
private fun CardAction(action: StoreAction, busy: Boolean, onAction: (StoreAction) -> Unit) {
    val name = stringResource(
        when (action) {
            StoreAction.Install -> R.string.action_install
            StoreAction.Open -> R.string.action_open
            StoreAction.Upgrade -> R.string.action_upgrade
        },
    )
    // While busy only a spinner is drawn, so the button keeps its name for TalkBack.
    val modifier = Modifier.height(48.dp).semantics { if (busy) contentDescription = name }
    val label: @Composable () -> Unit = {
        if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text(name)
    }
    if (action == StoreAction.Open) {
        FilledTonalButton(onClick = { onAction(action) }, enabled = !busy, shape = PillShape, modifier = modifier) {
            label()
        }
    } else {
        Button(onClick = { onAction(action) }, enabled = !busy, shape = PillShape, modifier = modifier) { label() }
    }
}

/**
 * A stand-in for a bundled plugin, for the previews in this package.
 *
 * Deliberately not the real `TodoAppEntry()` the screen tests construct: `:app/src/main`
 * reaches plugins only through `AppRegistry.load()`, and naming one here would be the
 * shell's first compile-time dependency on a specific plugin -- with `bundledAppIds` in
 * app/build.gradle.kts discovered from the filesystem, deleting that plugin would then
 * stop the shell compiling. The screens read exactly three things off an entry (its
 * `iconRes`, its `descriptionRes`, and the presence of its map key -- never its own
 * `appId`), so any real resource ids satisfy all three. Not reachable at runtime either:
 * discovery is by `META-INF/services`, which only a plugin module writes.
 */
internal object PreviewAppEntry : AppEntry {
    override val appId = "preview"
    override val titleRes = R.string.store_title
    override val iconRes = com.superin.platform.sdk.R.drawable.superin_ic_extension
    override val descriptionRes = R.string.chat_apps_empty_body

    @Composable
    override fun Content(platform: PlatformContext, params: Map<String, String>) = Unit
}

/**
 * Two bundled apps, one premium install whose entitlement has lapsed, and one this build
 * has no code for -- every shape a Store row takes.
 */
private val PREVIEW_APPS = listOf(
    StoreAppOut(id = "todo", name = "Todo", icon = "", premium = false, installed = false),
    StoreAppOut(id = "notes", name = "Notes", icon = "", premium = true, installed = true, entitled = true),
    StoreAppOut(id = "diary", name = "Diary", icon = "", premium = true, installed = true, entitled = false),
    StoreAppOut(id = "wallet", name = "Wallet", icon = "👛", premium = false, installed = false),
)

@Preview(name = "Store, light", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun StoreScreenPreviewLight() = StoreScreenPreview(darkTheme = false)

@Preview(name = "Store, dark", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun StoreScreenPreviewDark() = StoreScreenPreview(darkTheme = true)

/**
 * The state no happy-path preview shows: a failed install standing over the catalogue it
 * failed on, with that row's own button disabled while its request is still out. Both
 * halves come from one [StoreContent], which is why `pending` lives inside it.
 */
@Preview(name = "Store, error over content", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun StoreScreenPreviewFailing() = StoreScreenPreview(
    darkTheme = false,
    error = UserMessage(com.superin.platform.sdk.R.string.superin_error_network),
    pending = setOf("todo"),
)

@Composable
private fun StoreScreenPreview(darkTheme: Boolean, error: UserMessage? = null, pending: Set<String> = emptySet()) {
    SuperinTheme(darkTheme = darkTheme) {
        StoreScreen(
            state = ScreenState.Data(StoreContent(PREVIEW_APPS, pending), error = error),
            bundled = mapOf("todo" to PreviewEntry, "notes" to PreviewEntry, "diary" to PreviewAppEntry),
            onRefresh = {},
            onInstall = {},
            onOpenApp = {},
            onOpenDetails = {},
        )
    }
}
