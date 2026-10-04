package com.superin.platform.sdk.ui

import android.content.res.Resources
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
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

/** The name to show for an app (spec R7-5): its plugin's own title when bundled, so it follows the app language; the catalogue's otherwise. */
@Composable
fun appNameOf(appId: String, bundled: Map<String, AppEntry>, fallback: String): String =
    bundled[appId]?.let { stringResource(it.titleRes) } ?: fallback

/** [appNameOf] for code outside composition, such as a snackbar message built in an effect. */
fun appNameOf(appId: String, bundled: Map<String, AppEntry>, fallback: String, resources: Resources): String =
    bundled[appId]?.let { resources.getString(it.titleRes) } ?: fallback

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

/**
 * An app's rounded accent tile: a drawable glyph at 60% of the tile, an emoji at half its
 * height in sp, so both scale with [size] rather than with the text scale.
 */
@Composable
fun AppTile(icon: AppIcon, accent: AppAccent, size: Dp, modifier: Modifier = Modifier) {
    val colors = accent.colors()
    val emojiSize = with(LocalDensity.current) { (size * 0.5f).toSp() }
    Box(
        modifier.size(size).background(colors.container, MaterialTheme.shapes.medium),
        contentAlignment = Alignment.Center,
    ) {
        AppGlyph(
            icon,
            colors.onContainer,
            MaterialTheme.typography.labelLarge.copy(fontSize = emojiSize),
            Modifier.size(size * 0.6f),
        )
    }
}
