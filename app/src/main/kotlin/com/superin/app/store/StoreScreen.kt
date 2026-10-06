package com.superin.app.store

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.app.R
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.CapsuleSegmentedControl
import com.superin.platform.sdk.ui.LargeTitle
import com.superin.platform.sdk.ui.ScreenContent
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.SuperinMessageSnackbar
import com.superin.platform.sdk.ui.SuperinScaffold
import com.superin.platform.sdk.ui.isRefreshing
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
    snackbarHostState: SnackbarHostState,
    onOpenApp: (appId: String) -> Unit,
    onPrompt: (text: String, sendNow: Boolean) -> Unit,
    onToggleNotifications: (appId: String, enabled: Boolean) -> Unit,
    onSheetShown: (appId: String?) -> Unit = {},
) {
    val state = vm.state.collectAsStateWithLifecycle().value
    // The app whose tile pops: the last one installed, kept until the next install so a
    // recomposition with the same key does not replay.
    var popping by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(vm) { vm.installed.collect { popping = it } }
    val notificationPrefs by notifications.prefs.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { notifications.refreshIfUnloaded() }
    var detailsFor by rememberSaveable { mutableStateOf<String?>(null) }
    val sheetOpen = shownDetail(detailsFor, state.apps, bundled) != null
    // A failed reload is not a failed tap: it keeps the screen's snackbar, Retry and all.
    val detailsError = (state as? ScreenState.Data)?.takeIf { sheetOpen && !it.reloadFailed }?.error
    StoreScreen(
        state = state,
        bundled = bundled,
        snackbarHostState = snackbarHostState,
        onRefresh = vm::refresh,
        onInstall = vm::install,
        onErrorShown = vm::errorShown,
        sheetOpen = sheetOpen,
        onOpenApp = onOpenApp,
        onOpenDetails = { detailsFor = it },
        popping = popping,
        onPopped = { popping = null },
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
        popping = popping,
        onPopped = { popping = null },
        onSheetShown = onSheetShown,
        onDismiss = { detailsFor = null },
    )
}

private const val SEGMENT_ALL = 0
private const val SEGMENT_INSTALLED = 1

/**
 * @param bundled app id -> that plugin's `AppEntry`, for the plugins this build actually
 *   ships. An id absent from the map is an app the server offers and this APK has no
 *   code for; it gets no description (there is no resource to read) and cannot be
 *   installed or opened, because installing would grant an entitlement for code the user
 *   does not have. Told to update rather than hidden: a user who heard about a feature
 *   should learn why it is missing instead of finding nothing.
 */
@Composable
fun StoreScreen(
    state: ScreenState<StoreContent>,
    bundled: Map<String, AppEntry>,
    snackbarHostState: SnackbarHostState,
    onRefresh: () -> Unit,
    onInstall: (appId: String) -> Unit,
    onErrorShown: () -> Unit,
    sheetOpen: Boolean = false,
    onOpenApp: (appId: String) -> Unit,
    onOpenDetails: (appId: String) -> Unit,
    popping: String? = null,
    onPopped: () -> Unit = {},
) {
    val data = state as? ScreenState.Data
    // The open detail sheet shows the error inline, so the screen's snackbar would only run out unseen.
    val message = data?.error.takeIf { !sheetOpen }
    // Drawn under the floating chrome (spec §2): the scaffold's padding is LocalChromeInsets.
    SuperinScaffold { padding ->
        // `modifier` reaches only Loading and Error; Data lays out its own list with contentPadding,
        // so the two paddings never stack.
        ScreenContent(state, onRetry = onRefresh, modifier = Modifier.fillMaxSize().padding(padding)) { content, _ ->
            StoreData(
                content = content,
                refreshing = state.isRefreshing,
                bundled = bundled,
                padding = padding,
                onRefresh = onRefresh,
                onInstall = onInstall,
                onOpenApp = onOpenApp,
                onOpenDetails = onOpenDetails,
                popping = popping,
                onPopped = onPopped,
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StoreData(
    content: StoreContent,
    refreshing: Boolean,
    bundled: Map<String, AppEntry>,
    padding: PaddingValues,
    onRefresh: () -> Unit,
    onInstall: (appId: String) -> Unit,
    onOpenApp: (appId: String) -> Unit,
    onOpenDetails: (appId: String) -> Unit,
    popping: String?,
    onPopped: () -> Unit,
) {
    // Saveable: a rotation must not silently drop the user back to "All".
    var segment by rememberSaveable { mutableIntStateOf(SEGMENT_ALL) }
    val visibleApps = if (segment == SEGMENT_INSTALLED) content.apps.filter { it.installed } else content.apps
    // Hidden off "All". Task 6's search hides it while a query is typed, by gating it here too.
    val featured = featuredApp(content.apps, bundled).takeIf { segment == SEGMENT_ALL }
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
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
            item(key = "title") { LargeTitle(stringResource(R.string.store_title)) }
            item(key = "segments") {
                CapsuleSegmentedControl(
                    options = listOf(
                        stringResource(R.string.store_filter_all),
                        stringResource(R.string.store_filter_installed),
                    ),
                    selectedIndex = segment,
                    onSelect = { segment = it },
                    modifier = Modifier.padding(horizontal = Spacing.screenMargin, vertical = Spacing.sm),
                )
            }
            featured?.let { app ->
                item(key = "featured") {
                    FeaturedCard(
                        app = app,
                        entry = bundled.getValue(app.id),
                        bundled = bundled,
                        busy = app.id in content.pending,
                        onOpenDetails = { onOpenDetails(app.id) },
                        onAction = { onInstall(app.id) },
                        modifier = Modifier.padding(vertical = Spacing.sm),
                    )
                }
            }
            if (segment == SEGMENT_ALL) {
                item(key = "all-apps") { StoreSectionTitle(stringResource(R.string.store_all_apps)) }
            }
            itemsIndexed(visibleApps, key = { _, app -> app.id }) { index, app ->
                StoreAppRow(
                    app = app,
                    bundled = bundled,
                    index = index,
                    count = visibleApps.size,
                    busy = app.id in content.pending,
                    popKey = popping.takeIf { it == app.id },
                    onPopped = onPopped,
                    onOpenDetails = { onOpenDetails(app.id) },
                    onAction = { action -> if (action == StoreAction.Open) onOpenApp(app.id) else onInstall(app.id) },
                )
            }
        }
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
            snackbarHostState = remember { SnackbarHostState() },
            onRefresh = {},
            onInstall = {},
            onErrorShown = {},
            onOpenApp = {},
            onOpenDetails = {},
        )
    }
}
