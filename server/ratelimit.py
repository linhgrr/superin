"""Atomic, Mongo-backed rate limiting and AI quota.

Mongo rather than Redis on purpose: the AI quota is billing-relevant, so it
must be durable and auditable. A Redis counter that is lost hands users free
quota, and it would add an infrastructure component to deploy for speed this
project does not yet need. See sub-project 1's decision log for the reasoning.

The check and the increment are ONE `find_one_and_update` with a
`used < limit` filter. Any read-then-write version lets N concurrent callers
all observe `limit - 1` and all proceed.
"""

import time

from pymongo import ReturnDocument
from pymongo.errors import DuplicateKeyError

from server.errors import AppError
from server.logging_config import get_logger
from server.models import RateCounter

logger = get_logger(__name__)


def _window_key(window_seconds: int) -> str:
    return f"{window_seconds}:{int(time.time()) // window_seconds}"


async def consume(user_id: str, bucket: str, limit: int, window_seconds: int) -> int:
    """Take one unit from the caller's allowance. Returns the new usage count.

    Raises AppError("rate_limited") when the allowance is exhausted.
    """
    query = {
        "user_id": user_id,
        "bucket": bucket,
        "window_key": _window_key(window_seconds),
        "used": {"$lt": limit},
    }
    inc = {"$inc": {"used": 1}}
    collection = RateCounter.get_motor_collection()
    try:
        updated = await collection.find_one_and_update(
            query, inc, upsert=True, return_document=ReturnDocument.AFTER
        )
    except DuplicateKeyError:
        # The filter matched nothing, so the upsert tried to insert, and the
        # unique (user, bucket, window) key already existed. Two causes:
        #   1. the counter is at the limit (`used < limit` excluded it), or
        #   2. a concurrent caller created this window's document a moment ago
        #      and we lost the insert race (documented Mongo behaviour for
        #      upsert against a unique index).
        # Retry as a plain conditional update. The document exists now, so
        # None here means "at limit" and nothing else.
        updated = await collection.find_one_and_update(
            query, inc, return_document=ReturnDocument.AFTER
        )
    if updated is None:
        logger.info("rate_limited", bucket=bucket, limit=limit)
        raise AppError(
            "rate_limited",
            status_code=429,
            bucket=bucket,
            limit=limit,
            retry_after_seconds=window_seconds,
        )
    return updated["used"]
