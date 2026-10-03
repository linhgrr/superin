"""Keyset (cursor) pagination.

Offset pagination is wrong here for two independent reasons: MongoDB's `skip`
scans and discards, so page N costs O(N); and an insert between two page
requests shifts every subsequent page, so a client silently misses rows.

The cursor is the sort key of the last row returned — `(created_at, _id)`.
`_id` breaks ties so the ordering is total, which is what makes the cursor
stable. It is opaque base64 to discourage clients from constructing one.
"""

import base64
import binascii
import json
from datetime import datetime
from typing import Generic, TypeVar

from beanie import PydanticObjectId
from bson.errors import InvalidId
from pydantic import BaseModel

from server.errors import AppError
from server.sdk.datetime_utils import as_utc

T = TypeVar("T")

MAX_LIMIT = 100
DEFAULT_LIMIT = 20


class Page(BaseModel, Generic[T]):
    items: list[T]
    next_cursor: str | None = None


def encode_cursor(created_at: datetime, doc_id: str) -> str:
    payload = json.dumps({"at": as_utc(created_at).isoformat(), "id": doc_id})
    return base64.urlsafe_b64encode(payload.encode()).decode()


def older_than(field: str, cursor: str) -> dict:
    """The keyset clause for "rows after this cursor" in a `-field, -_id` sort: strictly older,
    with `_id` breaking ties on identical timestamps so no row is returned twice or skipped."""
    at, doc_id = decode_cursor(cursor)
    return {"$or": [{field: {"$lt": at}}, {field: at, "_id": {"$lt": PydanticObjectId(doc_id)}}]}


def decode_cursor(cursor: str) -> tuple[datetime, str]:
    try:
        payload = json.loads(base64.urlsafe_b64decode(cursor.encode()))
        at = datetime.fromisoformat(payload["at"])
        doc_id = payload["id"]
        # Validate the id is a real ObjectId here, so a crafted cursor is a
        # 400 invalid_cursor rather than an uncaught InvalidId/500 later in the
        # query. Return the str (round-trip test asserts a str); list_tasks
        # re-converts for the $or clause.
        PydanticObjectId(doc_id)
        return at, doc_id
    except (
        binascii.Error,
        UnicodeDecodeError,
        json.JSONDecodeError,
        KeyError,
        ValueError,
        TypeError,
        InvalidId,
    ) as exc:
        raise AppError("invalid_cursor", status_code=400) from exc
