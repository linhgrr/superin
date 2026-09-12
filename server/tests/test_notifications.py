from server.config import Settings
from server.models import NotificationPref, NotifiedEvent, RateCounter
from server.notifications import (
    already_notified,
    consume_notification_quota,
    mark_notified,
    proactive_enabled,
)


async def test_proactive_notifications_default_on_and_honor_disabled_row(core_db):
    assert await proactive_enabled("u1", "todo") is True

    await NotificationPref(user_id="u1", app_id="todo", enabled=False).insert()

    assert await proactive_enabled("u1", "todo") is False
    assert await proactive_enabled("u1", "notes") is True


async def test_notified_event_mark_is_idempotent(core_db):
    assert await already_notified("u1", "todo-due:1") is False

    assert await mark_notified("u1", "todo-due:1") is True
    assert await mark_notified("u1", "todo-due:1") is False

    assert await already_notified("u1", "todo-due:1") is True
    assert await already_notified("u2", "todo-due:1") is False
    assert await NotifiedEvent.find(NotifiedEvent.user_id == "u1").count() == 1


async def test_notification_quota_uses_configured_daily_limit(core_db):
    settings = Settings(quota_notifications_daily=2)

    assert await consume_notification_quota("u1", settings) is True
    assert await consume_notification_quota("u1", settings) is True
    assert await consume_notification_quota("u1", settings) is False

    counter = await RateCounter.find_one(RateCounter.user_id == "u1", RateCounter.bucket == "notify")
    assert counter is not None
    assert counter.used == 2
