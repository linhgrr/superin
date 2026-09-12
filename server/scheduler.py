"""Best-effort in-process scanning for plugin-defined proactive events."""

import asyncio

from server.logging_config import get_logger
from server.models import UserApp
from server.notifications import already_notified, consume_notification_quota, mark_notified, proactive_enabled
from server.sdk import AppContext

logger = get_logger(__name__)


async def _scan_user(app, user_id: str, trigger_apps: dict) -> None:
    installed = {
        row.app_id
        for row in await UserApp.find(UserApp.user_id == user_id).to_list()
    }
    ctx = AppContext(user_id=user_id)

    for app_id, loaded in trigger_apps.items():
        if app_id not in installed:
            continue
        try:
            if not await proactive_enabled(user_id, app_id):
                continue
        except Exception:
            logger.exception("scheduler_preference_lookup_failed", user_id=user_id, app_id=app_id)
            continue

        for trigger in loaded.triggers:
            try:
                events = list(await trigger(ctx))
            except Exception:
                logger.exception(
                    "scheduler_trigger_failed",
                    user_id=user_id,
                    app_id=app_id,
                    trigger=getattr(trigger, "__name__", repr(trigger)),
                )
                continue

            for event in events:
                try:
                    if await already_notified(user_id, event.key):
                        continue
                    if not await consume_notification_quota(user_id, app.state.settings):
                        return
                    # Claim before sending. The unique index makes delivery at-most-once
                    # when scans overlap; a best-effort send lost after this claim is not retried.
                    if not await mark_notified(user_id, event.key):
                        continue
                    data = {str(key): str(value) for key, value in event.params.items()}
                    data["type"] = str(event.type)
                    await app.state.push.send_data_to_user(user_id, data)
                except Exception:
                    logger.exception(
                        "scheduler_event_failed",
                        user_id=user_id,
                        app_id=app_id,
                        event_key=getattr(event, "key", None),
                    )


async def scan_once(app) -> None:
    """Scan all installed trigger apps once without letting failures escape."""
    try:
        trigger_apps = {
            app_id: loaded
            for app_id, loaded in app.state.registry.apps.items()
            if loaded.triggers
        }
        if not trigger_apps:
            return
        user_ids = await UserApp.distinct(
            "user_id",
            {"app_id": {"$in": list(trigger_apps)}},
        )
        for user_id in user_ids:
            try:
                await _scan_user(app, user_id, trigger_apps)
            except Exception:
                logger.exception("scheduler_user_scan_failed", user_id=user_id)
    except Exception:
        logger.exception("scheduler_scan_failed")


async def _scheduler_loop(app) -> None:
    while True:
        try:
            await scan_once(app)
        except asyncio.CancelledError:
            return
        except Exception:
            # scan_once is itself best-effort; this guard keeps a future regression
            # from silently killing the long-lived task.
            logger.exception("scheduler_cycle_failed")
        try:
            await asyncio.sleep(app.state.settings.scheduler_interval_seconds)
        except asyncio.CancelledError:
            return


def start_scheduler(app) -> asyncio.Task | None:
    if not app.state.settings.fcm_enabled:
        app.state.scheduler_task = None
        return None

    # Ponytail: this is an O(users x apps) full scan in one process. A second
    # instance scans too, but NotifiedEvent's unique claim keeps delivery
    # at-most-once; move to per-user or event-driven scheduling if volume grows.
    task = asyncio.create_task(_scheduler_loop(app), name="proactive-notification-scheduler")
    app.state.scheduler_task = task
    return task
