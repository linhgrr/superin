"""Public types for `AppContext.schedule`: a push at a known future time.

A schedule is platform data keyed by (user, app, key). At its fire time the platform
sends the templated data push `{**params, "type": type, "app_id": app_id}`, which the
client localizes by `type` exactly as it does a trigger event (server/sdk/triggers.py).
"""

import re
from datetime import date
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, model_validator

from server.sdk.datetime_utils import UtcMillis, known_timezone_or_none

_HHMM = re.compile(r"^([01]\d|2[0-3]):[0-5]\d$")


class Repeat(BaseModel):
    """A recurrence in the user's own wall-clock time, anchored at `start`."""

    model_config = ConfigDict(extra="forbid")

    every: Literal["day", "week", "month"]
    interval: int = Field(default=1, ge=1, le=99)
    # 0=Mon..6=Sun, only with every="week"; defaults to start's weekday.
    weekdays: list[int] | None = None
    # 1..31, only with every="month"; a month without that day fires on its last day.
    month_day: int | None = None
    time: str
    start: date
    tz: str

    @model_validator(mode="after")
    def _check(self) -> "Repeat":
        if not _HHMM.fullmatch(self.time):
            raise ValueError("time must be HH:MM (24h)")
        if known_timezone_or_none(self.tz) is None:
            raise ValueError("tz is not a timezone this server knows")
        if self.every != "week" and self.weekdays is not None:
            raise ValueError("weekdays is only valid with every='week'")
        if self.every != "month" and self.month_day is not None:
            raise ValueError("month_day is only valid with every='month'")
        if self.every == "week":
            days = self.weekdays if self.weekdays is not None else [self.start.weekday()]
            if not days or len(set(days)) != len(days) or any(not 0 <= d <= 6 for d in days):
                raise ValueError("weekdays must be distinct values 0..6")
            self.weekdays = sorted(days)
        if self.every == "month":
            day = self.month_day if self.month_day is not None else self.start.day
            if not 1 <= day <= 31:
                raise ValueError("month_day must be 1..31")
            self.month_day = day
        return self


class Schedule(BaseModel):
    """One of this (user, app)'s schedules, as `AppContext.schedules()` returns it."""

    key: str
    type: str
    params: dict[str, str]
    at: UtcMillis | None = None
    repeat: Repeat | None = None
    next_fire_at: UtcMillis
    deliver_late: bool = False
