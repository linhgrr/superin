package com.superin.platform.sdk.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

/**
 * Every pair the screens draw clears WCAG AA in both themes (spec §1 Colour): 4.5:1 for text,
 * 3:1 for a graphic (the white glyph on a hue, the unchecked ring). A translucent colour is
 * composited over the surface it actually sits on before measuring -- iOS-style fills read
 * differently on a card, the background, a sheet and an elevated card, and all are checked.
 */
class ColorSchemeContrastTest {
    private fun contrast(a: Color, b: Color): Double {
        val la = a.luminance().toDouble()
        val lb = b.luminance().toDouble()
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    private data class ContrastCase(
        val label: String,
        val fg: Color,
        val bg: Color,
        val over: Color,
        val min: Double = 4.5,
    )

    /** Every surface a fill, a ring or a tinted text can sit on. */
    private fun surfaces(s: ColorScheme, c: SuperinColors) = listOf(
        "card" to c.card,
        "background" to s.background,
        "sheet" to c.sheetSurface,
        "elevatedCard" to c.elevatedCard,
    )

    private fun cases(s: ColorScheme, c: SuperinColors, worstUnderChrome: Color): List<ContrastCase> {
        val frosted = c.frosted.copy(alpha = FROSTED_ALPHA_FLOOR)
        val onEverySurface = surfaces(s, c).flatMap { (name, under) ->
            listOf(
                ContrastCase(
                    "onSecondaryContainer/secondaryContainer on $name",
                    s.onSecondaryContainer,
                    s.secondaryContainer,
                    under,
                ),
                ContrastCase("onErrorContainer/errorContainer on $name", s.onErrorContainer, s.errorContainer, under),
                ContrastCase("tint/grayFill on $name", c.tint, c.grayFill, under),
                ContrastCase("label/grayFill on $name", c.label, c.grayFill, under),
                ContrastCase("primary/$name", s.primary, under, under),
                ContrastCase("error/$name", s.error, under, under),
                ContrastCase("outline/$name (ring, non-text)", c.outline, under, under, 3.0),
            )
        }
        return onEverySurface + listOf(
            ContrastCase("onPrimary/primary", s.onPrimary, s.primary, c.card),
            ContrastCase(
                "onPrimaryContainer/primaryContainer (sent bubble)",
                s.onPrimaryContainer,
                s.primaryContainer,
                c.card,
            ),
            ContrastCase("onError/error", s.onError, s.error, c.card),
            ContrastCase("onBackground/background", s.onBackground, s.background, s.background),
            ContrastCase("onSurface/surface", s.onSurface, s.surface, s.surface),
            ContrastCase("onSurfaceVariant/background", s.onSurfaceVariant, s.background, s.background),
            ContrastCase("onSurfaceVariant/card", s.onSurfaceVariant, c.card, c.card),
            ContrastCase("onSurfaceVariant/sheetSurface", s.onSurfaceVariant, c.sheetSurface, c.sheetSurface),
            ContrastCase("onSurfaceVariant/elevatedCard", s.onSurfaceVariant, c.elevatedCard, c.elevatedCard),
            ContrastCase("onSurfaceVariant/receivedBubble", s.onSurfaceVariant, c.receivedBubble, c.receivedBubble),
            ContrastCase("onSurfaceVariant/dialog", s.onSurfaceVariant, s.surfaceContainerHigh, s.surfaceContainerHigh),
            ContrastCase("onSurface/receivedBubble", s.onSurface, s.surfaceContainer, s.surfaceContainer),
            ContrastCase(
                "onSurface/surfaceContainerHighest",
                s.onSurface,
                s.surfaceContainerHighest,
                s.surfaceContainerHighest,
            ),
            ContrastCase("onPrimaryFixed/primaryFixed", s.onPrimaryFixed, s.primaryFixed, s.primaryFixed),
            ContrastCase(
                "inverseOnSurface/inverseSurface (snackbar)",
                s.inverseOnSurface,
                s.inverseSurface,
                s.inverseSurface,
            ),
            ContrastCase("label/segmentThumb", c.label, c.segmentThumb, c.segmentThumb),
            ContrastCase("label/frosted over worst content", c.label, frosted, worstUnderChrome),
            ContrastCase("tint/frosted over worst content", c.tint, frosted, worstUnderChrome),
            ContrastCase("label2/frosted over worst content (placeholder)", c.label2, frosted, worstUnderChrome),
            // The search field's placeholder: label2 on its gray capsule, on the grouped background it sits on.
            ContrastCase("label2/grayFill on background (search placeholder)", c.label2, c.grayFill, s.background),
            // The lit tab's label (Task 2). tintSoft over frosted over black measures 4.27:1 in light,
            // so the pill lays tintSoft on an opaque card base; this pins that pair.
            ContrastCase("tint/tintSoft on card (lit tab pill)", c.tint, c.tintSoft, c.card),
            // A link in a reply (ChatMarkdown): tint on the received bubble it now sits in.
            ContrastCase("primary/receivedBubble (link in a reply)", s.primary, c.receivedBubble, c.receivedBubble),
        )
    }

    private fun hueGlyphs() = Hues.map { (accent, hue) ->
        ContrastCase("white glyph/$accent", Color.White, hue, hue, 3.0)
    }

    private fun assertAllPass(name: String, s: ColorScheme, c: SuperinColors, worst: Color) {
        val failures = (cases(s, c, worst) + hueGlyphs()).mapNotNull { p ->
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

    @Test fun `derived roles are set, not M3 defaults`() {
        listOf(
            Triple(SuperinLightColors, lightColorScheme(), "light"),
            Triple(SuperinDarkColors, darkColorScheme(), "dark"),
        ).forEach { (ours, m3, name) ->
            assertNotEquals("$name surfaceTint", m3.surfaceTint, ours.surfaceTint)
            assertNotEquals("$name inverseSurface", m3.inverseSurface, ours.inverseSurface)
            assertNotEquals("$name tertiary", m3.tertiary, ours.tertiary)
            assertNotEquals("$name primaryFixed", m3.primaryFixed, ours.primaryFixed)
            assertNotEquals("$name onErrorContainer", m3.onErrorContainer, ours.onErrorContainer)
            assertEquals("$name scrim", Color.Black, ours.scrim)
        }
    }
}
