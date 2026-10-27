import sys
from datetime import date, timedelta

from server.models import ScheduledJob
from server.sdk import AppContext, utc_now

TZ = "Asia/Ho_Chi_Minh"


def _tools():
    return sys.modules["superin_apps.reminders.service.tools"]


def _context():
    return sys.modules["superin_apps.reminders.service"].CONTEXT


def _ctx() -> AppContext:
    return AppContext(user_id="r1", app_id="reminders", timezone=TZ)


async def test_the_preloaded_list_names_each_reminder_and_its_schedule(reminders_client):
    c = _ctx()
    tomorrow = date.today() + timedelta(days=2)
    pill = await _tools().reminders_add(c, text="Uống thuốc", time="20:00", every="day", until=tomorrow)
    gym = await _tools().reminders_add(c, text="Tập gym", time="07:00", every="week", interval=2, weekdays=[0, 2])
    call = await _tools().reminders_add(c, text="Gọi mẹ", time="09:00", date=tomorrow)

    [entry] = await _context()(c)

    assert (entry.entity, entry.columns, entry.tool) == ("reminders", "id: text (schedule)", "reminders.list")
    # By text, never by next fire.
    assert entry.rows == (
        f"{call['id']}: Gọi mẹ (once at {tomorrow} 09:00)",
        f"{gym['id']}: Tập gym (every 2 weeks on Mon,Wed at 07:00)",
        f"{pill['id']}: Uống thuốc (every day at 20:00 until {tomorrow})",
    )


async def test_a_long_text_is_shortened_in_the_row(reminders_client):
    c = _ctx()
    long = await _tools().reminders_add(c, text="Nhắc " + "a" * 150, time="20:00", every="day")

    [entry] = await _context()(c)

    assert entry.rows == (f"{long['id']}: Nhắc {'a' * 52}... (every day at 20:00)",)


async def test_a_fire_leaves_the_list_as_it_was(reminders_client):
    """The block sits in the cached prefix: a repeat's next fire moving must not change it."""
    c = _ctx()
    water = await _tools().reminders_add(c, text="Uống nước", time="10:00", every="day")
    await _tools().reminders_add(c, text="Đi ngủ", time="22:00", every="day")
    before = await _context()(c)

    # What a fire does: the dispatcher's claim moves next_fire_at on, here past the other reminder's, so a list in
    # next-fire order would flip.
    await ScheduledJob.get_motor_collection().update_one(
        {"user_id": "r1", "key": water["id"]}, {"$set": {"next_fire_at": utc_now() + timedelta(days=3)}}
    )

    assert await _context()(c) == before
