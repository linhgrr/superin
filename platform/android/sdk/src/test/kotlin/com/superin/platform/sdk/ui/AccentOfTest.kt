package com.superin.platform.sdk.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.ui.theme.Hues
import org.junit.Assert.assertEquals
import org.junit.Test

class AccentOfTest {
    private fun entry(id: String, declared: AppAccent) = object : AppEntry {
        override val appId = id
        override val titleRes = 0
        override val iconRes = 0
        override val descriptionRes = 0
        override val accent = declared

        @Composable
        override fun Content(platform: PlatformContext, params: Map<String, String>) = Unit
    }

    @Test
    fun `a bundled app wears the accent it declares`() {
        val bundled = mapOf("todo" to entry("todo", AppAccent.Green))
        assertEquals(AppAccent.Green, accentOf("todo", bundled))
    }

    @Test
    fun `an app this build does not bundle falls back to iris`() {
        // The Store lists catalogue apps that are not on this classpath; they have no
        // entry to declare an accent, and iris is the brand's own colour.
        assertEquals(AppAccent.Iris, accentOf("expenses", emptyMap()))
    }

    @Test fun `every hue is drawn white on its own colour`() {
        AppAccent.entries.forEach { accent ->
            val c = accent.colors()
            assertEquals(Color.White, c.onContainer)
            assertEquals(Hues.getValue(accent.name), c.container)
        }
    }
}
