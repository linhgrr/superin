package com.superin.app.auth

import android.content.Context

/** The signed-in user's display name and email. Both nullable — an account may withhold either. */
data class UserIdentity(val displayName: String?, val email: String?) {
    /** Nothing worth showing: neither field is present. */
    val isEmpty: Boolean get() = displayName.isNullOrBlank() && email.isNullOrBlank()
}

/**
 * Persists the signed-in user's name and email so the Profile screen can show a real
 * identity line instead of a generic "signed in".
 *
 * Plain `SharedPreferences`, not the [EncryptedTokenStore]: this is the user's own name and
 * email on their own device, not a bearer credential, so it does not warrant the keystore
 * machinery. It lives in `:app` (like [PrefsDeviceIdStore]) rather than `:platform-sdk` for
 * the same reason the token store does — a plugin must not be able to read the user's
 * identity from nothing but a `Context`.
 *
 * Written once per sign-in and cleared when the session ends. `apply()` (async) is fine:
 * unlike the device id, a lost write costs only a stale identity line until the next
 * sign-in, never orphaned server data.
 */
class UserIdentityStore(context: Context) {
    private val prefs = context.getSharedPreferences("superin_profile", Context.MODE_PRIVATE)

    fun save(identity: UserIdentity) {
        prefs.edit()
            .putString(KEY_NAME, identity.displayName)
            .putString(KEY_EMAIL, identity.email)
            .apply()
    }

    fun load(): UserIdentity = UserIdentity(
        displayName = prefs.getString(KEY_NAME, null),
        email = prefs.getString(KEY_EMAIL, null),
    )

    fun clear() {
        prefs.edit().clear().apply()
    }

    private companion object {
        const val KEY_NAME = "display_name"
        const val KEY_EMAIL = "email"
    }
}
