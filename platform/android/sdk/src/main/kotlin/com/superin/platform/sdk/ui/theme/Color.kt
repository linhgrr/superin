package com.superin.platform.sdk.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * The "Modern Material Iris" palette.
 *
 * Light is copied verbatim from the design system's machine token block — the
 * one Stitch renders the mockups from. Where that block and the document's prose
 * disagree (they do, on `primary`), the block wins, because it is what the
 * approved screens are drawn with.
 *
 * Note `primaryContainer` is more saturated than `primary`, inverting the usual
 * M3 relation. That is the design's intent: the saturated container is the chat
 * user bubble, the selected chip and the tonal button in every mockup.
 */
internal val SuperinLightColors = lightColorScheme(
    primary = Color(0xFF183CE6),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF3D5AFE),
    onPrimaryContainer = Color(0xFFF1F0FF),
    inversePrimary = Color(0xFFBBC3FF),
    secondary = Color(0xFF006B5E),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFF94F0DF),
    onSecondaryContainer = Color(0xFF006F62),
    tertiary = Color(0xFF006429),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFF0B7F38),
    onTertiaryContainer = Color(0xFFCAFFCC),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF93000A),
    background = Color(0xFFF9F9FC),
    onBackground = Color(0xFF1A1C1E),
    surface = Color(0xFFF9F9FC),
    onSurface = Color(0xFF1A1C1E),
    surfaceVariant = Color(0xFFE2E2E5),
    onSurfaceVariant = Color(0xFF444656),
    surfaceDim = Color(0xFFDADADC),
    surfaceBright = Color(0xFFF9F9FC),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF3F3F6),
    surfaceContainer = Color(0xFFEEEEF0),
    surfaceContainerHigh = Color(0xFFE8E8EA),
    surfaceContainerHighest = Color(0xFFE2E2E5),
    surfaceTint = Color(0xFF2848EE),
    outline = Color(0xFF757688),
    outlineVariant = Color(0xFFC5C5D9),
    inverseSurface = Color(0xFF2F3133),
    inverseOnSurface = Color(0xFFF0F0F3),
    primaryFixed = Color(0xFFDEE0FF),
    primaryFixedDim = Color(0xFFBBC3FF),
    onPrimaryFixed = Color(0xFF000F5D),
    onPrimaryFixedVariant = Color(0xFF002CCD),
    secondaryFixed = Color(0xFF97F3E2),
    secondaryFixedDim = Color(0xFF7AD7C6),
    onSecondaryFixed = Color(0xFF00201B),
    onSecondaryFixedVariant = Color(0xFF005047),
    tertiaryFixed = Color(0xFF93F9A2),
    tertiaryFixedDim = Color(0xFF77DC89),
    onTertiaryFixed = Color(0xFF002109),
    onTertiaryFixedVariant = Color(0xFF005321),
)

/**
 * Dark, from the one place the design document describes one: its prose.
 *
 * Roles the prose names are copied as written. Roles it omits take this
 * palette's own `*Fixed` values, which are that hue's light/dark text tones and
 * are already part of the design — nothing here is invented. The four `error`
 * roles and `scrim` keep the `darkColorScheme()` defaults, because the prose's
 * dark error IS the M3 baseline and restating it would only invite drift. The
 * six `*Fixed` roles are theme-independent by M3 definition, so they repeat the
 * light values.
 *
 * ONE DEPARTURE, measured: the prose's dark `primary #536DFE` fails the AA the
 * same document claims — 4.41:1 as text on `surface`, 4.07:1 against a dark
 * `onPrimary`, and 4.21:1 against white. No `onPrimary` rescues it; the tone is
 * a light-theme primary, not a dark-theme one. It is replaced by `#BBC3FF`,
 * which this palette already contains as `inversePrimary`/`primaryFixedDim`, and
 * which measures 10.94:1 and 10.08:1. The saturated blue is not lost: the
 * design uses it as a *fill*, and `primaryContainer #2A337E` is untouched.
 */
internal val SuperinDarkColors = darkColorScheme(
    primary = Color(0xFFBBC3FF),
    onPrimary = Color(0xFF000F5D),
    primaryContainer = Color(0xFF2A337E),
    onPrimaryContainer = Color(0xFFDDE1FF),
    inversePrimary = Color(0xFF183CE6),
    secondary = Color(0xFF4DB6AC),
    onSecondary = Color(0xFF00201B),
    secondaryContainer = Color(0xFF004D40),
    onSecondaryContainer = Color(0xFF97F3E2),
    tertiary = Color(0xFF4ADE80),
    onTertiary = Color(0xFF002109),
    tertiaryContainer = Color(0xFF005321),
    onTertiaryContainer = Color(0xFF93F9A2),
    background = Color(0xFF121316),
    onBackground = Color(0xFFE2E2E6),
    surface = Color(0xFF121316),
    onSurface = Color(0xFFE2E2E6),
    surfaceVariant = Color(0xFF44474E),
    onSurfaceVariant = Color(0xFFC4C6D0),
    surfaceDim = Color(0xFF121316),
    surfaceBright = Color(0xFF383C43),
    surfaceContainerLowest = Color(0xFF0D0E11),
    surfaceContainerLow = Color(0xFF1A1C20),
    surfaceContainer = Color(0xFF22252A),
    surfaceContainerHigh = Color(0xFF2D3137),
    surfaceContainerHighest = Color(0xFF383C43),
    surfaceTint = Color(0xFFBBC3FF),
    outline = Color(0xFF8E9099),
    outlineVariant = Color(0xFF44474E),
    inverseSurface = Color(0xFFE2E2E6),
    inverseOnSurface = Color(0xFF1A1C1E),
    primaryFixed = Color(0xFFDEE0FF),
    primaryFixedDim = Color(0xFFBBC3FF),
    onPrimaryFixed = Color(0xFF000F5D),
    onPrimaryFixedVariant = Color(0xFF002CCD),
    secondaryFixed = Color(0xFF97F3E2),
    secondaryFixedDim = Color(0xFF7AD7C6),
    onSecondaryFixed = Color(0xFF00201B),
    onSecondaryFixedVariant = Color(0xFF005047),
    tertiaryFixed = Color(0xFF93F9A2),
    tertiaryFixedDim = Color(0xFF77DC89),
    onTertiaryFixed = Color(0xFF002109),
    onTertiaryFixedVariant = Color(0xFF005321),
)
