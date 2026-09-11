"""AI-message quota by entitlement tier, on top of the atomic Mongo counter.

Reuses server/ratelimit.consume — the check-and-increment is one atomic
find_one_and_update, so parallel requests at the limit cannot all slip
through."""

from server import ratelimit
from server.entitlements import monthly_quota, resolve_entitlement
from server.sdk import utc_now

_MONTH_SECONDS = 30 * 24 * 3600


async def consume_ai_quota(user_id: str, settings) -> int:
    ent = await resolve_entitlement(user_id)
    limit = monthly_quota(ent.premium_active(utc_now()), settings)
    return await ratelimit.consume(user_id, "ai_chat", limit, _MONTH_SECONDS)
