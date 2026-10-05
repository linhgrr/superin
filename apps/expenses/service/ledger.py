from datetime import date
from decimal import Decimal

from server.sdk import AppContext

from .models import CategoryTotal, CurrencyTotal, Expense


def month_range(month: str) -> tuple[date, date]:
    """[first day, first day of the next month) for a validated YYYY-MM."""
    year, mon = map(int, month.split("-"))
    return date(year, mon, 1), date(year + (mon == 12), mon % 12 + 1, 1)


def previous_month(month: str) -> str:
    year, mon = map(int, month.split("-"))
    return f"{year - (mon == 1)}-{(mon - 2) % 12 + 1:02d}"


def month_of(day: date) -> str:
    return f"{day:%Y-%m}"


async def totals(ctx: AppContext, month: str) -> list[CurrencyTotal]:
    """Per currency: the month's total and its total per category, largest category first.

    One $group through the scoped repo. find(...).aggregate() puts the user_id + date
    filter in front as $match, so this stays per-user and stays correct past the
    500-row cap on the item list. $sum over Decimal128 is exact on Mongo 4.4.
    """
    start, end = month_range(month)
    rows = (
        await ctx.repo(Expense)
        .find(Expense.spent_on >= start, Expense.spent_on < end)
        .aggregate(
            [{"$group": {"_id": {"currency": "$currency", "category": "$category"}, "total": {"$sum": "$amount"}}}]
        )
        .to_list()
    )
    by_currency: dict[str, list[CategoryTotal]] = {}
    for row in rows:
        key = row["_id"]
        by_currency.setdefault(key["currency"], []).append(CategoryTotal(category=key["category"], total=row["total"]))
    return [
        CurrencyTotal(
            currency=currency,
            total=sum((c.total for c in cats), Decimal(0)),
            by_category=sorted(cats, key=lambda c: c.total, reverse=True),
        )
        for currency, cats in sorted(by_currency.items())
    ]
