from datetime import timedelta

from server.config import Settings
from server.entitlements import monthly_quota, resolve_entitlement
from server.models import Entitlement, _utcnow

S = Settings(quota_free_monthly=100, quota_premium_monthly=2000)


async def test_missing_entitlement_defaults_to_free(core_db):
    ent = await resolve_entitlement("nobody")
    assert ent.premium_active(_utcnow()) is False


async def test_stored_entitlement_is_returned(core_db):
    await Entitlement(user_id="u1", premium_until=_utcnow() + timedelta(days=30)).insert()
    ent = await resolve_entitlement("u1")
    assert ent.premium_active(_utcnow()) is True


def test_premium_active_is_false_without_an_expiry():
    assert Entitlement(user_id="u").premium_active(_utcnow()) is False


def test_premium_active_is_true_before_the_expiry_and_false_after():
    now = _utcnow()
    ent = Entitlement(user_id="u", premium_until=now + timedelta(days=1))
    assert ent.premium_active(now) is True
    assert ent.premium_active(now + timedelta(days=2)) is False
    # The expiry instant itself is not active: `premium_until` is when
    # premium ends, not one more instant of it -- an `>=` in `premium_active`
    # would flip this one to True and go undetected by the two checks above.
    assert ent.premium_active(now + timedelta(days=1)) is False


def test_monthly_quota_is_premium_only_while_active():
    assert monthly_quota(True, S) == 2000
    assert monthly_quota(False, S) == 100
