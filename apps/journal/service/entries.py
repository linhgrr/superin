from datetime import date
from typing import get_args

from server.sdk import AppContext, utc_now

from .models import Entry, Mood, to_mongo


def month_range(month: str) -> tuple[date, date]:
    """[first day, first day of the next month) for a validated YYYY-MM."""
    year, mon = map(int, month.split("-"))
    return date(year, mon, 1), date(year + (mon == 12), mon % 12 + 1, 1)


def month_of(day: date) -> str:
    return f"{day:%Y-%m}"


async def month_entries(ctx: AppContext, month: str, limit: int) -> list[Entry]:
    """One month of the caller's entries: newest day first, and within a day newest written first."""
    return await entries_between(ctx, *month_range(month), limit)


async def entries_between(ctx: AppContext, start: date, end: date, limit: int) -> list[Entry]:
    """The caller's entries on days in [start, end), in month_entries' order."""
    return (
        await ctx.repo(Entry)
        .find(Entry.day >= start, Entry.day < end)
        .sort("-day", "-created_at", "-_id")
        .limit(limit)
        .to_list()
    )


async def mood_counts(ctx: AppContext, start: date, end: date) -> tuple[dict[str, int], int]:
    """Every Mood's entry count (0 when none) and the number of distinct days, over all entries on [start, end)."""
    repo = ctx.repo(Entry)
    grouped = (
        await repo.find(Entry.day >= start, Entry.day < end)
        .aggregate([{"$group": {"_id": "$mood", "n": {"$sum": 1}}}])
        .to_list()
    )
    days = (
        await repo.find(Entry.day >= start, Entry.day < end)
        .aggregate([{"$group": {"_id": "$day"}}, {"$count": "n"}])
        .to_list()
    )
    counts = {g["_id"]: g["n"] for g in grouped}
    return {mood: counts.get(mood, 0) for mood in get_args(Mood)}, days[0]["n"] if days else 0


async def insert_entry(ctx: AppContext, **fields) -> Entry:
    # One timestamp for both, so an entry nobody has edited has created_at == updated_at on every
    # write path (Notes' rule).
    now = utc_now()
    return await ctx.repo(Entry).insert(**fields, created_at=now, updated_at=now)


async def update_entry(ctx: AppContext, entry_id: str, fields: dict) -> Entry | None:
    """Set these fields and stamp updated_at; with nothing to set, just read the entry.

    The one edit path, shared by PATCH and journal.update, so both keep updated_at alike.
    None for a missing, malformed or another user's id (ScopedRepo's collapse).
    """
    repo = ctx.repo(Entry)
    if not fields:
        return await repo.get(entry_id)
    return await repo.update(entry_id, to_mongo(fields | {"updated_at": utc_now()}))
