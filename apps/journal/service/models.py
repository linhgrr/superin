from datetime import date
from typing import Annotated, Literal

from beanie import Document
from beanie.odm.utils.encoder import Encoder
from pydantic import BaseModel, Field, StringConstraints
from pymongo import IndexModel

from server.sdk import UtcMillis, utc_now

# The user's own words (spec section 5.1), trimmed of outer whitespace only: "   " is refused.
# An entry's cap, in characters; journal.replace checks a result against it before building it.
ENTRY_CHARS = 5000
EntryText = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=ENTRY_CHARS)]
# Adding a value breaks every installed client older than the change (the generated Kotlin enum is
# closed): ship the client first, or make the output models' `mood` a plain `str`.
Mood = Literal["great", "good", "okay", "low", "bad"]
MONTH_PATTERN = r"^\d{4}-(0[1-9]|1[0-2])$"
Month = Annotated[str, Field(pattern=MONTH_PATTERN)]


class Entry(Document):
    user_id: str
    text: str
    mood: Mood
    # The user's local calendar date the entry is about. Beanie stores a date as midnight UTC and
    # encodes query values the same way, so range queries compare like with like.
    day: date
    created_at: UtcMillis = Field(default_factory=utc_now)
    updated_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "journal.entries"
        # A month read filters on user_id + a day range and sorts newest day, then newest written;
        # _id last breaks a tie between two entries written in the same millisecond.
        indexes = [IndexModel([("user_id", 1), ("day", -1), ("created_at", -1), ("_id", -1)])]


class EntryIn(BaseModel):
    text: EntryText
    mood: Mood
    day: date


class EntryUpdate(BaseModel):
    # None means "leave it alone"; every stored field is non-null, so there is nothing to clear.
    text: EntryText | None = None
    mood: Mood | None = None
    day: date | None = None


class EntryRestore(EntryIn):
    # The whole row DELETE returned (spec section 1.4): Undo puts the entry back as it was, and its
    # times with it, because the screen shows when an entry was written.
    created_at: UtcMillis
    updated_at: UtcMillis


class EntryOut(BaseModel):
    id: str
    text: str
    mood: Mood
    day: date
    created_at: UtcMillis
    updated_at: UtcMillis


class EntryMonth(BaseModel):
    items: list[EntryOut]


def to_out(entry: Entry) -> EntryOut:
    return EntryOut(
        id=str(entry.id),
        text=entry.text,
        mood=entry.mood,
        day=entry.day,
        created_at=entry.created_at,
        updated_at=entry.updated_at,
    )


def to_mongo(fields: dict) -> dict:
    """Encode a partial update for ScopedRepo.update's raw $set: bson cannot encode a date on its own,
    and Beanie's encoder writes it as midnight UTC, as it does on insert."""
    return Encoder().encode(fields)


DOCUMENTS = [Entry]
