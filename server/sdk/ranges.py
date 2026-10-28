"""A span of days for the agent's reads (range-reads spec §1): both ends included, at most MAX_RANGE_DAYS long.

Every read that takes it counts and sums over the whole span on the server, so the model quotes totals instead of
adding up a page.
"""

from datetime import date, timedelta

MAX_RANGE_DAYS = 366
RANGE = (
    " from_day and to_day (YYYY-MM-DD) give a span of days, both included, at most 366 days; to_day defaults to"
    " today. invalid_range gives a reason: fix the days and call again."
)
_DAY = timedelta(days=1)


def _invalid(reason: str) -> dict:
    return {"error": "invalid_range", "reason": reason}


def day_range(today: date | None, from_day: date | None, to_day: date | None) -> tuple[date, date] | dict:
    """[start, end) for from_day..to_day, to_day defaulting to today; invalid_range with a reason otherwise.

    Callers call it only when from_day or to_day was given. today (None when the user's zone is unknown) is needed
    only when to_day is left out: two named days read without a zone, as a month does."""
    if from_day is None:
        return _invalid("from_day is required with to_day")
    last = to_day or today
    if last is None:
        return {"error": "timezone_unknown"}
    if from_day > last:
        return _invalid("from_day is after to_day" if to_day is not None else "from_day is after today")
    if (last - from_day).days + 1 > MAX_RANGE_DAYS:
        return _invalid(f"longer than {MAX_RANGE_DAYS} days; split it")
    return from_day, last + _DAY


def one_period(*given: object) -> dict | None:
    """invalid_range when more than one way to name the period was given (month, day, from_day/to_day)."""
    if sum(g is not None for g in given) > 1:
        return _invalid("give month, day or from_day/to_day, not more than one")
    return None


def span(start: date, end: date) -> dict:
    """The [start, end) a read covered, named back inclusively so the reply can say which days it counted."""
    return {"from_day": start.isoformat(), "to_day": (end - _DAY).isoformat()}
