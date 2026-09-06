package com.superin.platform.sdk

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable

class PlatformContext(val http: PlatformHttp)

/**
 * A plugin's UI entry point.
 *
 * Deliberately does NOT receive a NavGraphBuilder. Route strings in
 * Navigation Compose are global, and `NavGraphBuilder.addDestination`
 * resolves a duplicate by replacement — so a plugin that could register its
 * own destination could silently replace a shell screen (a plugin declaring
 * the route "store" used to take over the Store tab). The platform owns
 * every route string; a plugin supplies only a composable.
 *
 * A plugin needing internal navigation nests its own NavHost inside
 * [Content], which keeps its back stack local to the plugin.
 */
interface AppEntry {
    /** Must match the `id` in this plugin's `app.toml`. */
    val appId: String

    /**
     * This plugin's one-line description, for the Store row.
     *
     * A resource and not a `String`, and supplied by the plugin rather than by the
     * backend's manifest, because a description is a sentence and a sentence has a
     * language. `app.toml` carried it until 2d, which meant the Store showed every
     * user the same untranslated text — spec §4b rule 1, the backend emits codes and
     * data, the client renders prose. The plugin already ships
     * `res/values{,-vi}/strings.xml`, so this costs it nothing.
     *
     * `name` stays in the manifest: a product name is not prose.
     */
    @get:StringRes
    val descriptionRes: Int

    @Composable
    fun Content(platform: PlatformContext)
}
