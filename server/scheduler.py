"""Best-effort in-process scanning for plugin-defined proactive events."""

import asyncio

from server.agent.compose import compose_notification
from server.entitlements import entitled_apps
from server.logging_config import get_logger
from server.models import Device, UserApp
from server.notifications import already_notified, consume_notification_quota, mark_notified, proactive_enabled
from server.sdk import AppContext, TriggerEvent

logger = get_logger(__name__)


async def _user_locale_tz(user_id: str) -> tuple[str | None, str | None]:
    rows = await Device.find(Device.user_id == user_id).sort("-updated_at").limit(1).to_list()
    device = rows[0] if rows else None
    return (device.locale, device.timezone) if device else (None, None)


async def _scan_user(app, user_id: str, trigger_apps: dict) -> None:
    settings = app.state.settings
    model = app.state.model
    # Gate before partition: no model or kill-switch off → every event is templated.
    compose_available = model is not None and settings.notify_compose_enabled
    installed = {row.app_id for row in await UserApp.find(UserApp.user_id == user_id).to_list()}
    ctx = AppContext(user_id=user_id)
    composed: list[TriggerEvent] = []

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
                if compose_available and event.compose:
                    composed.append(event)
                    continue
                try:
                    if await already_notified(user_id, event.key):
                        continue
                    if not await consume_notification_quota(user_id, settings):
                        return
                    if not await mark_notified(user_id, event.key):
                        continue
                    await app.state.push.send_data_to_user(user_id, _templated_payload(event))
                except Exception:
                    logger.exception(
                        "scheduler_event_failed",
                        user_id=user_id,
                        app_id=app_id,
                        event_key=getattr(event, "key", None),
                    )

    if composed:
        await _compose_and_send(app, user_id, ctx, composed)


def _templated_payload(event: TriggerEvent) -> dict:
    data = {str(k): str(v) for k, v in event.params.items()}
    data["type"] = str(event.type)
    return data


async def _compose_and_send(app, user_id: str, ctx, events: list[TriggerEvent]) -> None:
    settings = app.state.settings
    try:
        survivors = [e for e in events if not await already_notified(user_id, e.key)]
        if not survivors:
            return
        if not await consume_notification_quota(user_id, settings):
            return  # defer; survivors stay unmarked and retry a later scan
        # Claim before composing: the LLM only ever runs on events this scan owns.
        claimed = [e for e in survivors if await mark_notified(user_id, e.key)]
        if not claimed:
            return  # all lost to an overlapping scan (quota unit spent; rare, accepted)
        apps = await entitled_apps(app.state.registry, user_id)
        locale, timezone = await _user_locale_tz(user_id)
        # Ponytail: this remains serial per user until notification volume justifies
        # bounded parallel composition with a semaphore.
        draft = await compose_notification(ctx, claimed, apps, app.state.model, settings, locale, timezone)
        if draft is None:
            for event in claimed:  # already marked; templated fallback reuses the quota unit
                await app.state.push.send_data_to_user(user_id, _templated_payload(event))
            return
        await app.state.push.send_data_to_user(
            user_id,
            {"type": "agent_message", "title": draft.title, "body": draft.body},
        )
    except Exception:
        logger.exception("scheduler_compose_failed", user_id=user_id)


async def scan_once(app) -> None:
    """Scan all installed trigger apps once without letting failures escape."""
    try:
        trigger_apps = {app_id: loaded for app_id, loaded in app.state.registry.apps.items() if loaded.triggers}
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
