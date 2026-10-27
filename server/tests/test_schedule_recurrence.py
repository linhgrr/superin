"""Recurrence math for `AppContext.schedule` (server/schedules.py).

Real zones only: a test that monkeypatches ZoneInfo passes against a fake while the
feature is a production no-op -- that is how agent local time first shipped broken.
"""

import zoneinfo
from datetime import UTC, date, datetime

import pytest
from pydantic import ValidationError

from server.schedules import next_fire
from server.sdk import Repeat


def _utc(*parts: int) -> datetime:
    return datetime(*parts, tzinfo=UTC)


def test_the_server_has_real_timezone_data():
    # Every test below is meaningless against an empty TZPATH (no tzdata package).
    assert len(zoneinfo.available_timezones()) > 400


def test_daily_keeps_local_wall_clock_across_dst_start():
    # US DST starts 2026-03-08: 07:00 EST is 12:00Z, 07:00 EDT is 11:00Z.
    repeat = Repeat(every="day", time="07:00", start=date(2026, 3, 1), tz="America/New_York")
    assert next_fire(repeat, _utc(2026, 3, 6, 13, 0)) == _utc(2026, 3, 7, 12, 0)
    assert next_fire(repeat, _utc(2026, 3, 7, 13, 0)) == _utc(2026, 3, 8, 11, 0)


def test_fall_back_hour_never_returns_a_time_at_or_before_after():
    # US DST ends 2026-11-01. 01:45 EDT (05:45Z) has already fired; `after` is 01:30 EST.
    # rrule compares by wall clock, so without the guard loop it returns 05:45Z < after.
    repeat = Repeat(every="day", time="01:45", start=date(2026, 10, 1), tz="America/New_York")
    after = _utc(2026, 11, 1, 6, 30)
    result = next_fire(repeat, after)
    assert result > after
    assert result == _utc(2026, 11, 2, 6, 45)


def test_nonexistent_local_time_fires_once_without_raising():
    # 02:30 does not exist on 2026-03-08 in New York; it resolves to 03:30 EDT (07:30Z).
    repeat = Repeat(every="day", time="02:30", start=date(2026, 3, 1), tz="America/New_York")
    first = next_fire(repeat, _utc(2026, 3, 8, 5, 0))
    second = next_fire(repeat, first)
    assert first == _utc(2026, 3, 8, 7, 30)
    assert second == _utc(2026, 3, 9, 6, 30)


def test_every_two_weeks_on_chosen_weekdays():
    # 2026-09-21 is a Monday; 09:00 in Ho Chi Minh (UTC+7) is 02:00Z.
    repeat = Repeat(
        every="week", interval=2, weekdays=[0, 2], time="09:00", start=date(2026, 9, 21), tz="Asia/Ho_Chi_Minh"
    )
    fires, t = [], _utc(2026, 9, 20, 0, 0)
    for _ in range(4):
        t = next_fire(repeat, t)
        fires.append(t)
    assert fires == [_utc(2026, 9, 21, 2), _utc(2026, 9, 23, 2), _utc(2026, 10, 5, 2), _utc(2026, 10, 7, 2)]


def test_monthly_31st_clamps_to_the_last_day():
    repeat = Repeat(every="month", month_day=31, time="08:00", start=date(2027, 1, 1), tz="UTC")
    jan = next_fire(repeat, _utc(2027, 1, 1))
    feb = next_fire(repeat, jan)
    mar = next_fire(repeat, feb)
    assert (jan, feb, mar) == (_utc(2027, 1, 31, 8), _utc(2027, 2, 28, 8), _utc(2027, 3, 31, 8))
    leap = Repeat(every="month", month_day=31, time="08:00", start=date(2028, 2, 1), tz="UTC")
    assert next_fire(leap, _utc(2028, 2, 1)) == _utc(2028, 2, 29, 8)


def test_every_three_months_on_the_15th():
    repeat = Repeat(every="month", interval=3, month_day=15, time="09:00", start=date(2026, 10, 1), tz="UTC")
    first = next_fire(repeat, _utc(2026, 10, 1))
    assert (first, next_fire(repeat, first)) == (_utc(2026, 10, 15, 9), _utc(2027, 1, 15, 9))


def test_a_future_start_is_the_first_possible_fire():
    repeat = Repeat(every="day", interval=3, time="07:00", start=date(2026, 12, 1), tz="UTC")
    assert next_fire(repeat, _utc(2026, 9, 23)) == _utc(2026, 12, 1, 7)


def test_next_fire_is_strictly_after():
    repeat = Repeat(every="day", time="07:00", start=date(2026, 9, 1), tz="UTC")
    assert next_fire(repeat, _utc(2026, 9, 23, 7, 0)) == _utc(2026, 9, 24, 7, 0)


def test_ho_chi_minh_daily():
    repeat = Repeat(every="day", time="07:00", start=date(2026, 9, 23), tz="Asia/Ho_Chi_Minh")
    assert next_fire(repeat, _utc(2026, 9, 23, 0, 0)) == _utc(2026, 9, 24, 0, 0)


def test_until_is_the_last_day_it_may_fire_inclusive():
    # 08:00 in Ho Chi Minh (UTC+7) is 01:00Z.
    repeat = Repeat(every="day", time="08:00", start=date(2026, 11, 2), until=date(2026, 11, 4), tz="Asia/Ho_Chi_Minh")
    last = next_fire(repeat, _utc(2026, 11, 3, 2, 0))
    assert last == _utc(2026, 11, 4, 1, 0)
    assert next_fire(repeat, last) is None


def test_until_on_the_fall_back_day_still_fires_that_day():
    # US DST ends 2026-11-01; 01:30 happens twice that night and fires on the first (EDT, 05:30Z).
    repeat = Repeat(every="day", time="01:30", start=date(2026, 10, 1), until=date(2026, 11, 1), tz="America/New_York")
    last = next_fire(repeat, _utc(2026, 10, 31, 12, 0))
    assert last == _utc(2026, 11, 1, 5, 30)
    assert next_fire(repeat, last) is None
    assert next_fire(repeat, _utc(2026, 11, 1, 6, 30)) is None


def test_a_repeat_whose_until_leaves_no_matching_day_has_no_fire():
    # Mondays only, from Tuesday 2026-11-03 to Sunday 2026-11-08: no Monday in between.
    repeat = Repeat(
        every="week", weekdays=[0], time="09:00", start=date(2026, 11, 3), until=date(2026, 11, 8), tz="UTC"
    )
    assert next_fire(repeat, _utc(2026, 11, 3)) is None


def test_until_before_start_is_rejected_on_the_until_field():
    with pytest.raises(ValidationError) as raised:
        Repeat(every="day", time="07:00", start=date(2026, 9, 21), until=date(2026, 9, 20), tz="UTC")
    assert [error["loc"] for error in raised.value.errors()] == [("until",)]


@pytest.mark.parametrize(
    "fields",
    [
        {"every": "day", "weekdays": [0]},
        {"every": "week", "month_day": 3},
        {"every": "week", "weekdays": []},
        {"every": "week", "weekdays": [1, 1]},
        {"every": "week", "weekdays": [7]},
        {"every": "month", "month_day": 32},
        {"every": "day", "time": "7:00"},
        {"every": "day", "time": "24:00"},
        {"every": "day", "time": "07:00\n"},
        {"every": "day", "tz": "Mars/Olympus"},
        {"every": "day", "interval": 0},
        {"every": "day", "interval": 100},
        {"every": "day", "unknown": 1},
        {"every": "day", "start": date(1999, 12, 31)},
    ],
)
def test_invalid_repeat_is_rejected(fields):
    base = {"time": "07:00", "start": date(2026, 9, 21), "tz": "UTC"}
    with pytest.raises(ValidationError):
        Repeat(**{**base, **fields})


def test_week_and_month_default_from_start_and_weekdays_are_sorted():
    start = date(2026, 9, 23)  # a Wednesday
    assert Repeat(every="week", time="07:00", start=start, tz="UTC").weekdays == [2]
    assert Repeat(every="month", time="07:00", start=start, tz="UTC").month_day == 23
    assert Repeat(every="week", weekdays=[4, 0], time="07:00", start=start, tz="UTC").weekdays == [0, 4]
