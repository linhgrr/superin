package com.superin.app

import android.app.Application
import com.superin.platform.sdk.EncryptedTokenStore
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.PlatformHttp

class SuperinApp : Application() {
    lateinit var platformContext: PlatformContext
        private set
    lateinit var storeApi: StoreApi
        private set

    override fun onCreate() {
        super.onCreate()
        val http = PlatformHttp(BuildConfig.SERVER_BASE_URL, EncryptedTokenStore(this))
        platformContext = PlatformContext(http)
        storeApi = StoreApi(http)
    }
}
