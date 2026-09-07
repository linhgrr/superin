package com.superin.platform.sdk.ui.theme

import androidx.compose.ui.unit.dp

/**
 * The design's 8dp grid, as the subset the screens actually use.
 *
 * A plain object, not a CompositionLocal: these do not vary by theme, so a
 * local would buy a lookup and nothing else. It lives here rather than in `:app`
 * because a plugin ui module cannot depend on `:app`, and a plugin laying out to
 * a different grid is exactly the inconsistency this exists to stop.
 */
object Spacing {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val base = 16.dp
    val lg = 20.dp
    val xl = 24.dp
    val xxl = 32.dp

    /** Horizontal page margin — `margin-compact` in the design. */
    val screenMargin = 16.dp
}
