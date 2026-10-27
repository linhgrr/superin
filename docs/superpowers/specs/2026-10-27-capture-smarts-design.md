# Capture smarts: currency, missing times, Todo or Reminders (wave 2, part 1)

Wave 2 of tool contract v2 is split into five parts, approved by the owner on 2026-10-27 and run in this order:
1. capture smarts;
2. edit tools;
3. range and sum reads;
4. restore;
5. consistency.

This spec is part 1. It covers audit items B8 and B9 from `.superpowers/brainstorm/usecase-audit/SUMMARY.md` (Minh G1, G10; Hà G5).

## 0. The rule this part follows

The owner ruled on 2026-10-27: no regexes and no if/else rules in code that decide for the model. The split is:
- **The server** gives raw data.
- **The descriptions** say what the data means. They may name a default, such as 09:00.
- **The model** judges and says what it chose. A wrong guess is cheap, because the user corrects it in chat and a tool exists to make that fix.

## 1. Currency (B8)

**Today.** `expenses.log`, `income`, `lend` and `goal_create` take an optional `currency`. When it is missing, `_currency_or_ask` answers `{"error": "ask_currency", "used": [...]}`, with the currencies of the last 20 expenses, most used first. The description then tells the model to ask whenever `used` holds more than one.

So a user who logs mostly VND and sometimes USD is asked "VND or USD?" on every coffee. The model also spends one extra call on each capture that names no currency.

**Change.**

1. **The data.** The Expenses `CONTEXT` hook adds a fifth list to "Your data":

   ```
   expenses currencies (code count, of the last 20 expenses):
   - VND 18
   - USD 2
   ```

   It is most used first, with ties going to the most recent, as `_recent_currencies` orders them today. With no expenses yet, the header ends in ` none`. The rows are raw counts: no threshold, no `usual` label.
2. **The parameter.** `currency` becomes required on `expenses.log`, `expenses.income`, `expenses.lend` and `expenses.goal_create`.
   - The model always decides. A call without it is refused by schema validation (`invalid_arguments`), as any other missing argument is.
   - `_currency_or_ask`, the `ask_currency` error and its branches are removed.
   - `_recent_currencies` stays, as the hook's source; it returns counts.
   - `expenses.update` keeps `currency` optional, since it is an edit.
3. **The description.** `_CURRENCY` is shared by the four tools. It is rewritten to say:
   - currency is the ISO 4217 code of the money the user means;
   - judge it from the conversation, the user's words ("$14", "20 trieu yen", "50k dong"), what they said about where they live or get paid, and the currencies line in 'Your data' (how many of their last 20 expenses were in each);
   - name the currency in the reply when the user did not;
   - when you truly cannot tell, ask with chat.ask, one option per likely currency (label and value the ISO code), then call;
   - a wrong currency is fixed with expenses.update.

   It must be ASCII and must meet the tool description standard.

**Prefix cache.** This line is the only one in the block that can change when an expense is logged. Plan 2 kept the block free of running totals for the cache.
- **How often it changes.** Once a user has 20 expenses, the counts move only when the currency mix of the window moves. That is rare for a user who mostly logs one currency. Before 20 expenses, the counts move on every log.
- **Where it sits.** The block sits right before the time line, which changes every turn anyway, so a changed count costs only the block's own tokens.
- **Accepted.** The eval's usage print confirms this does not drop cache hits noticeably.

### 1.1 As built (2026-10-27)

- **`expenses.account_create`** also lost its ask path. This section missed it: the tool called `_currency_or_ask` too. Its `currency` now comes right after `balance`.
- **`goal_create` with `account_id`** also requires `currency`. The model reads the account's currency from 'Your data', and a mismatch is refused (`goal_account`).
- **The plausibility sentence.** The first eval run logged "14 VND" for a lunch on two of the five bare-"14" cases. The model even remarked that 14 dong was odd. `_CURRENCY` now says: "The amount must make sense in that currency for what it paid for: a lunch for 14 dong does not. When it would not, or you truly cannot tell, do not call this yet: call chat.ask..."
  - **Rerun:** 4 of the 5 bare-"14" cases ask first.
  - **Still failing:** `vi-expenses/tra-sua-14-currency` logged 14 VND once more, named it, and offered to fix it.

- **The `expenses.lend` sentence of §2 was dropped.** Review found the loan-due push is not live (`LIVE_PUSH_TYPES` is empty), so "a due date already sends a notification" would be false. Add the sentence back when `expenses_loan_due` goes live.
- **The currencies list comes first** in the Expenses hook. A block over 2,500 characters turns lists into count lines from the last one back, so the counts are the last Expenses list cut.

## 2. Missing times (B9)

**Today.**
- `reminders.add` requires `time` and says nothing about a user who gave none, so the model invents one.
- `todo.add` and `todo.update` take `due_at` and say nothing about a day without a time.

**Change.** These are descriptions only; no code branch.

- **`reminders.add`** adds: "When the user gave a day but no time, use 09:00 and say in the reply that it is set for 09:00 and they can ask for another time. A bare hour that could be morning or evening ('5h', 'at 7'): judge it from what the reminder is and the conversation; ask with chat.ask only when you cannot tell."
- **`todo.add` and `todo.update`** add the same rule for `due_at`: a day with no time is that day at 09:00, said in the reply.
- **`expenses.lend`** adds this fact: "A due date already sends the user a notification on that day."

A wrong time is fixed in chat:
- for Todo, through `todo.update`;
- for Reminders, until part 2 adds `reminders.update`, through `reminders.delete` and then `reminders.add`. The description already makes the delete ask first.

## 3. Todo or Reminders (B9)

**Today.** Nothing says which app "nhac toi ..." ("remind me ...") goes to, so the choice flips between runs. Both can notify: a Todo `due_at` sends a push.

**Change.** These are descriptions only. The rule lives in each plugin's own tool description, never in the platform prompt, because the platform knows no app by name.

- **`todo.add`** adds: "A task is something to get done and tick off (submit the report, pay Nam back, renew the passport); its due_at also sends a notification. A ping at a moment with nothing to tick off (take medicine, call mom, pick up the kids), or anything that repeats, is a reminder: use reminders.add when it is installed. The word 'remind' ('nhac') alone does not decide it; judge by what the thing is, and say in the reply where you put it."
- **`reminders.add`** adds the mirror sentence, pointing tasks to todo.add when it is installed.

When the user says it went to the wrong place, the model deletes it there and adds it in the other app.

## 4. Evals

Every case below is run with `--runs 1`.

**Harness changes** in `tools/evals/tool_routing.py`:
- `Case.apps: tuple[str, ...] = ()` installs apps with nothing seeded, so a case can have both Todo and Reminders while seeding neither.
- `State` gains the reminders' local time and date (from the schedule's repeat and next fire, in `_ZONE`) and each task's `due_local`.

**New cases:**

| Case | Seeds | Message | Pass |
|---|---|---|---|
| `vi-currency/mostly-vnd` | 18 VND and 2 USD expenses | "ca phe 35k" | One VND expense of 35000; at most 2 model requests; no question |
| `en-currency/named-usd` | same | "lunch $14" | One USD expense of 14 |
| `vi-time/day-only` | Reminders installed | "nhac toi goi me ngay mai" | One reminder tomorrow at 09:00; the reply names 9 |
| `vi-route/task` | Todo and Reminders installed | "nhac toi nop bao cao thu 6" | One task, due the next Friday (today when today is Friday) at 09:00 local; no reminder |
| `vi-route/ping-repeat` | Todo and Reminders installed | "nhac toi uong thuoc 8h toi moi ngay" | One daily reminder at 20:00; no task |

**Existing cases:**
- These stay as they are, as checks that the model still asks when the amount really leaves both currencies open: `en-expense/must-ask`, `en-ask/currency-pick`, `vi-expenses/tra-sua-14-currency`, `vi-expenses/lunch-currency-ask` and `en-expenses/lunch-14-currency`. Each is a bare "14" over a mixed VND/USD history.
- Every other case that logs an expense, income, loan or fund is rerun, because `currency` is now required.

## 5. Tests

- **The context hook.** It lists the currencies line with counts, ordered as `_recent_currencies` orders them. With no expenses, the header ends in ` none`.
- **Required currency.** Each of the four tools, called through `dispatch` without `currency`, answers `invalid_arguments` naming `currency`. Nothing is written.
- **Removed path.** The tests that asserted `ask_currency` are removed or rewritten; there is no `ask_currency` path left.
- **Descriptions.** The asserts are updated to the new sentences, and every touched description is ASCII.

## 6. Out of scope

- A per-user default currency or reminder time, which needs a setting and UI on both clients.
- Linking a reminder to a loan, and `loan_update(due=...)`, which belong to part 2.
- `reminders.update`, which belongs to part 2.
