from datetime import timedelta
from types import SimpleNamespace

import httpx

from server.billing import VerifiedSubscription, lapse
from server.config import Settings
from server.entitlements import AppAccess, app_access, entitled_apps, monthly_quota, resolve_entitlement
from server.errors import AppError
from server.models import PREMIUM_GRACE, Entitlement, UserApp, _utcnow
from server.sdk import as_utc, utc_now

S = Settings(quota_free_monthly=100, quota_premium_monthly=2000)


class _Play:
    """The Play API's answer for any token: a subscription, or the error it raises."""

    def __init__(self, answer) -> None:
        self.answer = answer
        self.calls = 0

    async def verify(self, purchase_token: str) -> VerifiedSubscription:
        self.calls += 1
        if isinstance(self.answer, Exception):
            raise self.answer
        return self.answer

    async def acknowledge(self, product_id: str, purchase_token: str) -> None:
        return None


def _renewed(expiry) -> VerifiedSubscription:
    return VerifiedSubscription(
        product_id="premium_monthly",
        state="SUBSCRIPTION_STATE_ACTIVE",
        expiry_time=expiry,
        linked_purchase_token=None,
        obfuscated_account_id=None,
        acknowledged=True,
    )


def _state(play=None, registry=None):
    return SimpleNamespace(play_verifier=play, settings=S, registry=registry)


async def test_missing_entitlement_defaults_to_free(core_db):
    ent = await resolve_entitlement("nobody", _state())
    assert ent.premium_active(_utcnow()) is False


async def test_stored_entitlement_is_returned(core_db):
    await Entitlement(user_id="u1", premium_until=_utcnow() + timedelta(days=30)).insert()
    ent = await resolve_entitlement("u1", _state())
    assert ent.premium_active(_utcnow()) is True


async def test_the_renewal_gap_stays_premium_without_asking_play(core_db):
    # Prod 2026-10-06: Google renews at the expiry instant and the renewal's RTDN lands about
    # 5 s later; a Journal delete inside those seconds got premium_required.
    await Entitlement(user_id="u1", purchase_token="tok", premium_until=_utcnow() - timedelta(seconds=5)).insert()
    play = _Play(_renewed(_utcnow() + timedelta(days=30)))
    ent = await resolve_entitlement("u1", _state(play))
    assert ent.premium_active(_utcnow()) is True
    assert play.calls == 0


async def test_past_the_grace_play_is_asked_and_its_renewal_kept(core_db):
    # The renewal RTDN never landed, so Play itself is asked.
    stale = _utcnow() - PREMIUM_GRACE - timedelta(minutes=1)
    renewed = (_utcnow() + timedelta(days=30)).replace(microsecond=0)
    await Entitlement(user_id="u1", purchase_token="tok", premium_until=stale).insert()
    play = _Play(_renewed(renewed))
    ent = await resolve_entitlement("u1", _state(play))
    assert ent.premium_active(_utcnow()) is True
    stored = await Entitlement.find_one(Entitlement.user_id == "u1")
    assert as_utc(stored.premium_until) == renewed
    assert play.calls == 1


async def test_a_subscription_play_reports_over_is_lapsed_and_never_asked_again(core_db):
    stale = _utcnow() - PREMIUM_GRACE - timedelta(minutes=1)
    await Entitlement(user_id="u1", purchase_token="tok", premium_until=stale).insert()
    play = _Play(AppError("purchase_verification_failed", status_code=402))
    assert (await resolve_entitlement("u1", _state(play))).premium_active(_utcnow()) is False
    assert (await Entitlement.find_one(Entitlement.user_id == "u1")).premium_until is None
    await resolve_entitlement("u1", _state(play))
    assert play.calls == 1


async def test_a_revoked_subscription_stays_free_without_asking_play(core_db):
    # An RTDN revoke, refund or expiry lapses to premium_until=None: no grace, and no re-verify
    # that could only answer 402 again.
    await Entitlement(user_id="u1", purchase_token="tok", premium_until=None).insert()
    play = _Play(_renewed(_utcnow() + timedelta(days=30)))
    assert (await resolve_entitlement("u1", _state(play))).premium_active(_utcnow()) is False
    assert play.calls == 0


async def test_play_down_keeps_the_old_answer_and_asks_once_a_minute(core_db):
    stale = _utcnow() - PREMIUM_GRACE - timedelta(minutes=1)
    await Entitlement(user_id="u1", purchase_token="tok", premium_until=stale).insert()
    play = _Play(AppError("service_unavailable", status_code=503))
    assert (await resolve_entitlement("u1", _state(play))).premium_active(_utcnow()) is False
    assert (await resolve_entitlement("u1", _state(play))).premium_active(_utcnow()) is False
    assert play.calls == 1
    stored = await Entitlement.find_one(Entitlement.user_id == "u1")
    assert stored.premium_until is not None  # not lapsed: Play never said it was over


async def test_play_unreachable_does_not_break_the_gated_request(core_db):
    # GooglePlayVerifier lets a connect error (no route, DNS) escape as itself, not as a 503.
    stale = _utcnow() - PREMIUM_GRACE - timedelta(minutes=1)
    await Entitlement(user_id="u1", purchase_token="tok", premium_until=stale).insert()
    play = _Play(httpx.ConnectError("no route to host"))
    assert (await resolve_entitlement("u1", _state(play))).premium_active(_utcnow()) is False
    assert play.calls == 1  # the connect error was met, not skipped


def test_premium_active_is_false_without_an_expiry():
    assert Entitlement(user_id="u").premium_active(_utcnow()) is False


def test_premium_active_holds_through_the_grace_after_the_expiry_and_not_after():
    now = _utcnow()
    ent = Entitlement(user_id="u", premium_until=now)
    assert ent.premium_active(now - timedelta(days=1)) is True
    assert ent.premium_active(now + PREMIUM_GRACE - timedelta(seconds=1)) is True
    # The grace's last instant itself is not active -- an `>=` in `premium_active` would
    # flip this one to True and go undetected by the checks above.
    assert ent.premium_active(now + PREMIUM_GRACE) is False


def test_monthly_quota_is_premium_only_while_active():
    assert monthly_quota(True, S) == 2000
    assert monthly_quota(False, S) == 100


def _registry(*apps):
    return SimpleNamespace(apps={a.manifest.id: a for a in apps})


def _app(app_id, premium):
    return SimpleNamespace(manifest=SimpleNamespace(id=app_id, premium=premium, name=app_id))


async def test_entitled_apps_returns_installed_free_apps(core_db):
    await UserApp(user_id="u1", app_id="todo").insert()
    reg = _registry(_app("todo", premium=False), _app("notes", premium=False))
    result = await entitled_apps(_state(registry=reg), "u1")
    assert {a.manifest.id for a in result} == {"todo"}


async def test_entitled_apps_drops_a_premium_app_without_active_entitlement(core_db):
    await UserApp(user_id="u1", app_id="pro").insert()
    reg = _registry(_app("pro", premium=True))
    assert await entitled_apps(_state(registry=reg), "u1") == []


async def test_entitled_apps_keeps_a_premium_app_while_entitled(core_db):
    await UserApp(user_id="u1", app_id="pro").insert()
    await Entitlement(user_id="u1", premium_until=_utcnow() + timedelta(days=1)).insert()
    reg = _registry(_app("pro", premium=True))
    assert [a.manifest.id for a in await entitled_apps(_state(registry=reg), "u1")] == ["pro"]


async def test_a_lapse_never_clobbers_a_renewal_written_meanwhile(core_db):
    # Play answered 402, then an RTDN (or the client's /verify) stored a renewal before the
    # lapse was written: the renewal is the newer truth and must survive.
    stale = _utcnow() - PREMIUM_GRACE - timedelta(minutes=1)
    await Entitlement(user_id="u1", purchase_token="tok", premium_until=stale).insert()
    judged = await Entitlement.find_one(Entitlement.user_id == "u1")
    renewed = (_utcnow() + timedelta(days=30)).replace(microsecond=0)
    await Entitlement.find_one(Entitlement.user_id == "u1").update({"$set": {"premium_until": renewed}})
    await lapse(judged)
    assert as_utc((await Entitlement.find_one(Entitlement.user_id == "u1")).premium_until) == renewed


async def test_app_access_reads_the_plan_for_offers_only_when_asked(core_db):
    # One premium app, not installed: the scheduler's question needs no plan, chat's does.
    state = _state(registry=_registry(_app("pro", premium=True), _app("free", premium=False)))
    await Entitlement(user_id="u-acc", premium_until=utc_now() + timedelta(days=3)).insert()
    assert (await app_access(state, "u-acc")).premium_active is False
    assert (await app_access(state, "u-acc", plan_for_all=True)).premium_active is True


async def test_entitled_apps_with_a_given_access_reads_nothing_more():
    access = AppAccess(installed=frozenset({"pro", "free"}), premium_active=False)
    state = SimpleNamespace(registry=_registry(_app("pro", premium=True), _app("free", premium=False)))
    assert [a.manifest.id for a in await entitled_apps(state, "nobody", access)] == ["free"]
