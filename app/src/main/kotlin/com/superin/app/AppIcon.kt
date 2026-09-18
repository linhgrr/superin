package com.superin.app

import androidx.annotation.DrawableRes
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import com.superin.platform.sdk.AppEntry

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
        else -> AppIcon.Drawable(com.superin.platform.sdk.R.drawable.superin_ic_extension)
    }
}

/** A tile's accent: a container fill and the `on-` role that stays legible on it. */
@Immutable
data class AppAccent(val container: Color, val onContainer: Color)

/**
 * A stable 0..2 accent slot for an app, from its id alone.
 *
 * `String.hashCode()` is fixed by the language spec, so the same id lands on the same
 * slot on every screen and every launch. `floorMod`, not `%`: `%` keeps the dividend's
 * sign, so a negative hashCode would yield a negative index and blow the lookup.
 */
internal fun appAccentIndex(appId: String): Int = Math.floorMod(appId.hashCode(), 3)

/**
 * The accent for an app's tile: one of the three tonal *Fixed pairs, picked by
 * [appAccentIndex] so the same app shows the same colour at all three tile sites. Those
 * pairs are the ones `ColorSchemeContrastTest` already checks for WCAG AA and are equal
 * in light and dark by definition, so rotating among them adds no token and no contrast
 * risk. `error` is deliberately excluded — red belongs to real errors, not decoration.
 */
@Composable
fun appAccentOf(appId: String): AppAccent {
    val scheme = MaterialTheme.colorScheme
    return when (appAccentIndex(appId)) {
        0 -> AppAccent(scheme.primaryFixed, scheme.onPrimaryFixed)
        1 -> AppAccent(scheme.secondaryFixed, scheme.onSecondaryFixed)
        else -> AppAccent(scheme.tertiaryFixed, scheme.onTertiaryFixed)
    }
}

/**
 * Draws an [AppIcon] inside the tile a caller has already sized and coloured.
 *
 * [tint] rather than `LocalContentColor`: every tile is a `Box` with a background of
 * its own, and a Box does not set a content colour to match it, so the caller passes
 * the `on-` role for the container it chose. No `contentDescription`: the app's name
 * sits beside the tile at all three call sites, so the glyph is decorative (§10).
 */
@Composable
fun AppGlyph(icon: AppIcon, tint: Color, style: TextStyle) {
    when (icon) {
        is AppIcon.Drawable -> Icon(painterResource(icon.res), contentDescription = null, tint = tint)
        is AppIcon.Emoji -> Text(icon.text, style = style)
    }
}
