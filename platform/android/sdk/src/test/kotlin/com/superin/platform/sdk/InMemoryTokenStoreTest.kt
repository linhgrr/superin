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
    fun `save then load round-trips userId`() {
        val store = InMemoryTokenStore()
        store.save(TokenPair(accessToken = "a", refreshToken = "r", userId = "u-1"))
        assertEquals("u-1", store.load()?.userId)
    }

    @Test
    fun `clear empties the store and flips isSignedIn back`() {
        val store = InMemoryTokenStore(TokenPair(accessToken = "a", refreshToken = "r"))
        assertTrue(store.isSignedIn.value)
        store.clear()
        assertNull(store.load())
        assertFalse(store.isSignedIn.value)
    }

    @Test
    fun `compareAndSet cannot overwrite a newer session`() {
        val old = TokenPair(accessToken = "old", refreshToken = "old-r")
        val newer = TokenPair(accessToken = "new", refreshToken = "new-r")
        val store = InMemoryTokenStore(old)
        val oldSession = checkNotNull(store.snapshot())
        store.save(newer)

        assertFalse(store.compareAndSet(oldSession, TokenPair("refreshed-old", "refreshed-old-r")))
        assertEquals(newer, store.load())
    }

    @Test
    fun `clearSession clears a token pair rotated within the same session`() {
        val store = InMemoryTokenStore(TokenPair("old", "old-r"))
        val session = checkNotNull(store.snapshot())
        assertTrue(store.compareAndSet(session, TokenPair("rotated", "rotated-r")))

        assertTrue(store.clearSession(session))
        assertNull(store.load())
    }
}
