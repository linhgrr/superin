package com.superin.platform.sdk

import com.superin.platform.sdk.generated.TokenPair
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Immutable handle to one signed-in session and its current rotating token pair. */
class TokenSnapshot internal constructor(val tokens: TokenPair, internal val sessionId: Long)

/**
 * Holds the access/refresh token pair and exposes [isSignedIn] so the app root
 * can gate between the sign-in screen and the shell. Reads/writes are
 * synchronous (SharedPreferences is), so they are plain functions callable from
 * Ktor's suspend auth callbacks.
 */
interface TokenStore {
    val isSignedIn: StateFlow<Boolean>
    fun load(): TokenPair?
    fun save(tokens: TokenPair)
    fun clear()

    fun snapshot(): TokenSnapshot?

    /** Replaces tokens only when both the session and rotating pair are unchanged. */
    fun compareAndSet(expected: TokenSnapshot, update: TokenPair?): Boolean

    /** Clears this logical session even if its token pair rotated in the meantime. */
    fun clearSession(expected: TokenSnapshot): Boolean
}

/** No-Android-deps store: the unit-testable core and the test double for the
 *  HTTP/auth/view-model tests. */
class InMemoryTokenStore(initial: TokenPair? = null) : TokenStore {
    private var tokens: TokenPair? = initial
    private var sessionId: Long = if (initial == null) 0 else 1
    private val _isSignedIn = MutableStateFlow(initial != null)
    override val isSignedIn: StateFlow<Boolean> = _isSignedIn.asStateFlow()

    @Synchronized
    override fun load(): TokenPair? = tokens

    override fun save(tokens: TokenPair) {
        replace(tokens, startsNewSession = true)
    }

    override fun clear() {
        replace(null, startsNewSession = true)
    }

    @Synchronized
    override fun snapshot(): TokenSnapshot? = tokens?.let { TokenSnapshot(it, sessionId) }

    @Synchronized
    override fun compareAndSet(expected: TokenSnapshot, update: TokenPair?): Boolean {
        if (sessionId != expected.sessionId || tokens != expected.tokens) return false
        replace(update, startsNewSession = update == null)
        return true
    }

    @Synchronized
    override fun clearSession(expected: TokenSnapshot): Boolean {
        if (sessionId != expected.sessionId || tokens == null) return false
        replace(null, startsNewSession = true)
        return true
    }

    @Synchronized
    private fun replace(tokens: TokenPair?, startsNewSession: Boolean) {
        if (startsNewSession) sessionId++
        this.tokens = tokens
        _isSignedIn.value = tokens != null
    }
}
