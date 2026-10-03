package com.superin.app.auth

import androidx.credentials.exceptions.NoCredentialException
import com.superin.app.JSON_HEADERS
import com.superin.app.R
import com.superin.platform.sdk.InMemoryTokenStore
import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.UserMessage
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AuthViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun authService(store: InMemoryTokenStore): AuthService {
        // MockEngine's default dispatcher isn't the StandardTestDispatcher above, so a plain
        // `MockEngine { ... }` leaves the mocked response resuming on a real thread that
        // advanceUntilIdle() can't wait on. Pinning it here mirrors PlatformHttpTest's
        // `platformHttp(dispatcher = StandardTestDispatcher(testScheduler))` helper.
        val http = PlatformHttp(
            baseUrl = "http://localhost",
            tokenStore = store,
            engine = MockEngine(
                MockEngineConfig().apply {
                    addHandler {
                        respond("""{"access_token":"a","refresh_token":"r"}""", HttpStatusCode.OK, JSON_HEADERS)
                    }
                    dispatcher = this@AuthViewModelTest.dispatcher
                },
            ),
        )
        return AuthService(
            http = http,
            tokenStore = store,
            onSignedIn = {},
            beforeLogout = {},
        )
    }

    @Test
    fun `successful sign-in signs the store in`() = runTest(dispatcher) {
        val store = InMemoryTokenStore()
        val vm = AuthViewModel(
            provider = object : GoogleIdTokenProvider {
                override suspend fun getCredential() = GoogleCredential("tok", "Ada", "ada@example.com")
            },
            authService = authService(store),
            deviceId = "dev-1",
        )
        vm.signIn()
        testScheduler.advanceUntilIdle()
        assertTrue(store.isSignedIn.value)
        assertEquals(SignInUiState.Idle, vm.state.value)
    }

    @Test
    fun `successful sign-in persists the display name and email, not the token`() = runTest(dispatcher) {
        val store = InMemoryTokenStore()
        var saved: UserIdentity? = null
        val vm = AuthViewModel(
            provider = object : GoogleIdTokenProvider {
                override suspend fun getCredential() = GoogleCredential("tok", "Ada Lovelace", "ada@example.com")
            },
            authService = authService(store),
            deviceId = "dev-1",
            saveIdentity = { saved = it },
        )
        vm.signIn()
        testScheduler.advanceUntilIdle()
        assertEquals(UserIdentity("Ada Lovelace", "ada@example.com"), saved)
    }

    @Test
    fun `successful sign-in persists the given name`() = runTest(dispatcher) {
        var saved: UserIdentity? = null
        val vm = AuthViewModel(
            provider = object : GoogleIdTokenProvider {
                override suspend fun getCredential() =
                    GoogleCredential("tok", "Ada Lovelace", "ada@example.com", givenName = "Linh")
            },
            authService = authService(InMemoryTokenStore()),
            deviceId = "dev-1",
            saveIdentity = { saved = it },
        )
        vm.signIn()
        testScheduler.advanceUntilIdle()
        assertEquals(UserIdentity("Ada Lovelace", "ada@example.com", givenName = "Linh"), saved)
    }

    @Test
    fun `a failed sign-in persists no identity`() = runTest(dispatcher) {
        val store = InMemoryTokenStore()
        var saved: UserIdentity? = null
        val vm = AuthViewModel(
            provider = object : GoogleIdTokenProvider {
                override suspend fun getCredential(): GoogleCredential = throw RuntimeException("boom")
            },
            authService = authService(store),
            deviceId = null,
            saveIdentity = { saved = it },
        )
        vm.signIn()
        testScheduler.advanceUntilIdle()
        assertEquals(null, saved)
    }

    @Test
    fun `provider failure surfaces an error state`() = runTest(dispatcher) {
        val store = InMemoryTokenStore()
        val vm = AuthViewModel(
            provider = object : GoogleIdTokenProvider {
                override suspend fun getCredential(): GoogleCredential = throw RuntimeException("boom")
            },
            authService = authService(store),
            deviceId = null,
        )
        vm.signIn()
        testScheduler.advanceUntilIdle()
        assertTrue(vm.state.value is SignInUiState.Error)
    }

    @Test
    fun `cancellation is rethrown, not shown as an error`() = runTest(dispatcher) {
        // Structured-concurrency invariant (mirrors AuthService/TodoViewModel): a
        // CancellationException must propagate, never be turned into Error state.
        val store = InMemoryTokenStore()
        val vm = AuthViewModel(
            provider = object : GoogleIdTokenProvider {
                override suspend fun getCredential(): GoogleCredential = throw CancellationException("cancelled")
            },
            authService = authService(store),
            deviceId = null,
        )
        vm.signIn()
        testScheduler.advanceUntilIdle()
        assertTrue(vm.state.value !is SignInUiState.Error)
    }

    @Test
    fun `no Google account on the device is not reported as a network failure`() = runTest(dispatcher) {
        // Asserted on the message, not merely on Error: without its own arm this lands in
        // the generic catch, where toUserMessage() calls anything it does not recognise a
        // network error -- so the one user who can act on the answer ("add an account")
        // is told to check their connection instead. `provider failure surfaces an error
        // state` above cannot see that, because it only asks whether the state is Error.
        val store = InMemoryTokenStore()
        val vm = AuthViewModel(
            provider = object : GoogleIdTokenProvider {
                override suspend fun getCredential(): GoogleCredential = throw NoCredentialException("no accounts")
            },
            authService = authService(store),
            deviceId = null,
        )

        vm.signIn()
        testScheduler.advanceUntilIdle()

        assertEquals(
            SignInUiState.Error(UserMessage(R.string.sign_in_no_google_account)),
            vm.state.value,
        )
    }
}
