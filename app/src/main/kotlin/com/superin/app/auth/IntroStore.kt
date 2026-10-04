package com.superin.app.auth

import android.content.Context

/**
 * Whether this device has seen the intro (spec §6). Device-level on purpose: it survives sign-out, so a
 * returning user lands on the sign-in page, and it is not identity -- plain SharedPreferences, like
 * UserIdentityStore, in its own file because that one is cleared when a session ends.
 */
class IntroStore(context: Context) {
    private val prefs = context.getSharedPreferences("superin_intro", Context.MODE_PRIVATE)

    fun seen(): Boolean = prefs.getBoolean(KEY_SEEN, false)

    fun markSeen() {
        prefs.edit().putBoolean(KEY_SEEN, true).apply()
    }

    private companion object {
        const val KEY_SEEN = "intro_seen"
    }
}
