package com.superin.platform.sdk.ui.theme

import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/** The iOS Dynamic Type scale of spec §1 Type, slot by slot where the screens lean on it. */
class TypographyTest {
    private val t = SuperinTypography

    @Test fun `large title is 34 on 41 bold, tight tracking`() {
        assertEquals(34.sp, t.displaySmall.fontSize)
        assertEquals(41.sp, t.displaySmall.lineHeight)
        assertEquals(FontWeight.Bold, t.displaySmall.fontWeight)
        assertEquals((-0.035).em, t.displaySmall.letterSpacing)
    }

    @Test fun `body and headline are 17 on 22`() {
        assertEquals(17.sp, t.bodyLarge.fontSize)
        assertEquals(22.sp, t.bodyLarge.lineHeight)
        assertEquals(FontWeight.Normal, t.bodyLarge.fontWeight)
        assertEquals(17.sp, t.titleMedium.fontSize)
        assertEquals(FontWeight.SemiBold, t.titleMedium.fontWeight)
    }

    @Test fun `section title, card title, footnote, tab label`() {
        assertEquals(22.sp, t.headlineMedium.fontSize)
        assertEquals(20.sp, t.titleLarge.fontSize)
        assertEquals(13.sp, t.bodySmall.fontSize)
        assertEquals(11.sp, t.labelSmall.fontSize)
        assertEquals(0f.em, t.labelSmall.letterSpacing)
    }

    @Test fun `every slot is Inter with room for diacritics`() {
        listOf(
            t.displayLarge, t.displayMedium, t.displaySmall, t.headlineLarge, t.headlineMedium,
            t.headlineSmall, t.titleLarge, t.titleMedium, t.titleSmall, t.bodyLarge, t.bodyMedium,
            t.bodySmall, t.labelLarge, t.labelMedium, t.labelSmall,
        ).forEach {
            assertNotNull(it.fontFamily)
            assertEquals(Diacritics, it.lineHeightStyle)
        }
    }
}
