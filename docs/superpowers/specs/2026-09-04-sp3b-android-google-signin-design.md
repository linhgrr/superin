# Sub-project 3b: Android Google Sign-In Client — Design

**Status:** approved for planning (2026-09-04)

**Goal:** Give the superin Android app real user identity via Google Sign-In
(Credential Manager), replacing the provisional `X-Device-Id` identity, so every
backend call carries a verified JWT Bearer access token and refreshes it
automatically on expiry. Auth only — billing/premium client UI is deferred.

**Consumes:** the SP3a auth backend — `POST /v1/auth/google`, `POST /v1/auth/refresh`,
`POST /v1/auth/logout`, and the generated DTOs (`GoogleSignInIn`, `TokenPair`,
`RefreshIn`) already present under
`platform/android/sdk/.../generated/`. This is the client half of §5 of
`docs/superpowers/specs/2026-09-02-superin-platform-design.md`.

**Google Cloud (already provisioned, 2026-09-04):** project `superin-507610`,
consent screen External/Testing. The **Web/server** OAuth client id is the value
the app uses as `serverClientId` and the backend verifies as the token `aud`; it
lives in `local.properties` as `SUPERIN_GOOGLE_WEB_CLIENT_ID` (Android) and in
backend `.env` as `SUPERIN_GOOGLE_CLIENT_ID`. An **Android** OAuth client
(package `com.superin.app`, debug SHA-1) exists so Credential Manager works.
Follow-ups outside this sub-project: a release-keystore SHA-1 before shipping,
and test users / consent publish for non-owner testers.

## Global Constraints

Copied verbatim from `AGENTS.md` and the repo; every task inherits these.

- **Toolchain, fixed — do not bump:** Kotlin 2.1.0, AGP 8.7.3, Gradle 8.10.2,
  compileSdk 35, **minSdk 26**, JVM 17.
- **Version catalog only.** No version literals in `*.gradle.kts`; declare every
  dependency and version in `gradle/libs.versions.toml`.
- **Kotlin work routes through kta-\* tooling:** `kta-compose-developer` (agent)
  for `@Composable`/screen code, `kta-unit-test` for Kotlin tests,
  `kta-code-review` for any Kotlin diff. `kta-compose-developer` **refuses**
  network/secret/domain code — so only the sign-in screen(s) go through it; the
  token store, HTTP/auth wiring, auth service, and the Credential Manager wrapper
  are written directly and gated by `kta-unit-test` + `kta-code-review`.
- **Generated DTOs are source of truth.** Never hand-edit
  `.../generated/*.kt`; regenerate via `uv run python tools/codegen/generate.py`.
  This sub-project writes NO new DTOs (the three auth DTOs already exist).
- **Plugin isolation** (`tools/lint/check_isolation.py`) stays green: plugins
  still reach the network only through the platform `PlatformHttp`, never a new
  `HttpClient`.
- **Tests are JVM unit tests** (`src/test/kotlin`, `testDebugUnitTest`), JUnit 4
  + `kotlinx-coroutines-test` + `ktor-client-mock`. No instrumented/Robolectric
  tests. The established pattern is a **real** `PlatformHttp` over a `MockEngine`.
- **Never trust the client for identity.** The client holds and presents tokens;
  the backend remains the sole authority on who the user is and what they may do.

## Non-Goals (this sub-project)

- No billing/premium/entitlement UI (tier display, upgrade flow, `/v1/billing/verify`).
- No username/password or any non-Google provider (MVP is Google-only).
- No account-management UI beyond sign-in and sign-out.
- No release signing config / Play upload; no instrumented tests.

## Binding Decisions

1. **One chokepoint.** All identity/authorization plumbing lives in the single
   `PlatformHttp` every screen and plugin already routes through
   (`platform/android/sdk/.../PlatformHttp.kt`). Removing the `deviceId`
   constructor arg and installing bearer auth there covers the whole app.
2. **Bearer + refresh via Ktor's first-party `Auth { bearer { } }` plugin**
   (`ktor-client-auth`), not a hand-rolled 401 interceptor. `loadTokens` reads the
   store, `sendWithoutRequest { true }` attaches proactively, `refreshTokens`
   calls `/v1/auth/refresh` (single-flight, built in) on 401 and persists the new
   pair. Rationale: the framework already solves single-flight refresh + retry —
   the part most easily gotten wrong.
3. **Tokens at rest are encrypted:** `EncryptedSharedPreferences`
   (`androidx.security:security-crypto`). Works at minSdk 26. *(ponytail ceiling:
   security-crypto is deprecated upstream; acceptable for MVP — swap to a
   Tink/DataStore store if it is removed from the pinned stack.)*
4. **Identity gate at the app root.** `MainActivity` shows `SignInScreen` when
   there is no token and the `Shell` otherwise, driven by an auth state the token
   store exposes. A failed refresh (reuse/expired) clears the store, which flips
   the gate back to `SignInScreen` — no crash loop, no stale session.
5. **Device-data claim (Ca F) is best-effort and one-time.** The `POST
   /v1/auth/google` request carries the current `X-Device-Id` (from the existing
   `PrefsDeviceIdStore`) so the backend can claim any anonymous data created under
   the old device identity. `X-Device-Id` is otherwise no longer sent and is never
   an identity source.

## Architecture & Components

### platform-sdk (`platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/`)

- **`TokenStore` (interface) + `EncryptedTokenStore`.** Persists/clears the
  `access`+`refresh` pair in `EncryptedSharedPreferences`; exposes a
  `StateFlow<Boolean>` (`isSignedIn`) that the app root observes. Non-UI.
- **`PlatformHttp` (modified).** Drop the `deviceId` constructor param and the
  `X-Device-Id` line in `defaultRequest`. Add a `TokenStore` constructor
  dependency. Install `Auth { bearer { … } }`:
  - `loadTokens { store.load()?.let { BearerTokens(it.access, it.refresh) } }`
  - `sendWithoutRequest { true }`
  - `refreshTokens { … }`: call `/v1/auth/refresh` with the stored refresh token
    using the plugin-provided non-recursing client; on success persist and return
    the new `BearerTokens`; on failure clear the store and return `null` (the
    original 401 then propagates as the existing `ApiException`).
  Keep `expectSuccess`, the `PlatformJson` content negotiation, and the existing
  `HttpResponseValidator` → typed `ApiException` path unchanged. Engine stays
  injectable for `MockEngine` tests.
- **`AuthService`.** Thin client over the auth endpoints using the generated
  DTOs: `signInWithGoogle(idToken, deviceId?)` → `POST /v1/auth/google`
  (`GoogleSignInIn`, optional `X-Device-Id`) → persist `TokenPair`;
  `logout()` → `POST /v1/auth/logout` then clear the store. Non-UI. The refresh
  call itself is owned by the `Auth` plugin block (decision 2), not duplicated
  here.

### app (`app/src/main/kotlin/com/superin/app/`)

- **`GoogleIdTokenProvider`.** Wraps `androidx.credentials.CredentialManager` +
  `GetGoogleIdOption` (`serverClientId = BuildConfig.SUPERIN_GOOGLE_WEB_CLIENT_ID`,
  `filterByAuthorizedAccounts = false`) to return a Google ID token, behind an
  interface so JVM tests fake it. Non-UI (Android APIs).
- **`SignInScreen` + `AuthViewModel`** (Compose, via `kta-compose-developer`).
  A single "Sign in with Google" action; shows progress and a friendly message on
  cancellation / no-credential / network error. `AuthViewModel` calls
  `GoogleIdTokenProvider` then `AuthService.signInWithGoogle`.
- **`SuperinApp` (modified).** Construct `EncryptedTokenStore` and `AuthService`
  **before** `PlatformHttp`, then build `PlatformHttp` with the store (no
  `deviceId`). Keep `PrefsDeviceIdStore` solely to supply the one-time claim
  header. Expose the new singletons as the existing `lateinit` fields do.
- **`MainActivity` (modified).** Observe `TokenStore.isSignedIn`: false →
  `SignInScreen`; true → the existing `Shell`. Provide a sign-out action (e.g. in
  `SettingsScreen`) that calls `AuthService.logout()`.

### Build

- `gradle/libs.versions.toml`: add `androidx.credentials`,
  `androidx-credentials-play-services-auth`, `googleid`
  (`com.google.android.libraries.identity.googleid`), and `ktor-client-auth`
  (same Ktor version as the existing catalog entry). Wire the credentials libs
  and BuildConfig field in `:app`; add `ktor-client-auth` to `:platform-sdk`.
- `app/build.gradle.kts`: read `SUPERIN_GOOGLE_WEB_CLIENT_ID` from
  `local.properties` into a `buildConfigField` (`buildConfig = true` is already
  set for `SERVER_BASE_URL`). Empty/missing → empty string, so a fresh clone
  still builds; sign-in fails clearly at runtime if unset.

## Data Flow

1. Launch → `MainActivity` observes `TokenStore.isSignedIn`. No token →
   `SignInScreen`.
2. Tap "Sign in with Google" → `GoogleIdTokenProvider` → Google ID token.
3. `AuthService.signInWithGoogle(idToken, deviceId)` → `POST /v1/auth/google`
   (+ `X-Device-Id`) → `TokenPair`. Persist. `isSignedIn` flips true → `Shell`.
4. Every `PlatformHttp` call now carries `Authorization: Bearer <access>`.
5. On a `401`, the `Auth` plugin calls `refreshTokens` → `POST /v1/auth/refresh`
   → new `TokenPair` persisted, the original request retried (single-flight).
6. Refresh fails (`token_reuse_detected` / expired) → store cleared →
   `isSignedIn` false → `SignInScreen`.
7. Sign out → `POST /v1/auth/logout` → store cleared → `SignInScreen`.

## Error Handling

- **Refresh failure** clears the session and returns to sign-in; never loops.
- **Credential Manager cancellation / no-credential / network** surface as a
  message on `SignInScreen`; not a crash. Distinguish user-cancel (silent, stay
  on screen) from real errors (show message).
- **Backend domain errors** keep flowing through the existing
  `ApiException`/`ErrorMessages` path unchanged.
- **Unset `SUPERIN_GOOGLE_WEB_CLIENT_ID`** → sign-in shows a clear
  "auth not configured" message rather than a raw exception.

## Security

- Tokens live only in `EncryptedSharedPreferences`; the refresh token is never
  logged and never leaves the device except to `/v1/auth/refresh`.
- The client never asserts identity — it presents a token the backend verifies.
- `X-Device-Id` no longer authenticates anything (backend already ignores it for
  identity); it rides the sign-in call only for the one-time claim.
- Google ID token is verified server-side (SP3a); the client does not trust it.

## Testing (JVM, MockEngine)

- `EncryptedTokenStore`: save → load round-trip; clear; `isSignedIn` transitions.
  (Uses a fake/in-memory `TokenStore` where `EncryptedSharedPreferences` needs a
  `Context`; the encryption itself is Android-framework and not unit-tested.)
- `PlatformHttp` bearer: a request carries `Authorization: Bearer <access>`
  (rewrite the existing `PlatformHttpTest` X-Device-Id test to this).
- `PlatformHttp` refresh-on-401: `MockEngine` returns `401` then `200`; assert
  `/v1/auth/refresh` was called exactly once, tokens updated, original request
  retried and succeeded.
- Refresh failure: `MockEngine` returns `401` on the request and `401`
  (`token_reuse_detected`) on refresh → store cleared, `isSignedIn` false, the
  `ApiException` propagates.
- `AuthService`: `signInWithGoogle` posts `GoogleSignInIn` (+ `X-Device-Id`) and
  persists the returned `TokenPair`; `logout` posts and clears.
- `GoogleIdTokenProvider` is behind an interface so `AuthViewModel` tests fake it;
  the real Credential Manager call is not unit-tested (Android framework).
- `SignInScreen`/`AuthViewModel` state tests via `kta-unit-test`.
- Update the three `platformHttp(...)` test factories that pass
  `deviceId = "test-device-id"` to the new constructor shape.

## Follow-ups (tracked, not this sub-project)

- Release-keystore SHA-1 as a second Android OAuth client before shipping.
- Test users / consent publish for non-owner testers.
- Billing/premium client UI (a later sub-project) — the `EntitlementOut` DTO and
  `/v1/billing/verify` already exist server-side.
- Wiring `consume_ai_quota` into the not-yet-mounted `/v1/chat` SSE route (server
  side, flagged in the SP3a plan).
