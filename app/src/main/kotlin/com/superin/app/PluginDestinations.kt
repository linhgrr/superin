package com.superin.app

import androidx.compose.runtime.remember
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppRegistry
import com.superin.platform.sdk.PlatformContext

/**
 * Registers one navigation destination per bundled plugin.
 *
 * Extracted from the shell's NavHost rather than left inline, because this is the
 * only code that knows how a card's params reach a plugin — the route pattern, the
 * argument name, the decode — and PluginRouteParamsTest drives *this* function.
 * It used to relist these lines by hand, so swapping `routePatternOf` for `routeOf`
 * or reading the wrong argument name broke the shell while the test stayed green.
 * Both now fail it. The `remember` below is still not covered — see that test's own
 * KDoc for why it cannot be.
 */
internal fun NavGraphBuilder.pluginDestinations(entries: List<AppEntry>, platform: PlatformContext) {
    entries.forEach { entry ->
        // routePatternOf, not routeOf: the pattern declares the optional params
        // argument, without which Navigation Compose treats a parameterised route
        // as no match at all and navigate() throws.
        composable(AppRegistry.routePatternOf(entry.appId)) { backStackEntry ->
            val raw = backStackEntry.arguments?.getString(AppRegistry.PARAMS_ARG)
            // remember, so the plugin gets ONE map instance per route: Map is an
            // unstable type, so strong skipping compares it by reference, and a fresh
            // map per recomposition would recompose every plugin screen whenever its
            // parent recomposes — re-running the Base64 decode each time, and breaking
            // the `LaunchedEffect(params)` that AppEntry.Content's own docs recommend.
            val params = remember(raw) { AppRegistry.decodeParams(raw) }
            entry.Content(platform, params)
        }
    }
}
