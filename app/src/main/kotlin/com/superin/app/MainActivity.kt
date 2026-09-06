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
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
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
                if (signedIn) {
                    Shell(graph)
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Shell(graph: AppGraph) {
    val navController = rememberNavController()
    val entries = remember { AppRegistry.load() }
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route
    val storeViewModel: StoreViewModel = viewModel { StoreViewModel(graph.storeApi) }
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
                        selected = currentRoute == tab.route,
                        onClick = {
                            navController.navigate(tab.route) {
                                // saveState/restoreState keep each tab's back stack and
                                // ViewModel alive across switches, so returning to a tab
                                // does not recreate its screen and refire its network call.
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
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
            NavHost(navController, startDestination = "chat") {
                composable("chat") {
                    ChatScreen(
                        viewModel { ChatViewModel(graph.chatApi) },
                        entitledAppIds = entitledAppIds,
                        bundledAppIds = entries.map { it.appId }.toSet(),
                        apps = (storeState as? StoreUiState.Data)?.apps.orEmpty(),
                    ) { route -> navController.navigate(route) }
                }
                composable("store") {
                    StoreScreen(storeViewModel) { appId ->
                        navController.navigate(AppRegistry.routeOf(appId))
                    }
                }
                composable("apps") {
                    AppsScreen(
                        storeViewModel,
                        onOpenApp = { appId -> navController.navigate(AppRegistry.routeOf(appId)) },
                        onBrowseStore = {
                            navController.navigate("store") {
                                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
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
