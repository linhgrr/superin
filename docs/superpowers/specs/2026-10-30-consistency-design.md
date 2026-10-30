# Consistency across apps (wave 2, part 5) — design

Status: the owner asked to go ahead without waiting ("làm luôn đi, đợi gì", 2026-10-30). Evals are skipped by the
owner's call (DeepSeek balance out), so every change here is a rename or a shape change the tests pin down.
Source: use-case audit §C and power-linh §3. The other §C items (recurring entries, transfers, FX, tags, reminder
timezone, non-daily habits) stay in the backlog.

A model that learned one app's tool should be right in the next one. Today it is not: the day something happened is
`spent_on`, `date`, `day` or `as_of`; deleting is `delete` or `remove`; a fund is a "fund" in every description but
`goal` in the tool names while `expenses.log` already takes `fund_id`; only Shopping deletes several things at once;
every list answers a different shape. Tool names and parameters are model-facing only; REST routes, REST bodies and
the cards stay as they are.

## 1. One name for the day: `day`

Every tool parameter naming the day something happened or is set for becomes `day` (YYYY-MM-DD, user's local date).

| Tool | Today | After |
|---|---|---|
| expenses.log, expenses.update | spent_on | day |
| expenses.account_create, expenses.balance_set | as_of | day |
| expenses.lend, expenses.loan_update, expenses.repay, expenses.fund_add, expenses.income, expenses.income_update | date | day |
| reminders.add, reminders.update | date | day |
| habits.*, journal.* | day | unchanged |

Spans stay `from_day`/`to_day`. Deadlines keep their own names: `due` (a date: loans, funds), `due_at` (a date-time:
todo). `resume_on` (habits) and `until` (repeat end) keep theirs: they are not "the day it happened". Results keep
their stored field names (`spent_on`, `received_on`, `date`): a description that returns one says which parameter it
matches when it is not obvious. Shared description fragments (`_DAY` etc.) are reworded to `day`.

## 2. One name per thing

- `shopping.remove` → `shopping.delete`; its result key `removed` → `deleted`.
- Funds: `expenses.goals` → `expenses.funds`, `goal_create` → `fund_create`, `goal_add` → `fund_add`,
  `goal_update` → `fund_update`, `goal_delete` → `fund_delete`; parameter `goal_id` → `fund_id` everywhere (as
  `expenses.log` already names it). Every description, hint, `ContextList.tool` and `HINTS` text that names the old
  tools follows.
- Clients: Android and web label maps gain the new names and KEEP the old ones, so Activity rows and chat history
  written before the rename still read right. An older store build shows "Used Expenses/Shopping" for the new names
  (its fallback), which is acceptable.

## 3. Deleting several at once

The entities a user piles up take a list of ids, as `shopping.delete` does: `expenses.delete(expense_ids)`,
`expenses.income_delete(income_ids)`, `todo.delete(task_ids)`, `reminders.delete(reminder_ids)`,
`notes.delete(note_ids)`, `journal.delete(entry_ids)`; 1–20 ids, duplicates collapsed.

- One confirm for the whole set (`confirm_gate` key = the sorted ids, target = every row's id and name), so
  "xoá 3 khoản này" asks once.
- Any id that misses: nothing is asked or deleted; the result is the app's `not_found` with candidates plus `ids`
  (the missed ones), exactly as `shopping.delete` answers today.
- Success: `{"deleted": [rows]}` with the rows that went (every one in the trash, §4 sentence kept).
- The structural deletes stay single: `habits.delete`, `expenses.account_delete`, `expenses.loan_delete`,
  `expenses.fund_delete`, `expenses.category_delete`.

## 4. One shape for lists

Every tool that lists answers an object: the rows under the plural of what they are, and `total`, how many there are
in all (every match, not only the rows shown). A `limit` exists where the rows can pass what one answer holds.

| Tool | Today | After |
|---|---|---|
| todo.list | list, or `{matches,total}` with q | `{tasks, total}` |
| notes.list | list (5) | `{notes, total}`, `limit` (default 5, cap 20) |
| notes.search | list (5) | `{notes, total}`, `limit` (default 5, cap 20) |
| reminders.list | list (all) | `{reminders, total}`, `limit` (default 20, cap 50), ordered by text then id like the preload |
| shopping.list | `{aisles, more}` | `{aisles, total}` (total = items listed in all) |
| habits.list | list | `{habits, total}` |
| expenses.incomes | `{month, incomes, more}` | `{month, incomes, total}` |
| expenses.loans, expenses.funds, expenses.accounts, expenses.categories | list | `{loans|funds|accounts|categories, total}` |
| expenses.list, journal.list | done in part 3 | unchanged |

Each changed tool's description names the keys it returns. Every result stays under dispatch's 8,000 characters
(caps chosen so a full page fits; a test per list at the field caps).

## 5. Not in this part

Bulk updates (the model can call update once per item; only deletes needed one confirm for many), renaming result
fields, REST changes, the backlog items above.
