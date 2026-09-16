package com.superin.app

import com.superin.app.store.StoreContent
import com.superin.platform.sdk.AppRegistry
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.ui.ScreenState

/**
 * The destination a card opens, or null when the card must not be tappable.
 *
 * [entitledAppIds] is the user's currently usable subset of the installed `UserApp`
 * rows (so a lapsed premium install is excluded), or null when that is not known yet
 * (the Store list is still loading, or the request failed). [bundledAppIds] is what
 * merely ships in this build (every `AppEntry` on the classpath, per
 * AppRegistry.load()) -- every plugin's code is always bundled regardless of
 * entitlement, so bundling alone must never be treated as "installed".
 *
 * Two separate guard clauses, deliberately not folded into one combined
 * membership test:
 *
 * 1. Bundled is a **structural** precondition, checked unconditionally. `MainActivity`
 *    registers a nav destination only for `bundledAppIds`; an app this specific build
 *    never bundled has none, so routing to it would make `navigate()` throw regardless
 *    of entitlement, and regardless of whether entitlement is even known. The server's
 *    app registry and this build's bundled set are discovered completely independently
 *    (`server/loader.py` vs. `settings.gradle.kts` at sync time), so this is not a
 *    hypothetical: an entitled-but-not-yet-bundled app is ordinary deployment skew.
 * 2. Entitlement is the **product rule**, applied only once bundling already holds, and
 *    only when known. Bundled but not entitled -> not tappable. Bundled and
 *    entitlement unknown -> tappable, falling back to "bundled" as the best available
 *    answer, so a slow or failed Store request does not silently kill every card.
 *
 * Delegates to AppRegistry.routeOf rather than formatting a route here: one place
 * names routes, so a change there cannot leave this behind.
 *
 * A pure function, not logic inside ChatCardItem. Both of this rule's branches
 * have been wired wrong inside a composable before -- once the wrong Set<String>
 * threaded through composition, once a combined boolean that dropped the bundled
 * precondition -- and neither was visible to a test. Every branch is covered by
 * ChatCardRoutingTest instead, and the composable is left with nothing to get wrong
 * beyond picking a Modifier off this result.
 */
fun routeForCard(card: ChatCard, entitledAppIds: Set<String>?, bundledAppIds: Set<String>): String? {
    // Bundled first and unconditionally, per (1) above. Asked through routeForApp
    // rather than `card.appId in bundledAppIds` so the precondition stays named in
    // exactly one place; the route it returns is rebuilt below with the params.
    if (routeForApp(card.appId, bundledAppIds) == null) return null
    if (entitledAppIds != null && card.appId !in entitledAppIds) return null
    // The card's own route, carrying what it is about -- routeForApp answers the
    // bundled question and deliberately never sees `params`, because the Apps tab
    // opens a plugin's front page and has nothing to point at.
    // orEmpty: the generated DTO makes an optional field nullable, and a card with
    // nothing to point at must route exactly as it did before params existed.
    return AppRegistry.routeOf(card.appId, card.params.orEmpty())
}

/**
 * The title the shell puts on a plugin route's top bar, or null when there is
 * none to show yet.
 *
 * Null rather than the app id: an id is a developer-facing string, and showing
 * one is worse than showing nothing. Same reason `entitledApps` returns null
 * rather than an empty list — "not known yet" is not "nothing".
 *
 * Null is not the end of the story for the caller. The catalogue is preferred
 * because a plugin's title should match the Store listing the user installed
 * from, but it is not the only source: the shell falls back to the plugin's own
 * `AppEntry.titleRes`, so a Store request that never lands cannot leave a plugin
 * on a blank title bar.
 */
fun appTitleForRoute(route: String?, state: ScreenState<StoreContent>): String? {
    if (route == null) return null
    return (state as? ScreenState.Data)
        ?.value
        ?.apps
        ?.firstOrNull { AppRegistry.routeOf(it.id) == route }
        ?.name
}

/**
 * The destination for an app the user has installed, or null when this build does not
 * ship it.
 *
 * Extracted from [routeForCard] so the bundled precondition is named in exactly one
 * place — and added because it was missing from the two screens that needed it most.
 * [routeForCard]'s own documentation spelled out that `MainActivity` registers a
 * destination only for `bundledAppIds` and that navigating elsewhere throws, yet
 * `AppsScreen` called `navigate(AppRegistry.routeOf(id))` for any app the *server*
 * reported installed. Ship a plugin to the backend before users update and that row
 * crashes the app on tap. Deployment skew is the normal case, not an edge one: the
 * server's registry and this build's bundled set are discovered independently
 * (`server/loader.py` vs `settings.gradle.kts`).
 *
 * No entitlement parameter, deliberately: this answers the *structural* question only --
 * is there a destination registered for this app in this build -- and entitlement is the
 * product rule layered on top of it by each caller. [routeForCard] states that layering
 * explicitly, and `AppsScreen` does the same, because its list is the whole installed set
 * now (a lapsed premium install has to stay uninstallable) rather than the usable subset
 * it used to be. Folding entitlement in here would give both callers a combined answer
 * that cannot say *why* a row is not openable, which is exactly what they render.
 */
fun routeForApp(appId: String, bundledAppIds: Set<String>): String? =
    if (appId in bundledAppIds) AppRegistry.routeOf(appId) else null
