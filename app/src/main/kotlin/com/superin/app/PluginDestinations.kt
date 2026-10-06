package com.superin.app

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppRegistry
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.ui.AgentAvatar
import com.superin.platform.sdk.ui.FloatingCircle
import com.superin.platform.sdk.ui.FloatingCircleButton
import com.superin.platform.sdk.ui.FloatingCircleSize
import com.superin.platform.sdk.ui.FloatingTouchHeight
import com.superin.platform.sdk.ui.LocalChromeInsets
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.R as SdkR

/** The Ask Superin avatar inside its 44 dp circle. */
private val AskAvatarSize = 32.dp

/**
 * How far a plugin route's floating circles reach below the shell's top chrome (status bar + 8 dp):
 * the 44 dp circle's visible bottom -- 2 dp into its 48 dp box, plus 44 -- and a gap. With the
 * shell's 8 dp that is spec §2's status bar + 62 dp (10 + 44 + 8), one number for seven plugins.
 */
internal val PluginControlsHeight: Dp = (FloatingTouchHeight + FloatingCircleSize) / 2 + Spacing.sm

/**
 * Registers one navigation destination per bundled plugin: the plugin's own content, and the
 * shell's floating circles over it (spec §2).
 *
 * Extracted from the shell's NavHost rather than left inline, because this is the
 * only code that knows how a card's params reach a plugin — the route pattern, the
 * argument name, the decode — and PluginRouteParamsTest drives *this* function.
 * It used to relist these lines by hand, so swapping `routePatternOf` for `routeOf`
 * or reading the wrong argument name broke the shell while the test stayed green.
 * Both now fail it. The `remember` below is still not covered — see that test's own
 * KDoc for why it cannot be.
 *
 * The circles live here rather than in the NavHost block for the same reason: what a plugin
 * destination *is* in this shell is one fact, in the one file whose test drives it. The plugin
 * draws its own large title and lays out under the chrome by [LocalChromeInsets], which this adds
 * the circles' row to; it draws under the floating bar, as Store, My apps and Chat do.
 *
 * @param onBack what the Back circle does, at most once per visit (taps during the exit fade are
 *   dropped). A lambda rather than the NavController, because "pop the plugin off the stack" is
 *   the only thing this needs from it.
 * @param onAskSuperin what the avatar circle does: the shell switches to Chat and asks the
 *   composer for focus.
 */
internal fun NavGraphBuilder.pluginDestinations(
    entries: List<AppEntry>,
    platform: PlatformContext,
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
            // Here, where the lifecycle owner is this route's back-stack entry: a second tap during
            // the exit fade (entry no longer RESUMED) is dropped instead of popping the tab below too.
            val back = dropUnlessResumed(block = onBack)
            DetailChrome(back, onAskSuperin) { entry.Content(platform, params) }
        }
    }
}

/**
 * A pushed detail's frame (spec §2, §4): the shell's top chrome grows by the circles' row, the
 * content lays out under it, and the circles float over the content -- "‹" (a paywall's "✕") on the
 * left and, on a plugin, the Ask Superin avatar on the right. Plugin routes, Activity and the
 * paywall all go through it, so the three cannot drift.
 *
 * @param onAskSuperin null on a detail that is not an app (Activity, the paywall): no avatar circle.
 */
@Composable
internal fun DetailChrome(
    onBack: () -> Unit,
    onAskSuperin: (() -> Unit)?,
    @DrawableRes backIcon: Int = SdkR.drawable.superin_ic_chevron_left,
    backDescription: String = stringResource(SdkR.string.superin_cd_back),
    content: @Composable () -> Unit,
) {
    val chrome = LocalChromeInsets.current
    val detailChrome = remember(chrome) { chrome.add(WindowInsets(top = PluginControlsHeight)) }
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalChromeInsets provides detailChrome) { content() }
        // Drawn after the content, so it floats over the list; placed under the shell's top chrome.
        DetailTopControls(
            onBack,
            onAskSuperin,
            backIcon,
            backDescription,
            Modifier.windowInsetsPadding(chrome.only(WindowInsetsSides.Top)),
        )
    }
}

/**
 * The detail's circles: Back (or a paywall's Close) on the left, Superin on the right when the
 * detail is an app (spec §2). A scrolled detail shows only these -- the spec's known trade-off.
 */
@Composable
private fun DetailTopControls(
    onBack: () -> Unit,
    onAskSuperin: (() -> Unit)?,
    @DrawableRes backIcon: Int,
    backDescription: String,
    modifier: Modifier = Modifier,
) {
    // Read before the plugin's list, which draws from the top of the window under these.
    Box(
        modifier
            .fillMaxWidth()
            .semantics {
                isTraversalGroup = true
                traversalIndex = -1f
            },
    ) {
        FloatingCircleButton(
            backIcon,
            contentDescription = backDescription,
            onClick = onBack,
            modifier = Modifier.align(Alignment.TopStart).padding(start = FloatingCircleEdgeInset),
        )
        onAskSuperin?.let { ask ->
            FloatingCircle(
                onClick = ask,
                contentDescription = stringResource(R.string.cd_ask_superin),
                modifier = Modifier.align(Alignment.TopEnd).padding(end = FloatingCircleEdgeInset),
            ) {
                // The circle carries the name; the avatar saying it too would be read twice.
                AgentAvatar(thinking = false, size = AskAvatarSize, contentDescription = null)
            }
        }
    }
}
