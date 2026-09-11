# Billing (stub-first) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** a user can buy Premium end-to-end against a dev stub — real UI, real verification path, real entitlement — with no Google Play Console setup, behind two seams so the later swap to real Play Billing is purely additive.

**Architecture:** the per-user `Entitlement` document collapses its two derived flags (`ai_quota_tier`, `premium_apps`) into one `premium_until` expiry (plus a unique `purchase_token`), so premium is a fresh `premium_until > now` comparison and lapses correct-by-construction. The server verify seam (`PlayVerifier`) returns a struct instead of a bool and gains `acknowledge`; `apply_purchase` binds the token to the caller under a unique index (idempotent; 409 on a claimed token). The client gains a `BillingClient` seam shaped as a `Flow` of purchases (not a suspend return, because Play delivers through a listener), a `StubBillingClient`, a `BillingViewModel`, a `BillingRoute`/`BillingScreen` pair, two entry points, and a reconciliation loop.

**Tech Stack:** FastAPI + MongoDB/Beanie (server); Kotlin 2.4.10 / Compose BOM 2026.08.00 / Ktor / coroutines 1.11.0 (client); pytest, JUnit4 + Robolectric 4.16.1 (tests).

**Spec:** `docs/superpowers/specs/2026-09-11-billing-stub-first-design.md` — binding, decisions settled (full flag collapse; two seams; defer the purchases collection and the real Google integration). This plan sequences it and does not re-argue it.

## Global Constraints

- Branch is `feat/billing-stub-first`, spec already committed on it (`c8d4b70`, `7c53472`). **Never merge or push without the user's explicit consent (per-batch).**
- **Migrate triệt để:** no dead, compatible, or redundant code. A field's removal lands in the same commit as everything that read it. No `ai_quota_tier`/`premium_apps` may survive Task 1.
- One cheap LLM model for everyone: premium buys only a higher message quota and premium plugins, never a better model. Nothing selects a model by tier.
- Entitlement is a fresh DB read on every gated request — never cache premium in a JWT.
- `billing_stub_enabled` stays `False` by default and must never be enabled in prod; the existing default-false test stays green.
- `.env` and `local.properties` are gitignored and must never be committed.
- Kotlin/Compose work routes through the `kta-*` skills (AGENTS.md): `kta-compose-developer` for `@Composable` code, `kta-unit-test` for Kotlin tests, `kta-code-review` for any Kotlin diff.
- Test stack: JUnit4 with `org.junit.Assert.*` imported individually; **no** `kotlin-test`, **no** MockK, **no** Turbine. Hand-rolled fakes or a real API class over a Ktor `MockEngine`. `StandardTestDispatcher` + `Dispatchers.setMain`/`resetMain` + `scheduler.advanceUntilIdle()`. Backtick sentence test names. Coroutines pinned 1.11.0: `CoroutineScope.plus` does not resolve, `launch(context: Job)` is deprecated — use neither.
- Route/Screen split is a hard rule: the Route obtains the ViewModel, `collectAsStateWithLifecycle()`, owns navigation/lifecycle, and calls `Screen(uiState, onXxx = viewModel::xxx)`. A ViewModel is never passed into a Screen or a child composable.
- Every test is mutation-verified with a byte-exact restore. Each task names the mutation its tests must be killed by; a test that survives its mutation is not done.
- Comments explain why, never what. No literal strings in `Text(`; user-visible strings are resources (`values/` English, `values-vi/` Vietnamese, SDK prefix `superin_`). ktlint `max_line_length = 120`. Conventional commits, one concern per commit.
- **The JVM/server gate, green per commit:** `uv run pytest -v`; `uv run ruff check`; `uv run ruff format --check`; `uv run python tools/lint/check_isolation.py`; `uv run python tools/lint/check_composable_strings.py`; codegen drift (`uv run python tools/codegen/generate.py` then `git status --porcelain` clean); `./gradlew :app:assembleDebug :app:testDebugUnitTest :platform-sdk:testDebugUnitTest :apps-todo-ui:testDebugUnitTest` and `ktlintCheck`.
- **The emulator gate (Task 8, local only):** `./gradlew :app:connectedDebugAndroidTest` on a booted `Pixel_4` AVD; `adb`/`emulator` live under `C:\Users\Tuan Linh\AppData\Local\Android\Sdk\`.

## File Structure

**Modified — server**

| File | What changes |
|---|---|
| `server/models.py` | `Entitlement`: drop `ai_quota_tier`+`premium_apps`, add `purchase_token` (unique sparse), `premium_until`; `Settings.keep_nulls=False`; `premium_active(now)` |
| `server/entitlements.py` | `require_app_entitlement` gates on `premium_active`; `monthly_quota(premium: bool, settings)` |
| `server/auth/quota.py` | derive `premium` from `ent.premium_active(utc_now())` |
| `server/agent/api.py` | line 74: `premium_ok = (...).premium_active(utc_now())` |
| `server/billing.py` | `VerifiedSubscription`; `PlayVerifier.verify -> VerifiedSubscription` + `acknowledge`; `StubPlayVerifier`; `apply_purchase` token-binding + idempotency |
| `server/billing_routes.py` | `EntitlementOut` → `{premium_active, premium_until}`; catch 409 |
| `server/errors.py` | add `purchase_already_claimed` to `PLATFORM_ERROR_CODES` |

**Modified — server tests (fixtures grant premium via `premium_until`, not the old flags)**

`server/tests/test_billing.py`, `test_chat_api.py`, `test_chat_quota.py`, `test_entitlements.py`, `test_plugin_conformance.py`, `test_privilege_escalation.py`, `test_quota_and_premium_gate.py`, `test_account_deletion.py`; `apps/notes/tests/conftest.py`, `test_notes.py`, `test_notes_chat.py`.

**Modified — client**

| File | What changes |
|---|---|
| `app/src/main/kotlin/com/superin/app/AppGraph.kt` | construct `billingClient: BillingClient` + `billingApi: BillingApi` |
| `app/src/main/kotlin/com/superin/app/MainActivity.kt` | a `billing` destination; Install-on-premium opens it; pass an obfuscated-id provider |
| `app/src/main/kotlin/com/superin/app/store/StoreViewModel.kt` | on a premium row Install with no entitlement, emit an "open billing" event instead of only surfacing `premium_required` |
| `app/src/main/kotlin/com/superin/app/store/StoreScreen.kt`, `AppsScreen.kt` | wire the Install-on-premium event to navigation |
| `app/src/main/kotlin/com/superin/app/ProfileScreen.kt` | a "Upgrade to Premium" row |
| `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ErrorMessages.kt` | map `purchase_already_claimed` |
| `platform/android/sdk/src/main/res/values{,-vi}/strings.xml` | the billing screen + error strings |
| `app/src/main/res/values{,-vi}/strings.xml` | the "Upgrade to Premium" label |

**Created — client**

| File | Responsibility |
|---|---|
| `app/src/main/kotlin/com/superin/app/billing/BillingClient.kt` | the `BillingClient` interface + `BillingProduct`/`Purchase` data classes |
| `app/src/main/kotlin/com/superin/app/billing/StubBillingClient.kt` | dev stub emitting a fake product + fake purchases |
| `app/src/main/kotlin/com/superin/app/billing/BillingApi.kt` | posts `/v1/billing/verify` over `PlatformHttp` |
| `app/src/main/kotlin/com/superin/app/billing/BillingViewModel.kt` | collects purchases → verify → entitlement refresh; tolerates empty/unavailable |
| `app/src/main/kotlin/com/superin/app/billing/BillingScreen.kt` | `BillingRoute` + pure `BillingScreen` + previews |
| `app/src/test/kotlin/com/superin/app/billing/StubBillingClientTest.kt`, `BillingViewModelTest.kt`, `BillingScreenTest.kt` | the tests |

---

## Task 1: Collapse the Entitlement flags into `premium_until`

**Goal / defect:** a subscription is time-bounded, but `Entitlement` stores static `ai_quota_tier`/`premium_apps` with no expiry, so a lapse can only be applied by an actor that remembers to flip the flag. Replace both with `premium_until`, from which premium is derived fresh every request. Redundant `ai_quota_tier` and `premium_apps` are removed entirely (migrate triệt để).

**Files:**
- Modify: `server/models.py` (`Entitlement`, ~line 84), `server/entitlements.py`, `server/auth/quota.py`, `server/agent/api.py:74`
- Test: `server/tests/test_entitlements.py`, plus fixture updates across the suites listed in File Structure.

**Interfaces:**
- Produces: `Entitlement.purchase_token: str | None`, `Entitlement.premium_until: datetime | None`, `Entitlement.premium_active(now: datetime) -> bool`; `monthly_quota(premium: bool, settings) -> int`.
- Consumes: `server.models._utcnow` (existing), `server.sdk`/`utc_now`.

- [ ] **Step 1: Write the failing test** — `server/tests/test_entitlements.py`

```python
from datetime import timedelta
from server.models import Entitlement, _utcnow
from server.entitlements import monthly_quota
from server.config import Settings

S = Settings(quota_free_monthly=100, quota_premium_monthly=2000)

def test_premium_active_is_false_without_an_expiry():
    assert Entitlement(user_id="u").premium_active(_utcnow()) is False

def test_premium_active_is_true_before_the_expiry_and_false_after():
    now = _utcnow()
    ent = Entitlement(user_id="u", premium_until=now + timedelta(days=1))
    assert ent.premium_active(now) is True
    assert ent.premium_active(now + timedelta(days=2)) is False

def test_monthly_quota_is_premium_only_while_active():
    assert monthly_quota(True, S) == 2000
    assert monthly_quota(False, S) == 100
```

- [ ] **Step 2: Run to verify it fails**

Run: `uv run pytest server/tests/test_entitlements.py -v`
Expected: FAIL — `premium_active` undefined / `monthly_quota` still takes a tier string.

- [ ] **Step 3: Migrate the model** — `server/models.py`

```python
class Entitlement(Document):
    user_id: str
    # Google's expiryTime, stored verbatim (UTC). Premium is derived from it, never
    # cached: a fresh read every gated request means a lapse needs no flag flip.
    premium_until: datetime | None = None
    # The Play purchase token, bound to this user under the unique index below so a
    # leaked token cannot grant premium to a second account.
    purchase_token: str | None = None
    updated_at: datetime = Field(default_factory=_utcnow)

    def premium_active(self, now: datetime) -> bool:
        return self.premium_until is not None and self.premium_until > now

    class Settings:
        name = "entitlements"
        # keep_nulls=False so many null-token free users do not collide on the
        # unique sparse index (see the repo's Beanie sparse-unique note).
        keep_nulls = False
        indexes = [
            IndexModel([("user_id", 1)], unique=True),
            IndexModel([("purchase_token", 1)], unique=True, sparse=True),
        ]
```

- [ ] **Step 4: Migrate the readers** — `server/entitlements.py`

```python
def monthly_quota(premium: bool, settings) -> int:
    return settings.quota_premium_monthly if premium else settings.quota_free_monthly

async def require_app_entitlement(manifest, user_id: str) -> None:
    if manifest.premium:
        ent = await resolve_entitlement(user_id)
        if not ent.premium_active(utc_now()):
            raise AppError("premium_required", status_code=403, app_id=manifest.id)
```

`server/auth/quota.py:15` → `limit = monthly_quota(ent.premium_active(utc_now()), settings)`.
`server/agent/api.py:74` → `premium_ok = (await resolve_entitlement(ctx.user_id)).premium_active(utc_now())`.
(Import `utc_now`/`_utcnow` where each file needs it.)

- [ ] **Step 5: Migrate every fixture** — replace `Entitlement(..., premium_apps=True)` / `ai_quota_tier="premium"` with `Entitlement(..., premium_until=_utcnow() + timedelta(days=30))` across the test files in File Structure. A free fixture drops the fields entirely (default is not-premium).

- [ ] **Step 6: Run the whole suite**

Run: `uv run pytest -v`
Expected: PASS (all suites green with the new model).

- [ ] **Step 7: Commit**

```bash
git add server/models.py server/entitlements.py server/auth/quota.py server/agent/api.py server/tests apps/notes/tests
git commit -m "refactor(entitlement): derive premium from premium_until, drop the two flags"
```

**Mutation table**

| Test | Mutation it must be killed by |
|---|---|
| `test_premium_active_is_false_without_an_expiry` | `premium_active` returns `True` when `premium_until is None` |
| `test_premium_active_is_true_before_...and_false_after` | `premium_active` uses `>=`/ignores `now` (returns True after expiry) |
| `test_monthly_quota_is_premium_only_while_active` | `monthly_quota` returns the premium number regardless of the bool |
| an existing premium-gate test (e.g. `test_quota_and_premium_gate`) | `require_app_entitlement` gates on `manifest.premium` only, ignoring `premium_active` |

---

## Task 2: Verifier seam returns a struct, and can acknowledge

**Goal / defect:** `verify(token) -> bool` bakes "verified = premium forever" into the whole stub UX and leaves the real verifier nowhere to report product/expiry. Change it to return a `VerifiedSubscription` and add `acknowledge`.

**Files:**
- Modify: `server/billing.py`
- Test: `server/tests/test_billing.py`

**Interfaces:**
- Produces: `VerifiedSubscription(product_id, state, expiry_time, linked_purchase_token, obfuscated_account_id)`; `PlayVerifier.verify(token) -> VerifiedSubscription`, `PlayVerifier.acknowledge(token) -> None`; `StubPlayVerifier`.

- [ ] **Step 1: Write the failing test** — `server/tests/test_billing.py`

```python
from datetime import timedelta
from server.billing import StubPlayVerifier, VerifiedSubscription
from server.models import _utcnow

async def test_the_stub_verifier_returns_an_active_month():
    sub = await StubPlayVerifier().verify("tok")
    assert isinstance(sub, VerifiedSubscription)
    assert sub.state == "ACTIVE"
    assert sub.expiry_time > _utcnow() + timedelta(days=29)

async def test_the_stub_acknowledge_is_a_no_op():
    await StubPlayVerifier().acknowledge("tok")  # must not raise
```

- [ ] **Step 2: Run to verify it fails**

Run: `uv run pytest server/tests/test_billing.py -v`
Expected: FAIL — `VerifiedSubscription` undefined.

- [ ] **Step 3: Implement** — `server/billing.py`

```python
from dataclasses import dataclass
from datetime import datetime, timedelta

@dataclass(frozen=True)
class VerifiedSubscription:
    product_id: str
    state: str                       # Google's SubscriptionState string, verbatim
    expiry_time: datetime
    linked_purchase_token: str | None
    obfuscated_account_id: str | None

class PlayVerifier(Protocol):
    async def verify(self, purchase_token: str) -> VerifiedSubscription: ...
    async def acknowledge(self, purchase_token: str) -> None: ...

class StubPlayVerifier:
    async def verify(self, purchase_token: str) -> VerifiedSubscription:
        return VerifiedSubscription(
            product_id="premium_monthly", state="ACTIVE",
            expiry_time=_utcnow() + timedelta(days=30),
            linked_purchase_token=None, obfuscated_account_id=None,
        )
    async def acknowledge(self, purchase_token: str) -> None:
        return None
```

- [ ] **Step 4: Run to verify it passes** — `uv run pytest server/tests/test_billing.py -v` → PASS.

- [ ] **Step 5: Commit**

```bash
git add server/billing.py server/tests/test_billing.py
git commit -m "feat(billing): verifier returns a VerifiedSubscription and can acknowledge"
```

**Mutation table**

| Test | Mutation |
|---|---|
| `test_the_stub_verifier_returns_an_active_month` | stub returns `expiry_time = _utcnow()` (not +30d) / `state="EXPIRED"` |
| `test_the_stub_acknowledge_is_a_no_op` | `acknowledge` raises |

---

## Task 3: `apply_purchase` binds the token to the user; endpoint returns the effective entitlement

**Goal / defect:** the real verifier answers "is this a valid Google token", not "does it belong to this caller" — without recording ownership, a leaked token grants premium to N accounts. Bind `purchase_token` under the unique index (idempotent for the same user; 409 for a different one), set `premium_until`, acknowledge, and return `{premium_active, premium_until}`.

**Files:**
- Modify: `server/billing.py`, `server/billing_routes.py`, `server/errors.py`
- Test: `server/tests/test_billing.py`

**Interfaces:**
- Consumes: `VerifiedSubscription`, `Entitlement.premium_active` (Tasks 1–2).
- Produces: `POST /v1/billing/verify` → `{premium_active: bool, premium_until: datetime | None}`; error code `purchase_already_claimed` (409).

- [ ] **Step 1: Write the failing tests** — `server/tests/test_billing.py` (in-process ASGI, `billing_stub_enabled=True`, two users via `auth_headers`)

```python
async def test_a_verified_purchase_makes_the_caller_premium():
    async with _client(stub=True) as c:
        r = await c.post("/v1/billing/verify", json={"purchase_token": "tok-1"})
    assert r.status_code == 200 and r.json()["premium_active"] is True

async def test_the_same_user_reposting_the_same_token_is_idempotent():
    async with _client(stub=True) as c:
        a = await c.post("/v1/billing/verify", json={"purchase_token": "tok-1"})
        b = await c.post("/v1/billing/verify", json={"purchase_token": "tok-1"})
    assert a.status_code == 200 and b.status_code == 200

async def test_a_second_user_cannot_claim_another_users_token():
    async with _client(stub=True) as c:
        await c.post("/v1/billing/verify", json={"purchase_token": "tok-1"})  # user A
        r = await c.post("/v1/billing/verify", json={"purchase_token": "tok-1"},
                         headers=auth_headers(user_id="user-B"))
    assert r.status_code == 409 and r.json()["error"]["code"] == "purchase_already_claimed"

async def test_verify_still_refuses_when_the_stub_is_disabled():
    async with _client(stub=False) as c:
        r = await c.post("/v1/billing/verify", json={"purchase_token": "tok"})
    assert r.status_code == 503 and r.json()["error"]["code"] == "billing_disabled"
```

- [ ] **Step 2: Run to verify they fail** — `uv run pytest server/tests/test_billing.py -v` → FAIL (409 path/response shape absent).

- [ ] **Step 3: Implement** — `server/errors.py`: add `"purchase_already_claimed"` to `PLATFORM_ERROR_CODES`. `server/billing.py`:

```python
async def apply_purchase(user_id, purchase_token, verifier) -> Entitlement:
    sub = await verifier.verify(purchase_token)  # raises 402 on a rejected token
    owner = await Entitlement.find_one(Entitlement.purchase_token == purchase_token)
    if owner is not None and owner.user_id != user_id:
        raise AppError("purchase_already_claimed", status_code=409)
    ent = await Entitlement.find_one(Entitlement.user_id == user_id) or Entitlement(user_id=user_id)
    ent.purchase_token = purchase_token
    ent.premium_until = sub.expiry_time
    ent.updated_at = _utcnow()
    await ent.save()
    await verifier.acknowledge(purchase_token)
    return ent
```

`server/billing_routes.py`:

```python
class EntitlementOut(BaseModel):
    premium_active: bool
    premium_until: datetime | None

@router.post("/verify", response_model=EntitlementOut)
async def verify_purchase(body, request, ctx=Depends(get_app_context)) -> EntitlementOut:
    if not request.app.state.settings.billing_stub_enabled:
        raise AppError("billing_disabled", status_code=503)
    ent = await apply_purchase(ctx.user_id, body.purchase_token, StubPlayVerifier())
    return EntitlementOut(premium_active=ent.premium_active(_utcnow()), premium_until=ent.premium_until)
```

- [ ] **Step 4: Run to verify they pass** — `uv run pytest server/tests/test_billing.py -v` → PASS.

- [ ] **Step 5: Commit**

```bash
git add server/billing.py server/billing_routes.py server/errors.py server/tests/test_billing.py
git commit -m "feat(billing): bind the purchase token to the caller, idempotent with a 409"
```

**Mutation table**

| Test | Mutation |
|---|---|
| `test_a_verified_purchase_makes_the_caller_premium` | `apply_purchase` leaves `premium_until` unset |
| `test_the_same_user_reposting...idempotent` | the owner check raises 409 for the same user too |
| `test_a_second_user_cannot_claim...` | drop the `owner.user_id != user_id` check (second user silently claims) |
| `test_verify_still_refuses_when_the_stub_is_disabled` | remove the `billing_stub_enabled` guard |

---

## Task 4: The `BillingClient` seam and its stub

**Goal:** a client abstraction shaped the way Play actually delivers purchases — a `Flow`, not a `launchPurchase` return — so the real Play Billing Library wrapper drops in without reshaping callers. Ship the dev stub.

**Files:**
- Create: `app/src/main/kotlin/com/superin/app/billing/BillingClient.kt`, `StubBillingClient.kt`
- Test: `app/src/test/kotlin/com/superin/app/billing/StubBillingClientTest.kt`

**Interfaces:**
- Produces:

```kotlin
data class BillingProduct(val id: String, val title: String, val displayPrice: String)
data class Purchase(val token: String, val productId: String, val acknowledged: Boolean)

interface BillingClient {
    val products: StateFlow<List<BillingProduct>>
    val purchases: Flow<List<Purchase>>
    fun launchPurchase(activity: Activity, product: BillingProduct)  // returns nothing
}
```

- [ ] **Step 1: Write the failing test** (JUnit4, `runTest`) — `StubBillingClientTest.kt`

```kotlin
@Test
fun `the stub offers a premium product`() = runTest {
    val client = StubBillingClient()
    assertEquals(1, client.products.value.size)
    assertEquals("premium_monthly", client.products.value.first().id)
}

@Test
fun `launchPurchase emits a purchase onto the flow`() = runTest {
    val client = StubBillingClient()
    val seen = mutableListOf<List<Purchase>>()
    val job = launch { client.purchases.toList(seen) }
    client.launchPurchase(FakeActivity, client.products.value.first())
    advanceUntilIdle()
    assertTrue(seen.last().any { !it.acknowledged })
    job.cancel()
}
```

- [ ] **Step 2: Run to verify it fails** — `./gradlew :app:testDebugUnitTest --tests '*StubBillingClientTest'` → FAIL (types undefined).

- [ ] **Step 3: Implement** — `BillingClient.kt` (interface + data classes) and `StubBillingClient.kt` (`products` a `MutableStateFlow` with one `premium_monthly` product; `purchases` a `MutableSharedFlow`; `launchPurchase` emits a `Purchase(token = UUID, acknowledged = false)`). No Play dependency. Produced via `kta-compose-developer` is unnecessary — no `@Composable` here.

- [ ] **Step 4: Run to verify it passes** — same command → PASS.

- [ ] **Step 5: Commit** — `git commit -m "feat(billing): the BillingClient seam and its dev stub"`

**Mutation table**

| Test | Mutation |
|---|---|
| `the stub offers a premium product` | `products` starts empty |
| `launchPurchase emits a purchase onto the flow` | `launchPurchase` is a no-op (emits nothing) / emits `acknowledged = true` |

---

## Task 5: `BillingApi` + `BillingViewModel`

**Goal:** collect purchases, POST each to `/v1/billing/verify`, drive a UI state that tolerates an empty product list and `BILLING_UNAVAILABLE`, and hold the reconciliation rule (an unacknowledged PURCHASED purchase re-posts).

**Files:**
- Create: `app/src/main/kotlin/com/superin/app/billing/BillingApi.kt`, `BillingViewModel.kt`
- Test: `app/src/test/kotlin/com/superin/app/billing/BillingViewModelTest.kt`

**Interfaces:**
- Consumes: `BillingClient` (Task 4), `PlatformHttp`, the `/v1/billing/verify` contract (Task 3).
- Produces: `BillingApi(http).verify(token): VerifyResult`; `BillingViewModel(billing, api, onEntitlementChanged: () -> Unit)` with `uiState: StateFlow<BillingUiState>` (`products`, `inFlight`, `available: Boolean`, `error: String?`) and `fun subscribe(activity, product)`, `fun reconcile()`.

- [ ] **Step 1: Write the failing tests** (JUnit4, `StandardTestDispatcher`, `FakeBillingClient` emitting into its own flow, `PlatformHttp` over a Ktor `MockEngine`) — `BillingViewModelTest.kt`

```kotlin
@Test
fun `a purchase is verified and reports success`() = runTest(dispatcher) {
    val billing = FakeBillingClient()
    var refreshed = false
    val vm = BillingViewModel(billing, BillingApi(okHttp), onEntitlementChanged = { refreshed = true })
    billing.emitPurchase(Purchase("tok", "premium_monthly", acknowledged = false))
    dispatcher.scheduler.advanceUntilIdle()
    assertTrue(refreshed)
    assertNull(vm.uiState.value.error)
}

@Test
fun `a claimed token surfaces the claimed message, not a connection error`() = runTest(dispatcher) {
    val vm = BillingViewModel(FakeBillingClient(), BillingApi(claimedHttp), onEntitlementChanged = {})
    vm.subscribe(FakeActivity, premiumProduct)
    dispatcher.scheduler.advanceUntilIdle()
    assertEquals(CLAIMED_MESSAGE, vm.uiState.value.error)
}

@Test
fun `no play store leaves the screen unavailable rather than a dead button`() = runTest(dispatcher) {
    val vm = BillingViewModel(FakeBillingClient(available = false), BillingApi(okHttp), onEntitlementChanged = {})
    dispatcher.scheduler.advanceUntilIdle()
    assertFalse(vm.uiState.value.available)
}
```

- [ ] **Step 2: Run to verify they fail** — `./gradlew :app:testDebugUnitTest --tests '*BillingViewModelTest'` → FAIL.

- [ ] **Step 3: Implement** — `BillingApi.kt` (a `verify(token)` posting `{purchase_token}` and mapping `purchase_already_claimed`/`billing_disabled` via `ApiException`), `BillingViewModel.kt` (collect `billing.purchases` on `viewModelScope`, POST unacknowledged PURCHASED, set state, call `onEntitlementChanged` on success; `reconcile()` re-posts from the current purchases snapshot). No VM→VM dependency: entitlement refresh is a callback the Route supplies.

- [ ] **Step 4: Run to verify they pass** — same command → PASS.

- [ ] **Step 5: Commit** — `git commit -m "feat(billing): BillingApi and the purchase-verifying ViewModel"`

**Mutation table**

| Test | Mutation |
|---|---|
| `a purchase is verified and reports success` | the collector never POSTs / never calls `onEntitlementChanged` |
| `a claimed token surfaces the claimed message...` | the 409 branch falls through to the generic connection message |
| `no play store leaves the screen unavailable...` | `available` defaults `true` regardless of the client |

---

## Task 6: `BillingRoute` + `BillingScreen`

**Goal:** the purchase screen — a pure Screen fed state + callbacks, a Route that owns the ViewModel and navigation. Produced via `kta-compose-developer`.

**Files:**
- Create: `app/src/main/kotlin/com/superin/app/billing/BillingScreen.kt`
- Modify: `platform/android/sdk/src/main/res/values{,-vi}/strings.xml` (or `app` strings) for the title, the Subscribe label, the unavailable state, and the error copy; `ErrorMessages.kt` maps `purchase_already_claimed`.
- Test: `app/src/test/kotlin/com/superin/app/billing/BillingScreenTest.kt` (Robolectric + `createComposeRule`)

**Interfaces:**
- Consumes: `BillingUiState`, `BillingViewModel` (Task 5).
- Produces: `BillingRoute(viewModel, onClose, onPurchased)`; `BillingScreen(uiState, onSubscribe, onClose)`.

- [ ] **Step 1: Write the failing test** — `BillingScreenTest.kt`

```kotlin
@Test
fun `the product row and its price render and Subscribe fires`() { /* set BillingScreen with one product; click Subscribe; assert the lambda ran */ }

@Test
fun `an unavailable billing state shows the unavailable message, not Subscribe`() { /* available=false → assert the unavailable text exists and Subscribe does not */ }
```

- [ ] **Step 2: Run to verify it fails** — `./gradlew :app:testDebugUnitTest --tests '*BillingScreenTest'` → FAIL.

- [ ] **Step 3: Implement via `kta-compose-developer`** — `BillingRoute` obtains the VM (`viewModel { ... }`), `collectAsStateWithLifecycle()`, calls `BillingScreen(uiState, onSubscribe = { p -> vm.subscribe(activity, p) }, onClose = onClose)`; a `LaunchedEffect` maps a success signal to `onPurchased()`. `BillingScreen` is pure, with previews for the populated, empty, and unavailable states. No ViewModel passed downward.

- [ ] **Step 4: Run to verify it passes** — same command → PASS.

- [ ] **Step 5: Commit** — `git commit -m "feat(billing): the purchase Route and Screen"`

**Mutation table**

| Test | Mutation |
|---|---|
| `the product row...Subscribe fires` | `onSubscribe` is wired to the wrong lambda / not invoked on click |
| `an unavailable billing state...` | the unavailable branch still renders Subscribe |

---

## Task 7: Wire the two entry points, `AppGraph`, and reconciliation

**Goal:** make the screen reachable and the loop live. Install on a premium plugin the user does not own opens the purchase screen (instead of dead-ending at `premium_required`); Profile gains an Upgrade row; `AppGraph` constructs the client + api; the reconciliation loop runs on `onStart`/`onResume`; the obfuscated account id is threaded to the client (stub ignores it).

**Files:**
- Modify: `AppGraph.kt`, `MainActivity.kt`, `StoreViewModel.kt`, `StoreScreen.kt`, `AppsScreen.kt`, `ProfileScreen.kt`, `app`/SDK `strings.xml`
- Test: `app/src/test/kotlin/com/superin/app/store/StoreViewModelTest.kt` (the "open billing" event), and the existing screen tests extended.

**Interfaces:**
- Consumes: `BillingRoute` (Task 6), `BillingClient`/`BillingApi` (Tasks 4–5).

- [ ] **Step 1: Write the failing test** — `StoreViewModelTest.kt`: tapping Install on a premium row while unentitled emits an `openBilling(appId)` event rather than only setting the `premium_required` error.

- [ ] **Step 2: Run to verify it fails** — `./gradlew :app:testDebugUnitTest --tests '*StoreViewModelTest'` → FAIL.

- [ ] **Step 3: Implement** — `AppGraph`: `val billingClient: BillingClient = StubBillingClient()`, `val billingApi = BillingApi(http)`. `MainActivity`: a `billing` nav destination whose Route gets `onPurchased = { storeViewModel.refresh() }` (the entitlement-refresh callback, no VM→VM reference — MainActivity holds both); Install-on-premium navigates to it carrying the appId; the reconciliation loop is a `DisposableEffect`/lifecycle observer calling `billingViewModel.reconcile()`. `ProfileScreen`: an "Upgrade to Premium" row (string resource) whose callback the Route maps to navigation. The obfuscated id: `StubBillingClient` ignores it; the interface receives it via constructor injection from `AppGraph` (a `() -> String?` reading the current user id) so the real impl can call `setObfuscatedAccountId(hmac(userId))` without a reshape.

- [ ] **Step 4: Run to verify it passes** — full `./gradlew :app:testDebugUnitTest` → PASS.

- [ ] **Step 5: Commit** — `git commit -m "feat(billing): entry points, graph wiring, and the reconciliation loop"`

**Mutation table**

| Test | Mutation |
|---|---|
| `StoreViewModel` open-billing test | Install on a premium unentitled row still only sets `premium_required` |
| an existing Install test (free app) | Install on a free app wrongly opens billing |

---

## Task 8: Full-gate verification and the manual stub end-to-end

**Goal:** prove the merged feature green on every gate and demonstrate the purchase on a device.

**Files:** none (verification only).

- [ ] **Step 1: Server + lint gates** — `uv run pytest -v`; `uv run ruff check`; `uv run ruff format --check`; `uv run python tools/lint/check_isolation.py`; `uv run python tools/lint/check_composable_strings.py`; codegen drift (`uv run python tools/codegen/generate.py` then `git status --porcelain` clean — note `EntitlementOut` shape changed, so the generated Kotlin `EntitlementOut` will regenerate; that regeneration is part of this feature and must be committed).
- [ ] **Step 2: Gradle gates** — `./gradlew ktlintCheck :app:assembleDebug :app:testDebugUnitTest :platform-sdk:testDebugUnitTest :apps-todo-ui:testDebugUnitTest lintDebug :app:assembleRelease`.
- [ ] **Step 3: Manual e2e (emulator, dev stub)** — boot `Pixel_4`, run the backend with `SUPERIN_BILLING_STUB_ENABLED=true`, `adb reverse tcp:8000 tcp:8000`, install with `-PserverBaseUrl=http://127.0.0.1:8000`; sign in with a fresh (non-premium) account; tap Install on Notes → purchase screen → Subscribe → confirm Notes installs and the Premium badge lights. Screenshot each step.
- [ ] **Step 4: Commit any codegen regeneration** — `git add platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/generated/EntitlementOut.kt && git commit -m "chore(codegen): regenerate EntitlementOut for the new billing response"` (only if drift appeared).

**Note:** `:app:connectedDebugAndroidTest` is unchanged by this feature (no new gesture); the emulator gate here is the manual walk-through, not a new instrumented test.

---

## Self-review

- **Spec coverage:** two seams (Tasks 2/3 server, Task 4 client) ✓; flag collapse (Task 1) ✓; struct verifier + acknowledge (Task 2) ✓; token binding + idempotency + 409 (Task 3) ✓; Flow-shaped client seam (Task 4) ✓; ViewModel tolerating empty/unavailable + reconciliation (Task 5) ✓; Route/Screen + entry points (Tasks 6/7) ✓; obfuscated id threaded (Task 7) ✓; deferred purchases collection + real Google integration explicitly out (no task) ✓.
- **Type consistency:** `VerifiedSubscription` (Task 2) is consumed by `apply_purchase` (Task 3); `EntitlementOut{premium_active, premium_until}` (Task 3) is what the client `BillingApi` (Task 5) and regenerated Kotlin `EntitlementOut` (Task 8) parse; `BillingClient`/`Purchase`/`BillingProduct` (Task 4) are consumed unchanged by Tasks 5–7.
- **Placeholder scan:** every code step carries real code or a named, testable behavior; the two Compose tasks defer only the `@Composable` body to `kta-compose-developer`, with the test and mutation fixed here.
- **Deferred, on purpose:** the real `GooglePlayVerifier`, the real `BillingClient`, RTDN/Pub/Sub, server-side obfuscated-id enforcement, and any purchases collection — all per the spec's non-goals.
