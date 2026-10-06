package com.superin.platform.sdk.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

/** Spec §1 Shape: 24 for cards and groups, 28 for sheets, a capsule for chips. */
class ShapeTest {
    @Test fun `cards, sheets and chips`() {
        assertEquals(RoundedCornerShape(24.dp), SuperinShapes.large)
        assertEquals(RoundedCornerShape(28.dp), SuperinShapes.extraLarge)
        assertEquals(PillShape, SuperinShapes.small)
        assertEquals(RoundedCornerShape(percent = 23), AppIconShape)
    }
}
