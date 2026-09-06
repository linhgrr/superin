package com.superin.app

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.superin.platform.sdk.TokenStore
import com.superin.platform.sdk.generated.TokenPair
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// Lives in :app, not :platform-sdk, on purpose. Plugin UI modules get
// `implementation(project(":platform-sdk"))` from superin.plugin-ui.gradle.kts, so
// anything public there is on a plugin's compile classpath -- and this class reads
// the signed-in user's real JWT out of EncryptedSharedPreferences from nothing but a
// Context. While it sat in the SDK, a plugin could construct it and read the token
// without PlatformContext handing it anything (verified: the probe compiled).
//
// Plugins are first-party and share a process, so this is hygiene rather than a
// sandbox -- reflection and PlatformHttp's own user-scoped client both remain. But
// it is hygiene the compiler enforces instead of a reviewer, which is the same
// Gradle-visibility tool AGENTS.md already uses to keep plugins apart.
//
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
