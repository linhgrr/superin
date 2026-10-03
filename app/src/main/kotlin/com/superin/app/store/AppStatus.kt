package com.superin.app.store

import com.superin.platform.sdk.generated.StoreAppOut

/** What a My apps card tells the user about an installed app. */
internal enum class AppStatus { Active, NotificationsOff, PremiumEnded }

/**
 * The one honest status line per installed app (spec §4.2). Lapsed entitlement outranks a
 * muted app: it is the one the user can fix, and it explains why nothing else works.
 *
 * @param notificationsEnabled this app's server pref, null when unknown or absent.
 * @param osNotificationsAllowed the OS-level switch for Superin.
 */
internal fun appStatus(app: StoreAppOut, notificationsEnabled: Boolean?, osNotificationsAllowed: Boolean): AppStatus =
    when {
        app.installed && app.entitled != true -> AppStatus.PremiumEnded
        app.notifications == true && (notificationsEnabled == false || !osNotificationsAllowed) ->
            AppStatus.NotificationsOff
        else -> AppStatus.Active
    }
