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
     * The plugin's own name for itself, shown on the shell's title bar.
     *
     * A fallback, not the primary source: the shell prefers the name from the
     * Store catalogue so the title matches the Store listing the user installed
     * from, and uses this whenever that catalogue is not available -- before the
     * Store request lands, and permanently if it failed. Without it a user who
     * opens a plugin from a chat card while the Store is down lands on a blank
     * title bar with no way to fix it.
     *
     * A resource id rather than a String because it is user-visible copy and this
     * project keeps all of that in `values/` and `values-vi/`.
     */
    @get:StringRes
    val titleRes: Int

    @Composable
    fun Content(platform: PlatformContext)
}
