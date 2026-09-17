package com.superin.app.auth

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.superin.platform.sdk.InMemoryTokenStore
import com.superin.platform.sdk.TokenSnapshot
import com.superin.platform.sdk.TokenStore
import com.superin.platform.sdk.generated.TokenPair
import java.security.KeyStore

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
/**
 * Production store: the pair is held in memory and mirrored into
 * [EncryptedSharedPreferences] so it survives a restart.
 *
 * Reads are served from memory rather than decrypted per call, which is both faster
 * (Ktor asks on every request) and the reason no read can throw. Persistence is
 * best-effort: a device whose keystore has stopped cooperating costs the user
 * durability, never the session they are in the middle of.
 *
 * The encryption itself is Android-framework and not unit-tested; the behaviour
 * contract is covered by [InMemoryTokenStore]'s tests, and the failure behaviour by
 * [EncryptedTokenStoreTest].
 */
class EncryptedTokenStore @VisibleForTesting internal constructor(
    private val prefs: SharedPreferences?,
    private val memory: InMemoryTokenStore,
) : TokenStore by memory {

    @Synchronized
    override fun save(tokens: TokenPair) {
        memory.save(tokens)
        write {
            putString(KEY_ACCESS, tokens.accessToken)
            putString(KEY_REFRESH, tokens.refreshToken)
            putString(KEY_USER_ID, tokens.userId)
        }
    }

    @Synchronized
    override fun clear() {
        memory.clear()
        write { clear() }
    }

    @Synchronized
    override fun compareAndSet(expected: TokenSnapshot, update: TokenPair?): Boolean {
        if (!memory.compareAndSet(expected, update)) return false
        if (update == null) {
            write { clear() }
        } else {
            write {
                putString(KEY_ACCESS, update.accessToken)
                putString(KEY_REFRESH, update.refreshToken)
                putString(KEY_USER_ID, update.userId)
            }
        }
        return true
    }

    @Synchronized
    override fun clearSession(expected: TokenSnapshot): Boolean {
        if (!memory.clearSession(expected)) return false
        write { clear() }
        return true
    }

    private inline fun write(edits: SharedPreferences.Editor.() -> Unit) {
        val prefs = prefs ?: return
        // Encryption happens inside `apply`'s own commit, so a key that has gone bad
        // since construction surfaces here. The session already works from memory;
        // losing durability is not worth taking the process down for.
        try {
            prefs.edit().apply(edits).apply()
        } catch (e: Exception) {
            Log.w(TAG, "could not persist tokens; this session will not survive a restart", e)
        }
    }

    companion object {
        private const val TAG = "TokenStore"
        private const val PREFS = "superin_auth"
        private const val KEY_ACCESS = "access_token"
        private const val KEY_REFRESH = "refresh_token"
        private const val KEY_USER_ID = "user_id"

        /**
         * Opens the store, and never throws.
         *
         * The way in for everything but a test: the graph is built in
         * `Application.onCreate`, so a throw from there is not a caught error, it is
         * a launch loop the user can only escape by clearing app data.
         * Every production token store fails soft for that reason -- Mozilla's
         * `SecureAbove22Preferences` wipes and returns null, Auth0's
         * `SecureCredentialsManager` clears and forces a re-login, Firebase Auth does
         * not encrypt at all. The worst outcome here is one sign-in.
         *
         * `Exception`, not a list of crypto types. The list is long
         * (`GeneralSecurityException`, `IOException`, Tink's `IllegalArgumentException`
         * on a malformed keyset) and being wrong about it on a device nobody tested
         * brings the crash back. A `BaseException` that is not an `Exception` still
         * propagates, which is what leaves a real OOM or a cancellation alone.
         *
         * Which is also why none of this uses `runCatching`, shorter though it is: that
         * catches `Throwable`, so it would fold an OOM into "the keystore is unusable" and
         * carry on, making the sentence above false. `PlatformHttp.decodeApiErrorOrUnknown`
         * declines it for the same reason one step further out, at a suspend boundary where
         * the `Throwable` in question is a `CancellationException`.
         */
        fun create(context: Context): TokenStore {
            val prefs = open(context) ?: run {
                // The usual cause is a keyset that no longer matches its key: the file
                // is restored from cloud backup or device transfer while the key,
                // living in AndroidKeyStore, is not. Excluded from both in
                // res/xml/backup_rules.xml, but a device that has already done it once
                // still has to get out of it -- so wipe both halves and retry, or the
                // user re-signs-in on every cold start forever.
                wipe(context)
                open(context)
            }
            if (prefs == null) {
                Log.w(TAG, "keystore unusable; tokens will live only as long as this process")
            }
            return EncryptedTokenStore(prefs, InMemoryTokenStore(prefs?.let(::read)))
        }

        /**
         * The only function in the app that touches `androidx.security:security-crypto`,
         * which is why all nine of its deprecation warnings point here.
         *
         * 1.1.0 is simultaneously the latest stable release and the one that deprecated
         * every API in it ("in favour of existing platform APIs and direct use of
         * Android Keystore"), so there is no newer version to move to.
         * `androidx.datastore:datastore-tink` is the successor and is still alpha.
         * OWASP MASVS-STORAGE names EncryptedSharedPreferences as an acceptable
         * mechanism, so this is a deprecated implementation of a compliant pattern,
         * not a compliance gap.
         *
         * Staying put, with a trigger instead of a schedule: migrate when the warnings
         * become errors, when datastore-tink reaches stable, or when a field crash gets
         * past the fail-soft above. Confining the API to this one function is what makes
         * that a small change when it comes -- `TokenStore` does not mention it, and
         * reads never reach it.
         */
        private fun open(context: Context): SharedPreferences? = try {
            EncryptedSharedPreferences.create(
                context,
                PREFS,
                MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        } catch (e: Exception) {
            Log.w(TAG, "could not open the encrypted token store", e)
            null
        }

        /** Reading decrypts, so this is the last place a bad key can be found. */
        private fun read(prefs: SharedPreferences): TokenPair? = try {
            val access = prefs.getString(KEY_ACCESS, null)
            val refresh = prefs.getString(KEY_REFRESH, null)
            val userId = prefs.getString(KEY_USER_ID, null)
            if (access == null || refresh == null) null else TokenPair(access, refresh, userId)
        } catch (e: Exception) {
            // Logged rather than dropped: a store that opens but will not decrypt its own
            // values is the one failure here with no symptom other than a sign-in prompt.
            Log.w(TAG, "the token store opened but its contents could not be read", e)
            null
        }

        /**
         * Both halves, because either one alone leaves the pair unopenable: the file
         * holds the keysets that encrypt its own entries, and the master key that
         * unwraps those keysets is the AndroidKeyStore alias.
         */
        private fun wipe(context: Context) {
            try {
                context.deleteSharedPreferences(PREFS)
            } catch (e: Exception) {
                Log.w(TAG, "could not delete the token store file", e)
            }
            try {
                KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(MASTER_KEY_ALIAS)
            } catch (e: Exception) {
                Log.w(TAG, "could not delete the master key", e)
            }
        }

        /** `MasterKey.DEFAULT_MASTER_KEY_ALIAS`, which is not public API. */
        private const val MASTER_KEY_ALIAS = "_androidx_security_master_key_"
    }
}
