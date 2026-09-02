package com.superin.platform.sdk

import android.content.Context
import java.util.UUID

interface DeviceIdStore {
    fun getOrCreate(): String
}

class PrefsDeviceIdStore(context: Context) : DeviceIdStore {
    private val prefs = context.getSharedPreferences("superin_device", Context.MODE_PRIVATE)

    @Volatile
    private var cached: String? = null

    override fun getOrCreate(): String {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            prefs.getString("device_id", null)?.let {
                cached = it
                return it
            }
            val id = UUID.randomUUID().toString()
            prefs.edit().putString("device_id", id).apply()
            cached = id
            return id
        }
    }
}
