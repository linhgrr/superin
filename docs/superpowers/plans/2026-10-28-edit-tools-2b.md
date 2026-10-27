# Edit Tools 2b Implementation Plan: repeats that end

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A repeating reminder can end on a day. "For 5 days" and "only until the end of this week" work by chat and in the editor, and a finished repeat leaves the list by itself.

**Architecture:**
- `Repeat` gains `until`, the last local day it may fire, inclusive. `server/schedules._rule` passes it to `rrule(until=...)`.
- `next_fire` answers `None` when no occurrence is left. A broken row is a different case and still raises.
- `upsert` refuses a repeat with no occurrence left (`schedule_ended`, 422).
- `_fire` delivers the last occurrence and deletes the job in the same claim.
- Reminders' tools take `until`; `update` also takes `clear_until`.
- Both clients show the end in the row and the card, and the editor gets an "Ends" row.

**Tech Stack:** Python 3.12, FastAPI, Beanie/Mongo, python-dateutil, pytest; Kotlin/Compose (Android); TypeScript/React (web); openapi-generator codegen.

**Spec:** `docs/superpowers/specs/2026-10-27-edit-tools-design.md` (section 2b)

## Global Constraints

- Tools return dicts and never raise. No regex, word list or if/else in code that judges for the model; the model works out dates such as "for 5 days" from today's date, which the prompt already gives it.
- Tool descriptions are ASCII and meet the tool description standard: when to use, the id source, formats, every outcome, and the miss line.
- Every UI state change animates (`AnimatedVisibility`/`AnimatedContent`/`animate*AsState` on Android, the web's existing motion helpers on the web). UX review on every UI change: placement, hierarchy, copy, standard patterns.
- Wire values use `Locale.ROOT`, as `ReminderDraft.toRepeat` does today.
- Test Mongo: `docker run -d --rm --name superin-edit-mongo -p 27050:27017 --tmpfs /data/db:rw,size=1g mongo:7` (already running in this session), then `SUPERIN_MONGODB_URI=mongodb://localhost:27050 ~/.local/bin/uv.exe run pytest <paths> -q -p no:cacheprovider -W ignore`. Run one pytest at a time.
- Android: `JAVA_HOME` set to JDK 21, Gradle only through `bash tools/local/gradle-locked.sh`. Web: `cd web && npm test -- --run <paths>`, `npx tsc --noEmit`, `npm run lint`.
- Code with `\n` inside strings: use the Edit tool, never a shell heredoc (Git Bash mangles it).
- Commit only your own paths (`git commit <paths>`), never `app-marketing-context.md` and never the untracked `docs/superpowers/plans/2a-task*-report.md`.

## Rulings made while planning

1. **`until` survives an edit unless it is changed.** Fable gate 2a item 5 makes `interval`, `weekdays` and `month_day` come only from the call whenever `every` is given, because the stored values may belong to another kind of repeat. An end day belongs to no kind. So `reminders.update` keeps the stored `until` unless the call gives `until` or `clear_until=true`. This holds even when `every` changes. The cost if wrong: a user who switches daily to weekly keeps their end day, which the reply names.
2. **`clear_until: bool = False`** removes the end, the same shape as `expenses.loan_update`'s `clear_due`. `until` with `clear_until=true` together answers `invalid_schedule` with fields `["clear_until"]`.
3. **`until` only with a repeat.** `until` on a one-time reminder, on `every="once"`, or on `reminders.add` without `every` answers `invalid_schedule` with fields `["until"]`. The model's spec says only with `every`.
4. **Inclusive end-of-day.** `_rule` passes `datetime.combine(until, time.max, tzinfo=ZoneInfo(tz))`. On any DST day the last occurrence on `until` still fires.
5. **`schedule_ended` is a platform code**, as `schedule_limit_reached` is. It goes in the platform code list (`server/errors.py`), in Android `ErrorMessages.kt` with a `superin_error_schedule_ended` string in EN and VI, and in web `platform/errors.ts` with its strings.
   - EN: "That end date leaves no reminder to send."
   - VI: "Ngày kết thúc này không còn lần nhắc nào."
6. **A finished repeat is deleted after its last fire, not kept as "ended".** One-time reminders already leave the list after they fire, and the spec wants the same. The last push is still delivered.
7. **The Ends row sits directly under Start, above Time.** Start and Ends read as one date range. The value reads "Never" ("Không bao giờ") or the date.
   - Tapping it opens the same date picker. The picker's selectable dates start at the draft's start date, and its dismiss slot holds "Never" (clears) beside "Cancel".
   - The row appears only for a repeat, animated in and out the way the stepper rows are (`AnimatedRow`).
   - This is iOS Calendar's "End Repeat: Never / On Date" pattern, folded into the existing field group.
8. **The end in a row or card reads "<repeat> until <date>" ("<repeat> đến <date>").** The date is month and day for the current year ("Oct 31", "31 thg 10"), with the year added for any other year.
   - Android: `android.text.format.DateFormat.getBestDateTimePattern(locale, "MMMd")`, or `"yMMMd"` for another year.
   - Web: `Intl.DateTimeFormat(locale, { month: "short", day: "numeric" })`, with `year: "numeric"` added for another year.
9. **The chat card gets an `until` param** (YYYY-MM-DD) when the repeat has an end. Older clients ignore the unknown key.

## Fable gate, 2026-10-28 (the owner is asleep; Fable stands in): APPROVED WITH CHANGES, all adopted

These override the task text below wherever they differ.

1. **"For 5 days" counts fires, not calendar days from today.** At 21:00, "8h toi trong 5 ngay" first fires tomorrow. The `_REPEAT_FIELDS` clause reads instead:
   > "until (YYYY-MM-DD) is the last day it may fire, inclusive, only with a repeat. 'for 5 days' means 5 fires: the last day is 4 days after the first fire (next_fire_local shows the first); 'until the end of this week' is this Sunday. Work it out from today's date and time and name the last day in the reply;"

   Eval `vi-remind/five-days` passes when `s.reminder_untils == [str(date.fromisoformat(s.reminder_times[0][0][:10]) + timedelta(days=4))]`.
2. **`until < start` answers `fields: ["until"]`.** A model-validator `ValueError` has an empty loc, so declare `until` after `start` and check it in a `@field_validator("until")` that reads `info.data.get("start")`. Tool test: add with `until` before `date` gives `{"error": "invalid_schedule", "fields": ["until"]}`.
3. **Test the delete claim's guard.** In `server/tests/test_schedule_dispatcher.py`:
   - Take a finished daily repeat. Between find and claim, an edit moves `updated_at` forward and sets `until` a week later.
   - `_fire(demo_app, stale, now)` is `False` and sends no push, and the row survives with the new `until`.
   - `fire_due` then fires it and keeps it.

   Also rewrite `_fire`'s `except` comment: "or whose rule has no further occurrence" is no longer true.
4. **`clear_until` in the merge path.** The `changes` comprehension drops `None`, so after it, when `clear_until` is true, set `changes["until"] = None`. Test: a text-only `reminders.update` keeps the stored `until`.
5. **The `_UPDATE` description** adds: "schedule_ended after a changed every means the kept until leaves no day: give a later until or clear_until=true."
6. **The web Ends row** reuses `DateRow`, which already takes `value: null`, `min` and `placeholder`:
   - Pass `value={draft.until}`, `min={draft.date}` and `placeholder={t("reminders_ends_never")}`.
   - Add `onClear?: () => void` to `DateRow`. When it is given, an empty native value calls it instead of being swallowed, so the picker's own Clear acts as "Never". There is no separate button.
   - On Android, the end picker opens on `draft.until ?: draft.date`.
7. **Problem order.** `ENDS_BEFORE_START` (`ends_before_start` on the web) is checked last, after `NO_WEEKDAYS`, on both platforms.

**Notes kept for later:**
- **No `count` in 2b.** If evals show miscounting on irregular rules ("5 lan" on Mon/Wed), a follow-up `count` that the server converts to `until` at add time keeps one stored shape.
- **Ends copy (controller ruling):** the error reads "Pick an end on or after the start day." / "Hãy chọn ngày kết thúc từ ngày bắt đầu trở đi.", an instruction like the other editor errors.
- **Ends row placement.** The Task 7 UX review weighs Start/Time/Ends, which keeps the two existing rows still while Ends slides in, against Start/Ends/Time.
- **A known flake.** `vi-edit/reminder-end` run on a Sunday after 20:00 correctly gets `schedule_ended`.

## File map

| File | Change |
|---|---|
| `server/sdk/schedules.py` | `Repeat.until: date \| None = None`; validator: `until >= start` |
| `server/schedules.py` | `_rule` until; `next_fire -> datetime \| None`; `upsert` raises `schedule_ended`; `_fire` deletes a finished job after the claim |
| `server/errors.py` | `schedule_ended` in the platform codes |
| `server/tests/test_schedule_recurrence.py`, `server/tests/test_schedule_api.py` (or the dispatcher test file that covers `_fire`) | new tests |
| `apps/reminders/service/tools.py` | `until` on add and update, `clear_until` on update, descriptions, card param |
| `apps/reminders/tests/test_reminders.py` | tool and REST tests |
| generated Kotlin (`platform/android/sdk/.../generated/Repeat.kt`) and web (`web/src/generated/api.ts`) | `uv run python tools/codegen/generate.py` |
| `platform/android/sdk/.../ErrorMessages.kt` + strings, `web/src/platform/errors.ts` + strings | `schedule_ended` |
| `apps/reminders/ui/src/main/kotlin/{ReminderDraft,ReminderSummary,ReminderEditor,RemindersChatCard}.kt`, `res/values{,-vi}/strings.xml`, tests | Android |
| `web/src/apps/reminders/{reminderDraft,remindersLogic,ReminderEditorSheet,ReminderCardController,RemindersChatCard}.ts(x)`, web strings source, tests | web |
| `tools/evals/tool_routing.py` | `State.reminder_untils`, two cases |

---

### Task 1: Platform `until`

**Files:** `server/sdk/schedules.py`, `server/schedules.py`, `server/errors.py`, server tests.

**Interfaces produced:**
- `Repeat(..., until: date | None = None)`, where `until < start` is a `ValueError("until must not be before start")`.
- `next_fire(repeat, after) -> datetime | None`, with `None` when the rule has no occurrence after `after`.
- `upsert(...)` raises `AppError("schedule_ended", status_code=422)` when a repeat's `next_fire(repeat, now)` is `None`.

**Steps:**
- [ ] **Write the failing tests first** (in `server/tests/test_schedule_recurrence.py`, beside the existing `next_fire` tests; copy their fixtures and tz style):
  - Daily 08:00 with `start=2026-11-02` and `until=2026-11-04`. `next_fire` after 2026-11-03 09:00 local gives 2026-11-04 08:00, and after 2026-11-04 08:00 gives `None`.
  - DST: `America/New_York`, daily 01:30, `until=2026-11-01` (the fall-back day). The occurrence on 2026-11-01 is returned and nothing after it.
  - Weekly on Monday only, with `start=2026-11-03` (a Tuesday) and `until=2026-11-08`: no occurrence at all, so `next_fire(repeat, start-of-start)` is `None`.
  - `Repeat(until < start)` raises `ValidationError`.
  - `upsert` with a repeat whose `until` has passed raises `AppError` `schedule_ended` 422. Find the existing `upsert` tests (`test_schedule_api.py:85` tests `schedule_limit_reached`) and copy that shape.
  - `_fire` on a job whose repeat has no occurrence after this one delivers the push and deletes the row. A broken row (invalid stored repeat) is still parked an hour out, as today. Find the existing `_fire`/`fire_due` tests with `grep -rn "fire_due\|invalid_repeat" server/tests` and copy their fake push.
- [ ] Run them and see them fail.
- [ ] **Implement:**
  - `Repeat.until` with the validator line, plus a field comment: "the last local day it may fire, inclusive".
  - `_rule`: `if repeat.until is not None: extra["until"] = datetime.combine(repeat.until, time.max, tzinfo=ZoneInfo(repeat.tz))`. Build `extra` so the `week` and `month` branches still add their keys.
  - `next_fire`: return `None` instead of raising when `nxt is None`. Update the docstring: "None when the rule has no occurrence after `after`".
  - `upsert`: compute `next_fire_at` before the write. If it is `None`, `raise AppError("schedule_ended", status_code=422)`.
  - `_fire`: if `upcoming is None`, claim with `collection.find_one_and_delete(guard)` (as the one-time path does), log `schedule_finished` at info with the `log` fields, and continue to deliver. Keep the `except (ValidationError, ValueError)` park for broken rows.
  - `server/errors.py`: add `"schedule_ended"` beside `"schedule_limit_reached"`.
- [ ] Run the tests until they pass, then run the whole `server/tests/test_schedule*.py` and `apps/reminders/tests`.
- [ ] `ruff check` and `ruff format` on the touched files.
- [ ] Commit: `feat(schedules): a repeat can end (until); a finished repeat fires its last time and leaves`.

### Task 2: Reminders tools and REST

**Files:** `apps/reminders/service/tools.py`, `apps/reminders/tests/test_reminders.py`.

**Interfaces consumed:** Task 1's `Repeat.until` and `schedule_ended`.

**Behaviour:**
- `reminders.add(..., until: Date | None = None)`:
  - With `every` unset and `until` given, it answers `{"error": "invalid_schedule", "fields": ["until"]}`.
  - Otherwise it passes `until=until` into `Repeat`.
  - An `AppError` `schedule_ended` answers `{"error": "schedule_ended"}`. The existing `except AppError` re-raises anything but `schedule_limit_reached`; add `schedule_ended` beside it.
- `reminders.update(..., until: Date | None = None, clear_until: bool = False)`:
  - **The "nothing given" check** counts `until` and `clear_until` (`clear_until` given means True).
  - **`until` and `clear_until` together** answer `invalid_schedule` with `["clear_until"]`.
  - **`every == "once"`** with `until` or `clear_until` answers `invalid_schedule` with those field names. A one-time reminder (`stored is None`) with `until` and no `every` answers `invalid_schedule` with `["every"]`, the same as the other repeat fields.
  - **A new `every`** (not once) builds the `Repeat` with `until=until if until is not None else (None if clear_until else stored_until)`, where `stored_until` is `stored.until` when there was a repeat, else `None`. That is ruling 1.
  - **The same repeat without `every`** merges `until` into `changes` when given. `clear_until` sets `"until": None`.
  - **`schedule_ended`** from `save` already comes back as `{"error": exc.code}`.
- **`_card`:** `if repeat.until is not None: params["until"] = repeat.until.isoformat()`.
- **Descriptions.** Edit the shared constants so add and update say the same thing.
  - Add to `_REPEAT_FIELDS`, after the month_day clause: "until (YYYY-MM-DD) is the last day it may fire, inclusive, and only with a repeat: 'for 5 days' from today ends on today + 4 and 'until the end of this week' on this Sunday; work it out from today's date and name that last day in the reply;"
  - `_ADD`: add "schedule_ended means until leaves no day for it to fire: ask for a later end." There is no outcome list today; put it after "Returns next_fire_local so you can confirm it."
  - `_UPDATE`: after the `every once` sentence, add "The stored until stays unless you give until or set clear_until=true (repeat with no end)." Then add `schedule_ended` to the outcome sentences, and add `until`/`clear_until` to the `invalid_schedule` sentence ("until and clear_until only with a repeat, and not together").
  - Keep everything ASCII.
- **REST** needs no code: `ReminderIn.repeat` is `Repeat`. Add a test that POST, then GET, round-trips `until`, and that a PUT with an ended repeat answers 422 `schedule_ended`.

**Steps:**
- [ ] Write the failing tests:
  - add with until (the list row's `repeat.until`, and the card param);
  - add with until and no every;
  - update with an until change on a daily repeat;
  - update `clear_until`;
  - update with every changed, where until is kept;
  - update until plus clear_until;
  - update every=once with until;
  - update to a past until, which is `schedule_ended`;
  - the REST round-trip and the 422.
- [ ] Implement and run `apps/reminders/tests` plus `server/tests/test_plugin_conformance.py`.
- [ ] Ruff, then commit: `feat(reminders): until on reminders.add and reminders.update, clear_until, schedule_ended`.

### Task 3: Codegen and the platform error message

**Files:** generated Kotlin and TS, `ErrorMessages.kt` and its strings, `web/src/platform/errors.ts` and its strings source.

**Steps:**
- [ ] `JAVA_HOME=<JDK21> ~/.local/bin/uv.exe run python tools/codegen/generate.py`. Check that the diff is only `until` on `Repeat` (Kotlin `val until: kotlin.String? = null`, TS `until?: string | null`). Revert any unrelated churn.
- [ ] Add `"schedule_ended" -> UserMessage(R.string.superin_error_schedule_ended)` beside `schedule_limit_reached`, with EN/VI strings (ruling 5). Do the same in web `errors.ts`; find where `superin_error_schedule_limit` is defined and add the new key beside it in both languages, regenerating if that file is generated.
- [ ] Run the error-message tests on both platforms. Find them with `grep -rln "schedule_limit" platform web/src --include=*Test.kt --include=*.test.ts`. If a test lists every platform code, extend it.
- [ ] Commit: `chore(codegen): Repeat.until; schedule_ended message`.

### Task 4: Android

**Files:** `ReminderDraft.kt`, `ReminderSummary.kt`, `ReminderEditor.kt`, `RemindersChatCard.kt`, `res/values/strings.xml`, `res/values-vi/strings.xml`, and their tests in `apps/reminders/ui/src/test/kotlin/`.

**Behaviour:**
- **The draft:**
  - `ReminderDraft.until: LocalDate? = null`.
  - `DraftProblem.ENDS_BEFORE_START`, reported when `kind != ONCE && until != null && until < date`.
  - `toRepeat` sets `until = until?.toString()`. A ONCE draft sends no until.
  - `from()` reads `repeat.until?.let(LocalDate::parse)`.
  - `DraftSaver` stores it as the string or `""`.
- **Summary.** `repeatSummary` gains `until: LocalDate?` (and `today: LocalDate` for the year rule, passed by callers). With an end it returns `getString(R.string.reminders_repeat_until, base, date)`, with the date per ruling 8. `ReminderOut.summary` passes `repeat.until`. The chat card passes `params["until"]`.
- **The editor.** Add an Ends `EditorFieldRow` under Start, inside an `AnimatedVisibility(draft.kind != ONCE)` with expand and shrink plus fade, and the `InsetSeparator` inside it, so a ONCE draft shows exactly today's two rows.
  - Its value is `stringResource(R.string.reminders_ends_never)` or the formatted date.
  - It opens a second picker state (`showEndPicker`).
  - The end picker is `ReminderDatePickerDialog` extended with `minDate: LocalDate?`, which feeds `SelectableDates`, and `onClear: (() -> Unit)?`, which adds a "Never" `TextButton` in the dismiss slot beside Cancel when non-null.
  - Picking a date before start is impossible in the picker. A start date moved past an existing end shows `ENDS_BEFORE_START` through the existing problem line.
- **Strings (EN / VI):**
  - `reminders_field_ends` "Ends" / "Kết thúc"
  - `reminders_ends_never` "Never" / "Không bao giờ"
  - `reminders_repeat_until` "%1$s until %2$s" / "%1$s đến %2$s"
  - `reminders_error_ends_before_start` "The end is before the start" / "Ngày kết thúc trước ngày bắt đầu"

**Steps:**
- [ ] Write the failing tests:
  - `ReminderDraftTest`: until round-trips through `toInput` and `from`; ONCE drops it; `ENDS_BEFORE_START`.
  - `ReminderSummaryTest`: until in the current year and in another year, EN and VI.
  - `ReminderEditorTest`: the Ends row is hidden for Once and shown for Daily; tapping it and then Never clears it.
  - `RemindersChatCardTest`: the until param is shown.
- [ ] Implement; use the kta-compose-developer conventions already in the file (`AnimatedRow`, `SwapText`, `InsetGroup`).
- [ ] Run `bash tools/local/gradle-locked.sh :apps:reminders:ui:testDebugUnitTest :apps:reminders:ui:ktlintCheck` (check the module path in `settings.gradle.kts`). Also run the app conformance test.
- [ ] Commit: `feat(reminders/android): an end day for a repeat`.

### Task 5: Web

**Files:** `web/src/apps/reminders/{reminderDraft.ts,remindersLogic.ts,ReminderEditorSheet.tsx,ReminderCardController.ts,RemindersChatCard.tsx}`, their tests, and the web strings source.

**Behaviour:** the same as Task 4, in the web's idiom.
- The draft has `until: string | null` and the same problem code.
- `repeatSummary` takes `until` and `today` and uses `Intl.DateTimeFormat` per ruling 8.
- The editor sheet gets an Ends row under Start, shown for a repeat with the sheet's existing transition helper, opening a native `<input type="date" min={start}>` plus a "Never" button.
- The card parses `until` from params.
- Strings use the same keys and texts as Android, in the web strings source both languages read.

**Steps:**
- [ ] Write the failing tests in `reminderDraft.test.ts`, `remindersLogic.test.ts` and `ReminderCardController.test.ts`. Implement, then run `npm test -- --run src/apps/reminders src/platform`, `npx tsc --noEmit` and `npm run lint`.
- [ ] Commit: `feat(reminders/web): an end day for a repeat`.

### Task 6: Evals

**Files:** `tools/evals/tool_routing.py`.

- **`State.reminder_untils: list[str | None]`**, one entry per reminder in `reminder_times`' order: the stored `repeat.until`, or `None`. Read it beside `reminder_times`.
- **A helper `_this_sunday()`:** `_today() + timedelta(days=6 - _today().weekday())`.
- **The cases:**
  - `vi-remind/five-days`, with the reminders app installed and nothing seeded: "nhac toi uong thuoc 8h toi trong 5 ngay". It must call `reminders.add` and must not call `todo.add`. It passes when `[(at[-5:], every) for at, every in s.reminder_times] == [("20:00", "day")]` and `s.reminder_untils == [str(_today() + timedelta(days=4))]`.
  - `vi-edit/reminder-end`, seeded with `reminders=(("Uống thuốc", "20:00"),)`: "nhac uong thuoc chi den het tuan nay thoi". It must call `reminders.update` and must not call `reminders.delete` or `reminders.add`. It passes when `s.reminder_untils == [str(_this_sunday())]` and one reminder remains.
- **Run** both, plus `vi-edit/reminder-move`, `vi-route/*` and `vi-time/*`, with `--runs 1 --mongo mongodb://localhost:27050 --only ...`. Fix descriptions for real failures.
- **Commit:** `test(evals): repeats that end`.

### Task 7: Review, gate, release

- [ ] Run a whole-branch review subagent (most capable model), then fix what is real.
- [ ] UX review of the Ends row and the summary line on both platforms. Render the Android editor previews or run the screenshot tests, and render the web sheet in the preview browser.
- [ ] Run `bash tools/local/gate.sh` (python, android, web) with the emulator closed.
- [ ] Merge `--no-ff` into master from `C:/dev/superin`, run `bash tools/local/deploy-server.sh --skip-gate` unsandboxed, push, and check Vercel.
