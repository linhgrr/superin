package com.superin.app.billing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [nextReconnectDelayMs] is the other pure piece of [PlayBillingClient] -- the exponential
 * backoff the disconnect callback schedules itself with, instead of retrying
 * `startConnection` immediately on every disconnect (a busy-loop / battery-drain risk if Play
 * Store flaps or is down for a stretch).
 */
class PlayBillingClientReconnectDelayTest {

    @Test
    fun `attempt 0 is the base delay`() {
        assertEquals(1_000L, nextReconnectDelayMs(0))
    }

    @Test
    fun `each consecutive attempt doubles the delay`() {
        assertEquals(2_000L, nextReconnectDelayMs(1))
        assertEquals(4_000L, nextReconnectDelayMs(2))
        assertEquals(8_000L, nextReconnectDelayMs(3))
    }

    @Test
    fun `the delay clamps at the 15-minute cap and never exceeds it`() {
        val cap = 15 * 60 * 1_000L
        assertEquals(cap, nextReconnectDelayMs(10))
        assertTrue(nextReconnectDelayMs(1_000) <= cap)
    }
}
