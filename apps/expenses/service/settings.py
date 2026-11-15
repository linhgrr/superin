"""The user's month start day (pay-period spec §1.2): one row per user, 1 when there is none. A read never writes."""

from datetime import date, timedelta

from pymongo.errors import DuplicateKeyError

from server.sdk import AppContext, utc_now

from .budgets import active_limits, versions
from .models import BudgetFrom, ExpenseSettings, ExpenseSettingsChange, to_mongo
from .period import key_index, month_start, period_of, period_range

DEFAULT_START_DAY = 1


async def read_start_day(ctx: AppContext) -> int:
    row = await ctx.repo(ExpenseSettings).find_one()
    return row.start_day if row else DEFAULT_START_DAY


async def set_start_day(ctx: AppContext, day: int) -> tuple[int, int]:
    """Store `day`; returns (before, after). Setting the day it already is writes nothing."""
    repo = ctx.repo(ExpenseSettings)
    row = await repo.find_one()
    before = row.start_day if row else DEFAULT_START_DAY
    if before == day:
        return before, day
    if row is None:
        try:
            await repo.insert(start_day=day)
            return before, day
        except DuplicateKeyError:  # a second writer inserted first, as budgets.write_limits handles it
            row = await repo.find_one()
    await repo.update(str(row.id), to_mongo({"start_day": day, "updated_at": utc_now()}))
    return before, day


def budgets_from(rows: list, day: int, today_key: str) -> list[BudgetFrom]:
    """Spec §1.3: each currency off at today's key whose budget turns on at a later key, with that key's first day."""
    out = []
    for currency in sorted({r.currency for r in rows}):
        if active_limits(rows, currency, today_key) is not None:
            continue
        later = sorted(
            (r for r in rows if r.currency == currency and r.limits is not None and r.from_month > today_key),
            key=lambda r: key_index(r.from_month),
        )
        if later:
            out.append(BudgetFrom(currency=currency, from_day=month_start(later[0].from_month, day)))
    return out


async def change(ctx: AppContext, day: int, today: date | None) -> ExpenseSettingsChange:
    before, after = await set_start_day(ctx, day)
    if today is None:
        return ExpenseSettingsChange(
            start_day=after, previous_start_day=before, current_month=None, from_day=None, to_day=None, budgets_from=[]
        )
    key = period_of(today, after)
    first, end = period_range(key, after)
    return ExpenseSettingsChange(
        start_day=after,
        previous_start_day=before,
        current_month=key,
        from_day=first,
        to_day=end - timedelta(days=1),
        budgets_from=budgets_from(await versions(ctx), after, key),
    )
