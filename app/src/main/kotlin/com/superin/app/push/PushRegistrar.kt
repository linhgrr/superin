package com.superin.app.push

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

class PushRegistrar(
    private val deviceApi: DeviceRegistrationApi,
    private val scope: CoroutineScope,
    private val currentToken: suspend () -> String?,
) {
    fun registerCurrentToken() {
        launchBestEffort {
            currentToken()?.let { deviceApi.register(it) }
        }
    }

    fun register(token: String) {
        launchBestEffort { deviceApi.register(token) }
    }

    fun unregister(token: String) {
        launchBestEffort { deviceApi.unregister(token) }
    }

    /** Completes before logout clears the bearer token needed by the unregister call. */
    suspend fun unregisterCurrentToken() {
        runCatching {
            currentToken()?.let { deviceApi.unregister(it) }
        }
    }

    private fun launchBestEffort(block: suspend () -> Unit) {
        scope.launch { runCatching { block() } }
    }
}
