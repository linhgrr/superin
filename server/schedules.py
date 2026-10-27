"""Platform scheduling: a push at a known time, once or on a recurrence.

Plugins reach this only through `AppContext.schedule` (server/sdk/context.py). The rows
live in `scheduled_jobs` (server/models.py); the dispatcher below fires them.
"""

import asyncio
from datetime import UTC, datetime, time, timedelta
from zoneinfo import ZoneInfo

from dateutil.rrule import DAILY, MO, MONTHLY, WEEKLY, rrule
from pydantic import ValidationError
from pymongo import ReturnDocument
from pymongo.errors import DuplicateKeyError

from server.entitlements import entitled_apps
from server.errors import AppError
from server.logging_config import get_logger
from server.models import ScheduledJob
from server.notifications import proactive_enabled
from server.sdk import Repeat, Schedule, as_utc, utc_now

logger = get_logger(__name__)

_FREQ = {"day": DAILY, "week": WEEKLY, "month": MONTHLY}

# A runaway guard (a looping plugin or agent), not a quota: nobody tunes it, so it is a
# constant. Tests monkeypatch it.
SCHEDULE_MAX_PER_APP = 200

SCHEDULE_BATCH = 100


def _rule(repeat: Repeat) -> rrule:
    hour, minute = (int(part) for part in repeat.time.split(":"))
    dtstart = datetime.combine(repeat.start, time(hour, minute), tzinfo=ZoneInfo(repeat.tz))
    extra: dict = {}
    if repeat.every == "week":
        extra = {"byweekday": repeat.weekdays, "wkst": MO}
    elif repeat.every == "month":
        day = repeat.month_day
        # 1..28 exist in every month. Past that, "the last existing day <= day": the
        # largest of 28..day this month has -- so 31 means every month's last day.
        extra = {"bymonthday": day} if day <= 28 else {"bymonthday": tuple(range(28, day + 1)), "bysetpos": -1}
    if repeat.until is not None:
        # The end of that local day, so an occurrence on it still fires on any DST day.
        extra["until"] = datetime.combine(repeat.until, time.max, tzinfo=ZoneInfo(repeat.tz))
    return rrule(_FREQ[repeat.every], interval=repeat.interval, dtstart=dtstart, **extra)


def next_fire(repeat: Repeat, after: datetime) -> datetime | None:
    """The first occurrence strictly after `after`, as UTC at millisecond precision.

    None when the rule has no occurrence after `after` (its `until` has passed).
    """
    after_utc = as_utc(after)
    rule = _rule(repeat)
    nxt = rule.after(after_utc.astimezone(ZoneInfo(repeat.tz)))
    # ZoneInfo caches instances, so rrule compares two datetimes that share one tzinfo
    # by WALL CLOCK, not by instant. In the DST fall-back hour that returns a time at or
    # before `after`, and the dispatcher's claim would then re-set the same next_fire_at
    # and fire again every tick. Step until the result is later as an instant.
    while nxt is not None and nxt.astimezone(UTC) <= after_utc:
        nxt = rule.after(nxt)
    if nxt is None:
        return None
    out = nxt.astimezone(UTC)
    return out.replace(microsecond=(out.microsecond // 1000) * 1000)


def _out(row: ScheduledJob) -> Schedule:
    return Schedule(
        key=row.key,
        type=row.type,
        params=row.params,
        at=row.at,
        repeat=Repeat.model_validate(row.repeat) if row.repeat else None,
        next_fire_at=row.next_fire_at,
        deliver_late=row.deliver_late,
    )


async def upsert(
    user_id: str,
    app_id: str,
    key: str,
    *,
    type: str,
    params: dict[str, str],
    at: datetime | None,
    repeat: Repeat | None,
    deliver_late: bool,
) -> Schedule:
    from server.account_state import ensure_account_active

    if (at is None) == (repeat is None) or not 1 <= len(key) <= 100 or not 1 <= len(type) <= 64 or len(params) > 20:
        raise AppError("validation_error", status_code=422)
    now = utc_now()
    if at is not None:
        at = as_utc(at).replace(microsecond=(at.microsecond // 1000) * 1000)
        if at <= now:
            raise AppError("validation_error", status_code=422)
    next_fire_at = at if at is not None else next_fire(repeat, now)
    if next_fire_at is None:
        # A repeat whose until leaves no fire after now: nothing to store.
        raise AppError("schedule_ended", status_code=422)
    fields = {
        "type": type,
        "params": {str(k): str(v) for k, v in params.items()},
        "at": at,
        "repeat": repeat.model_dump(mode="json") if repeat is not None else None,
        "deliver_late": deliver_late,
        "next_fire_at": next_fire_at,
        # Bumped on every write: the dispatcher's claim matches on it, so an edit
        # between its find and its claim makes the stale claim miss.
        "updated_at": now,
    }
    await ensure_account_active(user_id)
    scope = {"user_id": user_id, "app_id": app_id, "key": key}
    collection = ScheduledJob.get_motor_collection()
    raw = await collection.find_one_and_update(scope, {"$set": fields}, return_document=ReturnDocument.AFTER)
    if raw is None:
        count = await ScheduledJob.find(ScheduledJob.user_id == user_id, ScheduledJob.app_id == app_id).count()
        if count >= SCHEDULE_MAX_PER_APP:
            raise AppError("schedule_limit_reached", status_code=409)
        try:
            result = await collection.insert_one({**scope, **fields, "created_at": now})
            # Built from what was just written, not re-read: a delete racing the re-read
            # (account erasure, a concurrent unschedule) would otherwise turn `raw` into
            # None and crash `ScheduledJob.model_validate(raw)` below with a bare 500.
            raw = {**scope, **fields, "_id": result.inserted_id, "created_at": now}
        except DuplicateKeyError:
            # A concurrent upsert of this key inserted first; ours lands as an update,
            # so the actual persisted row -- not what we tried to write -- must come back.
            raw = await collection.find_one_and_update(scope, {"$set": fields}, return_document=ReturnDocument.AFTER)
    try:
        await ensure_account_active(user_id)
    except AppError:
        # Mirrors ScopedRepo.insert: a deletion that started mid-write must not keep the row.
        await collection.delete_one(scope)
        raise
    return _out(ScheduledJob.model_validate(raw))


async def delete(user_id: str, app_id: str, key: str) -> bool:
    from server.account_state import ensure_account_active

    await ensure_account_active(user_id)
    result = await ScheduledJob.get_motor_collection().delete_one({"user_id": user_id, "app_id": app_id, "key": key})
    return result.deleted_count == 1


async def list_for(user_id: str, app_id: str) -> list[Schedule]:
    rows = (
        await ScheduledJob.find(ScheduledJob.user_id == user_id, ScheduledJob.app_id == app_id)
        .sort("+next_fire_at", "+_id")
        .to_list()
    )
    return [_out(row) for row in rows]


async def _undeliverable(app, user_id: str, app_id: str) -> str | None:
    """Why this push may not go out now, or None when it may."""
    loaded = app.state.registry.apps.get(app_id)
    if loaded is None:
        return "app_unavailable"
    if not loaded.manifest.notifications:
        # A schedule fired by an app that never declared notifications = true would
        # otherwise push straight past the per-app toggle: ctx.schedule itself does not
        # enforce the flag (the loader only refuses it for a TRIGGERS-exporting app), so
        # this is the actual gate for a schedule-only app.
        return "notifications_not_declared"
    # ponytail: entitled_apps recomputes install ∩ entitlement for the whole account on
    # every job, so a full page of due schedules costs N+1 lookups. Memoize per user_id
    # for the page in fire_due if that ever measurably matters.
    if app_id not in {entitled.manifest.id for entitled in await entitled_apps(app.state, user_id)}:
        return "not_installed"
    if not await proactive_enabled(user_id, app_id):
        return "disabled"
    return None


async def _fire(app, job: ScheduledJob, now: datetime) -> bool:
    """Claim `job` and deliver it. True when this call won the claim."""
    seen = job.next_fire_at
    # updated_at is bumped by every upsert: any edit between the batch find and this
    # claim makes the claim miss, and the edited row is picked up fresh next pass. That
    # is what lets everything below read `job` rather than re-read the row.
    guard = {"_id": job.id, "next_fire_at": seen, "updated_at": job.updated_at}
    collection = ScheduledJob.get_motor_collection()
    finished = False
    if job.repeat is None:
        claimed = await collection.find_one_and_delete(guard)
    else:
        try:
            # max(): every occurrence missed while the server was down collapses into
            # this one.
            upcoming = next_fire(Repeat.model_validate(job.repeat), max(now, seen))
        except (ValidationError, ValueError):
            # A row whose stored `repeat` no longer validates would otherwise raise
            # before the claim -- on every tick, staying due at the head of the sort and
            # starving the rest of the page. Park it an hour out instead of deleting it:
            # spec §8 wants a loud, repeated signal, not silent loss.
            await collection.update_one(guard, {"$set": {"next_fire_at": now + timedelta(hours=1)}})
            logger.exception(
                "schedule_fire_skipped", reason="invalid_repeat", user_id=job.user_id, app_id=job.app_id, key=job.key
            )
            return True
        if upcoming is None:
            # Its until has passed: this is the last fire, so it leaves as a one-time
            # push does. The same guard, so an edit that extended until wins.
            finished = True
            claimed = await collection.find_one_and_delete(guard)
        else:
            claimed = await collection.find_one_and_update(guard, {"$set": {"next_fire_at": upcoming}})
    if claimed is None:
        return False
    log = {"user_id": job.user_id, "app_id": job.app_id, "key": job.key}
    if finished:
        logger.info("schedule_finished", **log)
    if now - seen > timedelta(seconds=app.state.settings.schedule_grace_seconds) and not job.deliver_late:
        logger.info("schedule_fire_skipped", reason="late", **log)
        return True
    reason = await _undeliverable(app, job.user_id, job.app_id)
    if reason is not None:
        logger.info("schedule_fire_skipped", reason=reason, **log)
        return True
    data = {**job.params, "type": job.type, "app_id": job.app_id}
    await app.state.push.send_data_to_user(job.user_id, data, high_priority=True)
    return True


async def fire_due(app, now: datetime | None = None) -> None:
    """Claim and deliver every schedule due at `now`, one page at a time."""
    now = now or utc_now()
    while True:
        # No `+_id` tie-break: pages re-query, so a stable order across equal
        # next_fire_at values buys nothing, and dropping it lets the single-field
        # next_fire_at index serve the sort alone.
        due = (
            await ScheduledJob.find(ScheduledJob.next_fire_at <= now)
            .sort("+next_fire_at")
            .limit(SCHEDULE_BATCH)
            .to_list()
        )
        claimed = 0
        for job in due:
            try:
                claimed += await _fire(app, job, now)
            except Exception:
                logger.exception("schedule_fire_failed", user_id=job.user_id, app_id=job.app_id, key=job.key)
        # claimed == 0: a page whose every row failed stays due at the head of the sort;
        # re-querying it at once would hammer a DB that is already struggling.
        if len(due) < SCHEDULE_BATCH or claimed == 0:
            return


async def _dispatcher_loop(app) -> None:
    while True:
        try:
            await fire_due(app)
        except asyncio.CancelledError:
            return
        except Exception:
            # fire_due is itself best-effort; this keeps a regression from killing the task.
            logger.exception("schedule_tick_failed")
        try:
            await asyncio.sleep(app.state.settings.schedule_tick_seconds)
        except asyncio.CancelledError:
            return


def start_schedule_dispatcher(app) -> asyncio.Task | None:
    if not app.state.settings.fcm_enabled:
        app.state.schedule_task = None
        return None
    # ponytail: one poller per instance; several instances all poll, and the conditional
    # claim keeps delivery at-most-once. Shard by next_fire_at when one poller cannot keep up.
    task = asyncio.create_task(_dispatcher_loop(app), name="schedule-dispatcher")
    app.state.schedule_task = task
    return task
