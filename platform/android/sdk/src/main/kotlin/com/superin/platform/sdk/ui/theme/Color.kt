package com.superin.platform.sdk.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.superin.platform.sdk.AppAccent

/**
 * The flat-frosted palette (spec §1 Colour): iOS 26's neutrals and an iris tint, tuned until
 * every pair the screens draw clears WCAG AA. Every M3 role is set on purpose so a stock
 * component never falls back to M3's baseline purple; the roles M3 has no slot for are in
 * [SuperinColors]. Fills are translucent like iOS fills, so one value reads on a card and on
 * the background alike; text colours are opaque.
 */
private val Iris = Color(0xFF3150F5)
private val IrisDark = Color(0xFF98A5FF)
private val RedLight = Color(0xFFBF1F17)
private val RedDark = Color(0xFFFF7A73)

/** At or above this, text on the frosted chrome survives any content scrolling beneath it. */
const val FROSTED_ALPHA_FLOOR = 0.94f

/** Roles M3 has no slot for, read as `SuperinTheme.colors`. */
@Immutable
data class SuperinColors(
    val groupedBackground: Color,
    val card: Color,
    val sheetSurface: Color,
    val elevatedCard: Color,
    val label: Color,
    val label2: Color,
    val outline: Color,
    val hairline: Color,
    val tint: Color,
    val tintSoft: Color,
    val grayFill: Color,
    val segmentThumb: Color,
    val sentBubble: Color,
    val receivedBubble: Color,
    val red: Color,
    val redSoft: Color,
    val amber: Color,
    val frosted: Color,
    val activeDot: Color,
)

internal val LightSuperinColors = SuperinColors(
    groupedBackground = Color(0xFFF4F5FA),
    card = Color(0xFFFFFFFF),
    sheetSurface = Color(0xFFF4F5FA),
    elevatedCard = Color(0xFFFFFFFF),
    label = Color(0xFF0A0A0F),
    label2 = Color(0xFF636368),
    outline = Color(0xFF8A8A8F),
    hairline = Color(0x14000000),
    tint = Iris,
    tintSoft = Color(0x1A3150F5),
    grayFill = Color(0x1F767680),
    segmentThumb = Color(0xFFFFFFFF),
    sentBubble = Iris,
    receivedBubble = Color(0xFFE9E9EF),
    red = RedLight,
    redSoft = Color(0x1ABF1F17),
    amber = Color(0xFFB45309),
    frosted = Color(0xF0FAFAFD),
    activeDot = Color(0xFF16A34A),
)

internal val DarkSuperinColors = SuperinColors(
    groupedBackground = Color(0xFF000000),
    card = Color(0xFF1C1C1F),
    sheetSurface = Color(0xFF1C1C1F),
    elevatedCard = Color(0xFF2A2A2F),
    label = Color(0xFFFFFFFF),
    label2 = Color(0xFF9C9CA4),
    outline = Color(0xFF7A7A80),
    hairline = Color(0x1FFFFFFF),
    tint = IrisDark,
    tintSoft = Color(0x297C8DFF),
    grayFill = Color(0x3D767680),
    segmentThumb = Color(0xFF5A5A60),
    sentBubble = Color(0xFF3D5AFE),
    receivedBubble = Color(0xFF2A2A2F),
    red = RedDark,
    redSoft = Color(0x1FFF7A73),
    amber = Color(0xFFFBBF24),
    frosted = Color(0xF01E1E22),
    activeDot = Color(0xFF16A34A),
)

/**
 * The per-app hues (spec §1): white glyph on each, the same in light and dark, decorative
 * identity only -- never a text colour. Teal, Green, Sky and Orange are the -600 shades of the
 * mock's hues: the mock's own values put a white glyph under WCAG 1.4.11's 3:1.
 */
internal val Hues: Map<AppAccent, Color> = mapOf(
    AppAccent.Iris to Iris,
    AppAccent.Teal to Color(0xFF0D9488),
    AppAccent.Green to Color(0xFF16A34A),
    AppAccent.Violet to Color(0xFF8B5CF6),
    AppAccent.Sky to Color(0xFF0284C7),
    AppAccent.Orange to Color(0xFFEA580C),
    AppAccent.Pink to Color(0xFFEC4899),
    AppAccent.Indigo to Color(0xFF6366F1),
)

private val TintSoftSolidLight = Color(0xFFEAEDFE)
private val TintSoftSolidDark = Color(0xFF2B2E43)

internal val SuperinLightColors = lightColorScheme(
    primary = Iris,
    onPrimary = Color.White,
    primaryContainer = Iris,
    onPrimaryContainer = Color.White,
    inversePrimary = IrisDark,
    secondary = Iris,
    onSecondary = Color.White,
    secondaryContainer = LightSuperinColors.tintSoft,
    onSecondaryContainer = Iris,
    tertiary = Iris,
    onTertiary = Color.White,
    tertiaryContainer = LightSuperinColors.tintSoft,
    onTertiaryContainer = Iris,
    error = RedLight,
    onError = Color.White,
    errorContainer = LightSuperinColors.redSoft,
    onErrorContainer = RedLight,
    background = LightSuperinColors.groupedBackground,
    onBackground = LightSuperinColors.label,
    surface = LightSuperinColors.groupedBackground,
    onSurface = LightSuperinColors.label,
    surfaceVariant = Color(0xFFE3E3E9),
    onSurfaceVariant = LightSuperinColors.label2,
    surfaceDim = LightSuperinColors.groupedBackground,
    surfaceBright = LightSuperinColors.card,
    surfaceContainerLowest = LightSuperinColors.card,
    surfaceContainerLow = LightSuperinColors.sheetSurface,
    surfaceContainer = LightSuperinColors.receivedBubble,
    surfaceContainerHigh = Color(0xFFFFFFFF),
    surfaceContainerHighest = Color(0xFFE3E3E9),
    surfaceTint = Iris,
    outline = LightSuperinColors.outline,
    outlineVariant = LightSuperinColors.hairline,
    inverseSurface = Color(0xFF1C1C1F),
    inverseOnSurface = Color(0xFFF4F5FA),
    scrim = Color.Black,
    primaryFixed = TintSoftSolidLight,
    primaryFixedDim = TintSoftSolidLight,
    onPrimaryFixed = Iris,
    onPrimaryFixedVariant = Iris,
    secondaryFixed = TintSoftSolidLight,
    secondaryFixedDim = TintSoftSolidLight,
    onSecondaryFixed = Iris,
    onSecondaryFixedVariant = Iris,
    tertiaryFixed = TintSoftSolidLight,
    tertiaryFixedDim = TintSoftSolidLight,
    onTertiaryFixed = Iris,
    onTertiaryFixedVariant = Iris,
)

internal val SuperinDarkColors = darkColorScheme(
    primary = IrisDark,
    onPrimary = Color.Black,
    primaryContainer = DarkSuperinColors.sentBubble,
    onPrimaryContainer = Color.White,
    inversePrimary = Iris,
    secondary = IrisDark,
    onSecondary = Color.Black,
    secondaryContainer = DarkSuperinColors.tintSoft,
    onSecondaryContainer = IrisDark,
    tertiary = IrisDark,
    onTertiary = Color.Black,
    tertiaryContainer = DarkSuperinColors.tintSoft,
    onTertiaryContainer = IrisDark,
    error = RedDark,
    onError = Color.Black,
    errorContainer = DarkSuperinColors.redSoft,
    onErrorContainer = RedDark,
    background = DarkSuperinColors.groupedBackground,
    onBackground = DarkSuperinColors.label,
    surface = DarkSuperinColors.groupedBackground,
    onSurface = DarkSuperinColors.label,
    surfaceVariant = Color(0xFF3A3A3F),
    onSurfaceVariant = DarkSuperinColors.label2,
    surfaceDim = DarkSuperinColors.groupedBackground,
    surfaceBright = DarkSuperinColors.card,
    surfaceContainerLowest = DarkSuperinColors.card,
    surfaceContainerLow = DarkSuperinColors.sheetSurface,
    surfaceContainer = DarkSuperinColors.receivedBubble,
    surfaceContainerHigh = Color(0xFF2C2C30),
    surfaceContainerHighest = Color(0xFF3A3A3F),
    surfaceTint = IrisDark,
    outline = DarkSuperinColors.outline,
    outlineVariant = DarkSuperinColors.hairline,
    inverseSurface = Color(0xFFF4F5FA),
    inverseOnSurface = Color(0xFF1C1C1F),
    scrim = Color.Black,
    primaryFixed = TintSoftSolidDark,
    primaryFixedDim = TintSoftSolidDark,
    onPrimaryFixed = IrisDark,
    onPrimaryFixedVariant = IrisDark,
    secondaryFixed = TintSoftSolidDark,
    secondaryFixedDim = TintSoftSolidDark,
    onSecondaryFixed = IrisDark,
    onSecondaryFixedVariant = IrisDark,
    tertiaryFixed = TintSoftSolidDark,
    tertiaryFixedDim = TintSoftSolidDark,
    onTertiaryFixed = IrisDark,
    onTertiaryFixedVariant = IrisDark,
)
