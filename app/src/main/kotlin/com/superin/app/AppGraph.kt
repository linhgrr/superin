package com.superin.app

import android.app.Application
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.TokenStore

/**
 * Every dependency the shell owns, built once, in one place.
 *
 * `val`s rather than the `lateinit var`s this replaced: Kotlin initialises
 * properties in declaration order, so `http` cannot be built before
 * `tokenStore` exists and the compiler proves it. The old shape had five
 * `lateinit var`s whose ordering was only enforced by the sequence of
 * statements inside `onCreate`, which is exactly the arrangement where a
 * later edit reads one before it is assigned and fails at runtime.
 *
 * It also gives tests and previews a constructor: one object to build with
 * fakes instead of an `Application` subclass to stand up.
 *
 * Deliberately NOT a DI framework. At this size the graph is seven lines deep
 * and flat, and a container would trade the compiler's proof of it for
 * runtime resolution. The shape here is the one a container would want later:
 * when a second lifetime appears — something scoped to the signed-in user
 * that must die on logout — this splits into `AppGraph` + `UserGraph(app,
 * userId)`, which is the same split a Koin scope or a Dagger subcomponent
 * expresses, and each `val x = X(y)` becomes one `single { X(get()) }`.
 */
class AppGraph(app: Application) {
    val tokenStore: TokenStore = EncryptedTokenStore.create(app)
    val http = PlatformHttp(BuildConfig.SERVER_BASE_URL, tokenStore)
    val authService = AuthService(http, tokenStore)

    /** The only thing a plugin is handed. Narrow on purpose — see [EncryptedTokenStore]. */
    val platformContext = PlatformContext(http)

    val storeApi = StoreApi(http)
    val chatApi: ChatApi = ChatApiImpl(http)

    /**
     * Kept only to hand the backend the device id ONCE on first sign-in, so it can
     * claim any data created under the old anonymous identity. No longer an identity
     * source.
     *
     * Non-null, unlike the `String?` this replaced: [PrefsDeviceIdStore.getOrCreate]
     * mints one when absent and never returns null, so the nullable type was a
     * promise about a failure mode that does not exist.
     */
    val deviceId: String = PrefsDeviceIdStore(app).getOrCreate()
}
