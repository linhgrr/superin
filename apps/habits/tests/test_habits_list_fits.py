import sys
from datetime import date

from server.agent.dispatch import DEFAULT_MAX_RESULT_CHARS, dispatch
from server.sdk import AppContext


async def test_every_habit_at_the_name_cap_fits_the_dispatchers_cap(habits_client, monkeypatch):
    # Consistency spec §4: the most habits (HABITS_CAP) at the name cap, paused and with a long run, serialized by
    # dispatch itself; the page is cut at a whole row if the rows do not fit, and total says how many there are.
    tools = sys.modules["superin_apps.habits.service.tools"]
    models = sys.modules["superin_apps.habits.service.models"]
    streaks = sys.modules["superin_apps.habits.service.streaks"]
    monkeypatch.setattr(tools, "_today", lambda ctx: date(2026, 10, 5))
    c = AppContext(user_id="dev-habits-size", app_id="habits", timezone="Asia/Ho_Chi_Minh")
    await models.Habit.insert_many(
        [
            models.Habit(
                user_id=c.user_id,
                name="ệ" * 75 + f"{n:05d}",
                best=9999,
                total=99999,
                run_len=400,
                run_end=date(2026, 10, 5),
                pauses=[models.Pause(start=date(2026, 10, 3))],
            )
            for n in range(streaks.HABITS_CAP)
        ]
    )
    page = await dispatch(tools.habits_list.__tool__, c, {})
    assert page.ok and not page.truncated and len(page.serialized) <= DEFAULT_MAX_RESULT_CHARS
    assert 1 <= len(page.payload["habits"]) <= streaks.HABITS_CAP and page.payload["total"] == streaks.HABITS_CAP
