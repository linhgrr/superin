package com.superin.app.store

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.superin.app.PreviewEntry
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.colors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

class FeaturedCardTest {
    private fun app(id: String, installed: Boolean) =
        StoreAppOut(id = id, name = id, icon = "", premium = false, installed = installed, entitled = installed)

    @Test
    fun `the first catalogue app this build bundles and the user has not installed is featured`() {
        val apps = listOf(
            app("todo", installed = true),
            app("wallet", installed = false), // not bundled
            app("notes", installed = false),
            app("habits", installed = false),
        )
        val bundled = mapOf("todo" to PreviewEntry, "notes" to PreviewEntry, "habits" to PreviewEntry)

        assertEquals("notes", featuredApp(apps, bundled)?.id)
    }

    @Test
    fun `nothing left to install features nothing`() {
        val apps = listOf(app("todo", installed = true), app("wallet", installed = false))
        assertNull(featuredApp(apps, mapOf("todo" to PreviewEntry)))
    }

    private fun contrast(a: Color, b: Color): Float {
        val la = a.luminance() + 0.05f
        val lb = b.luminance() + 0.05f
        return max(la, lb) / min(la, lb)
    }

    @Test
    fun `white text clears AA on the Iris card and on its prompt chip`() {
        // White on Iris is also Iris on the white capsule: one pair, both directions.
        val hue = AppAccent.Iris.colors()
        val chip = hue.onContainer.copy(alpha = FEATURED_CHIP_ALPHA).compositeOver(hue.container)
        assertTrue(contrast(hue.onContainer, hue.container) >= 4.5f)
        assertTrue("chip ${contrast(hue.onContainer, chip)}", contrast(hue.onContainer, chip) >= 4.5f)
    }
}
