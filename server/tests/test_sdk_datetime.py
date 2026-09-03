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


from pydantic import BaseModel

from server.sdk import UtcMillis


class Model(BaseModel):
    at: UtcMillis


def test_naive_input_is_treated_as_utc():
    # This is the Mongo read path: BSON datetimes come back without tzinfo.
    m = Model(at=datetime(2026, 9, 2, 10, 0, 0, 123000))
    assert m.at.tzinfo is not None
    assert m.model_dump()["at"].utcoffset() == timedelta(0)


def test_non_utc_offset_is_converted():
    m = Model(at=datetime(2026, 9, 2, 17, 0, 0, tzinfo=timezone(timedelta(hours=7))))
    assert m.at.hour == 10
    assert m.at.utcoffset() == timedelta(0)


def test_sub_millisecond_precision_is_dropped_to_match_bson():
    # BSON stores milliseconds. Keeping microseconds in memory means the
    # create response differs from every later read of the same record.
    m = Model(at=datetime(2026, 9, 2, 10, 0, 0, 123456, tzinfo=timezone.utc))
    assert m.at.microsecond == 123000


def test_json_serialization_always_carries_an_offset():
    m = Model(at=datetime(2026, 9, 2, 10, 0, 0, 123000))
    dumped = m.model_dump(mode="json")["at"]
    assert dumped.endswith("+00:00") or dumped.endswith("Z")


def test_string_input_is_normalized_to_utc_millis():
    # A datetime that arrives as a string (e.g. a request body) must normalize
    # the same as a datetime object — AfterValidator runs after Pydantic parses
    # the string, so the offset is converted to UTC and microseconds dropped.
    m = Model(at="2026-09-02T17:00:00.123456+07:00")
    assert m.at.hour == 10
    assert m.at.utcoffset() == timedelta(0)
    assert m.at.microsecond == 123000
