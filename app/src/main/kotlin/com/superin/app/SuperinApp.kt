package com.superin.app

import android.app.Application
import com.superin.app.auth.EncryptedTokenStore
import com.superin.app.auth.PrefsDeviceIdStore
import com.superin.app.push.NotificationPresenter
import com.superin.platform.sdk.PlatformHttp

class SuperinApp : Application() {
    /** Built in [onCreate] and read from [MainActivity]; see [AppGraph] for why it is one object. */
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        // The only place the graph's Android-shaped dependencies are built -- see
        // AppGraph for why they are its parameters rather than its work.
        val tokenStore = EncryptedTokenStore.create(this)
        graph = AppGraph(
            tokenStore = tokenStore,
            http = PlatformHttp(BuildConfig.SERVER_BASE_URL, tokenStore),
            deviceId = PrefsDeviceIdStore(this).getOrCreate(),
            context = this,
        )
        NotificationPresenter(this).ensureChannel()
        if (tokenStore.isSignedIn.value) graph.pushRegistrar.registerCurrentToken()
    }
}
