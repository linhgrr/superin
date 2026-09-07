package com.superin.app

import androidx.test.core.app.ApplicationProvider
import com.superin.platform.sdk.AppRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
// Plain Application, as every other Robolectric test in this module does: this one needs
// Resources and the classpath, and the real SuperinApp would build the whole AppGraph --
// token store, device-id store -- so a future failure inside onCreate() would surface here
// as a broken plugin-discovery test.
@Config(application = android.app.Application::class)
class AppEntryConformanceTest {
    // From the build, not restated here: a hand-written list would pass by agreeing
    // with itself while the APK bundled something else.
    private val bundled = System.getProperty("superin.bundledAppIds").also {
        // A missing property means this ran outside Gradle (e.g. from an IDE run
        // config), where `bundled` would silently become [] and the first test would
        // fail comparing "[]" against a real registry -- a true but baffling result.
        assertFalse(
            "superin.bundledAppIds system property is not set; it comes from " +
                "app/build.gradle.kts and this test must be run through Gradle",
            it.isNullOrEmpty(),
        )
    }.orEmpty().split(",").filter { it.isNotBlank() }.sorted()

    @Test
    fun `every bundled plugin is on the service loader's classpath`() {
        // The only place this can be asserted: a plugin's own module sees only itself,
        // so a META-INF/services entry dropped by resource merging would look like
        // "the plugin wasn't discovered" everywhere else.
        assertEquals(bundled, AppRegistry.load().map { it.appId }.sorted())
    }

    @Test
    fun `every entry's resources are its own`() {
        // Generalises the three tests TodoEntryDiscoveryTest used to hold: an id wired
        // to another module's resource draws the wrong plugin's name or icon, and the
        // resourcePrefix convention is what makes that checkable for every plugin at
        // once rather than one assertion per plugin per resource.
        //
        // Deliberately the prefix, not the exact id the retired test pinned: the three
        // fields share no uniform suffix (`todo_store_description`, not `todo_description`),
        // so an exact assertion would have to name one plugin's resources and would rebuild
        // the per-plugin test this replaced. A title wired to its own description survives
        // this and is caught by reading the Store row -- the same trade check_isolation.py's
        // _entry_violations documents for its own deliberate hole.
        val resources = ApplicationProvider.getApplicationContext<android.app.Application>().resources
        AppRegistry.load().forEach { entry ->
            listOf(entry.titleRes, entry.iconRes, entry.descriptionRes).forEach { id ->
                val name = resources.getResourceEntryName(id)
                assertTrue(
                    "${entry.appId} points at resource '$name', which is not ${entry.appId}_*",
                    name.startsWith("${entry.appId}_"),
                )
            }
        }
    }
}
