package com.superin.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

/**
 * The app's theme, and the one place a palette is chosen.
 *
 * This exists because `MaterialTheme`'s default `colorScheme` is
 * `lightColorScheme()`: the bare `MaterialTheme { }` it replaces rendered the
 * light scheme on a device set to dark.
 *
 * Both schemes are the Material 3 **baseline**, with no overrides. That is
 * deliberate and is the point of the file: there is no design spec yet, so the
 * light appearance stays exactly what already ships and dark is the only new
 * behaviour. This function is the seam the coming redesign fills — a brand
 * palette lands here and no call site changes.
 *
 * Dynamic colour is left unwired for the same reason. Android 12's wallpaper
 * colours would override the palette the design is about to specify.
 */
@Composable
fun SuperinTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) darkColorScheme() else lightColorScheme(),
        content = content,
    )
}
