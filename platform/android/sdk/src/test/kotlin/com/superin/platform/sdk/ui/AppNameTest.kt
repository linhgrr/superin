package com.superin.platform.sdk.ui

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.R
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** [appNameOf]: a bundled app is named by its plugin in the app language, any other by the catalogue. */
@RunWith(RobolectricTestRunner::class)
class AppNameTest {
    @get:Rule val compose = createComposeRule()

    // Any SDK string stands in for a plugin's title: the resolver only reads it through resources.
    private val entry = object : AppEntry {
        override val appId = "todo"
        override val titleRes = R.string.superin_error_app_not_installed
        override val iconRes = 0
        override val descriptionRes = 0

        @Composable
        override fun Content(platform: PlatformContext, params: Map<String, String>) = Unit
    }

    private val context get() = RuntimeEnvironment.getApplication()

    @Test
    @Config(qualifiers = "vi")
    fun `a bundled app is named by its plugin, an unbundled one by the catalogue`() {
        lateinit var bundledName: String
        lateinit var unbundledName: String
        compose.setContent {
            bundledName = appNameOf("todo", mapOf("todo" to entry), fallback = "Todo")
            unbundledName = appNameOf("chess", mapOf("todo" to entry), fallback = "Chess")
        }
        assertEquals(context.getString(entry.titleRes), bundledName)
        assertEquals("Chess", unbundledName)
    }

    @Test
    @Config(qualifiers = "vi")
    fun `outside composition the same rule reads through the given resources`() {
        val resources: Resources = context.resources
        assertEquals(resources.getString(entry.titleRes), appNameOf("todo", mapOf("todo" to entry), "Todo", resources))
        assertEquals("Chess", appNameOf("chess", mapOf("todo" to entry), "Chess", resources))
    }
}
