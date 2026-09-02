package com.superin.platform.sdk

import java.util.ServiceLoader

object AppRegistry {
    fun load(): List<AppEntry> =
        ServiceLoader.load(AppEntry::class.java, AppEntry::class.java.classLoader)
            .sortedBy { it.appId }
}
