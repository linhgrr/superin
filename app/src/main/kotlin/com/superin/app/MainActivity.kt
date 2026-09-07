package com.superin.app

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.superin.app.ui.AppsScreen
import com.superin.app.ui.ChatScreen
import com.superin.app.ui.ProfileScreen
import com.superin.app.ui.SignInScreen
import com.superin.app.ui.StoreScreen
import com.superin.platform.sdk.AppRegistry
import com.superin.platform.sdk.ui.theme.SuperinTheme
import kotlinx.coroutines.launch

private data class Tab(
    val route: String,
    @StringRes val label: Int,
    @DrawableRes val icon: Int,
)

private val TABS = listOf(
    Tab("chat", R.string.tab_chat, com.superin.platform.sdk.R.drawable.superin_ic_chat),
    Tab("store", R.string.tab_store, com.superin.platform.sdk.R.drawable.superin_ic_storefront),
    Tab("apps", R.string.tab_apps, com.superin.platform.sdk.R.drawable.superin_ic_apps),
    Tab("profile", R.string.tab_profile, com.superin.platform.sdk.R.drawable.superin_ic_account_circle),
)

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // The composables below never see the Application subclass -- they take the
        // graph. Keeps the "deps are handed down from the root" rule enforceable by
        // signature rather than by review.
        val graph = (application as SuperinApp).graph
        setContent {
            SuperinTheme {
                val signedIn by graph.tokenStore.isSignedIn.collectAsStateWithLifecycle()
                // Both are Activity-scoped: the chat one hoisted out of the NavHost
                // (see Shell for why the destination can no longer own it), the store
                // one always was. That store outlives a sign-out just as it outlives a
                // tab switch, so what the signed-out account left in either -- a
                // transcript, and a catalogue with the entitlements someone paid for --
                // has to be dropped explicitly.
                //
                // Here rather than at the sign-out button, because a failed token
                // refresh signs the user out too (PlatformHttp clears the store); and
                // here rather than inside Shell, because Shell has already left the
                // composition by the time the flag flips.
                val chatViewModel: ChatViewModel = viewModel { ChatViewModel(graph.chatApi) }
                val storeViewModel: StoreViewModel = viewModel { StoreViewModel(graph.storeApi) }
                LaunchedEffect(signedIn) {
                    if (!signedIn) {
                        chatViewModel.signOut()
                        storeViewModel.signOut()
                    }
                }
                if (signedIn) {
                    Shell(graph, chatViewModel, storeViewModel)
                } else {
                    val authViewModel: AuthViewModel = viewModel {
                        AuthViewModel(
                            provider = CredentialManagerGoogleIdTokenProvider(
                                applicationContext,
                                BuildConfig.GOOGLE_WEB_CLIENT_ID,
                            ),
                            authService = graph.authService,
                            deviceId = graph.deviceId,
                        )
                    }
                    SignInScreen(authViewModel)
                }
            }
        }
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Shell(graph: AppGraph, chatViewModel: ChatViewModel, storeViewModel: StoreViewModel) {
    val navController = rememberNavController()
    val entries = remember { AppRegistry.load() }
    // appId -> the drawable that plugin ships, for every app on this build's classpath.
    // One value rather than two because the screens want both halves of it: the keys
    // are "what this build bundles" (routeForCard) and the values are the icon each
    // bundled app draws (appIconOf), and a set and a map of the same entries would be
    // two things to keep in step.
    val bundled = remember(entries) { entries.associate { it.appId to it.iconRes } }
    // The tab the user is *inside*, which on a plugin route is the tab that launched
    // it: a plugin screen is a detail pushed over a tab, not a fifth tab. Lighting that
    // tab is what makes the screen's two exits one model instead of two unexplained
    // ones -- the top bar's back arrow returns to the tab below, and so does tapping
    // that tab in the bar. It is also why the bar stays on screen on a plugin route
    // rather than being hidden: it is usable from there, and now says where "there" is.
    //
    // Read off the back stack rather than latched into a remembered variable. The stack
    // *is* the record of which tab launched the plugin; it is saved and restored across
    // a configuration change and process death by NavController itself, and it cannot
    // drift from where the user actually is the way a second copy of the fact could.
    //
    // The fallback covers the frames before the NavHost has set its graph, and a plugin
    // route somehow entered with no tab beneath it: the start destination is the first
    // tab (see NavHost below), so it lights the tab the stack is rooted in rather than
    // leaving the bar blank -- which is the defect this replaced.
    val backStack by navController.currentBackStack.collectAsStateWithLifecycle()
    val selectedTab = backStack.lastOrNull { entry -> TABS.any { it.route == entry.destination.route } }
        ?.destination?.route
        ?: TABS.first().route
    // Refreshed on every entry, which is also what repopulates the catalogue after a
    // sign-out cleared it (see MainActivity).
    LaunchedEffect(Unit) { storeViewModel.refresh() }
    // A chat card routes on the user's actual per-app entitlement, not on what merely
    // ships in this build (see AppRegistry.load() below). Derived in the ViewModel, not
    // here: it is the input to routeForCard, so it is a routing decision and does not
    // belong in a file a screen redesign may rewrite. Null means "not known yet", which
    // routeForCard falls back from rather than reading as "nothing is installed".
    val entitledAppIds by storeViewModel.entitledAppIds.collectAsStateWithLifecycle()
    // Task 7 reuses this same collector for the Chat screen's plugin-card titles, so it
    // lives here rather than being collected a second time downstream.
    val storeState by storeViewModel.state.collectAsStateWithLifecycle()

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            NavigationBar {
                TABS.forEach { tab ->
                    NavigationBarItem(
                        selected = tab.route == selectedTab,
                        onClick = { navController.openTab(tab.route) },
                        icon = { Icon(painterResource(tab.icon), contentDescription = null) },
                        label = { Text(stringResource(tab.label)) },
                    )
                }
            }
        },
    ) { padding ->
        // consumeWindowInsets, not just padding: a screen inside here applies
        // imePadding() to lift its composer over the keyboard, and without the
        // consume that padding counts the bottom bar's height twice and leaves a
        // nav-bar-sized gap between the keyboard and the field. The NavigationBar
        // itself deliberately stays put behind the keyboard.
        Box(Modifier.padding(padding).consumeWindowInsets(padding)) {
            // The first tab, named once: openTab()'s pop target, the selected-tab
            // fallback above and this all mean "the tab the stack is rooted in".
            NavHost(navController, startDestination = TABS.first().route) {
                composable("chat") {
                    ChatScreen(
                        chatViewModel,
                        entitledAppIds = entitledAppIds,
                        bundled = bundled,
                        apps = (storeState as? StoreUiState.Data)?.apps.orEmpty(),
                    ) { route -> navController.navigate(route) }
                }
                composable("store") {
                    StoreScreen(storeViewModel, bundled) { appId ->
                        navController.navigate(AppRegistry.routeOf(appId))
                    }
                }
                composable("apps") {
                    AppsScreen(
                        storeViewModel,
                        bundled,
                        onOpenApp = { appId -> navController.navigate(AppRegistry.routeOf(appId)) },
                        // The same tap the bar's Store button performs, through the same
                        // function: two ways to reach one tab must not drift apart.
                        onBrowseStore = { navController.openTab("store") },
                    )
                }
                composable("profile") {
                    val scope = rememberCoroutineScope()
                    ProfileScreen(onSignOut = { scope.launch { graph.authService.logout() } })
                }
                entries.forEach { entry ->
                    composable(AppRegistry.routeOf(entry.appId)) {
                        Column {
                            TopAppBar(
                                title = {
                                    // The route this destination IS, not the shell's current
                                    // route -- reading the latter titled the bar from whatever
                                    // the back stack happened to be showing. The catalogue name
                                    // wins so the title matches the Store listing; the entry's
                                    // own title covers the catalogue not having loaded, or
                                    // never loading because the request failed.
                                    Text(
                                        appTitleForRoute(AppRegistry.routeOf(entry.appId), storeState)
                                            ?: stringResource(entry.titleRes),
                                    )
                                },
                                navigationIcon = {
                                    IconButton(onClick = { navController.popBackStack() }) {
                                        Icon(
                                            painterResource(com.superin.platform.sdk.R.drawable.superin_ic_arrow_back),
                                            contentDescription = stringResource(
                                                com.superin.platform.sdk.R.string.superin_cd_back,
                                            ),
                                        )
                                    }
                                },
                            )
                            entry.Content(graph.platformContext)
                        }
                    }
                }
            }
        }
    }
}
