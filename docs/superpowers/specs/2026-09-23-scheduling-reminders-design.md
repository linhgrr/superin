# Platform Scheduling + Reminders App + Todo Due-Time Push — Design

**Status:** Reviewed (Fable, 2026-09-23): **SHIP-WITH-FIXES**, with every finding folded
in (see "Review" at the end). The product decisions were settled with the owner in chat,
and the owner delegated the spec-review gate to Fable.

**Goal:** Let any mini-app schedule a push for a known future time, once or on a
recurrence in the user's own timezone. Ship two consumers with it:

- a new free **Reminders** mini-app ("remind me every day at 7:00 to shower");
- **Todo**, which moves from "due within 24h" to one push at the exact due time.

**Builds on:** SP6 (proactive triggers plus FCM), SP6.5 (the composed push), and
`feat/agent-local-time` (the chat request carries the user's IANA timezone).

## Decisions (settled)

1. **Two kinds of proactive events, two mechanisms.**
   - *Condition-based* events are a function of state, such as "budget exceeded". They
     keep today's `TRIGGERS` plus the 15-minute scan, unchanged.
   - *Time-based* events have a fire time known in advance. They get a new platform
     durable-timer primitive, `ctx.schedule(...)`.
   - Rejected: static cron declared in plugin code. A reminder is per-user runtime data in
     the user's timezone. Code-level cron fires for everyone at one server instant, the
     agent cannot create it at chat time, and cron is a poor format for an LLM to write.
2. **The schedule is platform data (approach A).** The Reminders app has **no
   collection of its own**: each reminder *is* one `scheduled_jobs` row, with its text
   in `params`. Todo keeps its task as the source of truth and derives one schedule per
   task (`due:{task_id}`).
3. **Recurrence v1:** one-shot; every N days; every N weeks on chosen weekdays; every N
   months on a day-of-month. If a month lacks that day (the 31st in February), the
   reminder fires on the month's last day. Computed with `dateutil.rrule` (new
   dependency `python-dateutil`) on wall-clock time in the schedule's IANA zone, so it is
   DST-correct.
4. **Reminders UI v1:** a list, delete, and a create/edit form. The app is free
   (`premium = false`).
5. **Todo:** a push at `due_at` exactly. The old `todo_due_soon` trigger is **removed**.
   The `TRIGGERS` mechanism stays for future apps, and its coverage moves onto a platform
   fixture app.
6. **Delivery:**
   - A templated data push `{type, app_id, ...params}`, the same shape the client already
     localizes by `type`. There is no LLM composition, since the text is the user's own.
   - Sent with FCM **`android.priority = "high"`**, because a time-based push that Doze
     batches arrives late, and late is failure here.
7. **Not charged to the 5/day proactive quota.** That quota caps *unsolicited* pushes.
   Scheduled pushes are bounded instead by a per-(user, app) cap of **200 active
   schedules**.
8. **Late fires are skipped, not deferred.** A fire more than `schedule_grace_seconds`
   (default 1800) late is dropped and the schedule advances. This is Quartz's
   `MISFIRE_INSTRUCTION_DO_NOTHING` and APScheduler's `coalesce` + `misfire_grace_time`. A
   shower reminder at 22:00 is noise. A schedule can opt out with `deliver_late=True`;
   Todo does, because a deadline is still worth announcing after an outage.
9. **At-most-once.** The claim is an atomic conditional advance or delete *before* the
   push. A crash between claim and push loses that one fire. This is accepted, and matches
   what `NotifiedEvent` promises today.

## Non-goals

- No handler callback at fire time (the push payload is fixed at schedule time) and no
  job lease or "running" state.
- No client-side `AlarmManager` scheduling. The server stays the only scheduler, and a
  local-alarm delivery optimization is a follow-up.
- No reminder history. A fired one-shot is deleted.
- No agent `reminders.update` tool. The agent edits a reminder by delete + add; the form
  uses `PUT`.
- No backfill of schedules for todo tasks created before this ships. Such a task gets no
  due-time push unless it is edited afterwards. This is accepted; the user base is the
  owner.
- No per-user traveling-timezone handling. A recurring schedule keeps the zone it was
  created in.

---

## 1. SDK surface (`server/sdk/schedules.py`, exported from `server.sdk`)

```python
class Repeat(BaseModel):
    model_config = ConfigDict(extra="forbid")
    every: Literal["day", "week", "month"]
    interval: int = Field(default=1, ge=1, le=99)
    weekdays: list[int] | None = None   # 0=Mon..6=Sun; only with every="week"
    month_day: int | None = None        # 1..31; only with every="month"
    time: str                           # "HH:MM", 24h, local to `tz`
    start: date                         # anchor for counting `interval`; local date
    tz: str                             # IANA zone, must be known to the server

class Schedule(BaseModel):              # what ctx.schedules()/schedule() return
    key: str
    type: str
    params: dict[str, str]
    at: UtcMillis | None
    repeat: Repeat | None
    next_fire_at: UtcMillis
```

`Repeat` validation (a pydantic `model_validator`):
- `time` must match `^([01]\d|2[0-3]):[0-5]\d$`.
- `tz` must pass `known_timezone_or_none` (`server/sdk/datetime_utils.py`).
- `weekdays` is allowed only for `week`; `month_day` only for `month`.
- For `week`, missing `weekdays` defaults to `[start.weekday()]`. A value must be a
  non-empty list of distinct ints 0..6, and is stored sorted.
- For `month`, missing `month_day` defaults to `start.day`, and the value must be 1..31.
- `start` ≥ 2000-01-01 (bounds rrule's walk from dtstart).

`AppContext` (`server/sdk/context.py`) gains two fields and three methods:

```python
@dataclass
class AppContext:
    user_id: str
    app_id: str | None = None      # bound by the platform, never by the plugin
    timezone: str | None = None    # the chat request's IANA zone, when there is one

    async def schedule(self, key: str, *, type: str, params: dict[str, str],
                       at: datetime | None = None, repeat: Repeat | None = None,
                       deliver_late: bool = False) -> Schedule
    async def unschedule(self, key: str) -> bool
    async def schedules(self) -> list[Schedule]   # this (user, app)'s, sorted by next_fire_at
```

Semantics:
- **Scope.** `schedule` / `unschedule` / `schedules` raise `RuntimeError` when
  `app_id is None`, meaning a platform route with no plugin identity, which is a
  programming error. Every read and write is filtered on `(user_id, app_id)`.
- **Arguments.** Exactly one of `at` / `repeat`, otherwise `AppError("validation_error",
  422)`. `key` is 1..100 chars. `type` is 1..64 chars. `params` must be string→string and
  at most 20 entries.
- **Upsert by `key`.** A call with an existing `(user_id, app_id, key)` replaces
  `type`/`params`/`at`/`repeat` and recomputes `next_fire_at`. The row id is stable across
  upserts, and a new row is inserted otherwise.
- **`deliver_late`.** Stored on the row. `False` (the default, and what Reminders uses)
  means a fire more than the grace window late is skipped (decision 8). `True` means it
  is delivered however late. Todo uses `True`, because a deadline is still true after an
  outage, whereas a shower reminder is not (Fable review, §Review R7).
- **Imports.** `server/sdk/context.py` is imported by `server/sdk/__init__.py` before
  `server.models` exists, so the three methods import `server.schedules` function-locally,
  the way `ScopedRepo.insert` already defers `server.account_state`.
- **`next_fire_at`.** For `at`, it is `at`; `at <= utc_now()` raises
  `AppError("validation_error", 422)`. For `repeat`, it is `next_fire(repeat,
  after=utc_now())`.
- **Cap.** An insert (not an upsert of an existing key) when the pair already holds
  `SCHEDULE_MAX_PER_APP = 200` rows (a module constant in `server/schedules.py`; tests
  monkeypatch it) raises `AppError("schedule_limit_reached", 409)`. It is a constant, not a
  setting, because it is a runaway guard nobody tunes, and `AppContext` has no app handle
  to read settings through. The count-then-insert race can overshoot by a few rows, which
  is accepted: the cap is a guard, not a quota.
- **Account-deletion fence.** Writes go through `ensure_account_active` before and after,
  mirroring `ScopedRepo.insert`, so a pending deletion cannot gain rows.

`schedule_limit_reached` is a new **platform** error code. It joins `PLATFORM_ERROR_CODES`,
the SDK's `toUserMessage` map, and `platform-sdk` string resources in both locales, and is
pinned by `server/tests/test_error_codes.py`.

## 2. Storage and recurrence math (`server/schedules.py`)

`ScheduledJob` (Beanie, in `server/models.py`, collection `scheduled_jobs`):

```python
class ScheduledJob(Document):
    user_id: str
    app_id: str
    key: str
    type: str
    params: dict[str, str]
    at: UtcMillis | None = None
    repeat: dict | None = None        # Repeat.model_dump(mode="json")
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

- It joins `CORE_DOCUMENTS` and `account.py`'s `_CORE_OWNED` erasure list.
- A plain index is created by Beanie at init. No migration is needed for a new
  collection.

`next_fire(repeat: Repeat, after: datetime) -> datetime` (UTC out, strictly after
`after`):
- `dtstart = datetime.combine(repeat.start, time(h, m), tzinfo=ZoneInfo(repeat.tz))`.
- `day` → `rrule(DAILY, interval, dtstart)`.
- `week` → `rrule(WEEKLY, interval, dtstart, byweekday=weekdays, wkst=MO)`.
- `month` with `d <= 28` → `rrule(MONTHLY, interval, dtstart, bymonthday=d)`.
- `month` with `d > 28` → `rrule(MONTHLY, interval, dtstart, bymonthday=tuple(range(28, d + 1)), bysetpos=-1)`,
  which picks the last existing day ≤ d, so 31 → the last day of every month.
- `nxt = rule.after(after.astimezone(zone))`, then **`while nxt.astimezone(UTC) <= after:
  nxt = rule.after(nxt)`**, then `.astimezone(UTC)` at millisecond precision.
  - The loop is load-bearing. `ZoneInfo` caches instances, so `rrule` compares two aware
    datetimes that share one tzinfo **by wall clock, not by instant**.
  - In the DST fall-back hour, `after = 2026-11-01 06:30Z` (01:30 EST) would otherwise
    return 05:45Z (01:45 EDT), which is *earlier* than `after`. The claim would then
    `$set` the same `next_fire_at` and re-fire every tick (Fable review R1).
  - A nonexistent local time (02:30 on spring-forward day) resolves to 03:30 local without
    raising, and fires once.
- An `rrule` that yields nothing (not reachable with valid input) raises `ValueError`.
- **Never `prev + 24h`.** The wall clock is preserved across DST, which a real-zone test
  pins.

## 3. Dispatcher (`server/schedules.py`)

A second long-lived asyncio task beside the trigger scanner, started in `db_lifespan`
under the same `fcm_enabled` condition and cancelled the same way.

```
every settings.schedule_tick_seconds (default 60):
  loop:
    due = ScheduledJob.find(next_fire_at <= now).sort(next_fire_at).limit(SCHEDULE_BATCH)  # constant 100
    claimed = sum([await _fire(app, job, now) for job in due])   # each wrapped: one failure never stops the rest
    if len(due) < SCHEDULE_BATCH or claimed == 0: break
```

`_fire` returns whether it won the claim. The `claimed == 0` exit is load-bearing. A page
whose every row fails before or at the claim (a Mongo blip, or a row whose `next_fire`
raises) stays due at the head of the sort. Without the exit, the loop re-queries it with no
pause, hammering a recovering DB (Fable review R2).

`_fire(app, job, now)`:
1. `seen = job.next_fire_at`. `nxt = next_fire(repeat, after=max(now, seen))` for a
   repeat, and `None` for a one-shot. Using `max` coalesces every occurrence missed during
   downtime into one.
2. **Claim**, atomically on the raw collection, with the guard
   `{_id, next_fire_at: seen, updated_at: job.updated_at}`:
   - one-shot: `find_one_and_delete(guard)`;
   - repeat: `find_one_and_update(guard, {$set: {next_fire_at: nxt}})`.

   If there is no match, another instance or a concurrent user edit won, so return. Every
   upsert bumps `updated_at`, so **any** edit between the batch `find` and the claim makes
   the claim miss. That includes an edit that keeps the same fire time but changes the text,
   and one that changes the rule.
   - If the edited row is still due, the next page or tick picks it up with fresh data.
   - Otherwise it waits for its new time.

   This is why the payload may be read from `job`: the guard proves the row was unchanged.
   Without the `updated_at` term, a same-time text edit would push the old text (Fable
   review R4). Reading the pre-image fixes only the text; this guard also covers a changed
   rule.
3. **Late:** `now - seen > schedule_grace_seconds` and not `deliver_late` → log
   `schedule_fire_skipped_late`, return.
4. **Deliverable?** The app must be in `app.state.registry.apps`, the user must be installed
   ∩ entitled (`entitled_apps`), and `proactive_enabled(user_id, app_id)` must hold.
   Otherwise log `schedule_fire_skipped` with a `reason` and return. The schedule has
   already advanced, so an uninstalled app's reminders stay silent without growing a
   backlog, and they resume on reinstall.
   - Uninstall deliberately does **not** delete the rows. Plugin data survives uninstall
     everywhere else in the platform, and Todo's schedules are derived from tasks that
     survive it. Deleting them would leave a reinstalled Todo with tasks but no due pushes.
   - The cost is one conditional write per occurrence per dormant row, which is accepted
     (Fable review R8 flagged it).
5. `await app.state.push.send_data_to_user(user_id, {**params, "type": type, "app_id":
   app_id}, high_priority=True)`. `type`/`app_id` win over a same-named param.

Push change (`server/push.py`): `send_data_to_user(user_id, data, *, high_priority=False)`
adds `"android": {"priority": "high"}` to the v1 message when true. `NoopPush` and every
test fake take the keyword.

New settings (`server/config.py`), each with an env override like its neighbours:
`schedule_tick_seconds: int = 60` and `schedule_grace_seconds: int = 1800`.
`SCHEDULE_BATCH = 100` is a module constant: nobody tunes it.

The `ScheduledJob` row also carries `deliver_late: bool = False` (§1).

## 4. Binding `app_id` and `timezone` into `ctx`

- **Tools:** `server/agent/dispatch.py` calls the tool with
  `dataclasses.replace(ctx, app_id=_app_id(tool_def))`. The loader already guarantees the
  `<app_id>.` prefix. This covers chat and the composer's read-only tools.
- **Plugin REST:** `installed_context(app_id)` (`server/entitlements.py`) sets
  `ctx.app_id = app_id` on the per-request cached `AppContext`, before returning it.
  FastAPI solves router-level dependencies first and caches `get_app_context` per request,
  so a route's own `Depends(get_app_context)` receives the same, now-bound, object. A test
  pins this.
- **Chat timezone:** `server/agent/api.py`'s `chat` passes `replace(ctx,
  timezone=body.timezone)` into `run_turn`. `body.timezone` is already validated to a
  known zone or `None`.
- **Trigger scanner:** `_scan_user` calls each trigger with
  `replace(ctx, app_id=app_id)`. It **keeps** the one shared `ctx` for
  `_compose_and_send`, because the composer's toolset spans several apps and `dispatch`
  binds each tool's app itself.

## 5. Notification preferences list

Today `/v1/notifications/prefs` lists only apps that have `TRIGGERS`. After this change
Todo has none and Reminders never had any, so both toggles would vanish. The fix:

- `AppManifest` gains `notifications: bool = False`, which means "this app may send
  proactive pushes", by trigger or by schedule.
- `_trigger_app_ids` → `_notifying_app_ids` = apps whose manifest has `notifications =
  true`.
- The loader raises when an app exports non-empty `TRIGGERS` without `notifications =
  true`, so the prefs list cannot silently miss a trigger app.
- `apps/todo/app.toml` and `apps/reminders/app.toml` set `notifications = true`.
- The per-app toggle gates **both** mechanisms: the scanner already checks
  `proactive_enabled`, and the dispatcher checks it in step 4.
- `server/tests/test_notifications_routes.py` breaks under this change, in two ways:
  - It fakes registry entries as `SimpleNamespace(triggers=[...])`, which has no manifest.
  - It asserts on the real `todo`/`notes` apps, against the rule that `server/tests` stays
    green with every plugin deleted.

  It moves onto `FIXTURE_APPS`: `demo` with `notifications = true`, and `minimal`
  without it (Fable review R3).

## 6. Reminders mini-app (`apps/reminders`)

Stamped with `uv run python tools/new_app.py --app-id reminders --name Reminders --icon ⏰`,
then shaped as below. `app.toml`: `premium = false`, `notifications = true`,
`collections = []`, and the service exports no `DOCUMENTS`.

The stamp writes placeholders that must be **deleted**, or the codegen drift gate reports
a `RemindersItemOut` nobody wrote:
- the stamped `models.py` Item / Page / `DOCUMENTS`;
- the `/items` route;
- the hand-written placeholder DTOs in `<Id>Api.kt`;
- the stamped tests.

Then run `uv run python tools/codegen/generate.py` and point the Kotlin code at the
generated types. Codegen assigns a type to the module that *defines* it, so `Repeat`
(defined in `server/sdk/schedules.py`) is generated into **`platform-sdk`'s**
`com.superin.platform.sdk.generated` package, and `rewrite_file` adds the cross-package
import to the plugin's generated `ReminderIn`/`ReminderOut`. `platform-sdk`'s `generated/`
directory therefore changes in this work, and that is expected.

### Service

Every reminder is a `ctx.schedule(key=<uuid4 hex>, type="reminder", params={"text": text},
at=... | repeat=...)`.

```python
class ReminderIn(BaseModel):          # POST body and PUT body
    text: str = Field(min_length=1, max_length=200)
    at: UtcMillis | None = None       # one-shot; must be in the future
    repeat: Repeat | None = None      # exactly one of at / repeat (model_validator)

class ReminderOut(BaseModel):
    id: str; text: str; at: UtcMillis | None; repeat: Repeat | None; next_fire_at: UtcMillis
```

REST (mounted at `/v1/apps/reminders`, gated by install at mount):

| Method | Path | Result |
|---|---|---|
| GET | `/reminders` | `ReminderList{items: list[ReminderOut]}`, sorted by `next_fire_at`; ≤ 200, so unpaginated. It is a named model so codegen emits it |
| POST | `/reminders` | 201 `ReminderOut` |
| PUT | `/reminders/{id}` | 200 `ReminderOut`; 404 `reminders_not_found` if the key is not this user's |
| DELETE | `/reminders/{id}` | 204; 404 `reminders_not_found` |

- A past `at` or a bad `repeat` gives 422 `validation_error`, from the model or from
  `ctx.schedule`.
- The cap gives 409 `schedule_limit_reached`.
- `PUT` must check existence first, because `schedule` would otherwise upsert a new row.
- `reminders_not_found` is a plugin error code: a string resource
  `reminders_not_found` in the plugin's `values/` and `values-vi/`, passed to
  `toUserMessage(pluginMessages)` by its ViewModel.

Tools (model-facing English; flat arguments, because `dispatch` dumps nested models to
dicts and a flat signature is the stronger LLM guardrail):

```python
@tool("reminders.add", "Create a reminder that notifies the user at a local time, once or on a repeat. "
      "time is HH:MM (24h) in the user's timezone. For a one-time reminder give date (YYYY-MM-DD) and "
      "leave every unset. For a repeat set every to day/week/month; interval means every N units; "
      "weekdays (0=Mon..6=Sun) only with week; month_day (1-31, clamps to the month's last day) only "
      "with month; date is then the first day it may fire (defaults to today).")
async def reminders_add(ctx, text: str, time: str, date: str | None = None,
                        every: Literal["day", "week", "month"] | None = None, interval: int = 1,
                        weekdays: list[int] | None = None, month_day: int | None = None) -> dict

@tool("reminders.list", "List the user's reminders with their next fire time.", read_only=True)
async def reminders_list(ctx) -> list[dict]

@tool("reminders.delete", "Delete one reminder by id.")
async def reminders_delete(ctx, reminder_id: str) -> dict
```

- `tz = ctx.timezone`. When it is `None`, `reminders.add` returns
  `{"error": "timezone_unknown"}` and writes nothing.
  - It is `None` only when the server's tzdata lacks the zone the phone reported: the client
    always sends one (`ChatApi.kt`).
  - Falling back to UTC there would silently make "remind me at 7" fire at 07:00 UTC
    (Fable review R5).
  - `next_fire_local` carries the zone name, so the model can state it.
- One-shot: `at = datetime.combine(date, time, ZoneInfo(tz))`. `date` is required, and a
  time `<= now` returns `{"error": "time_in_past"}`.
- Semantic failures are **returned as data**, so the model can correct itself (`dispatch`
  hides raised messages as a bare `tool_failed`):
  - `{"error": "invalid_schedule", "fields": [...]}` from a caught `ValidationError`;
  - `{"error": "schedule_limit_reached"}` from a caught `AppError`;
  - `{"error": "not_found"}` for delete.
- Success returns `ReminderOut` JSON plus `next_fire_local` (an ISO local datetime in
  `tz`), so the model can confirm "next: Thu 25/09 07:00".
- `reminders.add` adds a card: `display = {"app_id": "reminders", "title": text,
  "params": {}}`. There is no subtitle (AGENTS: the backend emits no prose).

### Android (`apps/reminders/ui`)

- **`RemindersAppEntry`**:
  - `notification(data)` handles `type == "reminder"`: title
    `R.string.reminders_push_title` ("Reminder" / "Nhắc nhở"), body
    `R.string.reminders_push_body` = `"%1$s"` with `data["text"]`, and no params.
  - `Content` → `RemindersRoute`.
- **`RemindersApi`** (Ktor via `platform.http`) over the generated `ReminderIn`/
  `ReminderOut`/`Repeat`. It sends `tz = ZoneId.systemDefault().id`.
- **`RemindersViewModel`** on `ScreenState`/`ScreenContent`: load, create, update, delete,
  and plugin error messages.
- **List screen** (`RemindersRoute`/`RemindersScreen`, with previews for empty, data and
  error-over-content):
  - Each row shows the text, a localized summary, and "next" as a local date/time.
  - A delete action, and a FAB to create. Tapping a row edits it.
  - The empty state is a hint resource suggesting the user ask the assistant.
- **Editor** (`ReminderEditor`, the same in-plugin pattern as `NotesEditor`):
  - Text field (1–200 chars).
  - Repeat selector: Once / Daily / Weekly / Monthly.
  - "Every N" stepper (1–99) for repeats.
  - Weekday chips (≥ 1) for weekly.
  - Day-of-month (1–31) for monthly.
  - Date: for Once it is the date; for repeats it is "starts on". Uses
    `DatePickerDialog`.
  - Time: `TimePicker`, the same M3 components Todo's `DeadlinePickerDialog` uses.
  - Save is disabled while the input is invalid, and an inline error resource appears when
    a one-shot is in the past.
- **Summary formatter** (a pure function with unit tests), built from string and plurals
  resources. Weekday and date names come from `java.time` display names for the current
  locale:
  - once → "Once · Thu, 25 Sep 07:00";
  - day → "Every day at 07:00" / "Every 3 days at 07:00";
  - week → "Every week on Mon, Wed at 07:00" / "Every 2 weeks on …";
  - month → "Monthly on day 15 at 09:00" / "Every 3 months on day 15 …".
- Every string lives in `values/` (English) and `values-vi/`, prefixed `reminders_`.

## 7. Todo adoption

- New `apps/todo/service/schedule.py`, with `async def sync_due_schedule(ctx, task) ->
  None`:
  - When `task.done`, or `due_at is None`, or `due_at <= utc_now()`, it calls
    `ctx.unschedule(f"due:{task.id}")`.
  - Otherwise it calls `ctx.schedule(f"due:{task.id}", type="todo_due",
    params={"todo_id": str(task.id), "title": task.title}, at=task.due_at,
    deliver_late=True)`. A deadline that passes during an outage is still announced when
    the server returns.
  - It is **best-effort**: any exception, including `schedule_limit_reached`, is caught
    and logged with stdlib `logging`, and **never fails the task write**.
- It is called after every successful write: REST create / update, the `todo.add` /
  `todo.update` tools, and `unschedule` after a REST delete. A title change re-upserts, so
  the push shows the current title.
- Delete `apps/todo/service/triggers.py` and the `TRIGGERS` export.
- `apps/todo/tests/test_triggers.py` tests *platform* scanner behaviour through todo's
  trigger:
  - at-most-once under overlapping scans;
  - per-app opt-out;
  - the quota stop;
  - a raising trigger;
  - claim-before-send.

  Those tests move to `server/tests/test_trigger_scan.py` over the `demo` fixture app
  (`server/tests/fixtures/apps/demo`). The fixture gains:
  - `flagged: bool = False` on `DemoThing`;
  - a `TRIGGERS = [demo_flagged]` export that returns one `TriggerEvent(key=f"demo:{id}",
    type="demo_flagged", params={"label": label})` per flagged thing;
  - `notifications = true` in its `app.toml`;
  - a `GET /whoami` route returning `{"app_id": ctx.app_id}`, used by the §4 binding test.

  The trigger-shape test for todo is deleted along with the trigger.
- Android: the `todo_due` type is unchanged (same `todo_id`/`title` params, same deep
  link), so older clients keep working. The strings change from "due soon" to "due now":
  `todo_push_due_title` = "Task due" / "Đến hạn", and `todo_push_due_body` = "“%1$s” is due
  now" / "“%1$s” đã đến hạn".

## 8. Error handling summary

| Situation | Behaviour |
|---|---|
| `ctx.schedule` without app identity | `RuntimeError` (a programming error, surfaces as 500 / `tool_failed`) |
| Bad args, past `at`, bad `repeat` | `AppError("validation_error", 422)`; tools return `invalid_schedule` / `time_in_past` |
| Over cap | `AppError("schedule_limit_reached", 409)`; Todo swallows and logs it |
| Dispatcher: a job raises | Logged `schedule_fire_failed`; the other jobs continue; the loop never dies (guard like `_scheduler_loop`) |
| Dispatcher: push fails | Already claimed, so lost (at-most-once, decision 9) |
| Unknown tz stored somehow | `Repeat.model_validate`/`next_fire` raises → `_fire` catches it, parks the row by setting `next_fire_at = now + 1h` through the same claim guard, and logs `schedule_fire_skipped reason=invalid_repeat`. It is re-logged roughly hourly, a loud signal, not silent loss, and the parked row no longer sits at the head of the sort starving the rest of the page |
| Chat turn with no usable timezone | `reminders.add` returns `timezone_unknown` and writes nothing |

## 9. Testing

Server (pytest, real Mongo; **no monkeypatched `ZoneInfo`**, per the tzdata trap):

- `next_fire`:
  - daily across US DST start, on `America/New_York` 2026-03-08: 07:00 local stays 07:00,
    and UTC moves 12:00→11:00;
  - weekly interval 2 with {Mon, Wed};
  - monthly 31 → Feb 28 in 2027 and Feb 29 in 2028;
  - monthly 15 every 3 months;
  - a `start` in the future;
  - strictly-after behaviour;
  - `Asia/Ho_Chi_Minh`;
  - **DST fall-back**: `America/New_York`, a 01:45 daily repeat, `after=2026-11-01T06:30Z`
    → the result is `> after` in UTC;
  - **nonexistent local time**: a 02:30 daily repeat across 2026-03-08 → one fire, no
    raise.
- `Repeat` validation: weekdays/month_day misuse, a bad time, an unknown tz, and the
  defaults.
- `ctx.schedule`:
  - upsert by key updates in place (one row, new params, new `next_fire_at`);
  - scoping (another user's or another app's key is invisible);
  - the cap on insert, but not on upsert;
  - past `at` → 422;
  - exactly-one rule;
  - `app_id=None` → `RuntimeError`;
  - the deletion fence.
- Binding:
  - a tool receives `ctx.app_id`;
  - a plugin REST route's `Depends(get_app_context)` sees `app_id`;
  - the chat ctx carries `timezone`.
- Dispatcher:
  - a one-shot fires and is deleted;
  - a repeat fires and advances;
  - missed occurrences coalesce into one;
  - a late fire is skipped and advanced;
  - uninstalled, pref-disabled and unknown apps are skipped;
  - two concurrent `_fire` calls on one job → one push;
  - an edit between find and claim makes the stale claim miss, and the next pass pushes the
    **new** params;
  - `deliver_late=True` → a fire hours late is still delivered;
  - **spin guard**: when every claim in a full batch raises, the tick issues a bounded
    number of `find`s and returns;
  - the push carries `high_priority=True` and the `{type, app_id, ...params}` payload;
  - `fcm_enabled=False` → not started;
  - lifespan start/stop.
- Push: `high_priority` adds `android.priority=high`, and the default omits it.
- Prefs (`test_notifications_routes.py`, moved onto `FIXTURE_APPS`): they list installed
  apps with `notifications = true`, and the loader rejects TRIGGERS without the flag.
- Erasure: account deletion removes `scheduled_jobs` rows.
- Reminders (`apps/reminders/tests`):
  - REST CRUD, 404 `reminders_not_found`, and a 422 past `at`;
  - tools add one-shot and repeat, with the `time_in_past` / `invalid_schedule` /
    `timezone_unknown` / cap error dicts;
  - list; delete;
  - an end-to-end dispatcher fire → a `type=reminder` payload with `text`.
- Todo:
  - create / update / done / clear-due / delete keep `due:{id}` in sync;
  - a tool add schedules;
  - a schedule failure does not fail the write;
  - the moved scanner tests stay green on `demo`.

Android (Robolectric/JUnit):
- the summary formatter;
- `RemindersViewModel` (load, create, update, delete, error mapping);
- `RemindersScreen` and `ReminderEditor` state-literal tests (empty, data, error, the
  validation-disabled save);
- `RemindersAppEntry.notification`;
- the Todo push strings;
- `AppEntryConformanceTest` still passes.

Gates:
- the four AGENTS commands;
- `:apps-reminders-ui:testDebugUnitTest`, which also gets **added to the AGENTS.md gate
  line** (CI already runs `testDebugUnitTest` for every module);
- the codegen drift check.

## 10. Follow-ups (named, not built)

- Client-side exact alarms from synced schedules, with server push as backstop (Google
  Calendar / Todoist pattern).
- An `at`-relative lead time for Todo ("30 min before").
- A handler callback for fire-time computation, once a consumer needs it.
- Backfilling schedules for pre-existing todo tasks.
- Traveler timezones (re-anchor a repeat to the device's current zone).

## Review

**Fable, 2026-09-23: SHIP-WITH-FIXES.**

Verified against the code:
- router-level deps are solved first, and `get_app_context` is cached per request, so the
  §4 REST binding holds (FastAPI 0.141.1);
- FCM v1 `android.priority` accepts lowercase `"high"`;
- the monthly `bysetpos` trick gives 31 → Feb 28 / Feb 29 / Mar 31;
- spring-forward keeps 07:00 wall-clock;
- `python-dateutil` is absent from `uv.lock`;
- Beanie creates the indexes at init, so no migration is needed.

| # | Finding | Disposition |
|---|---|---|
| R1 | `rrule.after` is wall-clock in the fall-back hour → returns ≤ `after` → re-fire loop | **Fixed** §2 (strictly-after guard loop) + test |
| R2 | Dispatcher page loop spins when a full batch fails before the claim | **Fixed** §3 (`claimed == 0` exit) + test |
| R3 | `test_notifications_routes.py` breaks and depends on real plugins | **Fixed** §5 (moved onto `FIXTURE_APPS`) |
| R4 | Stale params pushed after a same-time edit | **Fixed** §3 step 2: `updated_at` in the claim guard, so any edit makes a stale claim miss. This covers rule edits too, which reading the pre-image would not + test |
| R5 | `ctx.timezone or "UTC"` is a silent wrong time | **Fixed** §6 (`timezone_unknown`) |
| R6 | Missing tests (fall-back, nonexistent time, spin guard, prefs move) | **Fixed** §9 |
| R7 | Flag: skip-late loses Todo deadlines across an outage | **Adopted**: `deliver_late` flag, Todo passes `True` (§1, §7) |
| R8 | Flag: uninstalled apps' rows advance forever; reinstall resurrects them | **Kept as designed**. Plugin data survives uninstall everywhere, and Todo's derived schedules must too. The cost is one write per occurrence per dormant row (§3 step 4) |
| Nits | Function-local imports; codegen puts `Repeat` in `platform-sdk`; `ReminderList` named model; stamp deletions; demo fixture `flagged` + `/whoami`; `schedule_batch` → constant; drop the stable-id test; AGENTS gate line; keep the shared compose ctx | **All folded in** |
