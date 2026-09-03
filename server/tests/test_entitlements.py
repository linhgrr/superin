from server.config import Settings
from server.entitlements import Entitlement, monthly_quota, resolve_entitlement

S = Settings(quota_free_monthly=100, quota_premium_monthly=2000)


async def test_missing_entitlement_defaults_to_free(core_db):
    ent = await resolve_entitlement("nobody")
    assert ent.ai_quota_tier == "free" and ent.premium_apps is False


async def test_stored_entitlement_is_returned(core_db):
    await Entitlement(user_id="u1", ai_quota_tier="premium", premium_apps=True).insert()
    ent = await resolve_entitlement("u1")
    assert ent.ai_quota_tier == "premium" and ent.premium_apps is True


def test_quota_by_tier():
    assert monthly_quota("free", S) == 100
    assert monthly_quota("premium", S) == 2000
    assert monthly_quota("anything-unknown", S) == 100  # unknown → free floor
