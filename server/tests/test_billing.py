from contextlib import asynccontextmanager
from datetime import datetime, timedelta
from types import SimpleNamespace

import httpx
import pytest
from beanie import PydanticObjectId
from httpx import ASGITransport, AsyncClient

from server.billing import GooglePlayVerifier, StubPlayVerifier, VerifiedSubscription, apply_purchase
from server.billing_routes import get_play_verifier
from server.config import Settings
from server.entitlements import resolve_entitlement
from server.errors import AppError
from server.main import create_app
from server.models import User, _utcnow
from server.sdk import as_utc
from server.tests.conftest import JWT_SECRET, TEST_DB, auth_headers, make_settings
from server.tests.lifespan import LifespanManager

# No Play verifier: resolve_entitlement reads the stored entitlement and never re-verifies.
NO_PLAY = SimpleNamespace(play_verifier=None)


def _app(billing_stub_enabled: bool):
    return create_app(
        settings=Settings(mongo_db=TEST_DB, jwt_secret=JWT_SECRET, billing_stub_enabled=billing_stub_enabled)
    )


@asynccontextmanager
async def _client(*, stub: bool):
    """An authenticated client (default caller "u1") against `_app(stub)`.

    A second identity for the cross-user test is a per-request `headers=` override
    (httpx overrides a client default header with one passed to the individual call).
    """
    async with LifespanManager(_app(stub)) as m:
        transport = ASGITransport(app=m.app)
        async with AsyncClient(transport=transport, base_url="http://test", headers=auth_headers()) as c:
            yield c


async def test_stub_verifier_shape():
    v = StubPlayVerifier()
    sub = await v.verify("tok")
    assert sub.product_id == "premium_monthly"
    assert sub.state == "SUBSCRIPTION_STATE_ACTIVE"
    assert sub.acknowledged is False
    await v.acknowledge("premium_monthly", "tok")  # takes product_id now


async def test_the_stub_verifier_returns_an_active_month():
    sub = await StubPlayVerifier().verify("tok")
    assert isinstance(sub, VerifiedSubscription)
    assert sub.state == "SUBSCRIPTION_STATE_ACTIVE"
    assert sub.expiry_time > _utcnow() + timedelta(days=29)


async def test_the_stub_acknowledge_is_a_no_op():
    await StubPlayVerifier().acknowledge("premium_monthly", "tok")  # must not raise


_GOOD_SUBSCRIPTION_BODY = {
    "subscriptionState": "SUBSCRIPTION_STATE_ACTIVE",
    "acknowledgementState": "ACKNOWLEDGEMENT_STATE_PENDING",
    "linkedPurchaseToken": None,
    "externalAccountIdentifiers": {"obfuscatedExternalAccountId": "u1"},
    "lineItems": [{"productId": "premium_monthly", "expiryTime": "2026-10-11T00:00:00Z"}],
}


def _play_handler(request: httpx.Request) -> httpx.Response:
    if request.url.path.endswith("/tokens/good"):
        return httpx.Response(200, json=_GOOD_SUBSCRIPTION_BODY)
    if request.url.path.endswith("/tokens/gone"):
        return httpx.Response(404, json={})
    return httpx.Response(403, json={"error": {"message": "PERMISSION_DENIED"}})


async def test_google_verifier_maps_and_errors(settings):
    async with httpx.AsyncClient(transport=httpx.MockTransport(_play_handler)) as client:
        v = GooglePlayVerifier(settings=settings, http=client, token_provider=lambda: "fake")
        sub = await v.verify("good")
        assert sub.product_id == "premium_monthly" and sub.acknowledged is False

        with pytest.raises(AppError) as e1:
            await v.verify("gone")
        assert e1.value.status_code == 402

        with pytest.raises(AppError) as e2:
            await v.verify("denied")
        assert e2.value.status_code == 503  # 403 -> retryable, not mass-refund


async def test_google_verifier_raises_402_when_no_line_item_has_an_expiry(settings):
    # A PENDING purchase can arrive with no lineItems[].expiryTime at all --
    # without one to grant, this must refuse rather than leave expiry_time None.
    body = {"subscriptionState": "SUBSCRIPTION_STATE_PENDING", "lineItems": [{"productId": "premium_monthly"}]}

    def handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(200, json=body)

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        v = GooglePlayVerifier(settings=settings, http=client, token_provider=lambda: "fake")
        with pytest.raises(AppError) as excinfo:
            await v.verify("pending")
    assert excinfo.value.status_code == 402


async def test_google_verifier_acknowledge_error_is_logged_not_raised(settings):
    def handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(500, json={"error": {"message": "boom"}})

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        v = GooglePlayVerifier(settings=settings, http=client, token_provider=lambda: "fake")
        await v.acknowledge("premium_monthly", "tok")  # must not raise


class FakeVerifier:
    def __init__(self, sub: VerifiedSubscription) -> None:
        self.sub = sub
        self.acked: list[tuple[str, str]] = []

    async def verify(self, purchase_token: str) -> VerifiedSubscription:
        return self.sub

    async def acknowledge(self, product_id: str, purchase_token: str) -> None:
        self.acked.append((product_id, purchase_token))


def _sub(**overrides) -> VerifiedSubscription:
    defaults = dict(
        product_id="premium_monthly",
        state="SUBSCRIPTION_STATE_ACTIVE",
        expiry_time=_utcnow() + timedelta(days=30),
        linked_purchase_token=None,
        obfuscated_account_id=None,
        acknowledged=False,
    )
    defaults.update(overrides)
    return VerifiedSubscription(**defaults)


async def test_apply_purchase_grants_premium(core_db, settings):
    ent = await apply_purchase(user_id="u1", purchase_token="token-abc", verifier=StubPlayVerifier(), settings=settings)
    assert ent.premium_active(_utcnow()) is True
    assert ent.purchase_token == "token-abc"
    again = await resolve_entitlement("u1", NO_PLAY)
    assert again.premium_active(_utcnow()) is True  # persisted


async def test_apply_purchase_uses_the_verifier_expiry_time(core_db, settings):
    # microsecond=0 just keeps the value round for eyeballing a failure; it isn't
    # masking a Mongo round-trip here, `ent` below is the same in-memory object
    # apply_purchase returned, never re-fetched, so no BSON precision trap applies.
    expiry = (_utcnow() + timedelta(days=7)).replace(microsecond=0)  # deliberately not the stub's +30d
    verifier = FakeVerifier(_sub(expiry_time=expiry))
    ent = await apply_purchase(user_id="u1", purchase_token="token-abc", verifier=verifier, settings=settings)
    assert as_utc(ent.premium_until) == expiry


async def test_apply_purchase_acknowledges_an_unacknowledged_purchase(core_db, settings):
    verifier = FakeVerifier(_sub(acknowledged=False))
    await apply_purchase(user_id="u1", purchase_token="token-abc", verifier=verifier, settings=settings)
    assert verifier.acked == [("premium_monthly", "token-abc")]


async def test_apply_purchase_does_not_reacknowledge_an_already_acknowledged_purchase(core_db, settings):
    verifier = FakeVerifier(_sub(acknowledged=True))
    await apply_purchase(user_id="u1", purchase_token="token-abc", verifier=verifier, settings=settings)
    assert verifier.acked == []


async def test_failed_verification_grants_nothing(core_db, settings):
    class RejectAll:
        async def verify(self, purchase_token: str) -> VerifiedSubscription:
            raise AppError("purchase_verification_failed", status_code=402)

        async def acknowledge(self, product_id: str, purchase_token: str) -> None:
            return None

    with pytest.raises(AppError):
        await apply_purchase(user_id="u1", purchase_token="bad", verifier=RejectAll(), settings=settings)
    assert (await resolve_entitlement("u1", NO_PLAY)).premium_active(_utcnow()) is False


async def test_wrong_product_is_refused_before_any_write(core_db, settings):
    verifier = FakeVerifier(_sub(product_id="other_product"))
    with pytest.raises(AppError) as excinfo:
        await apply_purchase(user_id="u1", purchase_token="token-abc", verifier=verifier, settings=settings)
    assert excinfo.value.code == "purchase_verification_failed"
    assert excinfo.value.status_code == 402
    assert (await resolve_entitlement("u1", NO_PLAY)).premium_active(_utcnow()) is False


async def test_expired_token_is_refused_before_any_write(core_db, settings):
    verifier = FakeVerifier(_sub(expiry_time=_utcnow() - timedelta(days=1)))
    with pytest.raises(AppError) as excinfo:
        await apply_purchase(user_id="u1", purchase_token="token-abc", verifier=verifier, settings=settings)
    assert excinfo.value.code == "purchase_verification_failed"
    assert excinfo.value.status_code == 402
    assert (await resolve_entitlement("u1", NO_PLAY)).premium_active(_utcnow()) is False


@pytest.mark.parametrize("state", ["SUBSCRIPTION_STATE_CANCELED", "SUBSCRIPTION_STATE_IN_GRACE_PERIOD"])
async def test_a_state_that_keeps_access_grants_until_expiry(core_db, settings, state):
    verifier = FakeVerifier(_sub(state=state))
    ent = await apply_purchase(user_id="u1", purchase_token="token-abc", verifier=verifier, settings=settings)
    assert ent.premium_active(_utcnow()) is True


@pytest.mark.parametrize(
    "state",
    [
        "SUBSCRIPTION_STATE_EXPIRED",
        "SUBSCRIPTION_STATE_ON_HOLD",
        "SUBSCRIPTION_STATE_PAUSED",
        "SUBSCRIPTION_STATE_PENDING",
        "SUBSCRIPTION_STATE_PENDING_PURCHASE_CANCELED",
        "SUBSCRIPTION_STATE_UNSPECIFIED",
    ],
)
async def test_a_state_without_access_is_refused_even_with_a_future_expiry(core_db, settings, state):
    # A revoke/refund lands in EXPIRED while expiryTime can still be in the future.
    verifier = FakeVerifier(_sub(state=state, expiry_time=_utcnow() + timedelta(days=20)))
    with pytest.raises(AppError) as excinfo:
        await apply_purchase(user_id="u1", purchase_token="token-abc", verifier=verifier, settings=settings)
    assert excinfo.value.status_code == 402
    assert (await resolve_entitlement("u1", NO_PLAY)).premium_active(_utcnow()) is False


async def test_owner_match_grants_premium_to_that_owner(core_db, settings):
    verifier = FakeVerifier(_sub(obfuscated_account_id="u1"))
    ent = await apply_purchase(user_id="u1", purchase_token="token-abc", verifier=verifier, settings=settings)
    assert ent.premium_active(_utcnow()) is True


async def test_obfuscated_mismatch_with_a_live_owner_is_refused(core_db, settings):
    other = await User(google_sub="g2").insert()
    verifier = FakeVerifier(_sub(obfuscated_account_id=str(other.id)))
    with pytest.raises(AppError) as excinfo:
        await apply_purchase(user_id="u1", purchase_token="token-abc", verifier=verifier, settings=settings)
    assert excinfo.value.code == "purchase_account_mismatch"
    assert excinfo.value.status_code == 403
    assert (await resolve_entitlement("u1", NO_PLAY)).premium_active(_utcnow()) is False
    assert (await resolve_entitlement(str(other.id), NO_PLAY)).premium_active(_utcnow()) is False


async def test_obfuscated_mismatch_with_a_deleted_owner_grants_the_caller(core_db, settings):
    deleted_owner_id = str(PydanticObjectId())  # never inserted -> User.get(...) is None
    verifier = FakeVerifier(_sub(obfuscated_account_id=deleted_owner_id))
    ent = await apply_purchase(user_id="u1", purchase_token="token-abc", verifier=verifier, settings=settings)
    assert ent.premium_active(_utcnow()) is True


async def test_malformed_obfuscated_account_id_grants_the_caller_instead_of_500(core_db, settings):
    # Google echoes back whatever the client passed to setObfuscatedAccountId --
    # client-controlled input at a money trust boundary. A non-ObjectId value must
    # collapse to "no such owner" (same as a deleted owner), never an uncaught
    # bson.errors.InvalidId -> 500.
    verifier = FakeVerifier(_sub(obfuscated_account_id="not-an-objectid"))
    ent = await apply_purchase(user_id="u1", purchase_token="token-abc", verifier=verifier, settings=settings)
    assert ent.premium_active(_utcnow()) is True


async def test_verify_route_grants_premium_when_stub_enabled(clean_db):
    async with LifespanManager(_app(True)) as m:
        t = ASGITransport(app=m.app)
        async with AsyncClient(transport=t, base_url="http://test", headers=auth_headers("u1")) as c:
            r = await c.post("/v1/billing/verify", json={"purchase_token": "tok"})
    assert r.status_code == 200
    body = r.json()
    assert body["premium_active"] is True
    assert body["premium_until"] is not None


async def test_verify_route_refuses_when_stub_disabled(clean_db):
    async with LifespanManager(_app(False)) as m:
        t = ASGITransport(app=m.app)
        async with AsyncClient(transport=t, base_url="http://test", headers=auth_headers("u1")) as c:
            r = await c.post("/v1/billing/verify", json={"purchase_token": "tok"})
    assert r.status_code == 503
    assert r.json()["error"]["code"] == "billing_disabled"


async def test_the_same_user_reposting_the_same_token_is_idempotent(clean_db):
    async with _client(stub=True) as c:
        a = await c.post("/v1/billing/verify", json={"purchase_token": "tok-1"})
        b = await c.post("/v1/billing/verify", json={"purchase_token": "tok-1"})
    assert a.status_code == 200 and b.status_code == 200


async def test_verify_is_rate_limited_per_user(clean_db, monkeypatch):
    monkeypatch.setattr("server.billing_routes._VERIFY_PER_HOUR", 2)
    play_calls: list[str] = []

    class CountingVerifier(FakeVerifier):
        async def verify(self, purchase_token: str) -> VerifiedSubscription:
            play_calls.append(purchase_token)
            return self.sub

    app = create_app(settings=make_settings())
    app.dependency_overrides[get_play_verifier] = lambda: CountingVerifier(_sub())
    async with (
        LifespanManager(app) as m,
        AsyncClient(transport=ASGITransport(app=m.app), base_url="http://test", headers=auth_headers()) as c,
    ):
        responses = [await c.post("/v1/billing/verify", json={"purchase_token": "tok-1"}) for _ in range(3)]
        other = await c.post("/v1/billing/verify", json={"purchase_token": "tok-2"}, headers=auth_headers("u2"))
    assert [r.status_code for r in responses] == [200, 200, 429]
    assert responses[2].json()["error"]["code"] == "rate_limited"
    assert play_calls == ["tok-1", "tok-1", "tok-2"]  # the refused call never reached Play
    assert other.status_code == 200  # a per-user budget, not a global one


async def test_verify_uses_the_dependency_override_not_app_state_directly(clean_db):
    # The controller ruling: a fake verifier is injected via
    # app.dependency_overrides[get_play_verifier], never by monkeypatching
    # app.state.play_verifier. billing_stub_enabled stays False here to prove
    # the override -- not the stub -- is what makes this grant.
    app = create_app(settings=make_settings())
    fake = FakeVerifier(_sub())
    app.dependency_overrides[get_play_verifier] = lambda: fake
    async with LifespanManager(app) as m:
        t = ASGITransport(app=m.app)
        async with AsyncClient(transport=t, base_url="http://test", headers=auth_headers("u1")) as c:
            r = await c.post("/v1/billing/verify", json={"purchase_token": "tok"})
    assert r.status_code == 200
    assert r.json()["premium_active"] is True


async def test_boot_refuses_contradictory_billing_config(clean_db):
    # billing_stub_enabled and a configured SA file together would grant free
    # premium in prod -- assert_billing_config must refuse to boot before any
    # verifier (real or stub) is even selected, so no real SA file is loaded.
    settings = make_settings(billing_stub_enabled=True, google_play_service_account_file="unused.json")
    app = create_app(settings=settings)
    with pytest.raises(RuntimeError):
        async with LifespanManager(app):
            pass


async def test_a_second_user_cannot_claim_another_users_token(clean_db):
    async with _client(stub=True) as c:
        await c.post("/v1/billing/verify", json={"purchase_token": "tok-1"})  # user "u1" (client default)
        r = await c.post(
            "/v1/billing/verify",
            json={"purchase_token": "tok-1"},
            headers=auth_headers(user_id="user-B"),
        )
        # Read while the app's own Beanie/Mongo connection (opened by _client's
        # LifespanManager) is still alive -- resolve_entitlement outside this
        # block hits a client already closed on __aexit__.
        #
        # The 409 alone doesn't prove nothing was granted first -- a refactor
        # that reorders the write before the owner check would still return 409
        # here while having already made user-B premium. Guard the invariant
        # itself, not just the status code.
        still_free = (await resolve_entitlement("user-B", NO_PLAY)).premium_active(_utcnow())
    assert r.status_code == 409 and r.json()["error"]["code"] == "purchase_already_claimed"
    assert still_free is False


async def test_entitlement_route_reports_free_then_premium(clean_db):
    async with _client(stub=True) as c:
        free = await c.get("/v1/billing/entitlement")
        await c.post("/v1/billing/verify", json={"purchase_token": "tok-1"})
        premium = await c.get("/v1/billing/entitlement")
    assert free.status_code == 200
    assert (free.json()["premium_active"], free.json()["premium_until"]) == (False, None)
    assert premium.json()["premium_active"] is True
    assert premium.json()["premium_until"] is not None


async def test_entitlement_route_reports_the_ai_message_allowance(clean_db):
    # Profile's usage bar and the chat's near-limit notice read these: what this window
    # has used, the plan's limit, and when the window resets -- without spending any.
    from server.auth.quota import consume_ai_quota

    settings = make_settings()
    tight = make_settings(quota_free_monthly=2)  # spent by the consumes below, not the route
    async with _client(stub=True) as c:
        fresh = (await c.get("/v1/billing/entitlement")).json()
        again = (await c.get("/v1/billing/entitlement")).json()
        await consume_ai_quota("u1", SimpleNamespace(settings=tight, play_verifier=None))
        await consume_ai_quota("u1", SimpleNamespace(settings=tight, play_verifier=None))
        with pytest.raises(AppError) as refused:
            await consume_ai_quota("u1", SimpleNamespace(settings=tight, play_verifier=None))
        used = (await c.get("/v1/billing/entitlement")).json()
        verified = (await c.post("/v1/billing/verify", json={"purchase_token": "tok-1"})).json()
    assert (fresh["messages_used"], fresh["messages_limit"]) == (0, settings.quota_free_monthly)
    assert again["messages_used"] == 0, "reading the allowance must not spend it"
    assert (used["messages_used"], used["messages_limit"]) == (2, settings.quota_free_monthly)
    assert (verified["messages_used"], verified["messages_limit"]) == (2, settings.quota_premium_monthly)
    # The instant the refusal names: the read and the spend count the same window.
    reset = datetime.fromisoformat(fresh["messages_reset_at"])
    assert reset == datetime.fromisoformat(refused.value.params["resets_at"])


async def test_entitlement_route_requires_a_signed_in_caller(clean_db):
    async with (
        LifespanManager(_app(True)) as m,
        AsyncClient(transport=ASGITransport(app=m.app), base_url="http://test") as c,
    ):
        r = await c.get("/v1/billing/entitlement")
    assert r.status_code == 401
