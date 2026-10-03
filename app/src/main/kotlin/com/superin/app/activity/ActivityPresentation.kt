package com.superin.app.activity

import com.superin.app.chat.serverTimeMillis
import com.superin.app.routeForCard
import com.superin.platform.sdk.generated.ActivityOut
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Where an Activity row goes (spec §5): the card's own route when routable, else the turn that did it. */
sealed interface ActivityTarget {
    data class Route(val route: String) : ActivityTarget

    data class Conversation(val id: String) : ActivityTarget
}

/** routeForCard's rules unchanged -- bundled, then entitled -- with the conversation as the fallback, never "nothing". */
fun activityTarget(row: ActivityOut, entitledAppIds: Set<String>?, bundledAppIds: Set<String>): ActivityTarget =
    row.card?.let { routeForCard(it, entitledAppIds, bundledAppIds) }?.let(ActivityTarget::Route)
        ?: ActivityTarget.Conversation(row.conversationId)

/** The timeline's sticky-header groups: by calendar day in [zone], in the order given (newest first). */
fun activityDays(rows: List<ActivityOut>, zone: ZoneId): List<Pair<LocalDate, List<ActivityOut>>> =
    rows.groupBy { Instant.ofEpochMilli(serverTimeMillis(it.createdAt)).atZone(zone).toLocalDate() }.toList()
