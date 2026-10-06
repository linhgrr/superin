package com.superin.platform.sdk.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

/**
 * Every pair the screens draw clears WCAG AA in both themes (spec §1 Colour): 4.5:1 for text,
 * 3:1 for a graphic (the white glyph on a hue, the unchecked ring). A translucent colour is
 * composited over the surface it actually sits on before measuring -- iOS-style fills read
 * differently on a card and on the background, and both are checked.
 */
class ColorSchemeContrastTest {
    private fun contrast(a: Color, b: Color): Double {
        val la = a.luminance().toDouble()
        val lb = b.luminance().toDouble()
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    private data class Pair(
        val label: String,
        val fg: Color,
        val bg: Color,
        val over: Color,
        val min: Double = 4.5,
    )

    private fun pairs(s: ColorScheme, c: SuperinColors, worstUnderChrome: Color) = listOf(
        Pair("onPrimary/primary", s.onPrimary, s.primary, c.card),
        Pair("onPrimaryContainer/primaryContainer (sent bubble)", s.onPrimaryContainer, s.primaryContainer, c.card),
        Pair("onSecondaryContainer/secondaryContainer on card", s.onSecondaryContainer, s.secondaryContainer, c.card),
        Pair(
            "onSecondaryContainer/secondaryContainer on background",
            s.onSecondaryContainer,
            s.secondaryContainer,
            s.background,
        ),
        Pair("onError/error", s.onError, s.error, c.card),
        Pair("onErrorContainer/errorContainer on card", s.onErrorContainer, s.errorContainer, c.card),
        Pair("onBackground/background", s.onBackground, s.background, s.background),
        Pair("onSurface/surface", s.onSurface, s.surface, s.surface),
        Pair("onSurfaceVariant/background", s.onSurfaceVariant, s.background, s.background),
        Pair("onSurfaceVariant/card", s.onSurfaceVariant, c.card, c.card),
        Pair("onSurfaceVariant/sheetSurface", s.onSurfaceVariant, c.sheetSurface, c.sheetSurface),
        Pair("onSurfaceVariant/elevatedCard", s.onSurfaceVariant, c.elevatedCard, c.elevatedCard),
        Pair("onSurfaceVariant/receivedBubble", s.onSurfaceVariant, c.receivedBubble, c.receivedBubble),
        Pair("onSurfaceVariant/dialog", s.onSurfaceVariant, s.surfaceContainerHigh, s.surfaceContainerHigh),
        Pair("onSurface/receivedBubble", s.onSurface, s.surfaceContainer, s.surfaceContainer),
        Pair("onSurface/surfaceContainerHighest", s.onSurface, s.surfaceContainerHighest, s.surfaceContainerHighest),
        Pair("onPrimaryFixed/primaryFixed", s.onPrimaryFixed, s.primaryFixed, s.primaryFixed),
        Pair("inverseOnSurface/inverseSurface (snackbar)", s.inverseOnSurface, s.inverseSurface, s.inverseSurface),
        Pair("primary/background", s.primary, s.background, s.background),
        Pair("primary/card", s.primary, c.card, c.card),
        Pair("error/background", s.error, s.background, s.background),
        Pair("error/card", s.error, c.card, c.card),
        Pair("tint/grayFill on card", c.tint, c.grayFill, c.card),
        Pair("label/grayFill on background", c.label, c.grayFill, s.background),
        Pair("label/segmentThumb", c.label, c.segmentThumb, c.segmentThumb),
        Pair(
            "label/frosted over worst content",
            c.label,
            c.frosted.copy(alpha = FROSTED_ALPHA_FLOOR),
            worstUnderChrome,
        ),
        Pair("tint/frosted over worst content", c.tint, c.frosted.copy(alpha = FROSTED_ALPHA_FLOOR), worstUnderChrome),
        Pair(
            "label2/frosted over worst content (placeholder)",
            c.label2,
            c.frosted.copy(alpha = FROSTED_ALPHA_FLOOR),
            worstUnderChrome,
        ),
        Pair("outline/card (ring, non-text)", c.outline, c.card, c.card, 3.0),
    )

    private fun hueGlyphs() = Hues.map { (name, hue) -> Pair("white glyph/$name", Color.White, hue, hue, 3.0) }

    private fun assertAllPass(name: String, s: ColorScheme, c: SuperinColors, worst: Color) {
        val failures = (pairs(s, c, worst) + hueGlyphs()).mapNotNull { p ->
            val bg = p.bg.compositeOver(p.over)
            val ratio = contrast(p.fg.compositeOver(bg), bg)
            if (ratio < p.min) "  %s: %.2f:1 (needs %.1f)".format(p.label, ratio, p.min) else null
        }
        assertTrue("$name below WCAG AA:\n${failures.joinToString("\n")}", failures.isEmpty())
    }

    @Test fun `light clears AA everywhere`() =
        assertAllPass("light", SuperinLightColors, LightSuperinColors, worst = Color.Black)

    @Test fun `dark clears AA everywhere`() = assertAllPass(
        "dark",
        SuperinDarkColors,
        DarkSuperinColors,
        worst = Color.White,
    )

    @Test fun `frosted never drops below its floor`() {
        assertTrue(LightSuperinColors.frosted.alpha >= FROSTED_ALPHA_FLOOR - 0.001f)
        assertTrue(DarkSuperinColors.frosted.alpha >= FROSTED_ALPHA_FLOOR - 0.001f)
    }

    @Test fun `the selected segment is visible on its track in dark`() {
        val track = DarkSuperinColors.grayFill.compositeOver(SuperinDarkColors.background)
        assertTrue(contrast(DarkSuperinColors.segmentThumb, track) > 1.5)
    }
}
