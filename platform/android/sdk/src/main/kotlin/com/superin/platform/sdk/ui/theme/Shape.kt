package com.superin.platform.sdk.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * The design's capsule: every button, chip, composer and the floating tab bar. Declared first
 * because [SuperinShapes.small] is it -- that slot is what every M3 chip reads, so chips become
 * capsules through the token rather than per call site (spec §1 Shape).
 */
val PillShape = RoundedCornerShape(percent = 50)

/** An app icon's squircle: a 23% corner reads as iOS's continuous corner at icon sizes. */
val AppIconShape = RoundedCornerShape(percent = 23)

/** The large slot's corner, also the radius of an inset group's first and last row. */
internal val LargeCorner = 24.dp

internal val SuperinShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = PillShape,
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(LargeCorner),
    extraLarge = RoundedCornerShape(28.dp),
)
