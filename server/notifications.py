"""Persistence and quota helpers for proactive notification delivery."""

from pymongo.errors import DuplicateKeyError

from server import ratelimit
from server.models import NotificationPref, NotifiedEvent

_DAY_SECONDS = 24 * 3600


async def proactive_enabled(user_id: str, app_id: str) -> bool:
    pref = await NotificationPref.find_one(
        NotificationPref.user_id == user_id,
        NotificationPref.app_id == app_id,
    )
    return True if pref is None else pref.enabled


async def already_notified(user_id: str, key: str) -> bool:
    event = await NotifiedEvent.find_one(
        NotifiedEvent.user_id == user_id,
        NotifiedEvent.event_key == key,
    )
    return event is not None


async def mark_notified(user_id: str, key: str) -> bool:
    try:
        await NotifiedEvent(user_id=user_id, event_key=key).insert()
    except DuplicateKeyError:
        # The unique index is the final idempotency guard when scans overlap.
        return False
    return True


async def consume_notification_quota(user_id: str, settings) -> bool:
    return await ratelimit.try_consume(
        user_id,
        "notify",
        settings.quota_notifications_daily,
        _DAY_SECONDS,
    )
