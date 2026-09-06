package com.superin.app

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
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
import com.superin.app.ui.SettingsScreen
import com.superin.app.ui.SignInScreen
import com.superin.app.ui.StoreScreen
import com.superin.app.ui.theme.SuperinTheme
import com.superin.platform.sdk.AppRegistry
import kotlinx.coroutines.launch

private data class Tab(
    val route: String,
    @StringRes val label: Int,
    val icon: String,
)

private val TABS = listOf(
    Tab("chat", R.string.tab_chat, "💬"),
    Tab("store", R.string.tab_store, "🛍️"),
    Tab("apps", R.string.tab_apps, "📱"),
    Tab("settings", R.string.tab_settings, "⚙️"),
)

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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

@Composable
private fun Shell(graph: AppGraph) {
    val navController = rememberNavController()
    val entries = remember { AppRegistry.load() }
    // One map instead of a bundled-id set plus a lookup table: the ids this build
    // ships and each plugin's own store description are the same fact, read off the
    // same AppRegistry.load(). The description lives in the plugin's values/, so it
    // translates with the plugin rather than from the host's strings.xml. Remembered
    // so the identity is stable across recompositions of Shell.
    val bundledDescriptions = remember(entries) { entries.associate { it.appId to it.descriptionRes } }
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

    Scaffold(bottomBar = {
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
                    icon = { Text(tab.icon) },
                    label = { Text(stringResource(tab.label)) },
                )
            }
        }
    }) { padding ->
        Box(Modifier.padding(padding)) {
            NavHost(navController, startDestination = "chat") {
                composable("chat") {
                    ChatScreen(
                        viewModel { ChatViewModel(graph.chatApi) },
                        entitledAppIds = entitledAppIds,
                        bundledAppIds = bundledDescriptions.keys,
                    ) { route -> navController.navigate(route) }
                }
                composable("store") {
                    StoreScreen(storeViewModel, bundledDescriptions)
                }
                composable("apps") {
                    AppsScreen(storeViewModel, bundledDescriptions) { appId ->
                        navController.navigate(AppRegistry.routeOf(appId))
                    }
                }
                composable("settings") {
                    val scope = rememberCoroutineScope()
                    SettingsScreen(onSignOut = { scope.launch { graph.authService.logout() } })
                }
                entries.forEach { entry ->
                    // routePatternOf, not routeOf: the pattern declares the optional
                    // params argument, without which Navigation Compose treats a
                    // parameterised route as no match at all and navigate() throws.
                    composable(AppRegistry.routePatternOf(entry.appId)) { backStackEntry ->
                        val raw = backStackEntry.arguments?.getString(AppRegistry.PARAMS_ARG)
                        entry.Content(graph.platformContext, AppRegistry.decodeParams(raw))
                    }
                }
            }
        }
    }
}
