package com.superin.platform.sdk

import com.superin.platform.sdk.generated.TokenPair
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InMemoryTokenStoreTest {
    @Test
    fun `starts signed out when empty`() {
        val store = InMemoryTokenStore()
        assertFalse(store.isSignedIn.value)
        assertNull(store.load())
    }

    @Test
    fun `save then load round-trips and flips isSignedIn`() {
        val store = InMemoryTokenStore()
        store.save(TokenPair(accessToken = "a", refreshToken = "r"))
        assertEquals("a", store.load()?.accessToken)
        assertEquals("r", store.load()?.refreshToken)
        assertTrue(store.isSignedIn.value)
    }

    @Test
    fun `clear empties the store and flips isSignedIn back`() {
        val store = InMemoryTokenStore(TokenPair(accessToken = "a", refreshToken = "r"))
        assertTrue(store.isSignedIn.value)
        store.clear()
        assertNull(store.load())
        assertFalse(store.isSignedIn.value)
    }
}
