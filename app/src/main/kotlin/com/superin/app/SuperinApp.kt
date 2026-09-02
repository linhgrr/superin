package com.superin.app

import android.app.Application
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.PrefsDeviceIdStore

class SuperinApp : Application() {
    lateinit var platformContext: PlatformContext
        private set
    lateinit var storeApi: StoreApi
        private set

    override fun onCreate() {
        super.onCreate()
        val deviceId = PrefsDeviceIdStore(this).getOrCreate()
        val http = PlatformHttp(BuildConfig.SERVER_BASE_URL, deviceId)
        platformContext = PlatformContext(http)
        storeApi = StoreApiImpl(http)
    }
}
