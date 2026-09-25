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

from datetime import UTC, datetime
from typing import Annotated
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from pydantic import AfterValidator, ValidationInfo


def known_timezone_or_none(value: str | None) -> str | None:
    """An IANA zone the server recognizes, else None.

    A phone can report a zone this server's tzdata does not know yet; losing the
    zone must degrade to UTC, never reject the write.
    """
    if value is None:
        return None
    try:
        ZoneInfo(value)
    except (ZoneInfoNotFoundError, ValueError):
        return None
    return value


def utc_now() -> datetime:
    """Tz-aware UTC "now", truncated to millisecond precision.

    Use as a `default_factory` for a `datetime` field on a Beanie `Document`.
    The truncation matches BSON's millisecond precision so the value a
    document is created with already equals what a later read from Mongo
    will produce -- not merely another valid UTC datetime, but the identical
    instant a client can compare by string equality.
    """
    now = datetime.now(UTC)
    return now.replace(microsecond=(now.microsecond // 1000) * 1000)


def as_utc(dt: datetime) -> datetime:
    """Return `dt` as a timezone-aware UTC datetime.

    A naive `dt` (e.g. one read back from Mongo, which strips timezone info)
    is assumed to already be UTC and simply has that timezone attached. An
    aware `dt` is converted to UTC if it carries a different offset, and left
    alone if it is already UTC.
    """
    if dt.tzinfo is None:
        return dt.replace(tzinfo=UTC)
    return dt.astimezone(UTC)


def _to_utc_millis(value: datetime, info: ValidationInfo) -> datetime:
    """Normalize a datetime onto tz-aware UTC at millisecond precision.

    A naive value is UTC (the Mongo read path) unless the validation context names the
    user's timezone -- the agent's tool path (server/agent/dispatch.py), where the model
    writes the wall time its prompt shows it.
    """
    zone = known_timezone_or_none((info.context or {}).get("timezone"))
    if value.tzinfo is None and zone is not None:
        # fold=0: an ambiguous autumn wall time takes its first (DST) instant, and a
        # spring-gap time maps forward by the gap -- zoneinfo's standard reading.
        value = value.replace(tzinfo=ZoneInfo(zone))
    aware = as_utc(value)
    return aware.replace(microsecond=(aware.microsecond // 1000) * 1000)


UtcMillis = Annotated[datetime, AfterValidator(_to_utc_millis)]
"""A UTC datetime at BSON's millisecond precision.

Use this as the field type wherever a datetime crosses the API boundary.
Unlike relying on `utc_now()` at write time plus `as_utc()` at read time,
this holds regardless of how the value got into the document — a value read
back from Mongo (naive), one a plugin sets by hand, or a string parsed from
a request body — all normalize to the same tz-aware, millisecond-precision
UTC instant. A naive value is UTC, except as an agent tool argument, where it is
the user's wall time (see `_to_utc_millis`).
"""
