# Edit Tools 2c Implementation Plan: pausing a habit, with the streak frozen

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A user can pause a habit, by chat or from the habit's sheet, for a while or until they resume. Paused days neither extend nor break the streak, and the habits screen shows the habit as paused at a glance.

**Architecture:**
- `Habit.pauses` holds `Pause{start, end}` ranges. `streaks.runs()` and `streak()` take the pauses into account, and every pause change recomputes the stored counters, as a check-in does.
- `habits.update` and `PATCH /habits/{id}` take `paused` and `resume_on`. `HabitSummary` gains `paused`, `resume_on` and `week_paused`.
- Both clients dim a paused row, swap its check-in control for Resume, and offer Pause/Resume in the habit sheet, with a small sheet to pick an end.

**Tech Stack:** Python 3.12, FastAPI, Beanie/Mongo, pytest; Kotlin/Compose; TypeScript/React; openapi-generator codegen.

**Spec:** `docs/superpowers/specs/2026-10-27-edit-tools-design.md` (section 2c)

## Global Constraints

- Tools return dicts and never raise. No regex, word list or if/else in code that judges for the model; the model works out `resume_on` ("this week" means next Monday) from today's date and names it in the reply.
- Tool descriptions are ASCII and meet the tool description standard: when to use, the id source, formats, every outcome, and the miss line.
- Every UI state change animates (`AnimatedContent`/`AnimatedVisibility`/`animate*AsState`/`animateItem` on Android, the web's motion helpers). UX review on every UI change.
- REST carries no zone: the client sends `today` (the existing `_client_today` dependency). Tools use the user's zone (`_today(ctx)`).
- Test Mongo `mongodb://localhost:27050` (one pytest at a time). Android through `bash /c/dev/gradle-locked.sh` with `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp"`. Codegen through `JAVA_HOME="/c/Program Files/Amazon Corretto/jdk21.0.2_13" ~/.local/bin/uv.exe run python tools/codegen/generate.py`; revert `tokens.css` line-ending churn.
- Commit only your own paths. Never commit `app-marketing-context.md` or `docs/superpowers/plans/2a-task*-report.md`. Edit code with the Edit tool.

## Rulings made while planning

1. **What "paused on a day" means.** A pause `{start, end}` covers `start <= day < end`, and `end=None` means open. The current pause is the one covering today, or the one starting later than today. `paused=true` only ever starts today, so in practice the current pause is the one covering today.
2. **The streak rule.** `runs(days, pauses)` joins two check-in days when every day strictly between them is paused. The run's length counts check-in days only, so 10 days, 3 paused, then 1 day makes 11.
   - `streak(habit, today)` is `run_len` when every day from `run_end + 1` through `today - 1` is paused (an empty range included, which is today's rule). Otherwise it is 0.
   - Today never kills a run, paused or not.
   - Pausing today does not revive a run that an unpaused, unchecked yesterday already broke. The spec's "also while today itself is paused" is read as already covered by "today never kills a run". Reviving a broken streak through a pause would let a user rewrite their history.
3. **The stored counters** stay the fast path: `run_len`, `run_end`, `best` and `total` are written by `_recompute(ctx, habit)`, which now passes `habit.pauses`. `streak()` needs the pauses, which are on the habit row already loaded.
4. **What the tool and REST operations do:**
   - **`paused=true`** with no current pause appends `Pause(start=today, end=resume_on)`. With a current pause, it sets that pause's `end` to `resume_on` (None when it is not given). So "pause it until I say" after a dated pause makes it open again.
   - **`paused=false`** with a current pause sets its `end=today`, and today counts as active again. A pause that started today is removed instead, since it would be empty. With no current pause, it answers `not_paused`.
   - **`resume_on` alone** moves the current pause's `end`. With no current pause, it answers `not_paused`.
   - **`resume_on` must be after today.** Otherwise it answers `invalid_resume_on`, and resuming today is `paused=false`.
   - **`paused=false` and `resume_on` together** answer `invalid_resume_on`.
   - **`name`** works together with any of these.
   - **An empty call** answers `nothing_to_change`, as today.
5. **The cap.** At most 50 pauses: on an append past 50, the oldest pause is dropped first. Pauses whose `end` lies before the oldest check-in are not pruned. Keep it simple.
6. **`week_paused` is shown in the week dots.** `HabitSummary.week_paused: list[bool]` sits aligned with `week`, and a paused day is drawn as a dash, not an empty dot. Without it, a user sees three empty dots and a living streak and wonders why. The cost is one field and one dot style per client.
7. **Card events.** `habits.update` answers the card event `paused` or `resumed` when the pause state changed, and `renamed` when only the name did. Both clients add a `when` branch with these strings:
   - `paused`: "Paused" / "Đã tạm dừng"
   - `resumed`: "Resumed" / "Đã tiếp tục"
8. **The preload row** reads `id: name (paused)` while paused. `habits_context` computes today from `ctx.timezone`. With no zone, it never marks a row.
9. **UI placement:**
   - **The habit sheet** (Rename and Delete live there today) gains Pause or Resume as the first action, above Rename. Pausing is the less destructive cousin of Delete, and a user reaching for Delete should see it first.
   - **The pause sheet** offers two choices, "Until I resume" ("Đến khi tôi tiếp tục") and "Until a date…" ("Đến ngày…"). The date picker allows only days from tomorrow on.
   - **The paused row** is dimmed to 60% alpha, with an animated transition, and its subtitle reads "Paused · back Mon, Nov 3" or "Paused" ("Đang tạm dừng · tiếp tục T2, 3/11"). The date uses the locale's weekday-short plus month-day best pattern.
   - **The check-in control** is replaced by a "Resume" text button through `AnimatedContent`. The streak number stays, with a small pause glyph before it.
   - **Today's count line** ("x of y done today") leaves paused habits out of both x and y.

## Fable gate, 2026-10-28 (the owner is asleep; Fable stands in): APPROVED WITH CHANGES, all adopted

These override the task text below wherever they differ. Prior art (Duolingo's freeze, Apple's Pause Rings, Habitica's Inn, Loop's skip) agrees with ruling 2: a pause never revives a broken run, and paused days get their own glyph.

1. **No 366-day cap.** `runs()` merges `pauses` once into sorted, disjoint intervals: sort by start and coalesce overlaps, with `end=None` absorbing everything after it.
   - A gap `(prev, cur)` joins when one merged interval has `start <= prev + 1` and `end is None or end >= cur`.
   - `streak()` applies the same test to `[run_end + 1, today - 1]`.
   - `paused_on` and `week_paused` read the merged list.
2. **`paused=false` deletes the pause when `start >= today`,** not only when `start == today`. The `_client_today` skew of up to a day can store a pause that starts tomorrow, and setting `end=today` would put its end before its start.
3. **The row's seven dots stay, and stay toggleable,** because a check-in on a paused day counts. They are the check-in control on the screen.
   - A dot takes the first of these that applies: checked, then the paused dash, then the today ring.
   - A paused, unchecked dot's content description adds "paused" ("tạm dừng").
   - The streak line becomes `[pause glyph] 12-day streak … Resume`, with Resume as a trailing text button through `AnimatedContent`.
4. **The sheet.** A full-width button sits above the Delete/Rename row: a `FilledTonalButton` "Pause" while active, a filled "Resume" while paused. The paused subtitle ("Paused · back Mon, Nov 3") sits under the title and cross-fades. The web uses the same layout with its own button classes.
5. **`_card` adds `week_paused`,** a 7-bit string aligned with `week`. Both card parsers treat a missing value as all-false.
6. **Tool copy:**
   - `habits_tool_update` becomes "Updated a habit" / "Đã cập nhật thói quen".
   - `_RENAME` reads "To rename, pause or resume a habit the user already tracks use habits.update with its id."
   - `habits.delete`'s description adds "If the user wants a break for a while, use habits.update with paused=true instead: it keeps the streak."
   - `habits.update`'s description starts "Rename, pause or resume..." and states "paused=true on an already paused habit without resume_on makes it open-ended".
7. **The preload mark carries the date:** `"{id}: {name} (paused until YYYY-MM-DD)"`, or `(paused)` with no end.
8. **The count line hides when every habit is paused** (`AnimatedVisibility` or `AnimatedRow`). It never reads "0 of 0 done today".
9. **Compatibility is tested explicitly.** A PATCH whose body is only `{"name": "x"}` still renames, because older store builds send `HabitIn`, so `HabitPatch.name` stays optional. `HabitsApi.rename` switches to `HabitPatch`.
10. **Tests to add:**
    - a pause ending today does not cover today;
    - the resume day is a normal day, so leaving it unchecked kills the run the day after;
    - a checked-in paused day draws as checked, not as a dash;
    - `resume_on` alone with no pause answers `not_paused`;
    - the card's `week_paused`;
    - the conformance pair for the relabelled tool;
    - change 2's skew case.

**Notes kept for later:**
- **Ponytail in `set_pause`:** a read, then a `$set` of the list, so two racing pause edits lose one. It is the same class of race as `_recompute`'s, and the agent now runs write tools one at a time.
- **A Resume action on the `paused` chat card** is a follow-up.
- **The 12-week grid hatching paused days** (`HabitStats.paused_days`) is a follow-up.
- **One more eval case, in Task 5:** `vi-habit/break-not-delete`, "toi nghi chay bo mot thoi gian", must call `habits.update` with `paused=true` and never `habits.delete`.

## File map

| File | Change |
|---|---|
| `apps/habits/service/models.py` | `Pause`, `Habit.pauses`, `HabitPatch`, `HabitSummary.paused/resume_on/week_paused` |
| `apps/habits/service/streaks.py` | `paused_on`, `current_pause`, `runs(days, pauses)`, `streak`, `summaries`, `_recompute`, `set_pause` |
| `apps/habits/service/api.py` | PATCH takes `HabitPatch` |
| `apps/habits/service/tools.py` | `habits.update` gains `paused`, `resume_on`; descriptions; card events |
| `apps/habits/service/context.py` | `(paused)` mark |
| `apps/habits/tests/*` | tests |
| codegen output | `HabitPatch`, `HabitSummary` |
| `apps/habits/ui/src/main/kotlin/*`, its res and tests | Android |
| `web/src/apps/habits/*` and tests | web |
| `tools/evals/tool_routing.py` | `Case.paused`, `State.habit_pauses`, two cases |

---

### Task 1: The pause rule and its storage

**Files:** `models.py`, `streaks.py`, and a new `apps/habits/tests/test_habits_pause.py` (pure functions, plus the recompute against Mongo).

**Interfaces produced:**
- `class Pause(BaseModel): start: date; end: date | None = None`
- `Habit.pauses: list[Pause] = []`
- `PAUSES_CAP = 50`
- `paused_on(pauses, day) -> bool`
- `current_pause(pauses, today) -> Pause | None`
- `runs(days, pauses=()) -> Runs`
- `streak(habit, today) -> int`
- `async set_pause(ctx, habit, today, paused: bool | None, resume_on: date | None) -> Habit | dict`, which returns an error dict `{"error": code}` for `not_paused` or `invalid_resume_on`
- `_recompute` uses `habit.pauses`

**Steps:**
- [ ] **Write the failing tests:**
  - `runs`:
    - with no pauses, as before;
    - a gap fully paused joins the runs (10, 3 paused, 1 gives 11);
    - a gap partly paused does not;
    - a pause at either end of the history changes nothing;
    - `best` counts the joined run.
  - `streak`:
    - alive through a pause that covers yesterday and today;
    - alive when the pause ended yesterday and today is unchecked;
    - dead when an unpaused day lies between `run_end` and yesterday;
    - pausing today does not revive yesterday's break (ruling 2).
  - A check-in on a paused day counts.
  - `set_pause`, every row of ruling 4.
  - The 50-pause cap drops the oldest.
  - The recompute after a pause change rewrites the counters.
- [ ] **Implement.** `runs` iterates pairwise as today. The join test is `all(paused_on(pauses, prev + timedelta(days=k)) for k in range(1, (cur - prev).days))`. That is bounded by the gap length, so cap the walk: a gap longer than 366 days is never joined, documented as a ponytail. `set_pause` writes `pauses` with `to_mongo` through `ctx.repo(Habit).update` and then calls `_recompute`.
- [ ] Run the habits tests and ruff, then commit `feat(habits): pausing freezes the streak (wave 2 part 2c)`.

### Task 2: Summary, REST, tool and preload

**Files:** `models.py`, `streaks.py` (summaries), `api.py`, `tools.py`, `context.py`, and the tests.

**Behaviour:**
- **`HabitSummary` gains** `paused: bool` (today is paused), `resume_on: date | None` (the current pause's `end`) and `week_paused: list[bool]` (aligned with `week`).
- **`HabitPatch(BaseModel)`** has `name: HabitName | None = None`, `paused: bool | None = None` and `resume_on: date | None = None`. PATCH applies the name, then `set_pause`. A dict error from `set_pause` becomes `AppError(f"habits_{code}", 422)`, and an empty body is `habits_nothing_to_change` 422.
  - Add `habits_not_paused`, `habits_invalid_resume_on` and `habits_nothing_to_change` to the client message maps (Android `HABITS_MESSAGES` or its equivalent, web likewise), because `tools/lint/check_isolation.py` checks every raised code has a string. That happens in Tasks 3 and 4: list the strings here so those tasks add them.
- **`habits.update(habit_id, name?, paused?, resume_on?)`:**
  - **Description additions:**
    - "paused=true pauses the habit from today: on paused days the streak neither grows nor breaks, and check-ins still count. resume_on (YYYY-MM-DD, after today) is the first day back: 'pause running this week' means next Monday; work it out from today's date and name it in the reply. Without resume_on it stays paused until the user resumes."
    - "paused=false resumes today."
    - "resume_on alone moves the day back."
    - "not_paused means the habit is not paused."
    - "invalid_resume_on means resume_on is not after today, or came with paused=false."
  - **Card event:** `paused` or `resumed` when the pause state changed, `renamed` when only the name did.
- **`habits.list`** rows carry the new summary fields. Its description mentions `paused` and `resume_on`.
- **`habits_context`** marks a paused row `"{id}: {name} (paused)"`. The columns string becomes `"id: name"`, unchanged, and the docstring notes the mark.

**Steps:**
- [ ] **Write the failing tests:**
  - REST PATCH round-trips: pause, pause with `resume_on`, resume, `not_paused`, `invalid_resume_on`, a name with paused, an empty body;
  - the tool, the same set plus the card events;
  - the summary fields;
  - the preload mark;
  - the conformance test.
- [ ] Implement, run `apps/habits/tests` and `server/tests/test_plugin_conformance.py`, then ruff.
- [ ] Regenerate codegen and check that the diff is only `HabitPatch` and the summary fields. Fix the clients' compile breaks only as far as needed to compile, because the generated `HabitIn` may no longer be the PATCH body.
- [ ] Commit `feat(habits): habits.update and PATCH pause and resume`.

### Task 3: Android

**Files:** `apps/habits/ui/src/main/kotlin/{HabitsScreen,HabitSheet,HabitWeek,HabitsViewModel,HabitsApi,HabitsChatCard,HabitsAppEntry}.kt`, a new `PauseSheet.kt` if it reads better, res `values` and `values-vi`, and the tests.

**Behaviour:** rulings 6, 7 and 9.
- `HabitsApi.patch(id, HabitPatch)`, and the ViewModel gains `pause(id, resumeOn: LocalDate?)` and `resume(id)`.
- **The row:**
  - it is dimmed with an animated alpha;
  - its subtitle cross-fades;
  - the check-in becomes a Resume button through `AnimatedContent`;
  - a pause glyph sits before the streak;
  - week dots draw `week_paused` days as a short dash.
- **The sheet:** Pause or Resume as the first action, opening the pause sheet (two rows, the second opening a `DatePicker` limited to tomorrow onward).
- **The count line** excludes paused habits.
- **The chat card** handles the `paused` and `resumed` events.
- **Strings (EN / VI):**
  - "Pause" / "Tạm dừng"
  - "Resume" / "Tiếp tục"
  - "Paused" / "Đang tạm dừng"
  - "Paused · back %1$s" / "Đang tạm dừng · tiếp tục %1$s"
  - "Until I resume" / "Đến khi tôi tiếp tục"
  - "Until a date…" / "Đến ngày…"
  - the card events "Paused" / "Đã tạm dừng" and "Resumed" / "Đã tiếp tục"
  - the error messages for `habits_not_paused` ("This habit isn't paused." / "Thói quen này không tạm dừng."), `habits_invalid_resume_on` ("Pick a day after today." / "Hãy chọn một ngày sau hôm nay.") and `habits_nothing_to_change` ("Nothing to change." / "Không có gì để thay đổi.")

**Steps:**
- [ ] Write the failing tests:
  - the ViewModel pause/resume calls the API and updates the row;
  - the screen shows "Paused · back …" and Resume, and hides the check-in;
  - the count excludes the paused habit;
  - the sheet shows Pause first and Resume when paused;
  - the pause sheet's two choices;
  - the card events;
  - paused dots.
- [ ] Implement, run `:apps-habits-ui:testDebugUnitTest` and `ktlintCheck`, plus the `:app` `AppEntryConformanceTest`. Regenerate the web strings.
- [ ] Commit `feat(habits/android): pause and resume`.

### Task 4: Web

**Files:** `web/src/apps/habits/*` and its tests.

**Behaviour:** the same as Task 3, in the web's idiom. The pause sheet's date row uses `DateRow` with `min` set to tomorrow. Error codes go in the web habits message map. The Resume button and the dimming animate with the existing motion helpers.

**Steps:**
- [ ] Write the failing tests in `habitsLogic.test.ts`, `HabitsController.test.ts` and `HabitCardController.test.ts`. Implement, then run `npx vitest run src/apps/habits src/platform`, `npx tsc --noEmit` and `npm run lint`.
- [ ] Commit `feat(habits/web): pause and resume`.

### Task 5: Evals

**Files:** `tools/evals/tool_routing.py`.

- **`Case.paused: tuple[str, ...]`** lists habit names seeded with an open pause from yesterday.
- **`State.habit_pauses: list[list[tuple[str, str | None]]]`** gives, per habit in `habits`' order, its pauses as `(start, end)` ISO strings.
- **A helper `_next_monday()`:** `_today() + timedelta(days=7 - _today().weekday())`.
- **The cases:**
  - `vi-habit/pause-week`, seeded with habits `("Chạy bộ",)` and streaks `(("Chạy bộ", 3, False),)`: "tam dung chay bo tuan nay vi dau chan". It must call `habits.update` and must not call `habits.delete`. It passes when `s.habit_pauses == [[(str(_today()), str(_next_monday()))]]`.
  - `vi-habit/resume`, seeded with habits `("Chạy bộ",)` and paused `("Chạy bộ",)`: "chay bo lai roi". It must call `habits.update` and must not call `habits.check_in` alone. It passes when the pause's end is today, `[[(str(_today() - timedelta(days=1)), str(_today()))]]`. A model that resumes and also checks in passes as well, if the check-in is today; accept that.
- **Run** both, plus `vi-edit/habit-rename`, `vi-habit/twin` and `vi-confirm/habit-typed-no`, with `--runs 1`. Fix descriptions for real failures.
- **Commit:** `test(evals): pause and resume a habit`.

### Task 6: Review, gate, release

- [ ] Run a whole-branch review subagent, then fix what is real.
- [ ] UX review on both platforms: the row, the sheet order, the pause sheet, and the copy in both languages.
- [ ] Run `bash tools/local/gate.sh` with the emulator closed.
- [ ] Merge `--no-ff` into master from `C:/dev/superin`, run `bash tools/local/deploy-server.sh --skip-gate` unsandboxed, push, and check Vercel.
