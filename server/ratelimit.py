"""Atomic, Mongo-backed rate limiting and AI quota.

Mongo rather than Redis on purpose: the AI quota is billing-relevant, so it
must be durable and auditable. A Redis counter that is lost hands users free
quota, and it would add an infrastructure component to deploy for speed this
project does not yet need.

The check and the increment are ONE `find_one_and_update` with a
`used < limit` filter. Any read-then-write version lets N concurrent callers
all observe `limit - 1` and all proceed.
"""

import math
import time
from datetime import UTC, datetime, timedelta

from pymongo import ReturnDocument
from pymongo.errors import DuplicateKeyError

from server.errors import AppError
from server.logging_config import get_logger
from server.models import RateCounter

logger = get_logger(__name__)


def _window(window_seconds: int) -> tuple[str, datetime]:
    """This window's key, and the instant it ends -- when every counter in it resets."""
    window = int(time.time()) // window_seconds
    return f"{window_seconds}:{window}", datetime.fromtimestamp((window + 1) * window_seconds, UTC)


async def _try_increment(user_id: str, bucket: str, limit: int, window_seconds: int) -> tuple[int | None, datetime]:
    """The new usage count, or None at the limit -- and when the window counted in ends.

    One `_window` read for both, so a refusal landing on a window edge cannot pair this
    window's full counter with the next window's reset time.
    """
    window_key, ends_at = _window(window_seconds)
    # Keep the completed window briefly for audit/debugging, then let Mongo's
    # TTL monitor remove it without a cleanup job.
    expires_at = ends_at + timedelta(hours=1)
    query = {
        "user_id": user_id,
        "bucket": bucket,
        "window_key": window_key,
        "used": {"$lt": limit},
    }
    inc = {"$inc": {"used": 1}, "$setOnInsert": {"expires_at": expires_at}}
    collection = RateCounter.get_motor_collection()
    try:
        updated = await collection.find_one_and_update(query, inc, upsert=True, return_document=ReturnDocument.AFTER)
    except DuplicateKeyError:
        # The filter matched nothing, so the upsert tried to insert, and the
        # unique (user, bucket, window) key already existed. Two causes:
        #   1. the counter is at the limit (`used < limit` excluded it), or
        #   2. a concurrent caller created this window's document a moment ago
        #      and we lost the insert race (documented Mongo behaviour for
        #      upsert against a unique index).
        # Retry as a plain conditional update. The document exists now, so
        # None here means "at limit" and nothing else.
        updated = await collection.find_one_and_update(query, inc, return_document=ReturnDocument.AFTER)
    return (None if updated is None else updated["used"]), ends_at


async def usage(user_id: str, bucket: str, window_seconds: int) -> tuple[int, datetime]:
    """How much of this window the caller has used, and when the window ends.

    A read, never an increment: for showing an allowance, not for spending it.
    """
    window_key, ends_at = _window(window_seconds)
    row = await RateCounter.get_motor_collection().find_one(
        {"user_id": user_id, "bucket": bucket, "window_key": window_key}, {"used": 1}
    )
    return (row["used"] if row else 0), ends_at


async def try_consume(user_id: str, bucket: str, limit: int, window_seconds: int) -> bool:
    """Take one unit if available, returning False instead of raising at the limit."""
    used, _ = await _try_increment(user_id, bucket, limit, window_seconds)
    return used is not None


async def consume(user_id: str, bucket: str, limit: int, window_seconds: int) -> int:
    """Take one unit from the caller's allowance. Returns the new usage count.

    Raises AppError("rate_limited") when the allowance is exhausted, carrying when
    it comes back: `resets_at` (ISO-8601 UTC) and `retry_after_seconds` until then.
    """
    used, resets_at = await _try_increment(user_id, bucket, limit, window_seconds)
    if used is None:
        logger.info("rate_limited", bucket=bucket, limit=limit)
        raise AppError(
            "rate_limited",
            status_code=429,
            bucket=bucket,
            limit=limit,
            retry_after_seconds=max(1, math.ceil(resets_at.timestamp() - time.time())),
            resets_at=resets_at.isoformat(),
        )
    return used


async def refund(user_id: str, bucket: str, window_seconds: int) -> None:
    """Decrement the *current* window's counter by one, never taking it below zero.

    It does not know which window the unit was spent in: a turn that straddles a window boundary gives a unit back
    in the new window (and nothing when the new window's counter is still at zero).
    """
    window_key, _ = _window(window_seconds)
    await RateCounter.get_motor_collection().update_one(
        {"user_id": user_id, "bucket": bucket, "window_key": window_key, "used": {"$gt": 0}},
        {"$inc": {"used": -1}},
    )
