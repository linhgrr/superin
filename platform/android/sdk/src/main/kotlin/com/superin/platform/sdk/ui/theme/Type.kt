package com.superin.platform.sdk.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.superin.platform.sdk.R

/**
 * Centre the extra leading instead of stacking it above the line, and never trim it:
 * Vietnamese stacked tone marks (`ệ`, `ở`, `ứ`) need room above the glyph.
 */
internal val Diacritics = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.None,
)

private val Weights = listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold)

/**
 * Inter at one optical size, in every weight a slot or inline Markdown bold can ask for.
 *
 * A [Font]'s variation settings are fixed, so there is one family per opsz: the slot's size
 * picks the family, the slot's weight picks the font inside it. The raw `opsz` setting is used
 * rather than `FontVariation.opticalSizing`, which resolves against the font scale; the caller
 * clamps it to the font's 14..32 axis, which is what the approved mocks' CSS optical sizing
 * rendered.
 */
private fun inter(opsz: Float) = FontFamily(
    Weights.map { weight ->
        Font(
            R.font.superin_inter_variable,
            weight,
            variationSettings = FontVariation.Settings(
                FontVariation.weight(weight.weight),
                FontVariation.Setting("opsz", opsz),
            ),
        )
    },
)

// No cache: Font and FontFamily have value equality, so Compose's font cache dedupes equal families.
private fun tier(size: Int, lineHeight: Int, weight: FontWeight, trackingEm: Float) = TextStyle(
    fontFamily = inter(size.toFloat().coerceIn(14f, 32f)),
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = trackingEm.em,
    lineHeightStyle = Diacritics,
)

/** iOS's default Dynamic Type scale on M3's 15 slots (spec §1 Type). */
internal val SuperinTypography = Typography(
    displayLarge = tier(57, 64, FontWeight.Bold, -0.035f),
    displayMedium = tier(45, 52, FontWeight.Bold, -0.035f),
    displaySmall = tier(34, 41, FontWeight.Bold, -0.035f),
    headlineLarge = tier(28, 34, FontWeight.Bold, -0.03f),
    headlineMedium = tier(22, 28, FontWeight.Bold, -0.03f),
    headlineSmall = tier(20, 25, FontWeight.SemiBold, -0.03f),
    titleLarge = tier(20, 25, FontWeight.SemiBold, -0.03f),
    titleMedium = tier(17, 22, FontWeight.SemiBold, -0.025f),
    titleSmall = tier(15, 20, FontWeight.SemiBold, -0.02f),
    bodyLarge = tier(17, 22, FontWeight.Normal, -0.025f),
    bodyMedium = tier(15, 20, FontWeight.Normal, -0.02f),
    bodySmall = tier(13, 18, FontWeight.Normal, -0.01f),
    labelLarge = tier(15, 20, FontWeight.SemiBold, -0.02f),
    labelMedium = tier(13, 18, FontWeight.Medium, -0.01f),
    labelSmall = tier(11, 13, FontWeight.SemiBold, 0f),
)
