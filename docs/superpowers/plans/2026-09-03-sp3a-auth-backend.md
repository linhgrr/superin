# Sub-project 3a — Google-only Auth + Entitlement (backend) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the provisional `X-Device-Id` identity with real Google Sign-In + JWT on the backend, and enforce entitlement/quota server-side, so no caller can spoof identity or exceed their tier.

**Architecture:** A user signs in with a Google ID token verified server-side (`google-auth`); the backend issues a short access JWT plus a rotating, reuse-detecting refresh token (stored hashed). `get_app_context` — the single dependency every plugin/store/chat route already uses — switches from reading `X-Device-Id` to verifying the `Authorization: Bearer` access token, so every consumer inherits real identity with no call-site change. Subscription state resolves to entitlements (`ai_quota_tier`, `premium_apps`) read from the DB at request time; Play Billing verification sits behind a `PlayVerifier` seam whose only implementation for now is a config-gated dev stub.

**Tech Stack:** Python 3.13, FastAPI, Beanie/MongoDB, `PyJWT` (access/refresh JWT), `google-auth` (Google ID-token verification), stdlib `hashlib`/`secrets` (refresh-token hashing — a 256-bit random token needs no argon2), existing `server/ratelimit.py` for quota.

**Spec:** `docs/superpowers/specs/2026-09-02-superin-platform-design.md` section 5 (see the MVP-scope banner under "### Auth": Google-only, no password, no email provider; Ca A/B/D/G do not apply; Ca C/E/F do).

## Global Constraints

- **Google-only MVP.** No username/password, no email provider, no argon2. Do not build register/login/reset endpoints. (spec §5 MVP banner)
- **Never trust the client for identity or entitlement.** Email comes only from the verified Google token, never the request body. Entitlement is read from the DB at request time, never from JWT claims — a cancelled sub with a live token must not retain access. (spec §5 Entitlement 1–2)
- **`google_sub` is the identity key, not email.** Email is display/link only; a Google email change must not lose the login. (spec §5 Account model)
- **Refresh tokens: rotate on every use, store only a hash, detect reuse → revoke the whole family.** (spec §5 Ca E)
- **Atomic quota:** one `find_one_and_update` with a `used < limit` filter — reuse `server/ratelimit.consume`. Never read-then-write. (spec §5 Entitlement 3)
- **Every error is `{"error": {"code", "params", "request_id"}}`; raise `AppError`, never `HTTPException`.** `params` values are sanitised for you by `server/errors.py`. (established SP2)
- **Nothing touches the database at import time.** DB access lives inside request handlers / async functions. (established SP1)
- **Backend is the codegen source of truth.** Any Pydantic response model changes the OpenAPI schema → run `uv run python tools/codegen/generate.py` and commit regenerated Kotlin in the same task; the CI gate is `git add -A && git diff --cached --exit-code`.
- **Isolation lint must stay green:** `uv run python tools/lint/check_isolation.py` exit 0. Auth is platform code, not a plugin.
- **All tasks run under `uv`:** `uv run pytest` from the repo root. Baseline on branch `feat/sp3-auth` at plan start: **188 passed / 1 skipped**.
- **Migrations run via `uv run python -m beanie.executors.migrate migrate ...`, not the `beanie` console-script** (a migration imports `server.*`; only `-m` puts the repo root on `sys.path`).
- **`AppContext` shape stays `{user_id: str}`.** Do not add fields to it — the whole point of the identity swap is that consumers are untouched.
- **Pyright in this repo emits false "unresolved import" / "not accessed" diagnostics** for `fastapi`/`pydantic`/`server.*`/`beanie`/decorator-registered handlers. Verify every diagnostic against the file; never change code solely to satisfy Pyright.
- **Invoke `ponytail:ponytail` (full) before writing code in every task.** Stdlib and installed deps first; shortest working diff; no speculative abstraction. The `PlayVerifier` seam is the one deliberate interface (it has a real second implementation coming), and is explicitly in scope.

---

### Task 1: Auth dependencies and settings

**Files:**
- Modify: `pyproject.toml`
- Modify: `server/config.py`
- Modify: `.env.example`
- Test: `server/tests/test_auth_config.py`

**Interfaces:**
- Produces: `Settings.jwt_secret: str`, `Settings.jwt_access_ttl_seconds: int`, `Settings.jwt_refresh_ttl_seconds: int`, `Settings.google_client_id: str`, `Settings.quota_free_monthly: int`, `Settings.quota_premium_monthly: int`, `Settings.billing_stub_enabled: bool`. New deps `pyjwt` and `google-auth` importable.

- [ ] **Step 1: Write the failing test**

`server/tests/test_auth_config.py`:

```python
from server.config import Settings


def test_auth_settings_have_safe_defaults():
    s = Settings()
    # A blank signing secret must never silently sign real tokens; the auth
    # service refuses to start on it (Task 3), but the default is blank so a
    # real value must be provided by env, not baked into the image.
    assert s.jwt_secret == ""
    assert 0 < s.jwt_access_ttl_seconds <= 3600      # short access token
    assert s.jwt_refresh_ttl_seconds >= 7 * 24 * 3600
    assert s.google_client_id == ""
    assert s.quota_free_monthly > 0
    assert s.quota_premium_monthly > s.quota_free_monthly
    # Stub billing must default OFF so a real deployment cannot accidentally
    # grant free premium; local/dev turns it on explicitly.
    assert s.billing_stub_enabled is False


def test_auth_libs_importable():
    import jwt  # PyJWT
    from google.oauth2 import id_token  # google-auth

    assert hasattr(jwt, "encode") and hasattr(jwt, "decode")
    assert hasattr(id_token, "verify_oauth2_token")
```

- [ ] **Step 2: Run to verify it fails**

Run: `uv run pytest server/tests/test_auth_config.py -v`
Expected: FAIL — `ModuleNotFoundError: No module named 'jwt'` and missing Settings fields.

- [ ] **Step 3: Add dependencies**

```bash
uv add pyjwt google-auth
```

- [ ] **Step 4: Add the settings**

In `server/config.py`, append to `Settings`:

```python
    # Auth (sub-project 3). Blank secret is intentional: the auth service
    # refuses to run without a real SUPERIN_JWT_SECRET, so nothing ships a
    # baked-in signing key. Access token stays short; entitlement is re-read
    # from the DB on every request, so a stale access token cannot retain a
    # cancelled subscription's access.
    jwt_secret: str = ""
    jwt_access_ttl_seconds: int = 900          # 15 minutes
    jwt_refresh_ttl_seconds: int = 30 * 24 * 3600
    google_client_id: str = ""

    # AI-message quota per calendar-ish month, by entitlement tier.
    quota_free_monthly: int = 100
    quota_premium_monthly: int = 2_000

    # Dev-only: when true, POST /v1/billing/verify grants a premium
    # entitlement without calling the real Google Play Developer API. MUST be
    # false in any real deployment (the default enforces that).
    billing_stub_enabled: bool = False
```

- [ ] **Step 5: Document env vars**

Append to `.env.example` (match the existing commented-override style; do not touch existing lines):

```bash
# Auth (sub-project 3). Required in any real deployment.
# SUPERIN_JWT_SECRET=<a long random string; generate with: openssl rand -hex 32>
# SUPERIN_GOOGLE_CLIENT_ID=<your OAuth web client id>.apps.googleusercontent.com
# SUPERIN_JWT_ACCESS_TTL_SECONDS=900
# SUPERIN_JWT_REFRESH_TTL_SECONDS=2592000
# SUPERIN_QUOTA_FREE_MONTHLY=100
# SUPERIN_QUOTA_PREMIUM_MONTHLY=2000
# Dev only — grants premium without real Play verification. Never true in prod.
# SUPERIN_BILLING_STUB_ENABLED=false
```

- [ ] **Step 6: Run to verify it passes**

Run: `uv run pytest server/tests/test_auth_config.py -v`
Expected: PASS (2 tests).

- [ ] **Step 7: Commit**

```bash
git add pyproject.toml uv.lock server/config.py .env.example server/tests/test_auth_config.py
git commit -m "feat(auth): add pyjwt/google-auth deps and auth settings"
```

---

### Task 2: Extend the User model for Google identity

**Files:**
- Modify: `server/models.py`
- Create: `server/migrations/20260903120000_user_google_identity.py`
- Test: `server/tests/test_user_model.py`

**Interfaces:**
- Produces: `User` gains `google_sub: str | None`, `email_normalized: str | None`, `email_original: str | None`, `created_at: datetime`, `updated_at: datetime`. `device_id` becomes `str | None` (was required). New unique-sparse index on `google_sub`.

**Why device_id becomes optional:** a user now originates from a Google sign-in, not a device. `device_id` survives only as the key for the one-time data claim in Task 8 and is dropped from identity entirely.

- [ ] **Step 1: Write the failing test**

`server/tests/test_user_model.py`:

```python
from server.models import User


def test_user_supports_google_identity_fields():
    u = User(google_sub="sub-123", email_normalized="a@b.com", email_original="A@b.com")
    assert u.google_sub == "sub-123"
    assert u.device_id is None  # no longer required


def test_google_sub_index_is_unique_and_sparse():
    # Sparse: many device-only users (google_sub=None) must not collide on a
    # unique index over a null field.
    names = {tuple(k for k, _ in ix.document["key"].items()): ix.document
             for ix in User.get_settings().indexes}
    gsub = names[("google_sub",)]
    assert gsub.get("unique") is True
    assert gsub.get("sparse") is True
```

- [ ] **Step 2: Run to verify it fails**

Run: `uv run pytest server/tests/test_user_model.py -v`
Expected: FAIL — `google_sub` not a field / index missing.

- [ ] **Step 3: Extend the model**

In `server/models.py`, replace the `User` class with:

```python
from datetime import datetime, timezone


def _utcnow() -> datetime:
    return datetime.now(timezone.utc)


class User(Document):
    # device_id: provisional SP1 identity, now optional. Kept only as the key
    # for the one-time device-data claim (SP3 Ca F); never an identity source.
    device_id: str | None = None
    google_sub: str | None = None
    email_normalized: str | None = None
    email_original: str | None = None
    created_at: datetime = Field(default_factory=_utcnow)
    updated_at: datetime = Field(default_factory=_utcnow)

    class Settings:
        name = "users"
        indexes = [
            IndexModel([("device_id", 1)], unique=True, sparse=True),
            IndexModel([("google_sub", 1)], unique=True, sparse=True),
        ]
```

Add `from pydantic import Field` to the imports. Note `device_id`'s index gains `sparse=True` because it is now nullable — a unique non-sparse index would reject a second null.

- [ ] **Step 4: Migration**

`server/migrations/20260903120000_user_google_identity.py`:

```python
"""Add sparse unique index on users.google_sub and make device_id sparse.

init_beanie builds indexes from Settings on startup, but an existing
deployment's `users` collection already has a non-sparse unique index on
device_id; this migration drops and recreates it as sparse and adds the
google_sub index, so a running deployment converges without a restart-only
window. Run:
    uv run python -m beanie.executors.migrate migrate -uri "$SUPERIN_MONGODB_URI" -db superin -p server/migrations
"""

from beanie import free_fall_migration

from server.models import User


class Forward:
    @free_fall_migration(document_models=[User])
    async def add_google_identity_indexes(self, session):
        coll = User.get_motor_collection()
        existing = await coll.index_information()
        if "device_id_1" in existing and not existing["device_id_1"].get("sparse"):
            await coll.drop_index("device_id_1")
        await coll.create_index("device_id", unique=True, sparse=True)
        await coll.create_index("google_sub", unique=True, sparse=True)


class Backward:
    @free_fall_migration(document_models=[User])
    async def drop_google_identity_indexes(self, session):
        coll = User.get_motor_collection()
        existing = await coll.index_information()
        if "google_sub_1" in existing:
            await coll.drop_index("google_sub_1")
```

- [ ] **Step 5: Run tests + codegen gate**

Run: `uv run pytest server/tests/test_user_model.py -v` → PASS.
Run: `uv run python tools/codegen/generate.py && git add -A && git diff --cached --exit-code` — `User` is not a response DTO, so expect no drift; if there is any, stop and report.

- [ ] **Step 6: Commit**

```bash
git add server/models.py server/migrations/20260903120000_user_google_identity.py server/tests/test_user_model.py
git commit -m "feat(auth): user model carries google identity, device_id optional"
```

---

### Task 3: Access-token JWT encode/verify

**Files:**
- Create: `server/auth/__init__.py` (empty)
- Create: `server/auth/tokens.py`
- Test: `server/tests/test_auth_tokens.py`

**Interfaces:**
- Produces: `issue_access_token(user_id: str, secret: str, ttl_seconds: int) -> str`; `verify_access_token(token: str, secret: str) -> str` returning the `user_id`, raising `AppError("invalid_token", 401)` on any failure (bad signature, expired, malformed, wrong type).

- [ ] **Step 1: Write the failing test**

`server/tests/test_auth_tokens.py`:

```python
import time

import pytest

from server.auth.tokens import issue_access_token, verify_access_token
from server.errors import AppError

SECRET = "test-secret-not-for-prod"


def test_round_trip_returns_user_id():
    tok = issue_access_token("user-1", SECRET, ttl_seconds=900)
    assert verify_access_token(tok, SECRET) == "user-1"


def test_expired_token_is_rejected():
    tok = issue_access_token("user-1", SECRET, ttl_seconds=-1)
    with pytest.raises(AppError) as ei:
        verify_access_token(tok, SECRET)
    assert ei.value.code == "invalid_token"
    assert ei.value.status_code == 401


def test_wrong_secret_is_rejected():
    tok = issue_access_token("user-1", SECRET, ttl_seconds=900)
    with pytest.raises(AppError) as ei:
        verify_access_token(tok, "a-different-secret")
    assert ei.value.code == "invalid_token"


def test_garbage_is_rejected_not_crashed():
    with pytest.raises(AppError) as ei:
        verify_access_token("not.a.jwt", SECRET)
    assert ei.value.code == "invalid_token"
```

- [ ] **Step 2: Run to verify it fails**

Run: `uv run pytest server/tests/test_auth_tokens.py -v`
Expected: FAIL — module missing.

- [ ] **Step 3: Implement**

`server/auth/tokens.py`:

```python
"""Access-token JWT. Refresh tokens are opaque + DB-backed (see refresh.py),
not JWTs, so they can be revoked; the access token is a stateless JWT with a
short TTL, verified on every request by get_app_context."""

import time

import jwt

from server.errors import AppError

_ALG = "HS256"
_TYP = "access"


def issue_access_token(user_id: str, secret: str, ttl_seconds: int) -> str:
    now = int(time.time())
    payload = {"sub": user_id, "typ": _TYP, "iat": now, "exp": now + ttl_seconds}
    return jwt.encode(payload, secret, algorithm=_ALG)


def verify_access_token(token: str, secret: str) -> str:
    try:
        payload = jwt.decode(token, secret, algorithms=[_ALG])
    except jwt.PyJWTError as exc:
        # One code for every failure: an attacker must not learn whether a
        # token was expired vs forged vs malformed.
        raise AppError("invalid_token", status_code=401) from exc
    if payload.get("typ") != _TYP or not payload.get("sub"):
        raise AppError("invalid_token", status_code=401)
    return payload["sub"]
```

- [ ] **Step 4: Run to verify it passes**

Run: `uv run pytest server/tests/test_auth_tokens.py -v`
Expected: PASS (4 tests).

- [ ] **Step 5: Commit**

```bash
git add server/auth/__init__.py server/auth/tokens.py server/tests/test_auth_tokens.py
git commit -m "feat(auth): access-token jwt issue/verify"
```

---

### Task 4: Refresh tokens — rotation and reuse detection (Ca E)

**Files:**
- Modify: `server/models.py`
- Create: `server/auth/refresh.py`
- Test: `server/tests/test_auth_refresh.py`

**Interfaces:**
- Consumes: `RateCounter`/existing model patterns.
- Produces: `RefreshToken` document (`user_id`, `family_id`, `token_hash`, `used: bool`, `expires_at`, `created_at`). `issue_refresh_token(user_id, ttl_seconds, family_id=None) -> str` (returns the opaque secret, stores its hash); `rotate_refresh_token(raw: str) -> tuple[str, str]` returning `(user_id, new_raw)` and raising `AppError("invalid_token", 401)`; on reuse of an already-used token it revokes the whole family and raises `AppError("token_reuse_detected", 401)`. `revoke_family(family_id)`.

- [ ] **Step 1: Write the failing test**

`server/tests/test_auth_refresh.py`:

```python
import pytest

from server.auth.refresh import issue_refresh_token, rotate_refresh_token
from server.errors import AppError
from server.models import RefreshToken


async def test_rotate_returns_user_and_new_token(clean_db):
    raw = await issue_refresh_token("user-1", ttl_seconds=3600)
    user_id, new_raw = await rotate_refresh_token(raw)
    assert user_id == "user-1"
    assert new_raw != raw


async def test_reused_token_revokes_family(clean_db):
    raw = await issue_refresh_token("user-1", ttl_seconds=3600)
    _, new_raw = await rotate_refresh_token(raw)  # raw now used
    # Attacker replays the stolen original:
    with pytest.raises(AppError) as ei:
        await rotate_refresh_token(raw)
    assert ei.value.code == "token_reuse_detected"
    # The legitimately-rotated token is also dead now — whole family revoked:
    with pytest.raises(AppError):
        await rotate_refresh_token(new_raw)
    assert await RefreshToken.find(RefreshToken.user_id == "user-1").count() >= 1


async def test_unknown_token_is_invalid(clean_db):
    with pytest.raises(AppError) as ei:
        await rotate_refresh_token("never-issued")
    assert ei.value.code == "invalid_token"
```

- [ ] **Step 2: Run to verify it fails**

Run: `uv run pytest server/tests/test_auth_refresh.py -v`
Expected: FAIL — module/model missing.

- [ ] **Step 3: Add the model**

In `server/models.py`, add:

```python
import secrets


class RefreshToken(Document):
    user_id: str
    family_id: str
    token_hash: str
    used: bool = False
    revoked: bool = False
    expires_at: datetime
    created_at: datetime = Field(default_factory=_utcnow)

    class Settings:
        name = "refresh_tokens"
        indexes = [
            IndexModel([("token_hash", 1)], unique=True),
            IndexModel([("family_id", 1)]),
        ]
```

Append `RefreshToken` to `CORE_DOCUMENTS`.

- [ ] **Step 4: Implement rotation + reuse detection**

`server/auth/refresh.py`:

```python
"""Rotating, reuse-detecting refresh tokens (spec §5 Ca E).

The raw token is opaque high-entropy; only its SHA-256 hash is stored, so a
DB leak cannot be replayed. Every use rotates: the old row is marked used and
a new one issued in the same family. If an already-used token is presented
again it is treated as theft — the whole family is revoked."""

import hashlib
import secrets
from datetime import timedelta

from server.errors import AppError
from server.models import RefreshToken, _utcnow


def _hash(raw: str) -> str:
    # A 256-bit random token needs no slow KDF: it is not guessable, so a fast
    # digest is correct here (unlike a password). ponytail: stdlib hashlib.
    return hashlib.sha256(raw.encode()).hexdigest()


async def issue_refresh_token(user_id: str, ttl_seconds: int, family_id: str | None = None) -> str:
    raw = secrets.token_urlsafe(32)
    await RefreshToken(
        user_id=user_id,
        family_id=family_id or secrets.token_urlsafe(16),
        token_hash=_hash(raw),
        expires_at=_utcnow() + timedelta(seconds=ttl_seconds),
    ).insert()
    return raw


async def revoke_family(family_id: str) -> None:
    await RefreshToken.find(RefreshToken.family_id == family_id).update(
        {"$set": {"revoked": True}}
    )


async def rotate_refresh_token(raw: str) -> tuple[str, str]:
    row = await RefreshToken.find_one(RefreshToken.token_hash == _hash(raw))
    if row is None or row.revoked or row.expires_at < _utcnow():
        raise AppError("invalid_token", status_code=401)
    if row.used:
        # Reuse of a rotated token: treat as stolen, kill the family.
        await revoke_family(row.family_id)
        raise AppError("token_reuse_detected", status_code=401)
    row.used = True
    await row.save()
    new_raw = await issue_refresh_token(
        row.user_id, ttl_seconds=int((row.expires_at - row.created_at).total_seconds()),
        family_id=row.family_id,
    )
    return row.user_id, new_raw
```

- [ ] **Step 5: Run to verify it passes**

Run: `uv run pytest server/tests/test_auth_refresh.py -v`
Expected: PASS (3 tests).

- [ ] **Step 6: Commit**

```bash
git add server/models.py server/auth/refresh.py server/tests/test_auth_refresh.py
git commit -m "feat(auth): rotating refresh tokens with reuse detection"
```

---

### Task 5: Google ID-token verification behind a seam

**Files:**
- Create: `server/auth/google.py`
- Test: `server/tests/test_auth_google.py`

**Interfaces:**
- Produces: `class GoogleClaims(BaseModel)` with `sub: str`, `email: str`, `email_verified: bool`; `verify_google_id_token(token: str, client_id: str, _verifier=None) -> GoogleClaims` raising `AppError("invalid_google_token", 401)` on any verification failure or when `email_verified` is false. `_verifier` is an injectable seam (defaults to `google.oauth2.id_token.verify_oauth2_token`) so tests never call Google.

- [ ] **Step 1: Write the failing test**

`server/tests/test_auth_google.py`:

```python
import pytest

from server.auth.google import GoogleClaims, verify_google_id_token
from server.errors import AppError

CLIENT_ID = "my-client.apps.googleusercontent.com"


def _fake_verifier(payload):
    def verify(token, request, audience):
        assert audience == CLIENT_ID
        return payload
    return verify


def test_valid_token_yields_claims():
    payload = {"sub": "g-1", "email": "a@b.com", "email_verified": True, "aud": CLIENT_ID}
    claims = verify_google_id_token("tok", CLIENT_ID, _verifier=_fake_verifier(payload))
    assert claims == GoogleClaims(sub="g-1", email="a@b.com", email_verified=True)


def test_unverified_email_is_rejected():
    payload = {"sub": "g-1", "email": "a@b.com", "email_verified": False, "aud": CLIENT_ID}
    with pytest.raises(AppError) as ei:
        verify_google_id_token("tok", CLIENT_ID, _verifier=_fake_verifier(payload))
    assert ei.value.code == "invalid_google_token"


def test_verifier_raising_is_rejected():
    def boom(token, request, audience):
        raise ValueError("bad signature")
    with pytest.raises(AppError) as ei:
        verify_google_id_token("tok", CLIENT_ID, _verifier=boom)
    assert ei.value.code == "invalid_google_token"
```

- [ ] **Step 2: Run to verify it fails**

Run: `uv run pytest server/tests/test_auth_google.py -v`
Expected: FAIL — module missing.

- [ ] **Step 3: Implement**

`server/auth/google.py`:

```python
"""Verify a Google ID token server-side (spec §5: never trust client email).

The heavy lifting is google-auth's verify_oauth2_token, which checks the
signature against Google's JWKS and validates iss/aud/exp. It is injected as
`_verifier` so tests exercise the claim-handling without a network call."""

from pydantic import BaseModel

from server.errors import AppError


class GoogleClaims(BaseModel):
    sub: str
    email: str
    email_verified: bool


def _default_verifier(token, request, audience):
    from google.auth.transport import requests as google_requests
    from google.oauth2 import id_token
    return id_token.verify_oauth2_token(token, request or google_requests.Request(), audience)


def verify_google_id_token(token: str, client_id: str, _verifier=None) -> GoogleClaims:
    verify = _verifier or _default_verifier
    try:
        payload = verify(token, None, client_id)
    except Exception as exc:
        # google-auth raises ValueError for every check failure (bad
        # signature, wrong aud, expired). One opaque code out.
        raise AppError("invalid_google_token", status_code=401) from exc
    if not payload.get("email_verified"):
        # Google has not proven ownership of this email; refuse it as the
        # linking key (spec §5 "chỉ một email đã verify").
        raise AppError("invalid_google_token", status_code=401)
    try:
        return GoogleClaims(
            sub=payload["sub"], email=payload["email"],
            email_verified=payload["email_verified"],
        )
    except KeyError as exc:
        raise AppError("invalid_google_token", status_code=401) from exc
```

- [ ] **Step 4: Run to verify it passes**

Run: `uv run pytest server/tests/test_auth_google.py -v`
Expected: PASS (3 tests).

- [ ] **Step 5: Commit**

```bash
git add server/auth/google.py server/tests/test_auth_google.py
git commit -m "feat(auth): verify google id token behind an injectable seam"
```

---

### Task 6: Sign-in service + `POST /v1/auth/google` (with Ca C)

**Files:**
- Create: `server/auth/service.py`
- Create: `server/auth/routes.py`
- Modify: `server/main.py`
- Test: `server/tests/test_auth_signin.py`

**Interfaces:**
- Consumes: `verify_google_id_token`, `issue_access_token`, `issue_refresh_token`, `User`.
- Produces: `class TokenPair(BaseModel)` with `access_token: str`, `refresh_token: str`; `async def sign_in_with_google(id_token: str, settings, device_id: str | None, _verifier=None) -> TokenPair`. Route `POST /v1/auth/google` accepting `{"id_token": str}` and the optional `X-Device-Id` header, returning `TokenPair`.

**Ca C (simplified):** find user by `google_sub`. If found and the token's email differs, update `email_*` only when no other user holds that `email_normalized`; on conflict keep the old email (never merge, never crash). If not found, create a user with the google identity. (Device claim is Task 8; here just pass `device_id` through — Task 8 wires the claim into this function.)

- [ ] **Step 1: Write the failing test**

`server/tests/test_auth_signin.py`:

```python
import pytest

from server.auth.service import sign_in_with_google
from server.auth.tokens import verify_access_token
from server.config import Settings
from server.models import User

SETTINGS = Settings(jwt_secret="s3cr3t", google_client_id="cid", quota_free_monthly=100)


def _verifier(sub, email, verified=True):
    def verify(token, request, audience):
        return {"sub": sub, "email": email, "email_verified": verified, "aud": "cid"}
    return verify


async def test_first_sign_in_creates_user_and_issues_tokens(clean_db):
    pair = await sign_in_with_google("tok", SETTINGS, device_id=None, _verifier=_verifier("g-1", "a@b.com"))
    assert verify_access_token(pair.access_token, "s3cr3t")
    u = await User.find_one(User.google_sub == "g-1")
    assert u is not None and u.email_normalized == "a@b.com"


async def test_returning_user_is_matched_by_sub_not_email(clean_db):
    await sign_in_with_google("t", SETTINGS, device_id=None, _verifier=_verifier("g-1", "old@b.com"))
    await sign_in_with_google("t", SETTINGS, device_id=None, _verifier=_verifier("g-1", "new@b.com"))
    assert await User.find(User.google_sub == "g-1").count() == 1
    u = await User.find_one(User.google_sub == "g-1")
    assert u.email_normalized == "new@b.com"  # email updated, no conflict


async def test_email_change_conflict_keeps_old_email_no_merge(clean_db):
    # Another user already owns new@b.com.
    await sign_in_with_google("t", SETTINGS, device_id=None, _verifier=_verifier("g-other", "new@b.com"))
    await sign_in_with_google("t", SETTINGS, device_id=None, _verifier=_verifier("g-1", "old@b.com"))
    await sign_in_with_google("t", SETTINGS, device_id=None, _verifier=_verifier("g-1", "new@b.com"))
    u = await User.find_one(User.google_sub == "g-1")
    assert u.email_normalized == "old@b.com"  # kept; never merged onto g-other
    assert await User.find(User.google_sub == "g-other").count() == 1
```

- [ ] **Step 2: Run to verify it fails**

Run: `uv run pytest server/tests/test_auth_signin.py -v`
Expected: FAIL — module missing.

- [ ] **Step 3: Implement the service**

`server/auth/service.py`:

```python
"""Google sign-in: verify token → resolve user by google_sub → issue tokens.

Email is a display/link field, never the match key (spec §5): a returning
user is found by google_sub, so a changed Google email keeps the login. On a
changed email that another account already holds, the old email is kept and
no merge happens (Ca C)."""

from pydantic import BaseModel

from server.auth.google import verify_google_id_token
from server.auth.refresh import issue_refresh_token
from server.auth.tokens import issue_access_token
from server.models import User, _utcnow


class TokenPair(BaseModel):
    access_token: str
    refresh_token: str


async def _upsert_google_user(sub: str, email: str) -> User:
    normalized = email.lower()
    user = await User.find_one(User.google_sub == sub)
    if user is None:
        user = User(google_sub=sub, email_normalized=normalized, email_original=email)
        await user.insert()
        return user
    if user.email_normalized != normalized:
        clash = await User.find_one(User.email_normalized == normalized)
        if clash is None:  # no conflict → update; else keep old (no merge)
            user.email_normalized = normalized
            user.email_original = email
            user.updated_at = _utcnow()
            await user.save()
    return user


async def sign_in_with_google(id_token: str, settings, device_id: str | None, _verifier=None) -> TokenPair:
    claims = verify_google_id_token(id_token, settings.google_client_id, _verifier=_verifier)
    user = await _upsert_google_user(claims.sub, claims.email)
    # Task 8 inserts the device-data claim here.
    access = issue_access_token(str(user.id), settings.jwt_secret, settings.jwt_access_ttl_seconds)
    refresh = await issue_refresh_token(str(user.id), settings.jwt_refresh_ttl_seconds)
    return TokenPair(access_token=access, refresh_token=refresh)
```

- [ ] **Step 4: Implement the route**

`server/auth/routes.py`:

```python
from fastapi import APIRouter, Header, Request
from pydantic import BaseModel

from server.auth.service import TokenPair, sign_in_with_google

router = APIRouter(prefix="/v1/auth")


class GoogleSignInIn(BaseModel):
    id_token: str


@router.post("/google", response_model=TokenPair)
async def google_sign_in(
    body: GoogleSignInIn, request: Request, x_device_id: str = Header(default="")
) -> TokenPair:
    return await sign_in_with_google(
        body.id_token, request.app.state.settings, device_id=x_device_id or None
    )
```

In `server/main.py`, add `from server import auth` won't work (auth is a package); instead `from server.auth import routes as auth_routes` and `app.include_router(auth_routes.router)` right after the store router include.

- [ ] **Step 5: Run tests + codegen gate**

Run: `uv run pytest server/tests/test_auth_signin.py -v` → PASS (3).
Run: `uv run python tools/codegen/generate.py && git add -A && git diff --cached --exit-code` — `TokenPair`/`GoogleSignInIn` are new response/request DTOs, so **expect Kotlin drift**; stage and commit the generated files with this task. If drift appears, that is correct here — commit it.

- [ ] **Step 6: Commit**

```bash
git add server/auth/service.py server/auth/routes.py server/main.py server/tests/test_auth_signin.py
git add -A   # include generated Kotlin DTOs
git commit -m "feat(auth): POST /v1/auth/google sign-in with email-change handling"
```

---

### Task 7: `POST /v1/auth/refresh` and `POST /v1/auth/logout`

**Files:**
- Modify: `server/auth/service.py`
- Modify: `server/auth/routes.py`
- Test: `server/tests/test_auth_refresh_route.py`

**Interfaces:**
- Consumes: `rotate_refresh_token`, `revoke_family`, `issue_access_token`.
- Produces: `async def refresh_tokens(raw_refresh: str, settings) -> TokenPair`; routes `POST /v1/auth/refresh` (`{"refresh_token": str}` → `TokenPair`) and `POST /v1/auth/logout` (`{"refresh_token": str}` → 204, revokes the family).

- [ ] **Step 1: Write the failing test**

`server/tests/test_auth_refresh_route.py`:

```python
from httpx import ASGITransport, AsyncClient
from asgi_lifespan import LifespanManager

from server.config import Settings
from server.main import create_app
from server.tests.conftest import FIXTURE_APPS, TEST_DB


def _app():
    return create_app(
        settings=Settings(mongo_db=TEST_DB, jwt_secret="s", google_client_id="c"),
        apps_dir=FIXTURE_APPS,
    )


async def test_refresh_issues_new_pair_and_old_refresh_dies(clean_db):
    from server.auth.refresh import issue_refresh_token
    raw = await issue_refresh_token("user-1", ttl_seconds=3600)
    async with LifespanManager(_app()) as m:
        t = ASGITransport(app=m.app)
        async with AsyncClient(transport=t, base_url="http://t") as c:
            r = await c.post("/v1/auth/refresh", json={"refresh_token": raw})
            assert r.status_code == 200
            new = r.json()["refresh_token"]
            # Reusing the old raw now trips reuse detection:
            again = await c.post("/v1/auth/refresh", json={"refresh_token": raw})
            assert again.status_code == 401
            assert again.json()["error"]["code"] == "token_reuse_detected"
            # And the family is revoked, so `new` is dead too:
            assert (await c.post("/v1/auth/refresh", json={"refresh_token": new})).status_code == 401
```

- [ ] **Step 2: Run to verify it fails**

Run: `uv run pytest server/tests/test_auth_refresh_route.py -v`
Expected: FAIL — route missing (404).

- [ ] **Step 3: Implement**

Append to `server/auth/service.py`:

```python
from server.auth.refresh import revoke_family, rotate_refresh_token


async def refresh_tokens(raw_refresh: str, settings) -> TokenPair:
    user_id, new_raw = await rotate_refresh_token(raw_refresh)
    access = issue_access_token(user_id, settings.jwt_secret, settings.jwt_access_ttl_seconds)
    return TokenPair(access_token=access, refresh_token=new_raw)
```

Append to `server/auth/routes.py`:

```python
from fastapi import Response

from server.auth.refresh import _hash, revoke_family
from server.auth.service import refresh_tokens
from server.models import RefreshToken


class RefreshIn(BaseModel):
    refresh_token: str


@router.post("/refresh", response_model=TokenPair)
async def refresh(body: RefreshIn, request: Request) -> TokenPair:
    return await refresh_tokens(body.refresh_token, request.app.state.settings)


@router.post("/logout", status_code=204)
async def logout(body: RefreshIn) -> Response:
    row = await RefreshToken.find_one(RefreshToken.token_hash == _hash(body.refresh_token))
    if row is not None:
        await revoke_family(row.family_id)
    return Response(status_code=204)
```

- [ ] **Step 4: Run + codegen gate**

Run: `uv run pytest server/tests/test_auth_refresh_route.py -v` → PASS.
Run codegen gate; `RefreshIn` is a new request DTO → commit any generated drift.

- [ ] **Step 5: Commit**

```bash
git add server/auth/service.py server/auth/routes.py server/tests/test_auth_refresh_route.py
git add -A
git commit -m "feat(auth): refresh rotation route and family-revoking logout"
```

---

### Task 8: One-time device-data claim on first sign-in (Ca F)

**Files:**
- Modify: `server/auth/service.py`
- Create: `server/auth/claim.py`
- Test: `server/tests/test_device_claim.py`

**Interfaces:**
- Produces: `async def claim_device_data(device_id: str, user_id: str) -> None` — reassigns the device-user's `UserApp` rows (and, generically, any collection carrying that device-user's `user_id`) to `user_id`, exactly once, guarded so a second sign-in from the same device is a no-op. Wired into `sign_in_with_google` after user resolution.

**Design:** SP1 created a `User` row per `device_id` and plugin data referenced `user_id = str(that_user.id)`. On the first Google sign-in carrying `X-Device-Id`, move that device-user's data to the Google user, then mark the device-user claimed (delete the device-only `User` row, or flag it) so it never happens twice. Ponytail: reassign by updating `user_id` on `UserApp` (the only core per-user collection); plugin collections are updated by the same key. Keep it to `UserApp` for MVP and leave a `ponytail:` note that plugin-owned collections migrate when a real multi-collection claim is needed.

- [ ] **Step 1: Write the failing test**

`server/tests/test_device_claim.py`:

```python
from server.auth.claim import claim_device_data
from server.models import User, UserApp


async def test_claim_moves_device_apps_to_user_once(clean_db):
    device_user = User(device_id="dev-1")
    await device_user.insert()
    await UserApp(user_id=str(device_user.id), app_id="todo").insert()
    google_user = User(google_sub="g-1", email_normalized="a@b.com")
    await google_user.insert()

    await claim_device_data("dev-1", str(google_user.id))
    assert await UserApp.find(UserApp.user_id == str(google_user.id)).count() == 1
    # Device user is gone → a second claim is a no-op, not a double move.
    await claim_device_data("dev-1", str(google_user.id))
    assert await UserApp.find(UserApp.user_id == str(google_user.id)).count() == 1


async def test_claim_with_no_device_user_is_noop(clean_db):
    google_user = User(google_sub="g-2", email_normalized="c@d.com")
    await google_user.insert()
    await claim_device_data("never-seen", str(google_user.id))  # must not raise
```

- [ ] **Step 2: Run to verify it fails**

Run: `uv run pytest server/tests/test_device_claim.py -v`
Expected: FAIL — module missing.

- [ ] **Step 3: Implement**

`server/auth/claim.py`:

```python
"""One-time claim of an X-Device-Id user's data by a signed-in user (Ca F).

Idempotent by construction: the device-only User row is deleted at the end,
so a second sign-in from the same device finds no device user and does
nothing. After SP3, X-Device-Id is never an identity again."""

from server.models import User, UserApp


async def claim_device_data(device_id: str, user_id: str) -> None:
    device_user = await User.find_one(User.device_id == device_id, User.google_sub == None)  # noqa: E711
    if device_user is None or str(device_user.id) == user_id:
        return
    old = str(device_user.id)
    await UserApp.find(UserApp.user_id == old).update({"$set": {"user_id": user_id}})
    # ponytail: only UserApp is reassigned for MVP; plugin-owned collections
    # (todo.tasks, ...) still key on the old id. Migrate them here when a
    # plugin's device-era data must survive sign-in — YAGNI until one does.
    await device_user.delete()
```

Wire into `server/auth/service.py`'s `sign_in_with_google`, replacing the `# Task 8 inserts...` comment:

```python
    if device_id:
        from server.auth.claim import claim_device_data
        await claim_device_data(device_id, str(user.id))
```

- [ ] **Step 4: Run to verify it passes**

Run: `uv run pytest server/tests/test_device_claim.py -v` → PASS (2).

- [ ] **Step 5: Commit**

```bash
git add server/auth/claim.py server/auth/service.py server/tests/test_device_claim.py
git commit -m "feat(auth): one-time device-data claim on first sign-in (Ca F)"
```

---

### Task 9: Swap `get_app_context` to JWT identity

**Files:**
- Modify: `server/sdk/context.py`
- Test: `server/tests/test_context_auth.py` (new), and existing tests that set `X-Device-Id` must be updated to send a Bearer token.

**Interfaces:**
- Consumes: `verify_access_token`.
- Produces: `get_app_context` now reads `Authorization: Bearer <access>`, verifies it, and returns `AppContext(user_id=<sub>)`. No `X-Device-Id` identity path remains. `AppContext` shape unchanged.

**This is the security pivot.** After it, spoofing a device id does nothing; only a validly-signed access token authenticates.

- [ ] **Step 1: Write the failing test**

`server/tests/test_context_auth.py`:

```python
import pytest
from fastapi import Depends, FastAPI
from httpx import ASGITransport, AsyncClient

from server.auth.tokens import issue_access_token
from server.errors import register_exception_handlers
from server.sdk import AppContext, get_app_context

SECRET = "s3cr3t"


def _app():
    app = FastAPI()
    app.state.settings = type("S", (), {"jwt_secret": SECRET})()
    register_exception_handlers(app)

    @app.get("/whoami")
    async def whoami(ctx: AppContext = Depends(get_app_context)):
        return {"user_id": ctx.user_id}

    return app


async def test_valid_bearer_authenticates():
    tok = issue_access_token("user-9", SECRET, 900)
    t = ASGITransport(app=_app())
    async with AsyncClient(transport=t, base_url="http://t") as c:
        r = await c.get("/whoami", headers={"Authorization": f"Bearer {tok}"})
    assert r.status_code == 200 and r.json()["user_id"] == "user-9"


async def test_missing_bearer_is_401():
    t = ASGITransport(app=_app())
    async with AsyncClient(transport=t, base_url="http://t") as c:
        r = await c.get("/whoami")
    assert r.status_code == 401


async def test_device_id_header_no_longer_authenticates():
    # The old spoofable path must be gone.
    t = ASGITransport(app=_app())
    async with AsyncClient(transport=t, base_url="http://t") as c:
        r = await c.get("/whoami", headers={"X-Device-Id": "anything"})
    assert r.status_code == 401
```

- [ ] **Step 2: Run to verify it fails**

Run: `uv run pytest server/tests/test_context_auth.py -v`
Expected: FAIL — `get_app_context` still keys on `X-Device-Id`.

- [ ] **Step 3: Implement**

Replace `get_app_context` in `server/sdk/context.py` (and its now-obsolete device-user creation logic) with:

```python
from fastapi import Request

from server.auth.tokens import verify_access_token


async def get_app_context(request: Request, authorization: str = Header(default="")) -> AppContext:
    scheme, _, token = authorization.partition(" ")
    if scheme.lower() != "bearer" or not token:
        raise AppError("missing_token", status_code=401)
    user_id = verify_access_token(token, request.app.state.settings.jwt_secret)
    return AppContext(user_id=user_id)
```

Delete the `User`/`DuplicateKeyError` imports and the whole device-lookup body (they move to auth). Update the module docstring: identity is now the verified access token; `X-Device-Id` is gone from identity.

- [ ] **Step 4: Fix existing callers' tests**

Any existing test that authenticated by sending `X-Device-Id` (store tests, plugin api tests, todo tests) must now send `Authorization: Bearer <issue_access_token(user_id, settings.jwt_secret, 900)>`. Add a `conftest.py` helper `auth_headers(user_id="u1")` that builds the header from the test settings' secret, and update those tests to use it. Run the full suite and fix each failure this way — do not weaken `get_app_context`.

- [ ] **Step 5: Run to verify it passes**

Run: `uv run pytest -v` — the whole suite. Expected: all green; the count changes as device-id tests become bearer tests.

- [ ] **Step 6: Commit**

```bash
git add server/sdk/context.py server/tests/
git commit -m "feat(auth): identity comes from a verified access token, not X-Device-Id"
```

---

### Task 10: Entitlement model and resolver

**Files:**
- Modify: `server/models.py`
- Create: `server/entitlements.py`
- Test: `server/tests/test_entitlements.py`

**Interfaces:**
- Produces: `Entitlement` document (`user_id` unique, `ai_quota_tier: str` in `{"free","premium"}`, `premium_apps: bool`, `updated_at`); `async def resolve_entitlement(user_id: str) -> Entitlement` returning a default free entitlement (not persisted) when none exists; `def monthly_quota(tier: str, settings) -> int`.

- [ ] **Step 1: Write the failing test**

`server/tests/test_entitlements.py`:

```python
from server.config import Settings
from server.entitlements import Entitlement, monthly_quota, resolve_entitlement

S = Settings(quota_free_monthly=100, quota_premium_monthly=2000)


async def test_missing_entitlement_defaults_to_free(clean_db):
    ent = await resolve_entitlement("nobody")
    assert ent.ai_quota_tier == "free" and ent.premium_apps is False


async def test_stored_entitlement_is_returned(clean_db):
    await Entitlement(user_id="u1", ai_quota_tier="premium", premium_apps=True).insert()
    ent = await resolve_entitlement("u1")
    assert ent.ai_quota_tier == "premium" and ent.premium_apps is True


def test_quota_by_tier():
    assert monthly_quota("free", S) == 100
    assert monthly_quota("premium", S) == 2000
    assert monthly_quota("anything-unknown", S) == 100  # unknown → free floor
```

- [ ] **Step 2: Run to verify it fails**

Run: `uv run pytest server/tests/test_entitlements.py -v`
Expected: FAIL — module/model missing.

- [ ] **Step 3: Implement**

In `server/models.py`:

```python
class Entitlement(Document):
    user_id: str
    ai_quota_tier: str = "free"
    premium_apps: bool = False
    updated_at: datetime = Field(default_factory=_utcnow)

    class Settings:
        name = "entitlements"
        indexes = [IndexModel([("user_id", 1)], unique=True)]
```

Append `Entitlement` to `CORE_DOCUMENTS`. Then `server/entitlements.py`:

```python
"""Subscription state resolved to entitlements, read at request time.

Never cached in a JWT (spec §5): a cancelled subscription must lose access
immediately, so entitlement is a fresh DB read on every gated request."""

from server.models import Entitlement


async def resolve_entitlement(user_id: str) -> Entitlement:
    ent = await Entitlement.find_one(Entitlement.user_id == user_id)
    return ent or Entitlement(user_id=user_id)  # unpersisted free default


def monthly_quota(tier: str, settings) -> int:
    return settings.quota_premium_monthly if tier == "premium" else settings.quota_free_monthly
```

- [ ] **Step 4: Run to verify it passes**

Run: `uv run pytest server/tests/test_entitlements.py -v` → PASS (3).
Codegen gate: `Entitlement` is not yet a response DTO (only `resolve_entitlement` uses it internally); expect no drift.

- [ ] **Step 5: Commit**

```bash
git add server/models.py server/entitlements.py server/tests/test_entitlements.py
git commit -m "feat(entitlement): db-resolved entitlement with free default"
```

---

### Task 11: Stubbed Play-billing verifier + `POST /v1/billing/verify`

**Files:**
- Create: `server/billing.py`
- Modify: `server/auth/routes.py` (or a new `server/billing_routes.py` — keep billing routes separate from auth)
- Modify: `server/main.py`
- Test: `server/tests/test_billing.py`

**Interfaces:**
- Produces: `class PlayVerifier(Protocol)` with `async def verify(self, purchase_token: str) -> bool`; `class StubPlayVerifier` (returns True); `async def apply_purchase(user_id: str, purchase_token: str, verifier: PlayVerifier) -> Entitlement` upserting a premium entitlement when verification passes. Route `POST /v1/billing/verify` (`{"purchase_token": str}`, authed) → `Entitlement`-shaped response; refuses with `AppError("billing_disabled", 503)` when `settings.billing_stub_enabled` is false and no real verifier is configured.

**The one deliberate seam.** `PlayVerifier` has a real second implementation coming (Google Play Developer API), so the Protocol earns its place (ponytail rung: not speculative — the second impl is scheduled). The MVP wires only `StubPlayVerifier`, gated behind `billing_stub_enabled`.

- [ ] **Step 1: Write the failing test**

`server/tests/test_billing.py`:

```python
import pytest

from server.billing import StubPlayVerifier, apply_purchase
from server.entitlements import resolve_entitlement


async def test_apply_purchase_grants_premium(clean_db):
    ent = await apply_purchase("u1", "token-abc", StubPlayVerifier())
    assert ent.ai_quota_tier == "premium" and ent.premium_apps is True
    again = await resolve_entitlement("u1")
    assert again.premium_apps is True  # persisted


async def test_failed_verification_grants_nothing(clean_db):
    class RejectAll:
        async def verify(self, purchase_token: str) -> bool:
            return False
    with pytest.raises(Exception):
        await apply_purchase("u1", "bad", RejectAll())
    assert (await resolve_entitlement("u1")).premium_apps is False
```

- [ ] **Step 2: Run to verify it fails**

Run: `uv run pytest server/tests/test_billing.py -v`
Expected: FAIL — module missing.

- [ ] **Step 3: Implement**

`server/billing.py`:

```python
"""Play-billing verification behind a seam (spec §5: never trust the client).

MVP ships only StubPlayVerifier, gated by settings.billing_stub_enabled, so a
real deployment cannot grant free premium. The real Google Play Developer API
verifier is a scheduled second implementation of PlayVerifier — that is why
this is a Protocol and not inlined."""

from typing import Protocol

from server.errors import AppError
from server.entitlements import Entitlement
from server.models import _utcnow


class PlayVerifier(Protocol):
    async def verify(self, purchase_token: str) -> bool: ...


class StubPlayVerifier:
    async def verify(self, purchase_token: str) -> bool:
        return True


async def apply_purchase(user_id: str, purchase_token: str, verifier: PlayVerifier) -> Entitlement:
    if not await verifier.verify(purchase_token):
        raise AppError("purchase_verification_failed", status_code=402)
    ent = await Entitlement.find_one(Entitlement.user_id == user_id)
    if ent is None:
        ent = Entitlement(user_id=user_id)
    ent.ai_quota_tier = "premium"
    ent.premium_apps = True
    ent.updated_at = _utcnow()
    await ent.save()
    return ent
```

Route (new `server/billing_routes.py`):

```python
from fastapi import APIRouter, Depends, Request
from pydantic import BaseModel

from server.billing import StubPlayVerifier, apply_purchase
from server.entitlements import Entitlement
from server.errors import AppError
from server.sdk import AppContext, get_app_context

router = APIRouter(prefix="/v1/billing")


class VerifyIn(BaseModel):
    purchase_token: str


class EntitlementOut(BaseModel):
    ai_quota_tier: str
    premium_apps: bool


@router.post("/verify", response_model=EntitlementOut)
async def verify_purchase(
    body: VerifyIn, request: Request, ctx: AppContext = Depends(get_app_context)
) -> EntitlementOut:
    if not request.app.state.settings.billing_stub_enabled:
        # No real verifier wired yet; refuse rather than grant blindly.
        raise AppError("billing_disabled", status_code=503)
    ent = await apply_purchase(ctx.user_id, body.purchase_token, StubPlayVerifier())
    return EntitlementOut(ai_quota_tier=ent.ai_quota_tier, premium_apps=ent.premium_apps)
```

Mount in `server/main.py` after the auth router. Codegen: `EntitlementOut`/`VerifyIn` are new DTOs → commit generated drift.

- [ ] **Step 4: Run to verify it passes**

Run: `uv run pytest server/tests/test_billing.py -v` → PASS (2). Run codegen gate.

- [ ] **Step 5: Commit**

```bash
git add server/billing.py server/billing_routes.py server/main.py server/tests/test_billing.py
git add -A
git commit -m "feat(billing): stubbed play verification behind a PlayVerifier seam"
```

---

### Task 12: Enforce AI quota by tier and gate premium-app install

**Files:**
- Modify: `server/store.py`
- Create: `server/auth/quota.py` (a thin gate reusing `ratelimit.consume`)
- Test: `server/tests/test_quota_and_premium_gate.py`

**Interfaces:**
- Consumes: `resolve_entitlement`, `monthly_quota`, `ratelimit.consume`, `AppManifest.premium`.
- Produces: `async def consume_ai_quota(user_id: str, settings) -> int` — resolves the user's tier, computes the monthly limit, and calls `ratelimit.consume(user_id, "ai_chat", limit, 30*24*3600)`; `store.install` raises `AppError("premium_required", 403)` when the target app's `manifest.premium` is true and the user's entitlement lacks `premium_apps`.

- [ ] **Step 1: Write the failing test**

`server/tests/test_quota_and_premium_gate.py`:

```python
import pytest
from httpx import ASGITransport, AsyncClient
from asgi_lifespan import LifespanManager

from server.auth.quota import consume_ai_quota
from server.auth.tokens import issue_access_token
from server.config import Settings
from server.entitlements import Entitlement
from server.errors import AppError
from server.main import create_app
from server.tests.conftest import FIXTURE_APPS, TEST_DB

S = Settings(mongo_db=TEST_DB, jwt_secret="s", google_client_id="c",
             quota_free_monthly=2, quota_premium_monthly=1000)


async def test_free_tier_quota_is_enforced(clean_db):
    assert await consume_ai_quota("u1", S) == 1
    assert await consume_ai_quota("u1", S) == 2
    with pytest.raises(AppError) as ei:
        await consume_ai_quota("u1", S)          # limit 2 for free
    assert ei.value.code == "rate_limited"


async def test_premium_tier_gets_more(clean_db):
    await Entitlement(user_id="u2", ai_quota_tier="premium", premium_apps=True).insert()
    for _ in range(3):
        await consume_ai_quota("u2", S)          # well under 1000
```

Add the mandatory privilege-escalation test — a premium app cannot be installed without entitlement. (The fixture app `demo` is not premium; add a premium fixture app, or monkeypatch its manifest `premium=True` in the registry for this test.)

```python
async def test_premium_app_install_blocked_without_entitlement(clean_db, monkeypatch):
    app = create_app(settings=S, apps_dir=FIXTURE_APPS)
    async with LifespanManager(app) as m:
        # force the demo app premium for this test
        m.app.state.registry.apps["demo"].manifest.premium = True
        tok = issue_access_token("u3", "s", 900)
        t = ASGITransport(app=m.app)
        async with AsyncClient(transport=t, base_url="http://t") as c:
            r = await c.post("/v1/store/apps/demo/install",
                             headers={"Authorization": f"Bearer {tok}"})
            assert r.status_code == 403
            assert r.json()["error"]["code"] == "premium_required"
```

- [ ] **Step 2: Run to verify it fails**

Run: `uv run pytest server/tests/test_quota_and_premium_gate.py -v`
Expected: FAIL — module missing / install does not gate.

- [ ] **Step 3: Implement the quota gate**

`server/auth/quota.py`:

```python
"""AI-message quota by entitlement tier, on top of the atomic Mongo counter.

Reuses server/ratelimit.consume — the check-and-increment is one atomic
find_one_and_update, so parallel requests at the limit cannot all slip
through (spec §5 Entitlement 3)."""

from server import ratelimit
from server.entitlements import monthly_quota, resolve_entitlement

_MONTH_SECONDS = 30 * 24 * 3600


async def consume_ai_quota(user_id: str, settings) -> int:
    ent = await resolve_entitlement(user_id)
    limit = monthly_quota(ent.ai_quota_tier, settings)
    return await ratelimit.consume(user_id, "ai_chat", limit, _MONTH_SECONDS)
```

- [ ] **Step 4: Gate premium install**

In `server/store.py` `install`, after the `unknown_app` check:

```python
    from server.entitlements import resolve_entitlement
    manifest = _registry(request).apps[app_id].manifest
    if manifest.premium:
        ent = await resolve_entitlement(ctx.user_id)
        if not ent.premium_apps:
            raise AppError("premium_required", status_code=403, app_id=app_id)
```

- [ ] **Step 5: Run to verify it passes**

Run: `uv run pytest server/tests/test_quota_and_premium_gate.py -v` → PASS (3).

- [ ] **Step 6: Commit**

```bash
git add server/auth/quota.py server/store.py server/tests/test_quota_and_premium_gate.py
git commit -m "feat(entitlement): tier-based ai quota and premium-app install gate"
```

---

### Task 13: Wiring, docs, and the mandatory privilege-escalation suite

**Files:**
- Modify: `server/main.py` (confirm all routers mounted; startup refuses a blank `jwt_secret`)
- Modify: `README.md`
- Test: `server/tests/test_auth_wiring.py`, `server/tests/test_privilege_escalation.py`

**Interfaces:**
- Consumes: everything above.
- Produces: `create_app` raises at startup if `settings.jwt_secret == ""` (fail fast, never sign with an empty key); the three spec-mandated escalation tests pass.

- [ ] **Step 1: Startup guard test**

`server/tests/test_auth_wiring.py`:

```python
import pytest

from server.config import Settings
from server.main import create_app
from server.tests.conftest import FIXTURE_APPS, TEST_DB


def test_blank_jwt_secret_is_refused():
    with pytest.raises(ValueError):
        create_app(settings=Settings(mongo_db=TEST_DB, jwt_secret=""), apps_dir=FIXTURE_APPS)


def test_auth_and_billing_routers_are_mounted():
    app = create_app(settings=Settings(mongo_db=TEST_DB, jwt_secret="s"), apps_dir=FIXTURE_APPS)
    paths = {r.path for r in app.routes}
    assert "/v1/auth/google" in paths
    assert "/v1/auth/refresh" in paths
    assert "/v1/billing/verify" in paths
```

- [ ] **Step 2: Run to verify it fails; then implement the guard**

Run: `uv run pytest server/tests/test_auth_wiring.py -v` → FAIL.
In `create_app`, right after `app.state.settings` is set:

```python
    if not app.state.settings.jwt_secret:
        raise ValueError("SUPERIN_JWT_SECRET must be set; refusing to sign tokens with an empty key")
```

Update every existing `create_app(...)` call in tests to pass `jwt_secret="s"` (or via `make_settings`). Extend `conftest.make_settings()` to default `jwt_secret="test-secret"` so most tests need no change.

- [ ] **Step 3: The mandatory escalation suite (spec §5 Entitlement 4)**

`server/tests/test_privilege_escalation.py` — three cases, all through the real app:

```python
# 1. Expired/blank-secret token is rejected everywhere.
# 2. Calling a premium app's own route (e.g. GET /v1/apps/<premium>/...)
#    without install → 403 app_not_installed, and install without entitlement
#    → 403 premium_required (already covered in Task 12; assert the route path here).
# 3. Parallel quota spam at the limit: fire N concurrent consume_ai_quota
#    calls with limit K<N via asyncio.gather; exactly K succeed, the rest
#    raise rate_limited — proving the counter is atomic.
```

Write each as a real async test. For case 3:

```python
import asyncio
from server.auth.quota import consume_ai_quota
from server.config import Settings

async def test_parallel_quota_cannot_exceed_limit(clean_db):
    s = Settings(quota_free_monthly=5, jwt_secret="s")
    results = await asyncio.gather(
        *[consume_ai_quota("u-race", s) for _ in range(20)],
        return_exceptions=True,
    )
    ok = [r for r in results if isinstance(r, int)]
    assert len(ok) == 5  # exactly the limit; no over-grant under concurrency
```

- [ ] **Step 4: Docs**

Add a `## Auth` section to `README.md`: the three endpoints, that identity is a Bearer access token (client refreshes on 401), that `SUPERIN_JWT_SECRET` and `SUPERIN_GOOGLE_CLIENT_ID` are required, and that `SUPERIN_BILLING_STUB_ENABLED=true` is dev-only. Note the Android sign-in client is sub-project 3b.

- [ ] **Step 5: Full gate**

Run: `uv run pytest` (whole suite, all green), `uv run python tools/lint/check_isolation.py` (exit 0), `uv run python tools/codegen/generate.py && git add -A && git diff --cached --exit-code` (clean after committing DTOs from earlier tasks).

- [ ] **Step 6: Commit**

```bash
git add server/main.py server/tests/test_auth_wiring.py server/tests/test_privilege_escalation.py README.md
git commit -m "feat(auth): fail-fast on blank secret, mandatory privilege-escalation suite"
```

---

## Notes for the executor

- **Android client (sub-project 3b) is out of scope here.** This plan produces a fully server-testable auth backend. 3b adds Credential Manager Google Sign-In, an EncryptedSharedPreferences token store, and a Ktor `Authorization: Bearer` + refresh-on-401 interceptor in `PlatformHttp` (replacing the `deviceId`/`X-Device-Id` constructor arg). That plan routes its Kotlin work through the repo's `kta-*` tooling.
- **The `/v1/chat` HTTP SSE endpoint does not exist yet** (2c built the agent loop and tool dispatch but no mounted chat route). When it lands, its quota check must call `consume_ai_quota` *before* the stream opens (spec §4b streaming boundary), and its identity comes from `get_app_context` for free. Not this plan's job, but flagged.
