package com.superin.platform.sdk.ui

import com.superin.platform.sdk.R
import com.superin.platform.sdk.UserMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenStateTest {
    private val network = UserMessage(R.string.superin_error_network)
    private val gone = UserMessage(R.string.superin_error_not_found)

    @Test
    fun `a failure over standing content keeps the content`() {
        // The rule the type exists for: one failed action must not blank a list the
        // user is still reading.
        val state: ScreenState<List<String>> = ScreenState.Data(listOf("a", "b"))

        assertEquals(ScreenState.Data(listOf("a", "b"), error = network), state.failing(network))
    }

    @Test
    fun `a failure with nothing to keep replaces the screen`() {
        assertEquals(ScreenState.Error(network), ScreenState.Loading.failing(network))
    }

    @Test
    fun `a second failure over content replaces the first message, not the content`() {
        val state: ScreenState<List<String>> = ScreenState.Data(listOf("a"), error = network)

        assertEquals(ScreenState.Data(listOf("a"), error = gone), state.failing(gone))
    }

    @Test
    fun `a reload over standing content marks it refreshing and drops the old failure`() {
        // Both halves in one emission: a stale "Error: ..." sitting under a live indicator
        // reads as though the retry had already failed again.
        val standing = ScreenState.Data("xin chào", error = network)

        val refreshing = standing.refreshing() as ScreenState.Data

        assertTrue(refreshing.refreshing)
        assertNull(refreshing.error)
        assertEquals("xin chào", refreshing.value)
    }

    @Test
    fun `a reload with nothing on screen yet is not marked refreshing`() {
        // Loading already draws a full-screen spinner; a second indicator over it is noise.
        assertEquals(ScreenState.Loading, ScreenState.Loading.refreshing())
        assertEquals(ScreenState.Error(network), ScreenState.Error(network).refreshing())
    }

    @Test
    fun `isRefreshing answers for the two branches that cannot carry the flag too`() {
        // Every call site reads this off a ScreenState it has not narrowed, so Loading and
        // Error have to answer as well -- and "no" is the answer that matches what they
        // draw: Loading has its own full-screen spinner, Error has no content to spin over.
        // Those two are also where `refreshing()` is a documented no-op, so a "yes" here
        // would describe a state the type cannot reach.
        assertTrue(ScreenState.Data("xin chào").refreshing().isRefreshing)
        assertFalse(ScreenState.Data("xin chào").isRefreshing)
        assertFalse(ScreenState.Loading.isRefreshing)
        assertFalse(ScreenState.Error(network).isRefreshing)
    }

    @Test
    fun `a failure ends the refresh it was refreshing for`() {
        // Without this the indicator spins for the rest of the session and the screen
        // lies about being busy -- worse than the missing affordance this work adds.
        val inFlight = ScreenState.Data("xin chào").refreshing()

        val failed = inFlight.failing(network) as ScreenState.Data

        assertFalse(failed.refreshing)
        assertEquals(network, failed.error)
        assertEquals("xin chào", failed.value)
    }

    @Test
    fun `a failed reload keeps the content and says it was a reload`() {
        val failed = ScreenState.Data("a", refreshing = true).failing(network, reload = true) as ScreenState.Data

        assertEquals("a", failed.value)
        assertEquals(network, failed.error)
        assertFalse(failed.refreshing)
        assertTrue(failed.reloadFailed)
        assertFalse((ScreenState.Data("a").failing(network) as ScreenState.Data).reloadFailed)
        assertEquals(ScreenState.Error(network), ScreenState.Loading.failing(network, reload = true))
    }

    @Test
    fun `a new reload clears the reload failure`() {
        val failed = ScreenState.Data("a").failing(network, reload = true)

        assertFalse((failed.refreshing() as ScreenState.Data).reloadFailed)
    }

    @Test
    fun `showing the error clears it and nothing else`() {
        val failed = ScreenState.Data("a", refreshing = true, error = network, reloadFailed = true)

        assertEquals(ScreenState.Data("a", refreshing = true), failed.errorShown())
        assertEquals(ScreenState.Loading, ScreenState.Loading.errorShown())
        val error = ScreenState.Error(network)
        assertTrue(error === error.errorShown())
    }
}
