# Billing (real Play) — Design

**Status:** reviewed (Fable) + revised — ready for implementation plan
**Date:** 2026-09-16 (rev. 2026-09-17 after Fable review)
**Author:** Nguyen Bui Tuan Linh (with Claude)
**Follows:** [Billing (stub-first) — Design](2026-09-11-billing-stub-first-design.md)

## Goal

Swap the billing stub for real Google Play Billing (subscriptions) end-to-end: a
real user buys Premium against Google Play, the server grants entitlement only
after verifying with Google, and the subscription lifecycle (renew / cancel /
grace / hold / expire / refund / upgrade) keeps `premium_until` correct via RTDN.

Additive on the *server* — the `premium_until` entitlement model,
`resolve_entitlement`, and `/v1/billing/verify`'s external shape are unchanged.
**Not** additive on the *client*: the `BillingClient` seam gains a purchase
**outcome** signal, because the real Play sheet reports cancel / already-owned /
unavailable with no purchase, and the stub-era seam would lock the paywall on the
most common path (Fable P1-3).

## Scope

1. **`GooglePlayVerifier`** — real `PlayVerifier` over `google-auth` + `httpx`
   (async, no new heavy dep), calling `purchases.subscriptionsv2.get` and
   `purchases.subscriptions.acknowledge`.
2. **Verifier selection** by config; boot refuses a contradictory config.
3. **Purchase validation + `obfuscatedExternalAccountId` binding** in `apply_purchase`.
4. **RTDN webhook** `POST /v1/billing/rtdn` — OIDC-authenticated, grants on the
   owner Google returns, re-verifies on every event.
5. **`PlayBillingClient`** — real `BillingClient` wrapping the Play Billing
   Library, with an outcome signal; client learns its own `user_id`.

## Non-goals

- No second premium tier / multiple concurrent subs per user / purchase-history
  UI → **no `purchases` collection** (see Data model).
- No proration/offers/trials beyond one monthly base plan (Play-Console config
  + `premium_product_id`, added later without code).
- Grace/hold *UX* (deep-link to fix payment) is out; the entitlement is still
  correct, only the in-app messaging is deferred.

## Prerequisites (external)

Code is written and unit-tested first; these gate only end-to-end testing.

- **Play Console**: app `com.superin.app` on **internal testing** (signed AAB), a
  **subscription** `premium_monthly` (monthly base plan + price), **license
  testers**.
- **GCP `superin-507610`**: enable **Google Play Android Developer API**; a
  **dedicated billing service account** + JSON key (gitignored, beside the FCM
  key), **granted in Play Console → Users and permissions / API access** ("View
  financial data" + "Manage orders and subscriptions"). Note the known lag:
  permissions may not take effect until a product is re-saved.
- **RTDN**: a **Pub/Sub topic** (Play granted publish), a **push subscription** to
  `https://superin-api.rinkuzu.app/v1/billing/rtdn` carrying an **OIDC token**
  (audience + a dedicated push service account), and the topic set in Play Console
  → Monetization setup → RTDN. Reachable via the Cloudflare tunnel (see Deployment).

## Architecture

```
[Buy]     PlayBillingClient.launchPurchase(activity, product, obfuscatedAccountId=user_id)
          → onPurchasesUpdated → outcome (OK+purchase | USER_CANCELED | ITEM_ALREADY_OWNED | …)
          → OK: POST /v1/billing/verify { purchase_token }
          → GooglePlayVerifier.verify → VerifiedSubscription (validated)
          → apply_purchase: check product+expiry+owner, bind token, set premium_until, acknowledge
          → non-OK: VM clears in-flight, shows the mapped message (no dead paywall)

[Lifecycle] Google Play → Pub/Sub push → POST /v1/billing/rtdn (OIDC-verified)
          → owner = Entitlement by token, else obfuscatedExternalAccountId, else linkedPurchaseToken's doc
          → re-verify (current truth) → apply_purchase(owner, token) → premium_until + acknowledge
          → truly unknown/no-owner → 200 no-op
```

## Server design

### `VerifiedSubscription` + `PlayVerifier` (reshaped)

`acknowledge` needs the product id, and the caller must know whether Play already
acknowledged; the stub-era shape hid both. Reshape now (cheap — a field and an
argument in the fakes):

```python
@dataclass(frozen=True)
class VerifiedSubscription:
    product_id: str
    state: str                      # Google's SubscriptionState string, verbatim
    expiry_time: datetime
    linked_purchase_token: str | None
    obfuscated_account_id: str | None
    acknowledged: bool              # from acknowledgementState

class PlayVerifier(Protocol):
    async def verify(self, purchase_token: str) -> VerifiedSubscription: ...
    async def acknowledge(self, product_id: str, purchase_token: str) -> None: ...
```

### `GooglePlayVerifier`

- Auth: `google.oauth2.service_account.Credentials` from the JSON key, scope
  `androidpublisher`, refreshed to a bearer token; called over the repo's `httpx`
  (async). No `google-api-python-client` (sync/httplib2, untestable with
  `httpx.MockTransport`, +5 deps).
- `verify`: `GET .../purchases/subscriptionsv2/tokens/{token}`. Parse the body
  through a **small pydantic model** with **optional** `expiryTime` /
  `acknowledgementState` so a PENDING line item is `None`, not a `KeyError`. Map:
  `product_id`←`lineItems[-1].productId`, `state`←`subscriptionState`,
  `expiry_time`←latest `lineItems[].expiryTime`, `linked_purchase_token`,
  `obfuscated_account_id`←`externalAccountIdentifiers.obfuscatedExternalAccountId`,
  `acknowledged`←`acknowledgementState == ACKNOWLEDGED`.
- **Error mapping (Fable P1-2 — do not blanket-402):**
  - `400 / 404 / 410` (malformed / unknown / no-longer-valid token) →
    `AppError("purchase_verification_failed", 402)`.
  - `401 / 403 / 429 / 5xx / timeout` → `AppError("service_unavailable", 503)`
    **retryable**, with an error log of Google's reason string. (401/403 = our SA
    misconfigured — the #1 first-deploy failure; blanket-402 would refund every
    buyer.)
- `acknowledge(product_id, token)`: `POST .../purchases/subscriptions/{product_id}/tokens/{token}:acknowledge`.
  **Skipped when already acknowledged.** Errors are **caught and logged, never
  raised** — the entitlement is already persisted; Play still reports it
  unacknowledged so the reconcile loop / next RTDN re-acks; if it truly never
  acks, Play refunds, which is correct.

### Verifier selection + boot guard

Build the verifier once at startup onto `app.state.play_verifier`, injected via a
tiny `Depends` (tests override it — no monkeypatching):

- `billing_stub_enabled` → `StubPlayVerifier` (dev only).
- else SA file configured → `GooglePlayVerifier`.
- else → `503 billing_disabled`.
- **Boot refuses** if `billing_stub_enabled` **and** the SA file are both set
  (contradictory → would grant free premium in prod).

### `apply_purchase` — validate at the trust boundary, then bind

`verify` answers "valid Google token", not "belongs to this caller" nor "grants
premium". Add, before any write:

- **Product**: `sub.product_id != settings.premium_product_id` → `402` (no write).
  Silently wrong the day a second SKU exists otherwise.
- **Freshness**: `sub.expiry_time <= now` → `402` (no write). Prevents an EXPIRED
  token that matches the caller from overwriting their *live* token/expiry — a
  self-wipe the client never repairs (the live token is already acknowledged and
  never re-posted).
- **Owner** (`sub.obfuscated_account_id`):
  - equals `user_id` → bind.
  - present but `!= user_id`:
    - `await User.get(other)` is `None` (owner deleted) → treat token as
      **unbound**, fall through to the unique-index first-poster rule.
    - else → `403 purchase_account_mismatch`.
  - `None` (a resubscribe launched from Play's subscription center carries no
    obfuscated id — a real prod path, not just the stub): prefer the owner named
    by `linked_purchase_token`'s bound doc; else first-poster-wins under the
    unique index. Stated deliberately.
- Then the existing verify-then-`find_one_and_update` upsert (unique
  `purchase_token` → `409 purchase_already_claimed`), the post-write
  `ensure_account_active`, and `acknowledge(sub.product_id, token)` **when not
  already acknowledged**.

### Account deletion cancels the subscription (Fable P1-4)

`Entitlement` is in `_CORE_OWNED`, so account deletion drops the doc — but Play
keeps billing monthly, and a later RTDN for that token has no local owner. The
deletion flow (`server/account.py`) must, **before** dropping the Entitlement,
call `purchases.subscriptions.cancel` (stop renewal; or `subscriptionsv2.revoke`
to also refund) when `Entitlement.purchase_token` is set. Best-effort: a Play API
failure is logged, not fatal to deletion. This also means the deleted user's token
never resurrects premium, and `apply_purchase`'s deleted-owner fallback (above)
covers the race where an in-flight RTDN arrives during deletion.

### RTDN endpoint `POST /v1/billing/rtdn`

- **Auth (Fable P1-5 — email is load-bearing):** verify the Pub/Sub push
  `Authorization: Bearer <OIDC JWT>` with `google.oauth2.id_token.verify_oauth2_token`
  over `run_in_threadpool` (mirroring `server/auth/google.py`, already a dep,
  already skew-tuned): audience = `billing_rtdn_audience`, `email ==
  billing_rtdn_service_account_email` **and** `email_verified`, issuer in
  `{accounts.google.com, https://accounts.google.com}`. If either config is empty
  the route refuses everything with `unauthorized` (401). **Does not use
  `get_app_context`.** Also check the notification's `packageName` == config.
- **Handler** — one path for every kind (Fable P1-1, P2-6):
  1. Decode `message.data` (base64 JSON `DeveloperNotification`).
  2. `subscriptionNotification` → owner = Entitlement-by-token, else the token's
     `obfuscatedExternalAccountId` from a `verify`, else `linkedPurchaseToken`'s
     bound doc. Owner resolved → `ensure_account_exists(owner)` then
     `apply_purchase(owner, token, verifier)` (re-verify → set `premium_until` →
     acknowledge). This is what acknowledges a `SUBSCRIPTION_PURCHASED` the client
     never got to POST, closing the 3-day auto-refund hole. Truly no owner → 200
     no-op.
  3. `testNotification` / unknown kinds (`oneTimeProductNotification`, …) → 200.
  4. **No `voidedPurchaseNotification` special case** — a refund without revoke
     leaves the sub ACTIVE (still entitled); a refund *with* revoke also fires
     `SUBSCRIPTION_REVOKED`, and re-verify pulls `premium_until` to the past on
     its own.
- **Idempotency & ordering**: every event re-verifies against the API (current
  truth), so duplicate/out-of-order deliveries are safe with no dedup store.
  Return `2xx` to ack; `5xx` only on transient failure to force Pub/Sub retry.
- **`route(include_in_schema=False)`** so no RTDN DTO leaks into
  `platform-sdk/generated` and trips the codegen drift gate.

### Data model — still no `purchases` collection

One `Entitlement` doc per user (`premium_until`, unique-sparse `purchase_token`).
Token replacement is correct because `$set purchase_token` frees the old token
from the unique index, so an upgrade/downgrade/resubscribe (new token +
`linkedPurchaseToken`) rebinds cleanly. A second collection has no writer and
would only re-introduce the ordering problems re-verify already avoids.

### Config / secrets (all `SUPERIN_` env)

- `GOOGLE_PLAY_PACKAGE_NAME` = `com.superin.app`
- `GOOGLE_PLAY_SERVICE_ACCOUNT_FILE` = JSON key path (gitignored)
- `PREMIUM_PRODUCT_ID` = `premium_monthly`
- `BILLING_RTDN_AUDIENCE`, `BILLING_RTDN_SERVICE_ACCOUNT_EMAIL`
- `billing_stub_enabled` stays, default `False`; boot-guard against stub+SA.

## Client design (seam changes — not purely additive)

### `BillingClient` seam gains an outcome (Fable P1-3)

`onPurchasesUpdated` fires for **every** attempt, often with no purchase. Add a
terminal outcome stream so the ViewModel can clear its in-flight flag:

```kotlin
sealed interface PurchaseOutcome {
    data class Success(val purchases: List<Purchase>) : PurchaseOutcome
    data object Canceled : PurchaseOutcome
    data object AlreadyOwned : PurchaseOutcome
    data class Failed(val code: Int) : PurchaseOutcome   // BillingResponseCode
}
interface BillingClient {
    val products: StateFlow<List<BillingProduct>>
    val outcomes: Flow<PurchaseOutcome>                  // was: purchases: Flow<List<Purchase>>
    fun launchPurchase(activity: Activity, product: BillingProduct)
}
```

`StubBillingClient` and the test `FakeBillingClient` update to emit `Success`;
add a fake that emits `Canceled` for the VM test.

### `BillingViewModel`

- Collects `outcomes`: `Success` → POST `/verify` per purchase (unchanged);
  `Canceled` → clear in-flight silently; `AlreadyOwned` → clear + a distinct
  message; `Failed` → clear + generic message.
- **Remembers tokens that got 403 / 409** and stops re-posting them this session,
  so the reconcile-on-resume loop doesn't repaint a red error on every open of an
  unacknowledgeable/claimed token.

### `PlayBillingClient`

- Dep `com.android.billingclient:billing-ktx` pinned in `libs.versions.toml`
  (≥ Play's current minimum; BL 7+ needs
  `enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts()... )`).
- Connection with reconnect; `products` from `queryProductDetailsAsync`
  (`premium_monthly`), empty on `BILLING_UNAVAILABLE`; `outcomes` from the global
  listener + `queryPurchasesAsync` on connect/resume; `enablePendingPurchases`;
  PENDING never surfaced as Success.
- `launchPurchase`: `launchBillingFlow` with the offer token +
  `setObfuscatedAccountId(userId)`; **refuses when `userId` is null** (else a
  None-id purchase silently falls back to first-poster-wins).

### Client learns its `user_id` (Fable P2-9)

`AppGraph` currently passes `obfuscatedAccountId = { null }`; nothing on the
client holds a user id. Return `user_id` in `TokenPair` from sign-in **and**
refresh (server already has `str(user.id)`), persist it beside the tokens in
`TokenStore`, and feed it to `PlayBillingClient`.

## Error handling + codes

- New platform codes **`purchase_verification_failed`** (402) and
  **`purchase_account_mismatch`** (403) registered in `PLATFORM_ERROR_CODES`
  (`server/errors.py`), `ErrorMessages.kt` + `ErrorMessagesTest.kt`, and
  `values/`+`values-vi/` — else `test_error_codes.py` fails on first raise. Reuse
  existing `service_unavailable` (503), `billing_disabled` (503), `unauthorized`
  (401, RTDN auth), `purchase_already_claimed` (409).
- Client: 403/409 are **terminal** for that token (see VM); 402/503 leave the
  purchase unacknowledged for the reconcile loop.

## Testing (pytest server; JUnit4 + fakes client)

- `GooglePlayVerifier` over `httpx.MockTransport`: mapping from recorded
  `subscriptionsv2` JSON; `404`→402, `403`→503, PENDING (no `expiryTime`)→no
  crash; acknowledge skipped when `acknowledged`; ack error logged not raised.
- `apply_purchase`: product mismatch→402; `expiry<=now`→402 no write; owner
  match→grant; mismatch with existing owner→403; mismatch with **deleted**
  owner→first-poster; `None` obfuscated + `linkedPurchaseToken`→owner; 409 kept.
- RTDN: fake OIDC verifier + fake `PlayVerifier`; known token re-verifies + moves
  `premium_until`; **unknown token with obfuscated id → grants + acks the owner**;
  no owner→200; bad/empty-config auth→401; wrong `packageName`→ignored.
- Verifier selection + boot guard (stub+SA → refuse boot).
- Existing default-false `billing_stub_enabled` gate + stub tests stay green
  (align the stub's `state` to `"SUBSCRIPTION_STATE_ACTIVE"` if any guard reads it).
- Client: `BillingViewModel` over fakes — `Success`→verify+refresh; `Canceled`→
  in-flight cleared; 409→claimed message + no re-post. `PlayBillingClient` is a
  thin adapter (not unit-tested without the SDK); extract mapping to a pure fn if
  worth a test.
- Manual e2e (internal testing + license tester): buy→premium; cancel→RTDN→lapse.

## Deployment

superin runs as its **own** Docker Compose stack under `/opt/superin` on the
`rinkuzu-api-prod` VPS (Ubuntu 22.04, 8 vCPU, 7.8 GiB; already runs a Cloudflare
tunnel for rinkuzu), mirroring rinkuzu's hardened compose (cap_drop ALL,
no-new-privileges, resource limits, healthcheck, secrets via `env_file` under
`/opt/superin/secrets/`, never in git):

- **`superin-api`** — `uvicorn server.main:create_app`, bound to `127.0.0.1:8000`
  in the stack network. `SUPERIN_MONGODB_URI` → **MongoDB Atlas M0** (external;
  the box is RAM-tight under the rinkuzu AI service — no local Mongo).
- **`superin-cloudflared`** — its **own** tunnel, ingress
  `superin-api.rinkuzu.app → http://superin-api:8000` + a DNS route on the
  existing `rinkuzu.app` Cloudflare zone. Add a WAF/bot-fight exception for
  `/v1/billing/rtdn` so Google's pusher isn't challenged.
- **App build**: change the **release** `SERVER_BASE_URL` in `app/build.gradle.kts`
  from `https://api.superin.app` to `https://superin-api.rinkuzu.app` (no
  `superin.app` domain yet); debug stays `10.0.2.2:8000` (overridable).
- **Pub/Sub ops**: `ackDeadlineSeconds` ≥ handler timeout (Play API + Mongo cold
  start can exceed the 10s default → duplicate redelivery), exponential-backoff
  retry, a **dead-letter topic**, and an alert on 401 volume.

## Decided

- Real Play **subscription** `premium_monthly`; `premium_until` the single source
  of truth; **re-verify on every RTDN** as the idempotency strategy.
- **`google-auth` + `httpx`** (not `google-api-python-client`).
- **`obfuscatedAccountId = plain user_id`** (opaque ObjectId; server compares to
  its own id — an APK-side HMAC key adds nothing).
- **Server-side acknowledge**; **no `purchases` collection**.
- **Dedicated billing service account**; host `rinkuzu-api-prod` +
  `superin-api.rinkuzu.app`; **MongoDB Atlas M0**.
- **Client seam changes** (outcome signal + `user_id`) — server stays additive.

## Known limitation (documented, accepted)

`/verify` and RTDN both write "truth as of my read"; last-writer-wins can regress
`premium_until` by one period if a client read predates a renewal. Rare (the
client only posts unacknowledged purchases, i.e. at purchase time) and self-heals
on the next event. **Not** fixed with `$max`, which would break revoke/hold
(those legitimately move the expiry backward).
