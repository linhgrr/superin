from datetime import date
from typing import Annotated

from beanie import Document
from beanie.odm.utils.encoder import Encoder
from pydantic import BaseModel, Field, StringConstraints
from pymongo import IndexModel

from server.sdk import UtcMillis, utc_now

# Trimmed before the bounds apply: "  Read  " is stored as "Read", and "   " is refused.
HabitName = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=80)]


class Pause(BaseModel):
    """A break from a habit (plan 2c ruling 1): it covers start <= day < end, and no end means until the user
    resumes. On a paused day the streak neither grows nor breaks, and a check-in still counts."""

    start: date
    end: date | None = None


class Habit(Document):
    user_id: str
    name: str
    created_at: UtcMillis = Field(default_factory=utc_now)
    # Written by streaks.runs() on every check-in or undo, never by a reader (spec §3.2): the
    # latest run of consecutive days, the day that run ends, the longest run, and the count.
    run_len: int = 0
    run_end: date | None = None
    best: int = 0
    total: int = 0
    # Written by streaks.set_pause only, at most PAUSES_CAP of them, oldest first dropped. A habit stored before
    # pausing existed reads as never paused.
    pauses: list[Pause] = []

    class Settings:
        name = "habits.habits"
        # The list reads one user's habits in creation order.
        indexes = [IndexModel([("user_id", 1), ("created_at", 1)])]


class CheckIn(Document):
    user_id: str
    habit_id: str
    # The user's local calendar date. Beanie stores a date as midnight UTC and encodes query
    # values the same way, so range and equality queries compare like with like.
    day: date
    created_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "habits.checkins"
        # One check-in per habit per day: a concurrent second one is a DuplicateKeyError, which
        # streaks.add_day reads as the same no-op (spec §3.1). The same index serves every read
        # here, all of which name the habit: the 7-day window, the 84-day stats, the recompute.
        indexes = [IndexModel([("user_id", 1), ("habit_id", 1), ("day", 1)], unique=True)]


class HabitIn(BaseModel):
    name: HabitName


class HabitPatch(BaseModel):
    """PATCH's body (plan 2c): any of the three. name stays optional on its own, so an older build's HabitIn body
    ({"name": ...}) still renames (Fable gate 2c item 9). paused=true pauses from today, paused=false resumes today,
    and resume_on (after today) is the first day back."""

    name: HabitName | None = None
    paused: bool | None = None
    resume_on: date | None = None


class HabitSummary(BaseModel):
    id: str
    name: str
    streak: int
    checked_today: bool
    # Seven days, oldest first, ending today: true where checked in.
    week: list[bool]
    # Today is paused, and the current pause's end (the first day back), None while it is open or there is none.
    paused: bool
    resume_on: date | None
    # Aligned with week: true where the day was paused. A day can be both checked and paused.
    week_paused: list[bool]


class HabitStats(BaseModel):
    streak: int
    best_streak: int
    total: int
    # Check-in days within the last 84 (the sheet's 12-week grid), oldest first.
    days: list[date]


def to_mongo(fields: dict) -> dict:
    """Encode a partial update for ScopedRepo.update's raw $set: bson cannot encode a date on its
    own, and Beanie's encoder writes it as midnight UTC, as it does on insert."""
    return Encoder().encode(fields)


DOCUMENTS = [Habit, CheckIn]
