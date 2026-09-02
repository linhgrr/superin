package com.superin.platform.sdk

import android.content.Context
import java.util.UUID

interface DeviceIdStore {
    fun getOrCreate(): String
}

class PrefsDeviceIdStore(context: Context) : DeviceIdStore {
    private val prefs = context.getSharedPreferences("superin_device", Context.MODE_PRIVATE)

    override fun getOrCreate(): String {
        cached?.let { return it }
        synchronized(LOCK) {
            cached?.let { return it }
            prefs.getString("device_id", null)?.let {
                cached = it
                return it
            }
            val id = UUID.randomUUID().toString()
            // commit() (synchronous) is deliberate here, not a mistake to "optimize" to apply():
            // this value is written exactly once in the app's entire lifetime, and every piece of
            // this user's server-side data is keyed on it via X-Device-Id. apply()'s async write
            // could be lost to a crash/kill right after first launch, minting a second id next
            // launch and orphaning everything already stored under the first.
            prefs.edit().putString("device_id", id).commit()
            cached = id
            return id
        }
    }

    private companion object {
        // Cache and lock live here, not on the instance, so the single-writer guarantee holds
        // even if more than one PrefsDeviceIdStore is ever constructed within this process, not
        // just when the shell happens to construct exactly one. This does NOT provide
        // cross-process safety: a companion object's state and a JVM `synchronized` lock are
        // both per-process, so a genuine second OS process (e.g. an `android:process=":push"`
        // service for FCM) gets its own copy of `cached` and `LOCK` and can race the main
        // process to mint a second device id. Real cross-process safety, if ever needed, would
        // require a different mechanism — a file lock, ContentProvider-mediated access, or
        // simply keeping device-id resolution confined to a single process.
        @Volatile
        private var cached: String? = null

        private val LOCK = Any()
    }
}
