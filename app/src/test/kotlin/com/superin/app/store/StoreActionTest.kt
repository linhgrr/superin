package com.superin.app.store

import com.superin.platform.sdk.generated.StoreAppOut
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StoreActionTest {
    private fun app(installed: Boolean, entitled: Boolean, premium: Boolean = false) = StoreAppOut(
        id = "todo",
        name = "Todo",
        icon = "✅",
        premium = premium,
        installed = installed,
        entitled = entitled,
    )

    @Test fun `an app this build does not bundle offers nothing`() =
        assertNull(storeAction(app(false, false), bundled = false))

    @Test fun `an uninstalled app offers install`() = assertEquals(
        StoreAction.Install,
        storeAction(app(false, false), true),
    )

    @Test fun `an installed entitled app offers open`() = assertEquals(
        StoreAction.Open,
        storeAction(app(true, true), true),
    )

    @Test fun `an installed app whose premium lapsed offers upgrade`() =
        assertEquals(StoreAction.Upgrade, storeAction(app(true, false, premium = true), true))
}
