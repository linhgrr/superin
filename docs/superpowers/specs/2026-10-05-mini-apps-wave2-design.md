# Mini-apps wave 2 — Expenses, Habits, Shopping list, Journal — Design

**Status:** approved on 2026-10-05.
- The owner approved in chat: the build order, the premium flags and the shipping rules
  from the handoff, the screen layouts (picked from mockups), the shared conventions,
  and the Expenses section.
- The owner then delegated every remaining approval to a Fable consult ("giờ cứ làm đi,
  không cần hỏi tớ, cái nào cần xin ý kiến thì hỏi fable").
- Fable reviewed the whole spec. Its fixes and rulings are in §7.

**Goal:** add four mini-apps to the Store, each driven from chat and usable on its own
screen. The Play pitch is "Delete those apps. Just text one.", and the v3 store mocks
(`.superpowers/screens/play-v3/`) already show these apps.

**Settled (do not reopen):**
- Build and ship order: **Expenses → Habits → Shopping list → Journal**. One app is one
  plan, one branch and one push to master (which auto-deploys the server). No Play upload
  or release tag until the owner says so.
- Premium: Expenses and Journal are `premium = true`. Habits and Shopping are free.
- No user-facing text names a number of apps. No calendar features or claims.
- Screen richness is **rich**. Layouts chosen from mockups: Expenses A (category bars),
  Habits A (habit cards + detail sheet), Shopping B (grouped by aisle), Journal B (mood
  trend line).
- Habits: a check-in takes the habit's id; something new is created with `habits.create` first, which returns the id. *(Amended 2026-10-23, tool contract v2 §3.1: a check-in by name used to create the habit.)*
- Expenses: when the message names no currency, the agent never guesses. Amended 2026-10-21, after a log needed three rounds of questions:
  - The server uses the currency that all of the user's last 20 expenses are in.
  - When those mix currencies, or when there are none yet, the agent **asks**. It asks an open question that names the options, never a yes/no one, so that the answer itself names the currency.
- Journal: the entry text is the user's own words, as the description instructs; no server check compares it with the message. *(Amended 2026-10-23, tool contract v2 §3.4.)*

## 1. Shared conventions (all four apps)

### 1.1 Identity

| id | name | emoji | Material symbol | accent | premium |
|---|---|---|---|---|---|
| `expenses` | Expenses | 💸 | `account_balance_wallet` | Secondary | yes |
| `habits` | Habits | 🔥 | `local_fire_department` | Tertiary | no |
| `shopping` | Shopping | 🛒 | `shopping_cart` | Primary | no |
| `journal` | Journal | 📔 | `auto_stories` | Secondary | yes |

Accents and symbols match the mocks (slide 2). Each app is stamped with
`uv run python tools/new_app.py --app-id <id> --name <Name> --icon <emoji> [--premium]`.
The README §"Thêm một app con (plugin) mới" steps follow: codegen, delete the
hand-written DTOs, write the store description, and add the icon to `PLUGIN_ICONS`. Any
extra glyph an app needs (category, aisle, mood) is another `PLUGIN_ICONS` entry under the
app's own `res/drawable/<id>_ic_*.xml`. The script is not changed.

### 1.2 The user's local date

Expenses, Habits and Journal key data by a **local calendar date**, never a UTC instant.

- **Tools** compute "today" as `datetime.now(ZoneInfo(ctx.timezone)).date()`. Every
  date-keyed tool also takes an optional `day`/`spent_on: date`, so "yesterday" works. The
  model already sees the local date in its system prompt. If `ctx.timezone is None` and
  the call needs the default date, the tool returns `{"error": "timezone_unknown"}`, the
  same as Reminders. A call that passes the date explicitly does not need the zone.
- **No future dates from tools.** A date a tool writes may not be later than the user's local today (or UTC today + 1 day when the zone is unknown, which covers UTC+14). The tool returns `{"error": "future_date"}`. REST trusts the client, whose date pickers forbid future dates.
- **REST** carries no timezone (`get_app_context` has none). The client sends its local
  date explicitly, either as a `day` field in the body or as a `today` query parameter.
  The server checks that a client `today` is within ±1 day of the server's UTC date, which
  covers UTC−12…UTC+14. Otherwise it rejects with `<id>_bad_day` (422).
- Stored as a pydantic `date`. Beanie writes midnight UTC, and Mongo range queries go
  through Beanie expressions, so the encoder converts both sides.
- **Mongo in prod is 4.4.** No `$dateTrunc`, `$setWindowFields` or other 5.0+ operators.
  Month ranges are `day >= first_of_month and day < first_of_next_month`.

### 1.3 Chat cards

- A tool adds `display = {"app_id", "title", "params"}`. `params` holds the app's own
  keys: ids, enum codes, ISO dates, and numbers as strings. There are at most 10 keys of
  at most 200 characters each (`ChatCard`). `title` is the user's own data, never backend
  prose. The event is a code that the client words (`logged`, `updated`, `checked_in`,
  `added`, `saved`). A card's params are display data, never the source of a write: a card that deletes keeps what DELETE returned and sends that back on Undo.
- Every card is an `ActionCard` from `:platform-sdk`. Its per-card ViewModel is keyed by
  `ChatCard.id`, falling back to `<item id>:<event>` for a null id, as Todo does.
- A card whose params do not parse falls back to `DefaultChatCard`, as Todo does.
- "Open" or "Edit" lands on the app screen at the card's item. This goes through
  `AppEntry.Content(platform, params)` with the same keys.

### 1.4 Tools, REST, errors

- Tool names are `<id>.<verb>`, and descriptions are English literals. List tools are
  `read_only=True`, capped at 50 rows, and return local dates. A result that can carry
  long user text returns a 200-character excerpt, the same as Notes `EXCERPT_CHARS`. Descriptions are ASCII-only (`server/tests/test_plugin_conformance.py`): write symbols as words, e.g. "dollar sign means USD", "the dong sign or a trailing d on a Vietnamese amount means VND; a trailing k means thousand, not a currency".
- Tools that act on an existing thing take an id, never a name (tool contract v2, 2026-10-23). A bad id, whether
  malformed, missing or another user's, returns `not_found(entity, candidates)` from `server.sdk`: every row for a
  small entity, the newest for a large one, with `total`. A create whose twin would be harmful returns
  `exists(entity, row)`. Neither raises: a raise becomes `tool_failed`, which the model cannot act on. Dispatch
  reports any returned `error` as a failed call, with no Activity row, and both chat traces fold a miss the same tool
  corrects into the row that worked (tool contract v2 §1.2, §1.3).
- **A tool never takes from memory or locale a fact the user did not type (owner's rule, 2026-10-23).** The model picks Expenses' currency: when the user named it anywhere in the conversation, or when the conversation or the amount leaves no doubt. Otherwise it leaves `currency` out and the tool answers `{"error": "ask_currency", "used": [...]}` with the currencies in recent use, and the model asks. The server never reads the user's text. (Superseded 2026-10-23: the `<field>_evidence` check against `ctx.user_message` looped on "xác nhận".) A description alone did not hold on day one (the model logged VND from memory), hence the `ask_currency` answer.
- REST routes live under `/v1/apps/<id>` (mounted by the platform, gated on install and
  entitlement) and take `Depends(get_app_context)`. Errors are `AppError("<id>_…")`, each
  with a string resource of the same name in the plugin's `values/` and `values-vi/`, and
  each passed to `toUserMessage(pluginMessages)`.
- Unbounded per-user growth is capped where a list is returned unpaginated, and the cap
  is marked `ponytail:` with its upgrade path.
- **Restore** (the Undo of a delete; Expenses, Shopping and Journal) is a single shape,
  the same one as Reminders: `POST /<plural>/{id}/restore`. The body is the full row. The
  handler calls `ctx.repo(M).restore(id, **fields)`.
  - `DELETE /<plural>/{id}` answers **200 with the deleted row** (`<X>Out`) wherever the app offers Undo; `ScopedRepo.delete` returns the deleted document (`find_one_and_delete`), None where it used to return False. That row is the only body a client may send to `restore` — never a chat card's params, a list row loaded earlier, or any snapshot: the user may have edited the item since (Expenses, 2026-10-05: a card restored $14 over an edit to $20). A DELETE with no Undo (Habits' `DELETE /habits/{id}`) stays 204.
  - `ScopedRepo.delete` records an **id-only** marker,
    `deleted_ids{user_id, collection, doc_id, expires_at}`, kept for 30 days and swept on
    account deletion.
  - `ScopedRepo.restore` re-creates the document under its id only by atomically claiming
    that marker.
  - Every other case answers the same 404 `<id>_not_found`: never existed, another user's
    id, the caller's own live row, already restored, or past 30 days.

  A client can therefore never choose an `_id`. `_id` is collection-global, and an
  unscoped "insert under this id" would confirm other users' ids and could squat ids not
  yet minted (security review of 27ea408, Fable ruling in §7).

  There is no soft delete: the marker holds no content. There is no deferred delete. Undo
  works for 30 days, and no list ever shows deleted rows.

### 1.5 Strings and Store

All user text is in EN `values/` and VI `values-vi/`, prefixed `<id>_`. That includes
`<id>_store_description`, abilities, prompts (at least one fill-the-composer prompt and
one `sendNow`), data-use lines, `toolLabel` for every tool, event strings and error
strings. Card copy follows the mocks word for word in EN.

### 1.6 Shared UI added to `:platform-sdk`

- **`MonthSwitcher(month: YearMonth, onPrevious, onNext, canGoNext: Boolean)`**: a "‹
  October 2026 ›" row. The label is `DateTimeFormatter.ofPattern("LLLL yyyy", locale)`.
  Previous and next are icon buttons with SDK content-description strings
  (`superin_month_previous` / `superin_month_next`). Expenses and Journal use it. It lands
  with Expenses. It is the only new SDK component: anything that only one app uses stays
  in that app.
- Charts are plain Compose with no new dependency. Expenses bars are a `Box` with
  `fillMaxWidth(fraction)`. The Journal line is a `Canvas`. All colours come from
  `MaterialTheme.colorScheme` roles, with no `Color(0x…)`.

### 1.7 Shell: "Add more" tile

The My-apps grid (`app/.../store/AppsScreen.kt`) ends with a dashed-outline tile, "＋ Add
more", that calls the existing `onBrowseStore` (slide 2). It shows whenever the grid
shows, which is when at least one app is installed. The empty state keeps its own Browse
button. The strings are `apps_add_more` in EN and VI. It ships with Expenses.

### 1.8 Tests, gates, privacy, shipping

- **Backend:** `apps/<id>/tests/` covers each tool and each route, cross-user isolation
  (user B never sees or changes A's rows), local-date and month edges in a non-UTC zone,
  validation bounds, and caps.
- **Kotlin:**
  - ViewModel tests over the real `<Id>Api`, driven by Ktor `MockEngine`.
  - Screen tests from `ScreenState.Data(…)` literals, with the previews built from the
    same literals.
  - Chat-card tests: parsing, every event, and fallback.
  - Pure-function tests for streaks, chart points and money formatting.
- `:apps-<id>-ui:testDebugUnitTest` is added to the AGENTS.md gate command in the same
  change. `.github/workflows/ci.yml` needs no edit: it runs the aggregate
  `testDebugUnitTest`, and `settings.gradle.kts` auto-includes every `apps/<id>/ui`.
- **Gates before every push:**
  - the four AGENTS.md commands;
  - `uv run ruff check && uv run ruff format --check`;
  - the codegen drift check;
  - `ktlintCheck`, `lintDebug`, `:app:assembleDebugAndroidTest`, `:app:assembleRelease`.

  The environment traps are listed in memory `superin-local-gate-env`: JDK 21, a private
  Mongo on :27019, and no emulator during a full Gradle run.
- **Privacy:** each app adds its data kind to `server/legal/privacy.html` §2 ("Data we
  collect"), in both EN and VI, in the same change. Account deletion already erases the
  app's collections because they are declared in `app.toml`. Each app's `dataUse` strings
  say the same thing as the policy.
- **Ship:** reviewed and gates green → merge `--no-ff` to master → push → watch
  deploy-server → emulator check. Screenshots are saved to `.superpowers/screens/<id>/`.
  Then report what shipped, the commit, the deploy run and the screenshot paths.

## 2. Expenses (premium)

### 2.1 Data — `expenses.expenses`

```
Expense { user_id, amount: Decimal, currency: str, title: str, category: Category,
          spent_on: date, created_at: UtcMillis }
indexes: (user_id, spent_on -1, _id -1)
```
- `amount`:
  - Validation: `Decimal`, `gt=0`, `max_digits=12`, `decimal_places=2`. ponytail: three
    3-decimal currencies (BHD, KWD, OMR…) are not supported; widen `decimal_places` if a
    user from one of them shows up.
  - Storage: Mongo `Decimal128`, through Beanie's `DecimalAnnotation`.
  - Wire format: **a decimal string** (`"14"`, `"14.5"`, `"14.00"`; scale is whatever
    `str(Decimal)` gives). The client formats with `Currency.getDefaultFractionDigits()`,
    which it must do anyway for VND. A JSON number is never used: a float round-trip
    loses cents.
  - **One annotation, `Amount`**, used on the Document, `ExpenseIn`, `ExpenseOut` and the
    tool params:
    `Annotated[Decimal, <DecimalAnnotation's BeforeValidator>, Field(gt=0, max_digits=12,
    decimal_places=2), WithJsonSchema({"type": "string"}, mode="validation"),
    WithJsonSchema({"type": "string"}, mode="serialization")]`.

    Without the override, pydantic's validation schema for `Decimal` is
    `anyOf[number, string]`. openapi-generator turns that into `kotlin.Any`, and FastAPI
    splits it into `-Input`/`-Output` variants, which breaks the codegen owner map.
    Beanie still writes Decimal128, because its encoder checks the value's type, not the
    annotation.
- `currency`: ISO 4217, `^[A-Z]{3}$`. The server does not check it against a table.
  Display uses `java.util.Currency`; for a code it does not know, it falls back to
  `"14.00 XYZ"`.
- `title`: 1–120 characters ("Lunch").
- `category`: `food | transport | shopping | bills | entertainment | health | other`.
  Glyphs: `restaurant`, `directions_car`, `shopping_bag`, `receipt_long`, `movie`,
  `health_and_safety`, `category`.

### 2.2 Tools

| Tool | Behaviour | Card |
|---|---|---|
| `expenses.log(amount, currency?, title, category, spent_on?)` | Logs one expense. The description says (ASCII per §1.4): *currency is the ISO code of the currency the user named anywhere in the conversation, or that the conversation or the amount leaves no doubt about; a trailing k means thousand, not a currency; leave it out when in doubt and the tool answers ask_currency with the currencies in use, then ask*. The server returns `ask_currency` when `currency` is left out; it never reads the user's text. | `logged` |
| `expenses.list(month?, category?, limit=20)` | read-only, newest first, `month` = `YYYY-MM` (default: the current local month). | — |
| `expenses.summary(month?)` | read-only: per currency, the month total, totals by category, and the previous month's total. | — |
| `expenses.update(expense_id, amount?, currency?, title?, category?, spent_on?)` | Partial update. | `updated` |
| `expenses.delete(expense_id)` | Deletes. `{"deleted": id}`. | — |

**Card params:** `expenseId`, `amount`, `currency`, `category`, `spentOn`, `monthTotal`
(that category, that currency, the month of `spentOn`, including this expense), `event`.
`title` = the expense title.

### 2.3 Card (slide 5)

Header "Expenses ✓ Expense logged" (or "Expense updated"). Below it:
- the amount, `headlineSmall`, formatted by `NumberFormat.getCurrencyInstance(locale)`
  with `Currency.getInstance(code)`;
- the title;
- pills: the category label, and the day ("Today", "Yesterday", or the medium date);
- "This month on food: $326.50", or "September on food: …" when `spentOn` is not in the
  current month. It is a snapshot from when the card was emitted; the card keeps the row DELETE returned, and Undo restores that row.

Actions:
- **Edit** opens the screen at that expense with its editor open. The whole card is
  clickable to the same place.
- **Delete** deletes, and the card shows a deleted state with **Undo**. Undo restores the
  expense under the same id with `POST /expenses/{id}/restore` (§1.4 "Restore"), and the
  card returns to normal. This is the Reminders pattern: the card ViewModel holds the
  deleted row.

### 2.4 Screen (layout A)

Top to bottom:
- **`MonthSwitcher`** (no months after the current one).
- **Currency chips**, only when the month has 2 or more currencies. The default is the
  currency with the most expenses that month.
- **The month total**, `headlineMedium`.
- **"↑ $96.20 vs September" / "↓ …"**, hidden when the previous month has no expense in
  that currency.
- **"By category" card:** one row per category with spending: glyph, label, amount, and
  a bar of `amount / max`. Sorted descending.
- **Expenses grouped by day** ("Today", "Yesterday", medium date). Each row shows the
  category tile, the title, the category label and the amount. Tapping a row opens the
  editor.

The **FAB ＋** opens a `SuperinEditorSheet` with:
- the amount (decimal keyboard);
- the currency (dropdown of the user's used currencies plus the locale's currency,
  defaulting to the last one used — a form convenience; chat still asks);
- the title;
- the category (chip row);
- the date (`DatePickerDialog`, no future dates).

When editing, the sheet adds Delete, which shows a snackbar with Undo.

`Content(params)`: `expenseId` + `spentOn` open that month with the editor on that
expense. With no params, the screen opens on the current month.

### 2.5 REST — `/v1/apps/expenses`

- `GET /expenses?month=YYYY-MM` → `ExpenseMonth { items: [ExpenseOut], totals:
  [{currency, total, by_category: [{category, total}]}], previous_totals: [{currency,
  total}] }`. At most 500 items per month (`ponytail:` → cursor pagination when someone
  logs more). Totals come from a `$group` aggregation through the scoped repo, so they
  stay correct even past the cap.
- `POST /expenses` (201), `PATCH /expenses/{id}`, `DELETE /expenses/{id}` (200, the deleted `ExpenseOut`),
  `POST /expenses/{id}/restore` (200, or 404 `expenses_not_found` per §1.4 "Restore").
- Errors: `expenses_not_found` (404). A bad `month` is FastAPI's own 422 from
  `Query(pattern=)`.

### 2.6 Tests that matter

- Decimal arithmetic: `0.10 + 0.20 == 0.30`, both in a total and through the wire string.
- The month boundary in `Asia/Ho_Chi_Minh`: 23:30 local on Oct 31 counts as October.
- Totals are kept separate per currency.
- A bad currency or amount is rejected on the tool and on REST, which share one type.
- Restore keeps the id. Isolation between users.
- Money formatting: USD shows 2 decimals; VND and JPY show 0.
- Snapshots: the card in each state (logged, deleted, error), and the screen (multiple
  currencies, empty month, previous month).

## 3. Habits (free)

### 3.1 Data — `habits.habits`, `habits.checkins`

```
Habit   { user_id, name: str (1–80), created_at,
          run_len: int = 0, run_end: date | None, best: int = 0, total: int = 0 }
                                                       index (user_id, created_at)
CheckIn { user_id, habit_id: str, day: date, created_at }
                                                       unique (user_id, habit_id, day)
```
- Daily habits only (v1). There are no nudges in v1; a reminder covers that.
- There are at most 50 habits per user (`habits_limit_reached`, 409).
- Deleting a habit deletes its check-ins.
- Check-ins are idempotent: a second check-in for the same day is a no-op. The unique
  index guards the race, and a `DuplicateKeyError` there is caught and treated as the
  same no-op.
- A check-in `day` must be in `[today − 6, today]`. Otherwise the error is
  `habits_bad_day` (422). The 7-dot window is the only place where a past day can be
  toggled.

### 3.2 Streaks: computed on write, stored on the habit

This is how Duolingo stores its counter and Loop caches its streaks. Nobody replays
history on every list.

- **On every check-in or undo,** the server reads that one habit's check-in days, which
  is bounded by the habit's age. One pure function `runs(days) -> (run_len, run_end,
  best, total)` recomputes the values: the latest run of consecutive days with its end
  date, the longest run, and the count. They are written back to the `Habit` with one
  `ctx.repo(Habit).update`.
- **On read,** `streak = run_len if run_end >= today − 1 else 0`. This is the "alive
  until today ends" rule: a streak that is still alive this morning is not shown as 0.
  `week = 7 booleans for anchor − 6 … anchor` comes from one query,
  `day >= today − 6`, across the user's check-ins. The list path never reads the full
  history.
- The server computes everything. Nothing is computed client-side, so chat and screen
  cannot disagree.
- First upgrade, **not built:** a "day starts at" hour (Habitica's Custom Day Start,
  Loop's day-start setting) for people who check in at 00:30. Storing `run_end` makes it
  a read-time offset later, not a migration.

### 3.3 Tools

| Tool | Behaviour | Card |
|---|---|---|
| `habits.list()` | read-only. Every habit with `id`, `name`, `streak`, `checked_today`, `week`. | — |
| `habits.create(name)` | Creates the habit without a check-in ("I want to meditate daily"). | `created` |
| `habits.check_in(habit_id, day?)` | Checks in the habit with that id (from `habits.list`). It never creates: the description sends something new to `habits.create`, which returns the id. A miss returns `not_found("habit", every habit)`. *(Amended 2026-10-23, tool contract v2 §3.1: `name`, its creating fallback and the answer's `created` are gone.)* | `checked_in` | 
| `habits.undo_check_in(habit_id, day?)` | Removes the check-in. | — |
| `habits.delete(habit_id)` | Deletes the habit and its history. | — |

**Card params:** `habitId`, `day` (the check-in day, which is also the dots' anchor),
`streak`, `week` (`"1111101"`, oldest first), `event`. `title` = the habit name.

### 3.4 Card (slide 6)

Header "Habits ✓ Check-in logged" (or "Habit created"). Below it:
- the habit name, `titleMedium`;
- a flame glyph with "12-day streak" (a plurals resource);
- 7 dots with narrow weekday labels (`DayOfWeek.getDisplayName(NARROW, locale)`):
  checked days in `tertiaryContainer` with a check mark, and the anchor day in `primary`.

Action **Undo** (removes the check-in; the card shows the dot cleared and the recomputed
streak, then offers **Check in** to redo). Both buttons call the REST check-in routes and
render the `HabitSummary` that comes back. A card whose `day` is older than today − 6
(reopened from history) shows no action: the server would reject it with
`habits_bad_day`. The whole card opens the screen at the habit.

### 3.5 Screen (layout A)

- A header line, "2 of 3 done today" (plurals).
- One card per habit, using the same composable as the chat-card body: name, streak, and
  7 dots. On the screen **every dot is tappable** and toggles that day. The chat card
  offers only Undo / Check in.
- Tapping a habit opens a `ModalBottomSheet` with:
  - the current streak, the best streak, and the total check-ins;
  - a **12-week grid**: 12 columns of weeks, with rows aligned to
    `WeekFields.of(locale).firstDayOfWeek`, ending at today;
  - Rename and Delete (Delete asks for confirmation).
- The FAB ＋ opens a `SuperinEditorSheet` with the name.
- `Content(params)`: `habitId` scrolls to that habit and opens its sheet.

### 3.6 REST — `/v1/apps/habits`

- `GET /habits?today=` → `[HabitSummary]` (at most 50, by creation).
- `POST /habits` `{name}` → `HabitSummary` (201). `PATCH /habits/{id}` `{name}`.
  `DELETE /habits/{id}` (204).
- `GET /habits/{id}/stats?today=` → `{streak, best_streak, total, days: [date]}`, where
  `days` holds only the last 84 days.
- `PUT /habits/{id}/checkins/{day}?today=` and `DELETE …` → `HabitSummary`.
- Errors: `habits_not_found` (404), `habits_limit_reached` (409), `habits_bad_day` (422).

### 3.7 Tests that matter

- `runs()` edges: today unchecked with yesterday checked, so the streak is alive; a gap;
  a single day; a run that crosses a month boundary. Undoing a day in the middle splits
  the run, and `best`/`total` follow.
- `check_in` requires an id and never creates; `habits.create` finds "doc sach" as "Đọc sách" (tool contract v2 §3.1, §3.3).
- Two concurrent check-ins leave one row.
- The day window ±.
- Deleting a habit cascades to its check-ins.
- Isolation between users.
- The card's week rendering at a week boundary.

## 4. Shopping list (free)

### 4.1 Data — `shopping.items`

```
Item { user_id, name: str (1–80), quantity: str | None (≤40, free text: "2 dozen", "1 kg"),
       aisle: Aisle, checked: bool = False, created_at }
index (user_id, checked, aisle, created_at)
```
- One list per user (v1). There are at most 300 items (`shopping_list_full`, 409;
  `ponytail:` → paginate if real lists approach it).
- `aisle`: `produce | dairy_eggs | meat_fish | bakery | pantry | frozen | drinks |
  household | personal_care | other`.
- Glyphs: `nutrition`, `egg`, `set_meal`, `bakery_dining`, `kitchen`, `ac_unit`,
  `local_drink`, `cleaning_services`, `spa`, `category`.
- **Adding a name** that matches an existing item does not create a duplicate:
  - a match that is unchecked is reported as already on the list;
  - a match that is checked becomes unchecked again and keeps its aisle.

  The match is done in Python on the SDK's `fold(name)` (case, Vietnamese marks and spacing; amended 2026-10-23) against the user's list,
  which is already loaded and has at most 300 items. There is no normalised column, no
  unique index and no collation. A concurrent duplicate is acceptable.
- The model picks the aisle on chat adds. A manual add from the screen defaults to
  `other`, and the user can change it in the item editor. ponytail: there is no per-name
  aisle memory; add one if users complain that manual adds land in Other.

### 4.2 Tools

| Tool | Behaviour | Card |
|---|---|---|
| `shopping.add(items: [{name, quantity?, aisle}])` | Adds 1–30 items. The description says: *split the user's message into one item per thing to buy; pick the aisle a supermarket would shelve it in*. Returns `added`, `already_listed` and `restored`, each a list of `{id, name, quantity}`. | `added` |
| `shopping.list(include_checked=false)` | read-only, grouped by aisle. | — |
| `shopping.check(item_ids, checked=true)` | "Got the milk". | — |
| `shopping.remove(item_ids)` | Removes items. | — |
| `shopping.clear_checked()` | Removes every checked item and returns the count. | — |

**Card params:** `event`, `count` (the number added, plus the number restored), and up to
8 rows `i0`…`i7`, each `"<id>:<name>"`. An id is 24 hex characters and a name is at most
80, so a row fits the 200-character cap. The client splits at index 24, so a `:` inside
a name is safe. When more than 8 items are added, the card shows the first 8 and "+N
more". These are exactly the 10-key cap. If a key is ever needed, drop to `i0..i6`.
`ChatCard.title` = the added names joined with ", ", cut to 200. That is data, and it is
what an older client's `DefaultChatCard` shows.

`shopping.add` is the first tool whose parameter is a list of objects, so its schema
carries `$defs`. One real emulator chat turn with a 3-item add is required before it
ships.

### 4.3 Card (slide 7)

Header "Shopping ✓ 3 items added" (plurals; "Already on your list" when nothing new was
added). The card body's heading is the client string `shopping_list_title`, "Shopping
list"; it is not `ChatCard.title`. The mock says "Groceries", so the mock will be
re-shot. Each row is a checkbox, toggled as in Todo's card: a per-card ViewModel and
`PATCH /items/{id}`. The action is **Open**. It carries the card's params like every card (the shell routes with
them); Shopping's `Content` ignores them.

### 4.4 Screen (layout B)

- A pill "Add items…" field at the top. It splits on commas and newlines and adds the
  pieces as one batch to aisle `other`.
- Unchecked items grouped under aisle headers (glyph + uppercase label), in the order of
  the enum. Empty aisles are hidden.
- Each row: checkbox, name, quantity on the trailing side. Swipe to delete
  (`SwipeToDismissBox`) with an Undo snackbar. Tapping a row opens the editor (name,
  quantity, aisle chips).
- A "Bought · N" section with a "Clear" action, which calls `clear_checked` after a
  confirm dialog.
- `Content(params)`: no item focus (the list is short); it opens the list.

### 4.5 REST — `/v1/apps/shopping`

- `GET /items` → `{items}` (all, at most 300).
- `POST /items` `{items: [ItemIn]}` (1–30) → `AddResult {added, already_listed, restored}`.
- `PATCH /items/{id}`, `DELETE /items/{id}` (200, the deleted `ItemOut`), `POST /items/{id}/restore` (after a
  swipe Undo; §1.4 "Restore"), `POST /items/clear-checked` → `{removed: n}`.
- Errors: `shopping_not_found`, `shopping_list_full`.

### 4.6 Tests that matter

- Dedup: unchecked → already listed; checked → restored, keeping its aisle.
- A 30-item add and a 31-item rejection; the 300 cap.
- clear_checked touches only the caller's own rows.
- Card param packing and parsing round-trip, including a name with ':' or ','.
- "+N more".

## 5. Journal (premium)

### 5.1 Data — `journal.entries`

```
Entry { user_id, text: str (1–5000), mood: Mood, day: date, created_at, updated_at }
index (user_id, day -1, created_at -1)
```
- A day can hold several entries. `mood`: `great | good | okay | low | bad`. The model
  infers it from the text, and the user can change it in the editor.
- The tool description says: *text is the user's own words, as typed — drop only a leading
  instruction such as "journal:" or "write in my journal that"; never rewrite, summarize,
  correct or translate*.
  No server check compares the text with the message (amended 2026-10-23, tool contract v2 §3.4).

### 5.2 Tools

| Tool | Behaviour | Card |
|---|---|---|
| `journal.write(text, mood, day?)` | Saves an entry. | `saved` |
| `journal.list(month?, limit=10)` | read-only, newest first, text excerpted to 200 characters. | — |
| `journal.update(entry_id, text?, mood?, day?)` | Partial update. | `updated` |
| `journal.delete(entry_id)` | Deletes. | — |

**Card params:** `entryId`, `mood`, `day`, `excerpt` (≤200, as Notes does), `event`.
`title` = the excerpt's first line, cut to 80.

### 5.3 Card (slide 8)

- Header "Journal ✓ Entry saved".
- A 48dp mood tile (a `sentiment_*` glyph on that mood's container colour), next to the
  heading and subline. Strings per mood:

  | mood | heading | subline |
  |---|---|---|
  | great | Great day | Mood · Happy |
  | good | Good day | Mood · Content |
  | okay | Okay day | Mood · Neutral |
  | low | Low day | Mood · Down |
  | bad | Bad day | Mood · Upset |
- The entry text, up to 4 lines.
- A day pill.
- **Open**, to the screen at that entry.

Because the text is the user's own words, the slide-8 card will read "Great day — finished the
project…", and that mock will be re-shot.

### 5.4 Screen (layout B)

- `MonthSwitcher`.
- **"Mood trend" card.** A `Canvas` line where x is the day of the month and y is the
  mood score (bad = 1 … great = 5). A day with several entries plots their average. Days
  with no entry are skipped, so the line joins the logged days. Each point gets a dot.
  The ends of the y axis show the `sentiment_very_dissatisfied` and
  `sentiment_very_satisfied` glyphs. For TalkBack the chart gets a `contentDescription`
  summary: "{n} days logged · mostly {mood}". The points come from a pure Kotlin
  function `trendPoints(entries): List<Pair<Int, Float>>`, which is unit-tested.
- Entries, newest first: the mood tile, the heading, the day, and the text (up to 4
  lines). The day also shows the time, but only when `created_at`'s local date equals
  `day`: a back-dated entry's time is when it was written, not a time on that day.
  Tapping an entry opens the editor.
- The FAB ＋ opens a `SuperinEditorSheet` with:
  - multi-line text;
  - a row of mood chips. A manual entry must pick a mood. The default is `okay`.
  - the date, with no future dates.

  When editing, the sheet adds Delete, which shows a snackbar with Undo.
- `Content(params)`: `entryId` + `day` opens that month and scrolls to the entry.

### 5.5 REST — `/v1/apps/journal`

- `GET /entries?month=YYYY-MM` → `{items}` (at most 300 per month, `ponytail:`).
- `POST /entries` (201), `PATCH /entries/{id}`, `DELETE /entries/{id}` (200, the deleted `EntryOut`),
  `POST /entries/{id}/restore` (§1.4 "Restore").
- Errors: `journal_not_found`. A bad `month` is FastAPI's own 422.

### 5.6 Tests that matter

- The round-trip: the text is stored byte-for-byte, including emoji and
  Vietnamese.
- Several entries on one day are averaged in the trend.
- Gaps are skipped.
- The month boundary in a non-UTC zone.
- Excerpt truncation in the card and in the list tool.
- Isolation between users; restore keeps the id.

## 6. Privacy additions (EN + VI, §2 "Data we collect")

- **Expenses:** the amounts, currencies, descriptions, categories and dates you log.
- **Habits:** the habits you track and the days you check in.
- **Shopping list:** the items, quantities and aisles on your list.
- **Journal:** your journal entries and the mood recorded with each.

Each line lands with its app.

## 7. Decisions ledger (Fable consult, 2026-10-05)

Fable reviewed this spec in place of the owner, and its fixes are folded in above.

- **Money:** `Decimal`/Decimal128 at rest and a decimal string on the wire. This is the
  shape used by PayPal `value`, Shopify `MoneyV2.amount` and Braintree, and MongoDB's
  "Model Monetary Data" guide recommends it.
  - Integer minor units (Stripe/Adyen) was rejected. It needs a per-currency exponent
    table, which Python's stdlib does not have. It would also have the LLM computing
    `× 10^exp` ("50k đồng").
  - `units+nanos` (Google Money) exists only because protobuf has no decimal type.
- **Shopping card:** packed params. A card is the state at its creation, as in Todo and
  Slack Block Kit. A card that fetches on render would turn history into a live view and
  cost an N+1 fetch.
- **Streaks:** "alive until today ends", the same rule as Duolingo, Streaks and Loop. The
  values are computed on write and stored on the habit; Duolingo stores a counter and
  Loop caches its streaks. A "day starts at" hour is the named first upgrade.
- **Habit matching:** the model matches by meaning, the same as how Alexa, Dialogflow and
  Siri resolve an entity to an id. On `habits.create` only, the server's guard compares folded names (amended 2026-10-23), the rule
  Todoist quick-add uses. There is no fuzzy matching.
- **Undo:** a single `POST …/restore` through `ScopedRepo.restore`.
  - The first shape (insert under the client's id, catch `DuplicateKeyError`) failed a
    security review: `_id` is collection-global and ObjectIds are predictable, so it
    allowed existence probes and id squatting.
  - It was replaced by id-only tombstones (`deleted_ids`, 30 days) that the owner claims
    atomically, with one 404 for every other case.
  - Prior art for this shape: Gmail and Drive trash (owner-scoped, 30 days, same id), S3
    delete markers, GitHub "Restore branch" (the pointer only), and Firestore returning
    the same denial for "not yours" and "missing".
  - There is no soft delete with content, which the privacy policy forbids, and no
    deferred delete.
- **Tool descriptions:** ASCII-only, because the plugin conformance test enforces it. The spec's first `$→USD … ₫/đ→VND` wording failed it during Expenses Task 2.
- **Future dates:** tools refuse them (`future_date`). The final review of Expenses found a model could log a planned purchase into a month the screen cannot reach.
- **Guessable fields:** the model judges and the tool answers `ask_currency` when it leaves the field out (2026-10-23; an evidence check against `ctx.user_message` was tried and dropped); k is thousand. Prior art also: Rasa/Dialogflow required slots reprompt and never fill from the profile; Stripe requires `currency` with no account default.
- **Undo body:** what DELETE returned (Postgres `DELETE … RETURNING`, MongoDB `findOneAndDelete`, Stripe's DELETE returns the object); card params are display.

## 8. Out of scope

Play Console, store listing and screenshots (the coordinating session re-shoots slides
2/5–8 once the apps ship). Agent language drift. Notifications or nudges for any of these
apps. Multiple shopping lists. Budgets, recurring expenses, exports. Mood calendar grids.
