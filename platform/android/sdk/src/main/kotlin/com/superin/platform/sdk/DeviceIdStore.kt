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
        // even if more than one PrefsDeviceIdStore is ever constructed (e.g. a second process
        // spun up for FCM), not just when the shell happens to construct exactly one.
        @Volatile
        private var cached: String? = null

        private val LOCK = Any()
    }
}
