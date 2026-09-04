package com.superin.platform.sdk

import com.superin.platform.sdk.generated.GoogleSignInIn
import com.superin.platform.sdk.generated.RefreshIn
import com.superin.platform.sdk.generated.TokenPair
import io.ktor.client.call.body
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody

/** Talks to the SP3a auth endpoints and keeps [tokenStore] in sync. Token
 *  refresh itself is owned by PlatformHttp's Auth plugin, not duplicated here. */
class AuthService(private val http: PlatformHttp, private val tokenStore: TokenStore) {

    suspend fun signInWithGoogle(idToken: String, deviceId: String?) {
        val pair: TokenPair = http.client.post("/v1/auth/google") {
            if (deviceId != null) header("X-Device-Id", deviceId)
            setBody(GoogleSignInIn(idToken = idToken))
        }.body()
        tokenStore.save(pair)
    }

    suspend fun logout() {
        tokenStore.load()?.refreshToken?.let { refresh ->
            http.client.post("/v1/auth/logout") { setBody(RefreshIn(refreshToken = refresh)) }
        }
        tokenStore.clear()
    }
}
