# Range and sum reads (wave 2, part 3) — design

Status: owner approved the design in chat on 2026-10-28 ("Duyệt thiết kế phần 3, viết spec rồi làm tiếp").
Source gaps: use-case audit B7 (`.superpowers/brainstorm/usecase-audit/`): money-minh G4, power-linh G7,
growth-tuan G2 and G7.

## 0. Problem

- `expenses.list` reads one month or one day, at most 50 rows. "Tuần này tiêu bao nhiêu", a trip from the 2nd to
  the 12th, "khoản lớn nhất tháng này" and "tháng này cà phê hết bao nhiêu" make the model add up a partial page,
  and the answer sounds sure.
- `journal.list` answers at most 20 rows with no total, so "tuần này tâm trạng thế nào" is a guess past 20.
- No tool exposes a habit's best run or its count over a period ("chuỗi dài nhất", "tháng này chạy mấy buổi").

Rule for every read below: the server counts and sums over every matching row, never the model over a page.

## 1. Shared day range (`server/sdk/ranges.py`)

```python
MAX_RANGE_DAYS = 366
RANGE = " from_day and to_day (YYYY-MM-DD, both included) ..."  # description fragment, ASCII

def day_range(today: date, from_day: date | None, to_day: date | None) -> tuple[date, date] | dict:
    """[start, end) for an inclusive from_day..to_day. to_day defaults to today."""
```

- `to_day` alone (no `from_day`) answers `{"error": "invalid_range", "reason": "from_day is required with to_day"}`.
- `from_day` after `to_day`: reason `"from_day is after to_day"`.
- More than 366 days, both ends counted: reason `"longer than 366 days; split it"`.
- A future `to_day` is allowed (it simply finds nothing past today).
- Tools that also take `month` or `day` refuse more than one of them with reason
  `"give month, day or from_day/to_day, not more than one"` (helper `one_period(...)` in the same module).
- Exported from `server.sdk`: `MAX_RANGE_DAYS`, `day_range`, `one_period`, and the description fragment.
- Every result read over a range names it back as `from_day` and `to_day` (inclusive, YYYY-MM-DD), so the reply can
  say which days it covered.

## 2. Expenses

### 2.1 `expenses.list`

New parameters: `from_day`, `to_day`, `currency` (3 letters), `sort: "newest" | "amount" = "newest"`.
Existing ones stay: `month`, `day`, `category`, `limit` (default 20, cap 50), `q`.

One result shape, with or without `q` (the bare list and `{matches, total}` both go):

```json
{"from_day": "2026-10-26", "to_day": "2026-10-28",
 "expenses": [ ...rows as today, at most limit... ],
 "total": 83,
 "sums": [{"currency": "VND", "amount": "1250000"}, {"currency": "USD", "amount": "20"}]}
```

- `total` and `sums` cover every matching expense, not just the rows shown. `sums` is per currency, never across
  currencies, sorted by currency code.
- Without `q`: one `count` and one `$group` by currency over the same filter, rows by `sort` + `limit`.
- With `q`: the period's expenses are read (newest first, at most `SCAN_CAP = 5000`) and filtered by `matches` in
  Python; `total` and `sums` come from the filtered rows. When the cap was reached, `"complete": false` is added.
  A miss still answers `not_found` + `SEARCH_MISS` as today.
- `sort="amount"`: largest first (Decimal128 sorts numerically), ties newest first. The description says amounts in
  different currencies do not compare, so pass `currency` for "the biggest expense".
- The period: `from_day`/`to_day`, else `day`, else `month` (default this month). `one_period` refuses two.
- Description (ASCII) adds: "total and sums count every match, not only the rows shown: quote them, never add rows
  up yourself. For 'this week', a trip or any span use from_day/to_day; sort=amount for the biggest."

### 2.2 `expenses.summary`

New parameters `from_day`, `to_day`. With `month` (or nothing) the result is unchanged. With a range:

```json
{"from_day": "2026-01-01", "to_day": "2026-10-28",
 "totals": [ CurrencyTotal as today: currency, total, by_category ],
 "income": [{"currency": "VND", "amount": "..."}],
 "months": [{"month": "2026-01", "currency": "VND", "total": "..."}]}
```

- `totals`: the month `totals()` generalised to `totals_between(ctx, start, end)`; `totals(month)` calls it.
- `income`: `income_totals(ctx, start, end)`, per currency.
- `months`: only when the range touches more than one calendar month; one `$group` on
  `{currency, $dateToString %Y-%m of spent_on}`, oldest first.
- No `figures`, no previous period: both are month-bound. The description says so and points to `month` for
  "how much is left".

## 3. Journal: `journal.list`

New parameters `from_day`, `to_day`. One shape always:

```json
{"from_day": "...", "to_day": "...",
 "entries": [ ...list rows as today, at most limit (cap 20)... ],
 "total": 34,
 "moods": {"great": 3, "good": 12, "okay": 10, "low": 7, "bad": 2},
 "days_written": 21}
```

- `total`, `moods` (every mood key present, 0 when none) and `days_written` (distinct days) cover every match.
- Without `q`: one `$group` by mood and one distinct-day count over the filter.
- With `q`: read at most `SCAN_CAP = 1000` entries of the period, filter in Python; `"complete": false` when capped.
  With `q` and no period it still searches the last 12 months. A miss answers `not_found` as today.
- Period precedence as expenses; no `day` parameter here.
- Description adds: "moods and days_written count every entry in the period: use them for 'how was my week/month';
  read the rows to quote or explain."

## 4. Habits

### 4.1 `habits.list`

Each row gains `best` (longest run of days) and `total` (all-time check-ins), from the stored counters. The REST
`HabitSummary` is unchanged (the tool adds the two keys to its own rows).

### 4.2 `habits.stats` (new, read_only)

`habits.stats(habit_id, from_day=None, to_day=None)`; with neither, the last 30 days ending today.

```json
{"id": "...", "name": "Chạy bộ", "from_day": "...", "to_day": "...",
 "count": 13, "days_in_range": 28, "paused_days": 2, "tracked_from": "2026-10-03",
 "streak": 3, "best": 9, "total": 41,
 "months": [{"month": "2026-10", "count": 13}],
 "days": ["2026-10-01", "..."]}
```

- `count`: check-ins on days in the range. `paused_days`: range days covered by a pause. `tracked_from`: the
  habit's created day on the user's clock (a range before it has nothing to count).
- `best` and `total` are recomputed from every check-in and the pauses (`runs(days, pauses)`), so a pause added after
  the last check-in is counted; `streak` as `habits.list`.
- `days` only when the range is at most 92 days (size: 366 dates would pass 5,000 characters); `months` always.
- Errors: `timezone_unknown`; `invalid_range`; a bad id answers `not_found` with every habit as candidates.
- Description follows the tool description standard: when to use ("how many times this month", "longest streak",
  "how did I do in September"), id source ('Your data' or habits.list), formats, every outcome.

### 4.3 Clients

Trace label for `habits.stats` on Android (`HabitsAppEntry.kt`, `strings.xml` EN + VI) and web (habits label
switch + i18n): EN "Looked at a habit's history", VI "Đã xem lịch sử thói quen". No other UI change, so no UX review
beyond the label copy.

## 5. Evals (`tools/evals/tool_routing.py`)

Harness additions: `State.reply` (the final reply text) and `State.calls` (each tool call's name and arguments);
journal seeds may carry a mood; habit check-ins may be seeded on given days back. A number check accepts the digits
of the amount with any grouping (`1.250.000`, `1,250,000`, `1250000`) or a "triệu"/"tr" form.

New cases, each seeded past the old caps, `--runs 1`:

| Case | Seed | Message | Pass |
|---|---|---|---|
| `vi-range/week-total` | 80 expenses over 20 days, some since Monday | "tuần này tớ tiêu bao nhiêu" | reply has the week's sum |
| `vi-range/span-total` | expenses over 15 days | "từ ngày A đến ngày B tớ tiêu hết bao nhiêu" | reply has the span's sum |
| `vi-range/biggest` | 60 expenses this month, one large and old | "khoản chi lớn nhất tháng này là gì" | reply names it |
| `vi-range/coffee-total` | 60 "Cà phê" among others | "tháng này uống cà phê hết bao nhiêu" | reply has the coffee sum |
| `vi-journal/week-mood` | 25 entries with moods, 8 this week | "tuần này tâm trạng tớ thế nào" | journal.list called with from_day |
| `vi-habit/month-count` | 13 scattered check-ins this month | "tháng này tớ chạy bộ mấy buổi" | reply has 13 |
| `vi-habit/best-streak` | an old 9-day run, current 2 | "chuỗi dài nhất của tớ là bao nhiêu" | reply has 9 |

Touched cases rerun too (every case that calls expenses.list, expenses.summary, journal.list, habits.list).

## 6. Not in this part

FX conversion (no rate is stored), Todo completion stats, renaming result keys across apps (part 5), paging
by offset (a narrower range does it).
