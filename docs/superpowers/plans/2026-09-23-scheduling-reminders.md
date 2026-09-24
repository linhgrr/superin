# Platform Scheduling + Reminders + Todo Due-Time Push Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Give every mini-app a durable "push at a known time" primitive,
`ctx.schedule(...)`, that works once or on a DST-correct recurrence. Ship a free
Reminders mini-app on top of it, and move Todo to one push at the exact due time.

**Architecture:**
- A platform collection `scheduled_jobs` holds one row per `(user, app, key)`, indexed
  on `next_fire_at`.
- A 60-second asyncio dispatcher claims due rows with an atomic conditional
  advance-or-delete. It then sends the templated data push `{**params, type, app_id}`
  with FCM high priority.
- Plugins reach it only through `AppContext`. The platform binds `app_id` into the ctx
  for tools and for plugin REST routes.
- Reminders has no collection of its own: its rows *are* the schedules. Todo derives a
  `due:{task_id}` schedule from each task.

**Tech Stack:** FastAPI, Beanie/Motor (MongoDB), pydantic v2, `python-dateutil`
(`rrule`), `zoneinfo` + `tzdata`, and pytest with pytest-asyncio against a real Mongo.
On Android: Kotlin 2.4, Compose Material3, Ktor, kotlinx.serialization, Robolectric.

**Spec:** `docs/superpowers/specs/2026-09-23-scheduling-reminders-design.md`. Read
it; it is binding. This plan argues from it, and where the two differ, the spec's
Review section explains why.

## Global Constraints

- **Rules.** Follow `AGENTS.md` in full: versions are fixed, dependency versions live in
  `gradle/libs.versions.toml`, ktlint, isolation, and user-visible strings are
  resources (`values/` English, `values-vi/` Vietnamese, prefixed `<app_id>_`).
- **Language.** Model-facing text is English. The backend never emits prose. Errors are
  raised as `AppError`, never `HTTPException`.
- **Plugin boundaries.**
  - `apps/*/service` imports only stdlib, third-party packages and `server.sdk`.
  - Plugin data goes through `ctx.repo(...)`, or through `ctx.schedule` for schedules.
  - Plugin backend tests live in `apps/<id>/tests/`. `server/tests` must stay green with
    every plugin deleted.
- **Generated code.** Never hand-edit a `generated/` directory; run
  `uv run python tools/codegen/generate.py`.
- **Error codes.** Platform codes live in `PLATFORM_ERROR_CODES` and in the SDK's
  `toUserMessage`. Plugin codes start with `<app_id>_` and have a same-named string
  resource in the plugin.
- **Screens.** `<X>Route` does integration; `<X>Screen` is a pure function of state and
  never receives a ViewModel.
- **Kotlin tooling.** `@Composable` code goes through the `kta-compose-developer`
  agent, Kotlin tests through `kta-unit-test`, and any Kotlin diff through
  `kta-code-review`.
- **Ponytail.** Implementers invoke `ponytail:ponytail` (full) before writing code.
- **Timezone tests.** Time-zone tests use **real** `ZoneInfo`, never a monkeypatched
  one; `tzdata` is already a runtime dependency. `strftime("%A")` is banned in anything
  model-facing.
- **New runtime dependency:** `python-dateutil` (`uv add python-dateutil`).
- **Gate environment on this machine.**
  - `export JAVA_HOME="/c/Program Files/Amazon Corretto/jdk21.0.2_13"` before any
    `./gradlew` or codegen run.
  - Mongo runs as the Docker container `superin-test-mongo` on `localhost:27017`.
  - One `asgi_lifespan` startup-timeout ERROR under full-suite load is a known flake:
    re-run that module alone.
- **Commits** are conventional, and each ends with the trailer
  `Co-Authored-By: Claude Opus 5.5 (1M context) <noreply@anthropic.com>`.

## File Structure

| File | Responsibility |
|---|---|
| `server/sdk/schedules.py` (new) | Public `Repeat` / `Schedule` models for plugins |
| `server/schedules.py` (new) | `next_fire` math; the `upsert` / `delete` / `list_for` storage ops; the dispatcher (`fire_due`, `_fire`, loop, `start_schedule_dispatcher`) |
| `server/models.py` | `ScheduledJob` document; `CORE_DOCUMENTS` |
| `server/sdk/context.py` | `AppContext.app_id` / `.timezone`, plus `schedule` / `unschedule` / `schedules` |
| `server/agent/dispatch.py`, `server/entitlements.py`, `server/agent/api.py`, `server/scheduler.py` | Bind `app_id` / `timezone` into ctx |
| `server/push.py` | `send_data_to_user(..., high_priority=)` |
| `server/db.py`, `server/config.py` | Dispatcher lifecycle and settings |
| `server/sdk/manifest.py`, `server/loader.py`, `server/notifications_routes.py` | `notifications` manifest flag → prefs list |
| `server/errors.py`, `platform/android/sdk/.../ErrorMessages.kt` + strings | The `schedule_limit_reached` platform code |
| `server/account.py` | Erasure inventory |
| `server/tests/fixtures/apps/demo/*` | `flagged` field, `TRIGGERS`, `/whoami` route, `demo.whoami` tool, `notifications = true` |
| `apps/reminders/**` (new) | Reminders plugin: service, tests, Android UI |
| `apps/todo/service/schedule.py` (new) | `sync_due_schedule` / `drop_due_schedule` |
| `apps/todo/service/{api,tools,__init__}.py`, `app.toml` | Call sites; trigger removed |

---

## Part A — Platform

### Task 1: `Repeat` model and DST-correct `next_fire`

**Files:**
- Modify: `pyproject.toml` and `uv.lock` (via `uv add python-dateutil`)
- Create: `server/sdk/schedules.py`
- Modify: `server/sdk/__init__.py`
- Create: `server/schedules.py` (only `next_fire` in this task)
- Test: `server/tests/test_schedule_recurrence.py`

**Interfaces:**
- Produces: `server.sdk.Repeat`, `server.sdk.Schedule` (pydantic models, exact fields below),
  and `server.schedules.next_fire(repeat: Repeat, after: datetime) -> datetime`. The result
  is tz-aware UTC at millisecond precision and strictly `> after`.

- [ ] **Step 1: Add the dependency**

Run: `uv add python-dateutil`
Expected: `pyproject.toml` `dependencies` gains `"python-dateutil>=2.9..."`, and `uv.lock`
updates.

- [ ] **Step 2: Write the failing tests** — `server/tests/test_schedule_recurrence.py`

```python
"""Recurrence math for `AppContext.schedule` (server/schedules.py).

Real zones only: a test that monkeypatches ZoneInfo passes against a fake while the
feature is a production no-op -- that is how agent local time first shipped broken.
"""

import zoneinfo
from datetime import UTC, date, datetime

import pytest
from pydantic import ValidationError

from server.schedules import next_fire
from server.sdk import Repeat


def _utc(*parts: int) -> datetime:
    return datetime(*parts, tzinfo=UTC)


def test_the_server_has_real_timezone_data():
    # Every test below is meaningless against an empty TZPATH (no tzdata package).
    assert len(zoneinfo.available_timezones()) > 400


def test_daily_keeps_local_wall_clock_across_dst_start():
    # US DST starts 2026-03-08: 07:00 EST is 12:00Z, 07:00 EDT is 11:00Z.
    repeat = Repeat(every="day", time="07:00", start=date(2026, 3, 1), tz="America/New_York")
    assert next_fire(repeat, _utc(2026, 3, 6, 13, 0)) == _utc(2026, 3, 7, 12, 0)
    assert next_fire(repeat, _utc(2026, 3, 7, 13, 0)) == _utc(2026, 3, 8, 11, 0)


def test_fall_back_hour_never_returns_a_time_at_or_before_after():
    # US DST ends 2026-11-01. 01:45 EDT (05:45Z) has already fired; `after` is 01:30 EST.
    # rrule compares by wall clock, so without the guard loop it returns 05:45Z < after.
    repeat = Repeat(every="day", time="01:45", start=date(2026, 10, 1), tz="America/New_York")
    after = _utc(2026, 11, 1, 6, 30)
    result = next_fire(repeat, after)
    assert result > after
    assert result == _utc(2026, 11, 2, 6, 45)


def test_nonexistent_local_time_fires_once_without_raising():
    # 02:30 does not exist on 2026-03-08 in New York; it resolves to 03:30 EDT (07:30Z).
    repeat = Repeat(every="day", time="02:30", start=date(2026, 3, 1), tz="America/New_York")
    first = next_fire(repeat, _utc(2026, 3, 8, 5, 0))
    second = next_fire(repeat, first)
    assert first == _utc(2026, 3, 8, 7, 30)
    assert second == _utc(2026, 3, 9, 6, 30)


def test_every_two_weeks_on_chosen_weekdays():
    # 2026-09-21 is a Monday; 09:00 in Ho Chi Minh (UTC+7) is 02:00Z.
    repeat = Repeat(
        every="week", interval=2, weekdays=[0, 2], time="09:00", start=date(2026, 9, 21), tz="Asia/Ho_Chi_Minh"
    )
    fires, t = [], _utc(2026, 9, 20, 0, 0)
    for _ in range(4):
        t = next_fire(repeat, t)
        fires.append(t)
    assert fires == [_utc(2026, 9, 21, 2), _utc(2026, 9, 23, 2), _utc(2026, 10, 5, 2), _utc(2026, 10, 7, 2)]


def test_monthly_31st_clamps_to_the_last_day():
    repeat = Repeat(every="month", month_day=31, time="08:00", start=date(2027, 1, 1), tz="UTC")
    jan = next_fire(repeat, _utc(2027, 1, 1))
    feb = next_fire(repeat, jan)
    mar = next_fire(repeat, feb)
    assert (jan, feb, mar) == (_utc(2027, 1, 31, 8), _utc(2027, 2, 28, 8), _utc(2027, 3, 31, 8))
    leap = Repeat(every="month", month_day=31, time="08:00", start=date(2028, 2, 1), tz="UTC")
    assert next_fire(leap, _utc(2028, 2, 1)) == _utc(2028, 2, 29, 8)


def test_every_three_months_on_the_15th():
    repeat = Repeat(every="month", interval=3, month_day=15, time="09:00", start=date(2026, 10, 1), tz="UTC")
    first = next_fire(repeat, _utc(2026, 10, 1))
    assert (first, next_fire(repeat, first)) == (_utc(2026, 10, 15, 9), _utc(2027, 1, 15, 9))


def test_a_future_start_is_the_first_possible_fire():
    repeat = Repeat(every="day", interval=3, time="07:00", start=date(2026, 12, 1), tz="UTC")
    assert next_fire(repeat, _utc(2026, 9, 23)) == _utc(2026, 12, 1, 7)


def test_next_fire_is_strictly_after():
    repeat = Repeat(every="day", time="07:00", start=date(2026, 9, 1), tz="UTC")
    assert next_fire(repeat, _utc(2026, 9, 23, 7, 0)) == _utc(2026, 9, 24, 7, 0)


def test_ho_chi_minh_daily():
    repeat = Repeat(every="day", time="07:00", start=date(2026, 9, 23), tz="Asia/Ho_Chi_Minh")
    assert next_fire(repeat, _utc(2026, 9, 23, 0, 0)) == _utc(2026, 9, 24, 0, 0)


@pytest.mark.parametrize(
    "fields",
    [
        {"every": "day", "weekdays": [0]},
        {"every": "week", "month_day": 3},
        {"every": "week", "weekdays": []},
        {"every": "week", "weekdays": [1, 1]},
        {"every": "week", "weekdays": [7]},
        {"every": "month", "month_day": 32},
        {"every": "day", "time": "7:00"},
        {"every": "day", "time": "24:00"},
        {"every": "day", "tz": "Mars/Olympus"},
        {"every": "day", "interval": 0},
        {"every": "day", "interval": 100},
        {"every": "day", "unknown": 1},
    ],
)
def test_invalid_repeat_is_rejected(fields):
    base = {"time": "07:00", "start": date(2026, 9, 21), "tz": "UTC"}
    with pytest.raises(ValidationError):
        Repeat(**{**base, **fields})


def test_week_and_month_default_from_start_and_weekdays_are_sorted():
    start = date(2026, 9, 23)  # a Wednesday
    assert Repeat(every="week", time="07:00", start=start, tz="UTC").weekdays == [2]
    assert Repeat(every="month", time="07:00", start=start, tz="UTC").month_day == 23
    assert Repeat(every="week", weekdays=[4, 0], time="07:00", start=start, tz="UTC").weekdays == [0, 4]
```

- [ ] **Step 3: Run the tests to verify they fail**

Run: `uv run pytest server/tests/test_schedule_recurrence.py -v`
Expected: collection ERROR, `ImportError: cannot import name 'next_fire'` (or `Repeat`).

- [ ] **Step 4: Implement** — `server/sdk/schedules.py`

```python
"""Public types for `AppContext.schedule`: a push at a known future time.

A schedule is platform data keyed by (user, app, key). At its fire time the platform
sends the templated data push `{**params, "type": type, "app_id": app_id}`, which the
client localizes by `type` exactly as it does a trigger event (server/sdk/triggers.py).
"""

import re
from datetime import date
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, model_validator

from server.sdk.datetime_utils import UtcMillis, known_timezone_or_none

_HHMM = re.compile(r"^([01]\d|2[0-3]):[0-5]\d$")


class Repeat(BaseModel):
    """A recurrence in the user's own wall-clock time, anchored at `start`."""

    model_config = ConfigDict(extra="forbid")

    every: Literal["day", "week", "month"]
    interval: int = Field(default=1, ge=1, le=99)
    # 0=Mon..6=Sun, only with every="week"; defaults to start's weekday.
    weekdays: list[int] | None = None
    # 1..31, only with every="month"; a month without that day fires on its last day.
    month_day: int | None = None
    time: str
    start: date
    tz: str

    @model_validator(mode="after")
    def _check(self) -> "Repeat":
        if not _HHMM.match(self.time):
            raise ValueError("time must be HH:MM (24h)")
        if known_timezone_or_none(self.tz) is None:
            raise ValueError("tz is not a timezone this server knows")
        if self.every != "week" and self.weekdays is not None:
            raise ValueError("weekdays is only valid with every='week'")
        if self.every != "month" and self.month_day is not None:
            raise ValueError("month_day is only valid with every='month'")
        if self.every == "week":
            days = self.weekdays if self.weekdays is not None else [self.start.weekday()]
            if not days or len(set(days)) != len(days) or any(not 0 <= d <= 6 for d in days):
                raise ValueError("weekdays must be distinct values 0..6")
            self.weekdays = sorted(days)
        if self.every == "month":
            day = self.month_day if self.month_day is not None else self.start.day
            if not 1 <= day <= 31:
                raise ValueError("month_day must be 1..31")
            self.month_day = day
        return self


class Schedule(BaseModel):
    """One of this (user, app)'s schedules, as `AppContext.schedules()` returns it."""

    key: str
    type: str
    params: dict[str, str]
    at: UtcMillis | None = None
    repeat: Repeat | None = None
    next_fire_at: UtcMillis
    deliver_late: bool = False
```

In `server/sdk/__init__.py`, add `from server.sdk.schedules import Repeat, Schedule` and put
`"Repeat"` and `"Schedule"` into `__all__` in sorted position. **Order matters:** place the
import *after* `from server.sdk.datetime_utils import ...`.

Create `server/schedules.py`:

```python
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
```

- [ ] **Step 5: Run the tests to verify they pass**

Run: `uv run pytest server/tests/test_schedule_recurrence.py -v`
Expected: all PASS.

Then run `uv run ruff check server && uv run ruff format --check server`, and fix anything
it reports.

- [ ] **Step 6: Commit**

```bash
git add pyproject.toml uv.lock server/sdk/schedules.py server/sdk/__init__.py server/schedules.py server/tests/test_schedule_recurrence.py
git commit -m "feat(sdk): Repeat recurrence with DST-correct next_fire"
```

---

### Task 2: `scheduled_jobs` storage and the `ctx.schedule` API

**Files:**
- Modify: `server/models.py` (add `ScheduledJob`; append to `CORE_DOCUMENTS`)
- Modify: `server/account.py` (append `ScheduledJob` to `_CORE_OWNED`)
- Modify: `server/schedules.py` (`SCHEDULE_MAX_PER_APP`, `upsert`, `delete`, `list_for`)
- Modify: `server/sdk/context.py` (`AppContext` fields + methods)
- Modify: `server/errors.py` (`"schedule_limit_reached"` in `PLATFORM_ERROR_CODES`)
- Modify: `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ErrorMessages.kt`
- Modify: `platform/android/sdk/src/main/res/values/strings.xml` and `values-vi/strings.xml`
- Test: `server/tests/test_schedule_api.py`

**Interfaces:**
- Consumes: `Repeat`, `Schedule`, `next_fire` (Task 1).
- Produces:
  - The fields `AppContext(user_id, app_id=None, timezone=None)`.
  - `await ctx.schedule(key, *, type, params, at=None, repeat=None, deliver_late=False) -> Schedule`.
  - `await ctx.unschedule(key) -> bool`.
  - `await ctx.schedules() -> list[Schedule]`, sorted by `next_fire_at`.
  - `server.models.ScheduledJob`; `server.schedules.SCHEDULE_MAX_PER_APP = 200`.
  - Error `AppError("schedule_limit_reached", 409)`. Bad input raises
    `AppError("validation_error", 422)`, and a missing `app_id` raises `RuntimeError`.

- [ ] **Step 1: Write the failing tests** — `server/tests/test_schedule_api.py`

```python
from datetime import date, timedelta

import pytest

from server import schedules
from server.errors import AppError
from server.models import AccountDeletion, ScheduledJob
from server.sdk import AppContext, Repeat, utc_now


def _ctx(user: str = "u1", app: str = "demo") -> AppContext:
    return AppContext(user_id=user, app_id=app)


def _daily() -> Repeat:
    return Repeat(every="day", time="07:00", start=date(2026, 1, 1), tz="UTC")


async def test_a_one_shot_is_stored_and_an_upsert_replaces_it_in_place(core_db):
    at = utc_now() + timedelta(hours=1)
    first = await _ctx().schedule("k", type="demo_ping", params={"a": "1"}, at=at)
    later = at + timedelta(hours=1)
    second = await _ctx().schedule("k", type="demo_ping", params={"a": "2"}, at=later, deliver_late=True)

    assert first.next_fire_at == at
    assert (second.next_fire_at, second.params, second.deliver_late) == (later, {"a": "2"}, True)
    rows = await ScheduledJob.find_all().to_list()
    assert len(rows) == 1
    assert (rows[0].params, rows[0].next_fire_at, rows[0].deliver_late) == ({"a": "2"}, later, True)


async def test_a_repeat_is_scheduled_at_its_next_occurrence(core_db):
    schedule = await _ctx().schedule("daily", type="t", params={}, repeat=_daily())

    assert utc_now() < schedule.next_fire_at <= utc_now() + timedelta(days=1)
    assert schedule.repeat == _daily()
    assert schedule.at is None


async def test_schedules_are_scoped_to_one_user_and_one_app(core_db):
    at = utc_now() + timedelta(hours=1)
    await _ctx("u1", "demo").schedule("k", type="t", params={}, at=at)
    await _ctx("u2", "demo").schedule("k", type="t", params={}, at=at)
    await _ctx("u1", "other").schedule("k", type="t", params={}, at=at)

    assert [s.key for s in await _ctx("u1", "demo").schedules()] == ["k"]
    assert await _ctx("u1", "demo").unschedule("k") is True
    assert await _ctx("u1", "demo").unschedule("k") is False
    assert await ScheduledJob.find_all().count() == 2


async def test_schedules_come_back_soonest_first(core_db):
    now = utc_now()
    await _ctx().schedule("late", type="t", params={}, at=now + timedelta(hours=3))
    await _ctx().schedule("soon", type="t", params={}, at=now + timedelta(hours=1))

    assert [s.key for s in await _ctx().schedules()] == ["soon", "late"]


@pytest.mark.parametrize("case", ["neither", "both", "past", "long_key", "too_many_params"])
async def test_bad_arguments_are_a_validation_error(core_db, case):
    future = utc_now() + timedelta(hours=1)
    kwargs = {
        "neither": {"key": "k", "params": {}},
        "both": {"key": "k", "params": {}, "at": future, "repeat": _daily()},
        "past": {"key": "k", "params": {}, "at": utc_now() - timedelta(seconds=1)},
        "long_key": {"key": "k" * 101, "params": {}, "at": future},
        "too_many_params": {"key": "k", "params": {str(i): "v" for i in range(21)}, "at": future},
    }[case]
    with pytest.raises(AppError) as raised:
        await _ctx().schedule(type="t", **kwargs)

    assert (raised.value.code, raised.value.status_code) == ("validation_error", 422)
    assert await ScheduledJob.find_all().count() == 0


async def test_the_cap_limits_inserts_but_not_upserts(core_db, monkeypatch):
    monkeypatch.setattr(schedules, "SCHEDULE_MAX_PER_APP", 2)
    at = utc_now() + timedelta(hours=1)
    await _ctx().schedule("a", type="t", params={}, at=at)
    await _ctx().schedule("b", type="t", params={}, at=at)

    with pytest.raises(AppError) as raised:
        await _ctx().schedule("c", type="t", params={}, at=at)
    assert (raised.value.code, raised.value.status_code) == ("schedule_limit_reached", 409)

    await _ctx().schedule("a", type="t", params={"edited": "1"}, at=at)  # an upsert still works
    await _ctx("u1", "other").schedule("c", type="t", params={}, at=at)  # the cap is per app
    assert await ScheduledJob.find_all().count() == 3


async def test_a_context_without_an_app_cannot_schedule():
    ctx = AppContext(user_id="u1")
    with pytest.raises(RuntimeError):
        await ctx.schedule("k", type="t", params={}, at=utc_now() + timedelta(hours=1))
    with pytest.raises(RuntimeError):
        await ctx.unschedule("k")
    with pytest.raises(RuntimeError):
        await ctx.schedules()


async def test_a_pending_account_deletion_blocks_new_schedules(core_db):
    await AccountDeletion(user_id="u1", expires_at=utc_now() + timedelta(hours=1)).insert()

    with pytest.raises(AppError) as raised:
        await _ctx().schedule("k", type="t", params={}, at=utc_now() + timedelta(hours=1))

    assert raised.value.code == "invalid_token"
    assert await ScheduledJob.find_all().count() == 0
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `uv run pytest server/tests/test_schedule_api.py -v`
Expected: ImportError on `ScheduledJob`, or `AppContext` rejecting `app_id`.

- [ ] **Step 3: Implement.**

`server/models.py`: add the class below after `NotifiedEvent`, and append `ScheduledJob` to
`CORE_DOCUMENTS`. The imports `Field`, `IndexModel`, `UtcMillis` and `utc_now` already exist
there; verify them.

```python
class ScheduledJob(Document):
    """One pending push at a known time (server/schedules.py).

    Platform-owned. A plugin reaches it only through `AppContext.schedule`, which binds
    `app_id` itself, so one plugin can never read or cancel another's rows.
    """

    user_id: str
    app_id: str
    key: str
    type: str
    params: dict[str, str] = Field(default_factory=dict)
    at: UtcMillis | None = None
    # Repeat.model_dump(mode="json"); kept as a dict so a Repeat field added later
    # never breaks reading older rows.
    repeat: dict | None = None
    deliver_late: bool = False
    next_fire_at: UtcMillis
    created_at: UtcMillis = Field(default_factory=utc_now)
    updated_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "scheduled_jobs"
        indexes = [
            IndexModel([("user_id", 1), ("app_id", 1), ("key", 1)], unique=True),
            IndexModel([("next_fire_at", 1)]),
        ]
```

`server/account.py`: append `ScheduledJob` to the `_CORE_OWNED` list (import it from
`server.models`). `test_every_user_owned_collection_is_reached` then covers it
automatically.

`server/schedules.py`: add these functions below `next_fire`.

```python
from datetime import datetime

from pymongo import ReturnDocument
from pymongo.errors import DuplicateKeyError

from server.errors import AppError
from server.models import ScheduledJob
from server.sdk import Schedule, utc_now

# A runaway guard (a looping plugin or agent), not a quota: nobody tunes it, so it is a
# constant. Tests monkeypatch it.
SCHEDULE_MAX_PER_APP = 200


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
        try:
            await collection.insert_one({**scope, **fields, "created_at": now})
        except DuplicateKeyError:
            pass  # a concurrent upsert of this key inserted first; ours lands as an update below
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
```

Merge these imports into the file's single import block; ruff's isort orders them.
`server.schedules` imports `server.models`, and `server.sdk` must not import
`server.schedules` at module level: that is the cycle the lazy imports below avoid.

`server/sdk/context.py`: change `AppContext`, keeping `repo`:

```python
from server.sdk.schedules import Repeat, Schedule  # at the top, beside the other imports


@dataclass
class AppContext:
    user_id: str
    # The plugin this context acts for. Bound by the platform, never by the plugin:
    # dispatch() sets it per tool from the tool's `<app_id>.` prefix, and
    # installed_context() sets it for every route of a plugin's router.
    app_id: str | None = None
    # The chat request's IANA zone (already validated), when this ctx serves a chat turn.
    timezone: str | None = None

    def repo(self, model: type[TDoc]) -> ScopedRepo[TDoc]:
        return ScopedRepo(model, self.user_id)

    def _plugin_id(self) -> str:
        if self.app_id is None:
            raise RuntimeError("schedule calls need a plugin identity; the platform binds AppContext.app_id")
        return self.app_id

    async def schedule(
        self,
        key: str,
        *,
        type: str,
        params: dict[str, str],
        at: datetime | None = None,
        repeat: Repeat | None = None,
        deliver_late: bool = False,
    ) -> Schedule:
        """Create or replace (by `key`) this user's push at `at`, or on `repeat`.

        At fire time the platform sends `{**params, "type": type, "app_id": <this app>}`
        as a high-priority data push. With `deliver_late=False`, a fire that is more than
        the grace window late is skipped.
        """
        from server import schedules as store  # server.models imports this module

        return await store.upsert(
            self.user_id,
            self._plugin_id(),
            key,
            type=type,
            params=params,
            at=at,
            repeat=repeat,
            deliver_late=deliver_late,
        )

    async def unschedule(self, key: str) -> bool:
        from server import schedules as store

        return await store.delete(self.user_id, self._plugin_id(), key)

    async def schedules(self) -> list[Schedule]:
        from server import schedules as store

        return await store.list_for(self.user_id, self._plugin_id())
```

(Add `from datetime import datetime` to the imports.)

`server/errors.py`: add `"schedule_limit_reached",` to `PLATFORM_ERROR_CODES`, in
alphabetical position: after `"rate_limited"` and before `"service_unavailable"`.

`ErrorMessages.kt`: add the arm
`"schedule_limit_reached" -> UserMessage(R.string.superin_error_schedule_limit)` beside
`"conflict"`. Then add the strings:
- `values/strings.xml`: `<string name="superin_error_schedule_limit">You have too many reminders scheduled. Delete a few and try again.</string>`
- `values-vi/strings.xml`: `<string name="superin_error_schedule_limit">Bạn đã đặt quá nhiều lịch nhắc. Hãy xoá bớt rồi thử lại.</string>`

- [ ] **Step 4: Run the tests to verify they pass**

Run: `uv run pytest server/tests/test_schedule_api.py server/tests/test_error_codes.py server/tests/test_account_deletion.py -v`
Expected: all PASS. The error-codes parity test proves the Kotlin arm and the Python set
agree.

Then run:

```bash
export JAVA_HOME="/c/Program Files/Amazon Corretto/jdk21.0.2_13"
./gradlew :platform-sdk:testDebugUnitTest ktlintCheck
```

Expected: BUILD SUCCESSFUL.

- [ ] **Step 5: Commit**

```bash
git add server/models.py server/account.py server/schedules.py server/sdk/context.py server/errors.py server/tests/test_schedule_api.py platform/android/sdk/src/main
git commit -m "feat(sdk): ctx.schedule / unschedule / schedules over a platform scheduled_jobs collection"
```

---

### Task 3: Bind `app_id` and `timezone` into the ctx

**Files:**
- Modify: `server/agent/dispatch.py` (the tool call site, ~line 79)
- Modify: `server/entitlements.py` (`installed_context.dep`)
- Modify: `server/agent/api.py` (`chat`, the `run_turn(` call)
- Modify: `server/scheduler.py` (`_scan_user`, the trigger call)
- Modify: `server/tests/fixtures/apps/demo/service/api.py` and `tools.py`
- Test: `server/tests/test_schedule_binding.py`

**Interfaces:**
- Consumes: the `AppContext.app_id` / `.timezone` fields (Task 2).
- Produces:
  - Every plugin tool call and every plugin REST route sees `ctx.app_id == <its app id>`.
  - A chat turn's tools see `ctx.timezone == ChatRequest.timezone`.
  - The demo fixture's `GET /v1/apps/demo/whoami` returns `{"app_id": ...}`, and its
    `demo.whoami` tool returns `{"app_id": ..., "timezone": ...}`.

- [ ] **Step 1: Extend the demo fixture.**

In `server/tests/fixtures/apps/demo/service/api.py`, add:

```python
@router.get("/whoami")
async def whoami(ctx: AppContext = Depends(get_app_context)) -> dict:
    # The platform binds ctx.app_id at the mount (server/entitlements.installed_context);
    # this route only reads it back.
    return {"app_id": ctx.app_id}
```

In `server/tests/fixtures/apps/demo/service/tools.py`, add:

```python
@tool("demo.whoami", "Report the plugin identity and timezone the platform bound.")
async def demo_whoami(ctx: AppContext) -> dict:
    return {"app_id": ctx.app_id, "timezone": ctx.timezone}


TOOLS = [demo_echo, demo_whoami]
```

Replace the old `TOOLS = [demo_echo]`. Check that no existing test asserts the demo
toolset is exactly one tool: `grep -rn "demo.echo\|demo__echo" server/tests`. If one does,
update it to include `demo.whoami`.

- [ ] **Step 2: Write the failing tests** — `server/tests/test_schedule_binding.py`

```python
import json

from asgi_lifespan import LifespanManager
from httpx import ASGITransport, AsyncClient
from pydantic_ai.messages import ModelResponse, TextPart, ToolCallPart, ToolReturnPart
from pydantic_ai.models.function import FunctionModel

from server.agent.dispatch import dispatch
from server.agent.registry import wire_name
from server.main import create_app
from server.models import UserApp
from server.sdk import AppContext
from server.tests.conftest import FIXTURE_APPS, auth_headers, make_settings


async def test_a_plugin_route_sees_its_own_app_id(demo_client):
    await demo_client.post("/v1/store/apps/demo/install")

    response = await demo_client.get("/v1/apps/demo/whoami")

    assert response.status_code == 200
    assert response.json() == {"app_id": "demo"}


async def test_dispatch_binds_the_tools_app_and_keeps_the_timezone(clean_db):
    app = create_app(settings=make_settings(), apps_dir=FIXTURE_APPS)
    tool_def = next(t for t in app.state.registry.all_tools() if t.name == "demo.whoami")

    result = await dispatch(tool_def, AppContext(user_id="u1", timezone="Asia/Tokyo"), {})

    assert result.ok is True
    assert result.payload == {"app_id": "demo", "timezone": "Asia/Tokyo"}


async def test_a_chat_turn_hands_the_request_timezone_to_its_tools(clean_db):
    seen: dict = {}

    def respond(messages, info):
        for message in messages:
            for part in message.parts:
                if isinstance(part, ToolReturnPart):
                    seen["result"] = part.content
                    return ModelResponse(parts=[TextPart("done")])
        return ModelResponse(parts=[ToolCallPart(wire_name("demo.whoami"), {})])

    app = create_app(settings=make_settings(), apps_dir=FIXTURE_APPS)
    async with LifespanManager(app) as manager:
        app.state.model = FunctionModel(respond)
        await UserApp(user_id="tz1", app_id="demo").insert()
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test", headers=auth_headers("tz1")) as client:
            response = await client.post("/v1/chat", json={"message": "hi", "timezone": "Asia/Tokyo"})

    assert response.status_code == 200
    assert json.loads(seen["result"]) == {"app_id": "demo", "timezone": "Asia/Tokyo"}
```

If `/v1/chat` is not the chat path, find the real one with
`grep -n "@router.post" server/agent/api.py`; the router prefix is `/v1`. If the
FunctionModel assignment must happen before the lifespan starts, move it above
`async with`. `test_chat_api.py` sets `app.state.model` before the lifespan; mirror
whichever works.

- [ ] **Step 3: Run the tests to verify they fail**

Run: `uv run pytest server/tests/test_schedule_binding.py -v`
Expected: FAIL. `app_id` comes back `None` in all three tests, and `timezone` is `None`
in the chat test.

- [ ] **Step 4: Implement.**

`server/agent/dispatch.py`: add `from dataclasses import replace`, then change the call:

```python
        # The platform, not the plugin, says which app this call acts for: the tool's
        # `<app_id>.` prefix (enforced by the loader). AppContext.schedule scopes on it.
        result = await tool_def.fn(replace(ctx, app_id=_app_id(tool_def)), **validated.model_dump())
```

`server/entitlements.py`, inside `installed_context`'s `dep`, just before `return ctx`:

```python
        # Bind the plugin identity onto the per-request AppContext. FastAPI solves this
        # router-level dependency first and caches get_app_context per request, so the
        # route's own `Depends(get_app_context)` receives this same, now-bound, object.
        ctx.app_id = app_id
```

`server/agent/api.py`: add `from dataclasses import replace`. In `chat`, pass
`replace(ctx, timezone=body.timezone)` as `run_turn`'s first argument instead of `ctx`.

`server/scheduler.py`: add `from dataclasses import replace`. In `_scan_user`, change
`events = list(await trigger(ctx))` to `events = list(await trigger(replace(ctx, app_id=app_id)))`.
Keep the shared `ctx` passed to `_compose_and_send`: the composer's toolset spans apps, and
`dispatch` binds each tool's app itself.

- [ ] **Step 5: Run the tests to verify they pass**

Run: `uv run pytest server/tests/test_schedule_binding.py server/tests/test_chat_api.py server/tests/test_scheduler.py server/tests/test_agent_registry.py -v`
Expected: all PASS.

- [ ] **Step 6: Commit**

```bash
git add server/agent/dispatch.py server/entitlements.py server/agent/api.py server/scheduler.py server/tests/fixtures/apps/demo server/tests/test_schedule_binding.py
git commit -m "feat(platform): bind app_id and the chat timezone into every plugin ctx"
```

---

### Task 4: High-priority push and the schedule dispatcher

**Files:**
- Modify: `server/push.py` (`PushSender`, `NoopPush`, `FcmPush.send_data_to_user`)
- Modify: `server/config.py` (two settings beside `scheduler_*`)
- Modify: `server/schedules.py` (`SCHEDULE_BATCH`, `_deliverable`, `_fire`, `fire_due`, `_dispatcher_loop`, `start_schedule_dispatcher`)
- Modify: `server/db.py` (start and cancel the dispatcher)
- Test: `server/tests/test_schedule_dispatcher.py`; extend `server/tests/test_push.py`

**Interfaces:**
- Consumes: `ScheduledJob`, `next_fire`, `Repeat` (Tasks 1–2); `entitled_apps`
  (`server/entitlements.py`); `proactive_enabled` (`server/notifications.py`).
- Produces:
  - `send_data_to_user(user_id, data, *, high_priority: bool = False)` on every
    push sender;
  - `server.schedules.fire_due(app, now: datetime | None = None) -> None`;
  - `server.schedules.start_schedule_dispatcher(app) -> asyncio.Task | None`, which sets
    `app.state.schedule_task`;
  - the settings `schedule_tick_seconds = 60` and `schedule_grace_seconds = 1800`.

- [ ] **Step 1: Write the failing push test.** Append to `server/tests/test_push.py`,
  reusing its `FakeSession`, `FakeResponse`, `_URL` and `core_db`:

```python
async def test_high_priority_data_push_asks_android_for_high_priority(core_db):
    await Device(user_id="user-a", fcm_token="tok").insert()
    session = FakeSession({})

    await FcmPush("test-project", session).send_data_to_user("user-a", {"type": "reminder"}, high_priority=True)
    await FcmPush("test-project", session).send_data_to_user("user-a", {"type": "todo_due"})

    first, second = (payload["message"] for _url, payload in session.calls)
    assert first["android"] == {"priority": "high"}
    assert "android" not in second
```

Check `FakeSession({})`'s constructor in `test_push.py` and use its real shape: a dict of
token → response, where a missing token means a 200.

- [ ] **Step 2: Write the failing dispatcher tests** — `server/tests/test_schedule_dispatcher.py`

```python
import asyncio
from datetime import date, timedelta

import pytest
from asgi_lifespan import LifespanManager

from server import schedules
from server.main import create_app
from server.models import NotificationPref, ScheduledJob, UserApp
from server.schedules import _fire, fire_due, start_schedule_dispatcher
from server.sdk import Repeat, utc_now
from server.tests.conftest import FIXTURE_APPS, make_settings


class FakePush:
    def __init__(self) -> None:
        self.calls: list[tuple[str, dict, bool]] = []

    async def send_data_to_user(self, user_id, data, *, high_priority=False):
        self.calls.append((user_id, data, high_priority))


@pytest.fixture
async def demo_app(clean_db):
    app = create_app(settings=make_settings(), apps_dir=FIXTURE_APPS)
    async with LifespanManager(app):
        app.state.push = FakePush()
        yield app


async def _due(user="u1", app_id="demo", key="k", minutes_late=1, repeat=None, deliver_late=False, params=None):
    when = utc_now() - timedelta(minutes=minutes_late)
    return await ScheduledJob(
        user_id=user,
        app_id=app_id,
        key=key,
        type="demo_ping",
        params=params or {"label": "x"},
        at=None if repeat else when,
        repeat=repeat.model_dump(mode="json") if repeat else None,
        deliver_late=deliver_late,
        next_fire_at=when,
    ).insert()


def _daily() -> Repeat:
    return Repeat(every="day", time="07:00", start=date(2026, 1, 1), tz="UTC")


async def _install(user="u1", app_id="demo"):
    await UserApp(user_id=user, app_id=app_id).insert()


async def test_a_due_one_shot_fires_once_as_a_high_priority_templated_push_and_is_deleted(demo_app):
    await _install()
    await _due()

    await fire_due(demo_app)
    await fire_due(demo_app)

    assert demo_app.state.push.calls == [("u1", {"label": "x", "type": "demo_ping", "app_id": "demo"}, True)]
    assert await ScheduledJob.find_all().count() == 0


async def test_type_and_app_id_win_over_same_named_params(demo_app):
    await _install()
    await _due(params={"type": "spoof", "app_id": "other", "label": "x"})

    await fire_due(demo_app)

    assert demo_app.state.push.calls[0][1] == {"label": "x", "type": "demo_ping", "app_id": "demo"}


async def test_a_due_repeat_fires_and_advances(demo_app):
    await _install()
    job = await _due(repeat=_daily())

    await fire_due(demo_app)

    assert len(demo_app.state.push.calls) == 1
    advanced = await ScheduledJob.get(job.id)
    assert advanced is not None and advanced.next_fire_at > utc_now()


async def test_missed_occurrences_coalesce_into_one_late_delivery(demo_app):
    await _install()
    job = await _due(repeat=_daily(), minutes_late=3 * 24 * 60, deliver_late=True)

    await fire_due(demo_app)

    assert len(demo_app.state.push.calls) == 1
    assert (await ScheduledJob.get(job.id)).next_fire_at > utc_now()


async def test_a_fire_beyond_the_grace_window_is_skipped_but_consumed(demo_app):
    await _install()
    await _due(minutes_late=31)  # grace is 1800s

    await fire_due(demo_app)

    assert demo_app.state.push.calls == []
    assert await ScheduledJob.find_all().count() == 0


async def test_deliver_late_delivers_hours_late(demo_app):
    await _install()
    await _due(minutes_late=5 * 60, deliver_late=True)

    await fire_due(demo_app)

    assert len(demo_app.state.push.calls) == 1


@pytest.mark.parametrize("case", ["not_installed", "disabled", "unknown_app"])
async def test_undeliverable_fires_are_skipped_but_consumed(demo_app, case):
    if case != "not_installed":
        await _install()
    if case == "disabled":
        await NotificationPref(user_id="u1", app_id="demo", enabled=False).insert()
    await _due(app_id="ghost" if case == "unknown_app" else "demo")

    await fire_due(demo_app)

    assert demo_app.state.push.calls == []
    assert await ScheduledJob.find_all().count() == 0


async def test_overlapping_dispatchers_deliver_at_most_once(demo_app):
    await _install()
    await _due()

    await asyncio.gather(fire_due(demo_app), fire_due(demo_app))

    assert len(demo_app.state.push.calls) == 1


async def test_an_edit_between_find_and_claim_makes_the_stale_claim_miss(demo_app):
    await _install()
    stale = await _due(params={"label": "old"})
    await ScheduledJob.get_motor_collection().update_one(
        {"_id": stale.id},
        {"$set": {"params": {"label": "new"}, "updated_at": utc_now() + timedelta(milliseconds=5)}},
    )

    assert await _fire(demo_app, stale, utc_now()) is False
    assert demo_app.state.push.calls == []

    await fire_due(demo_app)
    assert [data["label"] for _user, data, _prio in demo_app.state.push.calls] == ["new"]


async def test_a_batch_that_fails_entirely_does_not_spin(demo_app, monkeypatch):
    monkeypatch.setattr(schedules, "SCHEDULE_BATCH", 2)
    await _install()
    broken = {"every": "day", "interval": 1, "time": "07:00", "start": "2026-01-01", "tz": "Mars/Olympus"}
    for key in ("a", "b", "c"):
        job = await _due(key=key, repeat=_daily())
        await ScheduledJob.get_motor_collection().update_one({"_id": job.id}, {"$set": {"repeat": broken}})

    async with asyncio.timeout(5):
        await fire_due(demo_app)

    assert demo_app.state.push.calls == []
    assert await ScheduledJob.find_all().count() == 3


def test_the_dispatcher_is_off_when_fcm_is_off():
    app = create_app(settings=make_settings(fcm_enabled=False), apps_dir=FIXTURE_APPS)

    assert start_schedule_dispatcher(app) is None
    assert app.state.schedule_task is None


async def test_lifespan_starts_and_stops_the_dispatcher(clean_db):
    app = create_app(settings=make_settings(fcm_enabled=True), apps_dir=FIXTURE_APPS)

    async with LifespanManager(app):
        task = app.state.schedule_task
        assert task is not None and task.done() is False

    assert task.done() is True
```

- [ ] **Step 3: Run the tests to verify they fail**

Run: `uv run pytest server/tests/test_schedule_dispatcher.py server/tests/test_push.py -v`
Expected: ImportError on `fire_due`, and `TypeError: unexpected keyword 'high_priority'`.

- [ ] **Step 4: Implement.**

`server/push.py`: give all three signatures (the `PushSender` Protocol, `NoopPush` and
`FcmPush`) the keyword-only parameter `high_priority: bool = False`. In `FcmPush`:

```python
    async def send_data_to_user(self, user_id: str, data: dict[str, str], *, high_priority: bool = False) -> None:
        payload: dict[str, Any] = {"data": {str(key): str(value) for key, value in data.items()}}
        if high_priority:
            # Time-based pushes (server/schedules.py): Doze batches normal-priority data
            # messages, and a reminder that lands late has failed.
            payload["android"] = {"priority": "high"}
        await self._send_payload(user_id, payload)
```

`server/config.py`, after `scheduler_user_timeout_seconds`:

```python
    # Platform schedules (server/schedules.py): how often due rows are claimed, and how
    # late a fire may be before it is skipped rather than delivered (unless the schedule
    # asked for deliver_late).
    schedule_tick_seconds: int = Field(default=60, ge=1)
    schedule_grace_seconds: int = Field(default=1800, ge=0)
```

`server/schedules.py`, dispatcher (merge the imports into the top block):

```python
import asyncio
from datetime import timedelta

from server.entitlements import entitled_apps
from server.logging_config import get_logger
from server.notifications import proactive_enabled

logger = get_logger(__name__)

SCHEDULE_BATCH = 100


async def _undeliverable(app, user_id: str, app_id: str) -> str | None:
    """Why this push may not go out now, or None when it may."""
    if app_id not in app.state.registry.apps:
        return "app_unavailable"
    if app_id not in {loaded.manifest.id for loaded in await entitled_apps(app.state.registry, user_id)}:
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
    if job.repeat is None:
        claimed = await collection.find_one_and_delete(guard)
    else:
        # max(): every occurrence missed while the server was down collapses into this one.
        upcoming = next_fire(Repeat.model_validate(job.repeat), max(now, seen))
        claimed = await collection.find_one_and_update(guard, {"$set": {"next_fire_at": upcoming}})
    if claimed is None:
        return False
    log = {"user_id": job.user_id, "app_id": job.app_id, "key": job.key}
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
        due = (
            await ScheduledJob.find(ScheduledJob.next_fire_at <= now)
            .sort("+next_fire_at", "+_id")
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
```

Check the import cycle: `server/schedules.py` → `server.entitlements` → `server.loader`
and `server.models`, and none of those import `server.schedules`. Run
`uv run python -c "import server.main"` to confirm.

`server/db.py`: import `start_schedule_dispatcher`, then start both tasks and cancel both:

```python
    app.state.mongo_client = client
    tasks = [task for task in (start_scheduler(app), start_schedule_dispatcher(app)) if task is not None]
    try:
        yield
    finally:
        for task in tasks:
            task.cancel()
            with suppress(asyncio.CancelledError):
                await task
        await drain_memory_tasks()
        client.close()
```

Grep for any other `send_data_to_user` fakes in tests
(`grep -rn "def send_data_to_user" server apps`). The scheduler's fakes are called without
the keyword, so they stay valid. Nothing else needs changing unless a Protocol-conformance
test exists.

- [ ] **Step 5: Run the tests to verify they pass**

Run: `uv run pytest server/tests/test_schedule_dispatcher.py server/tests/test_push.py server/tests/test_scheduler.py -v`
Expected: all PASS.

- [ ] **Step 6: Commit**

```bash
git add server/push.py server/config.py server/schedules.py server/db.py server/tests/test_schedule_dispatcher.py server/tests/test_push.py
git commit -m "feat(platform): dispatch due schedules as high-priority pushes, at most once"
```

---

### Task 5: The `notifications` manifest flag, prefs, and platform-owned trigger-scan tests

**Files:**
- Modify: `server/sdk/manifest.py` (field `notifications: bool = False`)
- Modify: `server/loader.py` (reject `TRIGGERS` without the flag)
- Modify: `server/notifications_routes.py` (`_trigger_app_ids` → `_notifying_app_ids`)
- Modify: `apps/todo/app.toml` (`notifications = true`)
- Modify: `server/tests/fixtures/apps/demo/app.toml`, `service/models.py`, `service/__init__.py`; create `service/triggers.py`
- Rewrite: `server/tests/test_notifications_routes.py` (onto `FIXTURE_APPS`)
- Create: `server/tests/test_trigger_scan.py` (the scanner behaviours, ported from `apps/todo/tests/test_triggers.py`)
- Test: add a loader test to `server/tests/test_loader.py`

**Interfaces:**
- Produces:
  - `AppManifest.notifications`;
  - the prefs list and PUT accept exactly the apps whose manifest has
    `notifications = true`;
  - the demo fixture exports `TRIGGERS = [demo_flagged]` over `DemoThing.flagged`.

- [ ] **Step 1: Extend the demo fixture.**

- `app.toml`: add `notifications = true`.
- `service/models.py`: add `flagged: bool = False` to `DemoThing`.
- `service/triggers.py`:

```python
from server.sdk import AppContext, TriggerEvent

from .models import DemoThing


async def demo_flagged(ctx: AppContext) -> list[TriggerEvent]:
    """One event per flagged thing: the platform's trigger-scan tests drive this."""
    things = await ctx.repo(DemoThing).find(DemoThing.flagged == True).to_list()  # noqa: E712
    return [TriggerEvent(key=f"demo:{thing.id}", type="demo_flagged", params={"label": thing.label}) for thing in things]


TRIGGERS = [demo_flagged]
```

- `service/__init__.py`: add `from .triggers import TRIGGERS` and put `"TRIGGERS"` in
  `__all__`.

- [ ] **Step 2: Write the failing tests.**

Rewrite `server/tests/test_notifications_routes.py` over `FIXTURE_APPS`. Keep every existing
behaviour and its assertion style:
- `get_prefs` lists only apps that are **installed and have `notifications = true`**, and
  honors overrides. Install `demo` and `minimal`, set a `NotificationPref(app_id="demo",
  enabled=False)`, then assert `{"prefs": [{"app_id": "demo", "enabled": False}]}`.
- The default is enabled when no override exists.
- PUT creates, then updates.
- PUT rejects `unknown` and `minimal` (no flag) with 404 `unknown_app`.
- Auth is required.

Build each app with `create_app(settings=make_settings(), apps_dir=FIXTURE_APPS)`. Drop the
`SimpleNamespace(triggers=...)` injection entirely: the fixture apps now carry the
distinction.

Append to `server/tests/test_loader.py`, using that file's existing helper for writing a
temp plugin if one exists (read the file first, and mirror how other tests build a bad
plugin under `tmp_path`):

```python
def test_an_app_with_triggers_must_declare_notifications(tmp_path):
    app_dir = tmp_path / "noisy"
    (app_dir / "service").mkdir(parents=True)
    (app_dir / "app.toml").write_text('id = "noisy"\nname = "Noisy"\n', encoding="utf-8")
    (app_dir / "service" / "__init__.py").write_text(
        "async def trig(ctx):\n    return []\n\nTRIGGERS = [trig]\n", encoding="utf-8"
    )

    with pytest.raises(RuntimeError) as raised:
        discover_apps(tmp_path)

    assert "notifications = true" in str(raised.value.__cause__)
```

Create `server/tests/test_trigger_scan.py` by porting the five platform-behaviour tests
from `apps/todo/tests/test_triggers.py` onto `demo`:
- `test_overlapping_scans_send_data_at_most_once`;
- `test_scan_once_honors_per_app_opt_out`;
- `test_scan_once_stops_user_at_daily_quota_without_marking_deferred_event`;
- `test_raising_trigger_does_not_stop_later_triggers_or_users`;
- `test_event_is_claimed_before_best_effort_send`.

Read the whole todo file first and keep each test's assertions, substituting:
- the fixture `demo_app` below;
- `DemoThing(flagged=True, label=...)` for due tasks;
- `app_id="demo"` for `"todo"`;
- the payload `{"type": "demo_flagged", "app_id": "demo", "label": <label>}`;
- `registry.apps["demo"].triggers` for the todo registry entry.

```python
import sys

import pytest
from asgi_lifespan import LifespanManager

from server.main import create_app
from server.models import UserApp
from server.tests.conftest import FIXTURE_APPS, make_settings


@pytest.fixture
async def demo_app(clean_db):
    app = create_app(settings=make_settings(), apps_dir=FIXTURE_APPS)
    async with LifespanManager(app):
        yield app


def _thing_model():
    return sys.modules["superin_apps.demo.service.models"].DemoThing


async def _install_with_flagged(user_id: str, *labels: str):
    DemoThing = _thing_model()
    await UserApp(user_id=user_id, app_id="demo").insert()
    return [await DemoThing(user_id=user_id, label=label, flagged=True).insert() for label in labels]
```

Also port `apps/todo/tests/test_triggers.py`'s `FakePush` into this file. Its
`send_data_to_user` must accept `*, high_priority=False`. **Do not delete** the todo file
here; Task 9 deletes it together with the todo trigger.

- [ ] **Step 3: Run the tests to verify they fail**

Run: `uv run pytest server/tests/test_notifications_routes.py server/tests/test_loader.py server/tests/test_trigger_scan.py -v`
Expected:
- the prefs test FAILS, because `demo` is not listed while prefs still key on `triggers`,
  or it passes by accident: check the `minimal` rejection;
- the loader test FAILS, because nothing raises;
- the trigger-scan tests should already PASS. They pin existing behaviour on a new
  fixture, so they are a port rather than TDD.

- [ ] **Step 4: Implement.**

`server/sdk/manifest.py`, after `premium`:

```python
    # This app may send proactive pushes -- through TRIGGERS or AppContext.schedule --
    # so it gets a per-app toggle in /v1/notifications/prefs. The loader refuses an app
    # that exports TRIGGERS without it, so the prefs list cannot silently miss one.
    notifications: bool = False
```

`server/loader.py`, in `_load_app` after the `LoadedApp(...)` construction:

```python
    if loaded.triggers and not manifest.notifications:
        raise TypeError(f"{manifest.id}: exports TRIGGERS, so app.toml must set notifications = true")
```

`server/notifications_routes.py`:

```python
def _notifying_app_ids(request: Request) -> set[str]:
    # An app says in its manifest whether it can notify (by trigger or by schedule), and
    # only those get a toggle: a switch for any other app would control nothing.
    return {app_id for app_id, loaded in request.app.state.registry.apps.items() if loaded.manifest.notifications}
```

Replace both call sites of `_trigger_app_ids`.

`apps/todo/app.toml`: add `notifications = true`.

- [ ] **Step 5: Run the tests to verify they pass, plus the todo suite**

Run: `uv run pytest server/tests/test_notifications_routes.py server/tests/test_loader.py server/tests/test_trigger_scan.py apps/todo/tests -v`
Expected: all PASS. The todo suite still passes: it still has its trigger, and now its flag.

- [ ] **Step 6: Commit**

```bash
git add server/sdk/manifest.py server/loader.py server/notifications_routes.py apps/todo/app.toml server/tests/fixtures/apps/demo server/tests/test_notifications_routes.py server/tests/test_loader.py server/tests/test_trigger_scan.py
git commit -m "feat(platform): a notifications manifest flag decides the per-app push toggles"
```

---

## Part B — Reminders mini-app

### Task 6: Reminders service (REST + agent tools), stamped and reshaped

**Files:**
- Create via stamp: `apps/reminders/**` (`uv run python tools/new_app.py --app-id reminders --name Reminders --icon ⏰`)
- Rewrite: `apps/reminders/app.toml`, `service/__init__.py`, `service/models.py`, `service/api.py`, `service/tools.py`
- Delete: the stamped `apps/reminders/tests/test_reminders.py` (replaced below)
- Create: `apps/reminders/tests/conftest.py`, `apps/reminders/tests/test_reminders.py`
- Regenerate: `apps/reminders/ui/src/main/kotlin/generated/*`, `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/generated/Repeat.kt` (codegen)

**Interfaces:**
- Consumes: `ctx.schedule` / `unschedule` / `schedules`, `Repeat`, `Schedule` (Task 2);
  `fire_due` (Task 4, in the e2e test).
- Produces:
  - REST at `/v1/apps/reminders/reminders`: GET → `ReminderList`, POST → 201
    `ReminderOut`, PUT `/{id}` → `ReminderOut`, DELETE `/{id}` → 204.
  - Plugin error code `reminders_not_found`.
  - Tools `reminders.add`, `reminders.list`, `reminders.delete`.
  - The push type `"reminder"` with param `text`.
  - Generated Kotlin types `ReminderIn`, `ReminderOut`, `ReminderList` (plugin package) and
    `Repeat` (platform-sdk package).

- [ ] **Step 1: Stamp.**

Run: `uv run python tools/new_app.py --app-id reminders --name Reminders --icon ⏰`
Expected: `apps/reminders/` created. Read every stamped file once so you know what you are
replacing.

- [ ] **Step 2: Write the failing tests.**

`apps/reminders/tests/conftest.py`, mirroring `apps/todo/tests/conftest.py`:

```python
import pytest
from asgi_lifespan import LifespanManager
from httpx import ASGITransport, AsyncClient

from server.main import create_app
from server.tests.conftest import auth_headers, make_settings


@pytest.fixture
async def reminders_app(clean_db):
    app = create_app(settings=make_settings())
    async with LifespanManager(app):
        yield app


@pytest.fixture
async def reminders_client(reminders_app):
    transport = ASGITransport(app=reminders_app)
    async with AsyncClient(transport=transport, base_url="http://test", headers=auth_headers("r1")) as client:
        await client.post("/v1/store/apps/reminders/install")
        yield client
```

`apps/reminders/tests/test_reminders.py`:

```python
import sys
from datetime import date, datetime, timedelta
from zoneinfo import ZoneInfo

from server import schedules
from server.models import ScheduledJob
from server.schedules import fire_due
from server.sdk import AppContext, utc_now
from server.tests.conftest import auth_headers

BASE = "/v1/apps/reminders/reminders"
TZ = "Asia/Ho_Chi_Minh"


def _tools():
    return sys.modules["superin_apps.reminders.service.tools"]


def _ctx(timezone: str | None = TZ) -> AppContext:
    return AppContext(user_id="r1", app_id="reminders", timezone=timezone)


def _daily_body(text="Đi tắm"):
    return {"text": text, "repeat": {"every": "day", "time": "07:00", "start": "2026-01-01", "tz": TZ}}


async def test_create_list_update_delete_a_repeating_reminder(reminders_client):
    created = await reminders_client.post(BASE, json=_daily_body())
    assert created.status_code == 201
    reminder = created.json()
    assert reminder["text"] == "Đi tắm"
    assert reminder["repeat"]["every"] == "day"
    assert reminder["at"] is None

    listed = (await reminders_client.get(BASE)).json()
    assert [item["id"] for item in listed["items"]] == [reminder["id"]]

    updated = await reminders_client.put(f"{BASE}/{reminder['id']}", json=_daily_body("Tắm nước ấm"))
    assert updated.status_code == 200
    assert updated.json()["text"] == "Tắm nước ấm"
    assert await ScheduledJob.find(ScheduledJob.app_id == "reminders").count() == 1

    assert (await reminders_client.delete(f"{BASE}/{reminder['id']}")).status_code == 204
    assert (await reminders_client.get(BASE)).json() == {"items": []}


async def test_a_one_shot_fires_at_its_time(reminders_client):
    at = (utc_now() + timedelta(hours=2)).isoformat()
    created = await reminders_client.post(BASE, json={"text": "Gọi mẹ", "at": at})
    assert created.status_code == 201
    assert created.json()["next_fire_at"] == created.json()["at"]


async def test_bad_bodies_are_validation_errors(reminders_client):
    past = (utc_now() - timedelta(minutes=1)).isoformat()
    for body in (
        {"text": "x", "at": past},
        {"text": "x"},
        {**_daily_body(), "at": (utc_now() + timedelta(hours=1)).isoformat()},
        {"text": "", "at": (utc_now() + timedelta(hours=1)).isoformat()},
    ):
        response = await reminders_client.post(BASE, json=body)
        assert response.status_code == 422, body
        assert response.json()["error"]["code"] == "validation_error"


async def test_unknown_or_foreign_reminders_are_not_found(reminders_client, reminders_app):
    mine = (await reminders_client.post(BASE, json=_daily_body())).json()
    for method, path in (("put", f"{BASE}/nope"), ("delete", f"{BASE}/nope")):
        kwargs = {"json": _daily_body()} if method == "put" else {}
        response = await getattr(reminders_client, method)(path, **kwargs)
        assert response.status_code == 404
        assert response.json()["error"]["code"] == "reminders_not_found"

    other = {"Authorization": auth_headers("r2")["Authorization"]}
    await reminders_client.post("/v1/store/apps/reminders/install", headers=other)
    assert (await reminders_client.get(BASE, headers=other)).json() == {"items": []}
    assert (await reminders_client.delete(f"{BASE}/{mine['id']}", headers=other)).status_code == 404


async def test_the_tool_adds_a_daily_reminder_in_the_users_timezone(reminders_app):
    result = await _tools().reminders_add(_ctx(), text="Đi tắm", time="07:00", every="day")

    assert result["text"] == "Đi tắm"
    assert result["timezone"] == TZ
    assert result["next_fire_local"].endswith("07:00+07:00")
    assert result["display"] == {"app_id": "reminders", "title": "Đi tắm", "params": {}}
    row = await ScheduledJob.find_one(ScheduledJob.key == result["id"])
    assert (row.type, row.params, row.deliver_late) == ("reminder", {"text": "Đi tắm"}, False)


async def test_the_tool_adds_a_one_shot(reminders_app):
    tomorrow = (datetime.now(ZoneInfo(TZ)) + timedelta(days=1)).date()

    result = await _tools().reminders_add(_ctx(), text="Nộp báo cáo", time="09:00", date=tomorrow)

    assert result["repeat"] is None
    assert result["next_fire_local"] == f"{tomorrow.isoformat()}T09:00+07:00"


async def test_the_tool_returns_errors_as_data(reminders_app, monkeypatch):
    tools = _tools()
    yesterday = date.today() - timedelta(days=1)
    assert await tools.reminders_add(_ctx(), text="x", time="09:00", date=yesterday) == {"error": "time_in_past"}
    assert (await tools.reminders_add(_ctx(), text="x", time="09:00"))["error"] == "invalid_schedule"
    bad_mix = await tools.reminders_add(_ctx(), text="x", time="09:00", every="day", weekdays=[1])
    assert bad_mix["error"] == "invalid_schedule"
    assert (await tools.reminders_add(_ctx(), text="x", time="9h", every="day"))["error"] == "invalid_schedule"
    assert await tools.reminders_add(_ctx(None), text="x", time="09:00", every="day") == {"error": "timezone_unknown"}
    monkeypatch.setattr(schedules, "SCHEDULE_MAX_PER_APP", 0)
    capped = await tools.reminders_add(_ctx(), text="x", time="09:00", every="day")
    assert capped == {"error": "schedule_limit_reached"}
    assert await ScheduledJob.find_all().count() == 0


async def test_the_tool_lists_and_deletes(reminders_app):
    tools = _tools()
    added = await tools.reminders_add(_ctx(), text="Đi tắm", time="07:00", every="day")

    listed = await tools.reminders_list(_ctx())
    assert [item["id"] for item in listed] == [added["id"]]
    assert await tools.reminders_delete(_ctx(), reminder_id=added["id"]) == {"deleted": added["id"]}
    assert await tools.reminders_delete(_ctx(), reminder_id=added["id"]) == {"error": "not_found"}


async def test_a_due_reminder_is_pushed_with_its_text(reminders_client, reminders_app):
    class FakePush:
        def __init__(self) -> None:
            self.calls: list = []

        async def send_data_to_user(self, user_id, data, *, high_priority=False):
            self.calls.append((user_id, data, high_priority))

    reminders_app.state.push = FakePush()
    at = (utc_now() + timedelta(minutes=1)).isoformat()
    await reminders_client.post(BASE, json={"text": "Uống thuốc", "at": at})

    await fire_due(reminders_app, now=utc_now() + timedelta(minutes=2))

    assert reminders_app.state.push.calls == [
        ("r1", {"text": "Uống thuốc", "type": "reminder", "app_id": "reminders"}, True)
    ]
```

The `reminders_client` fixture depends on `reminders_app`, so a test using both shares
one app. Also check `apps/todo/tests/test_todo.py` for whether a same-app second user
needs its own install call; the test above installs for `r2`.

- [ ] **Step 3: Run the tests to verify they fail**

Run: `uv run pytest apps/reminders/tests -v`
Expected: FAIL. The stamped service has `/items`, not `/reminders`, and there is no
`reminders_add`.

- [ ] **Step 4: Implement the service.**

`apps/reminders/app.toml`:

```toml
id = "reminders"
name = "Reminders"
icon = "⏰"
premium = false
notifications = true
collections = []
```

`apps/reminders/service/models.py`:

```python
from typing import Annotated

from pydantic import BaseModel, Field, model_validator

from server.sdk import Repeat, Schedule, UtcMillis, utc_now

# The push `type` this plugin's AppEntry.notification() renders.
REMINDER_TYPE = "reminder"

ReminderText = Annotated[str, Field(min_length=1, max_length=200)]


class ReminderIn(BaseModel):
    text: ReminderText
    # Exactly one: `at` for a one-time reminder, `repeat` for a recurring one.
    at: UtcMillis | None = None
    repeat: Repeat | None = None

    @model_validator(mode="after")
    def _one_schedule(self) -> "ReminderIn":
        if (self.at is None) == (self.repeat is None):
            raise ValueError("give exactly one of at / repeat")
        if self.at is not None and self.at <= utc_now():
            raise ValueError("at must be in the future")
        return self


class ReminderOut(BaseModel):
    id: str
    text: str
    at: UtcMillis | None
    repeat: Repeat | None
    next_fire_at: UtcMillis


class ReminderList(BaseModel):
    items: list[ReminderOut]


def to_out(schedule: Schedule) -> ReminderOut:
    # A reminder IS its platform schedule (spec decision 2): the id is the schedule key.
    return ReminderOut(
        id=schedule.key,
        text=schedule.params.get("text", ""),
        at=schedule.at,
        repeat=schedule.repeat,
        next_fire_at=schedule.next_fire_at,
    )
```

`apps/reminders/service/api.py`:

```python
from uuid import uuid4

from fastapi import APIRouter, Depends, Response

from server.sdk import AppContext, AppError, get_app_context

from .models import REMINDER_TYPE, ReminderIn, ReminderList, ReminderOut, to_out

router = APIRouter()
# Identity only: the platform gates every route here on install at the mount, and
# binds ctx.app_id there too (server/entitlements.installed_context).
Ctx = Depends(get_app_context)


async def _save(ctx: AppContext, reminder_id: str, body: ReminderIn) -> ReminderOut:
    schedule = await ctx.schedule(
        reminder_id, type=REMINDER_TYPE, params={"text": body.text}, at=body.at, repeat=body.repeat
    )
    return to_out(schedule)


@router.get("/reminders", response_model=ReminderList)
async def list_reminders(ctx: AppContext = Ctx) -> ReminderList:
    # At most SCHEDULE_MAX_PER_APP rows, so one unpaginated page.
    return ReminderList(items=[to_out(s) for s in await ctx.schedules()])


@router.post("/reminders", response_model=ReminderOut, status_code=201)
async def create_reminder(body: ReminderIn, ctx: AppContext = Ctx) -> ReminderOut:
    return await _save(ctx, uuid4().hex, body)


@router.put("/reminders/{reminder_id}", response_model=ReminderOut)
async def update_reminder(reminder_id: str, body: ReminderIn, ctx: AppContext = Ctx) -> ReminderOut:
    # schedule() upserts, so without this check a PUT to a stale id would re-create it.
    if not any(s.key == reminder_id for s in await ctx.schedules()):
        raise AppError("reminders_not_found", status_code=404)
    return await _save(ctx, reminder_id, body)


@router.delete("/reminders/{reminder_id}", status_code=204)
async def delete_reminder(reminder_id: str, ctx: AppContext = Ctx) -> Response:
    if not await ctx.unschedule(reminder_id):
        raise AppError("reminders_not_found", status_code=404)
    return Response(status_code=204)
```

`apps/reminders/service/tools.py`:

```python
from datetime import date as Date
from datetime import datetime
from datetime import time as Time
from typing import Literal
from uuid import uuid4
from zoneinfo import ZoneInfo

from pydantic import ValidationError

from server.sdk import AppContext, AppError, Repeat, Schedule, tool, utc_now

from .models import REMINDER_TYPE, ReminderText, to_out

_ADD = (
    "Create a reminder that notifies the user at a local time, once or on a repeat. "
    "time is HH:MM (24h) in the user's timezone. For a one-time reminder give date "
    "(YYYY-MM-DD) and leave every unset. For a repeat set every to day, week or month; "
    "interval means every N of those; weekdays (0=Mon..6=Sun) only with week; month_day "
    "(1-31, a shorter month uses its last day) only with month; date is then the first "
    "day it may fire (default today). Returns next_fire_local so you can confirm it."
)


def _result(ctx: AppContext, schedule: Schedule) -> dict:
    out = to_out(schedule).model_dump(mode="json")
    if ctx.timezone:
        out["timezone"] = ctx.timezone
        local = schedule.next_fire_at.astimezone(ZoneInfo(ctx.timezone))
        out["next_fire_local"] = local.isoformat(timespec="minutes")
    return out


@tool("reminders.add", _ADD)
async def reminders_add(
    ctx: AppContext,
    text: ReminderText,
    time: str,
    date: Date | None = None,
    every: Literal["day", "week", "month"] | None = None,
    interval: int = 1,
    weekdays: list[int] | None = None,
    month_day: int | None = None,
) -> dict:
    if ctx.timezone is None:
        # Only when the server's tzdata lacks the zone the phone reported. Guessing UTC
        # would silently move "remind me at 7" by the user's whole offset.
        return {"error": "timezone_unknown"}
    zone = ZoneInfo(ctx.timezone)
    try:
        if every is None:
            if date is None:
                return {"error": "invalid_schedule", "fields": ["date"]}
            at = datetime.combine(date, Time.fromisoformat(time), tzinfo=zone)
            if at <= utc_now():
                return {"error": "time_in_past"}
            schedule = await ctx.schedule(uuid4().hex, type=REMINDER_TYPE, params={"text": text}, at=at)
        else:
            repeat = Repeat(
                every=every,
                interval=interval,
                weekdays=weekdays,
                month_day=month_day,
                time=time,
                start=date or datetime.now(zone).date(),
                tz=ctx.timezone,
            )
            schedule = await ctx.schedule(uuid4().hex, type=REMINDER_TYPE, params={"text": text}, repeat=repeat)
    except ValidationError as exc:  # before ValueError: pydantic's ValidationError subclasses it
        return {"error": "invalid_schedule", "fields": [".".join(map(str, e["loc"])) or "repeat" for e in exc.errors()]}
    except ValueError:
        return {"error": "invalid_schedule", "fields": ["time"]}
    except AppError as exc:
        if exc.code == "schedule_limit_reached":
            return {"error": "schedule_limit_reached"}
        raise
    out = _result(ctx, schedule)
    # A card, not a sentence: the backend emits no prose (AGENTS.md).
    out["display"] = {"app_id": "reminders", "title": text, "params": {}}
    return out


@tool("reminders.list", "List the user's reminders with their next fire time.", read_only=True)
async def reminders_list(ctx: AppContext) -> list[dict]:
    return [_result(ctx, schedule) for schedule in await ctx.schedules()]


@tool("reminders.delete", "Delete one reminder by its id (from reminders.list).")
async def reminders_delete(ctx: AppContext, reminder_id: str) -> dict:
    if not await ctx.unschedule(reminder_id):
        return {"error": "not_found"}
    return {"deleted": reminder_id}


TOOLS = [reminders_add, reminders_list, reminders_delete]
```

`apps/reminders/service/__init__.py`:

```python
from .api import router
from .tools import TOOLS

__all__ = ["TOOLS", "router"]
```

Delete the stamped `DOCUMENTS` and the Item model; `collections = []` matches no documents.

- [ ] **Step 5: Run the service tests**

Run: `uv run pytest apps/reminders/tests -v`
Expected: all PASS.

Then run `uv run python tools/lint/check_isolation.py && uv run ruff check apps/reminders && uv run ruff format --check apps/reminders`.
Expected: clean.

- [ ] **Step 6: Codegen**

Run:

```bash
export JAVA_HOME="/c/Program Files/Amazon Corretto/jdk21.0.2_13"
uv run python tools/codegen/generate.py
git status --short
```

Expected: new `apps/reminders/ui/src/main/kotlin/generated/{ReminderIn,ReminderOut,ReminderList}.kt`
and `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/generated/Repeat.kt`.
Nothing else under any `generated/` may change; if something else does, stop and report.

The stamped Kotlin still references its hand-written `RemindersItemOut` / `RemindersItemPage`
in `RemindersApi.kt`. Leave the Kotlin compiling as stamped (Task 7 replaces it), and prove
it compiles:
`./gradlew :apps-reminders-ui:testDebugUnitTest ktlintCheck`.

- [ ] **Step 7: Commit**

```bash
git add apps/reminders platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/generated
git commit -m "feat(reminders): Reminders mini-app service over ctx.schedule, with agent tools"
```

---

### Task 7: Reminders Android — API, ViewModel, draft model, summary text, push entry

**Implementer:** a general implementer; this task has **no `@Composable`**. Tests go
through the `kta-unit-test` skill, and the diff gets a `kta-code-review` pass before
reporting.

**Files (all under `apps/reminders/ui/src/`):**
- Rewrite: `main/kotlin/RemindersApi.kt` (generated types only; delete the hand-written DTOs)
- Rewrite: `main/kotlin/RemindersViewModel.kt`
- Create: `main/kotlin/ReminderDraft.kt` (the form's pure model: validation, conversion)
- Create: `main/kotlin/ReminderSummary.kt` (localized one-line description)
- Modify: `main/kotlin/RemindersAppEntry.kt` (`notification()`; keep `Content` wiring)
- Modify: `main/res/values/strings.xml` and `values-vi/strings.xml`
- Modify: `main/kotlin/RemindersScreen.kt` **only as far as it takes to compile** against the
  new ViewModel state (Task 8 builds the real UI)
- Tests: `test/kotlin/RemindersViewModelTest.kt`, `ReminderDraftTest.kt`,
  `ReminderSummaryTest.kt`, `RemindersAppEntryTest.kt`. Keep `TestPlatformHttp.kt`, and
  update the stamped `RemindersScreenTest.kt` just enough to compile and pass.

**Interfaces:**
- Consumes: the generated `com.superin.apps.reminders.generated.{ReminderIn, ReminderOut, ReminderList}`
  and `com.superin.platform.sdk.generated.Repeat`. Read the generated files for the exact
  property names and the `every` enum's Kotlin shape (e.g. `Repeat.Every.day`), and use
  those.
- Produces (Task 8 relies on these):
  - `class RemindersApi(http: PlatformHttp)` with `list(): ReminderList`,
    `create(input: ReminderIn): ReminderOut`, `update(id: String, input: ReminderIn): ReminderOut`
    and `delete(id: String)`.
  - `data class RemindersContent(val items: List<ReminderOut>)`.
  - `class RemindersViewModel(api)`, with `state: StateFlow<ScreenState<RemindersContent>>`,
    `refresh()`, `refreshIfUnloaded()`, `create(input, onSuccess)`,
    `update(id, input, onSuccess)` and `delete(id)`.
  - `enum class RepeatKind { ONCE, DAY, WEEK, MONTH }` and
    `enum class DraftProblem { EMPTY_TEXT, TEXT_TOO_LONG, IN_PAST, NO_WEEKDAYS }`.
  - `data class ReminderDraft(text, kind, interval, weekdays: Set<Int>, monthDay, date: LocalDate, time: LocalTime)`,
    with `problem(now: ZonedDateTime): DraftProblem?` and `toInput(zone: ZoneId): ReminderIn`.
    Its companions are `ReminderDraft.new(now: ZonedDateTime)` and
    `ReminderDraft.from(r: ReminderOut, zone: ZoneId)`.
  - `fun ReminderOut.summary(resources: Resources, zone: ZoneId, locale: Locale): String` and
    `fun ReminderOut.nextFireText(zone: ZoneId, locale: Locale): String`.

- [ ] **Step 1: Strings.**

Add to `values/strings.xml`, and keep the stamped `reminders_title` /
`reminders_store_description`:

```xml
    <string name="reminders_store_description">Get reminded at the right time, once or on a repeat.</string>
    <string name="reminders_push_title">Reminder</string>
    <string name="reminders_push_body">%1$s</string>
    <string name="reminders_not_found">This reminder no longer exists.</string>
    <string name="reminders_once">Once · %1$s</string>
    <string name="reminders_every_day">Every day at %1$s</string>
    <string name="reminders_every_n_days">Every %1$d days at %2$s</string>
    <string name="reminders_every_week">Every week on %1$s at %2$s</string>
    <string name="reminders_every_n_weeks">Every %1$d weeks on %2$s at %3$s</string>
    <string name="reminders_every_month">Monthly on day %1$d at %2$s</string>
    <string name="reminders_every_n_months">Every %1$d months on day %2$d at %3$s</string>
    <string name="reminders_next">Next: %1$s</string>
```

Vietnamese, in `values-vi/strings.xml`:

```xml
    <string name="reminders_store_description">Nhắc bạn đúng giờ, một lần hoặc lặp lại.</string>
    <string name="reminders_push_title">Nhắc nhở</string>
    <string name="reminders_push_body">%1$s</string>
    <string name="reminders_not_found">Lời nhắc này không còn nữa.</string>
    <string name="reminders_once">Một lần · %1$s</string>
    <string name="reminders_every_day">Hàng ngày lúc %1$s</string>
    <string name="reminders_every_n_days">Mỗi %1$d ngày lúc %2$s</string>
    <string name="reminders_every_week">Hàng tuần vào %1$s lúc %2$s</string>
    <string name="reminders_every_n_weeks">Mỗi %1$d tuần vào %2$s lúc %3$s</string>
    <string name="reminders_every_month">Ngày %1$d hàng tháng lúc %2$s</string>
    <string name="reminders_every_n_months">Ngày %2$d, mỗi %1$d tháng lúc %3$s</string>
    <string name="reminders_next">Tiếp theo: %1$s</string>
```

These are plain strings, not `<plurals>`: Vietnamese has only the `other` plural
category, so interval 1 versus N is a code branch.

- [ ] **Step 2: Write the failing tests.** Through `kta-unit-test`, create:

`ReminderDraftTest.kt` (plain JUnit):
- `new(now)` defaults to `DAY`, interval 1, `weekdays = {now's weekday}`,
  `monthDay = now's day`, `date = now's date`, and time rounded up to the next hour.
- `problem()`: blank text → `EMPTY_TEXT`; 201 chars → `TEXT_TOO_LONG`; `ONCE` at or before
  `now` → `IN_PAST`; `WEEK` with no weekdays → `NO_WEEKDAYS`; a valid draft → `null`.
- `toInput(zone)`:
  - `ONCE` → `ReminderIn(text, at = Instant ISO "…Z", repeat = null)`;
  - `DAY` / `WEEK` / `MONTH` → `repeat.every` matches, `time = "HH:MM"`,
    `start = date.toString()`, `tz = zone.id`;
  - weekdays are sent only for `WEEK` (sorted), and `monthDay` only for `MONTH`;
  - the text is trimmed.
- `from(reminderOut, zone)` round-trips every kind: `from(x).toInput(zone)` is
  equivalent to x's schedule.

`ReminderSummaryTest.kt` (Robolectric, `@Config(qualifiers = "en")`, plus one test with
`qualifiers = "vi"`), for one fixed `ZoneId.of("Asia/Ho_Chi_Minh")` and
`Locale.US` / `Locale("vi")`:
- a daily reminder at interval 1 → "Every day at 7:00 AM" (this exact text comes from
  `DateTimeFormatter.ofLocalizedTime(SHORT)`, so assert on what java.time produces for
  `Locale.US`);
- `DAY` at interval 3 → "Every 3 days at …";
- `WEEK` with `[0, 2]` → contains the short names for Mon and Wed;
- `MONTH` 15 → "Monthly on day 15 at …";
- a one-shot → starts with "Once · ";
- `vi`, daily → starts with "Hàng ngày lúc".

`RemindersAppEntryTest.kt`:
- `notification(mapOf("type" to "reminder", "text" to "Đi tắm"))` → `titleRes ==
  R.string.reminders_push_title`, `bodyArgs == listOf("Đi tắm")`, and empty params;
- a wrong type, or a missing text → `null`.

`RemindersViewModelTest.kt`, over the stamped `TestPlatformHttp` / Ktor `MockEngine` and
mirroring `apps/todo/ui/src/test/kotlin/TodoViewModelTest.kt`:
- `refresh()` → `Data(items)`;
- `create` → appended and sorted by `nextFireAt`, and `onSuccess` is invoked;
- `update` → replaced in place and re-sorted;
- `delete` → removed;
- a 404 `{"error":{"code":"reminders_not_found",...}}` on delete → state stays `Data`, with
  an error message whose resource is `R.string.reminders_not_found`. Assert through
  whatever `failing()` exposes; read `platform-sdk`'s `ScreenState` to see the shape.

- [ ] **Step 3: Run the tests to verify they fail**

```bash
export JAVA_HOME="/c/Program Files/Amazon Corretto/jdk21.0.2_13"
./gradlew :apps-reminders-ui:testDebugUnitTest
```

Expected: compilation failure (unresolved `ReminderDraft`, `summary`, …).

- [ ] **Step 4: Implement.**

`RemindersApi.kt`:

```kotlin
package com.superin.apps.reminders

import com.superin.apps.reminders.generated.ReminderIn
import com.superin.apps.reminders.generated.ReminderList
import com.superin.apps.reminders.generated.ReminderOut
import com.superin.platform.sdk.PlatformHttp
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody

private const val REMINDERS_PATH = "/v1/apps/reminders/reminders"

// Always built from the PlatformHttp that AppEntry.Content() hands down. No status
// handling: PlatformHttp turns a non-2xx into an ApiException carrying the backend code.
class RemindersApi(http: PlatformHttp) {
    private val client: HttpClient = http.client

    suspend fun list(): ReminderList = client.get(REMINDERS_PATH).body()

    suspend fun create(input: ReminderIn): ReminderOut = client.post(REMINDERS_PATH) { setBody(input) }.body()

    suspend fun update(id: String, input: ReminderIn): ReminderOut =
        client.put("$REMINDERS_PATH/$id") { setBody(input) }.body()

    suspend fun delete(id: String) {
        client.delete("$REMINDERS_PATH/$id")
    }
}
```

`ReminderDraft.kt` (the form state lives in the Screen, so this pure model is what makes it
testable without Compose):

```kotlin
package com.superin.apps.reminders

import com.superin.apps.reminders.generated.ReminderIn
import com.superin.apps.reminders.generated.ReminderOut
import com.superin.platform.sdk.generated.Repeat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

enum class RepeatKind { ONCE, DAY, WEEK, MONTH }

enum class DraftProblem { EMPTY_TEXT, TEXT_TOO_LONG, IN_PAST, NO_WEEKDAYS }

private const val MAX_TEXT = 200

/**
 * What the reminder form edits, independent of Compose. [weekdays] uses the server's
 * numbering, 0 = Monday .. 6 = Sunday; [date] is the day of a one-time reminder and the
 * start of a repeating one.
 */
data class ReminderDraft(
    val text: String = "",
    val kind: RepeatKind = RepeatKind.DAY,
    val interval: Int = 1,
    val weekdays: Set<Int> = emptySet(),
    val monthDay: Int = 1,
    val date: LocalDate,
    val time: LocalTime,
) {
    fun problem(now: ZonedDateTime): DraftProblem? = when {
        text.isBlank() -> DraftProblem.EMPTY_TEXT
        text.trim().length > MAX_TEXT -> DraftProblem.TEXT_TOO_LONG
        kind == RepeatKind.ONCE && !ZonedDateTime.of(date, time, now.zone).isAfter(now) -> DraftProblem.IN_PAST
        kind == RepeatKind.WEEK && weekdays.isEmpty() -> DraftProblem.NO_WEEKDAYS
        else -> null
    }

    fun toInput(zone: ZoneId): ReminderIn = when (kind) {
        RepeatKind.ONCE -> ReminderIn(text = text.trim(), at = ZonedDateTime.of(date, time, zone).toInstant().toString())
        else -> ReminderIn(text = text.trim(), repeat = toRepeat(zone))
    }

    private fun toRepeat(zone: ZoneId): Repeat = Repeat(
        every = when (kind) {
            RepeatKind.DAY -> Repeat.Every.day
            RepeatKind.WEEK -> Repeat.Every.week
            else -> Repeat.Every.month
        },
        interval = interval,
        weekdays = if (kind == RepeatKind.WEEK) weekdays.sorted() else null,
        monthDay = if (kind == RepeatKind.MONTH) monthDay else null,
        // Locale.ROOT: a wire value, and a locale with non-ASCII digits would corrupt it.
        time = String.format(Locale.ROOT, "%02d:%02d", time.hour, time.minute),
        start = date.toString(),
        tz = zone.id,
    )

    companion object {
        fun new(now: ZonedDateTime): ReminderDraft = ReminderDraft(
            weekdays = setOf(now.dayOfWeek.value - 1),
            monthDay = now.dayOfMonth,
            date = now.toLocalDate(),
            time = now.toLocalTime().truncatedTo(ChronoUnit.HOURS).plusHours(1),
        )

        fun from(r: ReminderOut, zone: ZoneId): ReminderDraft {
            val repeat = r.repeat
            if (repeat == null) {
                val at = OffsetDateTime.parse(requireNotNull(r.at)).atZoneSameInstant(zone)
                return ReminderDraft(text = r.text, kind = RepeatKind.ONCE, date = at.toLocalDate(), time = at.toLocalTime())
            }
            val start = LocalDate.parse(repeat.start)
            return ReminderDraft(
                text = r.text,
                kind = when (repeat.every) {
                    Repeat.Every.day -> RepeatKind.DAY
                    Repeat.Every.week -> RepeatKind.WEEK
                    Repeat.Every.month -> RepeatKind.MONTH
                },
                interval = repeat.interval ?: 1,
                weekdays = repeat.weekdays?.toSet() ?: setOf(start.dayOfWeek.value - 1),
                monthDay = repeat.monthDay ?: start.dayOfMonth,
                date = start,
                time = LocalTime.parse(repeat.time),
            )
        }
    }
}

internal fun serverInstant(iso: String): Instant = OffsetDateTime.parse(iso).toInstant()
```

Add `import java.util.Locale`. Adapt `Repeat.Every.day`, `repeat.interval ?: 1` and the
nullability to what the codegen actually emitted: a property with a server default may be
generated as `Int?` or as `Int`.

`ReminderSummary.kt`:

```kotlin
package com.superin.apps.reminders

import android.content.res.Resources
import com.superin.apps.reminders.generated.ReminderOut
import com.superin.platform.sdk.generated.Repeat
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/** One localized line: "Every 2 weeks on Mon, Wed at 7:00 AM". */
fun ReminderOut.summary(resources: Resources, zone: ZoneId, locale: Locale): String {
    val repeat = repeat ?: return resources.getString(R.string.reminders_once, nextFireText(zone, locale))
    val time = LocalTime.parse(repeat.time).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale))
    val n = repeat.interval ?: 1
    return when (repeat.every) {
        Repeat.Every.day ->
            if (n == 1) resources.getString(R.string.reminders_every_day, time)
            else resources.getString(R.string.reminders_every_n_days, n, time)
        Repeat.Every.week -> {
            val days = repeat.weekdays.orEmpty().joinToString(", ") {
                DayOfWeek.of(it + 1).getDisplayName(TextStyle.SHORT, locale)
            }
            if (n == 1) resources.getString(R.string.reminders_every_week, days, time)
            else resources.getString(R.string.reminders_every_n_weeks, n, days, time)
        }
        Repeat.Every.month -> {
            val day = repeat.monthDay ?: 1
            if (n == 1) resources.getString(R.string.reminders_every_month, day, time)
            else resources.getString(R.string.reminders_every_n_months, n, day, time)
        }
    }
}

/** The next fire as a localized local date-time, e.g. "Sep 24, 2026, 7:00 AM". */
fun ReminderOut.nextFireText(zone: ZoneId, locale: Locale): String =
    serverInstant(nextFireAt).atZone(zone)
        .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(locale))
```

`RemindersAppEntry.kt`: set `titleRes`, `iconRes`, `descriptionRes` as stamped, and add:

```kotlin
    override fun notification(data: Map<String, String>): AppNotification? {
        if (data["type"] != "reminder") return null
        // The user's own words, carried as data: the backend wrote no sentence here.
        val text = data["text"] ?: return null
        return AppNotification(
            titleRes = R.string.reminders_push_title,
            bodyRes = R.string.reminders_push_body,
            bodyArgs = listOf(text),
        )
    }
```

`RemindersViewModel.kt`: rework the stamped one. Keep `launchGuarded`, `refresh`,
`refreshIfUnloaded` and the stamped comments that still apply. Drop the cursor and
`loadMore`: the list is unpaginated. Then add the following, keeping stamped rule 1 (a
mutation applies its own response locally and does not reload):

```kotlin
data class RemindersContent(val items: List<ReminderOut>)

private val pluginMessages = mapOf("reminders_not_found" to UserMessage(R.string.reminders_not_found))

private fun List<ReminderOut>.soonestFirst(): List<ReminderOut> = sortedBy { serverInstant(it.nextFireAt) }

    // in the class:
    fun create(input: ReminderIn, onSuccess: () -> Unit = {}) = launchGuarded {
        val created = api.create(input)
        applyItems { (it + created).soonestFirst() }
        onSuccess()
    }

    fun update(id: String, input: ReminderIn, onSuccess: () -> Unit = {}) = launchGuarded {
        val updated = api.update(id, input)
        applyItems { items -> items.map { if (it.id == id) updated else it }.soonestFirst() }
        onSuccess()
    }

    fun delete(id: String) = launchGuarded {
        api.delete(id)
        applyItems { items -> items.filterNot { it.id == id } }
    }

    private fun applyItems(transform: (List<ReminderOut>) -> List<ReminderOut>) {
        _state.update { state ->
            if (state is ScreenState.Data) ScreenState.Data(RemindersContent(transform(state.value.items))) else state
        }
    }
```

`launchGuarded`'s catch must call `e.toUserMessage(pluginMessages)`. Check how
`ScreenState.Data` exposes its payload (`value`?) in
`platform/android/sdk/.../ui/ScreenState.kt` and whether it carries a refreshing flag you
must preserve. Mirror `TodoViewModel`'s equivalent helper exactly.

`RemindersScreen.kt`: make the minimal compile fix for `RemindersContent(items:
List<ReminderOut>)`, rendering `item.text` where the stamp rendered `title`. Task 8 replaces
this screen.

- [ ] **Step 5: Run the tests to verify they pass**

Run: `./gradlew :apps-reminders-ui:testDebugUnitTest ktlintFormat ktlintCheck`
Expected: BUILD SUCCESSFUL, all tests PASS.

Then run `uv run python tools/lint/check_composable_strings.py && uv run python tools/lint/check_isolation.py`.

- [ ] **Step 6: kta-code-review** of the Kotlin diff. Fix any Critical or Important finding,
  and re-run step 5.

- [ ] **Step 7: Commit**

```bash
git add apps/reminders/ui
git commit -m "feat(reminders): Android API, ViewModel, form model and localized schedule summary"
```

---

### Task 8: Reminders Android UI — list screen and editor form

**Implementer:** the **`kta-compose-developer`** agent (this task is `@Composable` code).
Kotlin tests go through `kta-unit-test`, and the diff gets a `kta-code-review` pass.

**Files (under `apps/reminders/ui/src/`):**
- Rewrite: `main/kotlin/RemindersScreen.kt` (`RemindersRoute` + `RemindersScreen` + previews)
- Create: `main/kotlin/ReminderEditor.kt`
- Replace: `main/res/drawable/reminders_ic_app.xml`, with an alarm-clock glyph produced the
  way `apps/todo/ui/src/main/res/drawable/todo_ic_app.xml` was (check
  `tools/assets/fetch_design_assets.py` and follow it; if the icon set is fetched there, add
  `alarm` to it)
- Modify: `main/res/values/strings.xml` and `values-vi/strings.xml` (UI strings below)
- Test: `test/kotlin/RemindersScreenTest.kt`, `test/kotlin/ReminderEditorTest.kt`

**Interfaces:**
- Consumes (Task 7): `RemindersViewModel` (`state`, `refresh`, `refreshIfUnloaded`,
  `create`, `update`, `delete`), `RemindersContent`, `ReminderDraft` (`new`, `from`,
  `problem`, `toInput`), `RepeatKind`, `DraftProblem`, `ReminderOut.summary(...)`,
  `ReminderOut.nextFireText(...)`.
- Produces:
  - `@Composable fun RemindersRoute(viewModel: RemindersViewModel)`, already called by
    `RemindersAppEntry.Content`;
  - `@Composable fun RemindersScreen(state: ScreenState<RemindersContent>, onRefresh: () -> Unit, onCreate: (ReminderIn, () -> Unit) -> Unit, onUpdate: (String, ReminderIn, () -> Unit) -> Unit, onDelete: (String) -> Unit)`;
  - `@Composable fun ReminderEditor(initial: ReminderDraft, isNew: Boolean, onDismiss: () -> Unit, onSave: (ReminderDraft) -> Unit)`.

**Behaviour (the tests pin this):**
- **`RemindersRoute`:**
  - collects with `collectAsStateWithLifecycle()`;
  - calls `refreshIfUnloaded()` in a `LaunchedEffect(Unit)`;
  - passes `vm::` references;
  - never passes the ViewModel into the Screen (AGENTS rule).
- **`RemindersScreen`:**
  - Wraps content in the stamped `ScreenContent` / `PullToRefreshBox` structure (keep it).
  - Shows a `LazyColumn` of rows. Each row shows `item.text` (title), then
    `item.summary(...)`, then `stringResource(R.string.reminders_next, item.nextFireText(...))`.
    It uses `LocalConfiguration.current.locales[0]` and `ZoneId.systemDefault()`.
  - Each row has a trailing delete `IconButton` whose `contentDescription` is
    `R.string.reminders_delete`, calling `onDelete(item.id)`.
  - Tapping a row opens the editor for it.
  - The empty state (`SuperinEmpty`, or the stamped empty equivalent) shows
    `R.string.reminders_empty`.
  - A `FloatingActionButton` whose content description is `R.string.reminders_add` opens
    the editor with `ReminderDraft.new(ZonedDateTime.now())`.
  - Mutations are enabled only while the state is `ScreenState.Data` (stamped rule 3).
  - The editor's open or closed state and its draft live in the Screen
    (`rememberSaveable` for "which reminder / new"), not in the ViewModel. This is the same
    call `NotesScreen` makes. On save it calls `onCreate(draft.toInput(zone)) { close }` or
    `onUpdate(id, draft.toInput(zone)) { close }`.
- **`ReminderEditor`:** a full-screen `Dialog` or `ModalBottomSheet`, whichever
  `NotesEditor` uses; match it.
  - `OutlinedTextField` for the text, labelled `R.string.reminders_field_text`.
  - A `SingleChoiceSegmentedButtonRow` (Material3) with Once / Daily / Weekly / Monthly
    (`R.string.reminders_repeat_once|day|week|month`).
  - For every kind except Once: an interval stepper (− value +, clamped 1..99). Its unit
    label comes from `R.string.reminders_interval_days|weeks|months` (e.g. "Every %1$d
    day(s)"; the plain strings are given below).
  - For Weekly: seven `FilterChip`s, Mon..Sun, labelled with
    `DayOfWeek.getDisplayName(TextStyle.SHORT, locale)`, that toggle `weekdays`.
  - For Monthly: a day-of-month stepper (1..31), labelled
    `R.string.reminders_field_month_day`.
  - A date row (`R.string.reminders_field_date` for Once, `R.string.reminders_field_start`
    otherwise) that opens a M3 `DatePickerDialog`.
  - A time row (`R.string.reminders_field_time`) that opens a `TimePicker` in an
    `AlertDialog`. Reuse the approach of Todo's `DeadlinePickerDialog`
    (`apps/todo/ui/src/main/kotlin/TodoScreen.kt:465`).
  - An inline error for `draft.problem(now)`: `IN_PAST` → `R.string.reminders_error_past`,
    `NO_WEEKDAYS` → `R.string.reminders_error_weekdays`, and the text problems →
    `R.string.reminders_error_text`.
  - The Save button (`R.string.reminders_save`) is **disabled while `problem != null`**.
    Cancel is `R.string.reminders_cancel`.
- **Tokens only:** `MaterialTheme.colorScheme` / `typography` / `shapes` and `Spacing`. No
  raw colours and no bare `dp` gaps. Every string is a resource (enforced by
  `check_composable_strings.py`).
- **Previews:** light + dark for empty, data (one of each kind) and error-over-content,
  plus the editor, all built from literals.

- [ ] **Step 1: UI strings.** Add to `values/` (EN) and `values-vi/` (VI):

```xml
    <!-- values/ -->
    <string name="reminders_empty">No reminders yet. Tap + or ask the assistant: “remind me every day at 7:00 to …”</string>
    <string name="reminders_add">Add reminder</string>
    <string name="reminders_edit">Edit reminder</string>
    <string name="reminders_delete">Delete reminder</string>
    <string name="reminders_save">Save</string>
    <string name="reminders_cancel">Cancel</string>
    <string name="reminders_field_text">Remind me to…</string>
    <string name="reminders_repeat_once">Once</string>
    <string name="reminders_repeat_day">Daily</string>
    <string name="reminders_repeat_week">Weekly</string>
    <string name="reminders_repeat_month">Monthly</string>
    <string name="reminders_interval_days">Every %1$d day(s)</string>
    <string name="reminders_interval_weeks">Every %1$d week(s)</string>
    <string name="reminders_interval_months">Every %1$d month(s)</string>
    <string name="reminders_field_month_day">Day of month</string>
    <string name="reminders_field_date">Date</string>
    <string name="reminders_field_start">Starts on</string>
    <string name="reminders_field_time">Time</string>
    <string name="reminders_error_past">That time has already passed.</string>
    <string name="reminders_error_weekdays">Pick at least one day.</string>
    <string name="reminders_error_text">Write 1–200 characters.</string>
    <string name="reminders_increase">Increase</string>
    <string name="reminders_decrease">Decrease</string>

    <!-- values-vi/ -->
    <string name="reminders_empty">Chưa có lời nhắc nào. Bấm + hoặc nói với trợ lý: “7h mỗi sáng nhắc tôi …”</string>
    <string name="reminders_add">Thêm lời nhắc</string>
    <string name="reminders_edit">Sửa lời nhắc</string>
    <string name="reminders_delete">Xoá lời nhắc</string>
    <string name="reminders_save">Lưu</string>
    <string name="reminders_cancel">Huỷ</string>
    <string name="reminders_field_text">Nhắc tôi…</string>
    <string name="reminders_repeat_once">Một lần</string>
    <string name="reminders_repeat_day">Hàng ngày</string>
    <string name="reminders_repeat_week">Hàng tuần</string>
    <string name="reminders_repeat_month">Hàng tháng</string>
    <string name="reminders_interval_days">Mỗi %1$d ngày</string>
    <string name="reminders_interval_weeks">Mỗi %1$d tuần</string>
    <string name="reminders_interval_months">Mỗi %1$d tháng</string>
    <string name="reminders_field_month_day">Ngày trong tháng</string>
    <string name="reminders_field_date">Ngày</string>
    <string name="reminders_field_start">Bắt đầu từ</string>
    <string name="reminders_field_time">Giờ</string>
    <string name="reminders_error_past">Thời điểm này đã qua.</string>
    <string name="reminders_error_weekdays">Hãy chọn ít nhất một ngày.</string>
    <string name="reminders_error_text">Nhập từ 1 đến 200 ký tự.</string>
    <string name="reminders_increase">Tăng</string>
    <string name="reminders_decrease">Giảm</string>
```

- [ ] **Step 2: Write the failing tests** (Robolectric Compose, `createComposeRule`, the same
  setup as the stamped `RemindersScreenTest`). Cover:
- **Empty:** `RemindersScreen(ScreenState.Data(RemindersContent(emptyList())), …)` shows the
  `reminders_empty` text.
- **Data:** a daily and a one-shot `ReminderOut` literal → both texts and their summaries are
  displayed. Clicking the delete button of row 1 calls `onDelete("id-1")`.
- **FAB:** clicking the node whose content description is `reminders_add` shows the editor
  (the `reminders_field_text` label is displayed).
- **Editor:**
  - With a blank text, Save `assertIsNotEnabled()`.
  - After typing text, Save is enabled.
  - Switching to Weekly and deselecting every chip disables Save and shows
    `reminders_error_weekdays`.
  - Choosing Once with a past date/time (drive it via `initial`) shows `reminders_error_past`.
- **Save wiring:** with a valid new draft, clicking Save calls `onCreate` with a `ReminderIn`
  whose `text` is the typed one.
- **Error over content:** `ScreenState` in its error-over-content form (build it the way the
  stamped screen test does) still shows the list.

- [ ] **Step 3: Run the tests to verify they fail** —
  `./gradlew :apps-reminders-ui:testDebugUnitTest`. Expected: failures or unresolved references.

- [ ] **Step 4: Implement** `RemindersScreen.kt` and `ReminderEditor.kt` per the behaviour
  above. Base them on the stamped screen and on the Notes/Todo patterns.

- [ ] **Step 5: Run the tests to verify they pass** —
  `./gradlew :apps-reminders-ui:testDebugUnitTest ktlintFormat ktlintCheck :app:assembleDebug`,
  then `uv run python tools/lint/check_composable_strings.py`.
  Expected: BUILD SUCCESSFUL; the lint is clean.

- [ ] **Step 6: kta-code-review** of the Kotlin diff; fix Critical or Important findings.

- [ ] **Step 7: Commit**

```bash
git add apps/reminders/ui
git commit -m "feat(reminders): reminder list and create/edit form"
```

---

## Part C — Todo

### Task 9: Todo pushes at the exact due time; the 24h trigger is removed

**Files:**
- Create: `apps/todo/service/schedule.py`
- Modify: `apps/todo/service/api.py` (create / update / delete), `apps/todo/service/tools.py` (add / update)
- Modify: `apps/todo/service/__init__.py` (drop `TRIGGERS`)
- Delete: `apps/todo/service/triggers.py`, `apps/todo/tests/test_triggers.py`
- Modify: `apps/todo/ui/src/main/res/values/strings.xml` and `values-vi/strings.xml` (`todo_push_due_*`)
- Test: `apps/todo/tests/test_todo_schedule.py`

**Interfaces:**
- Consumes: `ctx.schedule` / `unschedule` (Task 2), with `app_id` bound for REST and tools
  (Task 3). `apps/todo/app.toml` already has `notifications = true` (Task 5).
- Produces: every todo write keeps the schedule `due:{task_id}` (type `todo_due`, params
  `{todo_id, title}`, `deliver_late=True`) in sync. Its push payload is the same `todo_due`
  shape that `TodoAppEntry.notification` already renders.

- [ ] **Step 1: Write the failing tests** — `apps/todo/tests/test_todo_schedule.py`

```python
from datetime import datetime, timedelta

from server import schedules
from server.models import ScheduledJob
from server.sdk import utc_now

TASKS = "/v1/apps/todo/tasks"


async def _job(task_id: str):
    return await ScheduledJob.find_one(ScheduledJob.app_id == "todo", ScheduledJob.key == f"due:{task_id}")


def _future(hours: int = 2) -> str:
    return (utc_now() + timedelta(hours=hours)).isoformat()


async def test_a_task_with_a_future_deadline_is_scheduled_at_it(todo_client):
    due = _future()
    task = (await todo_client.post(TASKS, json={"title": "Nộp báo cáo", "due_at": due})).json()

    job = await _job(task["id"])
    assert job is not None
    assert (job.type, job.params, job.deliver_late) == ("todo_due", {"todo_id": task["id"], "title": "Nộp báo cáo"}, True)
    assert job.next_fire_at == datetime.fromisoformat(task["due_at"])


async def test_edits_keep_the_schedule_in_sync(todo_client):
    task = (await todo_client.post(TASKS, json={"title": "A", "due_at": _future()})).json()
    path = f"{TASKS}/{task['id']}"

    await todo_client.patch(path, json={"title": "B"})
    assert (await _job(task["id"])).params["title"] == "B"

    await todo_client.patch(path, json={"done": True})
    assert await _job(task["id"]) is None

    await todo_client.patch(path, json={"done": False})
    assert await _job(task["id"]) is not None

    await todo_client.patch(path, json={"due_at": None})
    assert await _job(task["id"]) is None

    await todo_client.patch(path, json={"due_at": (utc_now() - timedelta(hours=1)).isoformat()})
    assert await _job(task["id"]) is None

    await todo_client.patch(path, json={"due_at": _future(5)})
    assert await _job(task["id"]) is not None
    assert (await todo_client.delete(path)).status_code == 204
    assert await _job(task["id"]) is None


async def test_a_task_without_a_deadline_is_not_scheduled(todo_client):
    task = (await todo_client.post(TASKS, json={"title": "No deadline"})).json()
    assert await _job(task["id"]) is None


async def test_the_agent_tools_schedule_too(todo_app):
    import sys

    from server.sdk import AppContext

    tools = sys.modules["superin_apps.todo.service.tools"]
    ctx = AppContext(user_id="t1", app_id="todo")
    added = await tools.todo_add(ctx, title="Gọi điện", due_at=utc_now() + timedelta(hours=3))
    assert await _job(added["id"]) is not None

    await tools.todo_update(ctx, task_id=added["id"], done=True)
    assert await _job(added["id"]) is None


async def test_a_schedule_failure_never_fails_the_task_write(todo_client, monkeypatch):
    monkeypatch.setattr(schedules, "SCHEDULE_MAX_PER_APP", 0)

    response = await todo_client.post(TASKS, json={"title": "Still saved", "due_at": _future()})

    assert response.status_code == 201
    assert await _job(response.json()["id"]) is None
```

`todo_client` and `todo_app` are fixtures in `apps/todo/tests/conftest.py`. `todo_app` and
`todo_client` each build their own app. Where a test needs both, use only one of them.

- [ ] **Step 2: Run the tests to verify they fail**

Run: `uv run pytest apps/todo/tests/test_todo_schedule.py -v`
Expected: FAIL, because no `scheduled_jobs` row is written.

- [ ] **Step 3: Implement.**

`apps/todo/service/schedule.py`:

```python
"""Todo's due-time push: one platform schedule per task, keyed `due:{task_id}`.

Best-effort on purpose. A task is the user's data and the push is a courtesy about it:
a schedule write that fails (the platform cap, a Mongo blip) is logged and never fails
the task write it follows.
"""

import logging

from server.sdk import AppContext, utc_now

from .models import TodoTask

logger = logging.getLogger(__name__)

DUE_TYPE = "todo_due"  # rendered by TodoAppEntry.notification (apps/todo/ui)


def _key(task_id: str) -> str:
    return f"due:{task_id}"


async def sync_due_schedule(ctx: AppContext, task: TodoTask) -> None:
    try:
        if task.done or task.due_at is None or task.due_at <= utc_now():
            await ctx.unschedule(_key(str(task.id)))
        else:
            await ctx.schedule(
                _key(str(task.id)),
                type=DUE_TYPE,
                params={"todo_id": str(task.id), "title": task.title},
                at=task.due_at,
                # A deadline is still true after an outage; announce it late rather than never.
                deliver_late=True,
            )
    except Exception:
        logger.exception("todo_due_schedule_failed task_id=%s", task.id)


async def drop_due_schedule(ctx: AppContext, task_id: str) -> None:
    try:
        await ctx.unschedule(_key(task_id))
    except Exception:
        logger.exception("todo_due_unschedule_failed task_id=%s", task_id)
```

`apps/todo/service/api.py`: import `drop_due_schedule, sync_due_schedule` from `.schedule`.
- `create_task`: after the insert, `await sync_due_schedule(ctx, task)`.
- `update_task`: after the not-found check, `await sync_due_schedule(ctx, task)`.
- `delete_task`: after a successful delete, `await drop_due_schedule(ctx, task_id)`.

`apps/todo/service/tools.py`:
- `todo_add`: after the insert, `await sync_due_schedule(ctx, task)`.
- `todo_update`: after the `LookupError` guard, `await sync_due_schedule(ctx, task)`.

`apps/todo/service/__init__.py`: remove `from .triggers import TRIGGERS` and drop `"TRIGGERS"`
from `__all__`. Delete `apps/todo/service/triggers.py` and `apps/todo/tests/test_triggers.py`;
its platform behaviours now live in `server/tests/test_trigger_scan.py` (Task 5). Then
`grep -rn "todo_due_soon\|triggers" apps/todo` should turn up nothing stale.

Android strings: the meaning changes from "due soon" to "due now". The `type` and params are
unchanged, so older clients keep working.
- `values/strings.xml`: `todo_push_due_title` = `Task due`, and `todo_push_due_body` =
  `“%1$s” is due now`.
- `values-vi/strings.xml`: `todo_push_due_title` = `Đến hạn`, and `todo_push_due_body` =
  `“%1$s” đã đến hạn`.

Then `grep -rn "due soon\|sắp đến hạn\|todo_push_due" app apps platform --include=*.kt`, and
update any test that asserts the old text.

- [ ] **Step 4: Run the tests to verify they pass**

```bash
uv run pytest apps/todo/tests server/tests/test_trigger_scan.py -v
export JAVA_HOME="/c/Program Files/Amazon Corretto/jdk21.0.2_13"
./gradlew :apps-todo-ui:testDebugUnitTest :app:testDebugUnitTest ktlintCheck
```

Expected: all PASS.

- [ ] **Step 5: Commit**

```bash
git add -A apps/todo
git commit -m "feat(todo): push at the exact due time via ctx.schedule; drop the 24h trigger"
```

---

## Part D — Docs and the full gate

### Task 10: Document `ctx.schedule`, add the gate line, run everything

**Files:**
- Modify: `README.md`. In §"Thêm một app con (plugin) mới", where the optional
  `service/__init__.py` exports are listed, add `TRIGGERS` and the `notifications` flag.
  Then add a short subsection **"Hẹn giờ push từ plugin (`ctx.schedule`)"** covering:
  the signature; one-shot `at` versus `repeat=Repeat(...)`; upsert-by-key; `type`/`params` →
  the templated push the plugin's `AppEntry.notification` renders; `deliver_late`; the
  200 cap; and the fact that the app must set `notifications = true`. Write it in
  Vietnamese, matching the README.
- Modify: `AGENTS.md`. Add `:apps-reminders-ui:testDebugUnitTest` to the gradle gate
  command, after `:apps-todo-ui:testDebugUnitTest`.
- Modify: `docs/superpowers/specs/2026-09-02-superin-platform-design.md` §9. Add one line
  noting that time-based proactive pushes go through `ctx.schedule` (spec
  2026-09-23), beside the trigger scanner.

- [ ] **Step 1: Write the docs** (above).

- [ ] **Step 2: Run the full gate**

```bash
export JAVA_HOME="/c/Program Files/Amazon Corretto/jdk21.0.2_13"
uv run pytest -v
uv run python tools/lint/check_isolation.py
uv run python tools/lint/check_composable_strings.py
uv run ruff check . && uv run ruff format --check .
uv run python tools/codegen/generate.py && git status --short   # the drift check: nothing may change
./gradlew ktlintCheck :app:assembleDebug :app:testDebugUnitTest :platform-sdk:testDebugUnitTest :apps-todo-ui:testDebugUnitTest :apps-reminders-ui:testDebugUnitTest :apps-notes-ui:testDebugUnitTest
```

Expected: everything green. For the one known `asgi_lifespan` flake, re-run that module
alone and record both runs.

- [ ] **Step 3: Commit**

```bash
git add README.md AGENTS.md docs/superpowers/specs/2026-09-02-superin-platform-design.md
git commit -m "docs: ctx.schedule for plugin authors; Reminders joins the gate"
```
