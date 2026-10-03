package com.superin.platform.sdk.ui

import androidx.compose.runtime.Composable
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.PlatformContext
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
        val bundled = mapOf("todo" to entry("todo", AppAccent.Tertiary))
        assertEquals(AppAccent.Tertiary, accentOf("todo", bundled))
    }

    @Test
    fun `an app this build does not bundle falls back to primary`() {
        // The Store lists catalogue apps that are not on this classpath; they have no
        // entry to declare an accent, and primary is the brand's own colour.
        assertEquals(AppAccent.Primary, accentOf("expenses", emptyMap()))
    }
}
