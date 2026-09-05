package com.superin.app

import com.superin.platform.sdk.AppRegistry
import com.superin.platform.sdk.generated.ChatCard

/**
 * The destination a card opens, or null when its plugin is not installed on
 * this build — in which case the card must not be tappable, because there is
 * no registered destination and navigate() would throw.
 *
 * Delegates to AppRegistry.routeOf rather than formatting a route here: one
 * place names routes, so a change there cannot leave this behind.
 *
 * A pure function, not logic inside ChatCardItem: this project has no
 * Compose UI test infrastructure, so a flag wired wrong inside a composable
 * (as happened in Task 9) cannot be caught by any test. Every branch here is
 * covered by ChatCardRoutingTest instead, and the composable is left with
 * nothing to get wrong beyond picking a Modifier off this result.
 */
fun routeForCard(card: ChatCard, availableAppIds: Set<String>): String? =
    if (card.appId in availableAppIds) AppRegistry.routeOf(card.appId) else null
