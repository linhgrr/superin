package com.superin.platform.sdk

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable

class PlatformContext(val http: PlatformHttp)

data class AppNotification(
    @StringRes val titleRes: Int,
    @StringRes val bodyRes: Int,
    val bodyArgs: List<String> = emptyList(),
    val params: Map<String, String> = emptyMap(),
)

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

    /**
     * The plugin's own icon, shipped in its own module's `res/drawable`.
     *
     * Resolved the *opposite* way round from [titleRes], on purpose. The title prefers
     * the Store catalogue so it matches the listing the user installed from; the icon
     * prefers this, because this is a real vector asset at the right density while the
     * catalogue carries only an emoji (`StoreAppOut.icon`). The emoji stays as the
     * fallback for an app this build does not bundle — the Store lists apps that are
     * not on this classpath, and those can only be drawn from what the server sent.
     *
     * A resource id rather than a painter for the same reason [titleRes] is one: it is
     * a resource, and only an id lets the platform pick the right density and theme.
     */
    @get:DrawableRes
    val iconRes: Int

    /**
     * This plugin's one-line description, for the Store row.
     *
     * A resource and not a `String`, and supplied by the plugin rather than by the
     * backend's manifest, because a description is a sentence and a sentence has a
     * language. `app.toml` carried it once, which meant the Store showed every
     * user the same untranslated text: the backend emits codes and data, the
     * client renders prose. The plugin already ships
     * `res/values{,-vi}/strings.xml`, so this costs it nothing.
     *
     * `name` stays in the manifest: a product name is not prose.
     */
    @get:StringRes
    val descriptionRes: Int

    /** Resolves this plugin's machine-readable push payload into local resources and route params. */
    fun notification(data: Map<String, String>): AppNotification? = null

    /**
     * @param platform the process-wide services a plugin may use.
     * @param params what the [com.superin.platform.sdk.generated.ChatCard] the user
     *   tapped carried, or empty when the plugin was opened from the Apps tab or by
     *   a card with nothing to point at. A plugin defines its own keys; the platform
     *   only carries them. Read it in a `LaunchedEffect(params)` rather than on every
     *   recomposition — the same instance arrives again each time this recomposes.
     *
     * A parameter rather than a field on [PlatformContext]: the context is one
     * process-wide object (see `AppGraph`), and per-navigation data on a shared
     * object is exactly the kind of state that leaks between screens.
     */
    @Composable
    fun Content(platform: PlatformContext, params: Map<String, String>)
}
