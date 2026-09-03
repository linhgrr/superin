package com.superin.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.superin.app.ui.AppsScreen
import com.superin.app.ui.ChatPlaceholderScreen
import com.superin.app.ui.StoreScreen
import com.superin.platform.sdk.AppRegistry

private data class Tab(val route: String, val label: String, val icon: String)

private val TABS = listOf(
    Tab("chat", "Chat", "💬"),
    Tab("store", "Store", "🛍️"),
    Tab("apps", "Apps", "📱"),
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as SuperinApp
        setContent { MaterialTheme { Shell(app) } }
    }
}

@Composable
private fun Shell(app: SuperinApp) {
    val navController = rememberNavController()
    val entries = remember { AppRegistry.load() }
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route

    Scaffold(bottomBar = {
        NavigationBar {
            TABS.forEach { tab ->
                NavigationBarItem(
                    selected = currentRoute == tab.route,
                    onClick = {
                        navController.navigate(tab.route) {
                            popUpTo("chat"); launchSingleTop = true
                        }
                    },
                    icon = { Text(tab.icon) },
                    label = { Text(tab.label) },
                )
            }
        }
    }) { padding ->
        androidx.compose.foundation.layout.Box(
            androidx.compose.ui.Modifier.padding(padding)
        ) {
            NavHost(navController, startDestination = "chat") {
                composable("chat") { ChatPlaceholderScreen() }
                composable("store") {
                    StoreScreen(viewModel { StoreViewModel(app.storeApi) })
                }
                composable("apps") {
                    AppsScreen(viewModel { StoreViewModel(app.storeApi) }) { appId ->
                        navController.navigate(AppRegistry.routeOf(appId))
                    }
                }
                entries.forEach { entry ->
                    composable(AppRegistry.routeOf(entry.appId)) {
                        entry.Content(app.platformContext)
                    }
                }
            }
        }
    }
}
