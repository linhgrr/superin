package com.superin.app

import android.app.Application
import com.superin.platform.sdk.AuthService
import com.superin.platform.sdk.EncryptedTokenStore
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.PrefsDeviceIdStore
import com.superin.platform.sdk.TokenStore

class SuperinApp : Application() {
    lateinit var platformContext: PlatformContext
        private set
    lateinit var storeApi: StoreApi
        private set
    lateinit var chatApi: ChatApi
        private set
    lateinit var tokenStore: TokenStore
        private set
    lateinit var authService: AuthService
        private set

    // Kept only to hand the backend the device id ONCE on first sign-in, so it
    // can claim any data created under the old anonymous identity (Ca F). No
    // longer an identity source.
    var deviceId: String? = null
        private set

    override fun onCreate() {
        super.onCreate()
        deviceId = PrefsDeviceIdStore(this).getOrCreate()
        tokenStore = EncryptedTokenStore(this)
        val http = PlatformHttp(BuildConfig.SERVER_BASE_URL, tokenStore)
        authService = AuthService(http, tokenStore)
        platformContext = PlatformContext(http)
        storeApi = StoreApi(http)
        chatApi = ChatApiImpl(http)
    }
}
