package com.superin.platform.sdk

import android.content.Context
import java.util.UUID

class PrefsDeviceIdStore(context: Context) {
    private val prefs = context.getSharedPreferences("superin_device", Context.MODE_PRIVATE)

    fun getOrCreate(): String = synchronized(LOCK) {
        // commit() (synchronous) is deliberate, not to be "optimized" to apply(): this value is
        // written once in the app's lifetime and all of this user's server-side data is keyed on
        // it via X-Device-Id; apply()'s async write could be lost to a crash right after first
        // launch, minting a second id next launch and orphaning everything under the first.
        prefs.getString(KEY, null)
            ?: UUID.randomUUID().toString().also { prefs.edit().putString(KEY, it).commit() }
    }

    private companion object {
        // Companion-scoped lock so single-mint holds across instances in this process, not just
        // when the shell constructs exactly one. NOT cross-process safe (a second OS process, e.g.
        // an android:process=":push" FCM service, gets its own LOCK and could race to mint a second
        // id) — device-id resolution is deliberately confined to one process.
        const val KEY = "device_id"
        val LOCK = Any()
    }
}
