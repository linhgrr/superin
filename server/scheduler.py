"""Best-effort in-process scanning for plugin-defined proactive events."""

import asyncio
from dataclasses import replace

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
    entitled = {loaded.manifest.id for loaded in await entitled_apps(app.state, user_id)}
    # Built on the first app left to scan, so a user with none costs no device lookup.
    ctx: AppContext | None = None
    composed: list[tuple[str, TriggerEvent]] = []

    for app_id, loaded in trigger_apps.items():
        if app_id not in entitled:
            continue
        try:
            if not await proactive_enabled(user_id, app_id):
                continue
        except Exception:
            logger.exception("scheduler_preference_lookup_failed", user_id=user_id, app_id=app_id)
            continue
        if ctx is None:
            # Triggers read the user's local time (a budget push waits for 08:00); the device's zone is the one known.
            _, timezone = await _user_locale_tz(user_id)
            ctx = AppContext(user_id=user_id, timezone=timezone)

        for trigger in loaded.triggers:
            try:
                events = list(await trigger(replace(ctx, app_id=app_id)))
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
                    composed.append((app_id, event))
                    continue
                try:
                    event_key = _event_key(app_id, event)
                    if await already_notified(user_id, *_dedup_keys(app_id, event)):
                        continue
                    if not await consume_notification_quota(user_id, settings):
                        return
                    if not await mark_notified(user_id, event_key):
                        continue
                    await app.state.push.send_data_to_user(user_id, _templated_payload(app_id, event))
                except Exception:
                    logger.exception(
                        "scheduler_event_failed",
                        user_id=user_id,
                        app_id=app_id,
                        event_key=getattr(event, "key", None),
                    )

    if composed:
        await _compose_and_send(app, user_id, ctx, composed)


def _event_key(app_id: str, event: TriggerEvent) -> str:
    return f"{app_id}:{event.key}"


def _dedup_keys(app_id: str, event: TriggerEvent) -> tuple[str, str]:
    """Every spelling this event may already be claimed under, newest first.

    Scoping the key by app was a fix -- two plugins could otherwise claim each other's
    events -- but rows written before it carry the bare `TriggerEvent.key`, and one of
    those still means "this user has already been told". Read both and a deployment
    that upgrades mid-day does not replay every overdue task once; read only the new
    spelling and it does.

    Read-only: [_event_key] is the only thing ever written, and `NotifiedEvent` carries
    an `expires_at`, so the old rows retire themselves and this stops mattering without
    anyone having to remember to remove it. What it does inherit for that window is the
    collision it was fixing -- two apps that chose the same `event.key` still share a
    legacy row -- which is no worse than the behaviour those rows were written under.
    """
    return _event_key(app_id, event), event.key


def _templated_payload(app_id: str, event: TriggerEvent) -> dict:
    data = {str(k): str(v) for k, v in event.params.items()}
    data["type"] = str(event.type)
    data["app_id"] = app_id
    return data


async def _compose_and_send(app, user_id: str, ctx, events: list[tuple[str, TriggerEvent]]) -> None:
    settings = app.state.settings
    try:
        survivors = [
            (app_id, event)
            for app_id, event in events
            if not await already_notified(user_id, *_dedup_keys(app_id, event))
        ]
        if not survivors:
            return
        if not await consume_notification_quota(user_id, settings):
            return  # defer; survivors stay unmarked and retry a later scan
        # Claim before composing: the LLM only ever runs on events this scan owns.
        claimed = [
            (app_id, event) for app_id, event in survivors if await mark_notified(user_id, _event_key(app_id, event))
        ]
        if not claimed:
            return  # all lost to an overlapping scan (quota unit spent; rare, accepted)
        apps = await entitled_apps(app.state, user_id)
        locale, timezone = await _user_locale_tz(user_id)
        # Ponytail: this remains serial per user until notification volume justifies
        # bounded parallel composition with a semaphore.
        draft = await compose_notification(
            ctx,
            [event for _app_id, event in claimed],
            apps,
            app.state.model,
            settings,
            locale,
            timezone,
        )
        if draft is None:
            for app_id, event in claimed:  # already marked; templated fallback reuses the quota unit
                await app.state.push.send_data_to_user(user_id, _templated_payload(app_id, event))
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
        concurrency = app.state.settings.scheduler_max_concurrency
        after_user_id: str | None = None
        while True:
            match: dict = {"app_id": {"$in": list(trigger_apps)}}
            if after_user_id is not None:
                match["user_id"] = {"$gt": after_user_id}
            rows = (
                await UserApp.get_motor_collection()
                .aggregate(
                    [
                        {"$match": match},
                        {"$group": {"_id": "$user_id"}},
                        {"$sort": {"_id": 1}},
                        {"$limit": concurrency},
                    ]
                )
                .to_list(length=concurrency)
            )
            if not rows:
                break
            batch = [row["_id"] for row in rows]

            async def scan_user(user_id: str) -> None:
                try:
                    async with asyncio.timeout(app.state.settings.scheduler_user_timeout_seconds):
                        await _scan_user(app, user_id, trigger_apps)
                except Exception:
                    logger.exception("scheduler_user_scan_failed", user_id=user_id)

            await asyncio.gather(*(scan_user(user_id) for user_id in batch))
            after_user_id = batch[-1]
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

    # Ponytail: work is bounded and users are streamed in small batches, but this is
    # still an O(users x apps) polling scan. A second instance scans too, while
    # NotifiedEvent's unique claim keeps delivery at-most-once; move to sharded or
    # event-driven scheduling when the user/app product makes polling too expensive.
    task = asyncio.create_task(_scheduler_loop(app), name="proactive-notification-scheduler")
    app.state.scheduler_task = task
    return task
