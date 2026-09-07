package com.superin.platform.sdk.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.sp
import com.superin.platform.sdk.R

private val BeVietnamPro = FontFamily(
    Font(R.font.superin_bevietnampro_regular, FontWeight.Normal),
    Font(R.font.superin_bevietnampro_medium, FontWeight.Medium),
    Font(R.font.superin_bevietnampro_semibold, FontWeight.SemiBold),
)

/**
 * Centre the extra leading instead of stacking it above the line.
 *
 * The design's line-heights are 1.4-1.6x the font size, and the stated reason is
 * Vietnamese tone marks: `ệ`, `ở`, `ứ` need room *above* the glyph, and the
 * default alignment would spend that room below it.
 */
private val Diacritics = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.None,
)

private fun tier(size: Int, lineHeight: Int, weight: FontWeight, tracking: Float) = TextStyle(
    fontFamily = BeVietnamPro,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = tracking.sp,
    lineHeightStyle = Diacritics,
)

internal val SuperinTypography = Typography(
    displayLarge = tier(57, 68, FontWeight.Normal, -0.25f),
    displayMedium = tier(45, 56, FontWeight.Normal, 0f),
    // No design tier for displaySmall; the M3 metric, in the design's font.
    displaySmall = tier(36, 44, FontWeight.Normal, 0f),
    headlineLarge = tier(32, 44, FontWeight.SemiBold, 0f),
    headlineMedium = tier(24, 34, FontWeight.SemiBold, 0f),
    headlineSmall = tier(20, 30, FontWeight.SemiBold, 0f),
    titleLarge = tier(22, 32, FontWeight.Medium, 0f),
    titleMedium = tier(16, 24, FontWeight.SemiBold, 0.15f),
    titleSmall = tier(14, 22, FontWeight.SemiBold, 0.1f),
    bodyLarge = tier(16, 26, FontWeight.Normal, 0.5f),
    bodyMedium = tier(14, 22, FontWeight.Normal, 0.25f),
    bodySmall = tier(12, 18, FontWeight.Normal, 0.4f),
    labelLarge = tier(14, 20, FontWeight.Medium, 0.1f),
    labelMedium = tier(12, 16, FontWeight.Medium, 0.5f),
    labelSmall = tier(11, 16, FontWeight.Medium, 0.5f),
)
