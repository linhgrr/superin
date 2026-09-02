package com.superin.platform.sdk

import android.content.Context
import java.util.UUID

interface DeviceIdStore {
    fun getOrCreate(): String
}

class PrefsDeviceIdStore(context: Context) : DeviceIdStore {
    private val prefs = context.getSharedPreferences("superin_device", Context.MODE_PRIVATE)

    override fun getOrCreate(): String {
        prefs.getString("device_id", null)?.let { return it }
        val id = UUID.randomUUID().toString()
        prefs.edit().putString("device_id", id).apply()
        return id
    }
}
