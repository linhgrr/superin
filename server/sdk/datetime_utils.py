"""UTC datetime helpers for plugins that store datetimes in Mongo.

BSON's datetime type is naive (no timezone) and millisecond-precision. A
plugin `Document` field that defaults to a tz-aware, microsecond-precision
`datetime.now(timezone.utc)` therefore serializes differently depending on
whether the in-memory object just created it (tz-aware, microseconds) or
Beanie just read it back out of Mongo (naive, milliseconds) -- the exact same
stored instant renders as two different strings. `utc_now` and `as_utc` fix
both ends of that round trip: `utc_now` truncates to millisecond precision up
front so the create-response string is byte-identical to what a later read
returns, and `as_utc` re-attaches the UTC offset that Mongo strips so every
read path emits an offset too.
"""

from datetime import datetime, timezone


def utc_now() -> datetime:
    """Tz-aware UTC "now", truncated to millisecond precision.

    Use as a `default_factory` for a `datetime` field on a Beanie `Document`.
    The truncation matches BSON's millisecond precision so the value a
    document is created with already equals what a later read from Mongo
    will produce -- not merely another valid UTC datetime, but the identical
    instant a client can compare by string equality.
    """
    now = datetime.now(timezone.utc)
    return now.replace(microsecond=(now.microsecond // 1000) * 1000)


def as_utc(dt: datetime) -> datetime:
    """Return `dt` as a timezone-aware UTC datetime.

    A naive `dt` (e.g. one read back from Mongo, which strips timezone info)
    is assumed to already be UTC and simply has that timezone attached. An
    aware `dt` is converted to UTC if it carries a different offset, and left
    alone if it is already UTC.
    """
    if dt.tzinfo is None:
        return dt.replace(tzinfo=timezone.utc)
    return dt.astimezone(timezone.utc)
