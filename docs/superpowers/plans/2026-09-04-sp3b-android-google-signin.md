# Sub-project 3b: Android Google Sign-In Client — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Give the Android app real user identity via Google Sign-In (Credential Manager), replacing the `X-Device-Id` identity, so every backend call carries a verified JWT Bearer access token with automatic refresh-on-401.

**Architecture:** One chokepoint — `PlatformHttp` — installs Ktor's first-party `Auth { bearer { } }` plugin (load from an encrypted token store, refresh on 401, single-flight). A Credential Manager wrapper yields a Google ID token that `AuthService` exchanges at `POST /v1/auth/google` for a token pair. `MainActivity` shows a sign-in gate until the store holds tokens.

**Tech Stack:** Kotlin 2.1.0, Jetpack Compose, Ktor 3.0.3 (`ktor-client-auth`), androidx.credentials + googleid, androidx.security-crypto (EncryptedSharedPreferences), JUnit4 + ktor-client-mock.

**Spec:** `docs/superpowers/specs/2026-09-04-sp3b-android-google-signin-design.md`

## Global Constraints

- **Toolchain, fixed — do not bump:** Kotlin 2.1.0, AGP 8.7.3, Gradle 8.10.2, compileSdk 35, **minSdk 26**, JVM 17.
- **Version catalog only.** Every dependency + version in `gradle/libs.versions.toml`; no literals in `*.gradle.kts` (except `buildConfigField` string values).
- **Kotlin routes through kta-\*:** `kta-compose-developer` (agent) for `@Composable`/screen code only; `kta-unit-test` for Kotlin tests; `kta-code-review` for any Kotlin diff. `kta-compose-developer` refuses network/secret/domain — so token store, HTTP/auth wiring, `AuthService`, and the Credential Manager wrapper are written directly.
- **Generated DTOs are source of truth** — never hand-edit `.../generated/*.kt`. This plan writes NO new DTOs; it reuses `GoogleSignInIn(idToken)`, `TokenPair(accessToken, refreshToken)`, `RefreshIn(refreshToken)` from `com.superin.platform.sdk.generated`.
- **Plugin isolation** (`tools/lint/check_isolation.py`) stays green — plugins keep reaching the network only through `PlatformHttp.client`.
- **JVM unit tests only** (`src/test/kotlin`, `testDebugUnitTest`), real `PlatformHttp` over a `MockEngine`. No instrumented/Robolectric tests.
- **Never trust the client for identity.** The client presents a token; the backend verifies it.
- **Backend rules** (Task 1 only): raise `AppError` not `HTTPException`; run `pytest` from repo root; codegen (`uv run python tools/codegen/generate.py`) must show zero drift.

**Backend endpoints consumed** (already built, SP3a): `POST /v1/auth/google` (body `{"id_token": str}`, optional `X-Device-Id` header → `TokenPair`); `POST /v1/auth/refresh` (body `{"refresh_token": str}` → `TokenPair`); `POST /v1/auth/logout` (body `{"refresh_token": str}` → 204).

**Google config (already provisioned):** Web client id lives in `local.properties` as `SUPERIN_GOOGLE_WEB_CLIENT_ID` and in backend `.env` as `SUPERIN_GOOGLE_CLIENT_ID`.

---

### Task 1: Backend — 401 responses carry `WWW-Authenticate: Bearer`

Ktor's `bearer` provider only runs its refresh flow when a 401 carries a `WWW-Authenticate: Bearer` challenge. The backend's 401s (from `verify_access_token`) don't send it. Add it on every 401 — correct HTTP semantics, and the trigger the client depends on.

**Files:**
- Modify: `server/errors.py` (the `_app_error` handler, ~line 230)
- Test: `server/tests/test_context_auth.py`

**Interfaces:**
- Consumes: `AppError`, `_response(request, status_code, code, params, headers=...)` (already accepts `headers`).
- Produces: any `AppError` with `status_code == 401` renders with header `WWW-Authenticate: Bearer`.

- [ ] **Step 1: Write the failing test**

Add to `server/tests/test_context_auth.py`:

```python
async def test_401_carries_www_authenticate_bearer(core_db):
    from server.tests.conftest import make_settings
    from server.main import create_app
    from httpx import ASGITransport, AsyncClient
    from asgi_lifespan import LifespanManager

    app = create_app(settings=make_settings())
    async with LifespanManager(app) as m:
        t = ASGITransport(app=m.app)
        async with AsyncClient(transport=t, base_url="http://t") as c:
            r = await c.get("/v1/store/apps", headers={"Authorization": "Bearer nope"})
    assert r.status_code == 401
    assert r.headers.get("WWW-Authenticate") == "Bearer"
```

(If `test_context_auth.py` already imports these helpers at module scope, use the existing imports instead of the local ones.)

- [ ] **Step 2: Run it, expect FAIL**

Run: `uv run pytest server/tests/test_context_auth.py::test_401_carries_www_authenticate_bearer -v`
Expected: FAIL — header is `None`.

- [ ] **Step 3: Add the header on 401**

In `server/errors.py`, change the `_app_error` handler's return (currently `return _response(request, exc.status_code, exc.code, exc.params)`):

```python
        headers = {"WWW-Authenticate": "Bearer"} if exc.status_code == 401 else None
        return _response(request, exc.status_code, exc.code, exc.params, headers=headers)
```

- [ ] **Step 4: Run tests, expect PASS**

Run: `uv run pytest server/tests/test_context_auth.py -v` then `uv run pytest -q`
Expected: all green (no existing test asserts the absence of this header).

- [ ] **Step 5: Codegen drift check + commit**

```bash
uv run python tools/codegen/generate.py && git add -A && git diff --cached --exit-code   # expect clean; then reset if it staged nothing new
git add server/errors.py server/tests/test_context_auth.py
git commit -m "feat(auth): 401 responses advertise the Bearer challenge"
```

---

### Task 2: Build foundation — version catalog, module deps, BuildConfig field

Add every SP3b dependency to the catalog and wire the modules, plus the `GOOGLE_WEB_CLIENT_ID` BuildConfig field read from `local.properties`. Deliverable: the app still assembles with the new deps present. No unit test — the build is the check.

**Files:**
- Modify: `gradle/libs.versions.toml`
- Modify: `platform/android/sdk/build.gradle.kts`
- Modify: `app/build.gradle.kts`

**Interfaces:**
- Produces: catalog aliases `libs.ktor.client.auth`, `libs.androidx.security.crypto`, `libs.androidx.credentials`, `libs.androidx.credentials.play.services.auth`, `libs.googleid`; `BuildConfig.GOOGLE_WEB_CLIENT_ID` (String, empty if unset).

- [ ] **Step 1: Add versions + libraries to the catalog**

In `gradle/libs.versions.toml`, under `[versions]` add:

```toml
credentials = "1.3.0"
googleid = "1.1.1"
securityCrypto = "1.1.0-alpha06"
```

Under `[libraries]` add:

```toml
ktor-client-auth = { module = "io.ktor:ktor-client-auth", version.ref = "ktor" }
androidx-security-crypto = { module = "androidx.security:security-crypto", version.ref = "securityCrypto" }
androidx-credentials = { module = "androidx.credentials:credentials", version.ref = "credentials" }
androidx-credentials-play-services-auth = { module = "androidx.credentials:credentials-play-services-auth", version.ref = "credentials" }
googleid = { module = "com.google.android.libraries.identity.googleid:googleid", version.ref = "googleid" }
```

*(ponytail ceiling: `security-crypto` is deprecated upstream and `1.1.0-alpha06` is its last release; acceptable for MVP — see spec decision 3.)*

- [ ] **Step 2: Wire platform-sdk deps**

In `platform/android/sdk/build.gradle.kts`, inside `dependencies { }` add (after the existing ktor lines):

```kotlin
    implementation(libs.ktor.client.auth)
    implementation(libs.androidx.security.crypto)
```

- [ ] **Step 3: Wire app deps + BuildConfig field**

In `app/build.gradle.kts`, at the top of the file (above `plugins {`) add:

```kotlin
import java.util.Properties
```

Inside `android { defaultConfig { … } }`, after `versionName = "0.1.0"`, add:

```kotlin
        val localProps = Properties().apply {
            val f = rootProject.file("local.properties")
            if (f.exists()) f.inputStream().use { load(it) }
        }
        buildConfigField(
            "String",
            "GOOGLE_WEB_CLIENT_ID",
            "\"${localProps.getProperty("SUPERIN_GOOGLE_WEB_CLIENT_ID", "")}\"",
        )
```

Inside `dependencies { }` (after `implementation(libs.lifecycle.viewmodel.compose)`) add:

```kotlin
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.googleid)
```

- [ ] **Step 4: Verify the build**

Run: `./gradlew :app:assembleDebug`
Expected: BUILD SUCCESSFUL. (Deps resolve; BuildConfig field generated.)

- [ ] **Step 5: Commit**

```bash
git add gradle/libs.versions.toml platform/android/sdk/build.gradle.kts app/build.gradle.kts
git commit -m "build(auth): add credentials, ktor-auth, security-crypto deps and web client id"
```

---

### Task 3: TokenStore — interface, in-memory, and encrypted

The token store persists the access/refresh pair and exposes `isSignedIn` so the UI gate can react. `InMemoryTokenStore` is the unit-testable core (and the test double for later tasks); `EncryptedTokenStore` is the production `EncryptedSharedPreferences` wiring (not unit-tested — Android framework).

**Files:**
- Create: `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/TokenStore.kt`
- Test: `platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/InMemoryTokenStoreTest.kt`

**Interfaces:**
- Consumes: `com.superin.platform.sdk.generated.TokenPair` (fields `accessToken`, `refreshToken`).
- Produces:
  - `interface TokenStore { val isSignedIn: kotlinx.coroutines.flow.StateFlow<Boolean>; fun load(): TokenPair?; fun save(tokens: TokenPair); fun clear() }`
  - `class InMemoryTokenStore(initial: TokenPair? = null) : TokenStore`
  - `class EncryptedTokenStore(context: android.content.Context) : TokenStore`

- [ ] **Step 1: Write the failing test**

`platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/InMemoryTokenStoreTest.kt`:

```kotlin
package com.superin.platform.sdk

import com.superin.platform.sdk.generated.TokenPair
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InMemoryTokenStoreTest {
    @Test
    fun `starts signed out when empty`() {
        val store = InMemoryTokenStore()
        assertFalse(store.isSignedIn.value)
        assertNull(store.load())
    }

    @Test
    fun `save then load round-trips and flips isSignedIn`() {
        val store = InMemoryTokenStore()
        store.save(TokenPair(accessToken = "a", refreshToken = "r"))
        assertEquals("a", store.load()?.accessToken)
        assertEquals("r", store.load()?.refreshToken)
        assertTrue(store.isSignedIn.value)
    }

    @Test
    fun `clear empties the store and flips isSignedIn back`() {
        val store = InMemoryTokenStore(TokenPair(accessToken = "a", refreshToken = "r"))
        assertTrue(store.isSignedIn.value)
        store.clear()
        assertNull(store.load())
        assertFalse(store.isSignedIn.value)
    }
}
```

- [ ] **Step 2: Run it, expect FAIL (unresolved references)**

Run: `./gradlew :platform-sdk:testDebugUnitTest --tests "*InMemoryTokenStoreTest*"`
Expected: compile FAIL — `TokenStore`/`InMemoryTokenStore` not defined.

- [ ] **Step 3: Implement TokenStore.kt**

```kotlin
package com.superin.platform.sdk

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.superin.platform.sdk.generated.TokenPair
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Holds the access/refresh token pair and exposes [isSignedIn] so the app root
 * can gate between the sign-in screen and the shell. Reads/writes are
 * synchronous (SharedPreferences is), so they are plain functions callable from
 * Ktor's suspend auth callbacks.
 */
interface TokenStore {
    val isSignedIn: StateFlow<Boolean>
    fun load(): TokenPair?
    fun save(tokens: TokenPair)
    fun clear()
}

/** No-Android-deps store: the unit-testable core and the test double for the
 *  HTTP/auth/view-model tests. */
class InMemoryTokenStore(initial: TokenPair? = null) : TokenStore {
    private var tokens: TokenPair? = initial
    private val _isSignedIn = MutableStateFlow(initial != null)
    override val isSignedIn: StateFlow<Boolean> = _isSignedIn.asStateFlow()

    override fun load(): TokenPair? = tokens
    override fun save(tokens: TokenPair) {
        this.tokens = tokens
        _isSignedIn.value = true
    }
    override fun clear() {
        tokens = null
        _isSignedIn.value = false
    }
}

/** Production store: the pair lives in [EncryptedSharedPreferences]. The
 *  encryption is Android-framework and not unit-tested; the behaviour contract
 *  is covered by [InMemoryTokenStore]'s tests. */
class EncryptedTokenStore(context: Context) : TokenStore {
    private val prefs = EncryptedSharedPreferences.create(
        context,
        "superin_auth",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )
    private val _isSignedIn = MutableStateFlow(load() != null)
    override val isSignedIn: StateFlow<Boolean> = _isSignedIn.asStateFlow()

    override fun load(): TokenPair? {
        val access = prefs.getString(KEY_ACCESS, null) ?: return null
        val refresh = prefs.getString(KEY_REFRESH, null) ?: return null
        return TokenPair(accessToken = access, refreshToken = refresh)
    }
    override fun save(tokens: TokenPair) {
        prefs.edit()
            .putString(KEY_ACCESS, tokens.accessToken)
            .putString(KEY_REFRESH, tokens.refreshToken)
            .apply()
        _isSignedIn.value = true
    }
    override fun clear() {
        prefs.edit().clear().apply()
        _isSignedIn.value = false
    }

    private companion object {
        const val KEY_ACCESS = "access_token"
        const val KEY_REFRESH = "refresh_token"
    }
}
```

- [ ] **Step 4: Run tests, expect PASS**

Run: `./gradlew :platform-sdk:testDebugUnitTest --tests "*InMemoryTokenStoreTest*"`
Expected: 3 passing.

- [ ] **Step 5: Commit**

```bash
git add platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/TokenStore.kt platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/InMemoryTokenStoreTest.kt
git commit -m "feat(auth): token store with encrypted and in-memory impls"
```

---

### Task 4: PlatformHttp — Bearer auth + refresh-on-401

Replace the `deviceId` constructor arg with a `TokenStore`, drop the `X-Device-Id` header, and install Ktor's `Auth { bearer { } }` plugin. Rewrite `PlatformHttpTest` and update the two other test factories that pass `deviceId`.

**Files:**
- Modify: `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/PlatformHttp.kt`
- Modify: `platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/PlatformHttpTest.kt`
- Modify: `app/src/test/kotlin/com/superin/app/StoreViewModelTest.kt` (the `platformHttp(...)` factory, ~line 40-48)
- Modify: `apps/todo/ui/src/test/kotlin/TodoViewModelTest.kt` (its `platformHttp(...)` factory, ~line 37-44)

**Interfaces:**
- Consumes: `TokenStore` (Task 3), generated `TokenPair`, `RefreshIn`.
- Produces: `class PlatformHttp(baseUrl: String, tokenStore: TokenStore, engine: HttpClientEngine = OkHttp.create())` — `client` attaches `Authorization: Bearer <access>` on every request, and on a 401 refreshes via `POST /v1/auth/refresh` (single-flight, built into the plugin) then retries; a failed refresh clears the store.

- [ ] **Step 1: Rewrite PlatformHttpTest for the Bearer model**

Replace the whole body of `platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/PlatformHttpTest.kt`:

```kotlin
package com.superin.platform.sdk

import com.superin.platform.sdk.generated.TokenPair
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

private val JSON = headersOf(HttpHeaders.ContentType, "application/json")

class PlatformHttpTest {
    @Test
    fun `attaches the bearer access token on every request`() {
        var seenAuth: String? = null
        val http = platformHttp(store = InMemoryTokenStore(TokenPair("acc", "ref"))) { req ->
            seenAuth = req.headers[HttpHeaders.Authorization]
            respond("{}", HttpStatusCode.OK, JSON)
        }
        kotlinx.coroutines.runBlocking { http.client.get("/whatever") }
        assertEquals("Bearer acc", seenAuth)
    }

    @Test
    fun `attaches a JSON content type to every request`() {
        var seenContentType: String? = null
        val http = platformHttp(store = InMemoryTokenStore(TokenPair("a", "r"))) { req ->
            seenContentType = req.headers[HttpHeaders.ContentType]
            respond("{}", HttpStatusCode.OK, JSON)
        }
        kotlinx.coroutines.runBlocking { http.client.get("/whatever") }
        assertEquals("application/json", seenContentType)
    }

    @Test(expected = ApiException::class)
    fun `raises instead of returning a non-2xx response`() {
        val http = platformHttp(store = InMemoryTokenStore(TokenPair("a", "r"))) {
            respond("", HttpStatusCode.InternalServerError)
        }
        kotlinx.coroutines.runBlocking { http.client.get("/whatever") }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `refreshes on 401 then retries the original request`() = runTest {
        val store = InMemoryTokenStore(TokenPair("stale", "refresh-1"))
        var refreshCalls = 0
        val authHeaders = mutableListOf<String?>()
        val http = platformHttp(store = store, dispatcher = StandardTestDispatcher(testScheduler)) { req ->
            when {
                req.url.encodedPath.endsWith("/v1/auth/refresh") -> {
                    refreshCalls++
                    respond("""{"access_token":"fresh","refresh_token":"refresh-2"}""", HttpStatusCode.OK, JSON)
                }
                else -> {
                    authHeaders += req.headers[HttpHeaders.Authorization]
                    if (authHeaders.last() == "Bearer stale") {
                        respond("""{"error":{"code":"invalid_token"}}""", HttpStatusCode.Unauthorized,
                            headersOf(HttpHeaders.WWWAuthenticate, "Bearer"))
                    } else {
                        respond("{}", HttpStatusCode.OK, JSON)
                    }
                }
            }
        }
        http.client.get("/protected")
        assertEquals(1, refreshCalls)
        assertEquals(listOf("Bearer stale", "Bearer fresh"), authHeaders)
        assertEquals("fresh", store.load()?.accessToken)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test(expected = ApiException::class)
    fun `clears the store and surfaces the error when refresh fails`() = runTest {
        val store = InMemoryTokenStore(TokenPair("stale", "reused"))
        val http = platformHttp(store = store, dispatcher = StandardTestDispatcher(testScheduler)) { req ->
            if (req.url.encodedPath.endsWith("/v1/auth/refresh")) {
                respond("""{"error":{"code":"token_reuse_detected"}}""", HttpStatusCode.Unauthorized,
                    headersOf(HttpHeaders.WWWAuthenticate, "Bearer"))
            } else {
                respond("""{"error":{"code":"invalid_token"}}""", HttpStatusCode.Unauthorized,
                    headersOf(HttpHeaders.WWWAuthenticate, "Bearer"))
            }
        }
        try {
            http.client.get("/protected")
        } finally {
            assertFalse(store.isSignedIn.value)   // store cleared on the failed refresh
        }
    }

    private fun platformHttp(
        store: TokenStore,
        dispatcher: CoroutineDispatcher? = null,
        handler: MockRequestHandler,
    ): PlatformHttp {
        val engine = MockEngine(MockEngineConfig().apply {
            addHandler(handler)
            if (dispatcher != null) this.dispatcher = dispatcher
        })
        return PlatformHttp(baseUrl = "http://localhost", tokenStore = store, engine = engine)
    }
}
```

- [ ] **Step 2: Run it, expect FAIL**

Run: `./gradlew :platform-sdk:testDebugUnitTest --tests "*PlatformHttpTest*"`
Expected: compile FAIL — `PlatformHttp` still has the old `deviceId` signature.

- [ ] **Step 3: Rewrite PlatformHttp.kt**

Keep `PlatformJson` and `decodeApiErrorOrUnknown` unchanged. Replace the `PlatformHttp` class and add imports:

```kotlin
package com.superin.platform.sdk

import com.superin.platform.sdk.generated.RefreshIn
import com.superin.platform.sdk.generated.TokenPair
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpResponseValidator
import io.ktor.client.plugins.ResponseException
import io.ktor.client.plugins.auth.Auth
import io.ktor.client.plugins.auth.providers.BearerTokens
import io.ktor.client.plugins.auth.providers.bearer
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
```

```kotlin
class PlatformHttp(
    baseUrl: String,
    tokenStore: TokenStore,
    engine: HttpClientEngine = OkHttp.create(),
) {
    val client: HttpClient = HttpClient(engine) {
        expectSuccess = true
        install(ContentNegotiation) { json(PlatformJson) }
        install(Auth) {
            bearer {
                loadTokens {
                    tokenStore.load()?.let { BearerTokens(it.accessToken, it.refreshToken) }
                }
                // Attach proactively — the backend gates every plugin/store call, so
                // waiting for a 401 challenge on the first request only wastes a round trip.
                sendWithoutRequest { true }
                refreshTokens {
                    val current = tokenStore.load()?.refreshToken
                        ?: return@refreshTokens null
                    // `client` here is the plugin's non-authenticating client; markAsRefresh…
                    // stops this call from itself triggering another refresh. expectSuccess is
                    // disabled for it so a 401 (reuse/expired) returns a response to inspect
                    // rather than throwing inside the refresh callback.
                    val resp = client.post("/v1/auth/refresh") {
                        markAsRefreshTokenRequest()
                        expectSuccess = false
                        contentType(ContentType.Application.Json)
                        setBody(RefreshIn(refreshToken = current))
                    }
                    if (resp.status.isSuccess()) {
                        val pair = resp.body<TokenPair>()
                        tokenStore.save(pair)
                        BearerTokens(pair.accessToken, pair.refreshToken)
                    } else {
                        tokenStore.clear()
                        null
                    }
                }
            }
        }
        defaultRequest {
            url(baseUrl)
            contentType(ContentType.Application.Json)
        }
        HttpResponseValidator {
            handleResponseExceptionWithRequest { cause, _ ->
                val response = (cause as? ResponseException)?.response
                    ?: return@handleResponseExceptionWithRequest
                val error = decodeApiErrorOrUnknown {
                    PlatformJson.decodeFromString<ErrorEnvelope>(response.bodyAsText()).error
                }
                throw ApiException(error, response.status.value)
            }
        }
    }
}
```

Add the `markAsRefreshTokenRequest` import: `import io.ktor.client.plugins.auth.providers.BearerAuthProvider` is not needed, but `import io.ktor.client.plugins.auth.providers.markAsRefreshTokenRequest` — if unresolved, it is `io.ktor.client.plugins.auth.markAsRefreshTokenRequest`. Add whichever the IDE/compiler resolves for Ktor 3.0.3 (the symbol exists; only the package differs by version).

- [ ] **Step 4: Update the two other test factories**

`app/src/test/kotlin/com/superin/app/StoreViewModelTest.kt` — change the factory return line (was `PlatformHttp(baseUrl = "http://localhost", deviceId = "test-device-id", engine = engine)`):

```kotlin
    return PlatformHttp(
        baseUrl = "http://localhost",
        tokenStore = com.superin.platform.sdk.InMemoryTokenStore(
            com.superin.platform.sdk.generated.TokenPair("test-access", "test-refresh")
        ),
        engine = engine,
    )
```

`apps/todo/ui/src/test/kotlin/TodoViewModelTest.kt` — the same edit to its `platformHttp(...)` factory (a token store instead of `deviceId`).

- [ ] **Step 5: Run tests, expect PASS**

Run: `./gradlew :platform-sdk:testDebugUnitTest :app:testDebugUnitTest :apps-todo-ui:testDebugUnitTest`
Expected: all green, including the 5 `PlatformHttpTest` cases.

- [ ] **Step 6: Commit**

```bash
git add platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/PlatformHttp.kt platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/PlatformHttpTest.kt app/src/test/kotlin/com/superin/app/StoreViewModelTest.kt "apps/todo/ui/src/test/kotlin/TodoViewModelTest.kt"
git commit -m "feat(auth): bearer token + refresh-on-401 in PlatformHttp, drop X-Device-Id"
```

---

### Task 5: AuthService — sign-in and logout

`AuthService` exchanges a Google ID token for a token pair and clears the session on logout, using `PlatformHttp.client` and the generated DTOs.

**Files:**
- Create: `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/AuthService.kt`
- Test: `platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/AuthServiceTest.kt`

**Interfaces:**
- Consumes: `PlatformHttp` (Task 4), `TokenStore` (Task 3), generated `GoogleSignInIn`, `TokenPair`, `RefreshIn`.
- Produces: `class AuthService(http: PlatformHttp, tokenStore: TokenStore)` with `suspend fun signInWithGoogle(idToken: String, deviceId: String?)` and `suspend fun logout()`.

- [ ] **Step 1: Write the failing test**

`platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/AuthServiceTest.kt`:

```kotlin
package com.superin.platform.sdk

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private val JSON = headersOf(HttpHeaders.ContentType, "application/json")

class AuthServiceTest {
    @Test
    fun `signInWithGoogle posts id token and device id then saves the pair`() = runBlocking {
        var seenPath: String? = null
        var seenDevice: String? = null
        var seenBody: String? = null
        val store = InMemoryTokenStore()
        val http = PlatformHttp(
            baseUrl = "http://localhost",
            tokenStore = store,
            engine = MockEngine { req ->
                seenPath = req.url.encodedPath
                seenDevice = req.headers["X-Device-Id"]
                seenBody = (req.body as io.ktor.http.content.TextContent).text
                respond("""{"access_token":"acc","refresh_token":"ref"}""", HttpStatusCode.OK, JSON)
            },
        )
        AuthService(http, store).signInWithGoogle("google-id-token", deviceId = "dev-1")

        assertEquals("/v1/auth/google", seenPath)
        assertEquals("dev-1", seenDevice)
        assertTrue(seenBody!!.contains("google-id-token"))
        assertEquals("acc", store.load()?.accessToken)
        assertTrue(store.isSignedIn.value)
    }

    @Test
    fun `logout posts the refresh token and clears the store`() = runBlocking {
        var seenPath: String? = null
        val store = InMemoryTokenStore(com.superin.platform.sdk.generated.TokenPair("acc", "ref"))
        val http = PlatformHttp(
            baseUrl = "http://localhost",
            tokenStore = store,
            engine = MockEngine { req ->
                seenPath = req.url.encodedPath
                respond("", HttpStatusCode.NoContent)
            },
        )
        AuthService(http, store).logout()

        assertEquals("/v1/auth/logout", seenPath)
        assertFalse(store.isSignedIn.value)
    }
}
```

- [ ] **Step 2: Run it, expect FAIL**

Run: `./gradlew :platform-sdk:testDebugUnitTest --tests "*AuthServiceTest*"`
Expected: compile FAIL — `AuthService` undefined.

- [ ] **Step 3: Implement AuthService.kt**

```kotlin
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
```

- [ ] **Step 4: Run tests, expect PASS**

Run: `./gradlew :platform-sdk:testDebugUnitTest --tests "*AuthServiceTest*"`
Expected: 2 passing.

- [ ] **Step 5: Commit**

```bash
git add platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/AuthService.kt platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/AuthServiceTest.kt
git commit -m "feat(auth): AuthService for google sign-in and logout"
```

---

### Task 6: GoogleIdTokenProvider + AuthViewModel

The provider wraps Credential Manager behind an interface (so the view model is testable). `AuthViewModel` drives sign-in state. Both are non-UI (written directly, `kta-unit-test`).

**Files:**
- Create: `app/src/main/kotlin/com/superin/app/GoogleIdTokenProvider.kt`
- Create: `app/src/main/kotlin/com/superin/app/AuthViewModel.kt`
- Test: `app/src/test/kotlin/com/superin/app/AuthViewModelTest.kt`

**Interfaces:**
- Consumes: `AuthService`, `TokenStore` (isSignedIn drives navigation elsewhere), `BuildConfig.GOOGLE_WEB_CLIENT_ID`.
- Produces:
  - `interface GoogleIdTokenProvider { suspend fun getIdToken(): String }`
  - `class CredentialManagerGoogleIdTokenProvider(context, serverClientId) : GoogleIdTokenProvider`
  - `sealed interface SignInState { Idle; Loading; data class Error(message) }`
  - `class AuthViewModel(provider, authService, deviceId) : ViewModel` with `val state: StateFlow<SignInState>` and `fun signIn()`.

- [ ] **Step 1: Write the failing test**

`app/src/test/kotlin/com/superin/app/AuthViewModelTest.kt`:

```kotlin
package com.superin.app

import com.superin.platform.sdk.AuthService
import com.superin.platform.sdk.InMemoryTokenStore
import com.superin.platform.sdk.PlatformHttp
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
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

private val JSON = headersOf(HttpHeaders.ContentType, "application/json")

@OptIn(ExperimentalCoroutinesApi::class)
class AuthViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private fun authService(store: InMemoryTokenStore): AuthService {
        val http = PlatformHttp(
            baseUrl = "http://localhost",
            tokenStore = store,
            engine = MockEngine { respond("""{"access_token":"a","refresh_token":"r"}""", HttpStatusCode.OK, JSON) },
        )
        return AuthService(http, store)
    }

    @Test
    fun `successful sign-in signs the store in`() = runTest(dispatcher) {
        val store = InMemoryTokenStore()
        val vm = AuthViewModel(
            provider = object : GoogleIdTokenProvider { override suspend fun getIdToken() = "tok" },
            authService = authService(store),
            deviceId = "dev-1",
        )
        vm.signIn()
        testScheduler.advanceUntilIdle()
        assertTrue(store.isSignedIn.value)
        assertEquals(SignInState.Idle, vm.state.value)
    }

    @Test
    fun `provider failure surfaces an error state`() = runTest(dispatcher) {
        val store = InMemoryTokenStore()
        val vm = AuthViewModel(
            provider = object : GoogleIdTokenProvider { override suspend fun getIdToken(): String = throw RuntimeException("boom") },
            authService = authService(store),
            deviceId = null,
        )
        vm.signIn()
        testScheduler.advanceUntilIdle()
        assertTrue(vm.state.value is SignInState.Error)
    }
}
```

- [ ] **Step 2: Run it, expect FAIL**

Run: `./gradlew :app:testDebugUnitTest --tests "*AuthViewModelTest*"`
Expected: compile FAIL — undefined symbols.

- [ ] **Step 3: Implement GoogleIdTokenProvider.kt**

```kotlin
package com.superin.app

import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential

/** Yields a Google ID token. Behind an interface so [AuthViewModel] is testable
 *  without the Android Credential Manager. */
interface GoogleIdTokenProvider {
    suspend fun getIdToken(): String
}

/** Real implementation. Not unit-tested — Credential Manager is Android framework. */
class CredentialManagerGoogleIdTokenProvider(
    private val context: Context,
    private val serverClientId: String,
) : GoogleIdTokenProvider {
    override suspend fun getIdToken(): String {
        val option = GetGoogleIdOption.Builder()
            .setServerClientId(serverClientId)
            .setFilterByAuthorizedAccounts(false)
            .build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        val result = CredentialManager.create(context).getCredential(context, request)
        return GoogleIdTokenCredential.createFrom(result.credential.data).idToken
    }
}
```

- [ ] **Step 4: Implement AuthViewModel.kt**

```kotlin
package com.superin.app

import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.platform.sdk.AuthService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface SignInState {
    data object Idle : SignInState
    data object Loading : SignInState
    data class Error(val message: String) : SignInState
}

class AuthViewModel(
    private val provider: GoogleIdTokenProvider,
    private val authService: AuthService,
    private val deviceId: String?,
) : ViewModel() {
    private val _state = MutableStateFlow<SignInState>(SignInState.Idle)
    val state: StateFlow<SignInState> = _state.asStateFlow()

    fun signIn() {
        viewModelScope.launch {
            _state.value = SignInState.Loading
            try {
                val idToken = provider.getIdToken()
                authService.signInWithGoogle(idToken, deviceId)
                // On success the token store's isSignedIn flips true, which the
                // app root observes to leave the sign-in screen.
                _state.value = SignInState.Idle
            } catch (e: GetCredentialCancellationException) {
                _state.value = SignInState.Idle   // user dismissed the sheet; not an error
            } catch (e: Exception) {
                _state.value = SignInState.Error(e.message ?: "sign-in failed")
            }
        }
    }
}
```

- [ ] **Step 5: Run tests, expect PASS**

Run: `./gradlew :app:testDebugUnitTest --tests "*AuthViewModelTest*"`
Expected: 2 passing.

- [ ] **Step 6: Commit**

```bash
git add app/src/main/kotlin/com/superin/app/GoogleIdTokenProvider.kt app/src/main/kotlin/com/superin/app/AuthViewModel.kt app/src/test/kotlin/com/superin/app/AuthViewModelTest.kt
git commit -m "feat(auth): google id token provider and sign-in view model"
```

---

### Task 7: SignInScreen (Compose)

**Route this task's implementation through the `kta-compose-developer` agent** — it is `@Composable` UI. The screen renders a "Sign in with Google" button, a progress indicator while `SignInState.Loading`, and an error message on `SignInState.Error`.

**Files:**
- Create: `app/src/main/kotlin/com/superin/app/ui/SignInScreen.kt`
- Strings: add to `app/src/main/res/values/strings.xml` and `values-vi/strings.xml` (this repo ships English + Vietnamese; `check_isolation`/lint won't fail but a missing `values-vi` entry is a real gap): `sign_in_title`, `sign_in_google_button`, `sign_in_error` (a `%1$s` format arg for the message).

**Interfaces:**
- Consumes: `AuthViewModel` (Task 6) and its `state: StateFlow<SignInState>` + `fun signIn()`.
- Produces: `@Composable fun SignInScreen(viewModel: AuthViewModel)`.

- [ ] **Step 1: Implement via kta-compose-developer**

The agent must produce `SignInScreen(viewModel: AuthViewModel)` that:
- collects `viewModel.state` with `collectAsState()`,
- shows a centered column: a title (`stringResource(R.string.sign_in_title)`), a filled button labelled `R.string.sign_in_google_button` whose `onClick` calls `viewModel.signIn()` and is disabled while `state is SignInState.Loading`,
- shows a `CircularProgressIndicator` while `Loading`,
- shows `stringResource(R.string.sign_in_error, state.message)` in `MaterialTheme.colorScheme.error` when `state is SignInState.Error`.
- Follow the repo's existing Compose conventions (see `app/src/main/kotlin/com/superin/app/ui/SettingsScreen.kt` for import/style patterns; `stringResource` for all user text — no hardcoded strings).

Add the three string resources to both `values/strings.xml` and `values-vi/strings.xml`.

- [ ] **Step 2: Compile check**

Run: `./gradlew :app:assembleDebug`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 3: (optional) A view-state test if the agent wrote view-model-level logic**

No new logic beyond `AuthViewModel` (already tested). A screen render test is not required (no instrumented tests in this repo). If the agent introduced any non-trivial mapping, cover it via `kta-unit-test`.

- [ ] **Step 4: Commit**

```bash
git add app/src/main/kotlin/com/superin/app/ui/SignInScreen.kt app/src/main/res/values/strings.xml app/src/main/res/values-vi/strings.xml
git commit -m "feat(auth): sign-in screen"
```

---

### Task 8: Wire-up — app graph, auth gate, sign-out; full gates

Construct the store/service before `PlatformHttp`, gate the UI on `isSignedIn`, add sign-out to Settings, and run every project gate.

**Files:**
- Modify: `app/src/main/kotlin/com/superin/app/SuperinApp.kt`
- Modify: `app/src/main/kotlin/com/superin/app/MainActivity.kt`
- Modify: `app/src/main/kotlin/com/superin/app/ui/SettingsScreen.kt`
- Strings: `settings_sign_out` in both `strings.xml` files.

**Interfaces:**
- Consumes: `EncryptedTokenStore`, `AuthService`, `PlatformHttp(baseUrl, tokenStore)`, `AuthViewModel`, `CredentialManagerGoogleIdTokenProvider`, `SignInScreen`, `BuildConfig.GOOGLE_WEB_CLIENT_ID`.
- Produces: an app that shows `SignInScreen` until signed in, then the existing `Shell`; a sign-out action.

- [ ] **Step 1: Rewrite SuperinApp.kt**

```kotlin
package com.superin.app

import android.app.Application
import com.superin.platform.sdk.AuthService
import com.superin.platform.sdk.EncryptedTokenStore
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.PrefsDeviceIdStore
import com.superin.platform.sdk.TokenStore

class SuperinApp : Application() {
    lateinit var platformContext: PlatformContext
        private set
    lateinit var storeApi: StoreApi
        private set
    lateinit var tokenStore: TokenStore
        private set
    lateinit var authService: AuthService
        private set

    // Kept only to hand the backend the device id ONCE on first sign-in, so it
    // can claim any data created under the old anonymous identity (Ca F). No
    // longer an identity source.
    var deviceId: String? = null
        private set

    override fun onCreate() {
        super.onCreate()
        deviceId = PrefsDeviceIdStore(this).getOrCreate()
        tokenStore = EncryptedTokenStore(this)
        val http = PlatformHttp(BuildConfig.SERVER_BASE_URL, tokenStore)
        authService = AuthService(http, tokenStore)
        platformContext = PlatformContext(http)
        storeApi = StoreApi(http)
    }
}
```

- [ ] **Step 2: Add the auth gate in MainActivity.kt**

Change `onCreate`'s `setContent` and add imports (`collectAsState`, `getValue`, the provider/screen):

```kotlin
        setContent {
            MaterialTheme {
                val signedIn by app.tokenStore.isSignedIn.collectAsState()
                if (signedIn) {
                    Shell(app)
                } else {
                    val authViewModel: AuthViewModel = viewModel {
                        AuthViewModel(
                            provider = CredentialManagerGoogleIdTokenProvider(
                                applicationContext, BuildConfig.GOOGLE_WEB_CLIENT_ID,
                            ),
                            authService = app.authService,
                            deviceId = app.deviceId,
                        )
                    }
                    com.superin.app.ui.SignInScreen(authViewModel)
                }
            }
        }
```

Add `import androidx.compose.runtime.collectAsState` and `import androidx.compose.runtime.getValue` (getValue is already imported).

- [ ] **Step 3: Add sign-out to SettingsScreen.kt**

Give `SettingsScreen` an `onSignOut: () -> Unit` parameter and render a button under the language list:

```kotlin
@Composable
fun SettingsScreen(onSignOut: () -> Unit = {}) {
    // …existing language UI…
    // after the LANGUAGES loop, inside the Column:
    androidx.compose.material3.TextButton(onClick = onSignOut) {
        Text(stringResource(R.string.settings_sign_out))
    }
}
```

In `MainActivity`'s `Shell`, wire the Settings destination:

```kotlin
                composable("settings") {
                    val scope = androidx.compose.runtime.rememberCoroutineScope()
                    SettingsScreen(onSignOut = { scope.launch { app.authService.logout() } })
                }
```

Add `import kotlinx.coroutines.launch` to `MainActivity.kt`.

- [ ] **Step 4: Add the sign-out string**

Add `<string name="settings_sign_out">Sign out</string>` (and the Vietnamese `Đăng xuất`) to both strings files.

- [ ] **Step 5: Run every gate**

```bash
./gradlew :app:assembleDebug :app:testDebugUnitTest :platform-sdk:testDebugUnitTest :apps-todo-ui:testDebugUnitTest
uv run pytest -q
uv run python tools/lint/check_isolation.py            # exit 0
uv run python tools/codegen/generate.py && git add -A && git diff --cached --exit-code   # zero drift
```
Reset staging after the drift check. Expected: all green, isolation exit 0, no drift.

- [ ] **Step 6: Commit**

```bash
git add app/src/main/kotlin/com/superin/app/SuperinApp.kt app/src/main/kotlin/com/superin/app/MainActivity.kt app/src/main/kotlin/com/superin/app/ui/SettingsScreen.kt app/src/main/res/values/strings.xml app/src/main/res/values-vi/strings.xml
git commit -m "feat(auth): auth gate, app wiring, and sign-out"
```

---

## Notes for the executor

- **kta division:** only Task 7 (`SignInScreen`) goes through the `kta-compose-developer` agent. Everything else is non-UI Kotlin/Python — written directly, tested with `kta-unit-test`/pytest, and every Kotlin diff reviewed with `kta-code-review`.
- **Ktor `markAsRefreshTokenRequest` / `bearer` imports** live under `io.ktor.client.plugins.auth[.providers]`; the exact subpackage is version-specific — resolve against Ktor 3.0.3 rather than guessing, they exist.
- **The refresh MockEngine 401 must carry `WWW-Authenticate: Bearer`** (Task 4 tests do) — that is the challenge Task 1 makes the real backend send, and the trigger Ktor's `bearer` provider needs.
- **Do not** re-add `X-Device-Id` to `defaultRequest`; it rides only the sign-in call (Task 5), for the one-time claim.
- **Release SHA-1 and test users** are Google-console follow-ups outside this plan (see spec).
