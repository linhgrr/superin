package com.superin.app.push

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PushRegistrarTest {
    private val dispatcher = StandardTestDispatcher()

    @Test
    fun `registerCurrentToken registers the fetched token`() = runTest(dispatcher) {
        val api = FakeDeviceApi()
        val registrar = PushRegistrar(api, this) { "current-token" }

        registrar.registerCurrentToken()
        advanceUntilIdle()

        assertEquals(listOf("current-token"), api.registered)
    }

    @Test
    fun `registerCurrentToken ignores a missing token`() = runTest(dispatcher) {
        val api = FakeDeviceApi()
        val registrar = PushRegistrar(api, this) { null }

        registrar.registerCurrentToken()
        advanceUntilIdle()

        assertTrue(api.registered.isEmpty())
    }

    @Test
    fun `register and unregister forward their tokens`() = runTest(dispatcher) {
        val api = FakeDeviceApi()
        val registrar = PushRegistrar(api, this) { error("current token is not needed") }

        registrar.register("new-token")
        registrar.unregister("old-token")
        advanceUntilIdle()

        assertEquals(listOf("new-token"), api.registered)
        assertEquals(listOf("old-token"), api.unregistered)
    }

    @Test
    fun `transport failures do not escape the app scope`() = runTest(dispatcher) {
        val api = FakeDeviceApi(fail = true)
        val registrar = PushRegistrar(api, this) { "token" }

        registrar.registerCurrentToken()
        registrar.register("new-token")
        registrar.unregister("old-token")
        advanceUntilIdle()
    }

    @Test
    fun `logout unregistration waits for the current token and swallows failure`() = runTest(dispatcher) {
        val api = FakeDeviceApi(fail = true)
        val registrar = PushRegistrar(api, this) { "current-token" }

        registrar.unregisterCurrentToken()

        assertEquals(listOf("current-token"), api.unregisterAttempts)
        assertTrue(api.unregistered.isEmpty())
    }

    @Test
    fun `logout unregistration never swallows cancellation`() = runTest(dispatcher) {
        val registrar = PushRegistrar(FakeDeviceApi(), this) { throw CancellationException("stop") }

        var cancelled = false
        try {
            registrar.unregisterCurrentToken()
        } catch (_: CancellationException) {
            cancelled = true
        }

        assertTrue(cancelled)
    }
}

private class FakeDeviceApi(private val fail: Boolean = false) : DeviceRegistrationApi {
    val registered = mutableListOf<String>()
    val unregistered = mutableListOf<String>()
    val unregisterAttempts = mutableListOf<String>()

    override suspend fun register(fcmToken: String) {
        if (fail) error("register failed")
        registered += fcmToken
    }

    override suspend fun unregister(fcmToken: String) {
        unregisterAttempts += fcmToken
        if (fail) error("unregister failed")
        unregistered += fcmToken
    }
}
