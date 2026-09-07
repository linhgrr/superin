package com.superin.platform.sdk.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable

/**
 * The app's theme, and the one place the design system is assembled.
 *
 * It lives in `:platform-sdk`, not `:app`, because a plugin ui module may not
 * depend on `:app` — so this is the only module from which the shell and every
 * plugin can share one palette. At runtime a plugin screen would inherit the
 * theme anyway (the shell wraps the whole NavHost), but a plugin's `@Preview`
 * would not, and a preview that lies about the design is worse than none.
 *
 * Dynamic colour stays unwired: Android 12's wallpaper extraction would override
 * the palette this design specifies, which is the opposite of the point.
 */
@Composable
fun SuperinTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) SuperinDarkColors else SuperinLightColors,
        typography = SuperinTypography,
        shapes = SuperinShapes,
        content = content,
    )
}
