package com.superin.platform.sdk

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.ui.AppIcon
import com.superin.platform.sdk.ui.DefaultChatCard
import java.util.Locale

class PlatformContext(val http: PlatformHttp)

/** One argument of a push's title or body: text as it is, or one of the plugin's own strings (a default
 *  category's label, say), which only the client can put in the user's language. */
sealed interface NotificationArg {
    data class Text(val value: String) : NotificationArg
    data class Res(@StringRes val id: Int) : NotificationArg
}

data class AppNotification(
    @StringRes val titleRes: Int,
    @StringRes val bodyRes: Int,
    val bodyArgs: List<NotificationArg> = emptyList(),
    val params: Map<String, String> = emptyMap(),
    val titleArgs: List<NotificationArg> = emptyList(),
)

/**
 * An app's hue (spec §1): its tile, its chat-card glyph and its suggestion chips, drawn as a
 * white glyph on the hue in both themes. Eight named hues, each checked at 3:1 for the glyph
 * by `ColorSchemeContrastTest`; no two bundled plugins share one (AppEntryConformanceTest).
 */
enum class AppAccent { Iris, Teal, Green, Violet, Sky, Orange, Pink, Indigo }

/**
 * A sentence a user might say to Superin that this app answers, shown as a tappable
 * example. [sendNow] for a prompt that is complete as written ("What should I focus on
 * today?"); false for one the user will want to finish ("Remind me to … at 9am"), which
 * fills the composer instead of sending.
 */
data class AppPrompt(@StringRes val textRes: Int, val sendNow: Boolean = false)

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
     * The plugin's own name: the large title its screen renders as its first list item
     * (spec §4, `LargeTitle(stringResource(titleRes))`), and its name everywhere the shell shows
     * it -- My apps, the Store row, chat cards -- in the app's language
     * ([com.superin.platform.sdk.ui.appNameOf]). The catalogue's name is used only for an app
     * this build does not bundle.
     *
     * A resource id rather than a String because it is user-visible copy and this
     * project keeps all of that in `values/` and `values-vi/`.
     */
    @get:StringRes
    val titleRes: Int

    /**
     * The plugin's own icon, shipped in its own module's `res/drawable`.
     *
     * Resolved like [titleRes]: for a bundled app this real vector asset, at the right density,
     * wins over the catalogue, which carries only an emoji (`StoreAppOut.icon`). The emoji stays
     * as the fallback for an app this build does not bundle — the Store lists apps that are not
     * on this classpath, and those can only be drawn from what the server sent.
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

    /** See [AppAccent]. */
    val accent: AppAccent get() = AppAccent.Iris

    /**
     * What this app lets Superin do, one short line each ("Add tasks with due dates"),
     * for the Store's detail sheet. Defaults to empty so a test fake need not care;
     * every *bundled* app must declare at least two (AppEntryConformanceTest).
     */
    val abilities: List<Int> get() = emptyList()

    /** Example requests, first two shown in the apps sheet and as chat suggestions. At least two. */
    val prompts: List<AppPrompt> get() = emptyList()

    /** What this app stores or sends, one line each, for the Store's detail sheet. At least one. */
    val dataUse: List<Int> get() = emptyList()

    /**
     * The past-tense label a user reads for one of this app's backend tools ("Added a
     * task" for `todo.add`), in the chat's step list and in Activity. `null` for a tool
     * this app does not know; every tool in the plugin's `tools.py` must have one.
     */
    @StringRes
    fun toolLabel(tool: String): Int? = null

    /**
     * Resolves this plugin's machine-readable push payload into local resources and route params.
     *
     * @param locale the language the shell shows the push in, for formatting amounts.
     */
    fun notification(data: Map<String, String>, locale: Locale): AppNotification? = null

    /**
     * This app's card for one of its results in chat (spec §3), built on
     * [com.superin.platform.sdk.ui.ActionCard]. The default is the generic card; an app overrides
     * it to show its own state and actions. May create a small ViewModel with
     * `viewModel(key = …)` for in-place actions.
     *
     * @param card what the app's tool emitted: the plugin's own `params` keys, never prose.
     * @param onOpen opens the thing in this app, or null when the user cannot open it (not
     *   installed). An app with nothing to open shows no Open. Null means the card cannot
     *   navigate, not that it cannot act: in-place actions stay enabled, and the server's
     *   entitlement gate is what refuses a user who lost access.
     */
    @Composable
    fun ChatCard(card: ChatCard, platform: PlatformContext, onOpen: (() -> Unit)?) {
        DefaultChatCard(AppIcon.Drawable(iconRes), accent, stringResource(titleRes), card, onOpen)
    }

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
