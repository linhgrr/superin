package com.superin.app

import com.superin.platform.sdk.AppRegistry
import com.superin.platform.sdk.generated.ChatCard

/**
 * The destination a card opens, or null when the card must not be tappable.
 *
 * [entitledAppIds] is the user's actual per-app entitlement (the `UserApp` set --
 * this product's own definition of "installed"), or null when that is not known yet
 * (the Store list is still loading, or the request failed). [bundledAppIds] is what
 * merely ships in this build (every `AppEntry` on the classpath, per
 * AppRegistry.load()) -- every plugin's code is always bundled regardless of
 * entitlement, so bundling alone must never be treated as "installed".
 *
 * Routes on the entitled set when it is known, so an uninstalled app's card goes
 * dead the moment the Store list reflects that (R-T10a) -- cards are in-memory,
 * client-only state (never persisted server-side), so a stale card surviving a
 * same-session Store-tab uninstall is a routine path, not a rare race. Falls back to
 * the bundled set only when entitlement is genuinely unknown, so a slow or failed
 * Store request does not silently kill every card before it has had a chance to load.
 *
 * Delegates to AppRegistry.routeOf rather than formatting a route here: one place
 * names routes, so a change there cannot leave this behind.
 *
 * A pure function, not logic inside ChatCardItem: this project has no Compose UI
 * test infrastructure, so a flag wired wrong inside a composable (as happened in
 * Task 9, and again in Task 10's first pass -- the wrong Set<String> threaded
 * through composition) cannot be caught by any test. Every branch here is covered
 * by ChatCardRoutingTest instead, and the composable is left with nothing to get
 * wrong beyond picking a Modifier off this result.
 */
fun routeForCard(card: ChatCard, entitledAppIds: Set<String>?, bundledAppIds: Set<String>): String? {
    val availableAppIds = entitledAppIds ?: bundledAppIds
    return if (card.appId in availableAppIds) AppRegistry.routeOf(card.appId) else null
}
