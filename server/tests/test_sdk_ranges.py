from datetime import date

from server.sdk import MAX_RANGE_DAYS, day_range, one_period, span

TODAY = date(2026, 10, 28)


def test_to_day_defaults_to_today():
    assert day_range(TODAY, date(2026, 10, 26), None) == (date(2026, 10, 26), date(2026, 10, 29))


def test_both_ends_are_included():
    assert day_range(TODAY, date(2026, 10, 2), date(2026, 10, 12)) == (date(2026, 10, 2), date(2026, 10, 13))


def test_to_day_alone_is_refused():
    assert day_range(TODAY, None, date(2026, 10, 12)) == {
        "error": "invalid_range",
        "reason": "from_day is required with to_day",
    }


def test_from_day_after_to_day_is_refused():
    assert day_range(TODAY, date(2026, 10, 13), date(2026, 10, 12)) == {
        "error": "invalid_range",
        "reason": "from_day is after to_day",
    }


def test_a_future_from_day_names_today_not_a_to_day_never_sent():
    assert day_range(TODAY, date(2026, 10, 30), None) == {"error": "invalid_range", "reason": "from_day is after today"}


def test_two_named_days_need_no_timezone_but_an_open_end_does():
    assert day_range(None, date(2026, 10, 2), date(2026, 10, 12)) == (date(2026, 10, 2), date(2026, 10, 13))
    assert day_range(None, date(2026, 10, 2), None) == {"error": "timezone_unknown"}


def test_a_single_day_is_a_range():
    assert day_range(TODAY, TODAY, TODAY) == (TODAY, date(2026, 10, 29))


def test_366_days_fit_and_367_do_not():
    assert MAX_RANGE_DAYS == 366
    assert day_range(TODAY, date(2025, 10, 28), date(2026, 10, 28)) == (date(2025, 10, 28), date(2026, 10, 29))
    assert day_range(TODAY, date(2025, 10, 27), date(2026, 10, 28)) == {
        "error": "invalid_range",
        "reason": "longer than 366 days; split it",
    }


def test_one_period_refuses_two_ways_of_naming_it():
    assert one_period(None, None, None) is None
    assert one_period("2026-10", None, None) is None
    assert one_period("2026-10", None, date(2026, 10, 1)) == {
        "error": "invalid_range",
        "reason": "give month, day or from_day/to_day, not more than one",
    }


def test_span_names_the_last_day_inclusively():
    assert span(date(2026, 10, 26), date(2026, 10, 29)) == {"from_day": "2026-10-26", "to_day": "2026-10-28"}
