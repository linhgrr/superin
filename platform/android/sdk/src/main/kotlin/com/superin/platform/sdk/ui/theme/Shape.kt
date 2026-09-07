package com.superin.platform.sdk.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

internal val SuperinShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/**
 * The design's pill: every button, chip and composer bar in it.
 *
 * Outside [SuperinShapes] because M3 has five shape slots and this is a sixth
 * thing — a fully rounded end cap, not a corner radius. Public and named here so
 * four screens do not each spell `RoundedCornerShape(percent = 50)`.
 */
val PillShape = RoundedCornerShape(percent = 50)
