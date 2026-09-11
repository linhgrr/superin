# Billing (stub-first) — Design

**Status:** draft for review
**Date:** 2026-09-11
**Author:** Nguyen Bui Tuan Linh (with Claude)

## Goal

Let a user buy Premium end-to-end **without any Google Play Console setup yet**
(no $25 developer account, no product, no service account, no RTDN). Ship the
whole purchase experience — UI, wiring, server verification path, entitlement —
against a dev stub, behind two clean seams so that swapping in real Google Play
Billing later touches only the seam implementations and configuration, never the
UI, the ViewModel, or the entitlement logic.

This closes the product gap surfaced by sub-project 4: Notes ships `premium = true`
but the client has no purchase flow at all, so today no real user can install it —
premium has to be granted by hand in Mongo.

## Non-goals (deferred to the "real" increment)

Explicitly out of scope here, each landing later once the $25 Play Console account
exists:

- `GooglePlayVerifier` — the real `PlayVerifier` calling the Google Play Developer
  API (`purchases.subscriptionsv2.get`).
- The real `BillingClient` wrapping the Play Billing Library.
- RTDN (Real-time Developer Notifications) webhook + Pub/Sub for subscription
  lifecycle (renew / cancel / expire / grace / hold).
- Server-side enforcement of `obfuscatedExternalAccountId` (the client sends it
  now; the stub ignores it — see Security).
- A `subscription/purchases` collection. See "Data model" for why this is
  deliberately NOT built now.

The stub-phase work below (UI, client seam, wiring, the two new Entitlement
fields, the idempotent verify path) is kept **verbatim** by the real increment;
the real increment only *adds* the two seam implementations and RTDN.

## Tech stack / constraints

- Server: FastAPI + MongoDB/Beanie. Client: Kotlin/Compose over Ktor.
- House rules that bind this design: Route/Screen split (a ViewModel is never
  passed into a Screen or a child composable); one cheap LLM model for everyone
  (premium only buys a higher message quota + premium plugins, never a better
  model); entitlement is a fresh DB read on every gated request; test stack is
  JUnit4 + hand-rolled fakes (no MockK, no Turbine); "migrate triệt để" — no
  redundant/compatible/dead code left behind.
- Kotlin/Compose work routes through the repo's `kta-*` tooling; new `@Composable`
  code is produced via `kta-compose-developer` at implementation time.

## Background: what already exists (do not rebuild)

- Entitlement enforcement is complete and prod-grade. `resolve_entitlement`
  (`server/entitlements.py`) is a fresh `find_one` on every gated request, so a
  lapse takes effect immediately; `require_app_entitlement` raises 403
  `premium_required`; `installed_context` gates every plugin route.
- The verification seam exists: `PlayVerifier` is a `Protocol`, `StubPlayVerifier`
  is its dev implementation, `POST /v1/billing/verify` is gated by
  `settings.billing_stub_enabled` (default `False`, a test asserts that default).
- Quota: `server/auth/quota.py` reads the tier; free = 100 msgs/mo, premium =
  2000 (`settings.quota_free_monthly` / `quota_premium_monthly`).

## Architecture: two seams

```
[Buy Premium]
   → BillingClient.launchPurchase(activity, product)      (client seam)
   → purchase arrives on BillingClient.purchases: Flow<List<Purchase>>
   → POST /v1/billing/verify { purchase_token }           (existing endpoint)
   → PlayVerifier.verify(token) -> VerifiedSubscription    (server seam)
   → apply_purchase: bind token to user, set premium_until
   → PlayVerifier.acknowledge(token)
   → verify response returns effective entitlement
   → client refreshes entitlement → premium plugin installs, badge lights
```

| Seam | Stub (this increment) | Real (later) | Swap cost |
|------|-----------------------|--------------|-----------|
| Server `PlayVerifier` | `StubPlayVerifier` | `GooglePlayVerifier` (Play Developer API) | add one class + flip `billing_stub_enabled` |
| Client `BillingClient` | `StubBillingClient` | Play Billing Library wrapper | add one impl + swap the injected instance |

The whole design rests on getting the **shape** of these two seams right now, so
the swap is additive. The two shape decisions that make or break it (both from the
fable review) are: the verifier returns a **struct, not a `bool`**, and the client
seam is a **`Flow` of purchases, not a suspend return value**.

## Server design

### Data model — the key decision

**Recommended: collapse the two derived flags into one expiry field, do not add a
purchases collection.**

`Entitlement` (`server/models.py`) today:

```python
ai_quota_tier: str = "free"     # "free" | "premium"
premium_apps: bool = False
```

Both are fully implied by "is premium active right now", and the product has
exactly one premium tier, so keeping them alongside an expiry would be the
redundant/compatible code the repo rule forbids. Replace them with:

```python
purchase_token: str | None = None    # the Play purchase token, bound to this user
premium_until: datetime | None = None  # Google's expiryTime, stored verbatim (UTC)
```

- `purchase_token`: **unique sparse** index. Because it is optional, the Beanie
  `Settings` needs `keep_nulls = False` (see the repo's known Beanie gotcha) so
  many null-token free users don't collide on the unique index.
- `premium_until`: Google's `expiryTime`, stored verbatim. Google already extends
  it through grace period and pulls it back on hold/pause/expiry, so a single
  comparison is the entire state machine:

```python
def premium_active(self, now: datetime) -> bool:
    return self.premium_until is not None and self.premium_until > now
```

Every consumer derives from `premium_active`:

- `require_app_entitlement` → gate on `ent.premium_active(now)` (was `.premium_apps`).
- `monthly_quota(...)` → takes the bool (or the derived "premium"/"free") instead
  of a stored `ai_quota_tier`; `server/auth/quota.py:15` and `server/agent/api.py:74`
  migrate to `premium_active`.

**Why not a purchases collection now** (the user's first instinct, revised after
the fable review): a second collection buys nothing in the stub phase — its
`state` / `expiry` / `acknowledged` fields have no writer until real RTDN exists,
and inventing an enum for them before RTDN teaches the real states is how the
fields rot or get designed wrong. `premium_until > now` on the one-doc-per-user
read model keeps `resolve_entitlement` a single `find_one` on the hot path (a fact
that changes a few times a year does not deserve a per-request filtered query on a
second collection). Add a collection only if we ever sell more than one concurrent
subscription per user or need purchase history — the product rule needs neither.

**Migration surface (migrate triệt để):** removing `ai_quota_tier` / `premium_apps`
touches ~6 production files (`models.py`, `entitlements.py`, `auth/quota.py`,
`agent/api.py`, `billing.py`, `billing_routes.py`) and ~12 test files that grant
premium in fixtures (`Entitlement(premium_apps=True)` → `Entitlement(premium_until=<future>)`),
including the Notes plugin's tests and the privilege-escalation / conformance
suites. The test changes are mechanical. This ripple is the cost of not leaving a
redundant field behind; it is flagged here for the review to accept or dial back.

### Verifier seam — struct, not bool

```python
@dataclass(frozen=True)
class VerifiedSubscription:
    product_id: str
    state: str                      # Google's SubscriptionState string, verbatim
    expiry_time: datetime
    linked_purchase_token: str | None   # set on upgrade/downgrade/resubscribe
    obfuscated_account_id: str | None   # Google's echo of setObfuscatedAccountId

class PlayVerifier(Protocol):
    async def verify(self, purchase_token: str) -> VerifiedSubscription: ...
    async def acknowledge(self, purchase_token: str) -> None: ...
```

- `verify` **raises** `AppError("purchase_verification_failed", 402)` for a token
  Google rejects; otherwise returns the struct. (The real impl raises on Google
  rejection; the stub never raises.)
- `StubPlayVerifier.verify` returns
  `VerifiedSubscription(product_id="premium_monthly", state="ACTIVE",
  expiry_time=now+30d, linked_purchase_token=None, obfuscated_account_id=None)`.
- `StubPlayVerifier.acknowledge` is a no-op.
- No `acknowledged` field is stored: Play is the source of truth. On the client's
  next `queryPurchasesAsync` an unacknowledged purchase re-posts, the server
  re-verifies (idempotently) and re-acknowledges.

Why struct now: `verify -> bool` bakes "verified = premium forever" into the whole
stub UX — the client never sees lapse/expiry/resubscribe, making them a post-swap
feature with no stub to exercise them. Changing the return type later is ~20 lines;
retrofitting lapse into a finished client is a feature.

### `apply_purchase` — bind the token, idempotent by token

```python
async def apply_purchase(user_id, purchase_token, verifier) -> Entitlement:
    sub = await verifier.verify(purchase_token)          # raises 402 if invalid
    owner = await Entitlement.find_one(Entitlement.purchase_token == purchase_token)
    if owner is not None and owner.user_id != user_id:
        raise AppError("purchase_already_claimed", status_code=409)
    ent = (await Entitlement.find_one(Entitlement.user_id == user_id)) \
          or Entitlement(user_id=user_id)
    ent.purchase_token = purchase_token
    ent.premium_until = sub.expiry_time
    ent.updated_at = utc_now()
    await ent.save()
    await verifier.acknowledge(purchase_token)
    return ent
```

- **Token bound to a user under the unique index** — the trust-boundary check the
  real verifier does *not* do (`verify` answers "is this a valid Google token",
  not "does it belong to this caller"). Without it, one leaked token would grant
  premium to N accounts the day the real verifier ships. This directly serves the
  standing "entitlement checks must be prod-grade to prevent privilege escalation"
  constraint.
- **Idempotent**: the same user re-posting the same token is a no-op re-grant (the
  reconciliation loop and 3-day acknowledge retry depend on this); a *different*
  user posting a claimed token gets 409 `purchase_already_claimed`.
- `linkedPurchaseToken` (upgrade/downgrade/resubscribe) supersedes the old token
  on the same Entitlement — handled by the real increment; the field is carried on
  the struct now so no reshape is needed.

### Endpoint

`POST /v1/billing/verify { purchase_token }` stays gated by `billing_stub_enabled`
(503 `billing_disabled` when off). Response returns the effective entitlement so
the client updates without a second round trip:

```json
{ "premium_active": true, "premium_until": "2026-10-11T..Z" }
```

## Client design

### The `BillingClient` seam — a Flow, not a suspend return

Play never returns a purchase from `launchBillingFlow`; it delivers purchases
through a global `PurchasesUpdatedListener` and through `queryPurchasesAsync` on
connect/resume. The abstraction must match that or the real wrapper is a fight:

```kotlin
interface BillingClient {
    val products: StateFlow<List<BillingProduct>>   // mimics queryProductDetails
    val purchases: Flow<List<Purchase>>             // listener + query, one stream
    fun launchPurchase(activity: Activity, product: BillingProduct)  // returns nothing
}
data class BillingProduct(val id: String, val title: String, val displayPrice: String)
data class Purchase(val token: String, val productId: String, val acknowledged: Boolean)
```

`StubBillingClient`: `products` emits one fake `premium_monthly` product;
`launchPurchase` emits a fake `Purchase(token=UUID, acknowledged=false)` into
`purchases`. The real impl wraps the Play Billing Library, emitting real purchases
into the same `purchases` flow. `enablePendingPurchases()` (real impl) is
mandatory; PENDING purchases are not granted.

### BillingViewModel + purchase screen (Route/Screen)

- `BillingViewModel(billing: BillingClient, http: PlatformHttp)` collects
  `billing.purchases`; for each PURCHASED purchase it POSTs `/v1/billing/verify`
  and, on success, triggers an entitlement refresh. It exposes a `uiState` with
  the product list, an in-flight flag, and an error.
- `BillingRoute` obtains the ViewModel, `collectAsStateWithLifecycle()`, owns
  navigation, and calls `BillingScreen(uiState, onSubscribe = ..., onClose = ...)`.
  `BillingScreen` is pure.
- The screen must tolerate, from day one, an empty `products` list and a
  `BILLING_UNAVAILABLE` state (devices with no Play Store), because the stub does
  not produce those on its own but the real impl will.

### Entry points (two, no more)

1. **Install on a premium plugin the user does not own** (Store / Apps). Today
   that path dead-ends at the `premium_required` error; instead it opens the
   purchase screen. `premium_required` remains the fallback for any other route.
2. **Profile → "Upgrade to Premium"** — a standard, cheap second entrance.

### Reconciliation loop (built in the stub phase, used forever)

On `onStart` / `onResume`, any purchase that is PURCHASED and not acknowledged is
POSTed to `/v1/billing/verify`. This is both the retry against the 3-day
auto-refund window and the "restore purchases" behaviour. It relies on
`apply_purchase` being idempotent by token.

### Security: obfuscated account id

The client sets `setObfuscatedAccountId(user_id)` (HMAC it — `user_id` may be PII)
when launching a purchase, so the real verifier can later reject a token whose
`obfuscatedExternalAccountId` does not match the caller. Threaded now (the stub
ignores it) because it changes the client call and we do not want to reshape it
later.

## Error handling

- `billing_stub_enabled` off → 503 `billing_disabled` (unchanged). Never enabled
  in prod; the existing default-false test stays.
- Token already claimed by another user → 409 `purchase_already_claimed`,
  surfaced as a distinct client message (not "check your connection").
- `BILLING_UNAVAILABLE` / empty products → the screen says Premium is unavailable
  on this device rather than showing a dead Subscribe button.
- A failed `verify` POST leaves the purchase unacknowledged, so the reconciliation
  loop retries it on next resume — no lost-but-paid state.

## Testing (JUnit4 + hand-rolled fakes; pytest for server)

Server (`server/tests/test_billing.py` extended):
- `verify` returns the struct; `apply_purchase` sets `premium_until` + `purchase_token`.
- Idempotency: same user + same token re-post is a no-op; a different user + same
  token → 409.
- `premium_until` in the past → `premium_active` is false → premium plugin gate
  returns 403 and quota falls to free (the "cancel keeps access until period end,
  only refund is immediate" semantics).
- `acknowledge` is called after a successful grant.
- The default-false `billing_stub_enabled` gate test stays green.

Client:
- `BillingViewModel` over a `FakeBillingClient` that emits a purchase into its
  flow → asserts a `verify` POST fires and entitlement refreshes; a 409 surfaces
  the claimed-token message; a failed POST leaves it for retry.
- Robolectric Compose test of `BillingScreen`: product list renders and Subscribe
  fires; empty-products / `BILLING_UNAVAILABLE` renders the unavailable state.

Manual end-to-end (emulator, dev stub): tap Install on Notes → purchase screen →
Subscribe → Notes installs, badge lights.

## Decided

**Migration depth (2026-09-11): full collapse.** `ai_quota_tier` and `premium_apps`
are removed entirely; `premium_until` is the single source of truth, and every
consumer derives `premium_active` from it. The ~18-file ripple (6 production, ~12
test-fixture) is accepted as the cost of leaving no redundant field behind.

## Config vs per-user state (not moved by this work)

Two layers, kept separate; the migration touches only the second:

- **What premium is worth / which apps are premium** — config, unchanged. Quota
  numbers live in `server/config.py` (`quota_free_monthly`, `quota_premium_monthly`,
  env-overridable via `SUPERIN_QUOTA_*`); a plugin's `premium = true` lives in its
  own `app.toml`; `billing_stub_enabled` is a `config.py` flag
  (`SUPERIN_BILLING_STUB_ENABLED`). The subscription's product id + price come from
  Play Console in the real world; in the stub they are a constant in
  `StubBillingClient`.
- **Whether a given user has premium, and until when** — the per-user `Entitlement`
  document in Mongo. This is the only layer the migration changes; it does not move
  any quota number or any `app.toml` premium flag.
