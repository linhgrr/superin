import base64
import json

import pytest

from server.pagination import decode_cursor, encode_cursor
from server.sdk.datetime_utils import utc_now


def test_cursor_round_trips():
    at = utc_now()
    cursor = encode_cursor(at, "68b6f0000000000000000001")
    got_at, got_id = decode_cursor(cursor)
    assert got_at == at
    assert got_id == "68b6f0000000000000000001"


def test_malformed_cursor_is_rejected_with_a_code():
    from server.errors import AppError

    with pytest.raises(AppError) as excinfo:
        decode_cursor("not-base64-at-all")
    assert excinfo.value.code == "invalid_cursor"
    assert excinfo.value.status_code == 400


def test_cursor_with_a_bad_object_id_is_rejected():
    from server.errors import AppError

    crafted = base64.urlsafe_b64encode(
        json.dumps({"at": "2026-09-02T10:00:00+00:00", "id": "not-an-oid"}).encode()
    ).decode()
    with pytest.raises(AppError) as excinfo:
        decode_cursor(crafted)
    assert excinfo.value.code == "invalid_cursor"


def test_cursor_with_a_non_string_timestamp_is_rejected():
    from server.errors import AppError

    crafted = base64.urlsafe_b64encode(
        json.dumps({"at": 123, "id": "68b6f0000000000000000001"}).encode()
    ).decode()
    with pytest.raises(AppError) as excinfo:
        decode_cursor(crafted)
    assert excinfo.value.code == "invalid_cursor"
