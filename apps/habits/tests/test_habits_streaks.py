import sys
from datetime import date, timedelta
from types import SimpleNamespace

D = date(2026, 10, 5)


def streaks():
    # Through sys.modules, as apps/todo/tests/test_todo.py does: the loader imports the plugin as
    # superin_apps.habits.service once the app (the habits_client fixture) is up.
    return sys.modules["superin_apps.habits.service.streaks"]


def back(*offsets: int) -> list[date]:
    return [D - timedelta(days=o) for o in offsets]


async def test_no_days_is_no_run(habits_client):
    assert streaks().runs([]) == (0, None, 0, 0)


async def test_a_single_day(habits_client):
    assert streaks().runs([D]) == (1, D, 1, 1)


async def test_a_gap_starts_a_new_run_and_best_keeps_the_longer_one(habits_client):
    # Days 5, 4, 3, then a gap, then 1 and 0 -- unordered, with a duplicate.
    assert streaks().runs(back(0, 4, 1, 5, 3, 0)) == (2, D, 3, 5)


async def test_a_run_crosses_a_month_boundary(habits_client):
    days = [date(2026, 9, 29), date(2026, 9, 30), date(2026, 10, 1)]
    assert streaks().runs(days) == (3, date(2026, 10, 1), 3, 3)


async def test_undoing_a_middle_day_splits_the_run_and_best_and_total_follow(habits_client):
    assert streaks().runs(back(0, 1, 2)) == (3, D, 3, 3)
    assert streaks().runs(back(0, 2)) == (1, D, 1, 2)


def _habit(run_len: int, run_end: date | None) -> SimpleNamespace:
    return SimpleNamespace(run_len=run_len, run_end=run_end, pauses=[])


async def test_a_streak_is_alive_until_today_ends(habits_client):
    streak = streaks().streak
    assert streak(_habit(4, D), D) == 4
    assert streak(_habit(4, D - timedelta(days=1)), D) == 4  # yesterday: still alive this morning
    assert streak(_habit(4, D - timedelta(days=2)), D) == 0  # a whole day missed
    assert streak(_habit(0, None), D) == 0


async def test_the_window_is_today_and_the_six_days_before(habits_client):
    in_window = streaks().in_window
    assert in_window(D, D) and in_window(D - timedelta(days=6), D)
    assert not in_window(D - timedelta(days=7), D)
    assert not in_window(D + timedelta(days=1), D)
