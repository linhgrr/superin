package com.superin.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.superin.app.activity.ActivityRoute
import com.superin.app.activity.ActivityTarget
import com.superin.app.activity.ActivityViewModel
import com.superin.app.activity.latest
import com.superin.app.auth.AuthViewModel
import com.superin.app.auth.CredentialManagerGoogleIdTokenProvider
import com.superin.app.auth.IntroStore
import com.superin.app.auth.SignInRoute
import com.superin.app.auth.UserIdentityStore
import com.superin.app.billing.BillingRoute
import com.superin.app.billing.BillingViewModel
import com.superin.app.chat.ChatRoute
import com.superin.app.chat.ChatViewModel
import com.superin.app.push.NotificationPresenter
import com.superin.app.store.AppsRoute
import com.superin.app.store.FirstAppsGate
import com.superin.app.store.NotificationsViewModel
import com.superin.app.store.StoreRoute
import com.superin.app.store.StoreViewModel
import com.superin.app.store.apps
import com.superin.app.store.isFreshSignIn
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppRegistry
import com.superin.platform.sdk.ui.LocalChromeInsets
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.appNameOf
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import com.superin.platform.sdk.R as SdkR

internal val SignedInMaxWidth = 840.dp
internal val SignedOutMaxWidth = 600.dp

/** A reading measure for the chat transcript inside the 840 dp shell column. */
internal val ChatMaxWidth = 720.dp
internal const val SHELL_CONTENT_TAG = "shell_content"

/**
 * R7-4: [content] in a centred column of at most [maxWidth], on the theme's surface so the gutters are not the window's.
 * [modifier] lands on the outer box after the background, so insets pad the window's edges and the gutters stay painted.
 */
@Composable
internal fun CenteredColumn(maxWidth: Dp, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).then(modifier),
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(Modifier.widthIn(max = maxWidth).fillMaxHeight()) { content() }
    }
}

/**
 * The billing route's optional query argument: the app whose Install sent the user to the
 * paywall. Named once so the pattern, the navigate call and the read cannot drift apart.
 */
private const val INSTALL_APP_ID_ARG = "installAppId"

// Pushed details that belong to a tab, keyed by route: the tab stays lit on them, and on a
// plugin opened from them (the entry under that plugin is the detail, not the tab).
private val DETAIL_TABS = mapOf("activity" to "apps")

class MainActivity : AppCompatActivity() {
    private val deepLinkRoute = androidx.compose.runtime.mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        deepLinkRoute.value = intent.getStringExtra(NotificationPresenter.EXTRA_DEEP_LINK_ROUTE)
        // The composables below never see the Application subclass -- they take the
        // graph. Keeps the "deps are handed down from the root" rule enforceable by
        // signature rather than by review.
        val graph = (application as SuperinApp).graph
        setContent {
            SuperinTheme {
                val signedIn by graph.tokenStore.isSignedIn.collectAsStateWithLifecycle()
                // The signed-in user's name and email, for the Profile screen. Built here
                // beside the credential provider below rather than in AppGraph -- both are
                // the Activity's Android-context auth wiring, and it keeps this out of the
                // graph a JVM navigation test constructs.
                val identityStore = remember { UserIdentityStore(applicationContext) }
                // Device-level and never cleared on sign-out: a returning user opens on sign-in.
                val introStore = remember { IntroStore(applicationContext) }
                var introSeen by rememberSaveable { mutableStateOf(introStore.seen()) }
                // These are Activity-scoped: chat is hoisted out of the NavHost (see Shell
                // for why the destination can no longer own it), while store and notification
                // preferences must outlive tab switches. What a signed-out account left in
                // any of them has to be dropped explicitly.
                //
                // Here rather than at the sign-out button, because a failed token
                // refresh signs the user out too (PlatformHttp clears the store); and
                // here rather than inside Shell, because Shell has already left the
                // composition by the time the flag flips.
                val chatViewModel: ChatViewModel = viewModel { ChatViewModel(graph.chatApi) }
                val storeViewModel: StoreViewModel = viewModel {
                    StoreViewModel(
                        api = graph.storeApi,
                        entitlementRejected = graph.http.entitlementRejected,
                    )
                }
                val notificationsViewModel: NotificationsViewModel = viewModel {
                    NotificationsViewModel(graph.notificationApi)
                }
                val activityViewModel: ActivityViewModel = viewModel { ActivityViewModel(graph.activityApi) }
                val profileViewModel: ProfileViewModel = viewModel {
                    ProfileViewModel(graph.authService::deleteAccount, identityStore::load)
                }
                // Shell-level, like the two above: the reconciliation observer in Shell and
                // BillingRoute both need to share the one instance, and a Route-scoped VM
                // would die every time BillingRoute leaves the back stack -- taking the
                // catalogue-refresh wiring below with it.
                val billingViewModel: BillingViewModel = viewModel {
                    BillingViewModel(
                        billing = graph.billingClient,
                        api = graph.billingApi,
                        // A catalogue load, an install, a plugin's 403: each a fresher server
                        // answer than the plan read the tiles follow, so the plan is re-read.
                        planStale = storeViewModel.planStale,
                        // The catalogue unlocks, and Chat's exhausted-quota row -- it described
                        // the plan just replaced -- clears.
                        onEntitlementChanged = {
                            storeViewModel.refresh()
                            chatViewModel.clearQuota()
                        },
                    )
                }
                LaunchedEffect(signedIn) {
                    if (signedIn) {
                        billingViewModel.signIn()
                    } else {
                        chatViewModel.signOut()
                        storeViewModel.signOut()
                        notificationsViewModel.signOut()
                        profileViewModel.signOut()
                        activityViewModel.signOut()
                        billingViewModel.signOut()
                        // The one place every session end routes through -- logout, account
                        // deletion, or a failed token refresh -- so the last user's name and
                        // email are cleared here too, not at the sign-out button.
                        identityStore.clear()
                    }
                }
                // One source for "may this premium app open": the plan billing last read,
                // the same value Profile shows. Every My apps tile and chat card follows it
                // the moment it moves -- foreground, chat turn, purchase -- rather than
                // waiting for a catalogue reload that only a verify used to trigger. Beside
                // the two ViewModels, not in Shell: it must hold across Shell leaving the
                // composition at sign-out. Here rather than in either ViewModel: each would
                // need the other at construction (the reverse rides `planStale` above).
                LaunchedEffect(billingViewModel, storeViewModel) {
                    billingViewModel.uiState
                        .map { it.entitlement?.premiumActive }
                        .distinctUntilChanged()
                        .collect(storeViewModel::premiumChanged)
                }
                // R6-2: the first-apps offer follows a sign-in seen in this process, not a cold start with a session.
                var lastSignedIn by rememberSaveable { mutableStateOf<Boolean?>(null) }
                var offerFirstApps by rememberSaveable { mutableStateOf(false) }
                LaunchedEffect(signedIn) {
                    if (isFreshSignIn(lastSignedIn, signedIn)) offerFirstApps = true
                    if (!signedIn) offerFirstApps = false
                    lastSignedIn = signedIn
                }
                val entries = remember { AppRegistry.load() }
                // Derived, not just the flag: the effect above runs after the composition where signedIn first
                // turns true, and the flag alone would mount the Shell for that frame before the gate replaces it.
                val showFirstApps = offerFirstApps || isFreshSignIn(lastSignedIn, signedIn)
                if (signedIn) {
                    val bundled = remember(entries) { entries.associateBy { it.appId } }
                    if (showFirstApps) {
                        FirstAppsGate(storeViewModel, bundled, onDone = { offerFirstApps = false })
                    } else {
                        Shell(
                            graph,
                            chatViewModel,
                            storeViewModel,
                            billingViewModel,
                            notificationsViewModel,
                            profileViewModel,
                            activityViewModel,
                            entries,
                            identityStore,
                            deepLinkRoute = deepLinkRoute.value,
                            onDeepLinkHandled = { deepLinkRoute.value = null },
                        )
                    }
                } else {
                    val authViewModel: AuthViewModel = viewModel {
                        AuthViewModel(
                            provider = CredentialManagerGoogleIdTokenProvider(
                                // Must be the Activity, not applicationContext: Credential
                                // Manager launches the account-picker selector UI and throws
                                // "Failed to launch the selector UI" without an Activity context.
                                this@MainActivity,
                                BuildConfig.GOOGLE_WEB_CLIENT_ID,
                            ),
                            authService = graph.authService,
                            deviceId = graph.deviceId,
                            saveIdentity = identityStore::save,
                        )
                    }
                    SignInRoute(
                        authViewModel,
                        introSeen,
                        onIntroSeen = {
                            introStore.markSeen()
                            introSeen = true
                        },
                        entries,
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(NotificationPresenter.EXTRA_DEEP_LINK_ROUTE)?.let { deepLinkRoute.value = it }
    }
}

/**
 * Navigates to a bottom-bar tab's own screen.
 *
 * Deliberately NOT the `saveState`/`restoreState` idiom from Google's samples. That one
 * is written for a graph where every destination belongs to exactly one tab's nested
 * graph; here a plugin route is a top-level destination reachable from three different
 * tabs, so it is saved into whichever tab happened to launch it. With the stack
 * `[chat, store, apps/todo]`, tapping *Store* popped both `apps/todo` and `store` into
 * Store's saved back stack and `restoreState` put them straight back — the tab tap
 * landed the user back on the plugin they were trying to leave (reproduced on device,
 * and by `ShellNavigationTest`).
 *
 * Popping to the start destination makes the rule the user asked for — a bar button
 * returns you to that tab — true by construction: the stack after a tap is `[chat]` or
 * `[chat, tab]`, never a plugin. The cost is that the tab's screen is recreated on
 * every switch, which is why the chat transcript now lives in an Activity-scoped
 * ViewModel (see [MainActivity]) instead of in the destination.
 */
private fun NavController.openTab(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id)
        launchSingleTop = true
    }
}

@Composable
internal fun Shell(
    graph: AppGraph,
    chatViewModel: ChatViewModel,
    storeViewModel: StoreViewModel,
    billingViewModel: BillingViewModel,
    notificationsViewModel: NotificationsViewModel,
    profileViewModel: ProfileViewModel,
    activityViewModel: ActivityViewModel,
    entries: List<AppEntry>,
    identityStore: UserIdentityStore,
    deepLinkRoute: String?,
    onDeepLinkHandled: () -> Unit,
) {
    val navController = rememberNavController()
    val shellScope = rememberCoroutineScope()
    // appId -> that plugin's whole AppEntry, for every app on this build's classpath.
    // One value rather than a bundled-id set plus a lookup table per field: the keys are
    // "what this build bundles" (routeForCard, routeForApp) and the entry carries every
    // per-plugin fact the screens then want off it -- `iconRes` for appIconOf, and
    // `descriptionRes` for the Store row, which lives in the plugin's own values/ so it
    // translates with the plugin rather than from the host's strings.xml. A set and one
    // map per field would be three things to keep in step. Remembered so the identity is
    // stable across recompositions of Shell.
    val bundled = remember(entries) { entries.associateBy { it.appId } }
    // The tab the user is *inside*, which on a plugin route is the tab that launched
    // it: a plugin screen is a detail pushed over a tab, not a fifth tab. Lighting that
    // tab is what makes the screen's two exits one model instead of two unexplained
    // ones -- the Back circle returns to the tab below, and so does tapping
    // that tab in the bar. It is also why the bar stays on screen on a plugin route
    // rather than being hidden: it is usable from there, and now says where "there" is.
    //
    // Read off the back stack rather than latched into a remembered variable. The stack
    // *is* the record of which tab launched the plugin; it is saved and restored across
    // a configuration change and process death by NavController itself, and it cannot
    // drift from where the user actually is the way a second copy of the fact could.
    //
    // The current entry and the one beneath it, not the whole stack: `currentBackStack`
    // is @RestrictTo(LIBRARY_GROUP), so a navigation bump could change or drop it with
    // no compile error here. Two entries is exhaustive rather than near enough --
    // openTab pops to the start destination, and a plugin is handed a PlatformContext
    // and params but never the NavController, so it cannot push anything of its own.
    // Every reachable stack is therefore [chat], [chat, tab], [chat, tab, plugin],
    // [chat, plugin], [chat, apps, activity] or [chat, apps, activity, plugin]. The entry
    // under a plugin is its launching tab or a detail that names its tab (DETAIL_TABS), so
    // two entries stay exhaustive and Activity keeps My apps lit, plugin or not.
    //
    // Not `visibleEntries`, which is also public and looks like the direct swap: it
    // filters the stack by lifecycle, so it holds both entries mid-transition and only
    // the plugin once one settles, which would make the lit tab follow the animation.
    //
    // The fallback covers the frames before the NavHost has set its graph, and a plugin
    // route somehow entered with no tab beneath it: the start destination is the first
    // tab (see NavHost below), so it lights the tab the stack is rooted in rather than
    // leaving the bar blank -- which is the defect this replaced.
    val currentEntry by navController.currentBackStackEntryAsState()
    val selectedTab = listOfNotNull(currentEntry, navController.previousBackStackEntry)
        .firstNotNullOfOrNull { entry ->
            val route = entry.destination.route
            TABS.find { it.route == route }?.route ?: DETAIL_TABS[route]
        }
        ?: TABS.first().route
    // The catalogue's one entry point, and what repopulates it after a sign-out cleared it.
    // Why it asks to load only when unloaded, rather than refreshing outright: this effect
    // is rebuilt on every configuration change and the ViewModel is not -- see
    // StoreViewModel.refreshIfUnloaded.
    LaunchedEffect(Unit) { storeViewModel.refreshIfUnloaded() }
    // A chat card routes on the user's actual per-app entitlement, not on what merely
    // ships in this build (see AppRegistry.load() below). Derived in the ViewModel, not
    // here: it is the input to routeForCard, so it is a routing decision and does not
    // belong in a file a screen redesign may rewrite. Null means "not known yet", which
    // routeForCard falls back from rather than reading as "nothing is installed".
    val entitledAppIds by storeViewModel.entitledAppIds.collectAsStateWithLifecycle()
    // One collector, two readers: the chat cards' app names and the Chat screen's catalogue.
    // Collected here rather than a second time downstream, where two copies of one flow
    // would be two things to keep in step.
    val storeState by storeViewModel.state.collectAsStateWithLifecycle()
    // Read here only for My apps' recent-activity row; ActivityRoute still collects its own.
    val activityState by activityViewModel.state.collectAsStateWithLifecycle()
    val openActivityTarget = { target: ActivityTarget ->
        when (target) {
            is ActivityTarget.Route -> navController.navigate(target.route)
            is ActivityTarget.Conversation -> {
                navController.openTab("chat")
                chatViewModel.loadConversation(target.id)
            }
        }
    }
    val givenName = remember(identityStore) { identityStore.load().givenName }
    // Profile reads the plan off the billing VM's state so a subscriber is not offered the
    // paywall again; the value crosses, the ViewModel does not.
    val billingState by billingViewModel.uiState.collectAsStateWithLifecycle()
    // The allowance Chat and Profile show is only as fresh as the last read of the plan, and a
    // turn is what spends it: re-read once a send settles, and when a refusal says it is gone.
    // Collected in an effect, not composed, so a streaming reply does not recompose the Shell
    // once per delta. Each value is compared with the one before it, so the one a new collector
    // is handed first -- this composition's, or a recreated Activity's -- fires nothing. The
    // flow conflates, but a turn suspends on the network between true and false, so the
    // collector sees both.
    LaunchedEffect(chatViewModel, billingViewModel) {
        var last = chatViewModel.state.value
        chatViewModel.state.collect { now ->
            val settled = last.streaming && !now.streaming
            val refused = !last.quotaExhausted && now.quotaExhausted
            if (settled || refused) billingViewModel.refreshEntitlement()
            last = now
        }
    }

    // An app the agent installed from chat lands in the catalogue as the Store's own install would, so
    // My apps, card routing and entitledAppIds update at once.
    LaunchedEffect(chatViewModel, storeViewModel) {
        // A plain LaunchedEffect: the flow has no replay, so a lifecycle-scoped collector would drop an event while stopped.
        chatViewModel.appsInstalled.collect { storeViewModel.installedByAgent(it) }
    }

    // The one place an Install-on-premium tap and the billing screen meet: StoreViewModel
    // has no NavController to push with, so it emits the appId and this collector is what
    // turns that into a nav call. At Shell, not inside StoreRoute or StoreScreen -- neither
    // needs to change for this wiring to exist. The appId rides along as the paywall's
    // installAppId, so the Install the user tapped finishes once the purchase verifies --
    // see the "billing" destination below.
    LaunchedEffect(Unit) {
        storeViewModel.openBilling.collect { appId ->
            navController.navigate("billing?$INSTALL_APP_ID_ARG=$appId") { launchSingleTop = true }
        }
    }

    // Asked after installing an app that notifies and when a notification switch goes on. A
    // denial is final for the OS dialog; the switch itself still records intent.
    val askNotificationPermission = rememberNotificationPermissionAsk()
    val onToggleNotifications = { appId: String, enabled: Boolean ->
        if (enabled) askNotificationPermission()
        notificationsViewModel.setEnabled(appId, enabled)
    }
    // "Superin can now use X": the install lands as an ability, with the first example one tap
    // from Chat. Skipped on Chat itself, whose own card already says it.
    val snackbarHostState = remember { SnackbarHostState() }
    val onChatTab by rememberUpdatedState(selectedTab == "chat")
    // Arriving on Chat takes a banner that is still up with it: the user went where the banner
    // would have sent them.
    // Every banner, the queued ones too: cancelling a suspended showSnackbar drops its queue entry,
    // where dismissing only the current one would let the next surface on Chat.
    val banners = remember { mutableListOf<Job>() }
    LaunchedEffect(onChatTab) {
        if (onChatTab) {
            banners.toList().forEach { it.cancel() }
            snackbarHostState.currentSnackbarData?.dismiss()
        }
    }
    // The app whose detail sheet is open, reported by the Store and My apps routes. The sheet is
    // its own window, so a banner would draw under its scrim and time out unseen -- and its own
    // *Try saying* chips already do the banner's job.
    var sheetFor by remember { mutableStateOf<String?>(null) }
    // Read through LocalResources, not the context: a configuration change (the language dialog)
    // must word the next banner in the new locale, and this collector outlives compositions.
    val resources by rememberUpdatedState(LocalResources.current)
    LaunchedEffect(Unit) {
        storeViewModel.installed.collect { id ->
            val app = storeViewModel.state.value.apps.firstOrNull { it.id == id } ?: return@collect
            if (app.notifications == true) askNotificationPermission()
            val entry = bundled[id] ?: return@collect
            if (onChatTab || sheetFor == id) return@collect
            val prompt = entry.prompts.firstOrNull() ?: return@collect
            val promptText = resources.getString(prompt.textRes)
            // Its own coroutine: showSnackbar suspends until the banner goes (10 s or more), and the
            // next install's permission ask must not wait behind it. The host queues the banners.
            val banner = launch {
                val result = snackbarHostState.showSnackbar(
                    message = resources.getString(
                        R.string.store_installed_banner,
                        appNameOf(id, bundled, app.name, resources),
                        promptText,
                    ),
                    actionLabel = resources.getString(R.string.store_installed_try),
                    duration = SnackbarDuration.Long,
                )
                if (result == SnackbarResult.ActionPerformed) {
                    navController.openTab("chat")
                    chatViewModel.requestPrompt(promptText, prompt.sendNow)
                }
            }
            banners += banner
            banner.invokeOnCompletion { banners -= banner }
        }
    }

    // Runs even when BillingRoute is not on screen: a purchase can verify while the user is
    // back in Chat, and onEntitlementChanged (catalogue refresh) has to fire regardless --
    // onPurchased (navigation) only fires when BillingRoute's LaunchedEffect is there to
    // collect `purchased`. ON_START rather than a LaunchedEffect keyed on Unit: this has to
    // re-run every time the Activity comes back to the foreground (app switcher, lock
    // screen), not just once for the life of the composition.
    //
    // Play's in-app messages ("your payment was declined") on every return too, as Play
    // recommends -- at ON_RESUME, since Play draws over the window and needs its token. Play
    // decides whether there is anything to show and how often.
    val lifecycleOwner = LocalLifecycleOwner.current
    val activity = LocalActivity.current
    DisposableEffect(lifecycleOwner, activity) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> billingViewModel.reconcile()
                // Posted: at a cold start this resume replays before the first layout, and
                // Play is handed the window's on-screen rect.
                Lifecycle.Event.ON_RESUME -> activity?.let { a ->
                    a.window.decorView.post { billingViewModel.showInAppMessages(a) }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // The floating chrome a tab root lays out against (spec §2): top = the status bar plus the gap
    // that levels a 44 dp circle with the 34 sp large title beside it; bottom = the navigation bar
    // plus the tab bar's clearance. A WindowInsets, so a screen's accessory can union it with the IME.
    val statusBars = WindowInsets.statusBars
    val navigationBars = WindowInsets.navigationBars
    val chromeInsets = remember(statusBars, navigationBars) {
        statusBars.only(WindowInsetsSides.Top)
            .add(navigationBars.only(WindowInsetsSides.Bottom))
            .add(WindowInsets(top = Spacing.sm, bottom = TabBarClearance))
    }
    // LocalContentColor too: the Scaffold that used to wrap the routes provided onBackground, and
    // without it every Text with no colour of its own (Profile's settings rows) fell back to black.
    CompositionLocalProvider(
        LocalChromeInsets provides chromeInsets,
        LocalContentColor provides MaterialTheme.colorScheme.onBackground,
    ) {
        // No bottomBar and no rail (spec §2): content draws under the floating bar, which sits over
        // it -- centred and capped on a wide window, so one bar serves every width. It stays put
        // behind the keyboard: only the navigation bar inset lifts it.
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            // The first tab, named once: openTab()'s pop target, the selected-tab fallback above and
            // this all mean "the tab the stack is rooted in".
            NavHost(
                navController,
                startDestination = TABS.first().route,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .widthIn(max = SignedInMaxWidth)
                    .fillMaxHeight()
                    .testTag(SHELL_CONTENT_TAG),
                // A plain cross-fade on the shared spec, not Navigation's 700 ms default; no slide, so
                // the floating chrome (bar, circles) stays put while the route under it changes.
                enterTransition = { fadeIn(Motion.fast()) },
                exitTransition = { fadeOut(Motion.fast()) },
                popEnterTransition = { fadeIn(Motion.fast()) },
                popExitTransition = { fadeOut(Motion.fast()) },
            ) {
                composable("chat") {
                    // Spec 1: a centred 720 dp column on wide screens; a no-op on a phone.
                    // Chat draws under the floating bar (F3): its scaffold pads by LocalChromeInsets.
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                        Box(Modifier.widthIn(max = ChatMaxWidth)) {
                            ChatRoute(
                                chatViewModel,
                                platform = graph.platformContext,
                                entitledAppIds = entitledAppIds,
                                bundled = bundled,
                                apps = storeState.apps,
                                pendingInstalls = (storeState as? ScreenState.Data)?.value?.pending.orEmpty(),
                                givenName = givenName,
                                // A null entitlement is unknown, treated as free -- the same reading
                                // the Profile route below gives it.
                                entitlement = billingState.entitlement,
                                onOpen = { route -> navController.navigate(route) },
                                onUpgrade = { navController.navigate("billing") { launchSingleTop = true } },
                                onInstall = storeViewModel::install,
                                onBrowseStore = { navController.openTab("store") },
                                onUninstall = storeViewModel::uninstall,
                                onOpenApp = { appId -> navController.navigate(AppRegistry.routeOf(appId)) },
                            )
                        }
                    }
                }
                composable("store") {
                    StoreRoute(
                        storeViewModel,
                        notificationsViewModel,
                        bundled,
                        snackbarHostState,
                        onOpenApp = { appId -> navController.navigate(AppRegistry.routeOf(appId)) },
                        onPrompt = { text, sendNow ->
                            navController.openTab("chat")
                            chatViewModel.requestPrompt(text, sendNow)
                        },
                        onToggleNotifications = onToggleNotifications,
                        onSheetShown = { sheetFor = it },
                    )
                }
                composable("apps") {
                    AppsRoute(
                        storeViewModel,
                        notificationsViewModel,
                        latestActivity = activityState.latest,
                        onRefreshActivity = activityViewModel::refresh,
                        bundled,
                        snackbarHostState,
                        onOpenApp = { appId -> navController.navigate(AppRegistry.routeOf(appId)) },
                        onOpenActivity = { navController.navigate("activity") },
                        // The same tap the bar's Store button performs, through the same
                        // function: two ways to reach one tab must not drift apart.
                        onBrowseStore = { navController.openTab("store") },
                        onPrompt = { text, sendNow ->
                            navController.openTab("chat")
                            chatViewModel.requestPrompt(text, sendNow)
                        },
                        onToggleNotifications = onToggleNotifications,
                        onSheetShown = { sheetFor = it },
                    )
                }
                composable("profile") {
                    ProfileRoute(
                        vm = profileViewModel,
                        onSignOut = { shellScope.launch { graph.authService.logout() } },
                        entitlement = billingState.entitlement,
                        onUpgrade = { navController.navigate("billing") { launchSingleTop = true } },
                    )
                }
                // A pushed detail over My apps (spec §1, §4): Back circle, large title, under the bar.
                composable("activity") {
                    // The entry's lifecycle, as the plugin Back circle: a double tap pops once.
                    DetailChrome(onBack = dropUnlessResumed { navController.popBackStack() }, onAskSuperin = null) {
                        ActivityRoute(
                            activityViewModel,
                            bundled = bundled,
                            apps = storeState.apps,
                            entitledAppIds = entitledAppIds,
                            onOpen = openActivityTarget,
                        )
                    }
                }
                // A pushed detail, like a plugin route, not a fifth tab -- see TABS.
                //
                // installAppId is set only when an Install on a premium row opened the
                // paywall (the openBilling collector above). With it, that install runs the
                // moment the purchase verifies -- the user finishes the action they started
                // instead of being dropped back on the Store to find the row and tap Install
                // again. Collected here rather than on the success CTA, so the app is
                // installed whether or not they tap through. Profile's and Chat's Upgrade
                // navigate to plain "billing", which the nullable query argument still
                // matches, so they arrive with null and install nothing.
                //
                // Scoped to this back-stack entry: leaving the paywall before the verify
                // ends it. A second collector of `purchased` beside BillingRoute's is fine --
                // it has no replay, so neither sees an earlier visit's purchase.
                // onEntitlementChanged refreshes the catalogue just before `purchased`
                // emits, and StoreViewModel.install re-asks a refresh still in flight.
                composable(
                    "billing?$INSTALL_APP_ID_ARG={$INSTALL_APP_ID_ARG}",
                    arguments = listOf(
                        navArgument(INSTALL_APP_ID_ARG) {
                            type = NavType.StringType
                            nullable = true
                        },
                    ),
                ) { entry ->
                    val installAppId = entry.arguments?.getString(INSTALL_APP_ID_ARG)
                    if (installAppId != null) {
                        LaunchedEffect(installAppId) {
                            billingViewModel.purchased.collect { storeViewModel.install(installAppId) }
                        }
                    }
                    // The paywall's way out is a Close circle where Back sits (spec §4), with no Ask beside it.
                    DetailChrome(
                        onBack = dropUnlessResumed { navController.popBackStack() },
                        onAskSuperin = null,
                        backIcon = SdkR.drawable.superin_ic_close,
                        backDescription = stringResource(R.string.billing_cd_close),
                    ) {
                        BillingRoute(billingViewModel, onPurchased = { navController.popBackStack() })
                    }
                }
                pluginDestinations(
                    entries = entries,
                    platform = graph.platformContext,
                    onBack = { navController.popBackStack() },
                    onAskSuperin = {
                        navController.openTab("chat")
                        chatViewModel.requestComposerFocus()
                    },
                )
            }
            CapsuleTabBar(
                tabs = TABS,
                selected = selectedTab,
                onSelect = { navController.openTab(it) },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(horizontal = Spacing.screenMargin)
                    .padding(bottom = Spacing.sm),
            )
            // Above the bar, not behind it: the host is lifted by the same bottom chrome.
            SnackbarHost(
                snackbarHostState,
                Modifier.align(Alignment.BottomCenter).windowInsetsPadding(chromeInsets.only(WindowInsetsSides.Bottom)),
            ) { Snackbar(it, shape = PillShape) }
        }
    }

    LaunchedEffect(deepLinkRoute, entitledAppIds) {
        val route = deepLinkRoute ?: return@LaunchedEffect
        val pluginId = AppRegistry.appIdOfRoute(route)
        if (pluginId != null) {
            val entitled = entitledAppIds ?: return@LaunchedEffect
            if (pluginId !in entitled || pluginId !in bundled) {
                navController.openTab("store")
                onDeepLinkHandled()
                return@LaunchedEffect
            }
        }
        // A malformed or stale route must not crash the shell.
        runCatching {
            val top = navController.currentBackStackEntry?.destination
            navController.navigate(route) {
                // A push or link for the plugin already on top is a new visit: launchSingleTop would keep the screen,
                // which has already taken the same params (a push tapped twice) and does nothing with them again.
                if (pluginId != null && top?.route == AppRegistry.routePatternOf(pluginId)) {
                    popUpTo(top.id) { inclusive = true }
                } else {
                    launchSingleTop = true
                }
            }
        }
        onDeepLinkHandled()
    }
}
