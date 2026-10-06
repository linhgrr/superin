package com.superin.app

import androidx.test.core.app.ApplicationProvider
import com.superin.platform.sdk.AppRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
    fun `no two bundled plugins share a hue`() {
        // Spec §1: the hue is an app's identity on every tile and card; two alike would
        // read as one app.
        val accents = AppRegistry.load().map { it.appId to it.accent }
        val clashes = accents.groupBy({ it.second }, { it.first }).filterValues { it.size > 1 }
        assertTrue("plugins sharing a hue: $clashes", clashes.isEmpty())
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
            val ids = listOf(entry.titleRes, entry.iconRes, entry.descriptionRes) +
                entry.abilities + entry.prompts.map { it.textRes } + entry.dataUse +
                toolNames(entry.appId).mapNotNull(entry::toolLabel)
            ids.forEach { id ->
                val name = resources.getResourceEntryName(id)
                assertTrue(
                    "${entry.appId} points at resource '$name', which is not ${entry.appId}_*",
                    name.startsWith("${entry.appId}_"),
                )
            }
        }
    }

    @Test
    fun `every entry says what it lets Superin do`() {
        // The Store, the chat's suggestions and the apps sheet are built from these;
        // an entry without them would render as an empty card.
        AppRegistry.load().forEach { entry ->
            assertTrue("${entry.appId}: needs at least 2 abilities", entry.abilities.size >= 2)
            assertTrue("${entry.appId}: needs at least 2 prompts", entry.prompts.size >= 2)
            assertTrue("${entry.appId}: needs at least 1 data-use line", entry.dataUse.isNotEmpty())
        }
    }

    @Test
    fun `every tool a plugin's backend registers has a label`() {
        // The chat's step list and Activity show this label instead of the raw tool
        // name; a tool added to tools.py without one would surface as "Used Todo".
        AppRegistry.load().forEach { entry ->
            val tools = toolNames(entry.appId)
            assertTrue("${entry.appId}: found no @tool in tools.py — has the decorator changed?", tools.isNotEmpty())
            tools.forEach { tool ->
                assertTrue(
                    "${entry.appId}: tool $tool is not namespaced ${entry.appId}.*",
                    tool.startsWith("${entry.appId}."),
                )
                assertNotNull("${entry.appId}: no toolLabel for $tool", entry.toolLabel(tool))
            }
        }
    }

    // The backend is the source of truth for which tools exist; reading the file keeps
    // this test from agreeing with a hand-copied list while tools.py moves on.
    private fun toolNames(appId: String): List<String> {
        val root = System.getProperty("superin.repoRoot").orEmpty()
        assertFalse("superin.repoRoot is not set; run this test through Gradle", root.isEmpty())
        val source = java.io.File(root, "apps/$appId/service/tools.py").readText()
        val names = Regex("""@tool\(\s*"([a-z0-9_]+\.[a-z0-9_]+)"""").findAll(source).map { it.groupValues[1] }.toList()
        // A decorator in another form (name=..., single quotes) would drop out of the regex silently.
        assertEquals(
            "$appId: an @tool( in tools.py was not parsed — has the decorator form changed?",
            Regex("""@tool\(""").findAll(source).count(),
            names.size,
        )
        return names
    }
}
