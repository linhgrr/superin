from typing import Annotated

from pydantic import BaseModel, Field, model_validator

from server.sdk import Repeat, Schedule, UtcMillis, utc_now

# The push `type` this plugin's AppEntry.notification() renders.
REMINDER_TYPE = "reminder"

ReminderText = Annotated[str, Field(min_length=1, max_length=200)]


class ReminderIn(BaseModel):
    text: ReminderText
    # Exactly one: `at` for a one-time reminder, `repeat` for a recurring one.
    at: UtcMillis | None = None
    repeat: Repeat | None = None

    @model_validator(mode="after")
    def _one_schedule(self) -> "ReminderIn":
        if (self.at is None) == (self.repeat is None):
            raise ValueError("give exactly one of at / repeat")
        if self.at is not None and self.at <= utc_now():
            raise ValueError("at must be in the future")
        return self


class ReminderOut(BaseModel):
    id: str
    text: str
    at: UtcMillis | None
    repeat: Repeat | None
    next_fire_at: UtcMillis


class ReminderList(BaseModel):
    items: list[ReminderOut]


def to_out(schedule: Schedule) -> ReminderOut:
    # A reminder IS its platform schedule (spec decision 2): the id is the schedule key.
    return ReminderOut(
        id=schedule.key,
        text=schedule.params.get("text", ""),
        at=schedule.at,
        repeat=schedule.repeat,
        next_fire_at=schedule.next_fire_at,
    )
