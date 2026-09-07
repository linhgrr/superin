package com.superin.platform.sdk.ui

import com.superin.platform.sdk.R
import com.superin.platform.sdk.UserMessage
import org.junit.Assert.assertEquals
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
}
