from datetime import datetime, timedelta, timezone

from server.sdk import as_utc, utc_now


def test_utc_now_is_timezone_aware_utc():
    now = utc_now()
    assert now.tzinfo is not None
    assert now.utcoffset() == timedelta(0)


def test_utc_now_microsecond_is_whole_number_of_milliseconds():
    now = utc_now()
    assert now.microsecond % 1000 == 0


def test_as_utc_attaches_utc_to_naive_datetime():
    naive = datetime(2026, 9, 2, 10, 0, 0, 123000)
    result = as_utc(naive)
    assert result.tzinfo is timezone.utc
    assert result.replace(tzinfo=None) == naive


def test_as_utc_leaves_already_utc_datetime_unchanged():
    aware = datetime(2026, 9, 2, 10, 0, 0, 123000, tzinfo=timezone.utc)
    result = as_utc(aware)
    assert result == aware
    assert result.tzinfo == timezone.utc


def test_as_utc_converts_non_utc_offset_to_utc():
    plus_seven = timezone(timedelta(hours=7))
    local = datetime(2026, 9, 2, 17, 0, 0, tzinfo=plus_seven)
    result = as_utc(local)
    assert result.tzinfo == timezone.utc
    assert result == datetime(2026, 9, 2, 10, 0, 0, tzinfo=timezone.utc)
