import base64
import json
from datetime import UTC, datetime

import pytest
from beanie import PydanticObjectId

from server.pagination import decode_cursor, encode_cursor, older_than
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

    crafted = base64.urlsafe_b64encode(json.dumps({"at": 123, "id": "68b6f0000000000000000001"}).encode()).decode()
    with pytest.raises(AppError) as excinfo:
        decode_cursor(crafted)
    assert excinfo.value.code == "invalid_cursor"


def test_older_than_is_strictly_before_the_cursor_row():
    at = datetime(2026, 10, 4, tzinfo=UTC)
    doc_id = "0123456789abcdef01234567"
    clause = older_than("created_at", encode_cursor(at, doc_id))
    assert clause == {
        "$or": [
            {"created_at": {"$lt": at}},
            {"created_at": at, "_id": {"$lt": PydanticObjectId(doc_id)}},
        ]
    }
