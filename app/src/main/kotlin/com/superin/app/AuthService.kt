package com.superin.app

import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.TokenStore
import com.superin.platform.sdk.generated.GoogleSignInIn
import com.superin.platform.sdk.generated.RefreshIn
import com.superin.platform.sdk.generated.TokenPair
import io.ktor.client.call.body
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import kotlinx.coroutines.CancellationException

/** Talks to the `/v1/auth` endpoints and keeps [tokenStore] in sync. Token
 *  refresh itself is owned by PlatformHttp's Auth plugin, not duplicated here. */
class AuthService(private val http: PlatformHttp, private val tokenStore: TokenStore) {

    suspend fun signInWithGoogle(idToken: String, deviceId: String?) {
        val pair: TokenPair = http.client.post("/v1/auth/google") {
            if (deviceId != null) header("X-Device-Id", deviceId)
            setBody(GoogleSignInIn(idToken = idToken))
        }.body()
        tokenStore.save(pair)
    }

    // Sign-out ends the local session regardless of the server outcome: an expired/reused
    // refresh token (401), a 5xx, or a dropped connection must not leave tokens on disk.
    // CancellationException is rethrown (not swallowed) so structured concurrency still
    // works — same concern as decodeApiErrorOrUnknown in PlatformHttp.kt.
    suspend fun logout() {
        try {
            tokenStore.load()?.refreshToken?.let { refresh ->
                http.client.post("/v1/auth/logout") { setBody(RefreshIn(refreshToken = refresh)) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // server-side logout failure: fall through to clearing the local session anyway
        } finally {
            tokenStore.clear()
        }
    }
}
