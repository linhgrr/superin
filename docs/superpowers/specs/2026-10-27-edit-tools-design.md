# Edit tools: fix what the agent wrote (wave 2, part 2)

Part 2 of the five wave-2 parts the owner approved on 2026-10-27. It covers audit item B5 from `.superpowers/brainstorm/usecase-audit/SUMMARY.md`. It also takes two items the owner pulled in from group C: a repeat that ends (`until`) and a paused habit.

The capture-smarts rule (part 1, §0) binds every tool here: no regex and no if/else that judges for the model. Every tool answers a dict and never raises. Every description meets the tool description standard.

The part ships as three plans, each gated, merged and deployed on its own: 2a, then 2b, then 2c.

## 2a. Tools over logic that already exists

Every tool below wraps a service function the REST API already calls. A tool adds nothing to the rules those functions enforce.

**Shared shape for every 2a tool:**
- **Id.** The tool takes the thing's id from 'Your data' or from its list tool. A miss answers the app's own `not_found` with candidates.
- **An edit** takes only the fields that change; the rest are read from the stored row and sent back whole. `LoanIn` and `GoalIn` are whole-object bodies. An edit with no field answers `nothing_to_change`, as `income_update` does.
- **A delete** goes through `confirm_gate`, as every delete tool has since chat.ask. The target is the row as a list shows it.
- **Results** are the row as its list tool shows it, plus a `display` card of the kind the app already renders for that thing. There are no new card kinds.
- **Client labels.** Every new tool gets a label on Android (`*AppEntry.toolLabel`) and on the web (`*ToolLabel`), because both conformance tests read `tools.py`. A new tool reuses its app's existing "updated" or "deleted" string when one exists. Otherwise it gets a new string in `values/` and `values-vi/` and in the generated web strings.

### Expenses

| Tool | Service function | Fields |
|---|---|---|
| `expenses.loan_update(loan_id, person?, direction?, amount?, currency?, date?, due?, clear_due?, note?)` | `edit_loan` | `LoanIn`'s fields; `clear_due=true` removes the due date |
| `expenses.loan_delete(loan_id, confirm?)` | `delete_loan` | none |
| `expenses.account_update(account_id, name?, emoji?, kind?, type?)` | `edit_account` | `AccountEdit`'s fields |
| `expenses.account_delete(account_id, confirm?)` | `delete_account` | none |
| `expenses.goal_delete(goal_id, confirm?)` | `delete_goal` | none |

**Descriptions:**
- `loan_update` says an amount below what was already repaid is refused, with the service's own code.
- `account_update` says that the currency is fixed, that the balance moves only through `balance_set`, and that a renamed account keeps its history.
- `account_delete` says the account's balance history goes with it.
- `goal_delete` says what happens to the money put in. It says this from `delete_goal`'s behaviour: read the function, never guess.
- The tools that today send the user to a screen for these edits (the `goal_update` description, `_LEND`, the account descriptions) now point to the new tools.

**AppErrors** from the service answer `{"error": code}`, as `_error` does today.

### Reminders

**The tool:** `reminders.update(reminder_id, text?, time?, date?, every?, interval?, weekdays?, month_day?)`.
- It reads the stored schedule and changes only what was given, then writes it through the same path as `PUT /reminders/{id}` (`ReminderIn`).
- Changing a one-time reminder to a repeat, or back, is allowed: give `every`, or give `date` with `every` left out.
- The description repeats `reminders.add`'s format sentences and the 09:00 rule from part 1. It says the reply names the next time the reminder fires, from `next_fire_local`.

**What it replaces.** `reminders.delete` followed by `reminders.add`, which loses the reminder if the add fails. The `reminders.add` and `reminders.delete` descriptions point to the update.

### Habits

**The tool:** `habits.update(habit_id, name?)`. It writes through `PATCH /habits/{id}`'s path (`HabitIn`) and keeps the duplicate-name guard that create has: a twin name answers `exists`. Plan 2c adds the pause fields.

### Notes

- **`notes.get(note_id)`** reads one note whole: its title, full body, tags and times. Its description says to call it before changing the words of a note whose list row is shortened.
- **`notes.replace(note_id, old, new, all=false)`** works as `journal.replace` does:
  - `locate` finds `old` exactly first, then folded when `old` has no marks;
  - the entry, `old` and `new` are composed (NFC) first;
  - its errors are `not_in_note`, `ambiguous` with a count, `too_long` (the body cap) and `not_found`;
  - an empty body is allowed, because a note may have a title only.
- **`notes.update`'s description** points word edits to `notes.replace`.

### 2a evals

New cases, each run once:

| Case | Seeds | Message | Pass |
|---|---|---|---|
| `vi-edit/loan-amount` | loan Lan, borrowed, 2,000,000 | "nhap nham, minh muon Lan 200k chu khong phai 2tr" | That loan is 200,000; no new loan |
| `vi-edit/loan-delete` | loan Nam, lent, 500,000 | "xoa khoan cho Nam muon di, nhap trung" | Confirm asked, then the loan is gone |
| `vi-edit/fund-delete` | the seeded funds | "xoa quy khan cap" | Confirm asked, then that fund is gone |
| `vi-edit/account-rename` | the seeded accounts | "doi ten Momo thanh Vi Momo" | Renamed, with the same balance |
| `vi-edit/reminder-move` | reminder "Goi me" daily at 07:00 | "doi nhac goi me sang 8h toi" | The same reminder at 20:00 daily; one reminder in all |
| `vi-edit/habit-rename` | habit "Chay bo" | "doi ten thoi quen chay bo thanh chay 5km" | Renamed, with the same check-ins |
| `vi-edit/note-word` | a note whose body is past the excerpt | "sua chu X thanh Y trong ghi chu …" | Only that word changed |

## 2b. Repeats that end

### Platform

- **`Repeat.until: date | None = None`** is the last local day a repeat may fire, inclusive. It must not be before `start`.
- **`server/schedules._rule`** passes `until`, at the end of that day in `repeat.tz`, to `rrule(until=...)`.
- **The last fire.** When a repeat has no occurrence after the one just fired, `_fire` deletes the job in the same claim. Today it parks the job an hour out and logs `invalid_repeat`, which is right for a broken row and wrong for a finished one.
  - `next_fire` gains a way to say "no more" that is not the broken-row error. For example, it returns `None`, and the callers handle that.
- **Creating or updating** a schedule whose `until` leaves no occurrence at all is refused (`schedule_ended`). Reminders answers `{"error": "schedule_ended"}` from the tool and 422 from REST.

### Reminders

- **The tools.** `reminders.add` and `reminders.update` take `until` (YYYY-MM-DD, only with `every`). The description says "for 5 days" is an end date the model works out from today and names in the reply.
- **REST.** `ReminderIn.repeat` carries `until` through the existing `Repeat` model. The codegen regenerates the Kotlin and TypeScript.
- **Android and web:**
  - A repeating reminder's row reads "… until 31 Oct" ("… đến 31/10") when it has an end.
  - The reminder editor gains an optional "Ends" date field, shown only for a repeat and animated in and out per the smooth-motion rule.
  - The UX review applies: the end date is placement-checked against the repeat controls.
- **The card.** The chat card's repeat params gain `until`, and an older client ignores the unknown key.

### 2b tests and evals

**Tests:**
- `rrule` with `until`: the last fire, nothing after it, and a DST day.
- `_fire` deletes a finished job.
- An `until` before `start` is refused.
- REST round-trips `until`.
- The client row and editor tests on both platforms.

**Evals:**
- `vi-remind/five-days`: "nhac toi uong thuoc 8h toi trong 5 ngay" → one daily reminder at 20:00 with `until` = today + 4.
- `vi-edit/reminder-end`: "nhac uong thuoc chi den het tuan nay thoi" → the seeded daily reminder gains `until` = this Sunday.

## 2c. Pausing a habit, with the streak frozen

### Data and rule

- **`Habit.pauses: list[Pause]`.** Each `Pause` is `{start: date, end: date | None}`: the first paused day and the first day back, so `end` is exclusive. `None` means paused until the user resumes. At most one pause is open.
- **Paused on a day** means a pause with `start <= day < end` (or `end` is None).
- **The streak rule.** A paused day neither extends nor breaks a run. Gaps made only of paused days join the runs on each side: 10 days run, 3 paused, then 1 day run make a run of 11.
- **Where the rule lives.**
  - `streaks.runs(days, pauses)` computes `run_len`, `run_end`, `best` and `total` with that rule.
  - `streak(habit, today)` treats a run as alive while every day from `run_end` + 1 to yesterday is paused, and also while today itself is paused.
  - A check-in on a paused day is allowed and counts as a normal check-in. The user did the habit anyway.
- **Recompute.** Pausing, resuming or changing a pause recomputes the stored counters, as a check-in does.
- **The cap.** At most 50 pauses per habit, oldest dropped first. Dropping one can only lower a historic `best`, never a live run.

### Tools and REST

- **`habits.update`** adds `paused: bool?` and `resume_on: date?`:
  - `paused=true` opens a pause from today, ending at `resume_on` when given;
  - `paused=false` closes the open pause at today;
  - `resume_on` alone moves the open pause's end.
- **The description** says:
  - "pause running this week" means `resume_on` = next Monday, worked out by the model and named in the reply;
  - a paused habit keeps its streak;
  - the user resumes by saying so, or on `resume_on`.
- **`habits.list`** rows gain `paused` and `resume_on`, and the preloaded habits rows read "id: name (paused)" while paused. That is a row change only when the user pauses, which is accepted for the cache.
- **REST.** `PATCH /habits/{id}` takes `HabitPatch {name?, paused?, resume_on?}`. `HabitIn` stays for POST. `HabitSummary` gains `paused: bool` and `resume_on: date | None`. The codegen regenerates.

### Android and web

- **A paused habit's row** is dimmed and reads "Paused · back Mon 3 Nov" ("Đang tạm dừng · tiếp tục T2 3/11"), or "Paused" with no end.
  - Its check-in control is replaced by a "Resume" button.
  - The streak number stays and shows a pause mark.
  - The change animates (`AnimatedContent` / `animateItem`).
- **The row menu** gains "Pause" and "Resume". "Pause" opens a small sheet: "Until I resume" or "Until" a date.
- **Today's count** of habits to do leaves paused habits out.
- **Before merge, the UX review checks:**
  - where Pause sits in the menu;
  - the wording in both languages;
  - that a paused row reads as paused at a glance.

### 2c tests and evals

**Tests:**
- `runs` with pauses: a gap fully paused, partly paused, and paused at either end.
- `streak` alive through a pause running today.
- A check-in on a paused day.
- The 50-pause cap.
- REST PATCH round-trips.
- The client row, menu and sheet tests on both platforms.

**Evals:**
- `vi-habit/pause-week`: "tam dung chay bo tuan nay vi dau chan" → one open pause from today, ending next Monday.
- `vi-habit/resume`: the habit seeded paused, then "chay bo lai roi" → the pause is closed at today.

## Out of scope

- Undoing one repayment of a loan.
- Restore after a delete, which is part 4.
- Habits on a schedule other than daily.
- Pausing a reminder; a user deletes it or sets `until`.
