package com.superin.platform.sdk

import androidx.navigation.NavGraphBuilder

class PlatformContext(val http: PlatformHttp)

interface AppEntry {
    val appId: String
    val rootRoute: String
    fun register(builder: NavGraphBuilder, platform: PlatformContext)
}
