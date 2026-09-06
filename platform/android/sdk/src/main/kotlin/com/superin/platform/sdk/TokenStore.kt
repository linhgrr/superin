package com.superin.platform.sdk

import com.superin.platform.sdk.generated.TokenPair
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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
}

/** No-Android-deps store: the unit-testable core and the test double for the
 *  HTTP/auth/view-model tests. */
class InMemoryTokenStore(initial: TokenPair? = null) : TokenStore {
    private var tokens: TokenPair? = initial
    private val _isSignedIn = MutableStateFlow(initial != null)
    override val isSignedIn: StateFlow<Boolean> = _isSignedIn.asStateFlow()

    override fun load(): TokenPair? = tokens
    override fun save(tokens: TokenPair) {
        this.tokens = tokens
        _isSignedIn.value = true
    }
    override fun clear() {
        tokens = null
        _isSignedIn.value = false
    }
}
