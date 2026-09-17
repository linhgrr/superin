# Billing (real Play) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the billing stub with real Google Play subscription billing — server-side Play Developer API verification, an RTDN webhook keeping `premium_until` correct, and a real Play Billing Library client — without weakening the entitlement model.

**Architecture:** Additive on the server (the `PlayVerifier` seam gains a real `GooglePlayVerifier`; `/v1/billing/verify` is unchanged externally; a new `/v1/billing/rtdn` handles lifecycle). The client `BillingClient` seam gains a `PurchaseOutcome` signal (so cancel doesn't lock the paywall) and learns its `user_id`. One `Entitlement` doc per user (`premium_until`) stays the whole state machine; every RTDN re-verifies against Google.

**Tech Stack:** FastAPI + Beanie/MongoDB, `google-auth` + `httpx` (async, no `google-api-python-client`), Kotlin/Compose + Play Billing Library (`com.android.billingclient:billing-ktx`), Cloudflare tunnel + MongoDB Atlas for deploy.

**Spec:** `docs/superpowers/specs/2026-09-16-billing-real-play-design.md`

## Global Constraints

- Versions fixed (AGENTS.md): Kotlin 2.4.10, AGP 9.4.0, Gradle 9.7.1, `minSdk 26`, `compileSdk/targetSdk 37`, `jvmTarget 17` on JDK 21. Dependency versions live in `gradle/libs.versions.toml`, never a literal in a `build.gradle.kts`.
- Errors: raise `AppError`, never `HTTPException`. Platform error codes live in `PLATFORM_ERROR_CODES` (`server/errors.py`) and are mapped 1:1 by the SDK's `toUserMessage` (pinned by `server/tests/test_error_codes.py`). The backend never returns prose.
- User-visible strings are resources: `values/` English, `values-vi/` Vietnamese. Model-facing text (tool/schema/log) is English literals. No literal in `Text(`.
- Never hand-edit `generated/`; run `uv run python tools/codegen/generate.py`. New server routes that must not emit client DTOs use `include_in_schema=False`.
- Every screen is a `<X>Route` (integration) + `<X>Screen` (pure state fn) pair; never pass a ViewModel into a Screen. Kotlin work routes through `kta-*` skills; Kotlin tests through `kta-unit-test`.
- Conventional commits. The four PR gates before pushing: `uv run pytest -v`; `uv run python tools/lint/check_isolation.py`; `uv run python tools/lint/check_composable_strings.py`; `./gradlew :app:assembleDebug :app:testDebugUnitTest :platform-sdk:testDebugUnitTest :apps-todo-ui:testDebugUnitTest`. Run `./gradlew ktlintFormat` + `uv run ruff format` before committing.
- **Local gate env** (this machine): `export JAVA_HOME="/c/Program Files/Amazon Corretto/jdk21.0.2_13"` before Gradle (default JAVA_HOME is JDK 17 and Robolectric SDK 36 needs 21); MongoDB via `docker run -d --name superin-test-mongo -p 27017:27017 mongo:7` before pytest.
- Product id is `premium_monthly`. Entitlement is `premium_until` only; `premium_active(now) = premium_until is not None and premium_until > now`.

---

## Part A — Server (pytest; independently shippable)

### Task 1: Billing config + boot guard

**Files:**
- Modify: `server/config.py` (Settings)
- Test: `server/tests/test_billing_config.py` (create)

**Interfaces:**
- Produces: `Settings.google_play_package_name: str`, `Settings.google_play_service_account_file: str | None`, `Settings.premium_product_id: str`, `Settings.billing_rtdn_audience: str | None`, `Settings.billing_rtdn_service_account_email: str | None`, and a module function `assert_billing_config(settings) -> None` raising `RuntimeError` when `billing_stub_enabled and google_play_service_account_file` are both set.

- [ ] **Step 1: Write the failing test**

```python
# server/tests/test_billing_config.py
import pytest
from server.config import Settings, assert_billing_config

def test_defaults():
    s = Settings()
    assert s.premium_product_id == "premium_monthly"
    assert s.google_play_package_name == "com.superin.app"
    assert s.google_play_service_account_file is None

def test_stub_and_real_together_is_refused():
    s = Settings(billing_stub_enabled=True, google_play_service_account_file="/x.json")
    with pytest.raises(RuntimeError):
        assert_billing_config(s)

def test_stub_only_ok():
    assert_billing_config(Settings(billing_stub_enabled=True)) is None
```

- [ ] **Step 2: Run test to verify it fails**

Run: `uv run pytest server/tests/test_billing_config.py -v`
Expected: FAIL (`ImportError: cannot import name 'assert_billing_config'`).

- [ ] **Step 3: Write minimal implementation**

Add to `server/config.py` (in `Settings`, near `billing_stub_enabled`):

```python
    google_play_package_name: str = "com.superin.app"
    google_play_service_account_file: str | None = None
    premium_product_id: str = "premium_monthly"
    billing_rtdn_audience: str | None = None
    billing_rtdn_service_account_email: str | None = None
```

At module level:

```python
def assert_billing_config(settings: "Settings") -> None:
    if settings.billing_stub_enabled and settings.google_play_service_account_file:
        raise RuntimeError(
            "billing_stub_enabled and google_play_service_account_file are mutually "
            "exclusive: the stub would grant free premium in prod"
        )
```

- [ ] **Step 4: Run test to verify it passes**

Run: `uv run pytest server/tests/test_billing_config.py -v` — Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add server/config.py server/tests/test_billing_config.py
git commit -m "feat(billing): real-Play config settings and stub/SA boot guard"
```

---

### Task 2: Register the two new platform error codes

**Files:**
- Modify: `server/errors.py` (`PLATFORM_ERROR_CODES`)
- Modify: `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ErrorMessages.kt`
- Modify: `platform/android/sdk/src/main/res/values/strings.xml`, `.../values-vi/strings.xml`
- Test: `server/tests/test_error_codes.py` (already pins the set — will fail until registered), `platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ErrorMessagesTest.kt`

**Interfaces:**
- Produces: platform codes `purchase_verification_failed`, `purchase_account_mismatch` (in addition to existing `purchase_already_claimed`, `billing_disabled`, `service_unavailable`, `unauthorized`).

- [ ] **Step 1: Write the failing test**

Add to `server/tests/test_error_codes.py` (or confirm the existing whole-set assertion):

```python
def test_billing_codes_registered():
    from server.errors import PLATFORM_ERROR_CODES
    assert {"purchase_verification_failed", "purchase_account_mismatch"} <= PLATFORM_ERROR_CODES
```

And in `ErrorMessagesTest.kt`:

```kotlin
@Test
fun `billing codes map to user messages`() {
    assertNotNull(toUserMessage(ApiError("purchase_verification_failed")))
    assertNotNull(toUserMessage(ApiError("purchase_account_mismatch")))
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `uv run pytest server/tests/test_error_codes.py -v` — Expected: FAIL (codes missing).

- [ ] **Step 3: Write minimal implementation**

Add the two codes to `PLATFORM_ERROR_CODES` in `server/errors.py`. Add mappings in `ErrorMessages.kt` (`toUserMessage` when/switch) pointing at two new string resources `error_purchase_verification_failed`, `error_purchase_account_mismatch`; add those strings to both `values/strings.xml` (English) and `values-vi/strings.xml` (Vietnamese), e.g. English "This purchase could not be verified." / "This purchase belongs to a different account." and their Vietnamese equivalents with full diacritics.

- [ ] **Step 4: Run tests to verify they pass**

Run: `uv run pytest server/tests/test_error_codes.py -v` and (JDK 21) `./gradlew :platform-sdk:testDebugUnitTest --tests '*ErrorMessagesTest'` — Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add server/errors.py platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ErrorMessages.kt platform/android/sdk/src/main/res/values/strings.xml platform/android/sdk/src/main/res/values-vi/strings.xml server/tests/test_error_codes.py platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ErrorMessagesTest.kt
git commit -m "feat(billing): register purchase_verification_failed and purchase_account_mismatch"
```

---

### Task 3: Reshape `VerifiedSubscription` + `PlayVerifier` + `StubPlayVerifier`

**Files:**
- Modify: `server/billing.py`
- Test: `server/tests/test_billing.py`

**Interfaces:**
- Produces: `VerifiedSubscription(product_id, state, expiry_time, linked_purchase_token, obfuscated_account_id, acknowledged: bool)`; `PlayVerifier.verify(token) -> VerifiedSubscription`; `PlayVerifier.acknowledge(product_id, purchase_token) -> None`; `StubPlayVerifier` returning `state="SUBSCRIPTION_STATE_ACTIVE"`, `acknowledged=False`, product `premium_monthly`.

- [ ] **Step 1: Write the failing test**

```python
# add to server/tests/test_billing.py
async def test_stub_verifier_shape():
    from server.billing import StubPlayVerifier
    v = StubPlayVerifier()
    sub = await v.verify("tok")
    assert sub.product_id == "premium_monthly"
    assert sub.state == "SUBSCRIPTION_STATE_ACTIVE"
    assert sub.acknowledged is False
    await v.acknowledge("premium_monthly", "tok")  # takes product_id now
```

- [ ] **Step 2: Run test to verify it fails**

Run: `uv run pytest server/tests/test_billing.py::test_stub_verifier_shape -v` — Expected: FAIL (`acknowledged` missing / `acknowledge()` arity).

- [ ] **Step 3: Write minimal implementation**

In `server/billing.py`: add `acknowledged: bool` to `VerifiedSubscription`; change the Protocol and `StubPlayVerifier.acknowledge` to `acknowledge(self, product_id: str, purchase_token: str)`; set `StubPlayVerifier.verify` `state="SUBSCRIPTION_STATE_ACTIVE"`, `acknowledged=False`. Update `apply_purchase`'s existing `verifier.acknowledge(purchase_token)` call to `verifier.acknowledge(sub.product_id, purchase_token)` (full owner logic lands in Task 4).

- [ ] **Step 4: Run test to verify it passes**

Run: `uv run pytest server/tests/test_billing.py -v` — Expected: PASS (existing billing tests still green).

- [ ] **Step 5: Commit**

```bash
git add server/billing.py server/tests/test_billing.py
git commit -m "refactor(billing): PlayVerifier carries acknowledged and ack takes product_id"
```

---

### Task 4: `apply_purchase` — validate product/expiry + owner binding

**Files:**
- Modify: `server/billing.py` (`apply_purchase`)
- Test: `server/tests/test_billing.py`

**Interfaces:**
- Consumes: `VerifiedSubscription` (Task 3), `Settings.premium_product_id` (Task 1), `ensure_account_active`/`ensure_account_exists` (`server/account_state.py`), `User` (`server/models.py`).
- Produces: `apply_purchase(user_id, purchase_token, verifier, *, settings) -> Entitlement` with the validation + owner rules from the spec.

- [ ] **Step 1: Write the failing test**

```python
# server/tests/test_billing.py — uses a fake verifier
from datetime import timedelta
from server.billing import apply_purchase, VerifiedSubscription
from server.sdk import utc_now

class FakeVerifier:
    def __init__(self, sub): self.sub = sub; self.acked = []
    async def verify(self, token): return self.sub
    async def acknowledge(self, product_id, token): self.acked.append((product_id, token))

def _sub(**kw):
    d = dict(product_id="premium_monthly", state="SUBSCRIPTION_STATE_ACTIVE",
             expiry_time=utc_now()+timedelta(days=30), linked_purchase_token=None,
             obfuscated_account_id=None, acknowledged=False)
    d.update(kw); return VerifiedSubscription(**d)

async def test_wrong_product_refused(core_db, settings):
    v = FakeVerifier(_sub(product_id="other"))
    with pytest.raises(AppError) as e:
        await apply_purchase(user_id="u1", purchase_token="t", verifier=v, settings=settings)
    assert e.value.code == "purchase_verification_failed"

async def test_expired_token_refused_no_write(core_db, settings):
    v = FakeVerifier(_sub(expiry_time=utc_now()-timedelta(days=1)))
    with pytest.raises(AppError):
        await apply_purchase(user_id="u1", purchase_token="t", verifier=v, settings=settings)

async def test_obfuscated_mismatch_with_live_owner_403(core_db, settings):
    # u2 exists; token says it belongs to u2 but caller is u1
    await User(google_sub="g2").insert()  # -> gives an id; store as u2
    ...
```

(The `core_db`/`settings` fixtures already exist or are added to `conftest.py`; the `User` insert helper mirrors `test_account_deletion.py`.)

- [ ] **Step 2: Run tests to verify they fail**

Run: `uv run pytest server/tests/test_billing.py -k apply_purchase -v` — Expected: FAIL.

- [ ] **Step 3: Write minimal implementation**

Rewrite `apply_purchase` per spec §apply_purchase:

```python
async def apply_purchase(*, user_id, purchase_token, verifier, settings) -> Entitlement:
    sub = await verifier.verify(purchase_token)  # 402/503 on rejection
    if sub.product_id != settings.premium_product_id:
        raise AppError("purchase_verification_failed", status_code=402)
    if sub.expiry_time <= _utcnow():
        raise AppError("purchase_verification_failed", status_code=402)
    owner = user_id
    other = sub.obfuscated_account_id
    if other and other != user_id:
        if await User.get(PydanticObjectId(other)) is None:
            pass  # deleted owner -> token treated as unbound; first-poster rule below
        else:
            raise AppError("purchase_account_mismatch", status_code=403)
    await ensure_account_active(owner)
    collection = Entitlement.get_motor_collection()
    try:
        raw = await collection.find_one_and_update(
            {"user_id": owner},
            {"$set": {"purchase_token": purchase_token, "premium_until": sub.expiry_time,
                      "updated_at": _utcnow()}, "$setOnInsert": {"user_id": owner}},
            upsert=True, return_document=ReturnDocument.AFTER)
    except DuplicateKeyError as error:
        raise AppError("purchase_already_claimed", status_code=409) from error
    try:
        await ensure_account_active(owner)
    except AppError:
        await collection.delete_many({"user_id": owner}); raise
    if not sub.acknowledged:
        await verifier.acknowledge(sub.product_id, purchase_token)
    return Entitlement.model_validate(raw)
```

- [ ] **Step 4: Run tests to verify they pass**

Run: `uv run pytest server/tests/test_billing.py -v` — Expected: PASS. Update the `billing_routes` call site to keyword args (compile check) — `apply_purchase(user_id=..., purchase_token=..., verifier=..., settings=request.app.state.settings)`.

- [ ] **Step 5: Commit**

```bash
git add server/billing.py server/tests/test_billing.py server/billing_routes.py
git commit -m "feat(billing): validate product/expiry and bind purchase to its Play account"
```

---

### Task 5: `GooglePlayVerifier` (google-auth + httpx)

**Files:**
- Modify: `server/billing.py` (add `GooglePlayVerifier`, response parse model)
- Test: `server/tests/test_billing.py`

**Interfaces:**
- Consumes: `Settings` (Task 1).
- Produces: `GooglePlayVerifier(settings, http: httpx.AsyncClient, credentials)` implementing `PlayVerifier`; a module `_parse_subscription(json_body) -> VerifiedSubscription`.

- [ ] **Step 1: Write the failing test** (httpx MockTransport — no network)

```python
async def test_google_verifier_maps_and_errors():
    import httpx
    from server.billing import GooglePlayVerifier
    body = {"subscriptionState": "SUBSCRIPTION_STATE_ACTIVE",
            "acknowledgementState": "ACKNOWLEDGEMENT_STATE_PENDING",
            "linkedPurchaseToken": None,
            "externalAccountIdentifiers": {"obfuscatedExternalAccountId": "u1"},
            "lineItems": [{"productId": "premium_monthly", "expiryTime": "2026-10-11T00:00:00Z"}]}
    def handler(req):
        if req.url.path.endswith("/tokens/good"): return httpx.Response(200, json=body)
        if req.url.path.endswith("/tokens/gone"): return httpx.Response(404, json={})
        return httpx.Response(403, json={})
    client = httpx.AsyncClient(transport=httpx.MockTransport(handler))
    v = GooglePlayVerifier(settings=..., http=client, token_provider=lambda: "fake")
    sub = await v.verify("good")
    assert sub.product_id == "premium_monthly" and sub.acknowledged is False
    with pytest.raises(AppError) as e1: await v.verify("gone")
    assert e1.value.status_code == 402
    with pytest.raises(AppError) as e2: await v.verify("denied")
    assert e2.value.status_code == 503  # 403 -> retryable, not mass-refund
```

- [ ] **Step 2: Run test to verify it fails**

Run: `uv run pytest server/tests/test_billing.py -k google_verifier -v` — Expected: FAIL.

- [ ] **Step 3: Write minimal implementation**

Add a pydantic parse model (optional `expiryTime`/`acknowledgementState`) and `GooglePlayVerifier`. Token via `google.oauth2.service_account.Credentials.from_service_account_file(..., scopes=["https://www.googleapis.com/auth/androidpublisher"])`, refreshed with `google.auth.transport.requests.Request()` in `run_in_threadpool`. `verify` GETs `f"https://androidpublisher.googleapis.com/androidpublisher/v3/applications/{pkg}/purchases/subscriptionsv2/tokens/{token}"`; map status: `{400,404,410}`→402, `{401,403,429}`/5xx/`httpx.TimeoutException`→503 (log the body's reason). `acknowledge` POSTs the acknowledge URL; catch+log, never raise.

- [ ] **Step 4: Run test to verify it passes**

Run: `uv run pytest server/tests/test_billing.py -v` — Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add server/billing.py server/tests/test_billing.py
git commit -m "feat(billing): GooglePlayVerifier over google-auth + httpx with safe error mapping"
```

---

### Task 6: Verifier selection at startup + `/verify` uses it

**Files:**
- Modify: `server/main.py` (build `app.state.play_verifier`, call `assert_billing_config`)
- Modify: `server/billing_routes.py` (read verifier off `request.app.state`)
- Test: `server/tests/test_billing.py` (selection), existing `/verify` tests

**Interfaces:**
- Produces: `request.app.state.play_verifier: PlayVerifier | None`; `/v1/billing/verify` uses it and 503 `billing_disabled` when `None`.

- [ ] **Step 1: Write the failing test**

```python
async def test_verify_uses_app_state_verifier(client, monkeypatch):
    # inject a fake verifier onto app.state; POST /v1/billing/verify grants
    ...
```

- [ ] **Step 2: Run test** — Expected: FAIL.
- [ ] **Step 3: Implement** — in `create_app` lifespan: `assert_billing_config(settings)`, then set `app.state.play_verifier = StubPlayVerifier() if settings.billing_stub_enabled else (GooglePlayVerifier(...) if settings.google_play_service_account_file else None)`. In `verify_purchase`, `verifier = request.app.state.play_verifier; if verifier is None: raise AppError("billing_disabled", 503)`.
- [ ] **Step 4: Run test** — Expected: PASS. Existing default-false gate test stays green.
- [ ] **Step 5: Commit**

```bash
git add server/main.py server/billing_routes.py server/tests/test_billing.py
git commit -m "feat(billing): select PlayVerifier from config at startup"
```

---

### Task 7: RTDN webhook `POST /v1/billing/rtdn`

**Files:**
- Create: `server/billing_rtdn.py`
- Modify: `server/main.py` (mount router)
- Test: `server/tests/test_billing_rtdn.py` (create)

**Interfaces:**
- Consumes: `app.state.play_verifier`, `Settings.billing_rtdn_*`, `apply_purchase` (Task 4), `ensure_account_exists`.
- Produces: router at `/v1/billing/rtdn`, `include_in_schema=False`; a `verify_push_token(auth_header, settings) -> None` raising `AppError("unauthorized", 401)`.

- [ ] **Step 1: Write the failing test**

```python
# server/tests/test_billing_rtdn.py
async def test_rtdn_unknown_token_grants_owner(client, monkeypatch):
    # fake OIDC verify to pass; fake verifier returns obfuscated_account_id=<real user>
    # POST a subscriptionNotification for an unbound token -> Entitlement created + acked
    ...
async def test_rtdn_rejects_bad_oidc(client):
    resp = await client.post("/v1/billing/rtdn", json={...})  # no/invalid auth
    assert resp.status_code == 401
async def test_rtdn_wrong_package_ignored(client, monkeypatch): ...
async def test_rtdn_refund_without_revoke_keeps_access(client, monkeypatch): ...
```

- [ ] **Step 2: Run tests** — Expected: FAIL.
- [ ] **Step 3: Implement** per spec §RTDN: `verify_push_token` uses `google.oauth2.id_token.verify_oauth2_token` in `run_in_threadpool`, checks audience==`billing_rtdn_audience`, `email==billing_rtdn_service_account_email`, `email_verified`, issuer in the two forms; refuse all if either setting is empty. Handler: base64-decode `message.data`, check `packageName`, resolve owner (Entitlement-by-token → `verify`'s `obfuscated_account_id` → `linkedPurchaseToken`'s doc), `ensure_account_exists(owner)` + `apply_purchase(...)`; unknown kinds/no-owner → 200. Mount `include_in_schema=False`.
- [ ] **Step 4: Run tests** — Expected: PASS. Run `uv run python tools/codegen/generate.py` then `git status --porcelain` clean (no new DTO drift).
- [ ] **Step 5: Commit**

```bash
git add server/billing_rtdn.py server/main.py server/tests/test_billing_rtdn.py
git commit -m "feat(billing): RTDN webhook re-verifies and grants on the Play-reported owner"
```

---

### Task 8: Account deletion cancels the subscription

**Files:**
- Modify: `server/account.py` (deletion flow)
- Test: `server/tests/test_account_deletion.py`

**Interfaces:**
- Consumes: `app.state.play_verifier` (needs a `cancel(product_id, token)` capability — extend `PlayVerifier` with an optional `cancel`, or add a small `cancel_subscription(settings, token)` helper in `server/billing.py`; the stub's is a no-op).
- Produces: deletion calls `cancel_subscription` before dropping the Entitlement when `purchase_token` is set; failure is logged, not fatal.

- [ ] **Step 1: Write the failing test**

```python
async def test_deletion_cancels_active_subscription(client, monkeypatch):
    calls = []
    # patch cancel_subscription to record; seed Entitlement with a purchase_token
    # DELETE /v1/account -> 204 and cancel called once with that token
    ...
```

- [ ] **Step 2: Run test** — Expected: FAIL.
- [ ] **Step 3: Implement** `cancel_subscription` in `server/billing.py` (POST `.../purchases/subscriptions/{product_id}/tokens/{token}:cancel`; stub/no-SA → no-op), and call it in the deletion path before the Entitlement rows are swept, wrapped in try/except-log.
- [ ] **Step 4: Run test** — Expected: PASS; full `test_account_deletion.py` green.
- [ ] **Step 5: Commit**

```bash
git add server/billing.py server/account.py server/tests/test_account_deletion.py
git commit -m "feat(billing): cancel the Play subscription when an account is deleted"
```

---

### Task 9: Return `user_id` in `TokenPair`

**Files:**
- Modify: the sign-in + refresh token issuance (`server/auth/service.py` / wherever `TokenPair` is built) to include `user_id`
- Modify: the codegen source so generated `TokenPair.kt` gains `userId`; run codegen
- Modify: `platform/android/sdk/.../TokenStore.kt` (+ `EncryptedTokenStore`) to persist/expose `userId`
- Test: `server/tests/test_auth_*` (user_id present in response), `platform-sdk` `InMemoryTokenStoreTest`

**Interfaces:**
- Produces: `/v1/auth/*` responses carry `user_id`; `TokenStore.snapshot()`/load exposes `userId: String`.

- [ ] **Step 1: Write the failing test** — server asserts `user_id` in the sign-in/refresh JSON; SDK asserts the store round-trips `userId`.
- [ ] **Step 2: Run** — Expected: FAIL.
- [ ] **Step 3: Implement** — add `user_id=str(user.id)` to the issued `TokenPair` model; regenerate DTOs (`uv run python tools/codegen/generate.py`); thread `userId` through `TokenStore`/`EncryptedTokenStore` and `TokenSnapshot`.
- [ ] **Step 4: Run** the four gates — Expected: PASS; codegen drift clean.
- [ ] **Step 5: Commit**

```bash
git add -A
git commit -m "feat(auth): expose user_id in TokenPair for billing account binding"
```

---

## Part B — Android client (JUnit/Robolectric; independently shippable)

### Task 10: `BillingClient` seam gains `PurchaseOutcome`

**Files:**
- Modify: `app/src/main/kotlin/com/superin/app/billing/BillingClient.kt`
- Modify: `app/src/main/kotlin/com/superin/app/billing/StubBillingClient.kt`
- Test: `app/src/test/kotlin/com/superin/app/billing/StubBillingClientTest.kt`

**Interfaces:**
- Produces: `sealed interface PurchaseOutcome { data class Success(val purchases: List<Purchase>); data object Canceled; data object AlreadyOwned; data class Failed(val code: Int) }`; `BillingClient.outcomes: Flow<PurchaseOutcome>` (replaces `purchases`).

- [ ] **Step 1: Write the failing test** — `StubBillingClient.launchPurchase` emits `PurchaseOutcome.Success` onto `outcomes`.
- [ ] **Step 2: Run** (JDK 21) `./gradlew :app:testDebugUnitTest --tests '*StubBillingClientTest'` — Expected: FAIL.
- [ ] **Step 3: Implement** the sealed interface + swap `purchases` → `outcomes` in `BillingClient` and `StubBillingClient` (emit `Success`).
- [ ] **Step 4: Run** — Expected: PASS.
- [ ] **Step 5: Commit**

```bash
git add app/src/main/kotlin/com/superin/app/billing/BillingClient.kt app/src/main/kotlin/com/superin/app/billing/StubBillingClient.kt app/src/test/kotlin/com/superin/app/billing/StubBillingClientTest.kt
git commit -m "feat(billing): BillingClient emits a PurchaseOutcome so cancel is observable"
```

---

### Task 11: `BillingViewModel` handles outcomes + terminal 403/409

**Files:**
- Modify: `app/src/main/kotlin/com/superin/app/billing/BillingViewModel.kt`
- Test: `app/src/test/kotlin/com/superin/app/billing/BillingViewModelTest.kt`

**Interfaces:**
- Consumes: `PurchaseOutcome` (Task 10), the `BillingApi` verify call.
- Produces: VM clears in-flight on `Canceled`/`Failed`/`AlreadyOwned`; `AlreadyOwned` shows a distinct message; a token that gets 403/409 from verify is remembered and not re-posted this session.

- [ ] **Step 1: Write the failing tests** — `Canceled` clears in-flight with no verify; `Success` verifies + refreshes; a 409 marks the token terminal (a second `Success` with the same token does not re-POST).
- [ ] **Step 2: Run** — Expected: FAIL.
- [ ] **Step 3: Implement** — collect `outcomes`; branch per variant; keep a `Set<String>` of terminal tokens; map 403/409 to their messages.
- [ ] **Step 4: Run** — Expected: PASS.
- [ ] **Step 5: Commit**

```bash
git add app/src/main/kotlin/com/superin/app/billing/BillingViewModel.kt app/src/test/kotlin/com/superin/app/billing/BillingViewModelTest.kt
git commit -m "feat(billing): VM clears the paywall on cancel and stops re-posting claimed tokens"
```

---

### Task 12: `PlayBillingClient` (real Play Billing Library wrapper)

**Files:**
- Modify: `gradle/libs.versions.toml` (add `billing-ktx`)
- Modify: `app/build.gradle.kts` (dependency)
- Create: `app/src/main/kotlin/com/superin/app/billing/PlayBillingClient.kt`

**Interfaces:**
- Consumes: `BillingClient`/`PurchaseOutcome` (Task 10), a `userId` supplier.
- Produces: `PlayBillingClient(context, userId: () -> String?)` implementing `BillingClient` over `com.android.billingclient.api.BillingClient`.

- [ ] **Step 1:** Add `androidx-billing = { module = "com.android.billingclient:billing-ktx", version.ref = "billing" }` + a `billing` version (≥ Play's current min) to `libs.versions.toml`; add the dep to `app/build.gradle.kts`.
- [ ] **Step 2: Implement** `PlayBillingClient`: `startConnection` + reconnect; `products` from `queryProductDetailsAsync("premium_monthly", SUBS)`; `outcomes` from the `PurchasesUpdatedListener` (`OK`→`Success`, `USER_CANCELED`→`Canceled`, `ITEM_ALREADY_OWNED`→`AlreadyOwned`, else→`Failed(code)`) merged with `queryPurchasesAsync` on connect; `enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())`; PENDING filtered out; `launchPurchase` builds `BillingFlowParams` with the offer token + `setObfuscatedAccountId(userId() ?: return)` — refuse (no-op + log) when null.
- [ ] **Step 3: Verify it compiles** — `./gradlew :app:assembleDebug` (this class is not unit-tested; the SDK has no test double). Expected: BUILD SUCCESSFUL.
- [ ] **Step 4: Commit**

```bash
git add gradle/libs.versions.toml app/build.gradle.kts app/src/main/kotlin/com/superin/app/billing/PlayBillingClient.kt
git commit -m "feat(billing): PlayBillingClient wrapping the Play Billing Library"
```

---

### Task 13: Wire real client + `user_id` + release base URL

**Files:**
- Modify: `app/src/main/kotlin/com/superin/app/AppGraph.kt` (inject `PlayBillingClient` for release / stub for debug; feed `userId` from `TokenStore`; set `obfuscatedAccountId`)
- Modify: `app/build.gradle.kts` (release `SERVER_BASE_URL`)
- Test: existing `app` shell/nav tests stay green

**Interfaces:**
- Consumes: `PlayBillingClient` (Task 12), `TokenStore.userId` (Task 9).

- [ ] **Step 1:** In `AppGraph`, replace `obfuscatedAccountId = { null }` with the `TokenStore`-backed `userId`, and provide `PlayBillingClient` in release / `StubBillingClient` in debug (mirror how other release/debug seams are chosen).
- [ ] **Step 2:** Change `app/build.gradle.kts:79` release `SERVER_BASE_URL` from `https://api.superin.app` to `https://superin-api.rinkuzu.app`.
- [ ] **Step 3: Run** the four gates (JDK 21) — Expected: PASS / BUILD SUCCESSFUL.
- [ ] **Step 4: Commit**

```bash
git add app/src/main/kotlin/com/superin/app/AppGraph.kt app/build.gradle.kts
git commit -m "feat(billing): wire real Play billing client and superin-api.rinkuzu.app"
```

---

### Task 14: Full-suite gate + PR

- [ ] Run all four PR gates + `./gradlew ktlintFormat` + `uv run ruff format --check` + codegen drift check. Fix any fallout.
- [ ] Run the emulator gate locally if a device is booted: `./gradlew :app:connectedDebugAndroidTest`.
- [ ] Commit any formatting; open the PR (conventional title), body summarizing the seam changes and the spec link.

---

## Part C — Deployment & Play Console runbook (manual; gated on the developer account being verified)

Not TDD — an ops checklist. Do after the account is approved.

1. **Play Console**: create the app `com.superin.app`; upload a signed AAB to **internal testing**; create subscription **`premium_monthly`** (monthly base plan + price); add **license testers**.
2. **GCP `superin-507610`**: enable **Google Play Android Developer API**; create a **dedicated billing service account** + JSON key; in Play Console → Users and permissions / API access, **link** it with "View financial data" + "Manage orders and subscriptions". Re-save the subscription product once (permission-propagation quirk).
3. **RTDN**: create a Pub/Sub **topic**; grant `google-play-developer-notifications@system.gserviceaccount.com` Publisher on it; create a **push subscription** → `https://superin-api.rinkuzu.app/v1/billing/rtdn` with an **OIDC token** (audience = that URL, a dedicated push service account); set `ackDeadlineSeconds` ≥ 30, exponential backoff, a **dead-letter topic**; set the topic in Play Console → Monetization setup → RTDN.
4. **MongoDB Atlas**: create a free **M0** cluster; a DB user; network access for the VPS egress IP; capture the SRV URI.
5. **VPS `rinkuzu-api-prod`** (`/opt/superin`): a compose stack mirroring `/opt/rinkuzu-api` conventions — `superin-api` (image built from this repo, `uvicorn server.main:create_app`, `env_file /opt/superin/secrets/api.env` with `SUPERIN_MONGODB_URI`=Atlas + the billing/FCM/OAuth secrets, the SA JSON mounted read-only) and `superin-cloudflared` (its own tunnel; ingress `superin-api.rinkuzu.app → http://superin-api:8000`; `cloudflared tunnel route dns` on the `rinkuzu.app` zone). Add a Cloudflare WAF/bot-fight exception for `/v1/billing/rtdn`.
6. **End-to-end**: license-tester buys `premium_monthly` → premium unlocks; cancel in Play → RTDN → `premium_until` lapses at period end; refund-with-revoke → premium off.
