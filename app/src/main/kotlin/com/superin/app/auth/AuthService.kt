package com.superin.app.auth

import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.TokenStore
import com.superin.platform.sdk.generated.GoogleSignInIn
import com.superin.platform.sdk.generated.RefreshIn
import com.superin.platform.sdk.generated.TokenPair
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import kotlinx.coroutines.CancellationException

/** Talks to the `/v1/auth` endpoints and keeps [tokenStore] in sync. Token
 *  refresh itself is owned by PlatformHttp's Auth plugin, not duplicated here. */
class AuthService(
    private val http: PlatformHttp,
    private val tokenStore: TokenStore,
    private val onSignedIn: suspend () -> Unit,
    private val beforeLogout: suspend () -> Unit,
) {

    suspend fun signInWithGoogle(idToken: String, deviceId: String?) {
        val pair: TokenPair = http.client.post("/v1/auth/google") {
            if (deviceId != null) header("X-Device-Id", deviceId)
            setBody(GoogleSignInIn(idToken = idToken))
        }.body()
        tokenStore.save(pair)
        try {
            onSignedIn()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Push registration is opportunistic and retried on app start.
        }
    }

    // Sign-out ends the local session regardless of the server outcome: an expired/reused
    // refresh token (401), a 5xx, or a dropped connection must not leave tokens on disk.
    // CancellationException is rethrown (not swallowed) so structured concurrency still
    // works — same concern as decodeApiErrorOrUnknown in PlatformHttp.kt.
    suspend fun logout() {
        val session = tokenStore.snapshot()
        try {
            beforeLogout()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Device unregistration is best-effort; continue with the ordinary logout.
        }
        try {
            session?.tokens?.refreshToken?.let { refresh ->
                http.client.post("/v1/auth/logout") { setBody(RefreshIn(refreshToken = refresh)) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // server-side logout failure: fall through to clearing the local session anyway
        } finally {
            session?.let(tokenStore::clearSession)
        }
    }

    /**
     * Deletes the account server-side, then ends the local session.
     *
     * Unlike [logout], a failure here is NOT swallowed. Signing out locally after a
     * failed server call is harmless -- the tokens were going away anyway -- but
     * doing the same after a failed delete would tell the user their account is gone
     * while it is still there, and hand them no session to try again with. The
     * caller shows the error; the session only ends once the server has confirmed.
     */
    suspend fun deleteAccount() {
        val session = tokenStore.snapshot()
        http.client.delete("/v1/account")
        session?.let(tokenStore::clearSession)
    }
}
