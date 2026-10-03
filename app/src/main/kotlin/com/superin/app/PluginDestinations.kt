package com.superin.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.superin.app.store.StoreContent
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppRegistry
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.ui.AgentAvatar
import com.superin.platform.sdk.ui.AppGlyph
import com.superin.platform.sdk.ui.AppIcon
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.colors
import com.superin.platform.sdk.ui.theme.Spacing

/**
 * Registers one navigation destination per bundled plugin: the shell's chrome, and
 * the plugin's own content underneath it.
 *
 * Extracted from the shell's NavHost rather than left inline, because this is the
 * only code that knows how a card's params reach a plugin — the route pattern, the
 * argument name, the decode — and PluginRouteParamsTest drives *this* function.
 * It used to relist these lines by hand, so swapping `routePatternOf` for `routeOf`
 * or reading the wrong argument name broke the shell while the test stayed green.
 * Both now fail it. The `remember` below is still not covered — see that test's own
 * KDoc for why it cannot be.
 *
 * The top bar lives here rather than in the NavHost block for the same reason: what a
 * plugin destination *is* in this shell is one fact, in the one file whose test drives
 * it, and the NavHost is left naming destinations instead of drawing them.
 *
 * @param storeState the Store catalogue, read only for the title. Passed in rather
 *   than collected here: `Shell` already collects it for the chat cards, and a second
 *   collector would be a second copy of the same flow.
 *
 *   A lambda and not the value, because this function is NOT composable: a
 *   NavGraphBuilder block runs once, when the NavHost builds its graph, so a value
 *   parameter would freeze at whatever the catalogue was on that first frame -- which
 *   is `Loading`, every time, leaving every plugin titled from its own `titleRes` and
 *   the Store name unreachable. Called inside `title`, which IS composable, it reads
 *   the current snapshot and recomposes when the catalogue lands. `ShellNavigationTest`
 *   catches the value-parameter version.
 * @param onBack what the back arrow does. A lambda rather than the NavController,
 *   because "pop the plugin off the stack" is the only thing this needs from it.
 * @param onAskSuperin what the top bar's Superin button does: the shell switches to Chat
 *   and asks the composer for focus.
 */
@OptIn(ExperimentalMaterial3Api::class)
internal fun NavGraphBuilder.pluginDestinations(
    entries: List<AppEntry>,
    platform: PlatformContext,
    storeState: () -> ScreenState<StoreContent>,
    onBack: () -> Unit,
    onAskSuperin: () -> Unit,
) {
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
            Column {
                TopAppBar(
                    title = {
                        // The route this destination IS, not the shell's current
                        // route -- reading the latter titled the bar from whatever
                        // the back stack happened to be showing. The catalogue name
                        // wins so the title matches the Store listing; the entry's
                        // own title covers the catalogue not having loaded, or
                        // never loading because the request failed.
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val accent = entry.accent.colors()
                            Box(
                                Modifier.size(32.dp).background(accent.container, MaterialTheme.shapes.medium),
                                contentAlignment = Alignment.Center,
                            ) {
                                AppGlyph(
                                    AppIcon.Drawable(entry.iconRes),
                                    tint = accent.onContainer,
                                    style = MaterialTheme.typography.titleSmall,
                                )
                            }
                            Spacer(Modifier.width(Spacing.sm))
                            Text(
                                appTitleForRoute(AppRegistry.routeOf(entry.appId), storeState())
                                    ?: stringResource(entry.titleRes),
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = onAskSuperin) {
                            AgentAvatar(
                                thinking = false,
                                size = 32.dp,
                                contentDescription = stringResource(R.string.cd_ask_superin),
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                painterResource(com.superin.platform.sdk.R.drawable.superin_ic_arrow_back),
                                contentDescription = stringResource(
                                    com.superin.platform.sdk.R.string.superin_cd_back,
                                ),
                            )
                        }
                    },
                )
                entry.Content(platform, params)
            }
        }
    }
}
