"""Platform scheduling: a push at a known time, once or on a recurrence.

Plugins reach this only through `AppContext.schedule` (server/sdk/context.py). The rows
live in `scheduled_jobs` (server/models.py); the dispatcher below fires them.
"""

from datetime import UTC, datetime, time
from zoneinfo import ZoneInfo

from dateutil.rrule import DAILY, MO, MONTHLY, WEEKLY, rrule

from server.sdk import Repeat, as_utc

_FREQ = {"day": DAILY, "week": WEEKLY, "month": MONTHLY}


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
