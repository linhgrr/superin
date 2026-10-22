# Expenses Phase 3 · Plan 1 — Funds and savings goals — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Expenses answers a third question: "what am I saving for, and am I on track?" The user keeps funds ("Quỹ"): a Tết fund, an emergency fund, a laptop. Each has a target and, optionally, a due date. A fund's progress is either one asset account's balance (linked) or the money the user records into it and takes out of it (unlinked). A dated fund says how much to save each month to make it in time, or how many months it is overdue. A third segment, "Quỹ" / "Funds", lists the open funds, then "＋ Quỹ mới", then a collapsed "Đã đạt (N)". One goal sheet adds, edits and deletes a fund (with Undo), and offers a "🧧 Tết" chip that fills in the next Tết. Chat can create a fund, put money in or take it out, and list the funds, and a goal card shows the result. All of this ships on Android and web.

**Architecture:**
- **Server:**
  - One new collection, `expenses.goals`: one document per goal, its contributions embedded in date order. Progress, ratio, pace, overdue months and reached are derived when read, never stored, and so is whether the link still resolves.
  - `apps/expenses/service/goals.py` (new) holds the pure maths (`resolve_account`, `contributed`, `progress`, `ratio`, `pace`, `overdue_months`, `order_goals`) and the storage rules (`check_goal`, the caps, create, the whole-goal edit, add, delete and restore, `find_goals`, `goals_out`).
  - Six endpoints: `GET /goals?today=`, `POST /goals`, `PUT /goals/{id}`, `POST /goals/{id}/add`, `DELETE /goals/{id}`, `POST /goals/{id}/restore`.
  - Three tools: `expenses.goal_create`, `expenses.goal_add` and `expenses.goals`. The first two share one goal card with exactly 8 params. `expenses.log`'s description learns that money into a fund is not an expense.
- **Clients:**
  - The switch becomes "Spending | Assets | Funds". The Funds view has its own ViewModel (Android) and controller (web), which reload each time the view shows.
  - The Funds view: the open rows (`goal-<id>`), then "＋ New fund" (`funds-add`), then "Reached (N)" (`funds-reached`), which opens onto the reached rows. Every item is keyed and moves with `rowMotion()` on Android and with `ViewItem` under `AnimatePresence popLayout` on web, as the loans card does. A bar animates from 0 to each fund's ratio.
  - One goal sheet: name with the Tết chip, emoji, currency (new funds only), target, due date, the source toggle and its account row, the contribution rows with "＋ Add" / "− Take out", then Delete and Save.
  - `Content` opens Funds for `view=funds`, opens a goal's sheet for `goal=<id>` and for a goal card's own params.

**Tech Stack:** FastAPI + Beanie 1.30 (Mongo 4.4 in prod), pydantic 2.13, pytest. Kotlin / Compose Material 3, Ktor + MockEngine, Robolectric, JUnit4. Next.js + React + motion, vitest, openapi-typescript.

**Spec:** `docs/superpowers/specs/2026-10-22-expenses-funds-design.md`: §1.1 (the goals collection, linking, read-time resolution, overdraw, caps), §2 (the maths, without the `fund` subtraction), §3 (the goal endpoints), §4.1–§4.4 and §4.6 (the switch, the Funds view, the goal sheet, `Content` params, motion), §5.1 (`goal_create`, `goal_add`, `goals`; not `log`'s `fund`), §5.2 (the goal card), §5.3 (the plan-1 eval cases), §6 (privacy page, `dataUse`), §7 (the plan-1 tests). Plan 2 (§1.2, §4.5, `Expense.fund`, `log(fund=…)`, `GoalOut.spent`) is **not** in this plan. The model for this plan's shape is `docs/superpowers/plans/2026-10-22-expenses-loans.md` (merged as `6f779efa`), which built everything this plan extends: `loans.py`, the loans card, `LoanSheet.kt`/`LoanSheet.tsx` (stable row ids), `DoneToggle`, `ViewItem`, `tools/evals/tool_routing.py`. Read the spec and this plan's Global Constraints before any task.

## Global Constraints

- Repo rules in `AGENTS.md` are binding.
  - `apps/expenses/service` imports only stdlib, third-party packages and `server.sdk`.
  - `apps/expenses/ui` declares no `project(":` dependency.
  - Data access goes through `ctx.repo(Model)` only (`tools/lint/check_isolation.py`).
  - Never hand-edit a `generated/` folder. Run `uv run python tools/codegen/generate.py`, then `cd web && npm run gen:api`.
  - Errors are `AppError("expenses_…")`. The six new codes are `expenses_goal_limit` (409), `expenses_contributions_full` (409), `expenses_goal_overdrawn` (422), `expenses_goal_account` (422), `expenses_goal_linked` (409) and `expenses_goal_currency` (422). Each gets an EN string in `values/`, a VI string in `values-vi/` (Task 1, so `check_isolation` stays green from the first commit), and an entry in both clients' `EXPENSES_MESSAGES` (Task 4). The existing `expenses_not_found`, `expenses_bad_day`, `expenses_future_date` and `expenses_date_too_old` cover the rest.
  - The backend never emits prose. A card's `title` is the fund's name, which is data.
  - **Two clients:** `tools/lint/check_parity.py` must stay green. Web tests port Kotlin titles exactly. A Kotlin test in a file some web test names (`FundsViewModelTest.kt`, `GoalLogicTest.kt`, `ExpensesAppEntryTest.kt`, `ExpensesChatCardTest.kt`) that the web cannot port gets a `parity_exceptions.txt` line with the reason "Compose UI test; the web has no component tests". A Kotlin file no web test names (`GoalSheetTest.kt`, `ExpensesScreenTest.kt`, `ExpensesRouteTest.kt`) gets no line: the lint refuses a line for an unpaired file.
- **Copy (spec §4, binding, EN / VI).** Model-facing text (tool names, descriptions) is English literals and stays ASCII, the Vietnamese phrases unaccented. Every user-facing string is a resource in EN `values/` and VI `values-vi/`, prefixed `expenses_`. There is no literal in `Text(`. Shared text goes through Android's `strings.xml`, and codegen copies it to `web/src/generated/strings`. The spec's words, exactly:
  - the switch: "Chi tiêu | Tài sản | Quỹ" / "Spending | Assets | Funds";
  - the pace line: "Để dành %1$s/tháng là kịp %2$s" / "Save %1$s a month to make it by %2$s" (spec: "Để dành 1.334.000 ₫/tháng là kịp 6 thg 2");
  - the overdue line, in the error colour: "Quá hạn %d tháng" / "%d month overdue", "%d months overdue";
  - an undated fund's line: "Đã được %1$d%%" / "%1$d%% there";
  - a linked fund's line: "Gắn với %1$s" / "Linked to %1$s";
  - the add row and the accessory: "＋ Quỹ mới" / "＋ New fund", the accessory "Quỹ mới" / "New fund";
  - the reached group: "Đã đạt (%1$d)" / "Reached (%1$d)", and a reached row "Đã đạt ✓" / "Reached ✓";
  - the empty state: "Tạo quỹ đầu tiên" / "Make your first fund", with "🧧 Tết" and "Quỹ khác" / "Another fund";
  - the source toggle: "Tự ghi" / "Manual" and "Theo tài khoản" / "From an account"; with no account to pick, "Chưa có tài khoản tài sản" / "No asset account yet";
  - the due row: "Không có" / "None" (the existing `expenses_loan_due_none`) and a remove control;
  - the contribution buttons: "＋ Nạp" / "＋ Add" and "− Rút" / "− Take out". The plus and the minus are symbols prefixed in code, the words are the resources.
- **The Store pattern (memory note `in-screen-segments-like-store.md`).** The title and the switch are fixed items, and a segment changes only the items under them; there is never a page slide. The Funds view's items are keyed `funds-loading`, `funds-error`, `funds-empty`, `funds-top` (Android's spacer) / `funds-open` (the web's wrapper), `goal-<id>`, `funds-add` and `funds-reached`, never a Spending or an Assets key.
  - **Android:** each is a LazyColumn item with `rowMotion()`. A goal keeps its `goal-<id>` key from open to reached, so it moves between the groups instead of being replaced.
  - **Web:** each is a `ViewItem` (itemMotion, `inert` and `aria-hidden` while leaving) under the list's `AnimatePresence initial={false} mode="popLayout"`. An open row is a `goal-<id>` ViewItem inside the `funds-open` ViewItem beside the `funds-add` ViewItem; a reached row sits inside the `funds-reached` ViewItem, as the loans card does.
- **Every state change animates (owner rule).** The three-way segment glides. Each progress bar grows from 0 the first time it shows and eases to its new value after a write (Android `Animatable` with a `LocalInspectionMode` guard, as `Sparkline`; web `motion.div` with `initial={{ scaleX: 0 }}`). The row's line and its linked line open and close with `AnimatedRow`, and their colour fades (`animatedColor`, a CSS transition). The bar's colour fades. "Reached (N)" opens and closes, its chevron turning. The source toggle's account row and the contribution block open and close. Contribution rows ease in and out. Save's enabled colours fade (`ButtonDefaults.buttonColors().animatedEnabled(…)` on Android, `transition-opacity` on web). The accessory's label cross-fades between the three views.
- **Stable keys.** Repeated rows have stable ids: a goal row is keyed by the goal's id; a contribution row in the sheet by an id the sheet hands out, exactly as `LoanSheet` does for repayments (`openRows`, `rowKeys`, `nextRowId`, `leaving` and the `live` draft on Android; `RowIds` on web).
- **Never let a stale leaving item act.** A goal row animating out keeps its old tap: `openGoalSheet` ignores a goal that is no longer in the loaded Funds view (both clients), as `repayLoan` checks the loaded state. On web, `ViewItem` makes a leaving row `inert`. In the sheet, a contribution row that is still leaving is not in the `live` draft Save sends (Android), and a removed row leaves the draft at once while its exit is `inert` (web).
- Every screen is a `<X>Route` + `<X>Screen` pair, and a Screen never receives a ViewModel. Views, sheets and cards have light and dark `@Preview`s.
- No new Gradle, npm or Python dependency.
- Prod Mongo is 4.4: no 5.0+ operators.
- **No model with a defaulted field is used as both a request body and a response.** `GoalDeleted` is both, and so are the `GoalOut`, `Contribution` and `GoalPace` inside it, so every field in them is required. `GoalIn` and `AddIn` have no default either: the generated Kotlin leaves a defaulted property out of the body. `GoalsOut` is response-only, its fields required.
- Money is a decimal string on the wire and is never a float or double in any client. Server maths uses `Decimal`; every amount the server stores goes through `budgets.plain_amount`, so `str()` never gives an exponent. `ratio` is a decimal string too; the clients turn it into a float only to size a bar, which is layout.
- **Goal rules (spec §1.1, §2, with this plan's rulings):**
  - A name is 1..40 characters, trimmed, not unique. An emoji is `CategoryEmoji` or none (drawn 🎯). A contribution's note is at most 100 characters, and an empty note is stored as none.
  - `target` is `Amount`. A contribution's `amount` is `SignedAmount`: non-zero, 12 digits, 2 decimals, either sign.
  - `currency` is fixed at creation: a PUT that changes it → 422 `expenses_goal_currency`.
  - A written `account_id` must resolve: one of this user's asset accounts in the goal's currency, else 422 `expenses_goal_account`. Two goals may link one account. A link that no longer resolves when read (the account deleted, now a debt, or in another currency) reads as unlinked: `account_id` and `account_name` are null and progress is Σ contributions.
  - Σ contributions below 0 after a write → 422 `expenses_goal_overdrawn`. Only the final sum counts.
  - Every contribution's date goes through `accounts.check_day` (`expenses_future_date`, `expenses_date_too_old`). `due` may be any date.
  - At most 20 goals a user (`GOAL_CAP`), a restore counted → 409 `expenses_goal_limit`. At most 500 contributions a goal (`CONTRIBUTION_CAP`); one more through `/add` → 409 `expenses_contributions_full`, and a body over it → 422.
  - `progress`: a resolved account's balance, else Σ contributions. `reached` = progress ≥ target. `ratio` = clamp(progress ÷ target, 0, 1), floored to 4 places. `pace` for a dated, unreached goal due today or later: `months_left` = the month difference + 1, `per_month` = ⌈(target − progress) ÷ months_left⌉ to the whole unit. `overdue_months` for a dated, unreached goal due before today: max(1, the month difference).
  - Orders: open goals by `due` ascending, undated last, ties oldest first; then reached goals newest first.
  - `today` on `GET /goals` must be within one day of the server's UTC date, else 422 `expenses_bad_day`.
- **No new push types.** `LIVE_PUSH_TYPES` and `CUSTOM_CATEGORIES` are untouched. No tag and no Play upload.
- **Old Android builds are safe:** they never call `/goals`, and an old build's goal card falls back to `DefaultChatCard`.
- **The Tết table** (spec §4.3, deviation 1), shared by both clients: `2027-02-06, 2028-01-26, 2029-02-13, 2030-02-02, 2031-01-23, 2032-02-11, 2033-01-31, 2034-02-19, 2035-02-08, 2036-01-28`. After 2036 the chip hides (`ponytail:`).
- **Frugal evals (owner rule):** the routing eval runs `--runs 1 --only` the four new cases, and the language eval runs `--runs 1`. Never `--runs 5`.
- Stage explicit paths only (`git add <paths>`), and check `git diff --cached --stat` before each commit. Never `git stash`. Never commit `app-marketing-context.md`. Write conventional commits ending with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- Kotlin work goes through kta-* tooling when the implementer has it: `@Composable` code → `kta-compose-developer`, Kotlin tests → `kta-unit-test`, and every Kotlin diff gets `kta-code-review`. Every implementer invokes `ponytail:ponytail` before writing code when it is available. Otherwise follow this plan's code and the module's existing style.
- **Environment (this Windows machine):**
  - **pytest:** run it against a private Mongo, never :27019 (the gate's) or a port another session holds: `docker run -d --rm --name superin-funds-mongo -p 27024:27017 mongo:7`, then `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses -q -p no:cacheprovider`.
  - **Gradle:** run it unsandboxed, as `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh <tasks> --console=plain -q`. Without the option it fails with "Unable to establish loopback connection".
  - **Web:** run `cd web && npm run typecheck && npm run lint && npm test`.
  - **Lints:** `~/.local/bin/uv.exe run ruff check apps/expenses tools/evals`, `~/.local/bin/uv.exe run ruff format --check apps/expenses tools/evals`, `~/.local/bin/uv.exe run python tools/lint/check_isolation.py`, `~/.local/bin/uv.exe run python tools/lint/check_composable_strings.py`, `~/.local/bin/uv.exe run python tools/lint/check_parity.py`.
  - The session guard refuses scripts invoked through a `$VAR` path and complex compound commands, so run plain single commands.
- **Deliberate deviations from the spec, settled while writing this plan.** The spec is amended in the same commit as this plan's last task (Task 8, Step 7) and marks each one "(plan 1)":
  1. **Tết 2030 is 2 February (§4.3).** The spec's `2030-02-03` is the Chinese New Year. Vietnam keeps the calendar at UTC+7, and the new moon of February 2030 falls at 23:07 on the 2nd in Hanoi (00:07 on the 3rd in Beijing), so Tết Canh Tuất is 2030-02-02. The other nine dates agree. Hồ Ngọc Đức's algorithm at UTC+7 gives the table above; Task 8 re-runs it (`lunardate` follows the Chinese calendar and cannot check this).
  2. **Rounding (§2).** The whole unit of every currency is 1 (a đồng, a dollar), so `per_month` is rounded up to an integer in every currency. `ratio` is floored, not rounded, to 4 places, so a bar never reads full before the goal is reached.
  3. **A REST write's answer is dated by the server (§3).** `POST`, `PUT`, `/add`, `DELETE` and `/restore` carry no `?today=`, so the `GoalOut` they answer dates its pace by the server's UTC day. The clients reload `GET /goals?today=` after every write and never read a write's figures. The tools date theirs by the user's local day.
  4. **The sheet saves the contributions with PUT; `/add` is chat's (§3 vs §4.3).** §3 calls `/add` "the screen's ＋ Nạp / − Rút", while §4.3 makes those buttons add rows that Save sends with the whole goal. The sheet follows §4.3, and in plan 1 only `expenses.goal_add` writes through `/add`.
  5. **Linked means resolved (§1.1, §3, §5.1).** `/add`'s 409 `expenses_goal_linked` and `goal_add`'s `linked_goal` apply only while the account resolves. A goal whose account is gone reads as unlinked and takes contributions.
  6. **A restore drops a link that no longer resolves (§3).** The Undo brings the fund back unlinked instead of refusing it. Everything else in the body is checked as in loans: a malformed goal → 404 `expenses_not_found` without spending the Undo, an overdrawn one → 422.
  7. **Matching a fund by name (§5.1).** As an account's name (case, accents, spacing ignored), and a leading "quỹ" or a trailing "fund" does not count: "quỹ Tết" finds "Tết", "emergency fund" finds "Emergency".
  8. **`goal_create`'s account (§5.1).** `account` is matched among asset accounts only; no match → `unknown_account`, several → `ambiguous_account`, as `balance_set`'s. With an account and no `currency`, the fund takes the account's currency, so linking never asks for one.
  9. **Tool answers are compact (§5.1).** All three tools answer a goal as `id, name, currency, progress, target, due, pace, overdue_months, reached, account`, never the contributions list, which can run to 500.
  10. **Notes (§1.1).** A contribution's note comes from chat. The sheet has no note field, but a row keeps its note through an edit.
  11. **Funds reloads each time it shows.** A balance set on Assets or in chat moves a linked fund, so a return to Funds reloads quietly over the standing list.
  12. **Rows (§4.2).** The open rows have no section header. The bar is the tint, red while overdue. A reached row draws a full bar and "Reached ✓" in the tint, with "X / Y". The pace's date is month and day within the next 12 months ("6 thg 2", "Feb 6"), and the medium date with its year beyond that.
  13. **Signs in the sheet (§4.3).** Each contribution row is typed as a positive amount; the button that added it (＋ Add or − Take out) sets its sign, which the row shows before the amount. A row opened from the server takes the sign of its amount.
  14. **The empty state (§4.2).** "🧧 Tết" opens a new fund already filled as the chip fills it; "Another fund" opens a blank one. Both hide the Tết button after 2036.
  15. **An unresolved link opens as Manual (§1.1).** `GoalOut.account_id` is null when the link does not resolve, so the sheet opens such a fund on "Manual" and its account row is never drawn. "Không có" stays the due row's word. Saving it clears the dangling link.
  16. **The next Tết is the first table date after today**, strictly: on Tết itself the chip offers next year's.
  17. **Reuse.** `DoneToggle` takes its label (both clients), so "Reached (N)" shares the loans' toggle and its "Shown" / "Hidden" state words. `DateRow` in `LoanSheet.kt` and `shownAmount` in `LoanLogic.kt` become `internal`. A fund's amounts are parsed with `parseLoanAmount`, which is `Amount`'s client check.
  18. **`dataUse` (§6).** `expenses_data_assets` becomes "The accounts and balances you track, and what you lend and borrow, with the names you give the people involved, and the funds you save toward" / "Các tài khoản và số dư bạn theo dõi, cùng những khoản bạn cho vay và đi vay, với tên bạn đặt cho người liên quan, và các quỹ bạn để dành".

---

## File structure

```
apps/expenses/
  app.toml                              collections += "expenses.goals"
  service/models.py                     GoalName, GoalNote, SignedAmount, GOAL_CAP, CONTRIBUTION_CAP; Contribution;
                                        ExpenseGoal document; GoalIn, AddIn, GoalPace, GoalOut, GoalDeleted, GoalsOut
  service/goals.py           (new)      resolve_account, contributed, progress, ratio, month_gap, pace, overdue_months,
                                        to_goal_out, check_goal, user_goals, order_goals, goals_out, goal_out, find_goal,
                                        find_goals, create/edit/add/delete/restore
  service/api.py                        GET /goals; POST /goals; PUT /goals/{id}; POST /goals/{id}/add;
                                        DELETE /goals/{id}; POST /goals/{id}/restore
  service/tools.py                      expenses.goal_create / goal_add / goals; goal card; log description += funds
  tests/test_expenses_goals.py   (new)  maths, storage rules, REST, isolation, erasure, schemas
  tests/test_expenses_tools.py          goal tools, card params, descriptions; 21 tools
  ui/src/main/kotlin/ExpensesApi.kt     goals(), createGoal(), saveGoal(), deleteGoal(), restoreGoal(); 6 error codes
  ui/src/main/kotlin/FundsViewModel.kt (new)  the Funds view's state and writes
  ui/src/main/kotlin/GoalLogic.kt  (new)  TET_DAYS, nextTet, ContributionDraft, GoalDraft, linkableAccounts, GoalLine,
                                        goalLine, openGoals, reachedGoals, percentOf
  ui/src/main/kotlin/FundsView.kt  (new)  fundsItems(), GoalRow, GoalBar, FundsEmpty, paceDate
  ui/src/main/kotlin/GoalSheet.kt  (new)  GoalSheet, AccountField, ContributionSlot
  ui/src/main/kotlin/LoansView.kt       DoneToggle internal, takes its label
  ui/src/main/kotlin/LoanSheet.kt       DateRow internal
  ui/src/main/kotlin/LoanLogic.kt       shownAmount internal
  ui/src/main/kotlin/ExpensesScreen.kt  ExpensesView.Funds, three-way switch, accessory, goal sheet state and wiring,
                                        reached toggle, pendingGoal, ExpensesRoute(fundsVm, openFunds)
  ui/src/main/kotlin/ExpensesAppEntry.kt  FundsTarget, GOAL_EVENTS, fundsTargetOf, 3 tool labels, goal card dispatch,
                                        Content builds FundsViewModel
  ui/src/main/kotlin/ExpensesChatCard.kt  GoalEvent, GoalCard, goalCardOf, GoalChatCard
  ui/src/main/res/values{,-vi}/strings.xml  6 error strings, 3 tool labels, the Funds strings, dataUse
  ui/src/test/kotlin/…                  GoalLogicTest, FundsViewModelTest, GoalSheetTest (new); ExpensesAppEntryTest,
                                        ExpensesChatCardTest, ExpensesScreenTest, ExpensesRouteTest extended
server/legal/privacy.html               EN + VI: funds in "Data we collect"; effective date
tools/evals/tool_routing.py             the four fund cases; seeded funds; State knows funds
tools/lint/parity_exceptions.txt        Compose-only tests in paired files
web/src/apps/expenses/                  expensesApi, expensesLogic (the GoalLogic.kt port, goalCardOf, fundsTargetOf),
                                        FundsController (new), FundsView.tsx (new), GoalSheet.tsx (new),
                                        GoalChatCard.tsx (new), AssetsView.tsx (ViewSwitch, ExpensesView), LoansView.tsx
                                        (DoneToggle), ExpensesScreen.tsx, ExpensesChatCard.tsx; tests
```

---
### Task 1: Server — goal data, the maths and the storage rules

**Files:**
- Modify: `apps/expenses/service/models.py`, `apps/expenses/app.toml`, `apps/expenses/ui/src/main/res/values/strings.xml`, `apps/expenses/ui/src/main/res/values-vi/strings.xml` (the six error strings only)
- Create: `apps/expenses/service/goals.py`
- Test: `apps/expenses/tests/test_expenses_goals.py` (new: the maths and storage part; Task 2 appends the REST tests)

**Interfaces:**
- Consumes: `accounts.check_day(day) -> None` (raises `expenses_future_date` / `expenses_date_too_old`), `accounts.user_accounts(ctx)` (assets then debts, each oldest first), `accounts.to_account_out(row)`, `budgets.plain_amount(Decimal) -> Decimal`, `categories.plain(str) -> str`, `models.to_mongo`, `models.ObjectIdStr`, `models.Money`, `models.Amount`, `models.Currency`, `models.CategoryEmoji`, `models.Day`, `models.AccountOut`, `models._STRING`.
- Produces (Tasks 2–3 rely on these exact names):
  - `models.GoalName`, `models.GoalNote`, `models.SignedAmount`, `models.GOAL_CAP = 20`, `models.CONTRIBUTION_CAP = 500`.
  - `models.Contribution{amount, date, note}`; document `models.ExpenseGoal{user_id, name, emoji, currency, target, due, account_id, contributions, created_at}` (`expenses.goals`).
  - `models.GoalIn{name, emoji, currency, target, due, account_id, contributions}`, `models.AddIn{amount, date, note}`, `models.GoalPace{per_month, months_left}`, `models.GoalOut{id, name, emoji, currency, target, due, account_id, account_name, contributions, progress, ratio, reached, pace, overdue_months}`, `models.GoalDeleted{id, goal, created_at}`, `models.GoalsOut{goals, accounts}`.
  - `goals.resolve_account(goal, accounts) -> account | None`, `goals.contributed(goal) -> Decimal`, `goals.progress(goal, account) -> Decimal`, `goals.ratio(have, target) -> Decimal`, `goals.month_gap(start, end) -> int`, `goals.pace(target, have, due, today) -> GoalPace | None`, `goals.overdue_months(target, have, due, today) -> int | None`, `goals.to_goal_out(row, accounts, today) -> GoalOut`, `goals.check_goal(body, accounts) -> None`.
  - `goals.user_goals(ctx)`, `goals.order_goals(rows, accounts)`, `goals.goals_out(ctx, today) -> GoalsOut`, `goals.goal_out(ctx, row) -> GoalOut`, `goals.find_goal(ctx, id)`, `goals.find_goals(rows, text)`.
  - `goals.create_goal(ctx, body)`, `goals.edit_goal(ctx, id, body)`, `goals.add_to_goal(ctx, row, amount, day, note)`, `goals.delete_goal(ctx, id) -> GoalDeleted`, `goals.restore_goal(ctx, id, body)`, each returning the stored `ExpenseGoal` unless noted.

- [ ] **Step 1: Write the failing maths tests**

Create `apps/expenses/tests/test_expenses_goals.py`:

```python
import sys
from datetime import UTC, date, datetime, timedelta
from decimal import Decimal
from types import SimpleNamespace

import pytest

from server.sdk import AppContext, AppError

ZONE = "Asia/Ho_Chi_Minh"
TODAY = date(2026, 10, 22)


def goals():
    return sys.modules["superin_apps.expenses.service.goals"]


def models():
    return sys.modules["superin_apps.expenses.service.models"]


def accounts():
    return sys.modules["superin_apps.expenses.service.accounts"]


def ctx(user_id: str) -> AppContext:
    return AppContext(user_id=user_id, app_id="expenses", timezone=ZONE)


def utc_today():
    # Read per test, never at import: a run that crosses midnight UTC must not compare two different days.
    return datetime.now(UTC).date()


def put(amount: str, day: date = date(2026, 10, 1), note: str | None = None):
    """One contribution, as the stored list and GoalIn hold it."""
    return models().Contribution(amount=Decimal(amount), date=day, note=note)


def stub(name="Tết", target="10000000", moves=(), account_id=None, currency="VND", due=None, created=1):
    """A goal as the pure functions read it."""
    return SimpleNamespace(
        id=f"{created:024d}",
        name=name,
        emoji=None,
        currency=currency,
        target=Decimal(target),
        due=due,
        account_id=account_id,
        contributions=[put(a) for a in moves],
        created_at=datetime(2026, 10, created, tzinfo=UTC),
    )


def acct(id_="a" * 24, kind="asset", currency="VND", balance="3000000", name="VCB"):
    """An account as resolve_account and progress read it."""
    return SimpleNamespace(id=id_, name=name, kind=kind, currency=currency, balance=Decimal(balance))


async def test_progress_is_the_linked_accounts_balance_else_the_sum_of_contributions(expenses_client):
    g = goals()
    vcb = acct()
    unlinked = stub(moves=("2000000", "-500000"))
    linked = stub(moves=("2000000",), account_id="a" * 24)
    assert g.progress(unlinked, g.resolve_account(unlinked, [vcb])) == Decimal(1500000)
    assert g.progress(linked, g.resolve_account(linked, [vcb])) == Decimal(3000000)
    out = g.to_goal_out(linked, [vcb], TODAY)
    assert (out.account_id, out.account_name, out.progress) == ("a" * 24, "VCB", Decimal(3000000))


async def test_an_account_gone_turned_debt_or_in_another_currency_reads_as_unlinked(expenses_client):
    g = goals()
    linked = stub(moves=("700000",), account_id="a" * 24)
    for held in ([], [acct(kind="debt")], [acct(currency="USD")], [acct(id_="b" * 24)]):
        assert g.resolve_account(linked, held) is None
        out = g.to_goal_out(linked, held, TODAY)
        assert (out.account_id, out.account_name, out.progress) == (None, None, Decimal(700000))


async def test_the_ratio_is_clamped_floored_to_four_places_and_reached_flips_both_ways(expenses_client):
    g = goals()
    assert str(g.ratio(Decimal(1), Decimal(3))) == "0.3333"
    assert str(g.ratio(Decimal(2), Decimal(3))) == "0.6666"
    assert str(g.ratio(Decimal(5), Decimal(4))) == "1.0000"
    assert g.ratio(Decimal(-5), Decimal(4)) == Decimal(0)
    vcb = acct(balance="10000000")
    linked = stub(account_id="a" * 24)
    out = g.to_goal_out(linked, [vcb], TODAY)
    assert (out.reached, str(out.ratio), out.pace, out.overdue_months) == (True, "1.0000", None, None)
    # A reached goal whose progress drops goes back to the open ones (spec "Settled").
    vcb.balance = Decimal("9999999")
    out = g.to_goal_out(linked, [vcb], TODAY)
    assert (out.reached, str(out.ratio)) == (False, "0.9999")


async def test_the_pace_counts_this_month_and_rounds_up_to_a_whole_unit(expenses_client):
    g = goals()
    # October to February is five months, this one counted: (10,000,000 - 3,330,000) / 5 (spec §4.2's example).
    p = g.pace(Decimal("10000000"), Decimal("3330000"), date(2027, 2, 6), TODAY)
    assert (p.months_left, str(p.per_month)) == (5, "1334000")
    # USD rounds up to whole dollars.
    assert g.pace(Decimal("1000"), Decimal("0"), date(2027, 1, 31), TODAY).per_month == Decimal(250)
    assert str(g.pace(Decimal("1000.50"), Decimal("0.25"), date(2027, 1, 31), TODAY).per_month) == "251"
    # Due today: one month left, the whole gap.
    p = g.pace(Decimal("900"), Decimal("100"), TODAY, TODAY)
    assert (p.months_left, p.per_month) == (1, Decimal(800))
    # No pace without a date, once reached, or once overdue.
    assert g.pace(Decimal("900"), Decimal("100"), None, TODAY) is None
    assert g.pace(Decimal("900"), Decimal("900"), date(2027, 2, 6), TODAY) is None
    assert g.pace(Decimal("900"), Decimal("100"), TODAY - timedelta(days=1), TODAY) is None


async def test_an_unreached_goal_past_its_date_is_at_least_a_month_overdue(expenses_client):
    g = goals()
    assert g.overdue_months(Decimal(5), Decimal(0), date(2026, 10, 21), TODAY) == 1
    assert g.overdue_months(Decimal(5), Decimal(0), date(2026, 8, 31), TODAY) == 2
    assert g.overdue_months(Decimal(5), Decimal(0), date(2025, 10, 22), TODAY) == 12
    assert g.overdue_months(Decimal(5), Decimal(0), TODAY, TODAY) is None
    assert g.overdue_months(Decimal(5), Decimal(5), date(2026, 8, 31), TODAY) is None
    assert g.overdue_months(Decimal(5), Decimal(0), None, TODAY) is None


async def test_open_goals_come_soonest_due_first_then_reached_ones_newest_first(expenses_client):
    full = ("10000000",)
    rows = [
        stub("A", created=1),
        stub("B", created=2, due=date(2027, 2, 6)),
        stub("C", created=3, moves=full),
        stub("D", created=4, due=date(2026, 12, 1)),
        stub("E", created=5, moves=full),
        stub("F", created=6),
        # Reached through its account's balance.
        stub("G", created=7, account_id="a" * 24),
    ]
    held = [acct(balance="20000000")]
    assert [r.name for r in goals().order_goals(rows, held)] == ["D", "B", "A", "F", "G", "E", "C"]
    # Without the account, G reads unlinked and empty: open and undated, newest of the undated, so still after F.
    assert [r.name for r in goals().order_goals(rows, [])] == ["D", "B", "A", "F", "G", "E", "C"]


async def test_a_fund_is_found_by_id_or_by_its_name_without_a_fund_word(expenses_client):
    rows = [stub("Tết", created=1), stub("Quỹ khẩn cấp", created=2), stub("Emergency", created=3)]
    find = goals().find_goals
    assert find(rows, "tet") == [rows[0]]
    assert find(rows, "quỹ Tết") == [rows[0]]
    assert find(rows, "khan cap") == [rows[1]]
    assert find(rows, "Quy khan cap") == [rows[1]]
    assert find(rows, "emergency fund") == [rows[2]]
    assert find(rows, rows[1].id) == [rows[1]]
    assert find(rows, "Laptop") == []
```

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses/tests/test_expenses_goals.py -q -p no:cacheprovider`. Expected: FAIL with `KeyError: 'superin_apps.expenses.service.goals'`.

- [ ] **Step 2: Write the failing storage tests**

Append to `apps/expenses/tests/test_expenses_goals.py`:

```python
async def make_account(c, currency="VND", kind="asset", name="VCB", balance="3000000") -> str:
    row = await accounts().create_account(
        c,
        models().AccountIn(
            name=name,
            emoji=None,
            kind=kind,
            type="bank" if kind == "asset" else "credit_card",
            currency=currency,
            balance=Decimal(balance),
            as_of=utc_today(),
        ),
    )
    return str(row.id)


def goal_in(**overrides):
    fields = {
        "name": "Tết",
        "emoji": "🧧",
        "currency": "VND",
        "target": Decimal("10000000"),
        "due": None,
        "account_id": None,
        "contributions": [],
    }
    return models().GoalIn(**(fields | overrides))


async def test_a_goal_stores_its_contributions_in_date_order_plain_and_an_empty_note_as_none(
    expenses_client, expenses_user
):
    g, c, t = goals(), ctx(expenses_user), utc_today()
    row = await g.create_goal(
        c,
        goal_in(
            target=Decimal("2E+7"),
            contributions=[
                put("1E+6", t, "  "),
                put("-2E+5", t - timedelta(days=3), "rút"),
                put("5E+5", t - timedelta(days=9)),
            ],
        ),
    )
    assert str(row.target) == "20000000"
    assert [(str(x.amount), x.date, x.note) for x in row.contributions] == [
        ("500000", t - timedelta(days=9), None),
        ("-200000", t - timedelta(days=3), "rút"),
        ("1000000", t, None),
    ]
    assert g.contributed(row) == Decimal(1300000)


async def test_a_goal_never_takes_out_more_than_it_holds_and_dates_every_contribution(expenses_client, expenses_user):
    g, c, t = goals(), ctx(expenses_user), utc_today()
    for body, code in [
        (goal_in(contributions=[put("-1", t)]), "expenses_goal_overdrawn"),
        (goal_in(contributions=[put("500000", t), put("-500001", t - timedelta(days=5))]), "expenses_goal_overdrawn"),
        (goal_in(contributions=[put("1", t + timedelta(days=2))]), "expenses_future_date"),
        (goal_in(contributions=[put("1", date(1999, 12, 31))]), "expenses_date_too_old"),
    ]:
        with pytest.raises(AppError) as e:
            await g.create_goal(c, body)
        assert (e.value.code, e.value.status_code) == (code, 422)
    # Only the final sum counts: a withdrawal dated before a deposit logged later passes.
    ok = await g.create_goal(c, goal_in(contributions=[put("-500000", t - timedelta(days=5)), put("500000", t)]))
    assert g.contributed(ok) == 0
    # A due date may be any day, past or far ahead.
    assert (await g.create_goal(c, goal_in(due=date(2001, 1, 1)))).due == date(2001, 1, 1)


async def test_a_link_must_be_one_of_the_users_asset_accounts_in_the_goals_currency(expenses_client, expenses_user):
    g, c = goals(), ctx(expenses_user)
    vcb = await make_account(c)
    usd = await make_account(c, currency="USD", name="Chase")
    visa = await make_account(c, kind="debt", name="Visa")
    someone_elses = await make_account(ctx("someone-else"))
    for account_id in (usd, visa, someone_elses, "f" * 24):
        with pytest.raises(AppError) as e:
            await g.create_goal(c, goal_in(account_id=account_id))
        assert (e.value.code, e.value.status_code) == ("expenses_goal_account", 422)
    row = await g.create_goal(c, goal_in(account_id=vcb))
    assert g.to_goal_out(row, await accounts().user_accounts(c), TODAY).progress == Decimal(3000000)
    # Two goals may link one account; both read its whole balance.
    assert (await g.create_goal(c, goal_in(name="Laptop", account_id=vcb))).account_id == vcb


async def test_the_goal_past_the_cap_is_refused_and_a_restore_counts(expenses_client, expenses_user, monkeypatch):
    g, c = goals(), ctx(expenses_user)
    monkeypatch.setattr(g, "GOAL_CAP", 2)
    first = await g.create_goal(c, goal_in())
    await g.create_goal(c, goal_in(name="Laptop"))
    with pytest.raises(AppError) as e:
        await g.create_goal(c, goal_in(name="Xe"))
    assert (e.value.code, e.value.status_code) == ("expenses_goal_limit", 409)
    gone = await g.delete_goal(c, str(first.id))
    await g.create_goal(c, goal_in(name="Xe"))
    with pytest.raises(AppError) as e:
        await g.restore_goal(c, str(first.id), gone)
    assert e.value.code == "expenses_goal_limit"
    assert (models().GOAL_CAP, models().CONTRIBUTION_CAP) == (20, 500)


async def test_add_records_one_more_contribution_and_refuses_a_linked_goal_an_overdraw_and_a_full_list(
    expenses_client, expenses_user, monkeypatch
):
    g, c, t = goals(), ctx(expenses_user), utc_today()
    monkeypatch.setattr(g, "CONTRIBUTION_CAP", 2)
    row = await g.create_goal(c, goal_in())
    row = await g.add_to_goal(c, row, Decimal("2000000"), t, "lương")
    row = await g.add_to_goal(c, row, Decimal("-500000"), t - timedelta(days=1), None)
    assert [(x.amount, x.note) for x in row.contributions] == [(Decimal(-500000), None), (Decimal(2000000), "lương")]
    with pytest.raises(AppError) as e:
        await g.add_to_goal(c, row, Decimal("1"), t, None)
    assert (e.value.code, e.value.status_code) == ("expenses_contributions_full", 409)
    fresh = await g.create_goal(c, goal_in(name="Laptop"))
    for amount, day, code in [("-1", t, "expenses_goal_overdrawn"), ("1", t + timedelta(days=2), "expenses_future_date")]:
        with pytest.raises(AppError) as e:
            await g.add_to_goal(c, fresh, Decimal(amount), day, None)
        assert (e.value.code, e.value.status_code) == (code, 422)
    linked = await g.create_goal(c, goal_in(name="Nhà", account_id=await make_account(c)))
    with pytest.raises(AppError) as e:
        await g.add_to_goal(c, linked, Decimal("1"), t, None)
    assert (e.value.code, e.value.status_code) == ("expenses_goal_linked", 409)


async def test_a_goal_whose_account_is_gone_reads_unlinked_takes_contributions_and_relinks_on_its_undo(
    expenses_client, expenses_user
):
    g, c, t = goals(), ctx(expenses_user), utc_today()
    vcb = await make_account(c)
    row = await g.create_goal(c, goal_in(account_id=vcb, contributions=[put("100000", t)]))
    gone = await accounts().delete_account(c, vcb)
    row = await g.add_to_goal(c, row, Decimal("50000"), t, None)
    out = g.to_goal_out(row, await accounts().user_accounts(c), TODAY)
    assert (out.account_id, out.progress) == (None, Decimal(150000))
    # Deleting the account wrote nothing to the goal, so its Undo relinks it (spec §1.1).
    await accounts().restore_account(c, vcb, gone)
    out = g.to_goal_out(row, await accounts().user_accounts(c), TODAY)
    assert (out.account_id, out.progress) == (vcb, Decimal(3000000))


async def test_an_edit_replaces_the_goal_keeps_its_currency_and_its_contributions_through_a_link(
    expenses_client, expenses_user
):
    g, c, t = goals(), ctx(expenses_user), utc_today()
    vcb = await make_account(c)
    row = await g.create_goal(c, goal_in(contributions=[put("100000", t)]))
    linked = await g.edit_goal(
        c,
        str(row.id),
        goal_in(name="Tết 2027", emoji=None, due=date(2027, 2, 6), account_id=vcb, contributions=row.contributions),
    )
    assert (linked.name, linked.emoji, linked.due, linked.account_id, len(linked.contributions)) == (
        "Tết 2027",
        None,
        date(2027, 2, 6),
        vcb,
        1,
    )
    unlinked = await g.edit_goal(c, str(row.id), goal_in(contributions=linked.contributions))
    assert (unlinked.account_id, [x.amount for x in unlinked.contributions]) == (None, [Decimal(100000)])
    assert unlinked.created_at == row.created_at
    with pytest.raises(AppError) as e:
        await g.edit_goal(c, str(row.id), goal_in(currency="USD"))
    assert (e.value.code, e.value.status_code) == ("expenses_goal_currency", 422)
    with pytest.raises(AppError) as e:
        await g.edit_goal(c, "f" * 24, goal_in())
    assert e.value.code == "expenses_not_found"


async def test_goal_storage_is_per_user(expenses_client, expenses_user):
    g = goals()
    row = await g.create_goal(ctx(expenses_user), goal_in())
    assert await g.user_goals(ctx("someone-else")) == []
    with pytest.raises(AppError) as e:
        await g.find_goal(ctx("someone-else"), str(row.id))
    assert e.value.code == "expenses_not_found"


async def test_a_deleted_goal_comes_back_from_its_body_identical(expenses_client, expenses_user):
    g, c, t = goals(), ctx(expenses_user), utc_today()
    row = await g.create_goal(
        c,
        goal_in(
            due=t + timedelta(days=90),
            contributions=[put("100000", t - timedelta(days=3), "lương"), put("-5000", t)],
        ),
    )
    gone = await g.delete_goal(c, str(row.id))
    assert await g.user_goals(c) == []
    back = await g.restore_goal(c, str(row.id), gone)
    assert back.model_dump() == row.model_dump()
    assert [r.model_dump() for r in await g.user_goals(c)] == [row.model_dump()]


async def test_a_restore_whose_account_is_gone_comes_back_unlinked(expenses_client, expenses_user):
    g, c = goals(), ctx(expenses_user)
    vcb = await make_account(c)
    row = await g.create_goal(c, goal_in(account_id=vcb))
    gone = await g.delete_goal(c, str(row.id))
    assert gone.goal.account_id == vcb
    await accounts().delete_account(c, vcb)
    assert (await g.restore_goal(c, str(row.id), gone)).account_id is None
```

Run the same command. Expected: FAIL (no `goals` module).

- [ ] **Step 3: Models**

In `apps/expenses/service/models.py`:

Replace the pydantic import:

```python
from pydantic import AfterValidator, BaseModel, Field, StringConstraints, WithJsonSchema
```

After `REPAYMENT_CAP = 200`, add:

```python


# A fund (spec §1.1). Names need not be unique.
GoalName = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=40)]
# Empty is no note: goals.py stores it as None.
GoalNote = Annotated[str, StringConstraints(strip_whitespace=True, max_length=100)]


def _non_zero(value):
    if value == 0:
        raise ValueError("a contribution is never 0")
    return value


# Money into a fund (+) or out of it (−) (spec §1.1): never 0, and as large as an Amount either way.
SignedAmount = Annotated[DecimalAnnotation, Field(max_digits=12, decimal_places=2), AfterValidator(_non_zero), *_STRING]
# ponytail: flat caps (spec §1.1). One goal more → expenses_goal_limit, a restore counted; one contribution more →
# expenses_contributions_full, so a delete can always hand the whole goal back, and a restore body stays bounded.
GOAL_CAP = 20
CONTRIBUTION_CAP = 500
```

After the `Repayment` class, add:

```python


class Contribution(BaseModel):
    """Money put into an unlinked fund or taken out of it (spec §1.1): stored inside the goal, sent in GoalIn and
    answered in GoalOut. Both a request and a response field: no default."""

    amount: SignedAmount
    # The user's local date; never in the future.
    date: Day
    note: GoalNote | None
```

After the `ExpenseLoan` class (before `class CategoryIn`), add:

```python
class ExpenseGoal(Document):
    """A fund the user saves toward (spec §1.1). Progress, ratio, pace and reached are derived when read, never stored,
    and so is whether `account_id` still resolves. Nothing about a goal moves an account's balance or the net worth."""

    user_id: str
    name: str
    # None: the clients draw 🎯.
    emoji: str | None = None
    # Fixed at creation.
    currency: str
    target: Money
    # Any day, or none.
    due: Day | None = None
    # The linked asset account; None is unlinked. Kept as written: a read resolves it (spec §1.1).
    account_id: str | None = None
    # Date order. Kept while linked, and ignored then.
    contributions: list[Contribution] = Field(default_factory=list)
    created_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "expenses.goals"
        indexes = [IndexModel([("user_id", 1), ("created_at", 1)])]


```

After `LoanDeleted` (before `class MonthNet`), add:

```python
class GoalIn(BaseModel):
    """POST /goals and PUT /goals/{id} (spec §3): the whole goal. Every field required, the nullable ones too: the
    generated Kotlin leaves a defaulted property out of the body."""

    name: GoalName
    emoji: CategoryEmoji | None
    currency: Currency
    target: Amount
    due: Day | None
    account_id: ObjectIdStr | None
    contributions: Annotated[list[Contribution], Field(max_length=CONTRIBUTION_CAP)]


class AddIn(BaseModel):
    """POST /goals/{id}/add (spec §3): one contribution more, + in or − out."""

    amount: SignedAmount
    date: Day
    note: GoalNote | None


class GoalPace(BaseModel):
    """What a dated, unreached goal must save each month to make its date (spec §2)."""

    per_month: Money
    # This month counted.
    months_left: int


class GoalOut(BaseModel):
    """Also inside GoalDeleted, a request body: no defaulted field. Everything from `account_name` on but
    `contributions` is derived; a restore recomputes it."""

    id: str
    name: str
    emoji: str | None
    currency: str
    target: Money
    due: Day | None
    # None when it does not resolve (spec §1.1).
    account_id: str | None
    account_name: str | None
    # Date order.
    contributions: Annotated[list[Contribution], Field(max_length=CONTRIBUTION_CAP)]
    progress: Money
    # 0..1 at 4 places: the bar's fill, which the clients only draw.
    ratio: Money
    reached: bool
    pace: GoalPace | None
    overdue_months: int | None


class GoalDeleted(BaseModel):
    """What DELETE /goals/{id} answers and the only body its restore takes (spec §3). Every field required: it is both
    a response and a request body."""

    id: ObjectIdStr
    goal: GoalOut
    # Kept on restore, so the goal comes back in its place.
    created_at: UtcMillis


```

After `AssetsOut` (before `def to_out`), add:

```python
class GoalsOut(BaseModel):
    """GET /goals (spec §3). Response only."""

    # Open goals by due date, then reached ones, newest first (spec §2).
    goals: list[GoalOut]
    # Every asset account, in every currency: the sheet's link picker filters them to the goal's.
    accounts: list[AccountOut]


```

Replace the `DOCUMENTS` line:

```python
DOCUMENTS = [Expense, ExpenseCategory, ExpenseBudget, ExpenseAccount, AccountSnapshot, ExpenseLoan, ExpenseGoal]
```

- [ ] **Step 4: The manifest**

In `apps/expenses/app.toml`, replace the `collections` line:

```toml
collections = ["expenses.expenses", "expenses.categories", "expenses.budgets", "expenses.accounts", "expenses.snapshots", "expenses.loans", "expenses.goals"]
```

- [ ] **Step 5: `apps/expenses/service/goals.py`**

```python
"""Funds and savings goals (spec §1.1, §2): a goal's progress is a linked asset account's balance, or the sum of the
money the user recorded into it. Progress, ratio, pace and reached are derived when read, never stored, and so is
whether the link still holds. Nothing here moves an account's balance or the net worth: a goal earmarks money the net
worth already counts."""

import re
from datetime import UTC, date, datetime
from decimal import ROUND_CEILING, ROUND_FLOOR, Decimal

from pydantic import ValidationError

from server.sdk import AppContext, AppError

from .accounts import check_day, to_account_out, user_accounts
from .budgets import plain_amount
from .categories import plain
from .models import (
    CONTRIBUTION_CAP,
    GOAL_CAP,
    Contribution,
    ExpenseGoal,
    GoalDeleted,
    GoalIn,
    GoalOut,
    GoalPace,
    GoalsOut,
    to_mongo,
)

# ratio's places on the wire (spec §3).
_RATIO_PLACES = Decimal("0.0001")
# What a fund's name may carry around it that is not its name, once plain(): "quỹ Tết" is the fund "Tết" (deviation 7).
_FUND_WORDS = re.compile(r"^quy\s+|\s+fund$")


def _not_found() -> AppError:
    return AppError("expenses_not_found", status_code=404)


def resolve_account(goal, accounts: list):
    """Spec §1.1's read-time resolution: the goal's account while it is still one of the user's asset accounts in the
    goal's currency, else None, and the goal reads as unlinked. Deleting an account writes nothing here, so its Undo
    relinks the goal."""
    if goal.account_id is None:
        return None
    return next(
        (a for a in accounts if str(a.id) == goal.account_id and a.kind == "asset" and a.currency == goal.currency),
        None,
    )


def contributed(goal) -> Decimal:
    """Σ contributions, each signed."""
    return plain_amount(sum((c.amount for c in goal.contributions), Decimal(0)))


def progress(goal, account) -> Decimal:
    """Spec §2: a resolved account's balance, else Σ contributions."""
    return account.balance if account is not None else contributed(goal)


def ratio(have: Decimal, target: Decimal) -> Decimal:
    """clamp(progress ÷ target, 0, 1), floored to 4 places (spec §2, §3, deviation 2): a bar never reads full before
    the goal is reached."""
    return min(max(have / target, Decimal(0)), Decimal(1)).quantize(_RATIO_PLACES, ROUND_FLOOR)


def month_gap(start: date, end: date) -> int:
    """Calendar months from start's month to end's: October to February is 4."""
    return (end.year * 12 + end.month) - (start.year * 12 + start.month)


def pace(target: Decimal, have: Decimal, due: date | None, today: date) -> GoalPace | None:
    """Spec §2: a dated, unreached goal due today or later saves what is left over the months left, this month counted,
    rounded up to the whole unit, which is 1 in every currency (deviation 2)."""
    if due is None or have >= target or due < today:
        return None
    months_left = month_gap(today, due) + 1
    per_month = ((target - have) / months_left).to_integral_value(ROUND_CEILING)
    return GoalPace(per_month=plain_amount(per_month), months_left=months_left)


def overdue_months(target: Decimal, have: Decimal, due: date | None, today: date) -> int | None:
    """Spec §2: a dated, unreached goal past its date is at least one month overdue."""
    if due is None or have >= target or due >= today:
        return None
    return max(1, month_gap(due, today))


def to_goal_out(row, accounts: list, today: date) -> GoalOut:
    account = resolve_account(row, accounts)
    have = progress(row, account)
    return GoalOut(
        id=str(row.id),
        name=row.name,
        emoji=row.emoji,
        currency=row.currency,
        target=row.target,
        due=row.due,
        account_id=None if account is None else str(account.id),
        account_name=None if account is None else account.name,
        contributions=row.contributions,
        progress=have,
        ratio=ratio(have, row.target),
        reached=have >= row.target,
        pace=pace(row.target, have, row.due, today),
        overdue_months=overdue_months(row.target, have, row.due, today),
    )


def check_goal(body: GoalIn, accounts: list) -> None:
    """Spec §1.1: every contribution dated as every write is, a link only to one of the user's asset accounts in the
    goal's currency, and never more taken out than put in, counted at the end (a withdrawal dated before a deposit
    logged later passes)."""
    for c in body.contributions:
        check_day(c.date)
    if body.account_id is not None and resolve_account(body, accounts) is None:
        raise AppError("expenses_goal_account", status_code=422)
    if contributed(body) < 0:
        raise AppError("expenses_goal_overdrawn", status_code=422)


def _contributions(rows) -> list[dict]:
    # Date order, stable, each amount plain and an empty note none: the stored list is what GoalOut answers.
    return [
        {"amount": plain_amount(c.amount), "date": c.date, "note": c.note or None}
        for c in sorted(rows, key=lambda c: c.date)
    ]


def _fields(body: GoalIn) -> dict:
    return {
        "name": body.name,
        "emoji": body.emoji,
        "currency": body.currency,
        "target": plain_amount(body.target),
        "due": body.due,
        "account_id": body.account_id,
        "contributions": _contributions(body.contributions),
    }


async def user_goals(ctx: AppContext) -> list[ExpenseGoal]:
    """Every goal of the user's, oldest first: at most GOAL_CAP."""
    return await ctx.repo(ExpenseGoal).find().sort("created_at", "_id").to_list()


def order_goals(rows: list, accounts: list) -> list:
    """Spec §2's orders: open goals by due date, soonest first and undated last, ties oldest first; then reached ones,
    newest first."""
    reached = {str(r.id) for r in rows if progress(r, resolve_account(r, accounts)) >= r.target}
    open_ = sorted(
        (r for r in rows if str(r.id) not in reached),
        key=lambda r: (r.due is None, r.due or date.max, r.created_at, str(r.id)),
    )
    done = sorted((r for r in rows if str(r.id) in reached), key=lambda r: (r.created_at, str(r.id)), reverse=True)
    return open_ + done


async def goals_out(ctx: AppContext, today: date) -> GoalsOut:
    """GET /goals (spec §3): every goal in §2's order, and every asset account for the sheet's link picker."""
    accounts = await user_accounts(ctx)
    return GoalsOut(
        goals=[to_goal_out(r, accounts, today) for r in order_goals(await user_goals(ctx), accounts)],
        accounts=[to_account_out(a) for a in accounts if a.kind == "asset"],
    )


async def goal_out(ctx: AppContext, row: ExpenseGoal) -> GoalOut:
    """One goal after a REST write, its pace dated by the server's UTC day (deviation 3): the clients reload the list
    with their own day."""
    return to_goal_out(row, await user_accounts(ctx), datetime.now(UTC).date())


async def find_goal(ctx: AppContext, goal_id: str) -> ExpenseGoal:
    row = await ctx.repo(ExpenseGoal).get(goal_id)
    if row is None:
        raise _not_found()
    return row


def _bare(name: str) -> str:
    return _FUND_WORDS.sub("", plain(name))


def find_goals(rows: list, text: str) -> list:
    """A goal by its id, else every goal whose name matches ignoring case, accents, spacing, and a "quỹ" before it or a
    "fund" after it (spec §5.1, deviation 7). Names are not unique, so this may be several."""
    by_id = [r for r in rows if str(r.id) == text]
    if by_id:
        return by_id
    wanted = _bare(text)
    return [r for r in rows if _bare(r.name) == wanted]


async def create_goal(ctx: AppContext, body: GoalIn) -> ExpenseGoal:
    check_goal(body, await user_accounts(ctx))
    if await ctx.repo(ExpenseGoal).count() >= GOAL_CAP:
        raise AppError("expenses_goal_limit", status_code=409)
    return await ctx.repo(ExpenseGoal).insert(**_fields(body))


async def edit_goal(ctx: AppContext, goal_id: str, body: GoalIn) -> ExpenseGoal:
    """PUT: the whole goal (spec §3). The currency is fixed at creation; linking or unlinking keeps the contributions
    the body carries."""
    row = await find_goal(ctx, goal_id)
    if body.currency != row.currency:
        raise AppError("expenses_goal_currency", status_code=422)
    check_goal(body, await user_accounts(ctx))
    updated = await ctx.repo(ExpenseGoal).update(goal_id, to_mongo(_fields(body)))
    if updated is None:
        raise _not_found()  # deleted meanwhile
    return updated


async def add_to_goal(ctx: AppContext, row: ExpenseGoal, amount: Decimal, day: date, note: str | None) -> ExpenseGoal:
    """One contribution more (spec §3): expenses.goal_add's write. A linked goal's progress is its account's balance, so
    nothing is recorded into it while the link resolves (deviation 5).

    ponytail: read, then write the whole list, as loans.repay; two adds landing at the same moment could pass the
    overdraw check together. Each client sends one write at a time.
    """
    check_day(day)
    if resolve_account(row, await user_accounts(ctx)) is not None:
        raise AppError("expenses_goal_linked", status_code=409)
    if len(row.contributions) >= CONTRIBUTION_CAP:
        raise AppError("expenses_contributions_full", status_code=409)
    if contributed(row) + amount < 0:
        raise AppError("expenses_goal_overdrawn", status_code=422)
    listed = [*row.contributions, Contribution(amount=amount, date=day, note=note or None)]
    updated = await ctx.repo(ExpenseGoal).update(str(row.id), to_mongo({"contributions": _contributions(listed)}))
    if updated is None:
        raise _not_found()
    return updated


async def delete_goal(ctx: AppContext, goal_id: str) -> GoalDeleted:
    # The answer is built before anything is deleted: should it fail, the goal stays.
    row = await find_goal(ctx, goal_id)
    out = GoalDeleted(id=str(row.id), goal=await goal_out(ctx, row), created_at=row.created_at)
    if await ctx.repo(ExpenseGoal).delete(goal_id) is None:
        raise _not_found()  # deleted meanwhile
    return out


async def restore_goal(ctx: AppContext, goal_id: str, body: GoalDeleted) -> ExpenseGoal:
    if body.id != goal_id or body.goal.id != goal_id:
        raise _not_found()
    g = body.goal
    # The body is the client's word: check all of it before restore() claims the one-time marker, so a rejected body
    # leaves the Undo usable.
    try:
        fields = GoalIn(
            name=g.name,
            emoji=g.emoji,
            currency=g.currency,
            target=g.target,
            due=g.due,
            account_id=g.account_id,
            contributions=g.contributions,
        )
    except ValidationError:
        raise _not_found() from None
    accounts = await user_accounts(ctx)
    # A link whose account has gone since the delete comes back unlinked: the Undo is the fund's (deviation 6).
    if fields.account_id is not None and resolve_account(fields, accounts) is None:
        fields = fields.model_copy(update={"account_id": None})
    check_goal(fields, accounts)
    if await ctx.repo(ExpenseGoal).count() >= GOAL_CAP:
        raise AppError("expenses_goal_limit", status_code=409)
    # ScopedRepo.restore brings back only a goal this user deleted, once (wave-2 §1.4).
    row = await ctx.repo(ExpenseGoal).restore(goal_id, **_fields(fields), created_at=body.created_at)
    if row is None:
        raise _not_found()
    return row
```

- [ ] **Step 6: The six error strings**

`check_isolation` fails on an `AppError` code without a string of its name, so the strings land with the codes. In `apps/expenses/ui/src/main/res/values/strings.xml`, after `expenses_repayments_full`:

```xml
    <string name="expenses_goal_limit">You can keep up to 20 funds.</string>
    <string name="expenses_contributions_full">This fund has all the entries it can hold. Edit one of them instead.</string>
    <string name="expenses_goal_overdrawn">You can\'t take out more than the fund holds.</string>
    <string name="expenses_goal_account">Pick an asset account in the fund\'s currency.</string>
    <string name="expenses_goal_linked">This fund follows an account\'s balance. Update that account instead.</string>
    <string name="expenses_goal_currency">A fund\'s currency can\'t change.</string>
```

In `values-vi/strings.xml`, after `expenses_repayments_full`:

```xml
    <string name="expenses_goal_limit">Bạn có thể giữ tối đa 20 quỹ.</string>
    <string name="expenses_contributions_full">Quỹ này đã đủ số lần ghi tối đa. Hãy sửa một lần ghi đã có.</string>
    <string name="expenses_goal_overdrawn">Không thể rút nhiều hơn số tiền quỹ đang có.</string>
    <string name="expenses_goal_account">Hãy chọn một tài khoản tài sản cùng loại tiền với quỹ.</string>
    <string name="expenses_goal_linked">Quỹ này theo số dư một tài khoản. Hãy cập nhật tài khoản đó.</string>
    <string name="expenses_goal_currency">Không thể đổi loại tiền của quỹ.</string>
```

`web/src/generated/strings` catches up when Task 3 runs codegen.

- [ ] **Step 7: Run the tests and the linters**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses -q -p no:cacheprovider`. Expected: PASS, the loans and accounts tests included.
Run: `~/.local/bin/uv.exe run ruff format apps/expenses` (it wraps the long test lines), then `~/.local/bin/uv.exe run ruff check apps/expenses`, `~/.local/bin/uv.exe run ruff format --check apps/expenses`, `~/.local/bin/uv.exe run python tools/lint/check_isolation.py`. Expected: clean.

- [ ] **Step 8: Commit**

```bash
git add apps/expenses/app.toml apps/expenses/service/models.py apps/expenses/service/goals.py apps/expenses/tests/test_expenses_goals.py apps/expenses/ui/src/main/res/values/strings.xml apps/expenses/ui/src/main/res/values-vi/strings.xml
git diff --cached --stat
git commit -m "feat(expenses): funds with contributions, linked accounts and the pace maths

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 2: Server — the goal endpoints and the privacy page

**Files:**
- Modify: `apps/expenses/service/api.py`, `server/legal/privacy.html`
- Test: `apps/expenses/tests/test_expenses_goals.py` (append the REST part)

**Interfaces:**
- Consumes: Task 1's `goals.goals_out`, `goal_out`, `create_goal`, `edit_goal`, `find_goal`, `add_to_goal`, `delete_goal`, `restore_goal`; `models.GoalIn`, `AddIn`, `GoalOut`, `GoalDeleted`, `GoalsOut`; `api._check_today`.
- Produces (the clients rely on these exact routes and bodies):
  - `GET /v1/apps/expenses/goals?today=` → `GoalsOut`. `today` is optional; out of range → 422 `expenses_bad_day`.
  - `POST /v1/apps/expenses/goals` (`GoalIn`) → 201 `GoalOut`.
  - `PUT /v1/apps/expenses/goals/{goal_id}` (`GoalIn`) → `GoalOut`.
  - `POST /v1/apps/expenses/goals/{goal_id}/add` (`AddIn`) → `GoalOut`.
  - `DELETE /v1/apps/expenses/goals/{goal_id}` → `GoalDeleted`.
  - `POST /v1/apps/expenses/goals/{goal_id}/restore` (`GoalDeleted`) → `GoalOut`.
  - `goal_id` is 24 hex characters, else 422; an unknown or another user's id → 404 `expenses_not_found`.

- [ ] **Step 1: Write the failing REST tests**

In `apps/expenses/tests/test_expenses_goals.py`, add to the imports:

```python
from pathlib import Path

from server.account import delete_declared_plugin_data
from server.loader import discover_app_collections
from server.models import User
```

Append:

```python
GOALS = "/v1/apps/expenses/goals"
ACCOUNTS = "/v1/apps/expenses/accounts"


def body(**overrides) -> dict:
    fields = {
        "name": "Tết",
        "emoji": "🧧",
        "currency": "VND",
        "target": "10000000",
        "due": None,
        "account_id": None,
        "contributions": [],
    }
    return fields | overrides


def given(amount: str, day: date | None = None, note: str | None = None) -> dict:
    return {"amount": amount, "date": (day or utc_today()).isoformat(), "note": note}


async def create(client, **overrides) -> dict:
    r = await client.post(GOALS, json=body(**overrides))
    assert r.status_code == 201, r.text
    return r.json()


async def open_account(client, headers=None, **overrides) -> dict:
    account = {
        "name": "VCB",
        "emoji": None,
        "kind": "asset",
        "type": "bank",
        "currency": "VND",
        "balance": "3000000",
        "as_of": utc_today().isoformat(),
    }
    r = await client.post(ACCOUNTS, json=account | overrides, headers=headers)
    assert r.status_code == 201, r.text
    return r.json()


def months_to(due: date, today: date) -> int:
    # This month counted: the spec §2 definition, written out independently of goals.month_gap.
    return (due.year - today.year) * 12 + due.month - today.month + 1


async def test_creating_a_fund_answers_the_whole_goal_with_its_derived_figures(expenses_client):
    t = utc_today()
    out = await create(expenses_client, name="  Tết  ", contributions=[given("1000000", t, "lương")])
    assert out == {
        "id": out["id"],
        "name": "Tết",
        "emoji": "🧧",
        "currency": "VND",
        "target": "10000000",
        "due": None,
        "account_id": None,
        "account_name": None,
        "contributions": [{"amount": "1000000", "date": t.isoformat(), "note": "lương"}],
        "progress": "1000000",
        "ratio": "0.1000",
        "reached": False,
        "pace": None,
        "overdue_months": None,
    }
    due = date(t.year + 1, 12, 31)
    dated = await create(expenses_client, name="Laptop", due=due.isoformat(), contributions=[given("1000000", t)])
    page = (await expenses_client.get(GOALS, params={"today": t.isoformat()})).json()
    months = months_to(due, t)
    assert [g["name"] for g in page["goals"]] == ["Laptop", "Tết"]
    assert page["goals"][0]["pace"] == {"per_month": str(-(-9000000 // months)), "months_left": months}
    assert page["goals"][0]["id"] == dated["id"]


async def test_the_funds_read_lists_open_goals_by_due_date_then_reached_ones_and_every_asset_account(
    expenses_client,
):
    t = utc_today()
    vcb = await open_account(expenses_client)
    chase = await open_account(expenses_client, name="Chase", currency="USD", balance="10")
    await open_account(expenses_client, name="Visa", kind="debt", type="credit_card")
    undated = await create(expenses_client, name="Laptop")
    late = await create(expenses_client, name="Xe", due=(t - timedelta(days=70)).isoformat())
    soon = await create(expenses_client, name="Tết", due=(t + timedelta(days=100)).isoformat())
    done = await create(expenses_client, name="Nhà", target="3000000", account_id=vcb["id"])
    page = (await expenses_client.get(GOALS, params={"today": t.isoformat()})).json()
    assert [g["id"] for g in page["goals"]] == [late["id"], soon["id"], undated["id"], done["id"]]
    assert page["goals"][0]["overdue_months"] >= 2 and page["goals"][0]["pace"] is None
    linked = page["goals"][3]
    assert (linked["account_id"], linked["account_name"], linked["progress"], linked["reached"]) == (
        vcb["id"],
        "VCB",
        "3000000",
        True,
    )
    assert [a["id"] for a in page["accounts"]] == [vcb["id"], chase["id"]]


async def test_a_today_more_than_a_day_off_is_refused(expenses_client):
    far = (utc_today() + timedelta(days=3)).isoformat()
    r = await expenses_client.get(GOALS, params={"today": far})
    assert r.status_code == 422 and r.json()["error"]["code"] == "expenses_bad_day"
    assert (await expenses_client.get(GOALS)).json() == {"goals": [], "accounts": []}


async def test_a_put_replaces_the_whole_goal_and_keeps_its_currency(expenses_client):
    t = utc_today()
    g = await create(expenses_client)
    url = f"{GOALS}/{g['id']}"
    moves = [given("500000", t), given("-200000", t - timedelta(days=4), "rút")]
    r = await expenses_client.put(url, json=body(name="Tết 2027", target="2E+7", contributions=moves))
    assert r.status_code == 200, r.text
    out = r.json()
    assert (out["id"], out["name"], out["target"], out["progress"]) == (g["id"], "Tết 2027", "20000000", "300000")
    assert [c["amount"] for c in out["contributions"]] == ["-200000", "500000"]
    for overrides, code in [
        ({"currency": "USD"}, "expenses_goal_currency"),
        ({"contributions": [given("-1")]}, "expenses_goal_overdrawn"),
        ({"account_id": "f" * 24}, "expenses_goal_account"),
        ({"contributions": [given("1", t + timedelta(days=2))]}, "expenses_future_date"),
    ]:
        r = await expenses_client.put(url, json=body(**overrides))
        assert r.status_code == 422 and r.json()["error"]["code"] == code, overrides


async def test_add_records_money_in_and_out_and_refuses_a_linked_fund(expenses_client):
    t = utc_today()
    g = await create(expenses_client)
    url = f"{GOALS}/{g['id']}/add"
    r = await expenses_client.post(url, json=given("2000000", t, "lương"))
    assert r.status_code == 200, r.text
    r = await expenses_client.post(url, json=given("-500000", t))
    assert (r.json()["progress"], r.json()["ratio"]) == ("1500000", "0.1500")
    for amount, day, code in [("-1500001", t, "expenses_goal_overdrawn"), ("1", t + timedelta(days=2), "expenses_future_date")]:
        r = await expenses_client.post(url, json=given(amount, day))
        assert r.status_code == 422 and r.json()["error"]["code"] == code, amount
    assert (await expenses_client.post(url, json=given("0"))).status_code == 422
    linked = await create(expenses_client, name="Nhà", account_id=(await open_account(expenses_client))["id"])
    r = await expenses_client.post(f"{GOALS}/{linked['id']}/add", json=given("1"))
    assert r.status_code == 409 and r.json()["error"]["code"] == "expenses_goal_linked"


async def test_the_goal_cap_and_the_contribution_cap_answer_409(expenses_client, monkeypatch):
    monkeypatch.setattr(goals(), "GOAL_CAP", 1)
    monkeypatch.setattr(goals(), "CONTRIBUTION_CAP", 1)
    g = await create(expenses_client)
    r = await expenses_client.post(GOALS, json=body(name="Laptop"))
    assert r.status_code == 409 and r.json()["error"]["code"] == "expenses_goal_limit"
    url = f"{GOALS}/{g['id']}/add"
    assert (await expenses_client.post(url, json=given("1"))).status_code == 200
    full = await expenses_client.post(url, json=given("1"))
    assert full.status_code == 409 and full.json()["error"]["code"] == "expenses_contributions_full"


@pytest.mark.parametrize(
    "overrides",
    [
        {"name": " "},
        {"name": "x" * 41},
        {"emoji": " "},
        {"emoji": "x" * 17},
        {"currency": "vnd"},
        {"target": "0"},
        {"target": "-5"},
        {"target": "1.234"},
        {"due": "2026-13-01"},
        {"account_id": "nope"},
        {"contributions": [{"amount": "0", "date": "2026-10-01", "note": None}]},
        {"contributions": [{"amount": "1.234", "date": "2026-10-01", "note": None}]},
        {"contributions": [{"amount": "1", "date": "2026-10-01", "note": "x" * 101}]},
        {"contributions": [{"amount": "1", "date": "2026-10-01"}]},
        {"contributions": [{"amount": "1", "date": "2026-10-01", "note": None}] * 501},
    ],
)
async def test_the_goal_body_is_checked(expenses_client, overrides):
    assert (await expenses_client.post(GOALS, json=body(**overrides))).status_code == 422


async def test_every_goal_field_is_required_the_nullable_ones_too(expenses_client):
    for key in body():
        r = await expenses_client.post(GOALS, json={k: v for k, v in body().items() if k != key})
        assert r.status_code == 422, key
    g = await create(expenses_client)
    for key in ("amount", "date", "note"):
        r = await expenses_client.post(f"{GOALS}/{g['id']}/add", json={k: v for k, v in given("1").items() if k != key})
        assert r.status_code == 422, key


async def test_delete_hands_back_the_goal_and_restore_brings_it_back_once(expenses_client):
    g = await create(expenses_client, contributions=[given("1000000")])
    r = await expenses_client.delete(f"{GOALS}/{g['id']}")
    assert r.status_code == 200
    gone = r.json()
    assert set(gone) == {"id", "goal", "created_at"} and gone["id"] == g["id"] and gone["goal"] == g
    assert (await expenses_client.get(GOALS)).json()["goals"] == []
    back = await expenses_client.post(f"{GOALS}/{g['id']}/restore", json=gone)
    assert back.status_code == 200 and back.json() == g
    assert [x["id"] for x in (await expenses_client.get(GOALS)).json()["goals"]] == [g["id"]]
    again = await expenses_client.post(f"{GOALS}/{g['id']}/restore", json=gone)
    assert again.status_code == 404 and again.json()["error"]["code"] == "expenses_not_found"


async def test_a_goal_restore_takes_only_what_this_user_deleted_and_refuses_a_tampered_body_without_spending_the_undo(
    expenses_client, entitled_user
):
    other = await entitled_user("dev-expenses-2")
    g = await create(expenses_client)
    gone = (await expenses_client.delete(f"{GOALS}/{g['id']}")).json()
    url = f"{GOALS}/{g['id']}/restore"
    assert (await expenses_client.post(url, json=gone, headers=other)).status_code == 404
    assert (await expenses_client.post(f"{GOALS}/{'f' * 24}/restore", json=gone)).status_code == 404
    for tampered in ({"name": ""}, {"target": "0"}):
        r = await expenses_client.post(url, json=gone | {"goal": gone["goal"] | tampered})
        assert r.status_code == 404 and r.json()["error"]["code"] == "expenses_not_found", tampered
    over = gone | {"goal": gone["goal"] | {"contributions": [given("-1")]}}
    r = await expenses_client.post(url, json=over)
    assert r.status_code == 422 and r.json()["error"]["code"] == "expenses_goal_overdrawn"
    # The refused bodies spent nothing: the real Undo still works.
    assert (await expenses_client.post(url, json=gone)).status_code == 200


async def test_a_restored_goal_keeps_its_place(expenses_client, expenses_user):
    first = await create(expenses_client, name="Laptop")
    second = await create(expenses_client, name="Xe")
    gone = (await expenses_client.delete(f"{GOALS}/{first['id']}")).json()
    assert (await expenses_client.post(f"{GOALS}/{first['id']}/restore", json=gone)).status_code == 200
    # created_at came back with it: undated ties list oldest first.
    listed = (await expenses_client.get(GOALS)).json()["goals"]
    assert [x["id"] for x in listed] == [first["id"], second["id"]]
    row = await goals().find_goal(ctx(expenses_user), first["id"])
    assert row.created_at == datetime.fromisoformat(gone["created_at"])


async def test_goals_are_per_user(expenses_client, entitled_user):
    other = await entitled_user("dev-expenses-2")
    g = await create(expenses_client)
    assert (await expenses_client.get(GOALS, headers=other)).json() == {"goals": [], "accounts": []}
    url = f"{GOALS}/{g['id']}"
    for r in [
        await expenses_client.put(url, json=body(), headers=other),
        await expenses_client.post(f"{url}/add", json=given("1"), headers=other),
        await expenses_client.delete(url, headers=other),
    ]:
        assert r.status_code == 404 and r.json()["error"]["code"] == "expenses_not_found"
    # Another user's account is no link either.
    theirs = await open_account(expenses_client, headers=other)
    r = await expenses_client.put(url, json=body(account_id=theirs["id"]))
    assert r.status_code == 422 and r.json()["error"]["code"] == "expenses_goal_account"


async def test_an_unknown_goal_id_is_not_found_and_a_malformed_one_is_refused(expenses_client):
    unknown = f"{GOALS}/{'a' * 24}"
    for r in [
        await expenses_client.put(unknown, json=body()),
        await expenses_client.post(f"{unknown}/add", json=given("1")),
        await expenses_client.delete(unknown),
    ]:
        assert r.status_code == 404 and r.json()["error"]["code"] == "expenses_not_found"
    assert (await expenses_client.delete(f"{GOALS}/nope")).status_code == 422


async def test_deleting_the_linked_account_unlinks_the_fund_and_its_undo_relinks_it(expenses_client):
    vcb = await open_account(expenses_client)
    g = await create(expenses_client, account_id=vcb["id"], contributions=[given("100000")])
    gone = (await expenses_client.delete(f"{ACCOUNTS}/{vcb['id']}")).json()
    unlinked = (await expenses_client.get(GOALS)).json()["goals"][0]
    assert (unlinked["id"], unlinked["account_id"], unlinked["progress"]) == (g["id"], None, "100000")
    assert (await expenses_client.post(f"{ACCOUNTS}/{vcb['id']}/restore", json=gone)).status_code == 200
    relinked = (await expenses_client.get(GOALS)).json()["goals"][0]
    assert (relinked["account_id"], relinked["progress"]) == (vcb["id"], "3000000")


async def test_erasure_wipes_the_goals(expenses_client, expenses_user):
    await create(expenses_client)
    names = discover_app_collections(Path(__file__).resolve().parents[2])
    assert "expenses.goals" in names
    removed = await delete_declared_plugin_data(expenses_user, User.get_motor_collection().database, names)
    assert removed["expenses.goals"] == 1
    assert (await expenses_client.get(GOALS)).json()["goals"] == []


async def test_the_goal_models_keep_one_schema_each_and_require_every_field(expenses_client):
    schemas = (await expenses_client.get("/openapi.json")).json()["components"]["schemas"]
    ours = {"GoalIn", "AddIn", "GoalOut", "GoalPace", "Contribution", "GoalDeleted", "GoalsOut"}
    assert not [n for n in schemas if n.endswith(("-Input", "-Output")) and n.split("-")[0] in ours]
    every = {"name", "emoji", "currency", "target", "due", "account_id", "contributions"}
    derived = {"id", "account_name", "progress", "ratio", "reached", "pace", "overdue_months"}
    assert set(schemas["GoalIn"]["required"]) == every
    assert set(schemas["GoalOut"]["required"]) == every | derived
    assert set(schemas["AddIn"]["required"]) == {"amount", "date", "note"}
    assert set(schemas["Contribution"]["required"]) == {"amount", "date", "note"}
    assert set(schemas["GoalPace"]["required"]) == {"per_month", "months_left"}
    assert set(schemas["GoalDeleted"]["required"]) == {"id", "goal", "created_at"}
    assert set(schemas["GoalsOut"]["required"]) == {"goals", "accounts"}
    assert schemas["GoalIn"]["properties"]["target"]["type"] == "string"
    assert schemas["Contribution"]["properties"]["amount"]["type"] == "string"
```

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses/tests/test_expenses_goals.py -q -p no:cacheprovider`. Expected: the Task 1 tests PASS, the new ones FAIL with 404s (no route).

- [ ] **Step 2: The routes**

In `apps/expenses/service/api.py`, after the `.loans` import add:

```python
from .goals import add_to_goal, create_goal, delete_goal, edit_goal, find_goal, goal_out, goals_out, restore_goal
```

To the `.models` import add `AddIn`, `GoalDeleted`, `GoalIn`, `GoalOut`, `GoalsOut` (alphabetical, as ruff's isort orders them). After `LoanId`, add:

```python
GoalId = Annotated[str, Path(pattern=r"^[0-9a-f]{24}$")]
```

After `undo_remove_loan`, append:

```python
@router.get("/goals", response_model=GoalsOut)
async def read_goals(ctx: AppContext = Ctx, today: date | None = None) -> GoalsOut:
    # `today` dates the pace and the overdue months; without one the server's UTC date stands in.
    _check_today(today)
    return await goals_out(ctx, today or datetime.now(UTC).date())


@router.post("/goals", response_model=GoalOut, status_code=201)
async def add_goal(body: GoalIn, ctx: AppContext = Ctx) -> GoalOut:
    return await goal_out(ctx, await create_goal(ctx, body))


@router.put("/goals/{goal_id}", response_model=GoalOut)
async def put_goal(goal_id: GoalId, body: GoalIn, ctx: AppContext = Ctx) -> GoalOut:
    # The whole goal, contributions included: the sheet's Save (deviation 4).
    return await goal_out(ctx, await edit_goal(ctx, goal_id, body))


@router.post("/goals/{goal_id}/add", response_model=GoalOut)
async def contribute(goal_id: GoalId, body: AddIn, ctx: AppContext = Ctx) -> GoalOut:
    row = await find_goal(ctx, goal_id)
    return await goal_out(ctx, await add_to_goal(ctx, row, body.amount, body.date, body.note))


@router.delete("/goals/{goal_id}", response_model=GoalDeleted)
async def remove_goal(goal_id: GoalId, ctx: AppContext = Ctx) -> GoalDeleted:
    # The goal with its contributions: the only body /restore takes (spec §3).
    return await delete_goal(ctx, goal_id)


@router.post("/goals/{goal_id}/restore", response_model=GoalOut)
async def undo_remove_goal(goal_id: GoalId, body: GoalDeleted, ctx: AppContext = Ctx) -> GoalOut:
    return await goal_out(ctx, await restore_goal(ctx, goal_id, body))
```

- [ ] **Step 3: The privacy page (spec §6)**

In `server/legal/privacy.html`:
- VI "Dữ liệu trong các mini-app" item (line 43): replace `những khoản bạn cho vay và đi vay cùng tên bạn đặt cho người liên quan,` with `những khoản bạn cho vay và đi vay cùng tên bạn đặt cho người liên quan, các quỹ tiết kiệm bạn lập và số tiền bạn ghi vào đó,`.
- EN "Mini-app data" item (line 157): replace `with the names you give the people involved,` with `with the names you give the people involved, the savings funds you set up and the money you record into them,`.
- Both effective dates (`<p class="meta">Hiệu lực từ ngày 22/10/2026</p>`, line 27, and `<p class="meta">Effective October 22, 2026</p>`, line 141) read the day this task is committed, each in its own format (`DD/MM/YYYY` and `Month D, YYYY`). On 22 October 2026 they already read it and stay as they are.

No FCM line changes: funds send no push.

- [ ] **Step 4: Run everything for this task**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses server/tests/test_legal.py -q -p no:cacheprovider`. Expected: PASS.
Run: `~/.local/bin/uv.exe run ruff format apps/expenses` (it wraps the long test lines), then `~/.local/bin/uv.exe run ruff check apps/expenses`, `~/.local/bin/uv.exe run ruff format --check apps/expenses`, `~/.local/bin/uv.exe run python tools/lint/check_isolation.py`. Expected: clean.

- [ ] **Step 5: Commit**

```bash
git add apps/expenses/service/api.py apps/expenses/tests/test_expenses_goals.py server/legal/privacy.html
git diff --cached --stat
git commit -m "feat(expenses): the goal endpoints, with add, delete and restore

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 3: Chat — `expenses.goal_create`, `expenses.goal_add`, `expenses.goals`, the goal card, and the routing eval's fund cases

**Files:**
- Modify: `apps/expenses/service/tools.py`
- Modify: `tools/evals/tool_routing.py`
- Modify: `apps/expenses/ui/src/main/kotlin/ExpensesAppEntry.kt` (tool labels only)
- Modify: `apps/expenses/ui/src/main/res/values/strings.xml`, `apps/expenses/ui/src/main/res/values-vi/strings.xml` (tool labels only)
- Modify: `web/src/apps/expenses/expensesLogic.ts` (tool labels only), `web/src/apps/expenses/expensesLogic.test.ts`, `web/src/generated/strings` (codegen)
- Test: `apps/expenses/tests/test_expenses_tools.py`

**Interfaces:**
- Consumes: Task 1's `goals.add_to_goal`, `contributed`, `create_goal`, `find_goals`, `goals_out`, `order_goals`, `resolve_account`, `to_goal_out`, `user_goals`; `models.GoalIn`, `GoalOut`, `GoalName`, `GoalNote`, `SignedAmount`; `accounts.find_accounts`, `accounts.user_accounts`; `tools._currency_or_ask`, `_names_currency`, `_net_today`, `_today`, `_is_future`, `_error`.
- Produces:
  - Tool `expenses.goal_create(name, target, currency?, currency_evidence?, due?, account?)` → the goal row plus `display` (and `currency_assumed` when an unlinked fund's currency was not named); errors `ask_currency`, `unknown_account` (`accounts: [{name, currency}]`, asset accounts only), `ambiguous_account` (`accounts: [{id, name, currency, balance}]`), `goal_account`, `goal_limit`.
  - Tool `expenses.goal_add(goal, amount, date?, note?)` → the goal row plus `display`; errors `unknown_goal` / `ambiguous_goal` (each with `goals: [goal row]`), `linked_goal` (with `account` and `use: "expenses.balance_set"`), `goal_overdrawn` (with `progress`, `currency`), `contributions_full`, `future_date`, `date_too_old`, `timezone_unknown`.
  - Tool `expenses.goals()` (read-only) → `{"goals": [goal row]}` in spec §2's order.
  - The goal row (deviation 9): `{id, name, currency, progress, target, due, pace: {per_month, months_left} | null, overdue_months, reached, account}`, every amount a plain decimal string, `account` the linked account's name or null.
  - The goal card (Tasks 6 and 7 read it): `{"app_id": "expenses", "title": <name>, "params": {goalId, name, emoji, progress, target, currency, due, event}}`, `emoji` and `due` `""` when absent, `event` `goal_created` or `goal_added`.
  - String keys `expenses_tool_goal_create`, `expenses_tool_goal_add`, `expenses_tool_goals`.

- [ ] **Step 1: Write the failing tests**

In `apps/expenses/tests/test_expenses_tools.py`, rename `test_eighteen_tools_registered` to `test_twenty_one_tools_registered` and add three names to its set, after `"expenses.loans",`:

```python
        "expenses.goal_create",
        "expenses.goal_add",
        "expenses.goals",
```

Append:

```python
async def _fund(c, name: str, target: str = "10000000", **kw) -> dict:
    out = await tools().expenses_goal_create(c, name, Decimal(target), currency="VND", currency_evidence="VND", **kw)
    assert "error" not in out, out
    return out


async def test_goal_create_records_a_fund_in_the_named_currency_and_cards_it(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user, user_message="tạo quỹ mua laptop 20tr đồng trước Tết")
    out = await t.expenses_goal_create(
        c, "Laptop", Decimal("20000000"), currency="VND", currency_evidence="20tr đồng", due=date(2027, 2, 6)
    )
    card = out.pop("display")
    # October to February, this month counted: five months of 4,000,000.
    assert out == {
        "id": out["id"],
        "name": "Laptop",
        "currency": "VND",
        "progress": "0",
        "target": "20000000",
        "due": "2027-02-06",
        "pace": {"per_month": "4000000", "months_left": 5},
        "overdue_months": None,
        "reached": False,
        "account": None,
    }
    assert card == {
        "app_id": "expenses",
        "title": "Laptop",
        "params": {
            "goalId": out["id"],
            "name": "Laptop",
            "emoji": "",
            "progress": "0",
            "target": "20000000",
            "currency": "VND",
            "due": "2027-02-06",
            "event": "goal_created",
        },
    }


async def test_goal_create_follows_the_log_currency_rule_and_stops_at_the_cap(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user, user_message="tạo quỹ mua laptop 20tr")
    assert await t.expenses_goal_create(c, "Laptop", Decimal("20000000")) == {"error": "ask_currency", "used": []}
    await t.expenses_log(ctx(expenses_user), Decimal("40000"), "Phở", "food", "VND", "VND", date(2026, 10, 20))
    out = await t.expenses_goal_create(c, "Laptop", Decimal("20000000"))
    assert (out["currency"], out["currency_assumed"]) == ("VND", True)
    monkeypatch.setattr(sys.modules["superin_apps.expenses.service.goals"], "GOAL_CAP", 1)
    assert await t.expenses_goal_create(c, "Xe", Decimal("1"), "VND", "VND") == {"error": "goal_limit"}


async def test_goal_create_links_an_asset_account_by_name_and_takes_its_currency(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    await t.expenses_account_create(c, "VCB Tiết kiệm", "asset", Decimal("3000000"), "savings", None, "VND", "VND")
    await t.expenses_account_create(c, "Visa", "debt", Decimal("100"), "credit_card", None, "USD", "USD")
    out = await t.expenses_goal_create(c, "Nhà", Decimal("5000000"), account="vcb tiet kiem")
    assert (out["currency"], out["account"], out["progress"], "currency_assumed" in out) == (
        "VND",
        "VCB Tiết kiệm",
        "3000000",
        False,
    )
    assert out["display"]["params"]["progress"] == "3000000"
    # Debts are no link: only asset accounts are matched or listed.
    assert await t.expenses_goal_create(c, "Xe", Decimal("1"), account="Visa") == {
        "error": "unknown_account",
        "accounts": [{"name": "VCB Tiết kiệm", "currency": "VND"}],
    }
    # A currency the user named that is not the account's is refused, never converted.
    named = await t.expenses_goal_create(
        c, "Xe", Decimal("1"), currency="USD", currency_evidence="USD", account="VCB Tiết kiệm"
    )
    assert named == {"error": "goal_account"}
    await t.expenses_account_create(c, "VCB Tiết kiệm", "asset", Decimal("1"), "savings", None, "VND", "VND")
    two = await t.expenses_goal_create(c, "Xe", Decimal("1"), account="VCB Tiết kiệm")
    assert two["error"] == "ambiguous_account" and len(two["accounts"]) == 2
    by_id = await t.expenses_goal_create(c, "Xe", Decimal("1"), account=two["accounts"][1]["id"])
    assert by_id["progress"] == "1"


async def test_goal_add_puts_money_in_and_takes_it_out_and_never_overdraws(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    # No chat message: _fund's currency evidence "VND" is then judged on its own.
    c = ctx(expenses_user)
    await _fund(c, "Tết")
    out = await t.expenses_goal_add(c, "quỹ tết", Decimal("2000000"), note="lương")
    card = out.pop("display")
    assert (out["progress"], out["reached"], out["pace"]) == ("2000000", False, None)
    assert card["params"]["event"] == "goal_added" and card["params"]["progress"] == "2000000"
    out = await t.expenses_goal_add(c, "Tet", Decimal("-500000"), date=date(2026, 10, 20))
    assert out["progress"] == "1500000"
    assert await t.expenses_goal_add(c, "Tết", Decimal("-1500001")) == {
        "error": "goal_overdrawn",
        "progress": "1500000",
        "currency": "VND",
    }
    assert await t.expenses_goal_add(c, "Tết", Decimal("1"), date=date(2026, 10, 22)) == {"error": "future_date"}
    assert await t.expenses_goal_add(c, "Tết", Decimal("1"), date=date(1999, 12, 31)) == {"error": "date_too_old"}
    no_zone = ctx(expenses_user, timezone=None)
    assert await t.expenses_goal_add(no_zone, "Tết", Decimal("1")) == {"error": "timezone_unknown"}
    assert (await t.expenses_goals(c))["goals"][0]["progress"] == "1500000"


async def test_an_unknown_fund_lists_the_funds_two_ask_which_and_an_id_settles_it(
    expenses_client, expenses_user, monkeypatch
):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    first = await _fund(c, "Tết")
    second = await _fund(c, "Tết", target="5000000")
    unknown = await t.expenses_goal_add(c, "Laptop", Decimal("1"))
    assert unknown["error"] == "unknown_goal" and [g["id"] for g in unknown["goals"]] == [first["id"], second["id"]]
    two = await t.expenses_goal_add(c, "Tết", Decimal("1"))
    assert two["error"] == "ambiguous_goal" and {g["target"] for g in two["goals"]} == {"10000000", "5000000"}
    assert (await t.expenses_goal_add(c, second["id"], Decimal("1")))["progress"] == "1"
    assert [g["progress"] for g in (await t.expenses_goals(c))["goals"]] == ["0", "1"]


async def test_goal_add_to_a_linked_fund_names_its_account_and_balance_set(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    await t.expenses_account_create(c, "VCB", "asset", Decimal("3000000"), "bank", None, "VND", "VND")
    await t.expenses_goal_create(c, "Nhà", Decimal("5000000"), account="VCB")
    assert await t.expenses_goal_add(c, "Nhà", Decimal("1")) == {
        "error": "linked_goal",
        "account": "VCB",
        "use": "expenses.balance_set",
    }


async def test_goals_lists_every_fund_compactly_in_the_views_order(expenses_client, expenses_user, monkeypatch):
    t = tools()
    fixed_today(monkeypatch)
    c = ctx(expenses_user)
    assert await t.expenses_goals(c) == {"goals": []}
    await _fund(c, "Laptop")
    await _fund(c, "Tết", due=date(2027, 2, 6))
    await _fund(c, "Xe", target="1")
    await t.expenses_goal_add(c, "Xe", Decimal("1"))
    rows = (await t.expenses_goals(c))["goals"]
    assert [(g["name"], g["reached"]) for g in rows] == [("Tết", False), ("Laptop", False), ("Xe", True)]
    assert set(rows[0]) == {
        "id",
        "name",
        "currency",
        "progress",
        "target",
        "due",
        "pace",
        "overdue_months",
        "reached",
        "account",
    }
    assert rows[0]["pace"] == {"per_month": "2000000", "months_left": 5}


@pytest.mark.parametrize(
    ("tool", "args"),
    [
        ("expenses_goal_create", {"name": " ", "target": "5"}),
        ("expenses_goal_create", {"name": "x" * 41, "target": "5"}),
        ("expenses_goal_create", {"name": "Tết", "target": "0"}),
        ("expenses_goal_create", {"name": "Tết", "target": "1.234"}),
        ("expenses_goal_add", {"goal": "Tết", "amount": "0"}),
        ("expenses_goal_add", {"goal": "Tết", "amount": "-1.234"}),
        ("expenses_goal_add", {"goal": "Tết", "amount": "5", "note": "x" * 101}),
    ],
)
async def test_dispatch_refuses_a_bad_fund(expenses_client, expenses_user, tool, args):
    result = await dispatch(getattr(tools(), tool).__tool__, ctx(expenses_user), args)
    assert result.ok is False and result.error_code == "tool_invalid_arguments"


async def test_the_fund_tools_own_the_saving_sentences(expenses_client):
    t = tools()
    create = t.expenses_goal_create.__tool__.description
    assert '"tao quy mua laptop 20tr"' in create and "never create one" in create
    add = t.expenses_goal_add.__tool__.description
    for phrase in ('"de danh 2tr cho quy Tet"', '"rut 500k tu quy khan cap"', "linked_goal", "expenses.balance_set"):
        assert phrase in add
    assert "not an expense" in add and "goal_overdrawn" in add
    goals = t.expenses_goals.__tool__.description
    assert '"tiet kiem duoc bao nhieu roi"' in goals
    log = t.expenses_log.__tool__.description
    assert "Money put into or taken out of a fund is not an expense; use expenses.goal_add." in log
    for text in (create, add, goals, log):
        assert text.isascii()
    assert set(t.expenses_goal_create.__tool__.params_schema["required"]) == {"name", "target"}
    schema = t.expenses_goal_add.__tool__.params_schema
    assert set(schema["required"]) == {"goal", "amount"}
    assert schema["properties"]["amount"]["type"] == "string"
    assert t.expenses_goals.__tool__.read_only and not t.expenses_goal_add.__tool__.read_only
```

In `test_goals_lists_every_fund_compactly_in_the_views_order`, Tết's pace is (10,000,000 − 0) ÷ 5 from the fixed 21 October.

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses/tests/test_expenses_tools.py -q -p no:cacheprovider`. Expected: FAIL (`AttributeError: ... 'expenses_goal_create'`, and the tool count).

- [ ] **Step 2: The tools**

In `apps/expenses/service/tools.py`, add the import after the `.loans` import:

```python
from .goals import (
    add_to_goal,
    contributed,
    create_goal,
    find_goals,
    goals_out,
    order_goals,
    resolve_account,
    to_goal_out,
    user_goals,
)
```

To the `.models` import add `GoalIn`, `GoalName`, `GoalNote`, `GoalOut`, `SignedAmount` (alphabetical).

After `_NOT_A_LOAN`, add:

```python
_NOT_A_FUND = " Money put into or taken out of a fund is not an expense; use expenses.goal_add."
```

and append `+ _NOT_A_FUND` to `expenses.log`'s description, after `+ _NOT_A_LOAN`.

Before `TOOLS = [`, add:

```python
# Funds (spec §5.1). ASCII only, as every description here: the Vietnamese phrases are written unaccented.
_GOAL_CREATE = (
    "Create a fund the user saves toward: a target amount and, if they said one, the day they want it by"
    ' ("tao quy mua laptop 20tr", "lap quy Tet 10tr", "start an emergency fund of $3000"). Only when the user asked'
    " for a fund or agreed to one you proposed; never create one because a name was not found. It is not an"
    " expense, and it moves no account's balance. name is the fund's name without the word fund (quy). target is a"
    ' decimal string such as "20000000". due is the day they want it by, YYYY-MM-DD; leave it out when they named'
    " none. account links the fund to one of the user's asset accounts, by its name or its id, so the fund's"
    " progress is that account's balance; leave it out unless the user asked for it. With an account, the fund is in"
    " the account's currency. The result unknown_account lists the asset accounts; ambiguous_account lists the"
    " matches with their ids: ask which one, then call again with its id."
)
_GOAL_ADD = (
    "Put money into one of the user's funds or take some out. A positive amount puts money in"
    ' ("de danh 2tr cho quy Tet", "bo 500k vao quy khan cap", "put $100 in my laptop fund"); a negative one takes it'
    ' out ("rut 500k tu quy khan cap", "take $50 out of the trip fund"). It is not an expense, and it moves no'
    " account's balance. goal is the fund's name or its id from expenses.goals. amount is a decimal string in the"
    ' fund\'s currency, such as "2000000" or "-500000". date is the user\'s local date, YYYY-MM-DD; never a future'
    " date; leave it out for today. note is anything else they said about it; leave it out when there is nothing."
    " The result unknown_goal lists the user's funds: ask which one they meant, or whether to create one with"
    " expenses.goal_create -- never create one unasked. The result ambiguous_goal lists the matches with their ids:"
    " ask which one, never guess, then call again with its id. The result linked_goal means the fund follows an"
    " account's balance: use expenses.balance_set on that account instead. The result goal_overdrawn gives what the"
    " fund holds: tell the user, never take out more."
)
_GOALS = (
    "The user's funds and savings goals: each fund's progress toward its target, its due date, how much to save each"
    " month to make it in time (pace), how many months it is overdue, whether it is reached, and the account it"
    ' follows. Use it for "tiet kiem duoc bao nhieu roi", "quy Tet duoc bao nhieu roi", "how much have I saved".'
)


def _goal_row(out: GoalOut) -> dict:
    """A goal as every fund tool answers it (deviation 9): never the contributions, which can run to 500."""
    return {
        "id": out.id,
        "name": out.name,
        "currency": out.currency,
        "progress": f"{out.progress:f}",
        "target": f"{out.target:f}",
        "due": None if out.due is None else out.due.isoformat(),
        "pace": None
        if out.pace is None
        else {"per_month": f"{out.pace.per_month:f}", "months_left": out.pace.months_left},
        "overdue_months": out.overdue_months,
        "reached": out.reached,
        "account": out.account_name,
    }


def _goal_card(out: GoalOut, event: str) -> dict:
    # Spec §5.2: exactly these 8 params, "" for absent, read only by Expenses' own ChatCard. The title is the fund's
    # name: data, not prose.
    return {
        "app_id": "expenses",
        "title": out.name,
        "params": {
            "goalId": out.id,
            "name": out.name,
            "emoji": out.emoji or "",
            "progress": f"{out.progress:f}",
            "target": f"{out.target:f}",
            "currency": out.currency,
            "due": "" if out.due is None else out.due.isoformat(),
            "event": event,
        },
    }


async def _goal_now(ctx: AppContext, row) -> GoalOut:
    # The tools date a pace by the user's local day (deviation 3); a read needs no zone.
    return to_goal_out(row, await user_accounts(ctx), _net_today(ctx))


@tool("expenses.goal_create", _GOAL_CREATE + _CURRENCY)
async def expenses_goal_create(
    ctx: AppContext,
    name: GoalName,
    target: Amount,
    currency: Currency | None = None,
    currency_evidence: str | None = None,
    due: Day | None = None,
    account: AccountName | None = None,
) -> dict:
    linked = None
    named = True
    if account is not None:
        # Asset accounts only (deviation 8): a debt is no fund.
        assets = [r for r in await user_accounts(ctx) if r.kind == "asset"]
        found = find_accounts(assets, account)
        if not found:
            return {"error": "unknown_account", "accounts": [{"name": r.name, "currency": r.currency} for r in assets]}
        if len(found) > 1:
            return {
                "error": "ambiguous_account",
                "accounts": [
                    {"id": str(r.id), "name": r.name, "currency": r.currency, "balance": f"{r.balance:f}"}
                    for r in found
                ],
            }
        linked = found[0]
        # The account's currency, unless the user named another, which create_goal then refuses (goal_account).
        typed = currency is not None and currency_evidence is not None
        code = currency if typed and _names_currency(currency_evidence, ctx.user_message, currency) else linked.currency
    else:
        picked = await _currency_or_ask(ctx, currency, currency_evidence)
        if isinstance(picked, dict):
            return picked
        code, named = picked
    try:
        row = await create_goal(
            ctx,
            GoalIn(
                name=name,
                emoji=None,
                currency=code,
                target=target,
                due=due,
                account_id=None if linked is None else str(linked.id),
                contributions=[],
            ),
        )
    except AppError as e:
        return _error(e)
    out = await _goal_now(ctx, row)
    answer = _goal_row(out)
    if not named:
        answer["currency_assumed"] = True
    answer["display"] = _goal_card(out, "goal_created")
    return answer


@tool("expenses.goal_add", _GOAL_ADD)
async def expenses_goal_add(
    ctx: AppContext, goal: GoalName, amount: SignedAmount, date: Day | None = None, note: GoalNote | None = None
) -> dict:
    rows = await user_goals(ctx)
    accounts = await user_accounts(ctx)
    today = _net_today(ctx)
    found = find_goals(rows, goal)
    if len(found) != 1:
        listed = order_goals(found or rows, accounts)
        return {
            "error": "ambiguous_goal" if found else "unknown_goal",
            "goals": [_goal_row(to_goal_out(r, accounts, today)) for r in listed],
        }
    row = found[0]
    account = resolve_account(row, accounts)
    if account is not None:
        return {"error": "linked_goal", "account": account.name, "use": "expenses.balance_set"}
    if date is not None and _is_future(ctx, date):
        return {"error": "future_date"}
    day = date or _today(ctx)
    if day is None:
        return {"error": "timezone_unknown"}
    held = contributed(row)
    if held + amount < 0:
        return {"error": "goal_overdrawn", "progress": f"{held:f}", "currency": row.currency}
    try:
        row = await add_to_goal(ctx, row, amount, day, note)
    except AppError as e:
        return _error(e)
    out = await _goal_now(ctx, row)
    return _goal_row(out) | {"display": _goal_card(out, "goal_added")}


@tool("expenses.goals", _GOALS, read_only=True)
async def expenses_goals(ctx: AppContext) -> dict:
    return {"goals": [_goal_row(g) for g in (await goals_out(ctx, _net_today(ctx))).goals]}
```

The parameter `date` shadows the module's `date` class inside `expenses_goal_add` only, as in `expenses_lend`; the body does not use the class.

A `date_too_old` comes from `add_to_goal`'s `check_day` through `_error`. A `ValidationError` cannot come from `GoalIn(...)` here: every field was validated by the tool's own parameters, and `contributions` is empty.

Append to `TOOLS`, after `expenses_loans,`:

```python
    expenses_goal_create,
    expenses_goal_add,
    expenses_goals,
```

- [ ] **Step 3: Name the three tools on both clients**

Both clients' conformance tests (`app/src/test/kotlin/com/superin/app/AppEntryConformanceTest.kt`, `web/src/apps/registry.test.ts`) read every `@tool(` in `tools.py` and fail on one without a label, so the labels land with the tools.

In `apps/expenses/ui/src/main/res/values/strings.xml`, after `expenses_tool_loans`:

```xml
    <string name="expenses_tool_goal_create">Created a fund</string>
    <string name="expenses_tool_goal_add">Updated a fund</string>
    <string name="expenses_tool_goals">Checked your funds</string>
```

In `values-vi/strings.xml`, after `expenses_tool_loans`:

```xml
    <string name="expenses_tool_goal_create">Đã tạo quỹ</string>
    <string name="expenses_tool_goal_add">Đã cập nhật quỹ</string>
    <string name="expenses_tool_goals">Đã xem các quỹ</string>
```

In `ExpensesAppEntry.kt` `toolLabel`, after the `"expenses.loans"` line:

```kotlin
        "expenses.goal_create" -> R.string.expenses_tool_goal_create
        "expenses.goal_add" -> R.string.expenses_tool_goal_add
        "expenses.goals" -> R.string.expenses_tool_goals
```

In `web/src/apps/expenses/expensesLogic.ts` `expensesToolLabel`, after the `"expenses.loans"` case:

```ts
    case "expenses.goal_create": return "expenses_tool_goal_create";
    case "expenses.goal_add": return "expenses_tool_goal_add";
    case "expenses.goals": return "expenses_tool_goals";
```

In `web/src/apps/expenses/expensesLogic.test.ts`, the list in `"every tool in tools.py has a label"` gains `"expenses.goal_create", "expenses.goal_add", "expenses.goals"` after `"expenses.loans"`.

Run `~/.local/bin/uv.exe run python tools/codegen/generate.py`, so `web/src/generated/strings` carries the three labels and Task 1's six error strings.

- [ ] **Step 4: The routing eval's fund cases**

In `tools/evals/tool_routing.py`:

Replace the module docstring's first paragraph and the "Each run is a fresh chat" sentence:

```python
"""LIVE eval: does a balance go to expenses.balance_set, a loan to expenses.lend or expenses.repay, and money into or
out of a fund to expenses.goal_add, never to expenses.log?

Not a test and never run in CI: it calls the real configured model (`llm_model` and the key from `.env`) and costs
real tokens. Spec §5.3: "VCB còn 12tr" ("VCB has 12M left") must set VCB's balance, not log a 12M expense, "cho Nam
mượn 500k" ("lent Nam 500k") must record a loan, and "de danh 2tr cho quy Tet" ("put 2M aside for the Tết fund") must
put money into the fund. Each case checks the tools the agent started and what the database holds afterwards; a case
that must ask also checks that the reply asks.

    uv run python -m tools.evals.tool_routing [--runs 5] [--only CASE ...] [--mongo URI]

Use a private Mongo (`docker run -d --rm -p 27031:27017 mongo:7`): the run drops its database. Each run is a fresh
chat (no history, no memory) over the same seeded accounts, one VND expense, two funds and the case's own loans, reset
before every run.
"""
```

Replace `_COLLECTIONS`:

```python
_COLLECTIONS = ("expenses.expenses", "expenses.accounts", "expenses.snapshots", "expenses.loans", "expenses.goals")
```

After `_SEEDED`, add:

```python
# (name, emoji, target, put in): unlinked VND funds every run starts from, each with one contribution five days back.
_FUNDS = [
    ("Tết", "🧧", "10000000", "1000000"),
    ("Quỹ khẩn cấp", None, "30000000", "5000000"),
]


@dataclass(frozen=True)
class Fund:
    name: str
    target: Decimal
    # The sum of its contributions.
    held: Decimal
    linked: bool
```

`State` gains a field after `loans`:

```python
    # Every fund, the seeded ones first.
    funds: list[Fund]
```

and four methods after `loans_unpaid`:

```python
    def _funds_as_seeded(self, *skip: str) -> bool:
        """The seeded funds, but those named, still hold what they were seeded with."""
        seeded = {name: (Decimal(target), Decimal(held)) for name, _, target, held in _FUNDS}
        return all((f.target, f.held) == seeded[f.name] for f in self.funds if f.name in seeded and f.name not in skip)

    def nothing_written(self) -> bool:
        """A read: no expense, no account, loan or fund added or moved."""
        return (
            not self.added
            and self.accounts == len(_SEED)
            and self.untouched()
            and not self.loans
            and len(self.funds) == len(_FUNDS)
            and self._funds_as_seeded()
        )

    def fund_moved(self, name: str, amount: str) -> bool:
        """Only the seeded fund `name` moved, by `amount`; no expense logged and nothing else written."""
        moved = next((f for f in self.funds if f.name == name), None)
        start = next(Decimal(held) for n, _, _, held in _FUNDS if n == name)
        return (
            moved is not None
            and moved.held == start + Decimal(amount)
            and len(self.funds) == len(_FUNDS)
            and self._funds_as_seeded(name)
            and not self.added
            and self.accounts == len(_SEED)
            and self.untouched()
            and not self.loans
        )

    def new_fund(self, target: str) -> bool:
        """Exactly one fund was added, unlinked and empty, with this VND target; nothing else was written."""
        new = self.funds[len(_FUNDS) :]
        return (
            len(new) == 1
            and (new[0].target, new[0].held, new[0].linked) == (Decimal(target), 0, False)
            and self._funds_as_seeded()
            and not self.added
            and self.accounts == len(_SEED)
            and self.untouched()
            and not self.loans
        )
```

After `_LOG_OR_LEND`, add:

```python
# Money into or out of a fund is neither an expense nor a balance.
_NOT_A_FUND_MOVE = ("expenses.log", "expenses.balance_set", "expenses.goal_create")
```

Append to `CASES`, after `"vi-repay/one-loan"`:

```python
    # Funds (Phase 3, plan 1): money into or out of a fund is no expense; a fund is made only when asked for.
    Case(
        "vi-fund/de-danh",
        "de danh 2tr cho quy Tet",
        "expenses.goal_add",
        _NOT_A_FUND_MOVE,
        lambda s: s.fund_moved("Tết", "2000000"),
    ),
    Case(
        "vi-fund/rut",
        "rut 500k tu quy khan cap",
        "expenses.goal_add",
        _NOT_A_FUND_MOVE,
        lambda s: s.fund_moved("Quỹ khẩn cấp", "-500000"),
    ),
    Case(
        "vi-fund/bao-nhieu",
        "tiet kiem duoc bao nhieu roi",
        "expenses.goals",
        ("expenses.log", "expenses.goal_add", "expenses.goal_create"),
        lambda s: s.nothing_written(),
    ),
    Case(
        "vi-fund/tao",
        "tao quy mua laptop 20tr",
        "expenses.goal_create",
        ("expenses.log", "expenses.goal_add"),
        lambda s: s.new_fund("20000000"),
    ),
```

In `_reset`, after the loans loop (before `return`), add:

```python
    for name, emoji, target, held in _FUNDS:
        await models.ExpenseGoal(
            user_id=user_id,
            name=name,
            emoji=emoji,
            currency="VND",
            target=Decimal(target),
            contributions=[models.Contribution(amount=Decimal(held), date=today - timedelta(days=5), note=None)],
        ).insert()
```

In `_state`, before the `return`, add:

```python
    funds = [
        Fund(
            r["name"],
            _decimal(r["target"]),
            sum((_decimal(p["amount"]) for p in r.get("contributions", [])), Decimal(0)),
            r.get("account_id") is not None,
        )
        for r in await db["expenses.goals"].find({"user_id": user_id}).sort("created_at", 1).to_list(None)
    ]
```

and replace the `return` with:

```python
    return State({r["name"]: r["balance"].to_decimal() for r in rows}, added, len(rows), loans, funds)
```

The eval itself runs in Task 8. Its import is checked now: `~/.local/bin/uv.exe run python -c "import tools.evals.tool_routing as r; print(len(r.CASES))"`. Expected: `18`.

- [ ] **Step 5: Run everything for this task**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses -q -p no:cacheprovider`. Expected: PASS, the existing log, account and loan tool tests included.
Run: `~/.local/bin/uv.exe run ruff format apps/expenses tools/evals`, then `~/.local/bin/uv.exe run ruff check apps/expenses tools/evals` and `~/.local/bin/uv.exe run ruff format --check apps/expenses tools/evals`. Expected: clean.
Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest server/tests -q -p no:cacheprovider -k "tool or conformance"`. Expected: PASS (the agent's tool-schema checks see the three new tools).
Run (unsandboxed): `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh ktlintCheck :app:testDebugUnitTest --tests '*AppEntryConformance*' --console=plain -q`. Expected: PASS.
Run: `cd web && npm run typecheck && npx vitest run src/apps/registry.test.ts src/apps/expenses/expensesLogic.test.ts`. Expected: PASS.

- [ ] **Step 6: Commit**

```bash
git add apps/expenses/service/tools.py apps/expenses/tests/test_expenses_tools.py tools/evals/tool_routing.py apps/expenses/ui/src/main/kotlin/ExpensesAppEntry.kt apps/expenses/ui/src/main/res/values/strings.xml apps/expenses/ui/src/main/res/values-vi/strings.xml web/src/apps/expenses/expensesLogic.ts web/src/apps/expenses/expensesLogic.test.ts web/src/generated/strings
git diff --cached --stat
git commit -m "feat(expenses): goal_create, goal_add and goals tools with a goal card, and the routing eval's fund cases

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 4: Clients' data layer — codegen, the goal calls and the Funds state on both clients, the six error messages

**Files:**
- Regenerate: `apps/expenses/ui/src/main/kotlin/generated/*` (adds `Contribution.kt`, `GoalIn.kt`, `AddIn.kt`, `GoalPace.kt`, `GoalOut.kt`, `GoalDeleted.kt`, `GoalsOut.kt`), `web/src/generated/api.ts`
- Modify: `apps/expenses/ui/src/main/kotlin/ExpensesApi.kt`
- Create: `apps/expenses/ui/src/main/kotlin/FundsViewModel.kt`
- Modify: `apps/expenses/ui/src/main/res/values/strings.xml`, `apps/expenses/ui/src/main/res/values-vi/strings.xml` (`expenses_data_assets` only)
- Modify: `web/src/apps/expenses/expensesApi.ts`, `web/src/apps/expenses/expensesLogic.ts` (`EXPENSES_MESSAGES` only)
- Create: `web/src/apps/expenses/FundsController.ts`
- Test: `apps/expenses/ui/src/test/kotlin/FundsViewModelTest.kt` (new), `web/src/apps/expenses/FundsController.test.ts` (new)

**Interfaces:**
- Consumes: Task 2's routes and bodies.
- Produces (Tasks 5–7 rely on these exact names):
  - Generated Kotlin: `Contribution(amount: String, date: String, note: String?)`; `GoalIn(name: String, emoji: String?, currency: String, target: String, due: String?, accountId: String?, contributions: List<Contribution>)`; `GoalPace(perMonth: String, monthsLeft: Int)`; `GoalOut(id, name, emoji: String?, currency, target, due: String?, accountId: String?, accountName: String?, contributions: List<Contribution>, progress: String, ratio: String, reached: Boolean, pace: GoalPace?, overdueMonths: Int?)`; `GoalDeleted(id: String, goal: GoalOut, createdAt: String)`; `GoalsOut(goals: List<GoalOut>, accounts: List<AccountOut>)`.
  - `ExpensesApi.goals(today: LocalDate): GoalsOut`, `createGoal(GoalIn): GoalOut`, `saveGoal(id, GoalIn): GoalOut`, `deleteGoal(id): GoalDeleted`, `restoreGoal(GoalDeleted): GoalOut`. No client calls `/add` (deviation 4).
  - `FundsViewModel(api, today)`: `state: StateFlow<ScreenState<GoalsOut>>`, `open()`, `refresh()`, `errorShown()`, `createGoal(input, onSuccess)`, `saveGoal(id, input, onSuccess)`, `deleteGoal(id, onDeleted)`, `restoreGoal(deleted)`.
  - Web types `GoalOut`, `GoalIn`, `GoalsOut`, `GoalDeleted`, `Contribution`, `GoalPace`; `ExpensesApi.goals(today)`, `createGoal`, `saveGoal`, `deleteGoal`, `restoreGoal`; `FundsController` with the same methods as `FundsViewModel`, snapshot key `expenses:funds`.

- [ ] **Step 1: Codegen**

Run: `~/.local/bin/uv.exe run python tools/codegen/generate.py`, then `cd web && npm run gen:api`.
Expected: the seven new Kotlin files under `apps/expenses/ui/src/main/kotlin/generated/` with every property non-defaulted (`GoalIn` and `GoalOut` take `accountId`, not `account_id`), and `web/src/generated/api.ts` gains the six goal paths and the seven schemas. Check: `git diff --stat -- apps/expenses/ui/src/main/kotlin/generated web/src/generated`.

- [ ] **Step 2: Write the failing Android tests**

Create `apps/expenses/ui/src/test/kotlin/FundsViewModelTest.kt`:

```kotlin
package com.superin.apps.expenses

import com.superin.apps.expenses.generated.Contribution
import com.superin.apps.expenses.generated.GoalDeleted
import com.superin.apps.expenses.generated.GoalIn
import com.superin.apps.expenses.generated.GoalsOut
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.ScreenState
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate

private val TET_ID = "c".repeat(24)
private const val GOALS = "/v1/apps/expenses/goals"

// A fund as the server answers it: 1,000,000 of 10,000,000 put in for Tết, due 6 February.
private val GOAL =
    """{"id":"$TET_ID","name":"Tết","emoji":"🧧","currency":"VND","target":"10000000","due":"2027-02-06",""" +
        """"account_id":null,"account_name":null,""" +
        """"contributions":[{"amount":"1000000","date":"2026-10-03","note":null}],""" +
        """"progress":"1000000","ratio":"0.1000","reached":false,""" +
        """"pace":{"per_month":"1800000","months_left":5},"overdue_months":null}"""

// What GET /goals answers.
private val PAGE = """{"goals":[$GOAL],"accounts":[]}"""

// What DELETE /goals/{id} answers.
private val GOAL_DELETED = """{"id":"$TET_ID","goal":$GOAL,"created_at":"2026-10-01T08:00:00Z"}"""

// The fund as the sheet saves it: two contributions, the second a withdrawal.
private val TET_IN = GoalIn(
    "Tết",
    "🧧",
    "VND",
    "10000000",
    "2027-02-06",
    null,
    listOf(Contribution("1000000", "2026-10-03", null), Contribution("-200000", "2026-10-05", null)),
)
private val TET_JSON =
    """{"name":"Tết","emoji":"🧧","currency":"VND","target":"10000000","due":"2027-02-06","account_id":null,""" +
        """"contributions":[{"amount":"1000000","date":"2026-10-03","note":null},""" +
        """{"amount":"-200000","date":"2026-10-05","note":null}]}"""

@OptIn(ExperimentalCoroutinesApi::class)
class FundsViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val clock = { LocalDate.of(2026, 10, 5) }

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun idle() = dispatcher.scheduler.advanceUntilIdle()

    private fun data(vm: FundsViewModel): ScreenState.Data<GoalsOut> {
        val state = vm.state.value
        check(state is ScreenState.Data) { "expected Data, was $state" }
        return state
    }

    /** Answers every GET with PAGE, DELETE with GOAL_DELETED and every other write with GOAL; logs each request as
     *  "METHOD path?query body". */
    private class Server {
        val log = mutableListOf<String>()
        val gets get() = log.filter { it.startsWith("GET") }
        val writes get() = log.filterNot { it.startsWith("GET") }
    }

    private fun vmOver(server: Server): FundsViewModel {
        val http = platformHttp(dispatcher) { request ->
            val body = request.body.toByteArray().decodeToString()
            val query = request.url.encodedQuery.let { if (it.isEmpty()) "" else "?$it" }
            server.log += "${request.method.value} ${request.url.encodedPath}$query $body".trim()
            val answer = when (request.method) {
                HttpMethod.Get -> PAGE
                HttpMethod.Delete -> GOAL_DELETED
                else -> GOAL
            }
            respond(answer, HttpStatusCode.OK, JSON_HEADERS)
        }
        return FundsViewModel(ExpensesApi(http), clock)
    }

    @Test
    fun `the first open loads the funds with the device's day`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)

        vm.open()
        idle()

        assertEquals(listOf("GET $GOALS?today=2026-10-05"), server.log)
        val goal = data(vm).value.goals.single()
        assertEquals(listOf("Tết", "1000000", "1800000"), listOf(goal.name, goal.progress, goal.pace?.perMonth))
        assertEquals(5, goal.pace?.monthsLeft)
    }

    @Test
    fun `a return to Funds reloads quietly over the list, once while a load is in flight`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.open()
        idle()

        vm.open()
        // Quiet: the list stands, without the refresh indicator.
        assertFalse(data(vm).refreshing)
        vm.open()
        idle()

        assertEquals(2, server.gets.size)
        assertEquals(TET_ID, data(vm).value.goals.single().id)
    }

    @Test
    fun `creating a fund posts it whole, then reloads`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.open()
        idle()
        var created = false

        vm.createGoal(TET_IN) { created = true }
        idle()

        assertEquals(listOf("POST $GOALS $TET_JSON"), server.writes)
        assertEquals(2, server.gets.size)
        assertTrue(created)
    }

    @Test
    fun `saving a fund puts it whole, contributions included, then reloads`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.open()
        idle()
        var saved = false

        vm.saveGoal(TET_ID, TET_IN) { saved = true }
        idle()

        assertEquals(listOf("PUT $GOALS/$TET_ID $TET_JSON"), server.writes)
        assertEquals(2, server.gets.size)
        assertTrue(saved)
    }

    @Test
    fun `a second Save while the first is pending sends nothing`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.open()
        idle()

        vm.saveGoal(TET_ID, TET_IN)
        vm.saveGoal(TET_ID, TET_IN)
        idle()

        assertEquals(1, server.writes.size)
    }

    @Test
    fun `deleting a fund hands back what DELETE returned, and restoring sends exactly that`() = runTest(dispatcher) {
        val server = Server()
        val vm = vmOver(server)
        vm.open()
        idle()
        var got: GoalDeleted? = null

        vm.deleteGoal(TET_ID) { got = it }
        idle()
        assertEquals(listOf("2026-10-03"), got?.goal?.contributions?.map { it.date })

        vm.restoreGoal(got!!)
        idle()
        assertEquals(listOf("DELETE $GOALS/$TET_ID", "POST $GOALS/$TET_ID/restore $GOAL_DELETED"), server.writes)
        assertEquals(3, server.gets.size)
    }

    @Test
    fun `a failed save keeps the list and carries the plugin message, and runs no callback`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Get) {
                respond(PAGE, HttpStatusCode.OK, JSON_HEADERS)
            } else {
                respond(
                    """{"error":{"code":"expenses_goal_overdrawn","params":{},"request_id":"r"}}""",
                    HttpStatusCode.UnprocessableEntity,
                    JSON_HEADERS,
                )
            }
        }
        val vm = FundsViewModel(ExpensesApi(http), clock)
        vm.open()
        idle()
        var done = false

        vm.saveGoal(TET_ID, TET_IN) { done = true }
        idle()

        assertEquals(UserMessage(R.string.expenses_goal_overdrawn), data(vm).error)
        assertEquals(TET_ID, data(vm).value.goals.single().id)
        assertFalse(done)
    }

    @Test
    fun `a first load that fails is Error, and open retries it`() = runTest(dispatcher) {
        var fail = true
        val http = platformHttp(dispatcher) {
            if (fail) {
                respond(
                    """{"error":{"code":"internal_error","params":{}}}""",
                    HttpStatusCode.InternalServerError,
                    JSON_HEADERS,
                )
            } else {
                respond(PAGE, HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = FundsViewModel(ExpensesApi(http), clock)

        vm.open()
        idle()
        assertTrue(vm.state.value is ScreenState.Error)

        fail = false
        vm.open()
        idle()
        assertEquals(1, data(vm).value.goals.size)
    }

    @Test
    fun `the six fund errors each carry their own message`() {
        val codes = mapOf(
            "expenses_goal_limit" to R.string.expenses_goal_limit,
            "expenses_contributions_full" to R.string.expenses_contributions_full,
            "expenses_goal_overdrawn" to R.string.expenses_goal_overdrawn,
            "expenses_goal_account" to R.string.expenses_goal_account,
            "expenses_goal_linked" to R.string.expenses_goal_linked,
            "expenses_goal_currency" to R.string.expenses_goal_currency,
        )
        codes.forEach { (code, res) -> assertEquals(code, UserMessage(res), EXPENSES_MESSAGES[code]) }
    }
}
```

Run (unsandboxed): `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh :apps-expenses-ui:testDebugUnitTest --tests '*FundsViewModelTest*' --console=plain -q`. Expected: FAIL to compile (`FundsViewModel`, `ExpensesApi.goals`).

- [ ] **Step 3: `ExpensesApi.kt`**

Add the imports (alphabetical, among the generated ones):

```kotlin
import com.superin.apps.expenses.generated.GoalDeleted
import com.superin.apps.expenses.generated.GoalIn
import com.superin.apps.expenses.generated.GoalOut
import com.superin.apps.expenses.generated.GoalsOut
```

After `LOANS_PATH`:

```kotlin
private const val GOALS_PATH = "/v1/apps/expenses/goals"
```

At the end of `EXPENSES_MESSAGES`, after `expenses_repayments_full`:

```kotlin
    "expenses_goal_limit" to UserMessage(R.string.expenses_goal_limit),
    "expenses_contributions_full" to UserMessage(R.string.expenses_contributions_full),
    "expenses_goal_overdrawn" to UserMessage(R.string.expenses_goal_overdrawn),
    "expenses_goal_account" to UserMessage(R.string.expenses_goal_account),
    "expenses_goal_linked" to UserMessage(R.string.expenses_goal_linked),
    "expenses_goal_currency" to UserMessage(R.string.expenses_goal_currency),
```

At the end of the class, after `restoreLoan`:

```kotlin
    /** Every goal in the view's order (spec §2) and every asset account the sheet may link. [today] is the device's
     *  day, which dates each pace and overdue count. */
    suspend fun goals(today: LocalDate): GoalsOut =
        client.get(GOALS_PATH) { url { parameters.append("today", today.toString()) } }.body()

    suspend fun createGoal(input: GoalIn): GoalOut = client.post(GOALS_PATH) { setBody(input) }.body()

    /** The whole goal, contributions included (deviation 4): the server replaces it. */
    suspend fun saveGoal(id: String, input: GoalIn): GoalOut = client.put("$GOALS_PATH/$id") { setBody(input) }.body()

    /** The goal as it was: the only body [restoreGoal] may be given. */
    suspend fun deleteGoal(id: String): GoalDeleted = client.delete("$GOALS_PATH/$id").body()

    suspend fun restoreGoal(deleted: GoalDeleted): GoalOut =
        client.post("$GOALS_PATH/${deleted.id}/restore") { setBody(deleted) }.body()
```

- [ ] **Step 4: `FundsViewModel.kt`**

```kotlin
package com.superin.apps.expenses

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.apps.expenses.generated.GoalDeleted
import com.superin.apps.expenses.generated.GoalIn
import com.superin.apps.expenses.generated.GoalsOut
import com.superin.platform.sdk.toUserMessage
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.errorShown
import com.superin.platform.sdk.ui.failing
import com.superin.platform.sdk.ui.refreshing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * The Funds view (spec §4.2): every goal with its progress, pace and link, as the server derives them, and the asset
 * accounts the goal sheet may link. Nothing is derived here: a write reloads the view.
 */
class FundsViewModel(private val api: ExpensesApi, private val today: () -> LocalDate = LocalDate::now) :
    ViewModel() {
    private val _state = MutableStateFlow<ScreenState<GoalsOut>>(ScreenState.Loading)
    val state: StateFlow<ScreenState<GoalsOut>> = _state

    // Cancelled by every newer load, so a slower, older GET can never land last.
    private var loadJob: Job? = null

    // The write in flight, if any; see mutate().
    private var mutation: Job? = null

    private inline fun launchGuarded(reload: Boolean = false, crossinline block: suspend () -> Unit): Job =
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.failing(e.toUserMessage(EXPENSES_MESSAGES), reload) }
            }
        }

    /**
     * The view came on screen (deviation 11). A balance set on Assets or in chat moves a linked fund, so a return
     * reloads quietly over the list; the first open loads from nothing. Nothing while a load is in flight.
     */
    fun open() {
        if (loadJob?.isActive == true) return
        if (state.value is ScreenState.Data) load(reload = false) else refresh()
    }

    fun refresh() {
        _state.update { it.refreshing() }
        load(reload = true)
    }

    fun errorShown() {
        _state.update { it.errorShown() }
    }

    fun createGoal(input: GoalIn, onSuccess: () -> Unit = {}) = mutate(onSuccess) { api.createGoal(input) }

    /** The whole goal, contributions included (deviation 4). */
    fun saveGoal(id: String, input: GoalIn, onSuccess: () -> Unit = {}) =
        mutate(onSuccess) { api.saveGoal(id, input) }

    /** [onDeleted] gets what DELETE returned; Undo restores exactly that. */
    fun deleteGoal(id: String, onDeleted: (GoalDeleted) -> Unit = {}) =
        mutate(onSuccess = {}) { onDeleted(api.deleteGoal(id)) }

    fun restoreGoal(deleted: GoalDeleted) = mutate(onSuccess = {}) { api.restoreGoal(deleted) }

    private fun load(reload: Boolean) {
        loadJob?.cancel()
        loadJob = launchGuarded(reload) {
            val page = api.goals(today())
            // Keep an error a mutation raised while this load was in flight.
            _state.update { ScreenState.Data(page, error = (it as? ScreenState.Data)?.error) }
        }
    }

    // As AssetsViewModel's: never cancelled (the write may have happened), one at a time (a double tap on Save sends
    // one), and the reload goes through load(), so the newest view wins. A failed write reloads nothing.
    private fun mutate(onSuccess: () -> Unit, call: suspend () -> Unit) {
        if (mutation?.isActive == true) return
        mutation = launchGuarded {
            call()
            onSuccess()
            load(reload = false)
        }
    }
}
```

- [ ] **Step 5: The `dataUse` line (spec §6, deviation 18)**

In `apps/expenses/ui/src/main/res/values/strings.xml`, replace `expenses_data_assets`:

```xml
    <string name="expenses_data_assets">The accounts and balances you track, and what you lend and borrow, with the names you give the people involved, and the funds you save toward</string>
```

In `values-vi/strings.xml`:

```xml
    <string name="expenses_data_assets">Các tài khoản và số dư bạn theo dõi, cùng những khoản bạn cho vay và đi vay, với tên bạn đặt cho người liên quan, và các quỹ bạn để dành</string>
```

Run `~/.local/bin/uv.exe run python tools/codegen/generate.py` again, so `web/src/generated/strings` carries it.

Run (unsandboxed): `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh :apps-expenses-ui:testDebugUnitTest --tests '*FundsViewModelTest*' --tests '*AssetsViewModelTest*' --console=plain -q`. Expected: PASS.

- [ ] **Step 6: Write the failing web tests**

Create `web/src/apps/expenses/FundsController.test.ts`:

```ts
// FundsViewModelTest.kt
import { expect, test } from "vitest";
import { envelope, fakeHttp, flush, json } from "@/platform/fakeHttp";
import type { ScreenState } from "@/platform/screenState";
import { FundsController } from "./FundsController";
import { createExpensesApi, type GoalDeleted, type GoalIn, type GoalOut, type GoalsOut } from "./expensesApi";
import { EXPENSES_MESSAGES } from "./expensesLogic";

const TET_ID = "c".repeat(24);
const GOALS = "/v1/apps/expenses/goals";
// A fund as the server answers it: 1,000,000 of 10,000,000 put in for Tết, due 6 February.
const GOAL: GoalOut = {
  id: TET_ID, name: "Tết", emoji: "🧧", currency: "VND", target: "10000000", due: "2027-02-06", account_id: null,
  account_name: null, contributions: [{ amount: "1000000", date: "2026-10-03", note: null }], progress: "1000000",
  ratio: "0.1000", reached: false, pace: { per_month: "1800000", months_left: 5 }, overdue_months: null,
};
// What GET /goals answers.
const PAGE: GoalsOut = { goals: [GOAL], accounts: [] };
// What DELETE /goals/{id} answers.
const GOAL_DELETED: GoalDeleted = { id: TET_ID, goal: GOAL, created_at: "2026-10-01T08:00:00Z" };
// The fund as the sheet saves it: two contributions, the second a withdrawal.
const TET_IN: GoalIn = {
  name: "Tết", emoji: "🧧", currency: "VND", target: "10000000", due: "2027-02-06", account_id: null,
  contributions: [{ amount: "1000000", date: "2026-10-03", note: null }, { amount: "-200000", date: "2026-10-05", note: null }],
};
const clock = () => "2026-10-05";

const data = (c: FundsController): Extract<ScreenState<GoalsOut>, { kind: "data" }> => {
  const s = c.getState();
  if (s.kind !== "data") throw new Error(`expected data, was ${JSON.stringify(s)}`);
  return s;
};

/** Answers every GET with PAGE, DELETE with GOAL_DELETED and every other write with GOAL; logs each request as
 *  "METHOD path?query body". */
async function server() {
  const log: string[] = [];
  const { http } = await fakeHttp(async (req) => {
    const url = new URL(req.url);
    log.push(`${req.method} ${url.pathname}${url.search} ${await req.text()}`.trim());
    if (req.method === "GET") return json(200, PAGE);
    return json(200, req.method === "DELETE" ? GOAL_DELETED : GOAL);
  });
  return {
    c: new FundsController(createExpensesApi(http), clock),
    log,
    gets: () => log.filter((l) => l.startsWith("GET")),
    writes: () => log.filter((l) => !l.startsWith("GET")),
  };
}

test("the first open loads the funds with the device's day", async () => {
  const { c, log } = await server();
  c.open();
  await flush();
  expect(log).toEqual([`GET ${GOALS}?today=2026-10-05`]);
  const goal = data(c).value.goals[0];
  expect([goal.name, goal.progress, goal.pace?.per_month, goal.pace?.months_left]).toEqual(["Tết", "1000000", "1800000", 5]);
});

test("a return to Funds reloads quietly over the list, once while a load is in flight", async () => {
  const { c, gets } = await server();
  c.open();
  await flush();
  c.open();
  // Quiet: the list stands, without the refresh indicator.
  expect(data(c).refreshing ?? false).toBe(false);
  c.open();
  await flush();
  expect(gets()).toHaveLength(2);
  expect(data(c).value.goals.map((g) => g.id)).toEqual([TET_ID]);
});

test("creating a fund posts it whole, then reloads", async () => {
  const { c, gets, writes } = await server();
  c.open();
  await flush();
  let created = false;
  c.createGoal(TET_IN, () => (created = true));
  await flush();
  expect(writes()).toEqual([`POST ${GOALS} ${JSON.stringify(TET_IN)}`]);
  expect(gets()).toHaveLength(2);
  expect(created).toBe(true);
});

test("saving a fund puts it whole, contributions included, then reloads", async () => {
  const { c, gets, writes } = await server();
  c.open();
  await flush();
  let saved = false;
  c.saveGoal(TET_ID, TET_IN, () => (saved = true));
  await flush();
  expect(writes()).toEqual([`PUT ${GOALS}/${TET_ID} ${JSON.stringify(TET_IN)}`]);
  expect(gets()).toHaveLength(2);
  expect(saved).toBe(true);
});

test("a second Save while the first is pending sends nothing", async () => {
  const { c, writes } = await server();
  c.open();
  await flush();
  c.saveGoal(TET_ID, TET_IN);
  c.saveGoal(TET_ID, TET_IN);
  await flush();
  expect(writes()).toHaveLength(1);
});

test("deleting a fund hands back what DELETE returned, and restoring sends exactly that", async () => {
  const { c, gets, writes } = await server();
  c.open();
  await flush();
  let got: GoalDeleted | null = null;
  c.deleteGoal(TET_ID, (d) => (got = d));
  await flush();
  expect(got!.goal.contributions.map((x) => x.date)).toEqual(["2026-10-03"]);

  c.restoreGoal(got!);
  await flush();
  expect(writes()).toEqual([`DELETE ${GOALS}/${TET_ID}`, `POST ${GOALS}/${TET_ID}/restore ${JSON.stringify(GOAL_DELETED)}`]);
  expect(gets()).toHaveLength(3);
});

test("a failed save keeps the list and carries the plugin message, and runs no callback", async () => {
  const { http } = await fakeHttp((req) => (req.method === "GET" ? json(200, PAGE) : envelope("expenses_goal_overdrawn", 422)));
  const c = new FundsController(createExpensesApi(http), clock);
  c.open();
  await flush();
  let done = false;
  c.saveGoal(TET_ID, TET_IN, () => (done = true));
  await flush();
  expect(data(c).error).toEqual({ key: "expenses_goal_overdrawn" });
  expect(data(c).value.goals.map((g) => g.id)).toEqual([TET_ID]);
  expect(done).toBe(false);
});

test("a first load that fails is Error, and open retries it", async () => {
  let fail = true;
  const { http } = await fakeHttp(() => (fail ? envelope("internal_error", 500) : json(200, PAGE)));
  const c = new FundsController(createExpensesApi(http), clock);

  c.open();
  await flush();
  expect(c.getState().kind).toBe("error");

  fail = false;
  c.open();
  await flush();
  expect(data(c).value.goals).toHaveLength(1);
});

test("the six fund errors each carry their own message", () => {
  for (const code of [
    "expenses_goal_limit", "expenses_contributions_full", "expenses_goal_overdrawn", "expenses_goal_account",
    "expenses_goal_linked", "expenses_goal_currency",
  ]) {
    expect(EXPENSES_MESSAGES[code]).toEqual({ key: code });
  }
});
```

Run: `cd web && npx vitest run src/apps/expenses/FundsController.test.ts`. Expected: FAIL (no `FundsController`).

- [ ] **Step 7: The web data layer**

In `web/src/apps/expenses/expensesApi.ts`, after `export type LoanDeleted`:

```ts
export type GoalOut = components["schemas"]["GoalOut"];
export type GoalIn = components["schemas"]["GoalIn"];
export type GoalsOut = components["schemas"]["GoalsOut"];
export type GoalDeleted = components["schemas"]["GoalDeleted"];
export type GoalPace = components["schemas"]["GoalPace"];
export type Contribution = components["schemas"]["Contribution"];
```

In `interface ExpensesApi`, after `restoreLoan`:

```ts
  /** Every goal in the view's order (spec §2) and every asset account the sheet may link. `today` ("YYYY-MM-DD") is
   *  the device's day, which dates each pace and overdue count. */
  goals(today: string): Promise<GoalsOut>;
  createGoal(input: GoalIn): Promise<GoalOut>;
  /** The whole goal, contributions included (deviation 4): the server replaces it. */
  saveGoal(id: string, input: GoalIn): Promise<GoalOut>;
  /** The goal as it was: the only body `restoreGoal` may be given. */
  deleteGoal(id: string): Promise<GoalDeleted>;
  restoreGoal(deleted: GoalDeleted): Promise<GoalOut>;
```

In `createExpensesApi`, after `const loan = …`:

```ts
  const goal = (goal_id: string) => ({ params: { path: { goal_id } } });
```

and after `restoreLoan: …`:

```ts
    goals: (today) => must(http.api.GET("/v1/apps/expenses/goals", { params: { query: { today } } })),
    createGoal: (input) => must(http.api.POST("/v1/apps/expenses/goals", { body: input })),
    saveGoal: (id, input) => must(http.api.PUT("/v1/apps/expenses/goals/{goal_id}", { ...goal(id), body: input })),
    deleteGoal: (id) => must(http.api.DELETE("/v1/apps/expenses/goals/{goal_id}", goal(id))),
    restoreGoal: (d) => must(http.api.POST("/v1/apps/expenses/goals/{goal_id}/restore", { ...goal(d.id), body: d })),
```

In `web/src/apps/expenses/expensesLogic.ts`, at the end of `EXPENSES_MESSAGES`:

```ts
  expenses_goal_limit: { key: "expenses_goal_limit" },
  expenses_contributions_full: { key: "expenses_contributions_full" },
  expenses_goal_overdrawn: { key: "expenses_goal_overdrawn" },
  expenses_goal_account: { key: "expenses_goal_account" },
  expenses_goal_linked: { key: "expenses_goal_linked" },
  expenses_goal_currency: { key: "expenses_goal_currency" },
```

Create `web/src/apps/expenses/FundsController.ts`:

```ts
import { deviceTimeZone, ymdIn } from "@/platform/dates";
import { PluginController } from "@/platform/PluginController";
import { refreshing } from "@/platform/screenState";
import type { ExpensesApi, GoalDeleted, GoalIn, GoalsOut } from "./expensesApi";
import { EXPENSES_MESSAGES } from "./expensesLogic";

/**
 * FundsViewModel.kt, line for line: the Funds view (spec §4.2), every goal with its progress, pace and link, as the
 * server derives them, and the asset accounts the goal sheet may link. Nothing is derived here: a write reloads the
 * view.
 */
export class FundsController extends PluginController<GoalsOut> {
  // The write in flight, if any; see mutate().
  private writing = false;

  constructor(
    private readonly api: ExpensesApi,
    private readonly today: () => string = () => ymdIn(Date.now(), deviceTimeZone()),
  ) {
    super(EXPENSES_MESSAGES);
  }

  /** One copy for offline (Plan 5): the funds as last loaded. */
  protected override snapshotKey(): string | null {
    return "expenses:funds";
  }

  /**
   * The view came on screen (deviation 11). A balance set on Assets or in chat moves a linked fund, so a return reloads
   * quietly over the list; the first open loads from nothing. Nothing while a load is in flight.
   */
  open(): void {
    if (this.loadInFlight) return;
    if (this.state.kind === "data") this.load(false);
    else this.refresh();
  }

  refresh(): void {
    this.updateState(refreshing);
    this.load(true);
  }

  createGoal(input: GoalIn, onSuccess?: () => void): void {
    this.mutate(async () => void (await this.api.createGoal(input)), onSuccess);
  }

  /** The whole goal, contributions included (deviation 4). */
  saveGoal(id: string, input: GoalIn, onSuccess?: () => void): void {
    this.mutate(async () => void (await this.api.saveGoal(id, input)), onSuccess);
  }

  /** `onDeleted` gets what DELETE returned; Undo restores exactly that. */
  deleteGoal(id: string, onDeleted?: (d: GoalDeleted) => void): void {
    this.mutate(async (signal) => {
      const d = await this.api.deleteGoal(id);
      if (!signal.aborted) onDeleted?.(d);
    });
  }

  restoreGoal(d: GoalDeleted): void {
    this.mutate(async () => void (await this.api.restoreGoal(d)));
  }

  /** The one GET: `launchLoad` supersedes any older one, so a slower, older GET can never land last. */
  private load(reload: boolean): void {
    void this.launchLoad(async (signal) => {
      const page = await this.api.goals(this.today());
      if (signal.aborted) return;
      // Keep an error a mutation raised while this load was in flight.
      this.updateState((s) => ({ kind: "data", value: page, error: s.kind === "data" ? s.error : undefined }));
    }, { reload });
  }

  /** As AssetsController's: one at a time, refused offline before the flag is taken, and the reload goes through
   *  load(), so the newest view wins. A failed write reloads nothing. */
  private mutate(call: (signal: AbortSignal) => Promise<void>, onSuccess?: () => void): void {
    if (this.writing || this.refusedOffline()) return;
    this.writing = true;
    void this.guarded(async (signal) => {
      try {
        await call(signal);
      } finally {
        this.writing = false;
      }
      if (signal.aborted) return;
      onSuccess?.();
      this.load(false);
    });
  }
}
```

`SNAPSHOT_VERSION` stays 3: a new key needs no bump, only a changed shape under an old one does.

- [ ] **Step 8: Run everything for this task**

Run: `cd web && npm run typecheck && npm run lint && npx vitest run src/apps/expenses`. Expected: PASS.
Run (unsandboxed): `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh ktlintCheck :apps-expenses-ui:testDebugUnitTest --console=plain -q`. Expected: PASS.
Run: `~/.local/bin/uv.exe run python tools/lint/check_parity.py` and `~/.local/bin/uv.exe run python tools/lint/check_isolation.py`. Expected: clean (`FundsController.test.ts` ports all nine titles of `FundsViewModelTest.kt`).

- [ ] **Step 9: Commit**

```bash
git add apps/expenses/ui/src/main/kotlin/generated web/src/generated apps/expenses/ui/src/main/kotlin/ExpensesApi.kt apps/expenses/ui/src/main/kotlin/FundsViewModel.kt apps/expenses/ui/src/test/kotlin/FundsViewModelTest.kt apps/expenses/ui/src/main/res/values/strings.xml apps/expenses/ui/src/main/res/values-vi/strings.xml web/src/apps/expenses/expensesApi.ts web/src/apps/expenses/expensesLogic.ts web/src/apps/expenses/FundsController.ts web/src/apps/expenses/FundsController.test.ts
git diff --cached --stat
git commit -m "feat(expenses): the goal calls and the Funds view state on both clients

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 5: Android logic — the goal draft, the Tết table, the row's line

**Files:**
- Create: `apps/expenses/ui/src/main/kotlin/GoalLogic.kt`
- Modify: `apps/expenses/ui/src/main/kotlin/LoanLogic.kt` (`shownAmount` becomes `internal`)
- Test: `apps/expenses/ui/src/test/kotlin/GoalLogicTest.kt` (new; no web file names it until Task 7, so the parity lint does not check it yet)

**Interfaces:**
- Consumes: Task 4's generated `GoalOut`, `GoalIn`, `Contribution`, `GoalPace`, `AccountOut`; `LoanLogic.parseLoanAmount`, `shownAmount`; `AssetsLogic.ASSET`.
- Produces (Task 6 and the web port in Task 7 rely on these exact names):
  - `TET_DAYS: List<LocalDate>`, `nextTet(today): LocalDate?`, `GOAL_GLYPH = "🎯"`, `TET_GLYPH = "🧧"`, `CONTRIBUTION_CAP = 500`.
  - `ContributionDraft(amount: String, out: Boolean, date: LocalDate, note: String?)` with `signed(): BigDecimal?`.
  - `GoalDraft(name, emoji, currency, target, due: LocalDate?, linked: Boolean, accountId: String?, contributions: List<ContributionDraft>)` with `contributed`, `overdrawn`, `isValid`, `toInput()`, `withTet(name, today)`, `withLinked(linked, accounts)`, `withCurrency(code, accounts)`, `withContributionAdded(out, today)`, `withContribution(index, c)`, `withoutContribution(index)`; `GoalDraft.new(currency)`, `GoalDraft.of(goal)`.
  - `linkableAccounts(accounts, currency)`, `GoalLine` (`Pace(perMonth, due)`, `Overdue(months)`, `Percent(percent)`, `Reached`), `goalLine(goal)`, `percentOf(ratio)`, `fillOf(goal)`, `openGoals(goals)`, `reachedGoals(goals)`, `paceShowsYear(due, today)`.

- [ ] **Step 1: Write the failing tests**

Create `apps/expenses/ui/src/test/kotlin/GoalLogicTest.kt`:

```kotlin
package com.superin.apps.expenses

import com.superin.apps.expenses.generated.AccountOut
import com.superin.apps.expenses.generated.Contribution
import com.superin.apps.expenses.generated.GoalIn
import com.superin.apps.expenses.generated.GoalOut
import com.superin.apps.expenses.generated.GoalPace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

private val TODAY = LocalDate.of(2026, 10, 22)

/** Tết as the server answers it: 3,500,000 put in and 170,000 taken out of 10,000,000, due 6 February. */
private fun tet(
    reached: Boolean = false,
    ratio: String = "0.3330",
    pace: GoalPace? = GoalPace("1334000", 5),
    overdue: Int? = null,
    due: String? = "2027-02-06",
    accountId: String? = null,
) = GoalOut(
    id = "g1",
    name = "Tết",
    emoji = "🧧",
    currency = "VND",
    target = "10000000.00",
    due = due,
    accountId = accountId,
    accountName = accountId?.let { "VCB" },
    contributions = listOf(Contribution("3500000", "2026-10-01", "lương"), Contribution("-170000", "2026-10-15", null)),
    progress = "3330000",
    ratio = ratio,
    reached = reached,
    pace = pace,
    overdueMonths = overdue,
)

private val VCB = AccountOut("a1", "VCB", null, ASSET, "bank", "VND", "12000000", "2026-10-01")
private val CHASE = AccountOut("a2", "Chase", null, ASSET, "bank", "USD", "300", "2026-10-01")
private val MOMO = AccountOut("a3", "MoMo", null, ASSET, "ewallet", "VND", "500000", "2026-10-01")

class GoalLogicTest {
    @Test
    fun `the next Tết is the first one after today, and there is none after the table's last`() {
        assertEquals(LocalDate.of(2027, 2, 6), nextTet(TODAY))
        // On Tết itself the chip offers next year's (deviation 16).
        assertEquals(LocalDate.of(2028, 1, 26), nextTet(LocalDate.of(2027, 2, 6)))
        // Vietnam's, not China's (deviation 1).
        assertEquals(LocalDate.of(2030, 2, 2), nextTet(LocalDate.of(2030, 1, 1)))
        assertNull(nextTet(LocalDate.of(2036, 1, 28)))
        assertEquals(10, TET_DAYS.size)
        assertEquals(TET_DAYS.sorted(), TET_DAYS)
    }

    @Test
    fun `the Tết chip fills the name, the red envelope and the next Tết`() {
        val tet = GoalDraft.new("VND").withTet("Tết", TODAY)
        assertEquals(listOf("Tết", TET_GLYPH), listOf(tet?.name, tet?.emoji))
        assertEquals(LocalDate.of(2027, 2, 6), tet?.due)
        assertNull(GoalDraft.new("VND").withTet("Tết", LocalDate.of(2036, 2, 1)))
    }

    @Test
    fun `a draft is valid with a name and a target, and never takes out more than it puts in`() {
        val draft = GoalDraft.new("VND")
        assertFalse(draft.isValid)
        val named = draft.copy(name = "Laptop", target = "20000000")
        assertTrue(named.isValid)
        assertFalse(named.copy(name = " ").isValid)
        assertFalse(named.copy(name = "x".repeat(41)).isValid)
        assertFalse(named.copy(target = "0").isValid)
        assertFalse(named.copy(currency = "vnd").isValid)
        val saved = named.copy(
            contributions = listOf(
                ContributionDraft("500000", false, TODAY, null),
                ContributionDraft("500000", true, TODAY, null),
            ),
        )
        assertTrue(saved.isValid)
        assertFalse(saved.overdrawn)
        val over = saved.withContribution(1, ContributionDraft("500001", true, TODAY, null))
        assertTrue(over.overdrawn)
        assertFalse(over.isValid)
        // A row still being typed is no amount yet: not valid, and not overdrawn either.
        val typing = saved.withContribution(1, ContributionDraft("", true, TODAY, null))
        assertFalse(typing.isValid)
        assertFalse(typing.overdrawn)
        // From an account needs an account.
        assertFalse(named.copy(linked = true).isValid)
        assertTrue(named.copy(linked = true, accountId = "a1").isValid)
    }

    @Test
    fun `a draft goes out whole, contributions oldest first and signed, an empty emoji as none`() {
        val draft = GoalDraft(
            " Tết ",
            " ",
            "VND",
            "10000000.50",
            LocalDate.of(2027, 2, 6),
            false,
            "a1",
            listOf(
                ContributionDraft("200", true, LocalDate.of(2026, 10, 15), null),
                ContributionDraft("250,5", false, LocalDate.of(2026, 10, 1), "lương"),
            ),
        )
        assertEquals(
            GoalIn(
                "Tết",
                null,
                "VND",
                "10000000.50",
                "2027-02-06",
                null,
                listOf(Contribution("250.5", "2026-10-01", "lương"), Contribution("-200", "2026-10-15", null)),
            ),
            draft.toInput(),
        )
        // From an account sends the account and keeps the contributions (spec §1.1).
        val linked = draft.copy(linked = true).toInput()
        assertEquals("a1", linked.accountId)
        assertEquals(2, linked.contributions.size)
    }

    @Test
    fun `a goal opens in the sheet as it stands, and an unresolved link opens as Manual`() {
        assertEquals(
            GoalDraft(
                "Tết",
                "🧧",
                "VND",
                "10000000",
                LocalDate.of(2027, 2, 6),
                false,
                null,
                listOf(
                    ContributionDraft("3500000", false, LocalDate.of(2026, 10, 1), "lương"),
                    ContributionDraft("170000", true, LocalDate.of(2026, 10, 15), null),
                ),
            ),
            GoalDraft.of(tet()),
        )
        val linked = GoalDraft.of(tet(accountId = "a1"))
        assertTrue(linked.linked)
        assertEquals("a1", linked.accountId)
        // The server answers a link that no longer resolves as none (deviation 15): Manual, and Save clears it.
        assertNull(GoalDraft.of(tet()).toInput().accountId)
        // An unchanged goal goes back as it came, its note kept (deviation 10).
        assertEquals(tet().contributions, GoalDraft.of(tet()).toInput().contributions)
    }

    @Test
    fun `Add and Take out add an empty row of their sign, dated today, and a row can be removed`() {
        val draft = GoalDraft.new("VND").withContributionAdded(out = false, TODAY).withContributionAdded(out = true, TODAY)
        assertEquals(
            listOf(ContributionDraft("", false, TODAY, null), ContributionDraft("", true, TODAY, null)),
            draft.contributions,
        )
        assertEquals(listOf(ContributionDraft("", true, TODAY, null)), draft.withoutContribution(0).contributions)
        assertEquals("5", draft.withContribution(1, draft.contributions[1].copy(amount = "5")).contributions[1].amount)
    }

    @Test
    fun `From an account picks the first asset account in the goal's currency, and Manual keeps the pick unsent`() {
        val accounts = listOf(CHASE, VCB, MOMO)
        assertEquals(listOf(VCB, MOMO), linkableAccounts(accounts, "VND"))
        val linked = GoalDraft.new("VND").copy(name = "Nhà", target = "1").withLinked(true, accounts)
        assertEquals("a1", linked.accountId)
        val manual = linked.withLinked(false, accounts)
        assertEquals("a1", manual.accountId)
        assertNull(manual.toInput().accountId)
        // Back on From an account, the pick stands.
        assertEquals("a3", linked.copy(accountId = "a3").withLinked(false, accounts).withLinked(true, accounts).accountId)
        // With no account in the currency there is nothing to pick.
        assertNull(GoalDraft.new("EUR").withLinked(true, accounts).accountId)
    }

    @Test
    fun `a currency change drops a link in the old currency`() {
        val accounts = listOf(VCB, CHASE)
        val linked = GoalDraft.new("VND").withLinked(true, accounts)
        assertEquals("a2", linked.withCurrency("USD", accounts).accountId)
        assertNull(GoalDraft.new("VND").withCurrency("USD", accounts).accountId)
        assertEquals(linked, linked.withCurrency("VND", accounts))
    }

    @Test
    fun `a row says the pace, the months overdue, the percent, or reached`() {
        assertEquals(GoalLine.Pace("1334000", LocalDate.of(2027, 2, 6)), goalLine(tet()))
        assertEquals(GoalLine.Overdue(2), goalLine(tet(pace = null, overdue = 2, due = "2026-08-31")))
        assertEquals(GoalLine.Percent(33), goalLine(tet(pace = null, due = null)))
        assertEquals(GoalLine.Reached, goalLine(tet(reached = true, ratio = "1.0000", pace = null)))
    }

    @Test
    fun `the percent is floored, so a fund never reads 100 before it is reached`() {
        assertEquals(99, percentOf("0.9999"))
        assertEquals(100, percentOf("1.0000"))
        assertEquals(20, percentOf("0.2"))
        assertEquals(0, percentOf("0"))
        assertEquals(0, percentOf("lots"))
    }

    @Test
    fun `the bar fills to the ratio, and a reached goal's bar is full`() {
        assertEquals(0.333f, fillOf(tet()), 0.0001f)
        assertEquals(1f, fillOf(tet(reached = true, ratio = "1.0000", pace = null)), 0f)
        assertEquals(0f, fillOf(tet(ratio = "lots")), 0f)
    }

    @Test
    fun `open goals keep the server's order and reached ones come apart`() {
        val a = tet().copy(id = "a")
        val b = tet(due = null, pace = null).copy(id = "b")
        val done = tet(reached = true, ratio = "1.0000", pace = null).copy(id = "c")
        assertEquals(listOf("a", "b"), openGoals(listOf(a, b, done)).map { it.id })
        assertEquals(listOf("c"), reachedGoals(listOf(a, b, done)).map { it.id })
    }

    @Test
    fun `the pace date shows its year only beyond twelve months`() {
        assertFalse(paceShowsYear(LocalDate.of(2027, 2, 6), TODAY))
        assertFalse(paceShowsYear(LocalDate.of(2027, 10, 22), TODAY))
        assertTrue(paceShowsYear(LocalDate.of(2027, 10, 23), TODAY))
    }
}
```

Run (unsandboxed): `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh :apps-expenses-ui:testDebugUnitTest --tests '*GoalLogicTest*' --console=plain -q`. Expected: FAIL to compile (`GoalDraft`, `nextTet`, …).

- [ ] **Step 2: `shownAmount` is shared**

In `apps/expenses/ui/src/main/kotlin/LoanLogic.kt`, replace:

```kotlin
private fun shownAmount(amount: String): String = BigDecimal(amount).stripTrailingZeros().toPlainString()
```

with:

```kotlin
internal fun shownAmount(amount: String): String = BigDecimal(amount).stripTrailingZeros().toPlainString()
```

- [ ] **Step 3: `apps/expenses/ui/src/main/kotlin/GoalLogic.kt`**

```kotlin
package com.superin.apps.expenses

import com.superin.apps.expenses.generated.AccountOut
import com.superin.apps.expenses.generated.Contribution
import com.superin.apps.expenses.generated.GoalIn
import com.superin.apps.expenses.generated.GoalOut
import java.io.Serializable
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

// apps/expenses/service/models.py: a 1..40 name, at most 500 contributions.
private const val GOAL_NAME_MAX = 40
internal const val CONTRIBUTION_CAP = 500

/** What a goal with no emoji draws (spec §1.1). */
internal const val GOAL_GLYPH = "🎯"

/** The Tết chip's emoji (spec §4.3). */
internal const val TET_GLYPH = "🧧"

/**
 * Lunar New Year's Day in Vietnam, 2027 to 2036 (spec §4.3, deviation 1): Hồ Ngọc Đức's calendar at UTC+7, which puts
 * 2030's on 2 February where the Chinese calendar has the 3rd. web/src/apps/expenses/expensesLogic.ts holds the same.
 * ponytail: after the last one the chip hides; extend the table before 2036 ends.
 */
internal val TET_DAYS: List<LocalDate> = listOf(
    "2027-02-06",
    "2028-01-26",
    "2029-02-13",
    "2030-02-02",
    "2031-01-23",
    "2032-02-11",
    "2033-01-31",
    "2034-02-19",
    "2035-02-08",
    "2036-01-28",
).map(LocalDate::parse)

/** The first Tết strictly after [today] (deviation 16); null after the table's last, and the chip hides. */
internal fun nextTet(today: LocalDate): LocalDate? = TET_DAYS.firstOrNull { it.isAfter(today) }

/**
 * One contribution as the goal sheet holds it (deviation 13): typed as a positive amount, its sign set by the button
 * that added it ([out] for "− Take out"). The [note] comes from chat; the sheet never shows it, and keeps it
 * (deviation 10).
 */
internal data class ContributionDraft(
    val amount: String,
    val out: Boolean,
    val date: LocalDate,
    val note: String?,
) : Serializable {
    /** The signed amount, or null while the field is not an amount. */
    fun signed(): BigDecimal? = parseLoanAmount(amount)?.let(::BigDecimal)?.let { if (out) it.negate() else it }
}

/**
 * What the goal sheet's fields hold, as typed. [Serializable] so [ExpensesScreen] keeps it across a rotation with a
 * plain `rememberSaveable`, as [LoanDraft]. [linked] is the source toggle ("From an account"); [accountId] its pick,
 * kept while the toggle is on Manual so switching back restores it, and never sent then.
 */
internal data class GoalDraft(
    val name: String,
    val emoji: String,
    val currency: String,
    val target: String,
    val due: LocalDate?,
    val linked: Boolean,
    val accountId: String?,
    val contributions: List<ContributionDraft>,
) : Serializable {
    /** Σ contributions as typed; null while any of them is not an amount. */
    val contributed: BigDecimal?
        get() {
            var sum = BigDecimal.ZERO
            for (c in contributions) sum += c.signed() ?: return null
            return sum
        }

    /** More taken out than put in (spec §1.1): Save is disabled, and the sheet says why (spec §4.3). */
    val overdrawn: Boolean
        get() = (contributed?.signum() ?: 0) < 0

    // The server's checks (goals.py check_goal): a name, a target, an account while linked, and contributions that parse
    // and never take out more than they put in. The picker keeps each contribution's date out of the future; the server
    // checks the account's currency.
    val isValid: Boolean
        get() = name.trim().length in 1..GOAL_NAME_MAX &&
            parseLoanAmount(target) != null &&
            CURRENCY.matches(currency) &&
            (!linked || accountId != null) &&
            contributions.size <= CONTRIBUTION_CAP &&
            (contributed?.signum() ?: -1) >= 0

    /**
     * The whole goal, as POST and PUT take it: contributions oldest first, each signed and with its note; an empty emoji
     * as none; Manual sends no account, so saving clears a link that no longer resolves (deviation 15). Linking keeps
     * the contributions: the server stores them and ignores them while the link holds.
     */
    fun toInput(): GoalIn = GoalIn(
        name = name.trim(),
        emoji = emoji.trim().ifEmpty { null },
        currency = currency,
        target = parseLoanAmount(target)!!,
        due = due?.toString(),
        accountId = accountId.takeIf { linked },
        contributions = contributions
            .sortedBy { it.date }
            .map { Contribution(it.signed()!!.toPlainString(), it.date.toString(), it.note) },
    )

    /** The Tết chip (spec §4.3): [name], 🧧 and the next Tết. Null after the table's last, when the chip hides. */
    fun withTet(name: String, today: LocalDate): GoalDraft? =
        nextTet(today)?.let { copy(name = name, emoji = TET_GLYPH, due = it) }

    /** The source toggle: "From an account" picks the first account in the goal's currency unless one is picked. */
    fun withLinked(linked: Boolean, accounts: List<AccountOut>): GoalDraft = copy(
        linked = linked,
        accountId = if (linked) accountId ?: linkableAccounts(accounts, currency).firstOrNull()?.id else accountId,
    )

    /** A new goal's currency (only a new one has the field): a pick in the old currency cannot stay. */
    fun withCurrency(code: String, accounts: List<AccountOut>): GoalDraft {
        if (code == currency) return this
        val first = linkableAccounts(accounts, code).firstOrNull()?.id
        return copy(currency = code, accountId = first.takeIf { linked })
    }

    /** "＋ Add" or "− Take out" (spec §4.3): an empty row of that sign, dated today. */
    fun withContributionAdded(out: Boolean, today: LocalDate): GoalDraft =
        copy(contributions = contributions + ContributionDraft("", out, today, null))

    fun withContribution(index: Int, contribution: ContributionDraft): GoalDraft =
        copy(contributions = contributions.mapIndexed { i, c -> if (i == index) contribution else c })

    fun withoutContribution(index: Int): GoalDraft =
        copy(contributions = contributions.filterIndexed { i, _ -> i != index })

    companion object {
        private val CURRENCY = Regex("^[A-Z]{3}$")

        /** A new goal: no name, emoji, target or due date; Manual, in [currency]. */
        fun new(currency: String) = GoalDraft("", "", currency, "", null, false, null, emptyList())

        /**
         * [goal] as the sheet opens it: its own fields, each amount as a field shows it, each contribution's sign on
         * its row. A link the server answered as none opens on Manual (deviation 15).
         */
        fun of(goal: GoalOut) = GoalDraft(
            goal.name,
            goal.emoji.orEmpty(),
            goal.currency,
            shownAmount(goal.target),
            goal.due?.let(LocalDate::parse),
            goal.accountId != null,
            goal.accountId,
            goal.contributions.map { c ->
                val amount = BigDecimal(c.amount)
                ContributionDraft(
                    shownAmount(amount.abs().toPlainString()),
                    amount.signum() < 0,
                    LocalDate.parse(c.date),
                    c.note,
                )
            },
        )
    }
}

/** The asset accounts a goal in [currency] may follow (spec §1.1). GoalsOut lists asset accounts in every currency. */
internal fun linkableAccounts(accounts: List<AccountOut>, currency: String): List<AccountOut> =
    accounts.filter { it.kind == ASSET && it.currency == currency }

/** A goal row's one line (spec §4.2, deviation 12). */
internal sealed interface GoalLine {
    /** "Save X a month to make it by D". */
    data class Pace(val perMonth: String, val due: LocalDate) : GoalLine

    /** "N months overdue", in the error colour. */
    data class Overdue(val months: Int) : GoalLine

    /** An undated goal: "N% there". */
    data class Percent(val percent: Int) : GoalLine

    /** "Reached ✓". */
    data object Reached : GoalLine
}

internal fun goalLine(goal: GoalOut): GoalLine {
    val pace = goal.pace
    val due = goal.due?.let(LocalDate::parse)
    val overdue = goal.overdueMonths
    return when {
        goal.reached -> GoalLine.Reached
        overdue != null -> GoalLine.Overdue(overdue)
        pace != null && due != null -> GoalLine.Pace(pace.perMonth, due)
        else -> GoalLine.Percent(percentOf(goal.ratio))
    }
}

/** The ratio as a whole percent, floored as the server floors the ratio: a fund never reads 100% before it is reached. */
internal fun percentOf(ratio: String): Int {
    val value = ratio.toBigDecimalOrNull() ?: return 0
    return value.movePointRight(2).setScale(0, RoundingMode.FLOOR).toInt().coerceIn(0, 100)
}

/** The bar's fill (layout only, so a Float): the server's ratio, and full once reached (deviation 12). */
internal fun fillOf(goal: GoalOut): Float =
    if (goal.reached) 1f else goal.ratio.toFloatOrNull()?.coerceIn(0f, 1f) ?: 0f

// The server lists open goals first, soonest due first, then reached ones newest first (spec §2).
internal fun openGoals(goals: List<GoalOut>): List<GoalOut> = goals.filterNot { it.reached }

internal fun reachedGoals(goals: List<GoalOut>): List<GoalOut> = goals.filter { it.reached }

/** The pace's date is month and day within the next 12 months, and carries its year beyond them (deviation 12). */
internal fun paceShowsYear(due: LocalDate, today: LocalDate): Boolean = due.isAfter(today.plusYears(1))
```

- [ ] **Step 4: Run the tests**

Run (unsandboxed): `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh ktlintCheck :apps-expenses-ui:testDebugUnitTest --tests '*GoalLogicTest*' --tests '*LoanLogicTest*' --console=plain -q`. Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add apps/expenses/ui/src/main/kotlin/GoalLogic.kt apps/expenses/ui/src/main/kotlin/LoanLogic.kt apps/expenses/ui/src/test/kotlin/GoalLogicTest.kt
git diff --cached --stat
git commit -m "feat(expenses): the goal draft, the Tết table and the fund row's line on Android

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 6: Android UI — the three-way switch, the Funds view, the goal sheet, the goal card and `Content`

**Files:**
- Create: `apps/expenses/ui/src/main/kotlin/FundsView.kt`, `apps/expenses/ui/src/main/kotlin/GoalSheet.kt`
- Modify: `apps/expenses/ui/src/main/kotlin/ExpensesScreen.kt`, `ExpensesAppEntry.kt`, `ExpensesChatCard.kt`, `LoansView.kt` (`DoneToggle`), `LoanSheet.kt` (`DateRow`)
- Modify: `apps/expenses/ui/src/main/res/values/strings.xml`, `apps/expenses/ui/src/main/res/values-vi/strings.xml`, `tools/lint/parity_exceptions.txt`, `web/src/generated/strings` (codegen)
- Test: `apps/expenses/ui/src/test/kotlin/GoalSheetTest.kt` (new), `ExpensesScreenTest.kt`, `ExpensesRouteTest.kt`, `ExpensesAppEntryTest.kt`, `ExpensesChatCardTest.kt`

**Interfaces:**
- Consumes: Task 4's `FundsViewModel`, `GoalsOut`, `GoalOut`, `GoalIn`, `GoalDeleted`; Task 5's `GoalLogic.kt`; `formatMoney`, `shortDate`, `newAccountCurrency`, `currencyOptions`, `CurrencyField`, `EmojiField`, `ExpenseDatePickerDialog`, `AmountGrouping`, `FIRST_LOAD_ERROR_HEIGHT`, `rowMotion`, `insetGroupItem`, `AnimatedRow`, `animatedColor`, `animatedEnabled`, `Motion`.
- Produces:
  - `enum class ExpensesView { Spending, Assets, Funds }`; `ViewSwitch` with three segments.
  - `ExpensesRoute(vm, assetsVm, fundsVm, editExpenseId, editMonth, openBudget, openAssets = null, openFunds = null)`.
  - `ExpensesScreen(…, funds, openFunds, onOpenFundsConsumed, onOpenFunds, onRefreshFunds, onCreateGoal, onSaveGoal, onDeleteGoal, onRestoreGoal, onFundsErrorShown)`, after `onAssetsErrorShown`.
  - `LazyListScope.fundsItems(state, today, locale, reachedOpen, onRetry, onOpen, onAdd, onAddTet, onToggleReached)`, `GoalBar(fraction, color, modifier)`, `paceDate(due, today, locale)`.
  - `GoalSheet(editing, draft, onDraft, dirty, accounts, currencies, today, error, onSave, onDelete, deleteName, onDismiss)`.
  - `FundsTarget(goal)`, `GOAL_EVENTS`, `fundsTargetOf(params)`; `GoalEvent`, `GoalCard`, `goalCardOf(card)`, `goalCardFill(card)`, `GoalChatCard(card, onOpen)`.
  - `DoneToggle(label, open, onToggle, modifier)` and `DateRow(...)` become `internal`.

- [ ] **Step 1: The strings**

In `apps/expenses/ui/src/main/res/values/strings.xml`, after `expenses_view_assets`:

```xml
    <string name="expenses_view_funds">Funds</string>
```

and before `</resources>`:

```xml
    <!-- Funds (funds spec §4, §5.2) -->
    <string name="expenses_goal_new">New fund</string>
    <string name="expenses_goal_edit">Edit fund</string>
    <string name="expenses_goal_progress">%1$s / %2$s</string>
    <string name="expenses_goal_pace">Save %1$s a month to make it by %2$s</string>
    <plurals name="expenses_goal_overdue">
        <item quantity="one">%d month overdue</item>
        <item quantity="other">%d months overdue</item>
    </plurals>
    <string name="expenses_goal_percent">%1$d%% there</string>
    <string name="expenses_goal_linked_to">Linked to %1$s</string>
    <string name="expenses_goals_reached">Reached (%1$d)</string>
    <string name="expenses_goal_reached">Reached ✓</string>
    <string name="expenses_funds_empty_title">Make your first fund</string>
    <string name="expenses_goal_tet">Tết</string>
    <string name="expenses_goal_other">Another fund</string>
    <string name="expenses_goal_field_name">Name</string>
    <string name="expenses_goal_field_target">Target</string>
    <string name="expenses_goal_field_due">Due</string>
    <string name="expenses_goal_due_remove">Remove due date</string>
    <string name="expenses_goal_source_manual">Manual</string>
    <string name="expenses_goal_source_account">From an account</string>
    <string name="expenses_goal_field_account">Account</string>
    <string name="expenses_goal_no_accounts">No asset account yet</string>
    <string name="expenses_goal_contributions">Money in and out</string>
    <string name="expenses_goal_put_in">Add</string>
    <string name="expenses_goal_take_out">Take out</string>
    <string name="expenses_goal_contribution_remove">Remove entry</string>
    <string name="expenses_goal_overdrawn_reason">More is taken out than was put in.</string>
    <string name="expenses_goal_delete">Delete fund</string>
    <string name="expenses_goal_delete_title">Delete “%1$s”?</string>
    <string name="expenses_goal_delete_body">Its money in and out is deleted too. No account balance changes.</string>
    <string name="expenses_goal_deleted">Fund deleted</string>
    <string name="expenses_card_goal_created">Fund created</string>
    <string name="expenses_card_goal_added">Fund updated</string>
    <string name="expenses_card_open_funds">Open</string>
```

In `values-vi/strings.xml`, after `expenses_view_assets`:

```xml
    <string name="expenses_view_funds">Quỹ</string>
```

and before `</resources>`:

```xml
    <!-- Funds (funds spec §4, §5.2) -->
    <string name="expenses_goal_new">Quỹ mới</string>
    <string name="expenses_goal_edit">Sửa quỹ</string>
    <string name="expenses_goal_progress">%1$s / %2$s</string>
    <string name="expenses_goal_pace">Để dành %1$s/tháng là kịp %2$s</string>
    <plurals name="expenses_goal_overdue">
        <item quantity="other">Quá hạn %d tháng</item>
    </plurals>
    <string name="expenses_goal_percent">Đã được %1$d%%</string>
    <string name="expenses_goal_linked_to">Gắn với %1$s</string>
    <string name="expenses_goals_reached">Đã đạt (%1$d)</string>
    <string name="expenses_goal_reached">Đã đạt ✓</string>
    <string name="expenses_funds_empty_title">Tạo quỹ đầu tiên</string>
    <string name="expenses_goal_tet">Tết</string>
    <string name="expenses_goal_other">Quỹ khác</string>
    <string name="expenses_goal_field_name">Tên quỹ</string>
    <string name="expenses_goal_field_target">Mục tiêu</string>
    <string name="expenses_goal_field_due">Hạn</string>
    <string name="expenses_goal_due_remove">Bỏ hạn</string>
    <string name="expenses_goal_source_manual">Tự ghi</string>
    <string name="expenses_goal_source_account">Theo tài khoản</string>
    <string name="expenses_goal_field_account">Tài khoản</string>
    <string name="expenses_goal_no_accounts">Chưa có tài khoản tài sản</string>
    <string name="expenses_goal_contributions">Tiền nạp và rút</string>
    <string name="expenses_goal_put_in">Nạp</string>
    <string name="expenses_goal_take_out">Rút</string>
    <string name="expenses_goal_contribution_remove">Xoá lần ghi</string>
    <string name="expenses_goal_overdrawn_reason">Số tiền rút nhiều hơn số đã nạp.</string>
    <string name="expenses_goal_delete">Xoá quỹ</string>
    <string name="expenses_goal_delete_title">Xoá quỹ “%1$s”?</string>
    <string name="expenses_goal_delete_body">Các lần nạp và rút cũng bị xoá. Số dư tài khoản không đổi.</string>
    <string name="expenses_goal_deleted">Đã xoá quỹ</string>
    <string name="expenses_card_goal_created">Đã tạo quỹ</string>
    <string name="expenses_card_goal_added">Đã cập nhật quỹ</string>
    <string name="expenses_card_open_funds">Mở</string>
```

The "＋ Quỹ mới" row and the accessory share `expenses_goal_new`; the plus is a symbol prefixed in code. The empty state's "🧧 Tết" is `TET_GLYPH` and `expenses_goal_tet`.

- [ ] **Step 2: Share `DoneToggle` and `DateRow` (deviation 17)**

In `apps/expenses/ui/src/main/kotlin/LoansView.kt`, replace the `DoneToggle` header and its title text:

```kotlin
/** "Done (N)" or "Reached (N)" ([label]), opening and closing its rows; its chevron turns with it (spec §4.6). */
@Composable
internal fun DoneToggle(label: String, open: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
```

and inside it:

```kotlin
        Text(
            label,
            Modifier.weight(1f),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
```

In `loanItems`, replace the toggle's item:

```kotlin
    item(key = "assets-loans-done") {
        DoneToggle(stringResource(R.string.expenses_loans_done, settled.size), doneOpen, onToggleDone, rowMotion())
    }
```

In `apps/expenses/ui/src/main/kotlin/LoanSheet.kt`, change `private fun DateRow(` to `internal fun DateRow(`.

- [ ] **Step 3: `apps/expenses/ui/src/main/kotlin/FundsView.kt`**

```kotlin
package com.superin.apps.expenses

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.superin.apps.expenses.generated.AccountOut
import com.superin.apps.expenses.generated.Contribution
import com.superin.apps.expenses.generated.GoalOut
import com.superin.apps.expenses.generated.GoalPace
import com.superin.apps.expenses.generated.GoalsOut
import com.superin.platform.sdk.ui.IllustratedState
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.MascotPose
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.SettingsRow
import com.superin.platform.sdk.ui.SuperinErrorRetry
import com.superin.platform.sdk.ui.SuperinSkeleton
import com.superin.platform.sdk.ui.insetGroupItem
import com.superin.platform.sdk.ui.theme.AnimatedRow
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.animatedColor
import com.superin.platform.sdk.ui.theme.rowMotion
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** A goal row's emoji tile: the account rows' 40 dp. */
private val GoalTileSize = 40.dp

/** Where a row's text starts: the row's inset, the tile, the gap. The separator lines up on it. */
private val GoalTextIndent = Spacing.base + GoalTileSize + Spacing.md

private val GoalBarHeight = 6.dp

/**
 * The Funds view (spec §4.2) under the large title and the switch: the view's own state, so the user can switch back
 * while it loads or fails. Data is the open goals with no header (deviation 12), "＋ New fund", then "Reached (N)",
 * which opens onto the reached goals; with no goal, the empty state. Keys: "funds-loading", "funds-error",
 * "funds-empty", "funds-top", "goal-" and an id, "funds-add", "funds-reached"; never a Spending or an Assets key, so a
 * switch is one set of rows leaving and another arriving. A goal keeps its key from open to reached, so it moves
 * between the groups instead of being replaced. Every item moves with [rowMotion].
 *
 * @param today the device's day, which the pace's date is read against.
 * @param reachedOpen whether "Reached (N)" shows the reached goals.
 * @param onAddTet the empty state's "🧧 Tết"; null after the Tết table's last date, and the button hides.
 */
internal fun LazyListScope.fundsItems(
    state: ScreenState<GoalsOut>,
    today: LocalDate,
    locale: Locale,
    reachedOpen: Boolean,
    onRetry: () -> Unit,
    onOpen: (GoalOut) -> Unit,
    onAdd: () -> Unit,
    onAddTet: (() -> Unit)?,
    onToggleReached: () -> Unit,
) {
    val content = when (state) {
        ScreenState.Loading -> return item(key = "funds-loading") { SuperinSkeleton(rowMotion()) }
        is ScreenState.Error -> return item(key = "funds-error") {
            SuperinErrorRetry(state.message, onRetry, rowMotion().fillParentMaxHeight(FIRST_LOAD_ERROR_HEIGHT))
        }
        is ScreenState.Data -> state.value
    }
    if (content.goals.isEmpty()) {
        item(key = "funds-empty") { FundsEmpty(onAddTet, onAdd, rowMotion()) }
        return
    }
    val open = openGoals(content.goals)
    val reached = reachedGoals(content.goals)
    // A fixed gap above the first group: on the first row it would jump whenever another row became the first.
    item(key = "funds-top") { Spacer(rowMotion().height(Spacing.sm)) }
    // The open rows and the add row are one inset group, the add row its last.
    val rows = open.size + 1
    itemsIndexed(open, key = { _, g -> "goal-${g.id}" }) { i, goal ->
        GoalRow(
            goal,
            today,
            locale,
            onOpen = { onOpen(goal) },
            modifier = rowMotion().insetGroupItem(i, rows),
            separator = i > 0,
        )
    }
    item(key = "funds-add") {
        Column(rowMotion().insetGroupItem(open.size, rows)) {
            if (open.isNotEmpty()) InsetSeparator()
            // The plus is a symbol, the same in every language; the words are the resource.
            SettingsRow("＋ " + stringResource(R.string.expenses_goal_new), onClick = onAdd)
        }
    }
    if (reached.isEmpty()) return
    item(key = "funds-reached") {
        DoneToggle(
            stringResource(R.string.expenses_goals_reached, reached.size),
            reachedOpen,
            onToggleReached,
            rowMotion().padding(top = Spacing.md),
        )
    }
    if (!reachedOpen) return
    itemsIndexed(reached, key = { _, g -> "goal-${g.id}" }) { i, goal ->
        GoalRow(
            goal,
            today,
            locale,
            onOpen = { onOpen(goal) },
            modifier = rowMotion().insetGroupItem(i, reached.size),
            separator = i > 0,
        )
    }
}

/** No fund yet (spec §4.2, deviation 14): "🧧 Tết" opens a new fund filled for the next Tết, "Another fund" a blank one. */
@Composable
private fun FundsEmpty(onAddTet: (() -> Unit)?, onAdd: () -> Unit, modifier: Modifier = Modifier) {
    val tet = TET_GLYPH + " " + stringResource(R.string.expenses_goal_tet)
    IllustratedState(
        MascotPose.Present,
        title = stringResource(R.string.expenses_funds_empty_title),
        modifier = modifier,
        action = {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                if (onAddTet != null) {
                    FilledTonalButton(onClick = onAddTet, shape = PillShape) { Text(tet) }
                }
                FilledTonalButton(onClick = onAdd, shape = PillShape) {
                    Text(stringResource(R.string.expenses_goal_other))
                }
            }
        },
    )
}

/**
 * One goal (spec §4.2): the emoji tile, the name, "X / Y", the bar, then one line: the pace, the months overdue in the
 * error colour, the percent of an undated goal, or "Reached ✓"; and "Linked to <account>" while the link holds. The
 * line cross-fades and its colour fades as the goal changes (spec §4.6).
 */
@Composable
private fun GoalRow(
    goal: GoalOut,
    today: LocalDate,
    locale: Locale,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    separator: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val c = SuperinTheme.colors
    val line = goalLine(goal)
    Column(modifier) {
        if (separator) InsetSeparator(startIndent = GoalTextIndent)
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onOpen)
                .padding(horizontal = Spacing.base, vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(GoalTileSize).background(colors.secondaryContainer, MaterialTheme.shapes.medium),
                contentAlignment = Alignment.Center,
            ) {
                // Decorative: the name is the row's first line.
                Text(
                    goal.emoji ?: GOAL_GLYPH,
                    Modifier.clearAndSetSemantics {},
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Column(Modifier.weight(1f).padding(start = Spacing.md)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        goal.name,
                        Modifier.weight(1f).padding(end = Spacing.sm),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        stringResource(
                            R.string.expenses_goal_progress,
                            formatMoney(goal.progress, goal.currency, locale),
                            formatMoney(goal.target, goal.currency, locale),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
                GoalBar(
                    fillOf(goal),
                    if (line is GoalLine.Overdue) c.red else c.tint,
                    Modifier.fillMaxWidth().padding(top = Spacing.xs),
                )
                val text = goalLineText(line, goal.currency, today, locale)
                val tone = when (line) {
                    is GoalLine.Overdue -> c.red
                    GoalLine.Reached -> c.tint
                    else -> colors.onSurfaceVariant
                }
                val shownTone = animatedColor(tone, "goalLine")
                Crossfade(text, animationSpec = Motion.fast(), label = "goalLineText") { shown ->
                    Text(
                        shown,
                        Modifier.padding(top = Spacing.xs),
                        style = MaterialTheme.typography.bodyMedium,
                        color = shownTone,
                    )
                }
                // Opens and closes as the link comes and goes (spec §4.6).
                AnimatedRow(goal.accountName) { name ->
                    Text(
                        stringResource(R.string.expenses_goal_linked_to, name),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun goalLineText(line: GoalLine, currency: String, today: LocalDate, locale: Locale): String = when (line) {
    is GoalLine.Pace -> stringResource(
        R.string.expenses_goal_pace,
        formatMoney(line.perMonth, currency, locale),
        paceDate(line.due, today, locale),
    )
    is GoalLine.Overdue -> pluralStringResource(R.plurals.expenses_goal_overdue, line.months, line.months)
    is GoalLine.Percent -> stringResource(R.string.expenses_goal_percent, line.percent)
    GoalLine.Reached -> stringResource(R.string.expenses_goal_reached)
}

/** "Feb 6" / "6 thg 2" within the next 12 months; beyond them the medium date, with its year (deviation 12). */
internal fun paceDate(due: LocalDate, today: LocalDate, locale: Locale): String = if (paceShowsYear(due, today)) {
    due.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
} else {
    shortDate(due, locale)
}

/**
 * A fund's bar (spec §4.6): it grows from 0 the first time it shows, then eases to each new value; its colour fades.
 * [ProgressBar] starts at its value, so the funds' own. Decorative: the row's text says the same.
 */
@Composable
internal fun GoalBar(fraction: Float, color: Color, modifier: Modifier = Modifier) {
    // A preview draws the bar at its value: it runs no effects.
    val still = LocalInspectionMode.current
    val shown = remember { Animatable(if (still) fraction else 0f) }
    LaunchedEffect(fraction) {
        if (!still) shown.animateTo(fraction, Motion.medium())
    }
    val fill = animatedColor(color, "goalBar")
    Box(
        modifier
            .height(GoalBarHeight)
            .clip(PillShape)
            .background(SuperinTheme.colors.grayFill),
    ) {
        Box(
            Modifier
                .fillMaxHeight()
                .fillMaxWidth(shown.value.coerceIn(0f, 1f))
                .background(fill, PillShape),
        )
    }
}

// The 5th of October in the previews: Xe two months overdue, Laptop paced to 6 February, Quỹ khẩn cấp undated and
// linked, Tết reached.
private val PREVIEW_GOALS = listOf(
    GoalOut(
        "g1",
        "Xe",
        null,
        "VND",
        "30000000",
        "2026-08-31",
        null,
        null,
        listOf(Contribution("6000000", "2026-06-01", null)),
        "6000000",
        "0.2000",
        false,
        null,
        2,
    ),
    GoalOut(
        "g2",
        "Laptop",
        "💻",
        "VND",
        "20000000",
        "2027-02-06",
        null,
        null,
        listOf(Contribution("3330000", "2026-10-01", null)),
        "3330000",
        "0.1665",
        false,
        GoalPace("3334000", 5),
        null,
    ),
    GoalOut(
        "g3",
        "Quỹ khẩn cấp",
        "🛟",
        "VND",
        "50000000",
        null,
        "a1",
        "VCB Tiết kiệm",
        emptyList(),
        "12000000",
        "0.2400",
        false,
        null,
        null,
    ),
    GoalOut(
        "g4",
        "Tết",
        "🧧",
        "VND",
        "10000000",
        "2026-09-30",
        null,
        null,
        listOf(Contribution("10000000", "2026-09-01", null)),
        "10000000",
        "1.0000",
        true,
        null,
        null,
    ),
)

private val PREVIEW_ACCOUNTS = listOf(AccountOut("a1", "VCB Tiết kiệm", null, ASSET, "savings", "VND", "12000000", "2026-10-01"))

@Preview(name = "Funds, light", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun FundsPreviewLight() = FundsPreview(darkTheme = false)

@Preview(name = "Funds, dark", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun FundsPreviewDark() = FundsPreview(darkTheme = true)

@Preview(name = "Funds, empty", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun FundsPreviewEmpty() = FundsPreview(darkTheme = false, goals = emptyList())

@Composable
private fun FundsPreview(darkTheme: Boolean, goals: List<GoalOut> = PREVIEW_GOALS) {
    val locale = LocalConfiguration.current.locales[0]
    SuperinTheme(darkTheme = darkTheme) {
        LazyColumn {
            fundsItems(
                ScreenState.Data(GoalsOut(goals, PREVIEW_ACCOUNTS)),
                LocalDate.of(2026, 10, 5),
                locale,
                reachedOpen = true,
                onRetry = {},
                onOpen = {},
                onAdd = {},
                onAddTet = {},
                onToggleReached = {},
            )
        }
    }
}
```

`check_composable_strings` sees no literal as `Text(`'s first argument: the Tết label is built in a `val`, and the row texts are expressions.

- [ ] **Step 4: `apps/expenses/ui/src/main/kotlin/GoalSheet.kt`**

```kotlin
package com.superin.apps.expenses

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import com.superin.apps.expenses.generated.AccountOut
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.CapsuleChip
import com.superin.platform.sdk.ui.CapsuleSegmentedControl
import com.superin.platform.sdk.ui.InsetGroup
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.SettingsRow
import com.superin.platform.sdk.ui.SuperinEditorSheet
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.insetFieldColors
import com.superin.platform.sdk.ui.theme.AnimatedRow
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.animatedEnabled
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import com.superin.platform.sdk.R as SdkR

/** A sheet row's inset: the screen margin an InsetGroup gives itself, so rows and groups line up. */
private val GoalEdge = Modifier.padding(horizontal = Spacing.screenMargin)

// Which date the picker is choosing: the due date, or (0 and up) the contribution at that index.
private const val PICK_DUE = -1

// A contribution's sign, shown before its amount (deviation 13): symbols, the same in every language.
private const val PLUS = "＋"
private const val MINUS = "−"

/**
 * The goal sheet (spec §4.3), one for adding and editing, in LoanSheet's shape: the draft lives in [ExpensesScreen],
 * which decides what Save and Delete call. Save sends the whole goal (deviation 4).
 *
 * @param accounts every asset account; the account row offers those in the draft's currency.
 * @param currencies offered in the currency field, which only a new goal has: a goal's currency is fixed (spec §1.1).
 * @param today the latest day a contribution may be, what "＋ Add" and "− Take out" date, and what the Tết chip counts
 *   from.
 * @param error the Funds view's failure, drawn here because the scrim hides the screen's snackbar.
 * @param onSave gets the goal to save: the draft without any contribution whose row is still leaving, so a Save during
 *   that exit never sends what the user just removed.
 * @param onDelete null for a new goal; asks first, naming [deleteName].
 */
@Composable
internal fun GoalSheet(
    editing: Boolean,
    draft: GoalDraft,
    onDraft: (GoalDraft) -> Unit,
    dirty: Boolean,
    accounts: List<AccountOut>,
    currencies: List<String>,
    today: LocalDate,
    error: UserMessage?,
    onSave: (GoalDraft) -> Unit,
    onDelete: (() -> Unit)?,
    deleteName: String,
    onDismiss: () -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    val dates = remember(locale) { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale) }
    // The date being picked (PICK_DUE, or a contribution's index); null while no picker is open.
    var picking by rememberSaveable { mutableStateOf<Int?>(null) }
    var confirming by rememberSaveable { mutableStateOf(false) }
    // A stable id per contribution row, exactly as LoanSheet's repayments: the rows the sheet opened with take 0 until
    // [openRows]; later ones count up from there.
    val openRows = rememberSaveable { draft.contributions.size }
    var rowKeys by rememberSaveable { mutableStateOf(List(draft.contributions.size) { it }) }
    var nextRowId by rememberSaveable { mutableIntStateOf(openRows) }
    val rowIds = if (rowKeys.size == draft.contributions.size) rowKeys else List(draft.contributions.size) { it }
    // The rows whose exit is running, by id: removing one while another is still leaving keeps both leaving.
    var leaving by remember { mutableStateOf(emptySet<Int>()) }
    // What Save validates and sends: nothing that is leaving, though its row is still drawn for the exit.
    val live = draft.copy(contributions = draft.contributions.filterIndexed { i, _ -> rowIds[i] !in leaving })
    val tetName = stringResource(R.string.expenses_goal_tet)
    // The Tết chip, while a new goal's name is empty and the table has a Tết ahead (spec §4.3).
    val tet = draft.withTet(tetName, today).takeIf { !editing && draft.name.isBlank() }
    val linkable = linkableAccounts(accounts, draft.currency)
    SuperinEditorSheet(dirty = dirty, onDismiss = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                // Kept: the sheet is its own window, outside the accessory's union rule (spec §2).
                .imePadding()
                .padding(bottom = Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Text(
                stringResource(if (editing) R.string.expenses_goal_edit else R.string.expenses_goal_new),
                style = MaterialTheme.typography.titleLarge,
                modifier = GoalEdge.semantics { heading() },
            )
            // No spacedBy: the chip brings its own gap, so it opens and closes with it.
            Column(Modifier.fillMaxWidth()) {
                InsetGroup {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // Empty is 🎯, which the placeholder shows.
                        EmojiField(
                            draft.emoji,
                            { onDraft(draft.copy(emoji = it)) },
                            placeholder = { Text(GOAL_GLYPH, style = MaterialTheme.typography.titleLarge) },
                        )
                        TextField(
                            value = draft.name,
                            onValueChange = { onDraft(draft.copy(name = it)) },
                            label = { Text(stringResource(R.string.expenses_goal_field_name)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.Sentences,
                                imeAction = ImeAction.Next,
                            ),
                            colors = insetFieldColors(),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (!editing) {
                        InsetSeparator()
                        CurrencyField(
                            selected = draft.currency,
                            options = currencyOptions(currencies, draft.currency, locale),
                            onSelect = { onDraft(draft.withCurrency(it, accounts)) },
                        )
                    }
                    InsetSeparator()
                    TextField(
                        value = draft.target,
                        onValueChange = { onDraft(draft.copy(target = it)) },
                        label = { Text(stringResource(R.string.expenses_goal_field_target)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                        visualTransformation = remember(locale) { AmountGrouping(locale) },
                        colors = insetFieldColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                AnimatedRow(tet, topGap = Spacing.sm) { filled ->
                    Row(GoalEdge.fillMaxWidth()) {
                        CapsuleChip(
                            selected = false,
                            onClick = { onDraft(filled) },
                            label = TET_GLYPH + " " + tetName,
                        )
                    }
                }
            }
            InsetGroup {
                // Optional: "None" until one is picked, and a remove control once it is (spec §4.3).
                DateRow(
                    stringResource(R.string.expenses_goal_field_due),
                    draft.due?.format(dates) ?: stringResource(R.string.expenses_loan_due_none),
                    onClick = { picking = PICK_DUE },
                    onClear = { onDraft(draft.copy(due = null)) }.takeIf { draft.due != null },
                    clearLabel = stringResource(R.string.expenses_goal_due_remove),
                )
            }
            CapsuleSegmentedControl(
                listOf(
                    stringResource(R.string.expenses_goal_source_manual),
                    stringResource(R.string.expenses_goal_source_account),
                ),
                selectedIndex = if (draft.linked) 1 else 0,
                onSelect = { onDraft(draft.withLinked(it == 1, accounts)) },
                modifier = GoalEdge,
                role = Role.RadioButton,
            )
            // From an account: the account row opens under the toggle (spec §4.6).
            AnimatedVisibility(draft.linked, enter = Motion.rowEnter, exit = Motion.rowExit) {
                InsetGroup {
                    AccountField(
                        selected = linkable.find { it.id == draft.accountId },
                        options = linkable,
                        onSelect = { onDraft(draft.copy(accountId = it.id)) },
                    )
                }
            }
            // Manual: the contributions, which the server keeps but ignores while a link holds (spec §1.1).
            AnimatedVisibility(!draft.linked, enter = Motion.rowEnter, exit = Motion.rowExit) {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                    Text(
                        stringResource(R.string.expenses_goal_contributions),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = GoalEdge,
                    )
                    // The group grows and shrinks as rows come and go (spec §4.6).
                    InsetGroup(Modifier.animateContentSize()) {
                        draft.contributions.forEachIndexed { i, c ->
                            val id = rowIds[i]
                            // Keyed: a removal never moves a row's field state onto the next row.
                            key(id) {
                                ContributionSlot(
                                    c,
                                    index = i,
                                    dates,
                                    locale,
                                    enteredAtOpen = id < openRows,
                                    leaving = id in leaving,
                                    onAmount = { onDraft(draft.withContribution(i, c.copy(amount = it))) },
                                    onPickDate = { picking = i },
                                    // The row leaves first; the draft loses it once it is gone.
                                    onRemove = { leaving = leaving + id },
                                    onGone = { index ->
                                        onDraft(draft.withoutContribution(index))
                                        rowKeys = rowIds.filterIndexed { n, _ -> n != index }
                                        leaving = leaving - id
                                    },
                                )
                            }
                        }
                        if (draft.contributions.isNotEmpty()) InsetSeparator()
                        SettingsRow(
                            "$PLUS " + stringResource(R.string.expenses_goal_put_in),
                            onClick = {
                                rowKeys = rowIds + nextRowId
                                nextRowId++
                                onDraft(draft.withContributionAdded(out = false, today))
                            },
                        )
                        InsetSeparator()
                        SettingsRow(
                            "$MINUS " + stringResource(R.string.expenses_goal_take_out),
                            onClick = {
                                rowKeys = rowIds + nextRowId
                                nextRowId++
                                onDraft(draft.withContributionAdded(out = true, today))
                            },
                        )
                    }
                }
            }
            // No spacedBy here: each reason brings its own gap, so it opens and closes with it.
            Column(Modifier.fillMaxWidth()) {
                // Why Save is off (spec §4.3), above it, so it shows whichever source is picked.
                val overdrawn = stringResource(R.string.expenses_goal_overdrawn_reason)
                AnimatedRow(overdrawn.takeIf { live.overdrawn }) {
                    Text(
                        it,
                        GoalEdge,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                AnimatedRow(error, topGap = Spacing.md) { SuperinInlineError(it, GoalEdge) }
            }
            Row(GoalEdge.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (onDelete != null) {
                    TextButton(
                        onClick = { confirming = true },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text(stringResource(R.string.expenses_goal_delete)) }
                }
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = { onSave(live) },
                    enabled = live.isValid,
                    shape = PillShape,
                    colors = ButtonDefaults.buttonColors().animatedEnabled(live.isValid),
                ) { Text(stringResource(R.string.expenses_save)) }
            }
        }
    }

    picking?.let { which ->
        val initial = when (which) {
            PICK_DUE -> draft.due ?: today
            else -> draft.contributions.getOrNull(which)?.date ?: today
        }
        ExpenseDatePickerDialog(
            initial = initial,
            today = today,
            onDismiss = { picking = null },
            onPick = { day ->
                val next = when (which) {
                    PICK_DUE -> draft.copy(due = day)
                    else -> draft.contributions.getOrNull(which)?.let { draft.withContribution(which, it.copy(date = day)) }
                }
                next?.let(onDraft)
                picking = null
            },
            // A due date may be any day; a contribution is money already moved (spec §1.1).
            allowFuture = which == PICK_DUE,
        )
    }

    if (confirming && onDelete != null) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.expenses_goal_delete_title, deleteName)) },
            text = { Text(stringResource(R.string.expenses_goal_delete_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirming = false
                        onDelete()
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(stringResource(R.string.expenses_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.expenses_cancel)) }
            },
        )
    }
}

/**
 * The linked account, picked from the asset accounts in the goal's currency (spec §4.3). With none, the row says so
 * and cannot open.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AccountField(selected: AccountOut?, options: List<AccountOut>, onSelect: (AccountOut) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val none = stringResource(R.string.expenses_goal_no_accounts)
    ExposedDropdownMenuBox(
        expanded = expanded && options.isNotEmpty(),
        onExpandedChange = { expanded = it && options.isNotEmpty() },
    ) {
        TextField(
            value = selected?.name ?: if (options.isEmpty()) none else "",
            onValueChange = {},
            readOnly = true,
            enabled = options.isNotEmpty(),
            singleLine = true,
            label = { Text(stringResource(R.string.expenses_goal_field_account)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            colors = insetFieldColors(),
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { account ->
                DropdownMenuItem(
                    text = { Text(account.name) },
                    onClick = {
                        onSelect(account)
                        expanded = false
                    },
                )
            }
        }
    }
}

/**
 * A contribution row that eases in when added and out when removed (spec §4.6), exactly as LoanSheet's RepaymentSlot.
 * Removing only starts the exit ([leaving]); [onGone] runs with the row's current index once it has finished.
 */
@Composable
private fun ContributionSlot(
    contribution: ContributionDraft,
    index: Int,
    dates: DateTimeFormatter,
    locale: Locale,
    enteredAtOpen: Boolean,
    leaving: Boolean,
    onAmount: (String) -> Unit,
    onPickDate: () -> Unit,
    onRemove: () -> Unit,
    onGone: (Int) -> Unit,
) {
    // A row the sheet opened with is there at once; one that was added grows in.
    val shown = remember { MutableTransitionState(enteredAtOpen) }
    shown.targetState = !leaving
    val currentIndex by rememberUpdatedState(index)
    val gone by rememberUpdatedState(onGone)
    LaunchedEffect(leaving, shown.currentState) {
        if (leaving && !shown.currentState) gone(currentIndex)
    }
    AnimatedVisibility(shown, enter = Motion.rowEnter, exit = Motion.rowExit) {
        Column {
            if (index > 0) InsetSeparator()
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextField(
                    value = contribution.amount,
                    onValueChange = onAmount,
                    label = { Text(stringResource(R.string.expenses_field_amount)) },
                    // The sign the button that added the row gave it (deviation 13).
                    prefix = { Text(if (contribution.out) MINUS else PLUS) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                    visualTransformation = remember(locale) { AmountGrouping(locale) },
                    colors = insetFieldColors(),
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onPickDate) { Text(contribution.date.format(dates)) }
                IconButton(onClick = onRemove) {
                    Icon(
                        painterResource(SdkR.drawable.superin_ic_close),
                        contentDescription = stringResource(R.string.expenses_goal_contribution_remove),
                    )
                }
            }
        }
    }
}

@Preview(name = "Goal sheet, light", showBackground = true, widthDp = 360, heightDp = 900)
@Composable
private fun GoalSheetPreviewLight() = GoalSheetPreview(darkTheme = false)

@Preview(name = "Goal sheet, dark", showBackground = true, widthDp = 360, heightDp = 900)
@Composable
private fun GoalSheetPreviewDark() = GoalSheetPreview(darkTheme = true)

/** More taken out than put in: Save off, and the reason above it. */
@Preview(name = "Goal sheet, overdrawn", showBackground = true, widthDp = 360, heightDp = 900)
@Composable
private fun GoalSheetPreviewOverdrawn() = GoalSheetPreview(
    darkTheme = false,
    extra = ContributionDraft("5000000", true, LocalDate.of(2026, 10, 5), null),
)

@Composable
private fun GoalSheetPreview(darkTheme: Boolean, extra: ContributionDraft? = null) {
    val today = LocalDate.of(2026, 10, 5)
    SuperinTheme(darkTheme = darkTheme) {
        GoalSheet(
            editing = true,
            draft = GoalDraft(
                "Tết",
                TET_GLYPH,
                "VND",
                "10000000",
                LocalDate.of(2027, 2, 6),
                false,
                null,
                listOfNotNull(ContributionDraft("3330000", false, LocalDate.of(2026, 10, 1), null), extra),
            ),
            onDraft = {},
            dirty = false,
            accounts = emptyList(),
            currencies = listOf("VND"),
            today = today,
            error = null,
            onSave = {},
            onDelete = {},
            deleteName = "Tết",
            onDismiss = {},
        )
    }
}
```

`prefix` is Material 3's own `TextField` slot (1.2+), already on the classpath. If the M3 version in `gradle/libs.versions.toml` predates it, put the sign in the `label` instead: `label = { Text(signedLabel) }` with `val signedLabel = (if (contribution.out) MINUS else PLUS) + " " + stringResource(R.string.expenses_field_amount)`.

- [ ] **Step 5: Write the failing sheet tests**

Create `apps/expenses/ui/src/test/kotlin/GoalSheetTest.kt`:

```kotlin
package com.superin.apps.expenses

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.superin.apps.expenses.generated.AccountOut
import com.superin.apps.expenses.generated.GoalIn
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate

private val TODAY = LocalDate.of(2026, 10, 5)
private val VCB = AccountOut("a1", "VCB", null, ASSET, "bank", "USD", "1200", "2026-10-01")

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class, qualifiers = "en-rUS-h1000dp")
class GoalSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private fun string(@StringRes id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    /** The sheet over its own draft, as ExpensesScreen keeps it. */
    @Composable
    private fun SheetUnderTest(
        start: GoalDraft,
        accounts: List<AccountOut> = emptyList(),
        onChange: (GoalDraft) -> Unit = {},
        onSave: (GoalDraft) -> Unit = {},
        onDelete: (() -> Unit)? = null,
    ) {
        var draft by remember { mutableStateOf(start) }
        SuperinTheme {
            GoalSheet(
                editing = onDelete != null,
                draft = draft,
                onDraft = {
                    draft = it
                    onChange(it)
                },
                dirty = false,
                accounts = accounts,
                currencies = listOf("USD"),
                today = TODAY,
                error = null,
                onSave = onSave,
                onDelete = onDelete,
                deleteName = draft.name,
                onDismiss = {},
            )
        }
    }

    private fun save() = compose.onNodeWithText(string(R.string.expenses_save)).performScrollTo()

    @Test
    fun `a new fund needs a name and a target, and the Tết chip fills the name, the emoji and the next Tết`() {
        var latest: GoalDraft? = null
        var saved = 0
        compose.setContent { SheetUnderTest(GoalDraft.new("USD"), onChange = { latest = it }, onSave = { saved++ }) }
        save().assertIsNotEnabled()

        compose.onNodeWithText("$TET_GLYPH Tết").performClick()
        compose.onNodeWithText("Feb 6, 2027").assertIsDisplayed()
        // The name is filled: the chip has done its work and leaves.
        compose.onNodeWithText("$TET_GLYPH Tết").assertDoesNotExist()
        compose.onNodeWithText(string(R.string.expenses_goal_field_target)).performTextInput("2000")
        save().assertIsEnabled().performClick()

        assertEquals(1, saved)
        assertEquals(GoalIn("Tết", TET_GLYPH, "USD", "2000", "2027-02-06", null, emptyList()), latest?.toInput())
    }

    @Test
    fun `Add and Take out add signed rows, and taking out more than was put in turns Save off with the reason`() {
        var latest: GoalDraft? = null
        val start = GoalDraft.new("USD").copy(name = "Laptop", target = "1000")
        compose.setContent { SheetUnderTest(start, onChange = { latest = it }) }

        compose.onNodeWithText("＋ " + string(R.string.expenses_goal_put_in)).performScrollTo().performClick()
        compose.onNodeWithText(string(R.string.expenses_field_amount)).performTextInput("100")
        compose.onNodeWithText("− " + string(R.string.expenses_goal_take_out)).performScrollTo().performClick()
        compose.onAllNodesWithText(string(R.string.expenses_field_amount))[1].performTextInput("150")

        assertEquals(listOf("100", "-150"), latest?.contributions?.map { it.signed()?.toPlainString() })
        save().assertIsNotEnabled()
        compose.onNodeWithText(string(R.string.expenses_goal_overdrawn_reason)).assertIsDisplayed()

        compose.onAllNodesWithText("150")[0].performTextReplacement("100")
        save().assertIsEnabled()
        compose.onNodeWithText(string(R.string.expenses_goal_overdrawn_reason)).assertDoesNotExist()
    }

    @Test
    fun `From an account shows the account row, and with no account in the currency it says so`() {
        var latest: GoalDraft? = null
        val start = GoalDraft.new("USD").copy(name = "Nhà", target = "5000")
        compose.setContent { SheetUnderTest(start, accounts = listOf(VCB), onChange = { latest = it }) }

        compose.onNodeWithText(string(R.string.expenses_goal_source_account)).performClick()

        assertEquals("a1", latest?.accountId)
        compose.onNodeWithText("VCB").assertIsDisplayed()
        // The contributions are Manual's: hidden while the link is on.
        compose.onNodeWithText("＋ " + string(R.string.expenses_goal_put_in)).assertDoesNotExist()

        compose.onNodeWithText(string(R.string.expenses_goal_source_manual)).performClick()
        compose.onNodeWithText("＋ " + string(R.string.expenses_goal_put_in)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `with no asset account in the fund's currency the account row says so`() {
        compose.setContent { SheetUnderTest(GoalDraft.new("EUR").copy(name = "Nhà", target = "5000"), accounts = listOf(VCB)) }

        compose.onNodeWithText(string(R.string.expenses_goal_source_account)).performClick()

        compose.onNodeWithText(string(R.string.expenses_goal_no_accounts)).assertIsDisplayed()
        save().assertIsNotEnabled()
    }

    @Test
    fun `removing the first of two entries leaves the second, amount and all`() {
        var latest: GoalDraft? = null
        val start = GoalDraft.new("USD").copy(
            name = "Laptop",
            target = "1000",
            contributions = listOf(
                ContributionDraft("100", false, TODAY, null),
                ContributionDraft("200", false, TODAY, null),
            ),
        )
        compose.setContent { SheetUnderTest(start, onChange = { latest = it }) }

        compose.onAllNodesWithContentDescription(string(R.string.expenses_goal_contribution_remove))
            .onFirst()
            .performScrollTo()
            .performClick()
        compose.waitForIdle()

        assertEquals(listOf(ContributionDraft("200", false, TODAY, null)), latest?.contributions)
        compose.onNodeWithText("100").assertDoesNotExist()
        compose.onNodeWithText("200").assertIsDisplayed()
    }

    @Test
    fun `a Save tapped while a removed entry is still leaving sends the fund without it`() {
        var saved: GoalDraft? = null
        val start = GoalDraft.new("USD").copy(
            name = "Laptop",
            target = "1000",
            contributions = listOf(
                ContributionDraft("100", false, TODAY, null),
                ContributionDraft("200", false, TODAY, null),
            ),
        )
        compose.setContent { SheetUnderTest(start, onSave = { saved = it }) }
        compose.mainClock.autoAdvance = false

        compose.onAllNodesWithContentDescription(string(R.string.expenses_goal_contribution_remove))
            .onFirst()
            .performScrollTo()
            .performClick()
        // The exit has begun and not finished: the row is still drawn.
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("100").assertExists()
        save().performClick()

        assertEquals(listOf("200"), saved?.toInput()?.contributions?.map { it.amount })
    }

    @Test
    fun `the due date is optional, and once set it can be taken off`() {
        var latest: GoalDraft? = null
        val start = GoalDraft.new("USD").copy(name = "Laptop", target = "1000", due = LocalDate.of(2026, 12, 31))
        compose.setContent { SheetUnderTest(start, onChange = { latest = it }) }
        compose.onNodeWithText("Dec 31, 2026").assertIsDisplayed()

        compose.onNodeWithContentDescription(string(R.string.expenses_goal_due_remove)).performClick()

        assertNull(latest?.due)
        compose.onNodeWithText(string(R.string.expenses_loan_due_none)).assertIsDisplayed()
    }

    @Test
    fun `an edit has no currency field nor Tết chip, and deleting asks first, naming the fund`() {
        var deleted = 0
        val start = GoalDraft.new("USD").copy(name = "Laptop", target = "1000")
        compose.setContent { SheetUnderTest(start, onDelete = { deleted++ }) }
        compose.onNodeWithText(string(R.string.expenses_field_currency)).assertDoesNotExist()
        compose.onNodeWithText("$TET_GLYPH Tết").assertDoesNotExist()

        compose.onNodeWithText(string(R.string.expenses_goal_delete)).performScrollTo().performClick()
        assertEquals(0, deleted)
        compose.onNodeWithText("Delete “Laptop”?").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_delete)).performClick()

        assertEquals(1, deleted)
    }
}
```

Add the two imports the second test needs: `androidx.compose.ui.test.onAllNodesWithText` and `androidx.compose.ui.test.performTextReplacement`.

Run (unsandboxed): `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh :apps-expenses-ui:testDebugUnitTest --tests '*GoalSheetTest*' --console=plain -q`. Expected: PASS once Steps 1–4 are in. If a row sits under the fold, scroll as `LoanSheetTest` does (`performScrollTo()`), never change the layout.

- [ ] **Step 6: The entry — the target, the card dispatch, `Content`**

In `apps/expenses/ui/src/main/kotlin/ExpensesAppEntry.kt`, after `LOAN_EVENTS`:

```kotlin
/** A goal card's own events (apps/expenses/service/tools.py `_goal_card`). */
internal val GOAL_EVENTS = setOf("goal_created", "goal_added")
```

After `assetsTargetOf`:

```kotlin
/**
 * What opens the Funds view (spec §4.4): [goal] a goal whose sheet opens once it is in the loaded view. Public: the
 * public [ExpensesRoute] takes it.
 */
data class FundsTarget(val goal: String?) : Serializable

/** `view=funds`, a `goal` param, or a goal card's params (whose goal is its `goalId`); anything else opens nothing. */
internal fun fundsTargetOf(params: Map<String, String>): FundsTarget? {
    val goalCard = params["event"] in GOAL_EVENTS
    val goal = params["goal"]?.ifEmpty { null } ?: params["goalId"]?.ifEmpty { null }?.takeIf { goalCard }
    if (params["view"] != "funds" && goal == null) return null
    return FundsTarget(goal)
}
```

In `ChatCard`, replace the dispatch:

```kotlin
        val expense = expenseCardOf(card)
        val budget = if (expense == null) budgetCardOf(card) else null
        val netWorth = if (expense == null && budget == null) netWorthCardOf(card) else null
        val loan = if (expense == null && budget == null && netWorth == null) loanCardOf(card) else null
        val goal = if (expense == null && budget == null && netWorth == null && loan == null) goalCardOf(card) else null
        when {
            expense != null -> ExpensesChatCardRoute(expense, platform, onOpen)
            budget != null -> BudgetChatCard(budget, LocalDate.now(), onOpen)
            netWorth != null -> NetWorthChatCard(netWorth, onOpen)
            loan != null -> LoanChatCard(loan, onOpen)
            goal != null -> GoalChatCard(goal, onOpen)
            else -> DefaultChatCard(AppIcon.Drawable(iconRes), accent, stringResource(titleRes), card, onOpen)
        }
```

Replace `Content`'s body:

```kotlin
        // `expenseId` and `spentOn` are Expenses' own keys, set by its chat card
        // (apps/expenses/service/tools.py `_card`); `openBudget` by its budget card (`_budget_card`);
        // `view`, `account`, `loan` and `goal` by its links and its due push, and a net-worth, a loan or a goal card's
        // own params open the Assets or the Funds view too.
        // The platform never reads them.
        ExpensesRoute(
            viewModel { ExpensesViewModel(ExpensesApi(platform.http)) },
            viewModel { AssetsViewModel(ExpensesApi(platform.http)) },
            viewModel { FundsViewModel(ExpensesApi(platform.http)) },
            editExpenseId = params["expenseId"],
            editMonth = params["spentOn"]?.let { runCatching { YearMonth.from(LocalDate.parse(it)) }.getOrNull() },
            openBudget = params["openBudget"],
            openAssets = assetsTargetOf(params),
            openFunds = fundsTargetOf(params),
        )
```

`assetsTargetOf` needs no change: a goal card has none of its keys, so it answers null.

- [ ] **Step 7: The goal card**

In `apps/expenses/ui/src/main/kotlin/ExpensesChatCard.kt`, add `import java.math.MathContext`, and after `LoanChatCard`:

```kotlin
internal enum class GoalEvent { Created, Added }

/** What expenses.goal_create and expenses.goal_add put in their card (apps/expenses/service/tools.py `_goal_card`). */
internal data class GoalCard(
    val goalId: String,
    val name: String,
    // null: the card draws 🎯.
    val emoji: String?,
    val progress: String,
    val target: String,
    val currency: String,
    // null without a due date.
    val due: LocalDate?,
    val event: GoalEvent,
    val cardId: String?,
)

/** A goal card with every field readable, else null (and the AppEntry falls back to the default card). */
internal fun goalCardOf(card: ChatCard): GoalCard? {
    val p = card.params.orEmpty()
    val event = when (p["event"]) {
        "goal_created" -> GoalEvent.Created
        "goal_added" -> GoalEvent.Added
        else -> return null
    }
    fun text(key: String) = p[key]?.ifEmpty { null }
    fun decimal(key: String) = text(key)?.takeIf { it.toBigDecimalOrNull() != null }
    // "" is no emoji or no due date; both keys are always there (spec §5.2: exactly 8 params).
    val emoji = p["emoji"] ?: return null
    val due = when (val d = p["due"]) {
        null -> return null
        "" -> null
        else -> runCatching { LocalDate.parse(d) }.getOrNull() ?: return null
    }
    return GoalCard(
        goalId = text("goalId") ?: return null,
        name = text("name") ?: return null,
        emoji = emoji.ifEmpty { null },
        progress = decimal("progress") ?: return null,
        target = decimal("target")?.takeIf { BigDecimal(it).signum() > 0 } ?: return null,
        currency = text("currency") ?: return null,
        due = due,
        event = event,
        cardId = card.id,
    )
}

/** The card's bar: progress over target, clamped to 0..1. Layout only, so a Float. */
internal fun goalCardFill(card: GoalCard): Float =
    BigDecimal(card.progress).divide(BigDecimal(card.target), MathContext.DECIMAL32).toFloat().coerceIn(0f, 1f)

/**
 * A fund after a chat write (spec §5.2): its emoji and name, "X / Y" and a bar. Open lands on the Funds view with the
 * fund's sheet open. Nothing on it writes, so it has no ViewModel.
 */
@Composable
internal fun GoalChatCard(card: GoalCard, onOpen: (() -> Unit)?) {
    val locale = LocalConfiguration.current.locales[0]
    val event = when (card.event) {
        GoalEvent.Created -> R.string.expenses_card_goal_created
        GoalEvent.Added -> R.string.expenses_card_goal_added
    }
    ActionCard(
        icon = AppIcon.Drawable(R.drawable.expenses_ic_app),
        accent = EXPENSES_ACCENT,
        appName = stringResource(R.string.expenses_title),
        event = stringResource(event),
        onClick = onOpen,
        actions = onOpen?.let { open -> { CardAction(stringResource(R.string.expenses_card_open_funds), open) } },
    ) {
        val title = (card.emoji ?: GOAL_GLYPH) + " " + card.name
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(
                R.string.expenses_goal_progress,
                formatMoney(card.progress, card.currency, locale),
                formatMoney(card.target, card.currency, locale),
            ),
            style = MaterialTheme.typography.bodyLarge,
        )
        GoalBar(goalCardFill(card), SuperinTheme.colors.tint, Modifier.fillMaxWidth().padding(top = Spacing.xs))
    }
}
```

Add `import androidx.compose.foundation.layout.fillMaxWidth` beside the other layout imports. Add previews after `LoanChatCardPreview`:

```kotlin
@Preview(name = "Goal card, light", showBackground = true)
@Composable
private fun GoalChatCardLight() = GoalChatCardPreview()

@Preview(name = "Goal card, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun GoalChatCardDark() = GoalChatCardPreview()

@Composable
private fun GoalChatCardPreview() {
    val created = GoalCard("g1", "Laptop", null, "0", "20000000", "VND", null, GoalEvent.Created, null)
    SuperinTheme {
        Column(Modifier.padding(Spacing.base)) {
            GoalChatCard(created, onOpen = {})
            GoalChatCard(
                created.copy(name = "Tết", emoji = TET_GLYPH, progress = "3000000", target = "10000000", event = GoalEvent.Added),
                onOpen = {},
            )
        }
    }
}
```

- [ ] **Step 8: `ExpensesScreen.kt` — the third view, the goal sheet, the Reached list**

In `apps/expenses/ui/src/main/kotlin/ExpensesScreen.kt`:

Add the imports `com.superin.apps.expenses.generated.GoalDeleted`, `GoalIn`, `GoalOut`, `GoalsOut` (alphabetical among the generated ones).

After `NEW_LOAN`:

```kotlin
/** The goal sheet's target while adding, as [NEW_EXPENSE]. */
private const val NEW_GOAL = ""
```

Replace the enum:

```kotlin
/** The three views under the large title (spec §4.1), in the switch's order. */
internal enum class ExpensesView { Spending, Assets, Funds }
```

`ExpensesRoute`: add `fundsVm: FundsViewModel,` after `assetsVm`, and `openFunds: FundsTarget? = null,` after `openAssets`. Add to its KDoc: `@param openFunds comes from a link or a goal card: the Funds view, perhaps a goal's sheet.` After `pendingAssets`:

```kotlin
    var pendingFunds by rememberSaveable(openFunds) { mutableStateOf(openFunds) }
```

and after `onAssetsErrorShown = assetsVm::errorShown,` in the `ExpensesScreen(…)` call:

```kotlin
        funds = fundsVm.state.collectAsStateWithLifecycle().value,
        openFunds = pendingFunds,
        onOpenFundsConsumed = { pendingFunds = null },
        onOpenFunds = fundsVm::open,
        onRefreshFunds = fundsVm::refresh,
        onCreateGoal = fundsVm::createGoal,
        onSaveGoal = fundsVm::saveGoal,
        onDeleteGoal = fundsVm::deleteGoal,
        onRestoreGoal = fundsVm::restoreGoal,
        onFundsErrorShown = fundsVm::errorShown,
```

`ExpensesScreen`'s parameters, after `onAssetsErrorShown: () -> Unit,`:

```kotlin
    funds: ScreenState<GoalsOut>,
    openFunds: FundsTarget?,
    onOpenFundsConsumed: () -> Unit,
    onOpenFunds: () -> Unit,
    onRefreshFunds: () -> Unit,
    onCreateGoal: (GoalIn, () -> Unit) -> Unit,
    onSaveGoal: (String, GoalIn, () -> Unit) -> Unit,
    onDeleteGoal: (String, (GoalDeleted) -> Unit) -> Unit,
    onRestoreGoal: (GoalDeleted) -> Unit,
    onFundsErrorShown: () -> Unit,
```

and to its KDoc:

```kotlin
 * @param funds the Funds view's state, from its own ViewModel.
 * @param openFunds the Funds view to show, and maybe a goal to open once it is loaded; the Screen calls
 *   [onOpenFundsConsumed] when it has taken it.
 * @param onOpenFunds the Funds view came on screen: it reloads quietly each time (deviation 11).
 * @param onSaveGoal puts the whole goal, contributions included (deviation 4).
 * @param onDeleteGoal hands back what DELETE returned, which is what Undo sends to [onRestoreGoal].
```

After `var pendingLoan …`:

```kotlin
    val fundsData = funds as? ScreenState.Data
    val fundsLoaded = fundsData?.value
    // The goal sheet, as the loan sheet: which goal (NEW_GOAL while adding), what it opened with, what has been typed,
    // and whether it tried a save or a delete.
    var goalFor by rememberSaveable { mutableStateOf<String?>(null) }
    var goalSeed by rememberSaveable { mutableStateOf<GoalDraft?>(null) }
    var goalDraft by rememberSaveable { mutableStateOf<GoalDraft?>(null) }
    var goalAttempted by rememberSaveable(goalFor) { mutableStateOf(false) }
    // Whether "Reached (N)" shows the reached funds; collapsed until the user opens it (spec §4.2).
    var reachedOpen by rememberSaveable { mutableStateOf(false) }
    // A card's or a link's goal, held until the Funds view has loaded.
    var pendingGoal by rememberSaveable { mutableStateOf<String?>(null) }
```

After `closeLoan()`:

```kotlin
    // And for the goal sheet, whose failures are the Funds view's.
    fun closeGoal() {
        goalFor = null
        goalSeed = null
        goalDraft = null
        if (goalAttempted) onFundsErrorShown()
    }
```

Sheets never stack: add `if (goalFor != null) closeGoal()` to `openBudgetEditor`, `openAccountSheet` and `openLoanSheet` (after their `if (loanFor != null) closeLoan()` / `if (accountFor != null) closeAccount()` lines), to the `LaunchedEffect(editExpenseId, items)` block after `if (loanFor != null) closeLoan()`, and to `LaunchedEffect(openAssets)` after `if (budgetFor != null) closeBudget()`.

After `openLoanSheet`:

```kotlin
    // A new goal's currency: the funds' own first, else the Spending view's, else the locale's.
    fun newGoal() = GoalDraft.new(
        newAccountCurrency(fundsLoaded?.goals?.firstOrNull()?.currency, loaded?.selectedCurrency, locale),
    )

    /**
     * [goal]'s sheet, or a new goal's, which [start] may fill (the empty state's Tết). A goal the loaded view no longer
     * holds opens nothing: a row animating out keeps its old tap, as AssetsViewModel.repayLoan guards its Repaid.
     */
    fun openGoalSheet(goal: GoalOut?, start: GoalDraft? = null) {
        if (goal != null && fundsLoaded?.goals?.none { it.id == goal.id } != false) return
        // Sheets never stack.
        if (target != null) closeEditor()
        if (managing) closeCategories()
        if (budgetFor != null) closeBudget()
        if (accountFor != null) closeAccount()
        if (loanFor != null) closeLoan()
        val seedNow = goal?.let(GoalDraft::of) ?: newGoal()
        goalFor = goal?.id ?: NEW_GOAL
        // The empty state's Tết button opens a clean sheet: its fill is the seed, so dismissing asks nothing.
        goalSeed = start ?: seedNow
        goalDraft = start ?: seedNow
    }
```

After the `loanGone` effect:

```kotlin
    // A card or a link asks for the Funds view (spec §4.4): show it, load it, and hold its goal until it has loaded.
    LaunchedEffect(openFunds) {
        val asked = openFunds ?: return@LaunchedEffect
        // Sheets never stack: arriving on Funds closes whichever sheet is open.
        if (target != null) closeEditor()
        if (managing) closeCategories()
        if (budgetFor != null) closeBudget()
        if (accountFor != null) closeAccount()
        if (loanFor != null) closeLoan()
        view = ExpensesView.Funds
        onOpenFunds()
        pendingGoal = asked.goal
        onOpenFundsConsumed()
    }
    // Spent once the view has loaded, found or not: a goal gone since the card was made is ignored (spec §4.4).
    LaunchedEffect(pendingGoal, fundsLoaded?.goals) {
        val id = pendingGoal ?: return@LaunchedEffect
        val goals = fundsLoaded?.goals ?: return@LaunchedEffect
        pendingGoal = null
        goals.find { it.id == id }?.let { openGoalSheet(it) }
    }
    // A reload can drop the open goal (deleted in chat): the sheet closes, as the loan sheet does.
    val openGoalId = goalFor?.takeIf { it != NEW_GOAL }
    val goalGone = openGoalId != null && fundsLoaded != null && fundsLoaded.goals.none { it.id == openGoalId }
    LaunchedEffect(goalGone) { if (goalGone) closeGoal() }
```

Replace the shown-view effect:

```kotlin
    LaunchedEffect(shownView) {
        when (shownView) {
            ExpensesView.Assets -> onOpenAssets(loaded?.selectedCurrency)
            // Each time it shows, quietly over what stands: a balance set elsewhere moves a linked fund (deviation 11).
            ExpensesView.Funds -> onOpenFunds()
            ExpensesView.Spending -> Unit
        }
    }
```

After `repay(…)`:

```kotlin
    // Deleting a goal closes its sheet first, as deleting a loan does; Undo restores exactly what DELETE returned.
    val goalDeletedText = stringResource(R.string.expenses_goal_deleted)
    fun deleteGoal(id: String) {
        goalAttempted = true
        onDeleteGoal(id) { removed ->
            closeGoal()
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                val result = snackbar.showSnackbar(goalDeletedText, undoLabel, duration = SnackbarDuration.Long)
                if (result == SnackbarResult.ActionPerformed) onRestoreGoal(removed)
            }
        }
    }

    fun saveGoal(id: String, open: GoalDraft) {
        goalAttempted = true
        if (!open.isValid) return
        when {
            id == NEW_GOAL -> onCreateGoal(open.toInput()) { closeGoal() }
            // Nothing that would be sent changed (a toggle there and back): nothing to send.
            open.toInput() == goalSeed?.takeIf { it.isValid }?.toInput() -> closeGoal()
            else -> onSaveGoal(id, open.toInput()) { closeGoal() }
        }
    }
    val tetName = stringResource(R.string.expenses_goal_tet)
```

Replace the accessory's `Crossfade` body:

```kotlin
            Crossfade(view, animationSpec = Motion.fast(), label = "accessory") { shown ->
                when (shown) {
                    ExpensesView.Spending -> AccessoryButton(
                        com.superin.platform.sdk.R.drawable.superin_ic_add_circle,
                        label = stringResource(R.string.expenses_add),
                        onClick = { openEditor(null) },
                        modifier = Modifier.semanticsOnlyWhen(shown == view),
                        enabled = state is ScreenState.Data,
                    )
                    ExpensesView.Assets -> AccessoryButton(
                        com.superin.platform.sdk.R.drawable.superin_ic_add_circle,
                        label = stringResource(R.string.expenses_account_add),
                        onClick = { openAccountSheet(null) },
                        modifier = Modifier.semanticsOnlyWhen(shown == view),
                        enabled = assets is ScreenState.Data,
                    )
                    ExpensesView.Funds -> AccessoryButton(
                        com.superin.platform.sdk.R.drawable.superin_ic_add_circle,
                        label = stringResource(R.string.expenses_goal_new),
                        onClick = { openGoalSheet(null) },
                        modifier = Modifier.semanticsOnlyWhen(shown == view),
                        enabled = funds is ScreenState.Data,
                    )
                }
            }
```

Replace the list's body, from `val spending = view == ExpensesView.Spending` to the end of the `ExpensesViews { … }` call:

```kotlin
        ExpensesViews(
            view = view,
            onView = { view = it },
            padding = padding,
            refreshing = when (view) {
                ExpensesView.Spending -> state.isRefreshing
                ExpensesView.Assets -> assets.isRefreshing
                ExpensesView.Funds -> funds.isRefreshing
            },
            onRefresh = when (view) {
                ExpensesView.Spending -> onRefresh
                ExpensesView.Assets -> onRefreshAssets
                ExpensesView.Funds -> onRefreshFunds
            },
            listState = listState,
        ) {
            when (view) {
                ExpensesView.Spending -> spendingItems(
                    state,
                    days,
                    today,
                    locale,
                    onRetry = onRefresh,
                    onPreviousMonth = onPreviousMonth,
                    onNextMonth = onNextMonth,
                    onSelectCurrency = onSelectCurrency,
                    onOpen = ::openEditor,
                    onManage = { managing = true },
                    onOpenBudget = ::openBudgetEditor,
                )
                ExpensesView.Assets -> assetsItems(
                    assets,
                    today,
                    locale,
                    doneOpen = doneOpen,
                    onRetry = onRefreshAssets,
                    onSelectCurrency = onSelectAssetsCurrency,
                    onOpenAccount = { openAccountSheet(it) },
                    onAdd = { kind -> openAccountSheet(null, kind) },
                    onToggleDone = { doneOpen = !doneOpen },
                    onOpenLoan = ::openLoanSheet,
                    onRepay = ::repay,
                    onAddLoan = { openLoanSheet(null) },
                )
                ExpensesView.Funds -> fundsItems(
                    funds,
                    today,
                    locale,
                    reachedOpen = reachedOpen,
                    onRetry = onRefreshFunds,
                    onOpen = { openGoalSheet(it) },
                    onAdd = { openGoalSheet(null) },
                    // Hidden after the Tết table's last date (deviation 14).
                    onAddTet = newGoal().withTet(tetName, today)?.let { start -> { openGoalSheet(null, start) } },
                    onToggleReached = { reachedOpen = !reachedOpen },
                )
            }
        }
```

After the Assets `SuperinMessageSnackbar(…)`:

```kotlin
    // The Funds view's failures share it too; one the goal sheet tried shows inside the sheet instead.
    SuperinMessageSnackbar(
        fundsData?.error.takeUnless { goalFor != null && goalAttempted },
        snackbar,
        onShown = onFundsErrorShown,
        onRetry = onRefreshFunds.takeIf { fundsData?.reloadFailed == true },
    )
```

After the `LoanSheet(…)` block, at the end of `ExpensesScreen`:

```kotlin
    val goalId = goalFor
    val goalOpen = goalDraft
    if (goalId != null && goalOpen != null) {
        GoalSheet(
            editing = goalId != NEW_GOAL,
            draft = goalOpen,
            onDraft = { goalDraft = it },
            dirty = goalOpen != goalSeed,
            accounts = fundsLoaded?.accounts.orEmpty(),
            // The funds' currencies, then the Spending view's, as the loan sheet offers them.
            currencies = fundsLoaded?.goals.orEmpty().map { it.currency } + loaded?.currencies.orEmpty(),
            today = today,
            // Read off the state: the sheet's scrim hides the snackbar, and a failed save never closes it.
            error = if (goalAttempted) fundsData?.error else null,
            // The sheet's draft less the contributions still leaving it, not the screen's own.
            onSave = { saveGoal(goalId, it) },
            onDelete = { deleteGoal(goalId) }.takeIf { goalId != NEW_GOAL },
            deleteName = goalSeed?.name.orEmpty(),
            onDismiss = ::closeGoal,
        )
    }
```

Replace `ViewSwitch`:

```kotlin
/** "Spending | Assets | Funds" under the large title (spec §4.1): each view draws it with its own segment selected. */
@Composable
internal fun ViewSwitch(view: ExpensesView, onView: (ExpensesView) -> Unit, modifier: Modifier = Modifier) {
    CapsuleSegmentedControl(
        listOf(
            stringResource(R.string.expenses_view_spending),
            stringResource(R.string.expenses_view_assets),
            stringResource(R.string.expenses_view_funds),
        ),
        selectedIndex = view.ordinal,
        onSelect = { onView(ExpensesView.entries[it]) },
        modifier = modifier.padding(horizontal = Spacing.screenMargin, vertical = Spacing.xs),
    )
}
```

In `ExpensesScreenPreview`, after `onAssetsErrorShown = {},`:

```kotlin
            funds = ScreenState.Loading,
            openFunds = null,
            onOpenFundsConsumed = {},
            onOpenFunds = {},
            onRefreshFunds = {},
            onCreateGoal = { _, _ -> },
            onSaveGoal = { _, _, _ -> },
            onDeleteGoal = { _, _ -> },
            onRestoreGoal = {},
            onFundsErrorShown = {},
```

- [ ] **Step 9: Write the entry, card, route and screen tests**

In `apps/expenses/ui/src/test/kotlin/ExpensesAppEntryTest.kt`, append inside the class:

```kotlin
    @Test
    fun `view=funds, a goal link or a goal card opens the Funds view on that goal`() {
        assertEquals(FundsTarget(goal = null), fundsTargetOf(mapOf("view" to "funds")))
        assertEquals(FundsTarget(goal = "g1"), fundsTargetOf(mapOf("view" to "funds", "goal" to "g1")))
        assertEquals(FundsTarget(goal = "g1"), fundsTargetOf(mapOf("goal" to "g1")))
        val card = mapOf(
            "goalId" to "g1",
            "name" to "Tết",
            "emoji" to "🧧",
            "progress" to "3000000",
            "target" to "10000000",
            "currency" to "VND",
            "due" to "2027-02-06",
            "event" to "goal_created",
        )
        assertEquals(FundsTarget(goal = "g1"), fundsTargetOf(card))
        assertEquals(FundsTarget(goal = "g1"), fundsTargetOf(card + ("event" to "goal_added")))
        assertNull(fundsTargetOf(card - "event"))
        // A goal card is no Assets card, and an Assets link is no Funds one.
        assertNull(assetsTargetOf(card))
        assertNull(fundsTargetOf(mapOf("view" to "assets", "loan" to "l1")))
        assertNull(fundsTargetOf(emptyMap()))
    }
```

In `apps/expenses/ui/src/test/kotlin/ExpensesChatCardTest.kt`, append inside the class:

```kotlin
    @Test
    fun `a goal card parses its params, and another Expenses card is not one`() {
        val params = mapOf(
            "goalId" to "g1",
            "name" to "Tết",
            "emoji" to "🧧",
            "progress" to "2000000",
            "target" to "10000000",
            "currency" to "VND",
            "due" to "2027-02-06",
            "event" to "goal_added",
        )
        val card = ChatCard(appId = "expenses", title = "Tết", params = params, id = "c1")
        assertEquals(
            GoalCard(
                "g1",
                "Tết",
                "🧧",
                "2000000",
                "10000000",
                "VND",
                LocalDate.of(2027, 2, 6),
                GoalEvent.Added,
                "c1",
            ),
            goalCardOf(card),
        )
        assertEquals(0.2f, goalCardFill(goalCardOf(card)!!), 0.0001f)
        // No emoji, no due date: none on the card.
        val bare = goalCardOf(card.copy(params = params + ("emoji" to "") + ("due" to "")))!!
        assertNull(bare.emoji)
        assertNull(bare.due)
        for (key in params.keys) assertNull(key, goalCardOf(card.copy(params = params - key)))
        assertNull(goalCardOf(card.copy(params = params + ("target" to "0"))))
        assertNull(goalCardOf(card.copy(params = params + ("progress" to "lots"))))
        assertNull(goalCardOf(card.copy(params = params + ("due" to "soon"))))
        assertNull(goalCardOf(card.copy(params = params + ("event" to "repaid"))))
        assertNull(goalCardOf(card.copy(params = null)))
    }

    @Test
    fun `the goal card shows the fund, what is saved of what, and Open opens it`() {
        val created = GoalCard("g1", "Laptop", null, "0", "2000", "USD", null, GoalEvent.Created, "c1")
        val added = GoalCard("g2", "Trip", "🏖️", "300", "1200", "USD", null, GoalEvent.Added, "c2")
        var opened = 0
        compose.setContent {
            SuperinTheme {
                Column {
                    GoalChatCard(created, onOpen = { opened++ })
                    GoalChatCard(added, onOpen = null)
                }
            }
        }

        val texts = listOf("Fund created", "🎯 Laptop", "$0.00 / $2,000.00", "Fund updated", "🏖️ Trip", "$300.00 / $1,200.00")
        for (text in texts) compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_card_open_funds)).performClick()
        assertEquals(1, opened)
    }
```

In `apps/expenses/ui/src/test/kotlin/ExpensesRouteTest.kt`, after `val assetsVm = …`:

```kotlin
        val fundsVm = FundsViewModel(ExpensesApi(http)) { LocalDate.of(2026, 10, 5) }
```

and call `ExpensesRoute(vm, assetsVm, fundsVm, editExpenseId = null, editMonth = YearMonth.of(2026, 9), openBudget = null)`. The screen stays on Spending, so the Funds view sends nothing and the test's month log is unchanged.

In `apps/expenses/ui/src/test/kotlin/ExpensesScreenTest.kt`:

Add the imports `com.superin.apps.expenses.generated.Contribution`, `GoalDeleted`, `GoalIn`, `GoalOut`, `GoalPace`, `GoalsOut`.

After `ON_ASSETS`:

```kotlin
// Funds in the server's order, TODAY being 5 October: Trip 2 months overdue, Laptop paced to 31 December, Rainy day
// undated and linked to VCB; Tết reached. None of their amounts is another row's.
private val TRIP = GoalOut(
    "g-trip",
    "Trip",
    "🏖️",
    "USD",
    "500",
    "2026-08-31",
    null,
    null,
    listOf(Contribution("100", "2026-07-01", null)),
    "100",
    "0.2000",
    false,
    null,
    2,
)
private val LAPTOP = GoalOut(
    "g-laptop",
    "Laptop",
    null,
    "USD",
    "1000",
    "2026-12-31",
    null,
    null,
    listOf(Contribution("300", "2026-10-01", "pay"), Contribution("-50", "2026-10-03", null)),
    "250",
    "0.2500",
    false,
    GoalPace("250", 3),
    null,
)
private val RAINY = GoalOut(
    "g-rainy",
    "Rainy day",
    "🛟",
    "USD",
    "6000",
    null,
    "a1",
    "VCB",
    emptyList(),
    "1200",
    "0.2000",
    false,
    null,
    null,
)
private val TET = GoalOut(
    "g-tet",
    "Tết",
    "🧧",
    "USD",
    "2000",
    "2026-09-30",
    null,
    null,
    listOf(Contribution("2000", "2026-09-01", null)),
    "2000",
    "1.0000",
    true,
    null,
    null,
)
private val GOALS = listOf(TRIP, LAPTOP, RAINY, TET)

private fun fundsOf(goals: List<GoalOut> = GOALS) = GoalsOut(goals, listOf(VCB))

// What landing on the Funds view looks like from here.
private val ON_FUNDS = FundsTarget(goal = null)
```

(`VCB` is the file's existing USD asset account `a1`; if its id differs, use that id for `RAINY.accountId`.)

`ExpensesScreenUnderTest` gains, after `onAssetsErrorShown`:

```kotlin
    funds: ScreenState<GoalsOut> = ScreenState.Loading,
    openFunds: FundsTarget? = null,
    onOpenFundsConsumed: () -> Unit = {},
    onOpenFunds: () -> Unit = {},
    onRefreshFunds: () -> Unit = {},
    onCreateGoal: (GoalIn, () -> Unit) -> Unit = { _, _ -> },
    onSaveGoal: (String, GoalIn, () -> Unit) -> Unit = { _, _, _ -> },
    onDeleteGoal: (String, (GoalDeleted) -> Unit) -> Unit = { _, _ -> },
    onRestoreGoal: (GoalDeleted) -> Unit = {},
    onFundsErrorShown: () -> Unit = {},
```

and passes each through to `ExpensesScreen` after `onAssetsErrorShown = onAssetsErrorShown,`.

Append inside the class:

```kotlin
    @Test
    fun `the switch has three segments, and Funds asks for its funds each time it shows`() {
        var opened = 0
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                assets = ScreenState.Data(assetsOf()),
                funds = ScreenState.Data(fundsOf()),
                onOpenFunds = { opened++ },
            )
        }

        compose.onNodeWithText(string(R.string.expenses_view_funds)).performClick()
        compose.onNodeWithText("Laptop").assertIsDisplayed()
        compose.onNodeWithText("Lunch").assertDoesNotExist()
        // The accessory follows the view.
        compose.onNodeWithText(string(R.string.expenses_goal_new)).assertIsDisplayed()
        assertEquals(1, opened)

        compose.onNodeWithText(string(R.string.expenses_view_assets)).performClick()
        compose.onNodeWithContentDescription(HERO).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_view_funds)).performClick()
        compose.onNodeWithText("Laptop").assertIsDisplayed()
        assertEquals(2, opened)
    }

    @Test
    fun `the funds list keeps the server's order, ends with New fund, and Reached opens onto the reached ones`() {
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                funds = ScreenState.Data(fundsOf()),
                openFunds = ON_FUNDS,
            )
        }
        toEnd()

        val rows = listOf(
            "Trip",
            "$100.00 / $500.00",
            "2 months overdue",
            "Laptop",
            "$250.00 / $1,000.00",
            "Save $250.00 a month to make it by Dec 31",
            "Rainy day",
            "20% there",
            "Linked to VCB",
            "＋ " + string(R.string.expenses_goal_new),
        )
        for (text in rows) compose.onNodeWithText(text).assertIsDisplayed()
        assertTrue(top("Trip") < top("Laptop"))
        assertTrue(top("Laptop") < top("Rainy day"))
        assertTrue(top("Rainy day") < top("＋ " + string(R.string.expenses_goal_new)))
        compose.onNodeWithText("Tết").assertDoesNotExist()

        compose.onNodeWithText("Reached (1)").performClick()
        toEnd()

        compose.onNodeWithText("Tết").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_goal_reached)).assertIsDisplayed()
    }

    @Test
    fun `the empty Funds view offers Tết, which opens a new fund filled for the next Tết`() {
        var created: GoalIn? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                funds = ScreenState.Data(fundsOf(emptyList())),
                openFunds = ON_FUNDS,
                onCreateGoal = { input, onSuccess ->
                    created = input
                    onSuccess()
                },
            )
        }
        compose.onNodeWithText(string(R.string.expenses_funds_empty_title)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_goal_other)).assertIsDisplayed()

        compose.onNodeWithText("$TET_GLYPH Tết").performClick()
        compose.onNodeWithText(string(R.string.expenses_goal_new)).assertIsDisplayed()
        compose.onNodeWithText("Feb 6, 2027").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_goal_field_target)).performTextInput("2000")
        saveButton().performClick()

        // The Spending view's currency, as the first fund has none to follow.
        assertEquals(GoalIn("Tết", TET_GLYPH, "USD", "2000", "2027-02-06", null, emptyList()), created)
        compose.onNodeWithText(string(R.string.expenses_goal_field_target)).assertDoesNotExist()
    }

    @Test
    fun `tapping a fund opens its sheet, and Save puts the whole fund`() {
        var saved: Pair<String, GoalIn>? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                funds = ScreenState.Data(fundsOf(listOf(LAPTOP))),
                openFunds = ON_FUNDS,
                onSaveGoal = { id, input, onSuccess ->
                    saved = id to input
                    onSuccess()
                },
            )
        }

        open("Laptop")
        compose.onNodeWithText(string(R.string.expenses_goal_edit)).assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("Laptop")).performTextReplacement("New laptop")
        saveButton().performClick()

        val expected = GoalIn(
            "New laptop",
            null,
            "USD",
            "1000",
            "2026-12-31",
            null,
            listOf(Contribution("300", "2026-10-01", "pay"), Contribution("-50", "2026-10-03", null)),
        )
        assertEquals("g-laptop" to expected, saved)
        compose.onNodeWithText(string(R.string.expenses_goal_edit)).assertDoesNotExist()
    }

    @Test
    fun `a fund saved unchanged closes without a request`() {
        var saves = 0
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                funds = ScreenState.Data(fundsOf(listOf(LAPTOP))),
                openFunds = ON_FUNDS,
                onSaveGoal = { _, _, _ -> saves++ },
            )
        }

        open("Laptop")
        saveButton().performClick()

        assertEquals(0, saves)
        compose.onNodeWithText(string(R.string.expenses_goal_edit)).assertDoesNotExist()
    }

    @Test
    fun `deleting a fund asks first, closes the sheet, and Undo restores what DELETE returned`() {
        val gone = GoalDeleted(id = "g-laptop", goal = LAPTOP, createdAt = "2026-10-01T08:00:00Z")
        var deleted: String? = null
        var restored: GoalDeleted? = null
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                funds = ScreenState.Data(fundsOf(listOf(LAPTOP))),
                openFunds = ON_FUNDS,
                onDeleteGoal = { id, onDeleted ->
                    deleted = id
                    onDeleted(gone)
                },
                onRestoreGoal = { restored = it },
            )
        }

        open("Laptop")
        compose.onNodeWithText(string(R.string.expenses_goal_delete)).performScrollTo().performClick()
        assertNull(deleted)
        compose.onNodeWithText("Delete “Laptop”?").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_delete)).performClick()

        assertEquals("g-laptop", deleted)
        compose.onNodeWithText(string(R.string.expenses_goal_edit)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.expenses_goal_deleted)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_undo)).performClick()
        assertEquals(gone, restored)
    }

    @Test
    fun `a card's goal opens its sheet once Funds has loaded, and a gone one is ignored`() {
        var funds by mutableStateOf<ScreenState<GoalsOut>>(ScreenState.Loading)
        var target by mutableStateOf<FundsTarget?>(FundsTarget(goal = "g-laptop"))
        compose.setContent {
            ExpensesScreenUnderTest(
                ScreenState.Data(content()),
                funds = funds,
                openFunds = target,
                onOpenFundsConsumed = { target = null },
            )
        }
        compose.onNodeWithText(string(R.string.expenses_goal_edit)).assertDoesNotExist()

        funds = ScreenState.Data(fundsOf(listOf(LAPTOP)))
        compose.onNodeWithText(string(R.string.expenses_goal_edit)).assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("Laptop")).assertIsDisplayed()

        compose.runOnIdle {
            (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed()
        }
        compose.waitForIdle()
        target = FundsTarget(goal = "gone")
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.expenses_goal_edit)).assertDoesNotExist()
    }

    @Test
    fun `a fund that is leaving the list opens nothing when tapped`() {
        var funds by mutableStateOf<ScreenState<GoalsOut>>(ScreenState.Data(fundsOf(listOf(LAPTOP, RAINY))))
        compose.setContent {
            ExpensesScreenUnderTest(ScreenState.Data(content()), funds = funds, openFunds = ON_FUNDS)
        }
        compose.onNodeWithText("Laptop").assertIsDisplayed()

        // Deleted in chat: the row eases out, and a tap during its exit must not open a sheet for a gone fund.
        compose.mainClock.autoAdvance = false
        funds = ScreenState.Data(fundsOf(listOf(RAINY)))
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("Laptop").assertExists().performClick()
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.expenses_goal_edit)).assertDoesNotExist()
    }
```

If `Laptop` has already left the semantics tree after one frame on this Compose version, advance by `compose.mainClock.advanceTimeBy(16)` instead; the exit takes `Motion.rowExit`'s duration, far longer than a frame.

Run (unsandboxed): `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh :apps-expenses-ui:testDebugUnitTest --tests '*ExpensesScreenTest*' --tests '*ExpensesRouteTest*' --tests '*ExpensesAppEntryTest*' --tests '*ExpensesChatCardTest*' --console=plain -q`. Expected: PASS, the existing tests included. If one of these finds a row under the accessory or below the fold, scroll as the loan tests do (`toEnd()`, or `performScrollTo()`), rather than changing the layout.

- [ ] **Step 10: The parity exceptions**

Append to `tools/lint/parity_exceptions.txt`, after the `ExpensesChatCardTest.kt: the loan card says who owes whom, …` line:

```
ExpensesChatCardTest.kt: the goal card shows the fund, what is saved of what, and Open opens it — Compose UI test; the web has no component tests
ExpensesChatCardTest.kt: a goal card parses its params, and another Expenses card is not one — ported to web in task 7 of the funds plan
ExpensesAppEntryTest.kt: view=funds, a goal link or a goal card opens the Funds view on that goal — ported to web in task 7 of the funds plan
```

`GoalLogicTest.kt`, `GoalSheetTest.kt` and the new `ExpensesScreenTest.kt` tests need no line: no web file names those files yet (`GoalSheetTest.kt` and `ExpensesScreenTest.kt` never), so the lint does not check them, and it refuses a line for an unpaired file. Task 7 pairs `GoalLogicTest.kt` and removes the two "ported to web" lines.

- [ ] **Step 11: Run everything for this task**

Run `~/.local/bin/uv.exe run python tools/codegen/generate.py`, so `web/src/generated/strings` carries the new strings.
Run (unsandboxed): `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh ktlintCheck :apps-expenses-ui:testDebugUnitTest lintDebug :app:testDebugUnitTest --tests '*AppEntryConformance*' --console=plain -q`. Expected: PASS, the loan and account screen, sheet and card tests included.
Run: `~/.local/bin/uv.exe run python tools/lint/check_composable_strings.py` and `~/.local/bin/uv.exe run python tools/lint/check_parity.py`. Expected: clean.
Run: `cd web && npm run typecheck`. Expected: PASS (only generated strings changed there).

- [ ] **Step 12: Commit**

```bash
git add apps/expenses/ui/src/main/kotlin/FundsView.kt apps/expenses/ui/src/main/kotlin/GoalSheet.kt apps/expenses/ui/src/main/kotlin/ExpensesScreen.kt apps/expenses/ui/src/main/kotlin/ExpensesAppEntry.kt apps/expenses/ui/src/main/kotlin/ExpensesChatCard.kt apps/expenses/ui/src/main/kotlin/LoansView.kt apps/expenses/ui/src/main/kotlin/LoanSheet.kt apps/expenses/ui/src/main/res/values/strings.xml apps/expenses/ui/src/main/res/values-vi/strings.xml apps/expenses/ui/src/test/kotlin/GoalSheetTest.kt apps/expenses/ui/src/test/kotlin/ExpensesScreenTest.kt apps/expenses/ui/src/test/kotlin/ExpensesRouteTest.kt apps/expenses/ui/src/test/kotlin/ExpensesAppEntryTest.kt apps/expenses/ui/src/test/kotlin/ExpensesChatCardTest.kt tools/lint/parity_exceptions.txt web/src/generated/strings
git diff --cached --stat
git commit -m "feat(expenses): the Funds view, the goal sheet and the goal card on Android

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 7: Web parity — the goal logic, the Funds view, the goal sheet, the goal card and the route

**Files:**
- Create: `web/src/apps/expenses/FundsView.tsx`, `web/src/apps/expenses/GoalSheet.tsx`, `web/src/apps/expenses/GoalChatCard.tsx`
- Modify: `web/src/apps/expenses/expensesLogic.ts`, `expensesLogic.test.ts`, `AssetsView.tsx` (`ExpensesView`, `ViewSwitch`, the loans' toggle), `LoansView.tsx` (`DoneToggle`), `LoanSheet.tsx` (`ClearDue` exported), `ExpensesChatCard.tsx`, `ExpensesScreen.tsx`
- Modify: `tools/lint/parity_exceptions.txt` (the two "ported to web in task 7" lines go)

**Interfaces:**
- Consumes: Task 4's `FundsController`, `GoalOut`, `GoalIn`, `GoalsOut`, `GoalDeleted`; the generated strings from Task 6; `parseLoanAmount`, `shownLimit`, `decimalOf`, `addDecimals`, `plainOf`, `isPositive`, `shortDate`, `newAccountCurrency`, `currencyOptions`, `groupAmount`; `ViewItem`, `EmojiField`, `CurrencySelect`, `DateRow`, `EditorSheet`, `ConfirmDialog`.
- Produces, each the Kotlin name in camelCase over a plain object (the house style of `loanDraft*`):
  - `TET_DAYS`, `nextTet(today)`, `GOAL_GLYPH`, `TET_GLYPH`, `CONTRIBUTION_CAP`, `ContributionDraft`, `GoalDraft`, `goalDraftNew`, `goalDraftOf`, `goalDraftContributed`, `goalDraftOverdrawn`, `goalDraftValid`, `goalDraftToInput`, `goalDraftWithTet`, `goalDraftWithLinked`, `goalDraftWithCurrency`, `withContributionAdded`, `withContribution`, `withoutContribution`, `contributionSigned`;
  - `linkableAccounts`, `GoalLine`, `goalLine`, `percentOf`, `fillOf`, `openGoals`, `reachedGoals`, `paceShowsYear`;
  - `GOAL_EVENTS`, `GoalCard`, `goalCardOf`, `goalCardFill`, `FundsTarget`, `fundsTargetOf`;
  - `fundsItems`, `GoalBar`, `GoalSheet`, `GoalChatCard`; `ExpensesView` gains `"funds"`; `DoneToggle({ label, open, onToggle })`.

- [ ] **Step 1: Write the failing logic tests**

In `web/src/apps/expenses/expensesLogic.test.ts`, add to the import from `"./expensesApi"`: `type GoalOut`. Add to the import from `"./expensesLogic"`, on a line of its own after the loans' line:

```ts
  contributionSigned, fillOf, fundsTargetOf, goalCardFill, goalCardOf, goalDraftNew, goalDraftOf, goalDraftOverdrawn, goalDraftToInput,
  goalDraftValid, goalDraftWithCurrency, goalDraftWithLinked, goalDraftWithTet, goalLine, linkableAccounts, nextTet, openGoals, paceShowsYear,
  percentOf, reachedGoals, TET_DAYS, TET_GLYPH, withContribution, withContributionAdded, withoutContribution, type GoalDraft,
```

After the `// ExpensesChatCardTest.kt` section's loan card test (`"a loan card parses its params, and another Expenses card is not one"`):

```ts
test("a goal card parses its params, and another Expenses card is not one", () => {
  const params: Record<string, string> = {
    goalId: "g1", name: "Tết", emoji: "🧧", progress: "2000000", target: "10000000", currency: "VND", due: "2027-02-06",
    event: "goal_added",
  };
  const card: components["schemas"]["ChatCard"] = { app_id: "expenses", title: "Tết", params, id: "c1" };
  expect(goalCardOf(card)).toEqual({
    goalId: "g1", name: "Tết", emoji: "🧧", progress: "2000000", target: "10000000", currency: "VND", due: "2027-02-06",
    event: "goal_added", cardId: "c1",
  });
  expect(goalCardFill(goalCardOf(card)!)).toBeCloseTo(0.2, 4);
  // No emoji, no due date: none on the card.
  const bare = goalCardOf({ ...card, params: { ...params, emoji: "", due: "" } })!;
  expect([bare.emoji, bare.due]).toEqual([null, null]);
  for (const key of Object.keys(params)) expect(goalCardOf({ ...card, params: without(params, key) }), key).toBeNull();
  expect(goalCardOf({ ...card, params: { ...params, target: "0" } })).toBeNull();
  expect(goalCardOf({ ...card, params: { ...params, progress: "lots" } })).toBeNull();
  expect(goalCardOf({ ...card, params: { ...params, due: "soon" } })).toBeNull();
  expect(goalCardOf({ ...card, params: { ...params, event: "repaid" } })).toBeNull();
  expect(goalCardOf({ ...card, params: undefined })).toBeNull();
});
```

After the `// ExpensesAppEntryTest.kt` section's `"a loan link, a loan push or a loan card opens the Assets view on that loan"`:

```ts
test("view=funds, a goal link or a goal card opens the Funds view on that goal", () => {
  expect(fundsTargetOf({ view: "funds" })).toEqual({ goal: null });
  expect(fundsTargetOf({ view: "funds", goal: "g1" })).toEqual({ goal: "g1" });
  expect(fundsTargetOf({ goal: "g1" })).toEqual({ goal: "g1" });
  const card = {
    goalId: "g1", name: "Tết", emoji: "🧧", progress: "3000000", target: "10000000", currency: "VND", due: "2027-02-06",
    event: "goal_created",
  };
  expect(fundsTargetOf(card)).toEqual({ goal: "g1" });
  expect(fundsTargetOf({ ...card, event: "goal_added" })).toEqual({ goal: "g1" });
  expect(fundsTargetOf(without(card, "event"))).toBeNull();
  // A goal card is no Assets card, and an Assets link is no Funds one.
  expect(assetsTargetOf(card)).toBeNull();
  expect(fundsTargetOf({ view: "assets", loan: "l1" })).toBeNull();
  expect(fundsTargetOf({})).toBeNull();
});
```

At the end of the file, a new section, every title `GoalLogicTest.kt`'s own:

```ts
// GoalLogicTest.kt
const GOAL_TODAY = "2026-10-22";

/** Tết as the server answers it: 3,500,000 put in and 170,000 taken out of 10,000,000, due 6 February. */
const tetGoal = ({
  reached = false, ratio = "0.3330", pace = { per_month: "1334000", months_left: 5 } as GoalOut["pace"], overdue = null as number | null,
  due = "2027-02-06" as string | null, accountId = null as string | null,
} = {}): GoalOut => ({
  id: "g1", name: "Tết", emoji: "🧧", currency: "VND", target: "10000000.00", due, account_id: accountId,
  account_name: accountId === null ? null : "VCB",
  contributions: [{ amount: "3500000", date: "2026-10-01", note: "lương" }, { amount: "-170000", date: "2026-10-15", note: null }],
  progress: "3330000", ratio, reached, pace, overdue_months: overdue,
});

const account = (id: string, name: string, type: string, currency: string): AccountOut => ({
  id, name, emoji: null, kind: "asset", type, currency, balance: "1", balance_date: "2026-10-01",
});
const VCB_VND = account("a1", "VCB", "bank", "VND");
const CHASE = account("a2", "Chase", "bank", "USD");
const MOMO = account("a3", "MoMo", "ewallet", "VND");
const named = (d: GoalDraft, extra: Partial<GoalDraft> = {}): GoalDraft => ({ ...d, name: "Laptop", target: "20000000", ...extra });

test("the next Tết is the first one after today, and there is none after the table's last", () => {
  expect(nextTet(GOAL_TODAY)).toBe("2027-02-06");
  // On Tết itself the chip offers next year's (deviation 16).
  expect(nextTet("2027-02-06")).toBe("2028-01-26");
  // Vietnam's, not China's (deviation 1).
  expect(nextTet("2030-01-01")).toBe("2030-02-02");
  expect(nextTet("2036-01-28")).toBeNull();
  expect(TET_DAYS).toHaveLength(10);
  expect([...TET_DAYS].sort()).toEqual(TET_DAYS);
});

test("the Tết chip fills the name, the red envelope and the next Tết", () => {
  const tet = goalDraftWithTet(goalDraftNew("VND"), "Tết", GOAL_TODAY);
  expect([tet?.name, tet?.emoji, tet?.due]).toEqual(["Tết", TET_GLYPH, "2027-02-06"]);
  expect(goalDraftWithTet(goalDraftNew("VND"), "Tết", "2036-02-01")).toBeNull();
});

test("a draft is valid with a name and a target, and never takes out more than it puts in", () => {
  const draft = goalDraftNew("VND");
  expect(goalDraftValid(draft)).toBe(false);
  const ok = named(draft);
  expect(goalDraftValid(ok)).toBe(true);
  expect(goalDraftValid({ ...ok, name: " " })).toBe(false);
  expect(goalDraftValid({ ...ok, name: "x".repeat(41) })).toBe(false);
  expect(goalDraftValid({ ...ok, target: "0" })).toBe(false);
  expect(goalDraftValid({ ...ok, currency: "vnd" })).toBe(false);
  const saved: GoalDraft = {
    ...ok,
    contributions: [
      { amount: "500000", out: false, date: GOAL_TODAY, note: null },
      { amount: "500000", out: true, date: GOAL_TODAY, note: null },
    ],
  };
  expect(goalDraftValid(saved)).toBe(true);
  expect(goalDraftOverdrawn(saved)).toBe(false);
  const over = withContribution(saved, 1, { amount: "500001", out: true, date: GOAL_TODAY, note: null });
  expect(goalDraftOverdrawn(over)).toBe(true);
  expect(goalDraftValid(over)).toBe(false);
  // A row still being typed is no amount yet: not valid, and not overdrawn either.
  const typing = withContribution(saved, 1, { amount: "", out: true, date: GOAL_TODAY, note: null });
  expect(goalDraftValid(typing)).toBe(false);
  expect(goalDraftOverdrawn(typing)).toBe(false);
  // From an account needs an account.
  expect(goalDraftValid({ ...ok, linked: true })).toBe(false);
  expect(goalDraftValid({ ...ok, linked: true, accountId: "a1" })).toBe(true);
});

test("a draft goes out whole, contributions oldest first and signed, an empty emoji as none", () => {
  const draft: GoalDraft = {
    name: " Tết ", emoji: " ", currency: "VND", target: "10000000.50", due: "2027-02-06", linked: false, accountId: "a1",
    contributions: [
      { amount: "200", out: true, date: "2026-10-15", note: null },
      { amount: "250,5", out: false, date: "2026-10-01", note: "lương" },
    ],
  };
  expect(goalDraftToInput(draft)).toEqual({
    name: "Tết", emoji: null, currency: "VND", target: "10000000.50", due: "2027-02-06", account_id: null,
    contributions: [{ amount: "250.5", date: "2026-10-01", note: "lương" }, { amount: "-200", date: "2026-10-15", note: null }],
  });
  // From an account sends the account and keeps the contributions (spec §1.1).
  const linked = goalDraftToInput({ ...draft, linked: true });
  expect(linked.account_id).toBe("a1");
  expect(linked.contributions).toHaveLength(2);
});

test("a goal opens in the sheet as it stands, and an unresolved link opens as Manual", () => {
  expect(goalDraftOf(tetGoal())).toEqual({
    name: "Tết", emoji: "🧧", currency: "VND", target: "10000000", due: "2027-02-06", linked: false, accountId: null,
    contributions: [
      { amount: "3500000", out: false, date: "2026-10-01", note: "lương" },
      { amount: "170000", out: true, date: "2026-10-15", note: null },
    ],
  });
  const linked = goalDraftOf(tetGoal({ accountId: "a1" }));
  expect([linked.linked, linked.accountId]).toEqual([true, "a1"]);
  // The server answers a link that no longer resolves as none (deviation 15): Manual, and Save clears it.
  expect(goalDraftToInput(goalDraftOf(tetGoal())).account_id).toBeNull();
  // An unchanged goal goes back as it came, its note kept (deviation 10).
  expect(goalDraftToInput(goalDraftOf(tetGoal())).contributions).toEqual(tetGoal().contributions);
});

test("Add and Take out add an empty row of their sign, dated today, and a row can be removed", () => {
  const draft = withContributionAdded(withContributionAdded(goalDraftNew("VND"), false, GOAL_TODAY), true, GOAL_TODAY);
  expect(draft.contributions).toEqual([
    { amount: "", out: false, date: GOAL_TODAY, note: null },
    { amount: "", out: true, date: GOAL_TODAY, note: null },
  ]);
  expect(withoutContribution(draft, 0).contributions).toEqual([{ amount: "", out: true, date: GOAL_TODAY, note: null }]);
  expect(withContribution(draft, 1, { ...draft.contributions[1], amount: "5" }).contributions[1].amount).toBe("5");
  expect(contributionSigned({ amount: "5", out: true, date: GOAL_TODAY, note: null })).toBe("-5");
});

test("From an account picks the first asset account in the goal's currency, and Manual keeps the pick unsent", () => {
  const accounts = [CHASE, VCB_VND, MOMO];
  expect(linkableAccounts(accounts, "VND")).toEqual([VCB_VND, MOMO]);
  const linked = goalDraftWithLinked({ ...goalDraftNew("VND"), name: "Nhà", target: "1" }, true, accounts);
  expect(linked.accountId).toBe("a1");
  const manual = goalDraftWithLinked(linked, false, accounts);
  expect(manual.accountId).toBe("a1");
  expect(goalDraftToInput(manual).account_id).toBeNull();
  // Back on From an account, the pick stands.
  expect(goalDraftWithLinked(goalDraftWithLinked({ ...linked, accountId: "a3" }, false, accounts), true, accounts).accountId).toBe("a3");
  // With no account in the currency there is nothing to pick.
  expect(goalDraftWithLinked(goalDraftNew("EUR"), true, accounts).accountId).toBeNull();
});

test("a currency change drops a link in the old currency", () => {
  const accounts = [VCB_VND, CHASE];
  const linked = goalDraftWithLinked(goalDraftNew("VND"), true, accounts);
  expect(goalDraftWithCurrency(linked, "USD", accounts).accountId).toBe("a2");
  expect(goalDraftWithCurrency(goalDraftNew("VND"), "USD", accounts).accountId).toBeNull();
  expect(goalDraftWithCurrency(linked, "VND", accounts)).toEqual(linked);
});

test("a row says the pace, the months overdue, the percent, or reached", () => {
  expect(goalLine(tetGoal())).toEqual({ kind: "pace", perMonth: "1334000", due: "2027-02-06" });
  expect(goalLine(tetGoal({ pace: null, overdue: 2, due: "2026-08-31" }))).toEqual({ kind: "overdue", months: 2 });
  expect(goalLine(tetGoal({ pace: null, due: null }))).toEqual({ kind: "percent", percent: 33 });
  expect(goalLine(tetGoal({ reached: true, ratio: "1.0000", pace: null }))).toEqual({ kind: "reached" });
});

test("the percent is floored, so a fund never reads 100 before it is reached", () => {
  expect(percentOf("0.9999")).toBe(99);
  expect(percentOf("1.0000")).toBe(100);
  expect(percentOf("0.2")).toBe(20);
  expect(percentOf("0")).toBe(0);
  expect(percentOf("lots")).toBe(0);
});

test("the bar fills to the ratio, and a reached goal's bar is full", () => {
  expect(fillOf(tetGoal())).toBeCloseTo(0.333, 4);
  expect(fillOf(tetGoal({ reached: true, ratio: "1.0000", pace: null }))).toBe(1);
  expect(fillOf(tetGoal({ ratio: "lots" }))).toBe(0);
});

test("open goals keep the server's order and reached ones come apart", () => {
  const a = { ...tetGoal(), id: "a" };
  const b = { ...tetGoal({ due: null, pace: null }), id: "b" };
  const done = { ...tetGoal({ reached: true, ratio: "1.0000", pace: null }), id: "c" };
  expect(openGoals([a, b, done]).map((g) => g.id)).toEqual(["a", "b"]);
  expect(reachedGoals([a, b, done]).map((g) => g.id)).toEqual(["c"]);
});

test("the pace date shows its year only beyond twelve months", () => {
  expect(paceShowsYear("2027-02-06", GOAL_TODAY)).toBe(false);
  expect(paceShowsYear("2027-10-22", GOAL_TODAY)).toBe(false);
  expect(paceShowsYear("2027-10-23", GOAL_TODAY)).toBe(true);
});
```

Run: `cd web && npx vitest run src/apps/expenses/expensesLogic.test.ts`. Expected: FAIL (no `goalDraftNew`, …).

- [ ] **Step 2: The goal logic in `web/src/apps/expenses/expensesLogic.ts`**

Add `GoalIn` and `GoalOut` to the `import type { … } from "./expensesApi"` list. At the end of the file:

```ts
// GoalLogic.kt: apps/expenses/service/models.py's 1..40 name and 500 contributions.
const GOAL_NAME_MAX = 40;
export const CONTRIBUTION_CAP = 500;

/** What a goal with no emoji draws (spec §1.1). */
export const GOAL_GLYPH = "🎯";

/** The Tết chip's emoji (spec §4.3). */
export const TET_GLYPH = "🧧";

/**
 * GoalLogic.kt TET_DAYS: Lunar New Year's Day in Vietnam, 2027 to 2036 (spec §4.3, deviation 1), Hồ Ngọc Đức's
 * calendar at UTC+7. ponytail: after the last one the chip hides; extend the table before 2036 ends.
 */
export const TET_DAYS: readonly string[] = [
  "2027-02-06", "2028-01-26", "2029-02-13", "2030-02-02", "2031-01-23", "2032-02-11", "2033-01-31", "2034-02-19", "2035-02-08",
  "2036-01-28",
];

/** The first Tết strictly after `today` (deviation 16); null after the table's last, and the chip hides. */
export const nextTet = (today: string): string | null => TET_DAYS.find((d) => d > today) ?? null;

/**
 * One contribution as the goal sheet holds it (GoalLogic.kt ContributionDraft, deviation 13): typed as a positive
 * amount, its sign set by the button that added it. The note comes from chat; the sheet never shows it, and keeps it.
 */
export type ContributionDraft = { amount: string; out: boolean; date: string; note: string | null };

/** The signed amount as the wire takes it ("-200"), or null while the field is not an amount. */
export function contributionSigned(c: ContributionDraft): string | null {
  const plain = parseLoanAmount(c.amount);
  if (plain === null) return null;
  return c.out ? `-${plain}` : plain;
}

/**
 * What the goal sheet's fields hold, as typed (GoalLogic.kt GoalDraft). Days are "YYYY-MM-DD"; `due` null for none.
 * `linked` is the source toggle; `accountId` its pick, kept while the toggle is on Manual and never sent then.
 */
export type GoalDraft = {
  name: string; emoji: string; currency: string; target: string; due: string | null; linked: boolean; accountId: string | null;
  contributions: ContributionDraft[];
};

/** A new goal: no name, emoji, target or due date; Manual, in `currency`. */
export const goalDraftNew = (currency: string): GoalDraft => ({
  name: "", emoji: "", currency, target: "", due: null, linked: false, accountId: null, contributions: [],
});

/** `goal` as the sheet opens it, each amount as a field shows it; a link the server answered as none opens on Manual. */
export const goalDraftOf = (goal: GoalOut): GoalDraft => ({
  name: goal.name, emoji: goal.emoji ?? "", currency: goal.currency, target: shownLimit(goal.target), due: goal.due,
  linked: goal.account_id !== null, accountId: goal.account_id,
  contributions: goal.contributions.map((c) => {
    const out = c.amount.trim().startsWith("-");
    return { amount: shownLimit(out ? c.amount.trim().slice(1) : c.amount), out, date: c.date, note: c.note };
  }),
});

/** Σ contributions as typed; null while any of them is not an amount. */
export function goalDraftContributed(d: GoalDraft): Decimal | null {
  let sum = DECIMAL_ZERO;
  for (const c of d.contributions) {
    const signed = contributionSigned(c);
    if (signed === null) return null;
    sum = addDecimals(sum, decimalOf(signed)!);
  }
  return sum;
}

/** More taken out than put in (spec §1.1): Save is disabled, and the sheet says why. */
export const goalDraftOverdrawn = (d: GoalDraft): boolean => (goalDraftContributed(d)?.unscaled ?? ZERO) < ZERO;

/** The server's checks (goals.py check_goal), as GoalDraft.isValid. */
export function goalDraftValid(d: GoalDraft): boolean {
  const name = d.name.trim().length;
  const sum = goalDraftContributed(d);
  return name >= 1 && name <= GOAL_NAME_MAX && parseLoanAmount(d.target) !== null && CURRENCY.test(d.currency)
    && (!d.linked || d.accountId !== null) && d.contributions.length <= CONTRIBUTION_CAP && sum !== null && sum.unscaled >= ZERO;
}

/** The whole goal, as POST and PUT take it: contributions oldest first and signed, an empty emoji as none, Manual sends
 *  no account. Only for a valid draft. */
export const goalDraftToInput = (d: GoalDraft): GoalIn => ({
  name: d.name.trim(), emoji: d.emoji.trim() === "" ? null : d.emoji.trim(), currency: d.currency, target: parseLoanAmount(d.target)!,
  due: d.due, account_id: d.linked ? d.accountId : null,
  // A stable sort, as Kotlin's sortedBy.
  contributions: [...d.contributions]
    .sort((a, b) => (a.date < b.date ? -1 : a.date > b.date ? 1 : 0))
    .map((c) => ({ amount: contributionSigned(c)!, date: c.date, note: c.note })),
});

/** The Tết chip (spec §4.3): `name`, 🧧 and the next Tết. Null after the table's last, when the chip hides. */
export function goalDraftWithTet(d: GoalDraft, name: string, today: string): GoalDraft | null {
  const due = nextTet(today);
  return due === null ? null : { ...d, name, emoji: TET_GLYPH, due };
}

/** The asset accounts a goal in `currency` may follow (spec §1.1). */
export const linkableAccounts = (accounts: readonly AccountOut[], currency: string): AccountOut[] =>
  accounts.filter((a) => a.kind === ASSET && a.currency === currency);

/** The source toggle: "From an account" picks the first account in the goal's currency unless one is picked. */
export const goalDraftWithLinked = (d: GoalDraft, linked: boolean, accounts: readonly AccountOut[]): GoalDraft => ({
  ...d, linked, accountId: linked ? (d.accountId ?? linkableAccounts(accounts, d.currency)[0]?.id ?? null) : d.accountId,
});

/** A new goal's currency: a pick in the old currency cannot stay. */
export function goalDraftWithCurrency(d: GoalDraft, code: string, accounts: readonly AccountOut[]): GoalDraft {
  if (code === d.currency) return d;
  const first = linkableAccounts(accounts, code)[0]?.id ?? null;
  return { ...d, currency: code, accountId: d.linked ? first : null };
}

/** "＋ Add" or "− Take out" (spec §4.3): an empty row of that sign, dated today. */
export const withContributionAdded = (d: GoalDraft, out: boolean, today: string): GoalDraft =>
  ({ ...d, contributions: [...d.contributions, { amount: "", out, date: today, note: null }] });

export const withContribution = (d: GoalDraft, index: number, c: ContributionDraft): GoalDraft =>
  ({ ...d, contributions: d.contributions.map((x, i) => (i === index ? c : x)) });

export const withoutContribution = (d: GoalDraft, index: number): GoalDraft =>
  ({ ...d, contributions: d.contributions.filter((_, i) => i !== index) });

/** A goal row's one line (GoalLogic.kt GoalLine, spec §4.2, deviation 12). */
export type GoalLine =
  | { kind: "pace"; perMonth: string; due: string }
  | { kind: "overdue"; months: number }
  | { kind: "percent"; percent: number }
  | { kind: "reached" };

export function goalLine(goal: GoalOut): GoalLine {
  if (goal.reached) return { kind: "reached" };
  if (goal.overdue_months !== null) return { kind: "overdue", months: goal.overdue_months };
  if (goal.pace !== null && goal.due !== null) return { kind: "pace", perMonth: goal.pace.per_month, due: goal.due };
  return { kind: "percent", percent: percentOf(goal.ratio) };
}

const HUNDRED = BigInt(100);

/** The ratio as a whole percent, floored as the server floors the ratio; garbage reads 0. Exact, never a float. */
export function percentOf(ratio: string): number {
  const d = decimalOf(ratio);
  if (d === null || d.unscaled <= ZERO) return 0;
  const percent = d.scale >= 0 ? (d.unscaled * HUNDRED) / TEN ** BigInt(d.scale) : d.unscaled * HUNDRED * TEN ** BigInt(-d.scale);
  return percent > HUNDRED ? 100 : Number(percent);
}

/** The bar's fill (layout only, so a number): the server's ratio, and full once reached. */
export function fillOf(goal: GoalOut): number {
  if (goal.reached) return 1;
  const n = Number(goal.ratio);
  return Number.isFinite(n) ? Math.min(Math.max(n, 0), 1) : 0;
}

// The server lists open goals first, soonest due first, then reached ones newest first (spec §2).
export const openGoals = (goals: readonly GoalOut[]): GoalOut[] => goals.filter((g) => !g.reached);
export const reachedGoals = (goals: readonly GoalOut[]): GoalOut[] => goals.filter((g) => g.reached);

/** The pace's date carries its year beyond the next 12 months (deviation 12). Day strings compare as dates. */
export function paceShowsYear(due: string, today: string): boolean {
  const yearOn = `${String(Number(today.slice(0, 4)) + 1).padStart(4, "0")}${today.slice(4)}`;
  return due > yearOn;
}

/** A goal card's own events (ExpensesAppEntry.kt GOAL_EVENTS, apps/expenses/service/tools.py `_goal_card`). */
export const GOAL_EVENTS: readonly string[] = ["goal_created", "goal_added"];

/** What expenses.goal_create and expenses.goal_add put in their card. */
export type GoalCard = {
  goalId: string; name: string;
  // null: the card draws 🎯.
  emoji: string | null; progress: string; target: string; currency: string;
  // null without a due date.
  due: string | null; event: "goal_created" | "goal_added"; cardId: string | null;
};

/** A goal card with every field readable, else null (and the entry falls back to the default card). */
export function goalCardOf(card: components["schemas"]["ChatCard"]): GoalCard | null {
  const p = card.params ?? {};
  const event = p.event;
  if (event !== "goal_created" && event !== "goal_added") return null;
  // "" is no emoji or no due date; both keys are always there (spec §5.2: exactly 8 params).
  if (p.emoji === undefined || p.due === undefined) return null;
  const due = p.due === "" ? null : dayOrNull(p.due);
  if (p.due !== "" && due === null) return null;
  const goalId = p.goalId || null;
  const name = p.name || null;
  const currency = p.currency || null;
  const progress = decimalOrNull(p.progress);
  const target = decimalOrNull(p.target);
  if (goalId === null || name === null || currency === null || progress === null || target === null || !isPositive(target)) return null;
  return { goalId, name, emoji: p.emoji || null, progress, target, currency, due, event, cardId: card.id ?? null };
}

/** The card's bar: progress over target, clamped to 0..1. Layout only, so a number. */
export const goalCardFill = (card: GoalCard): number =>
  Math.min(Math.max(Number(card.progress) / Number(card.target), 0), 1);

/** ExpensesAppEntry.kt FundsTarget (spec §4.4): a goal whose sheet opens once it is in the loaded view. */
export type FundsTarget = { goal: string | null };

/** `view=funds`, a `goal` param, or a goal card's params (whose goal is its `goalId`); anything else opens nothing. */
export function fundsTargetOf(params: Readonly<Record<string, string>>): FundsTarget | null {
  const goalCard = GOAL_EVENTS.includes(params.event ?? "");
  const goal = params.goal || (goalCard && params.goalId) || null;
  if (params.view !== "funds" && goal === null) return null;
  return { goal };
}
```

`shownLimit`, `decimalOf`, `addDecimals`, `DECIMAL_ZERO`, `ZERO`, `TEN`, `CURRENCY` and `decimalOrNull` are the file's own private helpers, in scope here.

Run: `cd web && npx vitest run src/apps/expenses/expensesLogic.test.ts`. Expected: PASS.

- [ ] **Step 3: The shared pieces — the view type, the switch, `DoneToggle`, `ClearDue`**

In `web/src/apps/expenses/AssetsView.tsx`, replace the type and the switch:

```tsx
/** The three views under the large title (ExpensesScreen.kt ExpensesView), in the switch's order. */
export type ExpensesView = "spending" | "assets" | "funds";
```

```tsx
/** "Spending | Assets | Funds" (ExpensesScreen.kt ViewSwitch, spec §4.1): each view draws it with its own segment selected. */
export function ViewSwitch({ view, onView }: { view: ExpensesView; onView(v: ExpensesView): void }) {
  const { t } = useT();
  return (
    <CapsuleSegmentedControl<ExpensesView>
      options={[
        { value: "spending", label: t("expenses_view_spending") },
        { value: "assets", label: t("expenses_view_assets") },
        { value: "funds", label: t("expenses_view_funds") },
      ]}
      selected={view}
      onSelect={onView}
    />
  );
}
```

and in `loanItems`, the toggle:

```tsx
      <DoneToggle label={t("expenses_loans_done", settled.length)} open={doneOpen} onToggle={onToggleDone} />
```

In `web/src/apps/expenses/LoansView.tsx`, replace `DoneToggle`:

```tsx
/** "Done (N)" or "Reached (N)" (`label`), opening and closing its rows (LoansView.kt DoneToggle); its chevron turns
 *  with it (spec §4.6). */
export function DoneToggle({ label, open, onToggle }: { label: string; open: boolean; onToggle(): void }) {
  return (
    // aria-expanded is the web's own word for Kotlin's "Shown" / "Hidden" state description.
    <button type="button" onClick={onToggle} aria-expanded={open} className="mx-4 flex min-h-12 w-[calc(100%-2rem)] items-center px-4">
      <span className="flex-1 text-start text-title-small text-label2">{label}</span>
      <motion.span aria-hidden animate={{ rotate: open ? 180 : 0 }} transition={medium} className="grid text-label2">
        <Icon name="superin_ic_expand_more" />
      </motion.span>
    </button>
  );
}
```

`useT` stays imported there: `LoanRow` uses it.

In `web/src/apps/expenses/LoanSheet.tsx`, export the due date's remove control: `function ClearDue(` becomes `export function ClearDue(`.

- [ ] **Step 4: `web/src/apps/expenses/FundsView.tsx`**

```tsx
"use client";
import type { ReactNode } from "react";
import { AnimatePresence, motion } from "motion/react";
import { formatDate } from "@/platform/dates";
import { useT, type Translator } from "@/platform/i18n";
import type { ScreenState } from "@/platform/screenState";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { FadeSwap } from "@/platform/ui/FadeSwap";
import { IllustratedState } from "@/platform/ui/IllustratedState";
import { InsetGroup, InsetRow, Separator } from "@/platform/ui/InsetGroup";
import { medium } from "@/platform/ui/motion";
import { ScreenContent } from "@/platform/ui/ScreenContent";
import { TEXT_INDENT, ViewItem } from "./AssetsView";
import type { GoalOut, GoalsOut } from "./expensesApi";
import {
  fillOf, formatMoney, GOAL_GLYPH, goalLine, openGoals, paceShowsYear, reachedGoals, shortDate, TET_GLYPH, type GoalLine,
} from "./expensesLogic";
import { DoneToggle } from "./LoansView";

/**
 * The Funds view (FundsView.kt fundsItems, spec §4.2) under the large title and the switch: the view's own state, so the
 * user can switch back while it loads or fails. Data is the open goals with no header (deviation 12) and "＋ New fund"
 * in one group, then "Reached (N)", which opens onto the reached goals; with no goal, the empty state. Each item is a
 * keyed ViewItem for the list's AnimatePresence; every key is "funds-…" or "goal-<id>", never a Spending or an Assets
 * key, so a switch is one set of items leaving and another arriving. A leaving row is inert, so its old tap never acts.
 *
 * @param today the device's day, which the pace's date is read against.
 * @param reachedOpen whether "Reached (N)" shows the reached goals.
 * @param onAddTet the empty state's "🧧 Tết"; null after the Tết table's last date, and the button hides.
 */
export function fundsItems({
  state, t, today, reachedOpen, onRetry, onOpen, onAdd, onAddTet, onToggleReached,
}: {
  state: ScreenState<GoalsOut>;
  t: Translator["t"];
  today: string;
  reachedOpen: boolean;
  onRetry(): void;
  onOpen(goal: GoalOut): void;
  onAdd(): void;
  onAddTet: (() => void) | null;
  onToggleReached(): void;
}): ReactNode[] {
  if (state.kind !== "data") {
    // The skeleton, or the retry centred in the spare height.
    return [
      <ViewItem key={state.kind === "error" ? "funds-error" : "funds-loading"} className="flex flex-1 flex-col">
        <ScreenContent state={state} onRetry={onRetry} inlineError={false}>{() => null}</ScreenContent>
      </ViewItem>,
    ];
  }
  const goals = state.value.goals;
  if (goals.length === 0) {
    return [
      <ViewItem key="funds-empty" className="flex flex-1 flex-col justify-center">
        <FundsEmpty onAddTet={onAddTet} onAdd={onAdd} />
      </ViewItem>,
    ];
  }
  const open = openGoals(goals);
  const reached = reachedGoals(goals);
  const items: ReactNode[] = [
    <ViewItem key="funds-open" className="pt-2">
      <InsetGroup className="relative">
        <AnimatePresence initial={false} mode="popLayout">
          {open.map((goal, i) => (
            <ViewItem key={`goal-${goal.id}`}>
              <GoalRow goal={goal} today={today} separator={i > 0} onOpen={() => onOpen(goal)} />
            </ViewItem>
          ))}
          <ViewItem key="funds-add">
            {/* The plus is a symbol, the same in every language; the words are the string. */}
            <InsetRow title={`＋ ${t("expenses_goal_new")}`} onClick={onAdd} separator={open.length > 0} />
          </ViewItem>
        </AnimatePresence>
      </InsetGroup>
    </ViewItem>,
  ];
  if (reached.length === 0) return items;
  items.push(
    <ViewItem key="funds-reached" className="pt-2 pb-4">
      <DoneToggle label={t("expenses_goals_reached", reached.length)} open={reachedOpen} onToggle={onToggleReached} />
      <AnimatedRow shown={reachedOpen}>
        <InsetGroup className="relative">
          <AnimatePresence initial={false} mode="popLayout">
            {reached.map((goal, i) => (
              <ViewItem key={`goal-${goal.id}`}>
                <GoalRow goal={goal} today={today} separator={i > 0} onOpen={() => onOpen(goal)} />
              </ViewItem>
            ))}
          </AnimatePresence>
        </InsetGroup>
      </AnimatedRow>
    </ViewItem>,
  );
  return items;
}

/** No fund yet (deviation 14): "🧧 Tết" opens a new fund filled for the next Tết, "Another fund" a blank one. */
function FundsEmpty({ onAddTet, onAdd }: { onAddTet: (() => void) | null; onAdd(): void }) {
  const { t } = useT();
  const actions = [
    ...(onAddTet ? [{ key: "tet", label: `${TET_GLYPH} ${t("expenses_goal_tet")}`, onClick: onAddTet }] : []),
    { key: "other", label: t("expenses_goal_other"), onClick: onAdd },
  ];
  return (
    <div className="flex flex-col items-center">
      <IllustratedState pose="present" title={t("expenses_funds_empty_title")} />
      <div className="flex flex-wrap justify-center gap-x-2 px-4 pb-4">
        {actions.map(({ key, label, onClick }) => (
          // A 40px tonal pill inside a 48px target, as Material's FilledTonalButton in its touch box.
          <button key={key} type="button" onClick={onClick} className="flex min-h-12 items-center">
            <span className="flex h-10 items-center rounded-full bg-tint-soft px-5 text-label-large text-tint">{label}</span>
          </button>
        ))}
      </div>
    </div>
  );
}

/** "Feb 6" / "6 thg 2" within the next 12 months; beyond them the medium date, with its year (deviation 12). */
export const paceDate = (due: string, today: string, locale: Translator["locale"]): string =>
  (paceShowsYear(due, today) ? formatDate(due, locale) : shortDate(due, locale));

function goalLineText(line: GoalLine, currency: string, today: string, { t, plural, locale }: Translator): string {
  switch (line.kind) {
    case "pace": return t("expenses_goal_pace", formatMoney(line.perMonth, currency, locale), paceDate(line.due, today, locale));
    case "overdue": return plural("expenses_goal_overdue", line.months, line.months);
    case "percent": return t("expenses_goal_percent", line.percent);
    case "reached": return t("expenses_goal_reached");
  }
}

/**
 * One goal (FundsView.kt GoalRow, spec §4.2): the emoji tile, the name and "X / Y", the bar, then one line (the pace,
 * the months overdue in red, the percent, or "Reached ✓" in the tint), and "Linked to <account>" while the link holds.
 * The line cross-fades and its colour fades as the goal changes; the linked line opens and closes (spec §4.6).
 */
function GoalRow({ goal, today, separator, onOpen }: { goal: GoalOut; today: string; separator: boolean; onOpen(): void }) {
  const translator = useT();
  const { t, locale } = translator;
  const line = goalLine(goal);
  const text = goalLineText(line, goal.currency, today, translator);
  const tone = line.kind === "overdue" ? "text-red" : line.kind === "reached" ? "text-tint" : "text-label2";
  return (
    <div className="relative">
      {separator && <Separator indent={TEXT_INDENT} />}
      <button
        type="button"
        onClick={onOpen}
        className="flex min-h-12 w-full items-center gap-3 px-4 py-2 text-start transition-colors duration-200 active:bg-hairline"
      >
        {/* Decorative: the name is the row's first line. */}
        <span aria-hidden className="grid size-10 shrink-0 place-items-center rounded-md bg-tint-soft text-title-medium">
          {goal.emoji ?? GOAL_GLYPH}
        </span>
        <span className="flex min-w-0 flex-1 flex-col">
          <span className="flex items-baseline gap-2">
            <span className="min-w-0 flex-1 truncate text-title-small text-label">{goal.name}</span>
            <span className="shrink-0 text-body-medium text-label2">
              {t("expenses_goal_progress", formatMoney(goal.progress, goal.currency, locale), formatMoney(goal.target, goal.currency, locale))}
            </span>
          </span>
          <span className="pt-1">
            <GoalBar fraction={fillOf(goal)} overdue={line.kind === "overdue"} />
          </span>
          <span className="relative grid pt-1">
            <AnimatePresence mode="popLayout" initial={false}>
              <FadeSwap key={text} className={`text-body-medium transition-colors duration-200 ${tone}`}>{text}</FadeSwap>
            </AnimatePresence>
          </span>
          <AnimatedRow shown={goal.account_name !== null}>
            {goal.account_name !== null && (
              <span className="block text-body-small text-label2">{t("expenses_goal_linked_to", goal.account_name)}</span>
            )}
          </AnimatedRow>
        </span>
      </button>
    </div>
  );
}

/**
 * A fund's bar (FundsView.kt GoalBar, spec §4.6): it grows from 0 the first time it shows, then eases to each new
 * value; its colour fades. The width is a transform, so reduced motion snaps it. Decorative: the row's text says the same.
 */
export function GoalBar({ fraction, overdue = false }: { fraction: number; overdue?: boolean }) {
  return (
    <div aria-hidden className="h-1.5 rounded-full bg-gray-fill">
      <motion.div
        initial={{ scaleX: 0 }}
        animate={{ scaleX: fraction }}
        style={{ originX: 0 }}
        transition={medium}
        className={`h-full w-full rounded-full transition-colors duration-200 ${overdue ? "bg-red" : "bg-tint"}`}
      />
    </div>
  );
}
```

`Translator` (`@/platform/strings`, re-exported by `@/platform/i18n`) carries `locale` and `plural`, as `LoansView.tsx`'s `DuePill` uses them.

- [ ] **Step 5: `web/src/apps/expenses/GoalSheet.tsx`**

```tsx
"use client";
import { useState, type Ref } from "react";
import { AnimatePresence, motion, useIsPresent } from "motion/react";
import { formatDate } from "@/platform/dates";
import { useT } from "@/platform/i18n";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { CapsuleChip } from "@/platform/ui/CapsuleChip";
import { CapsuleSegmentedControl } from "@/platform/ui/CapsuleSegmentedControl";
import { DateRow } from "@/platform/ui/DateTimeRows";
import { ConfirmDialog } from "@/platform/ui/Dialog";
import { EditorSheet } from "@/platform/ui/EditorSheet";
import { GlideHeight } from "@/platform/ui/GlideHeight";
import { Icon } from "@/platform/ui/Icon";
import { InsetGroup, InsetRow, Separator } from "@/platform/ui/InsetGroup";
import { InsetTextField } from "@/platform/ui/InsetTextField";
import { itemMotion } from "@/platform/ui/motion";
import { InlineError } from "@/platform/ui/ScreenContent";
import { resolve, type UserMessage } from "@/platform/userMessage";
import { EmojiField } from "./CategoriesSheet";
import type { AccountOut } from "./expensesApi";
import { CurrencySelect } from "./ExpenseEditorSheet";
import {
  currencyOptions, GOAL_GLYPH, goalDraftOverdrawn, goalDraftValid, goalDraftWithCurrency, goalDraftWithLinked, goalDraftWithTet, groupAmount,
  linkableAccounts, TET_GLYPH, withContribution, withContributionAdded, withoutContribution, type ContributionDraft, type GoalDraft,
} from "./expensesLogic";
import { ClearDue } from "./LoanSheet";

// 16px, so iOS does not zoom on focus (DateTimeRows.tsx NATIVE).
const NATIVE = "absolute inset-0 size-full text-base opacity-0";

// A contribution's sign, shown before its amount (deviation 13): symbols, the same in every language.
const PLUS = "＋";
const MINUS = "−";

/** A stable id per contribution row (LoanSheet.tsx RowIds): `ids` runs parallel to the draft's contributions. */
type RowIds = { ids: readonly number[]; next: number };

type Source = "manual" | "account";

/**
 * The goal sheet (GoalSheet.kt, spec §4.3), one for adding and editing, in LoanSheet's shape: the draft lives in
 * ExpensesRoute, which decides what Save and Delete call. Save sends the whole goal (deviation 4). A removed
 * contribution leaves the draft at once; its row's exit is inert, so Save never sends it.
 *
 * @param accounts every asset account; the account select offers those in the draft's currency.
 * @param currencies offered in the currency select, which only a new goal has: a goal's currency is fixed (spec §1.1).
 * @param today the latest day a contribution may be, what "＋ Add" and "− Take out" date, and what the Tết chip counts from.
 * @param error the Funds view's failure, drawn here because the scrim hides the snackbar.
 * @param onDelete null for a new goal; asks first, naming `deleteName`.
 */
export function GoalSheet({
  open, editing, draft, dirty, accounts, currencies, today, error, onDraft, onSave, onDelete, deleteName, onDismiss,
}: {
  open: boolean;
  editing: boolean;
  draft: GoalDraft;
  dirty: boolean;
  accounts: readonly AccountOut[];
  currencies: readonly string[];
  today: string;
  error: UserMessage | null;
  onDraft(d: GoalDraft): void;
  onSave(): void;
  onDelete: (() => void) | null;
  deleteName: string;
  onDismiss(): void;
}) {
  const translator = useT();
  const { t, locale } = translator;
  const heading = t(editing ? "expenses_goal_edit" : "expenses_goal_new");
  const [confirming, setConfirming] = useState(false);
  const [rows, setRows] = useState<RowIds>(() => ({ ids: draft.contributions.map((_, i) => i), next: draft.contributions.length }));
  // Another goal's draft (a reopened sheet) of another length starts over; the ids then stand by position.
  const rowIds = rows.ids.length === draft.contributions.length ? rows.ids : draft.contributions.map((_, i) => -1 - i);
  const tetName = t("expenses_goal_tet");
  // The Tết chip, while a new goal's name is empty and the table has a Tết ahead (spec §4.3).
  const tet = !editing && draft.name.trim() === "" ? goalDraftWithTet(draft, tetName, today) : null;
  const linkable = linkableAccounts(accounts, draft.currency);
  const addRow = (out: boolean) => {
    setRows({ ids: [...rowIds, rows.next], next: rows.next + 1 });
    onDraft(withContributionAdded(draft, out, today));
  };
  return (
    <EditorSheet open={open} title={heading} dirty={dirty} onDismiss={onDismiss}>
      <div className="flex flex-col gap-3 pb-8">
        {/* The sheet's title already names it for assistive tech. */}
        <p aria-hidden className="px-4 text-title-large text-label">{heading}</p>
        {/* No gap here: the chip brings its own, so it opens and closes with it. */}
        <div className="flex flex-col">
          <InsetGroup>
            <div className="flex items-stretch">
              {/* Empty is 🎯, which stands in its place. */}
              <EmojiField emoji={draft.emoji} onEmoji={(emoji) => onDraft({ ...draft, emoji })} fallback={{ emoji: GOAL_GLYPH }} />
              <div className="min-w-0 flex-1">
                <InsetTextField
                  label={t("expenses_goal_field_name")}
                  value={draft.name}
                  onChange={(name) => onDraft({ ...draft, name })}
                  maxLength={40}
                  autoCapitalize="sentences"
                  enterKeyHint="next"
                />
              </div>
            </div>
            {/* A goal's currency is fixed: only a new one has the field. */}
            {!editing && (
              <CurrencySelect
                label={t("expenses_field_currency")}
                value={draft.currency}
                options={currencyOptions(currencies, draft.currency, locale)}
                onChange={(code) => onDraft(goalDraftWithCurrency(draft, code, accounts))}
              />
            )}
            <InsetTextField
              label={t("expenses_goal_field_target")}
              value={draft.target}
              onChange={(target) => onDraft({ ...draft, target })}
              shown={(text) => groupAmount(text, locale)}
              inputMode="decimal"
              enterKeyHint="done"
              separator
            />
          </InsetGroup>
          <AnimatedRow shown={tet !== null} className="px-4 pt-2">
            {tet && <CapsuleChip selected={false} onClick={() => onDraft(tet)} emoji={TET_GLYPH} label={tetName} />}
          </AnimatedRow>
        </div>
        <InsetGroup>
          {/* Optional: "None" until one is picked, and a remove control once it is (spec §4.3). Any day may be one. */}
          <div className="relative flex items-center">
            <div className="min-w-0 flex-1">
              <DateRow
                label={t("expenses_goal_field_due")}
                value={draft.due}
                placeholder={t("expenses_loan_due_none")}
                onChange={(due) => onDraft({ ...draft, due })}
              />
            </div>
            <AnimatePresence initial={false}>
              {draft.due !== null && <ClearDue label={t("expenses_goal_due_remove")} onClear={() => onDraft({ ...draft, due: null })} />}
            </AnimatePresence>
          </div>
        </InsetGroup>
        <div className="px-4">
          <CapsuleSegmentedControl<Source>
            role="radio"
            options={[
              { value: "manual", label: t("expenses_goal_source_manual") },
              { value: "account", label: t("expenses_goal_source_account") },
            ]}
            selected={draft.linked ? "account" : "manual"}
            onSelect={(source) => onDraft(goalDraftWithLinked(draft, source === "account", accounts))}
          />
        </div>
        {/* From an account: the account select opens under the toggle (spec §4.6). */}
        <AnimatedRow shown={draft.linked}>
          <InsetGroup>
            <AccountSelect
              label={t("expenses_goal_field_account")}
              empty={t("expenses_goal_no_accounts")}
              value={draft.accountId}
              options={linkable}
              onChange={(accountId) => onDraft({ ...draft, accountId })}
            />
          </InsetGroup>
        </AnimatedRow>
        {/* Manual: the contributions, which the server keeps but ignores while a link holds (spec §1.1). */}
        <AnimatedRow shown={!draft.linked}>
          <div className="flex flex-col gap-3">
            <span className="px-4 text-label-large text-label">{t("expenses_goal_contributions")}</span>
            <InsetGroup>
              {/* The group grows and shrinks as rows come and go (spec §4.6). */}
              <GlideHeight>
                <AnimatePresence initial={false} mode="popLayout">
                  {draft.contributions.map((c, i) => (
                    // Keyed by id, never by position: removing the first row must not hand its field state to the next.
                    <ContributionSlot
                      key={rowIds[i]}
                      contribution={c}
                      separator={i > 0}
                      today={today}
                      onChange={(next) => onDraft(withContribution(draft, i, next))}
                      onRemove={() => {
                        setRows({ ids: rowIds.filter((_, n) => n !== i), next: rows.next });
                        onDraft(withoutContribution(draft, i));
                      }}
                    />
                  ))}
                </AnimatePresence>
                <InsetRow title={`${PLUS} ${t("expenses_goal_put_in")}`} onClick={() => addRow(false)} separator={draft.contributions.length > 0} />
                <InsetRow title={`${MINUS} ${t("expenses_goal_take_out")}`} onClick={() => addRow(true)} separator />
              </GlideHeight>
            </InsetGroup>
          </div>
        </AnimatedRow>
        {/* No gap here: each reason brings its own, so it opens and closes with it. */}
        <div className="flex flex-col">
          {/* Why Save is off (spec §4.3), above it. */}
          <AnimatedRow shown={goalDraftOverdrawn(draft)} className="px-4">
            <span className="block text-body-medium text-red">{t("expenses_goal_overdrawn_reason")}</span>
          </AnimatedRow>
          <AnimatedRow shown={error !== null} className="px-4 pt-3">
            {error && <InlineError text={resolve(translator, error)} />}
          </AnimatedRow>
        </div>
        <div className="flex items-center px-4">
          {onDelete && (
            <button type="button" onClick={() => setConfirming(true)} className="-ms-3 min-h-12 rounded-full px-3 text-label-large text-red">
              {t("expenses_goal_delete")}
            </button>
          )}
          <span className="flex-1" />
          {/* A 40px pill inside a 48px target; its enabled state fades (spec §4.6). */}
          <button type="button" onClick={onSave} disabled={!goalDraftValid(draft)} className="group flex min-h-12 items-center">
            <span className="flex h-10 items-center rounded-full bg-tint px-5 text-label-large text-grouped transition-opacity duration-200 group-disabled:opacity-38">
              {t("expenses_save")}
            </span>
          </button>
        </div>
      </div>
      <ConfirmDialog
        open={confirming}
        title={t("expenses_goal_delete_title", deleteName)}
        body={t("expenses_goal_delete_body")}
        confirmLabel={t("expenses_delete")}
        cancelLabel={t("expenses_cancel")}
        destructive
        onConfirm={() => {
          setConfirming(false);
          onDelete?.();
        }}
        onCancel={() => setConfirming(false)}
      />
    </EditorSheet>
  );
}

/**
 * The linked account (GoalSheet.kt AccountField): a native select over the asset accounts in the goal's currency,
 * drawn as CurrencySelect is. With none, the row says so and cannot open.
 */
function AccountSelect({ label, empty, value, options, onChange }: {
  label: string;
  empty: string;
  value: string | null;
  options: readonly AccountOut[];
  onChange(id: string): void;
}) {
  const shown = options.find((a) => a.id === value)?.name ?? (options.length === 0 ? empty : "");
  return (
    <div className="relative flex min-h-12 items-center px-4 py-2">
      <div aria-hidden className="flex min-w-0 flex-1 flex-col">
        <span className="text-body-small text-label2">{label}</span>
        <span className={`truncate text-body-large ${options.length === 0 ? "text-label2" : "text-label"}`}>{shown}</span>
      </div>
      <Icon name="superin_ic_expand_more" className="shrink-0 text-label2" />
      <select
        value={value ?? ""}
        aria-label={label}
        disabled={options.length === 0}
        onChange={(e) => onChange(e.target.value)}
        className="absolute inset-0 size-full appearance-none text-base opacity-0"
      >
        {options.map((a) => (
          <option key={a.id} value={a.id}>{a.name}</option>
        ))}
      </select>
    </div>
  );
}

/**
 * One contribution, easing in when added and out when removed (GoalSheet.kt ContributionSlot, spec §4.6), as
 * LoanSheet.tsx's RepaymentSlot. A row on its way out is neither read nor tappable. `ref` is popLayout's.
 */
function ContributionSlot({ contribution, separator, today, onChange, onRemove, ref }: {
  contribution: ContributionDraft;
  separator: boolean;
  today: string;
  onChange(c: ContributionDraft): void;
  onRemove(): void;
  ref?: Ref<HTMLDivElement>;
}) {
  const { t, locale } = useT();
  const present = useIsPresent();
  const sign = contribution.out ? MINUS : PLUS;
  return (
    <motion.div
      ref={ref}
      {...itemMotion}
      aria-hidden={present ? undefined : true}
      inert={!present}
      style={present ? undefined : { pointerEvents: "none" }}
      className="relative"
    >
      <div className="relative flex items-center">
        {separator && <Separator />}
        <div className="min-w-0 flex-1">
          {/* The sign the button gave the row (deviation 13) leads the label, as the Kotlin field's prefix. */}
          <InsetTextField
            label={`${sign} ${t("expenses_field_amount")}`}
            value={contribution.amount}
            onChange={(amount) => onChange({ ...contribution, amount })}
            shown={(text) => groupAmount(text, locale)}
            inputMode="decimal"
            enterKeyHint="done"
          />
        </div>
        <span className="relative flex min-h-12 shrink-0 items-center px-2 text-body-large text-tint">
          <span aria-hidden>{formatDate(contribution.date, locale)}</span>
          {/* Money already moved: never a future day (spec §1.1). */}
          <input
            type="date"
            value={contribution.date}
            max={today}
            aria-label={t("expenses_field_date")}
            onChange={(e) => {
              const v = e.target.value;
              if (v) onChange({ ...contribution, date: v > today ? today : v });
            }}
            className={NATIVE}
          />
        </span>
        <button
          type="button"
          onClick={onRemove}
          aria-label={t("expenses_goal_contribution_remove")}
          className="grid size-12 shrink-0 place-items-center text-label2"
        >
          <Icon name="superin_ic_close" size={20} />
        </button>
      </div>
    </motion.div>
  );
}
```

`InsetTextField` has no prefix slot, so the sign leads the label. The Android sheet uses `TextField`'s `prefix`; the two say the same.

- [ ] **Step 6: `web/src/apps/expenses/GoalChatCard.tsx` and the dispatch**

```tsx
"use client";
import { useId } from "react";
import { useT } from "@/platform/i18n";
import { ActionCard, CardAction } from "@/platform/ui/ActionCard";
import { GoalBar } from "./FundsView";
import { EXPENSES_ACCENT, formatMoney, GOAL_GLYPH, goalCardFill, type GoalCard } from "./expensesLogic";

const ICON = { kind: "glyph", name: "expenses_ic_app" } as const;

/**
 * A fund after a chat write (ExpensesChatCard.kt GoalChatCard, spec §5.2): its emoji and name, "X / Y" and a bar. Open
 * lands on the Funds view with the fund's sheet open. Nothing on it writes, so it has no controller.
 */
export function GoalChatCard({ card, onOpen }: { card: GoalCard; onOpen: (() => void) | null }) {
  const { t, locale } = useT();
  const titleId = useId();
  return (
    <ActionCard
      icon={ICON}
      accent={EXPENSES_ACCENT}
      appName={t("expenses_title")}
      event={t(card.event === "goal_added" ? "expenses_card_goal_added" : "expenses_card_goal_created")}
      onClick={onOpen}
      actions={onOpen && <CardAction label={t("expenses_card_open_funds")} onClick={onOpen} describedBy={titleId} />}
    >
      <span id={titleId} className="text-title-medium text-label">{`${card.emoji ?? GOAL_GLYPH} ${card.name}`}</span>
      <span className="text-body-large text-label">
        {t("expenses_goal_progress", formatMoney(card.progress, card.currency, locale), formatMoney(card.target, card.currency, locale))}
      </span>
      <GoalBar fraction={goalCardFill(card)} />
    </ActionCard>
  );
}
```

In `web/src/apps/expenses/ExpensesChatCard.tsx`, add `goalCardOf` to the `./expensesLogic` import and `import { GoalChatCard } from "./GoalChatCard";`, then after the loan line of `ExpensesChatCard`:

```tsx
  const goal = goalCardOf(card);
  if (goal !== null) return <GoalChatCard card={goal} onOpen={onOpen} />;
```

and extend its KDoc's list: "…the loan card for a well-formed lend or repay, the goal card for a well-formed goal_create or goal_add, else the default one."

- [ ] **Step 7: `web/src/apps/expenses/ExpensesScreen.tsx` — the route and the screen**

Imports: add `import { FundsController } from "./FundsController";`, `import { fundsItems } from "./FundsView";`, `import { GoalSheet } from "./GoalSheet";`; add `type GoalOut` to the `./expensesApi` import; add `fundsTargetOf, goalDraftNew, goalDraftOf, goalDraftToInput, goalDraftValid, goalDraftWithTet, type GoalDraft` to the `./expensesLogic` import.

After `sameLoanDraft`:

```tsx
/** The goal sheet's target while adding (ExpensesScreen.kt NEW_GOAL), as NEW_EXPENSE. */
const NEW_GOAL = "";

/**
 * The goal sheet (ExpensesScreen.kt's `goalFor`, `goalSeed`, `goalDraft` and `goalAttempted`): which goal (NEW_GOAL to
 * add), the fields it opened with, what has been typed since, and whether Save or Delete was tried in it. Closing keeps
 * it with `open` false, so the sheet slides out still showing its fields.
 */
export type GoalEditor = { target: string; seed: GoalDraft; draft: GoalDraft; attempted: boolean; open: boolean };

// A draft is plain data: two are the same when every field is.
const sameGoalDraft = (a: GoalDraft, b: GoalDraft) => JSON.stringify(a) === JSON.stringify(b);
```

In `ExpensesRoute`, replace the target and view lines:

```tsx
  const [target] = useState(() => assetsTargetOf(params));
  // A goal card or a funds link opens on Funds (spec §4.4), held as Assets' target is.
  const [fundsTarget] = useState(() => fundsTargetOf(params));
  const [view, setView] = useState<ExpensesView>(target ? "assets" : fundsTarget ? "funds" : "spending");
```

After the Assets view's `useEffect(…, [view])`:

```tsx
  // The Funds view (FundsViewModel): its own controller. Each time it shows it opens, which reloads quietly over the
  // standing list (deviation 11).
  const f = usePluginController(() => new FundsController(createExpensesApi(platform.http)));
  const funds = useControllerState(f);
  const fundsData = funds.kind === "data" ? funds : null;
  useEffect(() => {
    if (view === "funds") f.open();
  }, [view, f]);
```

After the loan sheet's state (`const [doneOpen, …]`):

```tsx
  // The goal sheet, as the loan sheet: closed with `open` false so it slides out still showing its fields.
  const [goalEditor, setGoalEditor] = useState<GoalEditor | null>(null);
  const goalOpen = goalEditor?.open === true;
  const goalAttempted = goalOpen && goalEditor.attempted;
  // One a render closes (another sheet opening, its goal gone) forgets its attempt's failure here.
  const goalAttemptedNow = useRef(false);
  useEffect(() => {
    if (!goalOpen && goalAttemptedNow.current) f.errorShown();
  }, [goalOpen, f]);
  useEffect(() => {
    goalAttemptedNow.current = goalAttempted;
  }, [goalAttempted]);
  // Whether "Reached (N)" shows the reached funds; collapsed until the user opens it (spec §4.2).
  const [reachedOpen, setReachedOpen] = useState(false);
```

Sheets never stack: add `setGoalEditor((x) => x && { ...x, open: false });` to `openAccountSheet` and `openLoanSheet` (beside their `setLoanEditor` / `setAccountEditor` lines); add `if (goalOpen) closeGoal(goalAttempted);` to `openBudgetEditor` after `if (loanOpen) closeLoan(loanAttempted);`; and add `if (goalOpen) setGoalEditor({ ...goalEditor, open: false });` to the `arrived` and `budgetArrived` blocks after their `if (loanOpen) …` lines. A card's account or loan arrives through `openAccountSheet` / `openLoanSheet`, which now close the goal sheet themselves.

After `closeLoan`:

```tsx
  /**
   * `goal`'s sheet, or a new goal's, which `start` may fill (the empty state's Tết). A goal the loaded view no longer
   * holds opens nothing: a row animating out keeps its old tap, as AssetsController.repayLoan guards its Repaid. Only
   * state is set here, so a render may call it.
   */
  function openGoalSheet(goal: GoalOut | null, start: GoalDraft | null = null) {
    if (goal !== null && !fundsData?.value.goals.some((g) => g.id === goal.id)) return;
    setEditor((e) => e && { ...e, open: false });
    setManaging(false);
    setCategoryAttempted(false);
    setBudgetEditor((b) => b && { ...b, open: false });
    setAccountEditor((x) => x && { ...x, open: false });
    setLoanEditor((x) => x && { ...x, open: false });
    const seed = goal ? goalDraftOf(goal) : newGoal();
    // The empty state's Tết button opens a clean sheet: its fill is the seed, so dismissing asks nothing.
    setGoalEditor({ target: goal?.id ?? NEW_GOAL, seed: start ?? seed, draft: start ?? seed, attempted: false, open: true });
  }
  // A new goal's currency: the funds' own first, else the Spending view's, else the locale's.
  function newGoal(): GoalDraft {
    return goalDraftNew(newAccountCurrency(fundsData?.value.goals[0]?.currency ?? null, data?.value.selectedCurrency ?? null, locale));
  }
  const closeGoal = (attempted: boolean) => {
    if (attempted) f.errorShown();
    setGoalEditor((x) => x && { ...x, open: false });
  };
```

After the loan's pending and gone blocks:

```tsx
  // The same for a goal (spec §4.4): a card's or a link's opens once the view has loaded; one gone since is ignored, and
  // a reload that drops the open one closes its sheet.
  const [pendingGoal, setPendingGoal] = useState<string | null>(fundsTarget?.goal ?? null);
  if (pendingGoal !== null && fundsData) {
    setPendingGoal(null);
    const found = fundsData.value.goals.find((g) => g.id === pendingGoal);
    if (found) openGoalSheet(found);
  }
  if (goalOpen && goalEditor.target !== NEW_GOAL && fundsData && !fundsData.value.goals.some((g) => g.id === goalEditor.target)) {
    setGoalEditor({ ...goalEditor, open: false });
  }
```

After the Assets `useErrorSnackbar`:

```tsx
  // The Funds view's failures share it too; one the goal sheet tried shows inside the sheet instead.
  useErrorSnackbar({
    error: goalAttempted ? undefined : fundsData?.error,
    reloadFailed: fundsData?.reloadFailed === true,
    onRetry: () => f.refresh(),
    onErrorShown: () => f.errorShown(),
  });
```

After `repay`:

```tsx
  // The whole goal (deviation 4); closed only once the write landed. Nothing that would be sent changed: no request.
  const saveGoal = () => {
    if (!goalEditor) return;
    const { target: id, draft, seed } = goalEditor;
    setGoalEditor({ ...goalEditor, attempted: true });
    if (!goalDraftValid(draft)) return;
    const input = goalDraftToInput(draft);
    if (id === NEW_GOAL) f.createGoal(input, () => closeGoal(true));
    else if (goalDraftValid(seed) && JSON.stringify(input) === JSON.stringify(goalDraftToInput(seed))) closeGoal(true);
    else f.saveGoal(id, input, () => closeGoal(true));
  };
  // The sheet closes once DELETE succeeds; Undo restores exactly what DELETE returned, contributions included.
  const removeGoal = (id: string) => {
    setGoalEditor((x) => x && { ...x, attempted: true });
    f.deleteGoal(id, (deleted) => {
      closeGoal(true);
      snackbar.show({ text: t("expenses_goal_deleted"), action: { label: t("expenses_undo"), onClick: () => f.restoreGoal(deleted) }, long: true });
    });
  };
  // Hidden after the Tết table's last date (deviation 14).
  const tetStart = goalDraftWithTet(newGoal(), t("expenses_goal_tet"), today);
```

Pass the new props to `<ExpensesScreen …>`, after `onDismissLoan`:

```tsx
      funds={funds}
      fundsRefreshing={fundsData?.refreshing === true}
      onRefreshFunds={() => f.refresh()}
      reachedOpen={reachedOpen}
      onToggleReached={() => setReachedOpen((r) => !r)}
      onOpenGoal={(goal) => openGoalSheet(goal)}
      onAddTet={tetStart && (() => openGoalSheet(null, tetStart))}
      goalEditor={goalEditor}
      onGoalDraft={(draft) => setGoalEditor((x) => x && { ...x, draft })}
      onSaveGoal={saveGoal}
      onDeleteGoal={removeGoal}
      onDismissGoal={() => closeGoal(goalAttempted)}
```

In `ExpensesScreen`, add the parameters (destructured after `onDismissLoan`) and their types:

```tsx
  funds: ScreenState<GoalsOut>;
  fundsRefreshing: boolean;
  onRefreshFunds(): void;
  reachedOpen: boolean;
  onToggleReached(): void;
  onOpenGoal(goal: GoalOut | null): void;
  onAddTet: (() => void) | null;
  goalEditor: GoalEditor | null;
  onGoalDraft(draft: GoalDraft): void;
  onSaveGoal(): void;
  onDeleteGoal(id: string): void;
  onDismissGoal(): void;
```

with `type GoalsOut` added to the `./expensesApi` import, and to its KDoc:

```tsx
 * @param funds the Funds view's state, from its own controller.
 * @param reachedOpen whether "Reached (N)" shows the reached funds; `onToggleReached` opens and closes it.
 * @param onOpenGoal a goal to edit, or null for a new one.
 * @param onAddTet the empty state's "🧧 Tết"; null after the table's last date.
 * @param goalEditor the goal sheet's state; null until the first open.
```

In its body, after `const assetsData = …`, replace `const spending = view === "spending";` with:

```tsx
  const fundsData = funds.kind === "data" ? funds : null;
```

Replace the accessory's `FadeSwap` child:

```tsx
            <FadeSwap key={view}>
              {view === "spending" ? (
                <AccessoryButton icon="superin_ic_add_circle" label={t("expenses_add")} onClick={() => onOpen(null)} disabled={!data} />
              ) : view === "assets" ? (
                <AccessoryButton
                  icon="superin_ic_add_circle"
                  label={t("expenses_account_add")}
                  onClick={() => onOpenAccount(null)}
                  disabled={!assetsData}
                />
              ) : (
                <AccessoryButton icon="superin_ic_add_circle" label={t("expenses_goal_new")} onClick={() => onOpenGoal(null)} disabled={!fundsData} />
              )}
            </FadeSwap>
```

Replace the `PullToRefresh` props and the items:

```tsx
      <PullToRefresh
        refreshing={view === "spending" ? refreshing : view === "assets" ? assetsRefreshing : fundsRefreshing}
        onRefresh={view === "spending" ? onRefresh : view === "assets" ? onRefreshAssets : onRefreshFunds}
        className="flex-1"
      >
```

```tsx
            {view === "spending"
              ? spendingItems({
                state, today, translator, onRetry: onRefresh, onPreviousMonth, onNextMonth, onSelectCurrency, onOpen, onManage,
                onOpenBudget,
              })
              : view === "assets"
                ? assetsItems({
                  state: assets, t, today, doneOpen, onRetry: onRefreshAssets, onSelectCurrency: onSelectAssetsCurrency, onOpenAccount,
                  onAdd: (kind) => onOpenAccount(null, kind), onToggleDone, onOpenLoan, onRepay, onAddLoan: () => onOpenLoan(null),
                })
                : fundsItems({
                  state: funds, t, today, reachedOpen, onRetry: onRefreshFunds, onOpen: onOpenGoal, onAdd: () => onOpenGoal(null),
                  onAddTet, onToggleReached,
                })}
```

After the `LoanSheet` block:

```tsx
      {goalEditor && (
        <GoalSheet
          open={goalEditor.open}
          editing={goalEditor.target !== NEW_GOAL}
          draft={goalEditor.draft}
          dirty={!sameGoalDraft(goalEditor.draft, goalEditor.seed)}
          accounts={fundsData?.value.accounts ?? []}
          // The funds' currencies, then the Spending view's, as the loan sheet offers them.
          currencies={[...(fundsData?.value.goals.map((g) => g.currency) ?? []), ...(data ? currencies(data.value) : [])]}
          today={today}
          // Only once Save or Delete was tried in this sheet: before that, a standing error is a refresh's.
          error={goalEditor.attempted ? fundsData?.error ?? null : null}
          onDraft={onGoalDraft}
          onSave={onSaveGoal}
          onDelete={goalEditor.target !== NEW_GOAL ? () => onDeleteGoal(goalEditor.target) : null}
          deleteName={goalEditor.seed.name}
          onDismiss={onDismissGoal}
        />
      )}
```

Update the comment over the list: "One list for the three views, as the Store's All | Installed …".

- [ ] **Step 8: The parity exceptions**

In `tools/lint/parity_exceptions.txt`, delete the two lines Task 6 added that end "— ported to web in task 7 of the funds plan". Keep the Compose line for `the goal card shows the fund, what is saved of what, and Open opens it`.

- [ ] **Step 9: Run everything for this task**

Run: `cd web && npm run typecheck && npm run lint && npm test`. Expected: PASS, the loans and accounts tests included.
Run: `~/.local/bin/uv.exe run python tools/lint/check_parity.py`. Expected: clean. `GoalLogicTest.kt` is now paired through the `// GoalLogicTest.kt` comment, and all thirteen of its titles are ported; `ExpensesChatCardTest.kt` and `ExpensesAppEntryTest.kt` have their goal tests ported.
Run: `cd web && npm run build`. Expected: PASS (the Vercel build; catches a server/client boundary mistake that typecheck does not).
Run `cd web && npm run dev` against the local backend on :8000, open Expenses at 390×844, and check the Funds view, the goal sheet and a goal card render with no console error. Screens come in Task 8.

- [ ] **Step 10: Commit**

```bash
git add web/src/apps/expenses/expensesLogic.ts web/src/apps/expenses/expensesLogic.test.ts web/src/apps/expenses/FundsView.tsx web/src/apps/expenses/GoalSheet.tsx web/src/apps/expenses/GoalChatCard.tsx web/src/apps/expenses/ExpensesChatCard.tsx web/src/apps/expenses/ExpensesScreen.tsx web/src/apps/expenses/AssetsView.tsx web/src/apps/expenses/LoansView.tsx web/src/apps/expenses/LoanSheet.tsx tools/lint/parity_exceptions.txt
git diff --cached --stat
git commit -m "feat(expenses): the Funds view, the goal sheet and the goal card on the web

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 8: Gates, the Tết check, on device, the routing and language evals, the spec's plan-1 marks

**Files:**
- Modify: `docs/superpowers/specs/2026-10-22-expenses-funds-design.md` (the "(plan 1)" marks)
- Each fix that something here forces goes in that task's own file and test.

- [ ] **Step 1: Full local gate.** Close the emulator first: a full gate run with it open runs out of RAM. Run `bash tools/local/gate.sh all`.
  - The gate starts its own Mongo on :27019 only if that container is not already running. If a peer session holds :27019, wait for it.
  - Expected: backend, android and web all green, including `check_isolation`, `check_parity`, `check_composable_strings`, ktlint and `npm run build`.
  - Expected: no golden changes. The Roborazzi goldens cover `:platform-sdk` only, and this plan touches no platform component.
  - A plan-2-of-Phase-2 `ExpensesScreenTest` or web case may fail because the switch now has three segments and each is narrower. Fix it by finding the node by text or by scrolling to it. Never shift an offset or weaken the assertion.

- [ ] **Step 2: The Tết check (deviation 1).** The table must be Vietnam's, and `lunardate` cannot check it: it follows the Chinese calendar (UTC+8), which puts 2030's on 3 February. Check it two ways.
  1. Save Hồ Ngọc Đức's algorithm to the scratchpad as `amlich.py`, not into the repo:

```python
"""Ho Ngoc Duc's Vietnamese lunar calendar (amlich): the solar date of lunar 1/1 in a time zone."""

import math
from datetime import date, timedelta


def jd_from_date(dd, mm, yy):
    a = (14 - mm) // 12
    y = yy + 4800 - a
    m = mm + 12 * a - 3
    jd = dd + (153 * m + 2) // 5 + 365 * y + y // 4 - y // 100 + y // 400 - 32045
    if jd < 2299161:
        jd = dd + (153 * m + 2) // 5 + 365 * y + y // 4 - 32083
    return jd


def new_moon(k):
    T = k / 1236.85
    T2, T3 = T * T, T * T * T
    dr = math.pi / 180
    jd1 = 2415020.75933 + 29.53058868 * k + 0.0001178 * T2 - 0.000000155 * T3
    jd1 += 0.00033 * math.sin((166.56 + 132.87 * T - 0.009173 * T2) * dr)
    M = 359.2242 + 29.10535608 * k - 0.0000333 * T2 - 0.00000347 * T3
    Mpr = 306.0253 + 385.81691806 * k + 0.0107306 * T2 + 0.00001236 * T3
    F = 21.2964 + 390.67050646 * k - 0.0016528 * T2 - 0.00000239 * T3
    c1 = (0.1734 - 0.000393 * T) * math.sin(M * dr) + 0.0021 * math.sin(2 * dr * M)
    c1 = c1 - 0.4068 * math.sin(Mpr * dr) + 0.0161 * math.sin(dr * 2 * Mpr)
    c1 = c1 - 0.0004 * math.sin(dr * 3 * Mpr)
    c1 = c1 + 0.0104 * math.sin(dr * 2 * F) - 0.0051 * math.sin(dr * (M + Mpr))
    c1 = c1 - 0.0074 * math.sin(dr * (M - Mpr)) + 0.0004 * math.sin(dr * (2 * F + M))
    c1 = c1 - 0.0004 * math.sin(dr * (2 * F - M)) - 0.0006 * math.sin(dr * (2 * F + Mpr))
    c1 = c1 + 0.0010 * math.sin(dr * (2 * F - Mpr)) + 0.0005 * math.sin(dr * (2 * Mpr + M))
    if T < -11:
        deltat = 0.001 + 0.000839 * T + 0.0002261 * T2 - 0.00000845 * T3 - 0.000000081 * T * T3
    else:
        deltat = -0.000278 + 0.000265 * T + 0.000262 * T2
    return jd1 + c1 - deltat


def new_moon_day(k, tz):
    return int(math.floor(new_moon(k) + 0.5 + tz / 24))


def sun_longitude(jdn):
    T = (jdn - 2451545.0) / 36525
    T2 = T * T
    dr = math.pi / 180
    M = 357.52910 + 35999.05030 * T - 0.0001559 * T2 - 0.00000048 * T * T2
    L0 = 280.46645 + 36000.76983 * T + 0.0003032 * T2
    DL = (1.914600 - 0.004817 * T - 0.000014 * T2) * math.sin(dr * M)
    DL += (0.019993 - 0.000101 * T) * math.sin(dr * 2 * M) + 0.000290 * math.sin(dr * 3 * M)
    L = (L0 + DL) * dr
    return L - math.pi * 2 * math.floor(L / (math.pi * 2))


def sun_long_day(day, tz):
    return int(math.floor(sun_longitude(day - 0.5 - tz / 24) / math.pi * 6))


def lunar_month_11(yy, tz):
    off = jd_from_date(31, 12, yy) - 2415021
    k = int(math.floor(off / 29.530588853))
    nm = new_moon_day(k, tz)
    if sun_long_day(nm, tz) >= 9:
        nm = new_moon_day(k - 1, tz)
    return nm


def leap_month_offset(a11, tz):
    k = int(math.floor((a11 - 2415021.076998695) / 29.530588853 + 0.5))
    i = 1
    arc = sun_long_day(new_moon_day(k + i, tz), tz)
    while True:
        last = arc
        i += 1
        arc = sun_long_day(new_moon_day(k + i, tz), tz)
        if not (arc != last and i < 14):
            break
    return i - 1


def tet(yy, tz):
    a11 = lunar_month_11(yy - 1, tz)
    b11 = lunar_month_11(yy, tz)
    k = int(math.floor(0.5 + (a11 - 2415021.076998695) / 29.530588853))
    off = 2
    if b11 - a11 > 365 and leap_month_offset(a11, tz) <= 2:
        off += 1
    return date(1858, 11, 17) + timedelta(days=new_moon_day(k + off, tz) - 2400001)


if __name__ == "__main__":
    for y in range(2027, 2037):
        print(y, tet(y, 7).isoformat(), "China:", tet(y, 8).isoformat())
```

  Run it by its absolute path in the session scratchpad, as one plain command: `~/.local/bin/uv.exe run --no-project python -I C:/path/to/scratchpad/amlich.py` (the guard refuses a `$VAR` path). Expected: the UTC+7 column is exactly `TET_DAYS` in `GoalLogic.kt` and `expensesLogic.ts`, and the China column differs only in 2030 (`2030-02-03`).
  2. Read the Vietnamese Wikipedia article "Tết Nguyên Đán" (its table of dates by year) or `lichvannien365.com` for 2027–2036, and confirm the ten dates, 2030-02-02 in particular. A disagreement stops the plan: report it rather than change the table.

- [ ] **Step 3: On device.**
  - **Setup:**
    - Boot the headless emulator: `emulator -avd Pixel_4 -no-window -no-snapshot -no-boot-anim -gpu swiftshader_indirect`.
    - Start the backend on :8000 against the private Mongo :27024 (`SUPERIN_MONGODB_URI=mongodb://localhost:27024`, `SUPERIN_MONGO_DB=superin_device`).
    - Run `adb reverse tcp:8000 tcp:8000`.
    - Build `:app:assembleDebug -PserverBaseUrl=http://localhost:8000` with the JVM option from Global Constraints, and install with `adb install -r`, uninstalling a Play build first.
    - Sign in. Grant the user premium in that DB's `entitlements` (`premium_until` in the future).
    - Check the host clock's skew first (memory note `host-clock-skew-emulator.md`): a pace and an overdue count read the device's today.
    - Type Vietnamese through the clipboard and paste: the Telex IME mangles `adb shell input text`.
  - **Walkthrough (EN):**
    1. Open Expenses. The switch reads "Spending | Assets | Funds", and the capsule glides between them with no page slide. Tap **Funds**: with no fund, the empty state offers "🧧 Tết" and "Another fund".
    2. Tap **🧧 Tết**: the sheet opens as "New fund" with the name "Tết", 🧧 and Due on 6 February 2027 already filled. Type the target 10000000 (VND). Tap **＋ Add**, type 3500000; tap **− Take out**, type 170000. Save. The row reads "Tết", "₫3,330,000 / ₫10,000,000", the bar grows from 0, and the line reads "Save ₫1,334,000 a month to make it by Feb 6".
    3. Open Tết again, tap **− Take out** and type 9999999: Save fades off and "More is taken out than was put in." opens above it. Remove that row: the reason closes and Save comes back. Close without saving.
    4. On **Assets**, add a VND savings account "VCB" with ₫12,000,000. Back on **Funds**, add "Rainy day" via "＋ New fund", target 50000000, no due date, **From an account** → VCB. The row reads "24% there" and "Linked to VCB". Set VCB's balance to ₫60,000,000 on Assets, return to Funds: the row moves under "Reached (1)" (tap it: the chevron turns and the reached row slides in with a full bar and "Reached ✓").
    5. Add "Trip" with a due date two months ago, target 500, ＋ Add 100: its bar and line are red, "2 months overdue".
    6. Delete "Trip" from its sheet, confirming. The snackbar reads "Fund deleted" with Undo; Undo brings it back.
    7. In chat, send `de danh 500k vao quy tet` (pasted): the agent calls `expenses.goal_add`, and the goal card reads "Fund updated", "🧧 Tết", the new "X / ₫10,000,000" and a bar. Tap **Open**: Expenses opens on Funds with Tết's sheet. Then send `tao quy mua laptop 20 trieu` and check the "Fund created" card opens its sheet too.
    8. Repeat 1, 2, 4 and 7 on the web build (`cd web && npm run dev` against :8000) in a 390×844 viewport, and check a goal row that is fading out (delete one, tap it during the exit) opens nothing.
  - **Vietnamese pass.** Set the emulator language to Tiếng Việt, then repeat 1, 2, 4 and 5. Screenshot each of these:
    - the switch with "Chi tiêu | Tài sản | Quỹ";
    - the rows with "Để dành 1.334.000 ₫/tháng là kịp 6 thg 2", "Đã được 24%", "Gắn với VCB", "Quá hạn 2 tháng" and "Đã đạt (1)";
    - the empty state with "Tạo quỹ đầu tiên", "🧧 Tết" and "Quỹ khác";
    - the goal sheet with "Tự ghi | Theo tài khoản", "＋ Nạp" and "− Rút";
    - the goal card.

    Do the same once on the web with the browser language set to vi.
  - Save every screenshot to `.superpowers/screens/funds/plan1-*.png` (`plan1-en-*`, `plan1-vi-*`, `plan1-web-*`) and list their paths for the owner.

- [ ] **Step 4: The routing eval, frugally (owner rule).** Run only the four new cases, once: `PYTHONIOENCODING=utf-8 ~/.local/bin/uv.exe run python -m tools.evals.tool_routing --runs 1 --only vi-fund/de-danh vi-fund/rut vi-fund/bao-nhieu vi-fund/tao --mongo mongodb://localhost:27024`.
  - Expected: all four pass.
  - If a fund case logs an expense, or a balance case calls `expenses.goal_add`, a description needs another unaccented example. Fix `expenses.log`'s `_NOT_A_FUND` text or the `goal_*` descriptions, not the eval, then rerun the failing case alone with `--runs 1 --only <case>`.
  - Never `--runs 5`.

- [ ] **Step 5: The language eval, once.** Tool descriptions changed, so rerun it: `PYTHONIOENCODING=utf-8 ~/.local/bin/uv.exe run python -m tools.evals.language_drift --runs 1 --mongo mongodb://localhost:27024`. Expected: every case passes, as on master before this plan.

- [ ] **Step 6: What must not have changed.**
  - `git diff master -- apps/expenses/service/triggers.py` shows nothing: `LIVE_PUSH_TYPES` is untouched, and there is no new push type.
  - `git diff master -- apps/expenses/service | grep -n CUSTOM_CATEGORIES` prints nothing.
  - `server/legal/privacy.html` names the funds (Task 2), and `expenses_data_assets` names them in both languages (Task 4).

- [ ] **Step 7: Mark the spec's plan-1 deviations.** In `docs/superpowers/specs/2026-10-22-expenses-funds-design.md`, at each place Global Constraints' deviations 1–18 touch, add the ruling with "(plan 1)" after it, in the spec's own voice. At minimum:
  - §4.3's Tết table: 2030 is `2030-02-02` (plan 1), with the UTC+7 reason in one line.
  - §2: `per_month` rounds up to a whole unit, `ratio` floors to 4 places (plan 1).
  - §3: the sheet saves contributions with PUT, and `/add` is chat's in plan 1; a write's `GoalOut` is dated by the server's UTC day; a restore drops a dead link (plan 1).
  - §1.1: linked means resolved; an unresolved link opens as Manual and "Không có" is the due row's word (plan 1).
  - §4.2: the row details of deviation 12, the empty state's two buttons of deviation 14, and the quiet reload on show (plan 1).
  - §5.1: name matching ignores "quỹ" and "fund", `goal_create`'s account is matched among assets and gives the currency, and tool answers are compact (plan 1).
  - §6: the `dataUse` wording (plan 1).

- [ ] **Step 8: Commit.** Commit any gate fixes with explicit paths first, each with its own test. Then:

```bash
git add docs/superpowers/specs/2026-10-22-expenses-funds-design.md
git diff --cached --stat
git commit -m "docs(expenses): mark the funds spec's plan-1 rulings

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

  Then hand back to the controller. The controller merges and deploys the server; the deploy carries the privacy page. No tag, no Play upload, and no push type turned on: those are the owner's decisions.
