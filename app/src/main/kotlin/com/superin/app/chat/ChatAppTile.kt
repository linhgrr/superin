package com.superin.app.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.AppGlyph
import com.superin.platform.sdk.ui.AppIcon
import com.superin.platform.sdk.ui.accentOf
import com.superin.platform.sdk.ui.appIconOf
import com.superin.platform.sdk.ui.colors

/**
 * An app's rounded accent tile: a drawable glyph at 60% of the tile, an emoji at half its
 * height in sp, so both scale with [size] rather than with the text scale.
 */
@Composable
internal fun AppTile(icon: AppIcon, accent: AppAccent, size: Dp, modifier: Modifier = Modifier) {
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

/** The tile for [appId] from the catalogue and the bundled plugins. */
@Composable
internal fun AppTile(appId: String, bundled: Map<String, AppEntry>, apps: List<StoreAppOut>, size: Dp) = AppTile(
    appIconOf(appId, bundled, apps.firstOrNull { it.id == appId }?.icon),
    accentOf(appId, bundled),
    size,
)
