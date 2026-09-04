package com.superin.platform.sdk

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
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

/** Production store: the pair lives in [EncryptedSharedPreferences]. The
 *  encryption is Android-framework and not unit-tested; the behaviour contract
 *  is covered by [InMemoryTokenStore]'s tests. */
class EncryptedTokenStore(context: Context) : TokenStore {
    private val prefs = EncryptedSharedPreferences.create(
        context,
        "superin_auth",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )
    private val _isSignedIn = MutableStateFlow(load() != null)
    override val isSignedIn: StateFlow<Boolean> = _isSignedIn.asStateFlow()

    override fun load(): TokenPair? {
        val access = prefs.getString(KEY_ACCESS, null) ?: return null
        val refresh = prefs.getString(KEY_REFRESH, null) ?: return null
        return TokenPair(accessToken = access, refreshToken = refresh)
    }
    override fun save(tokens: TokenPair) {
        prefs.edit()
            .putString(KEY_ACCESS, tokens.accessToken)
            .putString(KEY_REFRESH, tokens.refreshToken)
            .apply()
        _isSignedIn.value = true
    }
    override fun clear() {
        prefs.edit().clear().apply()
        _isSignedIn.value = false
    }

    private companion object {
        const val KEY_ACCESS = "access_token"
        const val KEY_REFRESH = "refresh_token"
    }
}
