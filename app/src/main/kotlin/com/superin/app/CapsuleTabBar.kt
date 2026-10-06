package com.superin.app

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.superin.platform.sdk.ui.FloatingCircleSize
import com.superin.platform.sdk.ui.FloatingTouchHeight
import com.superin.platform.sdk.ui.LocalChromeInsets
import com.superin.platform.sdk.ui.frosted
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.animatedColor
import com.superin.platform.sdk.ui.thumbAt
import com.superin.platform.sdk.R as SdkR

/** One tab of the shell's bar: its route, its label, and its outline and filled glyphs. */
internal data class ShellTab(
    val route: String,
    @StringRes val label: Int,
    @DrawableRes val icon: Int,
    @DrawableRes val selectedIcon: Int,
)

/** The four tabs in bar order. The first is the NavHost's start destination (see Shell). */
internal val TABS = listOf(
    ShellTab("chat", R.string.tab_chat, SdkR.drawable.superin_ic_chat, SdkR.drawable.superin_ic_chat_filled),
    ShellTab(
        "store",
        R.string.tab_store,
        SdkR.drawable.superin_ic_storefront,
        SdkR.drawable.superin_ic_storefront_filled,
    ),
    ShellTab("apps", R.string.tab_apps, SdkR.drawable.superin_ic_apps, SdkR.drawable.superin_ic_apps_filled),
    ShellTab(
        "profile",
        R.string.tab_profile,
        SdkR.drawable.superin_ic_account_circle,
        SdkR.drawable.superin_ic_account_circle_filled,
    ),
)

internal const val TAB_BAR_TAG = "capsule_tab_bar"
internal const val TAB_INDICATOR_TAG = "capsule_tab_indicator"
private val TabBarHeight = 62.dp
private val TabIconSize = 24.dp

/** On a window of 600 dp and more the bar is centred and capped here (spec §2): the rail is gone. */
internal val TabBarMaxWidth = 420.dp

/**
 * Where a floating circle's 48 dp box goes so that its visible 44 dp edge, not the box, sits on
 * screenMargin: Store's search, My apps' "+", Chat's History and New chat.
 */
internal val FloatingCircleEdgeInset = Spacing.screenMargin - (FloatingTouchHeight - FloatingCircleSize) / 2

/** What the bar covers above the navigation bar: its height, plus a gap under it and one above it. */
internal val TabBarClearance = TabBarHeight + Spacing.sm * 2

/**
 * The shell's floating tab bar (spec §2): a frosted capsule, 62 dp tall. The lit tab shows a
 * tintSoft pill that slides between tabs, its filled glyph and a tint label. Each tab is a Tab
 * in one selectable group. Selection is the caller's: [selected] is the launching tab on a
 * plugin route (Shell).
 */
@Composable
internal fun CapsuleTabBar(
    tabs: List<ShellTab>,
    selected: String,
    onSelect: (route: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = SuperinTheme.colors
    val litIndex = tabs.indexOfFirst { it.route == selected }
    Box(
        modifier
            .widthIn(max = TabBarMaxWidth)
            .fillMaxWidth()
            .height(TabBarHeight)
            // Tag and group on the bar's outer bounds, before the inner padding: the tests measure
            // the bar's real edge (its 420 dp cap, and where content must stop above it).
            .selectableGroup()
            .testTag(TAB_BAR_TAG)
            .frosted(PillShape)
            .padding(Spacing.xs),
    ) {
        if (litIndex >= 0) {
            // One pill behind the row, so it slides rather than jumping from tab to tab. An opaque
            // card base under the translucent tintSoft: over frosted alone, with black content
            // scrolled beneath, the tint label would fall to 4.27:1 (Task 1's pin).
            Box(
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(1f / tabs.size)
                    .thumbAt(litIndex)
                    .testTag(TAB_INDICATOR_TAG)
                    .background(c.card, PillShape)
                    .background(c.tintSoft, PillShape),
            )
        }
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            tabs.forEach { tab ->
                val lit = tab.route == selected
                val color = animatedColor(if (lit) c.tint else c.label)
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(PillShape)
                        .selectable(selected = lit, role = Role.Tab, onClick = { onSelect(tab.route) }),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    // The outline glyph and the filled one cross-fade as the tab lights, with the pill and label.
                    Crossfade(lit, animationSpec = Motion.fast(), label = "tabGlyph") { on ->
                        Icon(
                            painterResource(if (on) tab.selectedIcon else tab.icon),
                            contentDescription = null,
                            tint = color,
                            modifier = Modifier.size(TabIconSize),
                        )
                    }
                    Text(
                        stringResource(tab.label),
                        style = MaterialTheme.typography.labelSmall,
                        color = color,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * F2–F5 only, spec §2's interim rule: a destination not yet drawn for the floating bar keeps its
 * bottom content (composer, FAB, snackbar) above it. It is padding that consumes the insets, so a
 * screen's own `imePadding()` still lands the composer on the keyboard rather than a bar's height
 * above it. Each phase deletes it from the routes it migrates (Store and My apps in F2, Chat in F3,
 * every plugin route in F4); F5 deletes the function with Profile, Activity and the paywall.
 */
@Composable
internal fun Modifier.clearOfTabBar(): Modifier =
    windowInsetsPadding(LocalChromeInsets.current.only(WindowInsetsSides.Bottom))

@Preview(name = "Tab bar, light", widthDp = 360)
@Composable
private fun CapsuleTabBarLight() = CapsuleTabBarPreview(darkTheme = false)

@Preview(name = "Tab bar, dark", widthDp = 360, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun CapsuleTabBarDark() = CapsuleTabBarPreview(darkTheme = true)

@Composable
private fun CapsuleTabBarPreview(darkTheme: Boolean) {
    SuperinTheme(darkTheme = darkTheme) {
        Box(Modifier.background(SuperinTheme.colors.groupedBackground).padding(Spacing.screenMargin)) {
            CapsuleTabBar(TABS, selected = "store", onSelect = {})
        }
    }
}
