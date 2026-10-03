package com.superin.app.store

import com.superin.platform.sdk.generated.StoreAppOut
import org.junit.Assert.assertEquals
import org.junit.Test

class AppStatusTest {
    private fun app(notifies: Boolean = true, entitled: Boolean? = true) = StoreAppOut(
        id = "todo",
        name = "Todo",
        icon = "",
        premium = false,
        installed = true,
        entitled = entitled,
        notifications = notifies,
    )

    @Test
    fun `an entitled app whose notifications are on is active`() =
        assertEquals(AppStatus.Active, appStatus(app(), notificationsEnabled = true, osNotificationsAllowed = true))

    @Test
    fun `a pref turned off mutes a notifying app`() =
        assertEquals(AppStatus.NotificationsOff, appStatus(app(), false, osNotificationsAllowed = true))

    @Test
    fun `the OS switch off mutes a notifying app`() =
        assertEquals(AppStatus.NotificationsOff, appStatus(app(), true, osNotificationsAllowed = false))

    @Test
    fun `an unknown pref with the OS on is active`() =
        assertEquals(AppStatus.Active, appStatus(app(), null, osNotificationsAllowed = true))

    @Test
    fun `an app that never notifies is active whatever the OS says`() =
        assertEquals(AppStatus.Active, appStatus(app(notifies = false), false, osNotificationsAllowed = false))

    @Test
    fun `a lapsed entitlement wins over muted notifications`() =
        assertEquals(AppStatus.PremiumEnded, appStatus(app(entitled = false), false, osNotificationsAllowed = false))
}
