"""The user's month (pay-period spec §1.1): a YYYY-MM key names the month that starts in that calendar month on the
user's start day, or on its last day when it is shorter. The one place that cuts a month into days; pure."""

import calendar
from datetime import date


def _parts(month: str) -> tuple[int, int]:
    year, mon = map(int, month.split("-"))
    return year, mon


def next_month(month: str) -> str:
    year, mon = _parts(month)
    return f"{year + (mon == 12)}-{mon % 12 + 1:02d}"


def previous_month(month: str) -> str:
    year, mon = _parts(month)
    return f"{year - (mon == 1)}-{(mon - 2) % 12 + 1:02d}"


def key_index(month: str) -> int:
    year, mon = _parts(month)
    return year * 12 + mon - 1


def month_start(month: str, start_day: int) -> date:
    year, mon = _parts(month)
    return date(year, mon, min(start_day, calendar.monthrange(year, mon)[1]))


def period_range(month: str, start_day: int) -> tuple[date, date]:
    """[first day, first day of the next key's month)."""
    return month_start(month, start_day), month_start(next_month(month), start_day)


def period_of(day: date, start_day: int) -> str:
    key = f"{day:%Y-%m}"
    return key if day >= month_start(key, start_day) else previous_month(key)


def days_in_period(month: str, start_day: int) -> int:
    first, end = period_range(month, start_day)
    return (end - first).days


def day_of_period(day: date, start_day: int) -> int:
    return (day - month_start(period_of(day, start_day), start_day)).days + 1


def days_left(day: date, start_day: int) -> int:
    """Days from `day` to the end of its month, `day` included."""
    return (period_range(period_of(day, start_day), start_day)[1] - day).days
