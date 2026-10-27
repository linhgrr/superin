"""AI-message quota by entitlement tier, on top of the atomic Mongo counter.

Reuses server/ratelimit.consume — the check-and-increment is one atomic
find_one_and_update, so parallel requests at the limit cannot all slip
through."""

from datetime import datetime

from server import ratelimit
from server.entitlements import monthly_quota, resolve_entitlement
from server.errors import AppError
from server.logging_config import get_logger
from server.sdk import utc_now

logger = get_logger(__name__)

_BUCKET = "ai_chat"
_MONTH_SECONDS = 30 * 24 * 3600
# Refunds a user can collect per quota window: a broken ask that keeps recurring is no longer the model's one slip.
_REFUND_BUCKET = "chat_ask_refund"
_REFUND_LIMIT = 3


async def consume_ai_quota(user_id: str, state) -> int:
    ent = await resolve_entitlement(user_id, state)
    limit = monthly_quota(ent.premium_active(utc_now()), state.settings)
    return await ratelimit.consume(user_id, _BUCKET, limit, _MONTH_SECONDS)


async def refund_ai_quota(user_id: str) -> None:
    """Give back the unit `consume_ai_quota` took for a turn the model, not the user, failed (chat.ask's retries).

    At most `_REFUND_LIMIT` a window; past that the unit stays spent.
    """
    try:
        await ratelimit.consume(user_id, _REFUND_BUCKET, _REFUND_LIMIT, _MONTH_SECONDS)
    except AppError as exc:
        if exc.code != "rate_limited":
            raise
        logger.info("quota_refund_capped", limit=_REFUND_LIMIT)
        return
    await ratelimit.refund(user_id, _BUCKET, _MONTH_SECONDS)


async def ai_quota_usage(user_id: str, premium: bool, settings) -> tuple[int, int, datetime]:
    """(used, limit, resets_at) of the caller's AI-message allowance, spending none of it.

    `used` can exceed `limit` right after a downgrade: the window counted under the
    higher tier.
    """
    used, resets_at = await ratelimit.usage(user_id, _BUCKET, _MONTH_SECONDS)
    return used, monthly_quota(premium, settings), resets_at
