package com.superin.app.push

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

class PushRegistrar(
    private val deviceApi: DeviceRegistrationApi,
    private val scope: CoroutineScope,
    private val currentToken: suspend () -> String?,
) {
    fun registerCurrentToken() {
        launchBestEffort {
            registerCurrentTokenNow()
        }
    }

    /** Used by sign-in so registration belongs to that sign-in's coroutine. */
    suspend fun registerCurrentTokenNow() {
        bestEffort { currentToken()?.let { deviceApi.register(it) } }
    }

    fun register(token: String) {
        launchBestEffort { deviceApi.register(token) }
    }

    fun unregister(token: String) {
        launchBestEffort { deviceApi.unregister(token) }
    }

    /** Completes before logout clears the bearer token needed by the unregister call. */
    suspend fun unregisterCurrentToken() {
        bestEffort {
            currentToken()?.let { deviceApi.unregister(it) }
        }
    }

    private fun launchBestEffort(block: suspend () -> Unit) {
        scope.launch { bestEffort(block) }
    }

    private suspend fun bestEffort(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Push registration is opportunistic; the next token refresh or app
            // start retries it. Cancellation remains structural and is never hidden.
        }
    }
}
