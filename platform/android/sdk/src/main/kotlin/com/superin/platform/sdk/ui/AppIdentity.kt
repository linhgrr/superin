package com.superin.platform.sdk.ui

import androidx.annotation.DrawableRes
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.R

/** What an app's tile draws: an asset this build ships, or the catalogue's emoji. */
@Immutable
sealed interface AppIcon {
    data class Drawable(@DrawableRes val res: Int) : AppIcon

    data class Emoji(val text: String) : AppIcon
}

/**
 * The icon for an app, in the one place all three tiles ask.
 *
 * Order, and why it is the reverse of the title's ([com.superin.platform.sdk.AppEntry
 * .iconRes]):
 *
 * 1. **The bundled plugin's own drawable.** A real vector asset at the right density,
 *    shipped by the plugin whose identity it is. [bundled] is `appId -> AppEntry` over
 *    the `AppEntry`s on this build's classpath, so an id in it always has an
 *    `iconRes`.
 * 2. **The catalogue's emoji.** The Store lists apps this build does not bundle, and
 *    for those the server's emoji is the only picture that exists. Blank counts as
 *    absent — `StoreAppOut.icon` is a non-null String, so "" is how "none" arrives.
 * 3. **The generic mini-app symbol.** A card whose app is in neither place still gets
 *    a tile: the fallback says "a mini-app", which is true and is all the screen
 *    knows, where a blank tile would read as a rendering fault.
 *
 * Pure and shared rather than a `when` inside each tile: three call sites drew the
 * emoji before this existed, which is three places for the order to drift.
 */
fun appIconOf(appId: String, bundled: Map<String, AppEntry>, emoji: String?): AppIcon {
    val own = bundled[appId]?.iconRes
    return when {
        own != null -> AppIcon.Drawable(own)
        !emoji.isNullOrBlank() -> AppIcon.Emoji(emoji)
        else -> AppIcon.Drawable(R.drawable.superin_ic_extension)
    }
}

/** A tile's fill and the `on-` role that stays legible on it. */
@Immutable
data class AccentColors(val container: Color, val onContainer: Color)

/**
 * The tonal pair an [AppAccent] names. `*Fixed` roles: identical in light and dark by
 * definition and already asserted at AA by `ColorSchemeContrastTest`.
 */
@Composable
fun AppAccent.colors(): AccentColors {
    val scheme = MaterialTheme.colorScheme
    return when (this) {
        AppAccent.Primary -> AccentColors(scheme.primaryFixed, scheme.onPrimaryFixed)
        AppAccent.Secondary -> AccentColors(scheme.secondaryFixed, scheme.onSecondaryFixed)
        AppAccent.Tertiary -> AccentColors(scheme.tertiaryFixed, scheme.onTertiaryFixed)
    }
}

/**
 * The accent an app wears: the one its [AppEntry] declares, or [AppAccent.Primary] for a
 * catalogue app this build does not bundle. Pure, so every tile asks the same question.
 */
fun accentOf(appId: String, bundled: Map<String, AppEntry>): AppAccent = bundled[appId]?.accent ?: AppAccent.Primary

/**
 * Draws an [AppIcon] inside the tile a caller has already sized and coloured.
 *
 * [tint] rather than `LocalContentColor`: every tile is a `Box` with a background of
 * its own, and a Box does not set a content colour to match it, so the caller passes
 * the `on-` role for the container it chose. No `contentDescription`: the app's name
 * sits beside the tile at all three call sites, so the glyph is decorative (§10).
 */
@Composable
fun AppGlyph(icon: AppIcon, tint: Color, style: TextStyle, modifier: Modifier = Modifier) {
    when (icon) {
        is AppIcon.Drawable -> Icon(painterResource(icon.res), contentDescription = null, modifier, tint = tint)
        is AppIcon.Emoji -> Text(icon.text, modifier, style = style)
    }
}
