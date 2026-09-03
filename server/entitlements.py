"""Subscription state resolved to entitlements, read at request time.

Never cached in a JWT (spec §5): a cancelled subscription must lose access
immediately, so entitlement is a fresh DB read on every gated request."""

from server.models import Entitlement


async def resolve_entitlement(user_id: str) -> Entitlement:
    ent = await Entitlement.find_one(Entitlement.user_id == user_id)
    return ent or Entitlement(user_id=user_id)  # unpersisted free default


def monthly_quota(tier: str, settings) -> int:
    return settings.quota_premium_monthly if tier == "premium" else settings.quota_free_monthly
