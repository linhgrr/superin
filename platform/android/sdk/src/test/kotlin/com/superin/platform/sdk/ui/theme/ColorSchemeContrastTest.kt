package com.superin.platform.sdk.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Every text pair in both schemes clears WCAG AA (4.5:1).
 *
 * The design system claims AA, and a palette is the one kind of code where a
 * typo compiles, renders, and is only caught by someone who cannot read the
 * screen. The light scheme is copied from the design and passes as given; the
 * dark scheme has derived entries, and this is what proves a derivation did not
 * quietly break the promise.
 */
class ColorSchemeContrastTest {

    private fun channel(component: Float): Double {
        val c = component.toDouble()
        return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    private fun luminance(color: Color): Double =
        0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)

    private fun contrast(a: Color, b: Color): Double {
        val (hi, lo) = max(luminance(a), luminance(b)) to min(luminance(a), luminance(b))
        return (hi + 0.05) / (lo + 0.05)
    }

    private fun pairs(scheme: ColorScheme): List<Triple<String, Color, Color>> = listOf(
        Triple("onPrimary/primary", scheme.onPrimary, scheme.primary),
        Triple("onPrimaryContainer/primaryContainer", scheme.onPrimaryContainer, scheme.primaryContainer),
        Triple("onSecondary/secondary", scheme.onSecondary, scheme.secondary),
        Triple("onSecondaryContainer/secondaryContainer", scheme.onSecondaryContainer, scheme.secondaryContainer),
        Triple("onTertiary/tertiary", scheme.onTertiary, scheme.tertiary),
        Triple("onTertiaryContainer/tertiaryContainer", scheme.onTertiaryContainer, scheme.tertiaryContainer),
        Triple("onError/error", scheme.onError, scheme.error),
        Triple("onErrorContainer/errorContainer", scheme.onErrorContainer, scheme.errorContainer),
        Triple("onBackground/background", scheme.onBackground, scheme.background),
        Triple("onSurface/surface", scheme.onSurface, scheme.surface),
        Triple("onSurfaceVariant/surfaceVariant", scheme.onSurfaceVariant, scheme.surfaceVariant),
        Triple("onSurface/surfaceContainerLow", scheme.onSurface, scheme.surfaceContainerLow),
        Triple("onSurface/surfaceContainer", scheme.onSurface, scheme.surfaceContainer),
        Triple("onSurface/surfaceContainerHigh", scheme.onSurface, scheme.surfaceContainerHigh),
        Triple("onSurface/surfaceContainerHighest", scheme.onSurface, scheme.surfaceContainerHighest),
        Triple("onSurfaceVariant/surfaceContainerHigh", scheme.onSurfaceVariant, scheme.surfaceContainerHigh),
        // Secondary lines on the canvas and in the neutral cards: a settings row's supporting
        // text, the sign-in consent line, the plan card's reset line.
        Triple("onSurfaceVariant/surface", scheme.onSurfaceVariant, scheme.surface),
        Triple("onSurfaceVariant/surfaceContainerLow", scheme.onSurfaceVariant, scheme.surfaceContainerLow),
        // The notifications-off card's headline.
        Triple("error/surfaceContainerLow", scheme.error, scheme.surfaceContainerLow),
        Triple("onPrimaryFixed/primaryFixed", scheme.onPrimaryFixed, scheme.primaryFixed),
        Triple("onSecondaryFixed/secondaryFixed", scheme.onSecondaryFixed, scheme.secondaryFixed),
        Triple("onTertiaryFixed/tertiaryFixed", scheme.onTertiaryFixed, scheme.tertiaryFixed),
        // Accent text drawn straight on the canvas: the assistant badge, a card's
        // eyebrow line, an inline error.
        Triple("primary/surface", scheme.primary, scheme.surface),
        Triple("tertiary/surface", scheme.tertiary, scheme.surface),
        Triple("error/surface", scheme.error, scheme.surface),
    )

    private fun assertAllPass(name: String, scheme: ColorScheme) {
        val failures = pairs(scheme)
            .map { (label, fg, bg) -> label to contrast(fg, bg) }
            .filter { (_, ratio) -> ratio < 4.5 }
            .joinToString("\n") { (label, ratio) -> "  %s: %.2f:1".format(label, ratio) }
        assertTrue("$name scheme below WCAG AA (4.5:1):\n$failures", failures.isEmpty())
    }

    @Test fun `light scheme clears AA on every text pair`() = assertAllPass("light", SuperinLightColors)

    @Test fun `dark scheme clears AA on every text pair`() = assertAllPass("dark", SuperinDarkColors)
}
