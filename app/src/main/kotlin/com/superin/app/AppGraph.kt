package com.superin.app

import android.content.Context
import android.text.format.DateFormat
import com.google.firebase.messaging.FirebaseMessaging
import com.superin.app.activity.ActivityApi
import com.superin.app.auth.AuthService
import com.superin.app.billing.BillingApi
import com.superin.app.billing.BillingClient
import com.superin.app.billing.PlayBillingClient
import com.superin.app.billing.StubBillingClient
import com.superin.app.chat.ChatApi
import com.superin.app.chat.ChatApiImpl
import com.superin.app.push.DeviceApi
import com.superin.app.push.PushRegistrar
import com.superin.app.store.NotificationApi
import com.superin.app.store.StoreApi
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.TokenStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.tasks.await

/**
 * Every dependency the shell owns, built once, in one place.
 *
 * `val`s rather than the `lateinit var`s this replaced: Kotlin initialises
 * properties in declaration order, so `authService` cannot be built before
 * `http` exists and the compiler proves it. The old shape had five
 * `lateinit var`s whose ordering was only enforced by the sequence of
 * statements inside `onCreate`, which is exactly the arrangement where a
 * later edit reads one before it is assigned and fails at runtime.
 *
 * The four Android-shaped dependencies are parameters rather than built here
 * from an `Application`, so the promise this class has always made — "one
 * object to build with fakes" — is one a test can actually take up, and
 * `ShellNavigationTest` does.
 *
 * The reason is no longer that the alternative cannot be built:
 * [EncryptedTokenStore.create] fails soft where AndroidKeyStore is unshadowed,
 * so a graph that built its own would now construct in a JVM test. It would
 * force every such test through the real store instead of a fake, which is what
 * parameters avoid. The production wiring moved to [SuperinApp], the one place
 * that has an `Application` to wire from.
 *
 * Deliberately NOT a DI framework. At this size the graph is seven lines deep
 * and flat, and a container would trade the compiler's proof of it for
 * runtime resolution. The shape here is the one a container would want later:
 * when a second lifetime appears — something scoped to the signed-in user
 * that must die on logout — this splits into `AppGraph` + `UserGraph(app,
 * userId)`, which is the same split a Koin scope or a Dagger subcomponent
 * expresses, and each `val x = X(y)` becomes one `single { X(get()) }`.
 */
class AppGraph(
    val tokenStore: TokenStore,
    val http: PlatformHttp,
    /**
     * Kept only to hand the backend the device id ONCE on first sign-in, so it can
     * claim any data created under the old anonymous identity. No longer an identity
     * source.
     *
     * Non-null, unlike the `String?` this replaced: [PrefsDeviceIdStore.getOrCreate]
     * mints one when absent and never returns null, so the nullable type was a
     * promise about a failure mode that does not exist.
     */
    val deviceId: String,
    /**
     * Needed twice: [PlayBillingClient] hands it straight to Play's `BillingClient.newBuilder`,
     * and [chatApi] reads the device's 12/24-hour setting from it. Not a `val` -- nothing else here
     * or downstream reads it back, so keeping it constructor-only is the same "narrow
     * on purpose" call as [platformContext].
     */
    context: Context,
) {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val deviceApi = DeviceApi(http)
    val pushRegistrar = PushRegistrar(
        deviceApi = deviceApi,
        scope = appScope,
        currentToken = { FirebaseMessaging.getInstance().token.await() },
    )
    val authService = AuthService(
        http = http,
        tokenStore = tokenStore,
        onSignedIn = pushRegistrar::registerCurrentTokenNow,
        beforeLogout = pushRegistrar::unregisterCurrentToken,
    )

    /** The only thing a plugin is handed. Narrow on purpose — see [EncryptedTokenStore]. */
    val platformContext = PlatformContext(http)

    val storeApi = StoreApi(http)
    val activityApi = ActivityApi(http)
    val notificationApi = NotificationApi(http)
    val chatApi: ChatApi = ChatApiImpl(http) { DateFormat.is24HourFormat(context) }

    val billingApi = BillingApi(http)

    /**
     * [BuildConfig.DEBUG] is the same release/debug switch [SuperinApp] already reads
     * to pick `SERVER_BASE_URL` -- there is no flavor or injected flag in this app, so
     * it is the one selection mechanism to mirror. Debug keeps the stub (no Play
     * Console listing reachable from an emulator); release gets the real
     * [PlayBillingClient], reading the signed-in user's id fresh off [TokenStore] on
     * every purchase attempt rather than capturing it once at graph-construction time,
     * since sign-in can happen after this graph is built.
     */
    val billingClient: BillingClient = if (BuildConfig.DEBUG) {
        StubBillingClient()
    } else {
        PlayBillingClient(context, userId = { tokenStore.load()?.userId })
    }
}
