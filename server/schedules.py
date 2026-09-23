"""Platform scheduling: a push at a known time, once or on a recurrence.

Plugins reach this only through `AppContext.schedule` (server/sdk/context.py). The rows
live in `scheduled_jobs` (server/models.py); the dispatcher below fires them.
"""

import contextlib
from datetime import UTC, datetime, time
from zoneinfo import ZoneInfo

from dateutil.rrule import DAILY, MO, MONTHLY, WEEKLY, rrule
from pymongo import ReturnDocument
from pymongo.errors import DuplicateKeyError

from server.errors import AppError
from server.models import ScheduledJob
from server.sdk import Repeat, Schedule, as_utc, utc_now

_FREQ = {"day": DAILY, "week": WEEKLY, "month": MONTHLY}

# A runaway guard (a looping plugin or agent), not a quota: nobody tunes it, so it is a
# constant. Tests monkeypatch it.
SCHEDULE_MAX_PER_APP = 200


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
    return rrule(_FREQ[repeat.every], interval=repeat.interval, dtstart=dtstart, **extra)


def next_fire(repeat: Repeat, after: datetime) -> datetime:
    """The first occurrence strictly after `after`, as UTC at millisecond precision."""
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
        raise ValueError("repeat has no occurrence after the given time")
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
    fields = {
        "type": type,
        "params": {str(k): str(v) for k, v in params.items()},
        "at": at,
        "repeat": repeat.model_dump(mode="json") if repeat is not None else None,
        "deliver_late": deliver_late,
        "next_fire_at": at if at is not None else next_fire(repeat, now),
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
        # A concurrent upsert of this key inserted first; ours lands as an update below.
        with contextlib.suppress(DuplicateKeyError):
            await collection.insert_one({**scope, **fields, "created_at": now})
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
