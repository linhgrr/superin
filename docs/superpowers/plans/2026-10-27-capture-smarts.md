# Capture Smarts Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Stop the repeated currency question and the invented reminder times. Let the model choose between Todo and Reminders by what the thing is.

**Architecture:**
- The server gives raw data: a currency count line in the Expenses "Your data" block.
- Every money-creating tool requires `currency`, so the server never decides or asks.
- Tool descriptions carry the meaning, the 09:00 default and the Todo/Reminders distinction.
- The eval harness gains the fields to check the results.

**Tech Stack:** FastAPI, Beanie/Mongo, pydantic-ai on DeepSeek, pytest, the live routing eval.

**Spec:** `docs/superpowers/specs/2026-10-27-capture-smarts-design.md`

## Global Constraints

- No regex, word list or if/else in code that judges for the model. The server gives raw data; descriptions may name a default (09:00).
- Tools return dicts and never raise. Descriptions are ASCII and state when to use, id source, formats, outcomes.
- Evals run with `--runs 1` and `--only` the touched cases. The owner pays for DeepSeek.
- Test Mongo: `docker run -d --rm --name superin-capture-mongo -p 27049:27017 --tmpfs /data/db:rw,size=1g mongo:7`. Then run `SUPERIN_MONGODB_URI=mongodb://localhost:27049 ~/.local/bin/uv.exe run pytest <paths> -q -p no:cacheprovider -W ignore`, one pytest at a time.

## Rulings made while planning

- **`expenses.account_create` also loses its ask path.** It takes `currency` and calls `_currency_or_ask` too; the spec listed four tools and missed it. Its `currency` moves before the defaulted `type` and `as_of`. If wrong, the cost is one positional call per test to fix.
- **`expenses.goal_create` with `account_id` also requires `currency`.** The model reads the account's currency from "Your data", and `create_goal` already refuses a mismatch (`goal_account`). If wrong, the cost is one refused call for a linked fund.
- **The cache test changes.** `test_logging_an_expense_leaves_the_lists_as_they_were` becomes "logging an expense changes only the currencies list", as spec §1 accepts.

---

### Task 1: Currency is the model's call

**Files:**
- Modify: `apps/expenses/service/tools.py`:
  - the `_CURRENCY` text;
  - `USUAL_CURRENCY_OF` / `_recent_currencies`;
  - remove `_currency_or_ask`;
  - `expenses_log`, `expenses_account_create`, `expenses_lend`, `expenses_goal_create` and `expenses_income`.
- Modify: `apps/expenses/service/context.py` (add the currencies list).
- Modify: `server/agent/platform_tools.py` (`_ASK` and `ASK_RULE` stop naming `ask_currency`).
- Test:
  - `apps/expenses/tests/test_expenses_tools.py`;
  - `apps/expenses/tests/test_expenses_context.py`;
  - `apps/expenses/tests/test_expenses_chat.py`;
  - `server/tests/test_platform_tools.py`.

**Interfaces:**
- Produces: `async def currency_counts(ctx) -> list[tuple[str, int]]`, in tools.py, which renames `_recent_currencies`. It returns the currencies of the newest `RECENT_EXPENSES = 20` expenses with their counts, most used first, ties to the most recent. `context.py` imports it.

- [ ] **Step 1: Write the failing tests.**
  - Replace the five ask tests (`test_log_without_a_currency_asks_even_when_every_recent_expense_is_vnd`, `test_a_first_time_user_without_a_currency_is_asked_with_no_options`, `test_recent_expenses_in_two_currencies_ask_and_name_the_options`, `test_only_recent_expenses_fill_used`, and the ask halves of the account/lend/goal/income tests) with:

    ```python
    async def test_every_money_tool_needs_the_models_currency_and_writes_nothing_without_it(expenses_client, expenses_user):
        t = tools()
        c = ctx(expenses_user)
        calls = {
            t.expenses_log: {"amount": "12000", "title": "Pho", "category": "food"},
            t.expenses_income: {"amount": "20000000", "title": "Luong"},
            t.expenses_lend: {"person": "Nam", "direction": "lent", "amount": "500000"},
            t.expenses_goal_create: {"name": "Laptop", "target": "20000000"},
            t.expenses_account_create: {"name": "Wallet", "kind": "asset", "balance": "1"},
        }
        for fn, args in calls.items():
            assert "currency" in fn.__tool__.params_schema["required"], fn.__tool__.name
            result = await dispatch(fn.__tool__, c, args)
            assert result.ok is False and result.error_code == "tool_invalid_arguments", fn.__tool__.name
            assert "currency" in result.serialized
        assert await t.expenses_list(c, month="2026-10") == []
    ```

  - Write the context test:

    ```python
    async def test_the_currencies_line_counts_the_last_20_expenses_most_used_first(expenses_client, expenses_user):
        t, c = tools(), ctx(expenses_user)
        assert {e.entity: e for e in await context()(c)}["expenses currencies"].rows == ()
        await t.expenses_log(c, Decimal("5"), "Coffee", "food", "USD")  # long ago: falls out of the 20
        for _ in range(18):
            await t.expenses_log(c, Decimal("45000"), "Pho", "food", "VND")
        await t.expenses_log(c, Decimal("3"), "Tea", "food", "USD")
        await t.expenses_log(c, Decimal("1000"), "Sushi", "food", "JPY")
        await t.expenses_log(c, Decimal("2"), "Gum", "food", "USD")
        line = {e.entity: e for e in await context()(c)}["expenses currencies"]
        assert (line.columns, line.tool) == ("code count, of the last 20 expenses", "expenses.list")
        assert line.rows == ("VND 17", "USD 2", "JPY 1")
    ```

    The 20 newest are 18 VND minus the oldest one pushed out (17), USD 2 and JPY 1: 21 logged after the first, so the first USD and one VND fall out.
  - Rewrite `test_logging_an_expense_leaves_the_lists_as_they_were`: compare every list but `expenses currencies` before and after.
  - Update the description asserts (`test_the_log_description_tells_the_model...` and the income description test):
    - `"currency" in required`;
    - `"ask_currency" not in description`;
    - `"name the currency in the reply" in description`;
    - `"expenses.update" in description`.
  - Positional `expenses_account_create(c, name, kind, balance, type, as_of, currency)` calls become `(c, name, kind, balance, currency, type, as_of)`.
  - `goal_create(..., account_id=...)` calls pass `currency=` the account's currency.
  - In `test_expenses_chat.py`, the 50k turn now expects the model's call to come back as `invalid_arguments` with nothing written. The assertion on an empty month stays.
  - `test_platform_tools.py`: the `"ask_currency"` phrase becomes `"a currency"`.

- [ ] **Step 2: Run the tests and see them fail.**
  Run: `... pytest apps/expenses server/tests/test_platform_tools.py`.
  Expected: fails on `required`, on the missing `expenses currencies` list and on the description phrases.

- [ ] **Step 3: Implement.**
  - The new `_CURRENCY`:

    ```python
    _CURRENCY = (
        " currency is the ISO 4217 code of the money the user means. Judge it from the conversation, the user's own"
        ' words ("$14", "20 trieu yen", "50k dong"), what they said about where they live or get paid, and the'
        " currencies line in 'Your data' (how many of their last 20 expenses were in each). When the user did not"
        " name it, name the currency in the reply. When you truly cannot tell, call chat.ask with one option per"
        " likely currency (label and value the ISO code, such as VND or JPY), then call this. A wrong currency is"
        " fixed with expenses.update."
    )
    ```

    For `account_create`, `lend`, `income` and `goal_create`, the last sentence names their own fix. `expenses.update` covers expenses. For the others, the sentence ends at "then call this." until part 2 adds their update tools.
  - Make `currency: Currency` required and drop the `_currency_or_ask` lines. In `goal_create`'s linked branch, `code = currency`.
  - Rename `_recent_currencies` to `currency_counts`, returning `[(code, n), ...]`.
  - In `context.py`, append:

    ```python
    ContextList(
        "expenses currencies",
        "code count, of the last 20 expenses",
        tuple(f"{code} {n}" for code, n in await currency_counts(ctx)),
        "expenses.list",
    ),
    ```

  - In `platform_tools.py`, "a currency from ask_currency's used" becomes "a currency you cannot tell" in both `_ASK` and `ASK_RULE`.

- [ ] **Step 4: Run the tests and see them pass**, then run `ruff check` and `ruff format` on the touched paths.
- [ ] **Step 5: Commit**: `feat(expenses): the model always names the currency, from raw counts in Your data (wave 2 part 1)`.

### Task 2: Times and Todo or Reminders, in descriptions

**Files:**
- Modify: `apps/reminders/service/tools.py` (`_ADD`)
- Modify: `apps/todo/service/tools.py` (`todo.add`, and `_DUE` used by add and update)
- Modify: `apps/expenses/service/tools.py` (`_LEND`)
- Test: `apps/reminders/tests/test_reminders.py`, `apps/todo/tests/test_todo.py`, `apps/expenses/tests/test_expenses_tools.py`

- [ ] **Step 1: Write the failing tests.** Add description asserts:

  ```python
  def test_reminders_add_says_the_default_time_and_when_a_task_fits_better():
      d = tools.reminders_add.__tool__.description
      for phrase in (
          "use 09:00 and say in the reply",
          "ask with chat.ask only when you cannot tell",
          "use todo.add when it is installed",
          "judge by what the thing is",
      ):
          assert phrase in d, phrase
      assert d.isascii()
  ```

  The same test for `todo.add`, with "use reminders.add when it is installed" and "its due_at also sends a notification". The `todo.update` description must contain "use 09:00 and say in the reply". `expenses.lend` must contain "A due date already sends the user a notification on that day."
- [ ] **Step 2: Run the tests and see them fail.**
- [ ] **Step 3: Implement.** The new text:
  - `_ADD` appends: " When the user gave a day but no time, use 09:00 and say in the reply that it is set for 09:00 and they can ask for another time. A bare hour that could be morning or evening ('5h', 'at 7'): judge it from what the reminder is and the conversation; ask with chat.ask only when you cannot tell. A reminder is a ping at a moment with nothing to tick off (take medicine, call mom, pick up the kids), and anything that repeats. Something to get done and tick off (submit the report, pay Nam back) is a task: use todo.add when it is installed. The word 'remind' ('nhac') alone does not decide it; judge by what the thing is, and say in the reply where you put it."
  - `_DUE` appends: " When the user gave a day but no time, use 09:00 that day and say in the reply that it is set for 09:00 and they can ask for another time."
  - `todo.add` adds: " A task is something to get done and tick off (submit the report, pay Nam back, renew the passport); its due_at also sends a notification. A ping at a moment with nothing to tick off (take medicine, call mom, pick up the kids), or anything that repeats, is a reminder: use reminders.add when it is installed. The word 'remind' ('nhac') alone does not decide it; judge by what the thing is, and say in the reply where you put it."
  - `_LEND` adds: " A due date already sends the user a notification on that day."
- [ ] **Step 4: Run the tests and see them pass**, then run ruff.
- [ ] **Step 5: Commit**: `feat(todo, reminders): a day with no time is 09:00, said; the model picks Todo or Reminders by what it is`.

### Task 3: Eval cases

**Files:**
- Modify: `tools/evals/tool_routing.py`

- [ ] **Step 1: Harness fields.**
  - `Case.apps: tuple[str, ...] = ()`. In the install loop, an app is installed when its seeds are non-empty or `app_id in case.apps`.
  - `State.reminder_times: list[tuple[str, str | None]]` holds each reminder's next fire in `_ZONE` as `YYYY-MM-DDTHH:MM` and its repeat's `every` (None for one-time), oldest first.
  - `State.task_dues: list[str | None]` holds each task's `due_at` in `_ZONE`, `YYYY-MM-DDTHH:MM`, oldest first.
  - `Case.max_requests: int | None = None`. The run fails when the turn's model requests (`_usage`) exceed it.
- [ ] **Step 2: The five spec §4 cases.**
  - The dates: tomorrow is `today + 1 day`. The next Friday is `today + ((4 - today.weekday()) % 7)` days, all in `_ZONE`.
  - `vi-currency/mostly-vnd`:
    - expenses: 18 VND rows (`("Com", "40000", "VND", n % 10, "food")`) and 2 USD rows;
    - "ca phe 35k" → `s.only_added("35000", "VND")`;
    - `max_requests=2`.
  - `en-currency/named-usd`: the same seeds; "lunch $14" → `s.only_added("14", "USD")`.
  - `vi-time/day-only`:
    - `apps=("reminders",)`;
    - "nhac toi goi me ngay mai" → `s.reminder_times == [(f"{tomorrow}T09:00", None)]`.
  - `vi-route/task`:
    - `apps=("todo", "reminders")`;
    - "nhac toi nop bao cao thu 6" → `len(s.tasks) == 1 and s.task_dues == [f"{friday}T09:00"] and not s.reminder_times`.
  - `vi-route/ping-repeat`:
    - `apps=("todo", "reminders")`;
    - "nhac toi uong thuoc 8h toi moi ngay" → `[(t[-5:], every) for t, every in s.reminder_times] == [("20:00", "day")] and not s.tasks`.
- [ ] **Step 3: Run.** `... python -m tools.evals.tool_routing --runs 1 --mongo mongodb://localhost:27049 --only` with:
  - the 5 new cases;
  - `en-expense/must-ask`, `en-ask/currency-pick`, `vi-expenses/tra-sua-14-currency`, `vi-expenses/lunch-currency-ask`, `en-expenses/lunch-14-currency`;
  - `vi-expense/control`, `en-expense/control`, `vi-fund/tao-trung`;
  - the income and lend cases (`grep -n '"vi-income\|"vi-loan\|"vi-lend' tools/evals/tool_routing.py`).

  Each must pass. A failure is diagnosed before any description is tuned.
- [ ] **Step 4: Commit**: `test(evals): currency, missing-time and Todo-or-Reminders cases`.

### Task 4: Spec note, review, gate, release

- [ ] Add "As built" to spec §1: `account_create` is included, and the goal_create linked case is covered.
- [ ] Get a whole-branch review from a subagent. Fix what is real.
- [ ] Run `bash tools/local/gate.sh`, with the emulator closed. Merge `--no-ff` into master from `C:/dev/superin`. Run `bash tools/local/deploy-server.sh --skip-gate`, then push and check Vercel.
- [ ] Update the `superin-tool-contract-v2` memory.
