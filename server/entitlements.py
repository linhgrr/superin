"""Subscription state resolved to entitlements, read at request time.

Never cached in a JWT (spec §5): a cancelled subscription must lose access
immediately, so entitlement is a fresh DB read on every gated request."""

from server.errors import AppError
from server.models import Entitlement


async def resolve_entitlement(user_id: str) -> Entitlement:
    ent = await Entitlement.find_one(Entitlement.user_id == user_id)
    return ent or Entitlement(user_id=user_id)  # unpersisted free default


async def require_app_entitlement(manifest, user_id: str) -> None:
    """403 `premium_required` if the app is premium and the user is not
    entitled. A fresh DB read every call (never a cached/JWT flag), so a
    cancelled subscription loses access to a premium app immediately — not
    only at install time. `manifest` is any object with `.premium`/`.id`."""
    if manifest.premium:
        ent = await resolve_entitlement(user_id)
        if not ent.premium_apps:
            raise AppError("premium_required", status_code=403, app_id=manifest.id)


def monthly_quota(tier: str, settings) -> int:
    return settings.quota_premium_monthly if tier == "premium" else settings.quota_free_monthly
