import calendar
import importlib
from datetime import date, timedelta

import pytest


def period():
    # Nothing imports period.py until Task 2's endpoints do, so the loader has not put it in sys.modules yet: import it
    # by name (the fixture has loaded the app, which is what creates the package).
    return importlib.import_module("superin_apps.expenses.service.period")


@pytest.mark.parametrize(
    ("month", "start_day", "first", "end"),
    [
        ("2026-10", 15, date(2026, 10, 15), date(2026, 11, 15)),
        ("2026-11", 31, date(2026, 11, 30), date(2026, 12, 31)),
        ("2026-12", 31, date(2026, 12, 31), date(2027, 1, 31)),
        ("2027-01", 31, date(2027, 1, 31), date(2027, 2, 28)),
        ("2027-02", 31, date(2027, 2, 28), date(2027, 3, 31)),
        ("2028-02", 30, date(2028, 2, 29), date(2028, 3, 30)),
        ("2027-02", 29, date(2027, 2, 28), date(2027, 3, 29)),
        ("2026-11", 30, date(2026, 11, 30), date(2026, 12, 30)),
        ("2026-12", 1, date(2026, 12, 1), date(2027, 1, 1)),
    ],
)
async def test_the_table(expenses_client, month, start_day, first, end):
    assert period().period_range(month, start_day) == (first, end)


async def test_the_14th_and_the_15th(expenses_client):
    p = period()
    assert p.period_of(date(2026, 11, 14), 15) == "2026-10"
    assert p.period_of(date(2026, 11, 15), 15) == "2026-11"
    assert p.days_left(date(2026, 11, 20), 15) == 25
    assert p.day_of_period(date(2026, 11, 21), 15) == 7


def _days(first: date, last: date):
    d = first
    while d <= last:
        yield d
        d += timedelta(days=1)


async def test_day_one_is_the_calendar_month(expenses_client):
    p = period()
    for d in _days(date(2025, 1, 1), date(2028, 12, 31)):
        key = f"{d:%Y-%m}"
        assert p.period_of(d, 1) == key
        assert p.period_range(key, 1) == (d.replace(day=1), (d.replace(day=28) + timedelta(days=4)).replace(day=1))
        assert p.days_in_period(key, 1) == calendar.monthrange(d.year, d.month)[1]


@pytest.mark.parametrize("start_day", range(1, 32))
async def test_every_day_has_one_key_and_keys_touch(expenses_client, start_day):
    p = period()
    for d in _days(date(2025, 1, 1), date(2028, 12, 31)):
        key = p.period_of(d, start_day)
        first, end = p.period_range(key, start_day)
        assert first <= d < end
        assert f"{first:%Y-%m}" == key  # a key's first day lies in its own calendar month
        assert p.period_range(p.next_month(key), start_day)[0] == end


async def test_key_steps(expenses_client):
    p = period()
    assert p.previous_month("2027-01") == "2026-12"
    assert p.next_month("2026-12") == "2027-01"
    assert p.key_index("2026-11") - p.key_index("2026-10") == 1
