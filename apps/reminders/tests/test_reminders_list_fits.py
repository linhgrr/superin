import sys
from datetime import date

from server.agent.dispatch import DEFAULT_MAX_RESULT_CHARS, dispatch
from server.sdk import AppContext, Repeat

TZ = "Asia/Ho_Chi_Minh"


async def test_a_full_page_of_reminders_at_the_text_cap_fits_the_dispatchers_cap(reminders_app):
    # Consistency spec §4: weekly repeats on every weekday with an end, the text at its cap, 50 asked for: the page is
    # cut at a whole row if the rows do not fit, and total says how many there are.
    tools = sys.modules["superin_apps.reminders.service.tools"]
    c = AppContext(user_id="r-size", app_id="reminders", timezone=TZ)
    repeat = Repeat(
        every="week", interval=1, weekdays=[0, 1, 2, 3, 4, 5, 6], time="07:00", start=date(2026, 1, 1),
        until=date(2099, 12, 31), tz=TZ,
    )  # fmt: skip
    for n in range(30):
        await c.schedule(f"k{n:03d}", type="reminder", params={"text": "ệ" * 195 + f"{n:05d}"}, repeat=repeat)
    page = await dispatch(tools.reminders_list.__tool__, c, {"limit": 50})
    assert page.ok and not page.truncated and len(page.serialized) <= DEFAULT_MAX_RESULT_CHARS
    assert 1 <= len(page.payload["reminders"]) <= 30 and page.payload["total"] == 30
    fires = [r["next_fire_at"] for r in page.payload["reminders"]]
    assert fires == sorted(fires), "the soonest to fire first"
    found = await dispatch(tools.reminders_list.__tool__, c, {"q": "00029"})
    assert (
        found.ok and [r["text"][-5:] for r in found.payload["reminders"]] == ["00029"] and found.payload["total"] == 1
    )
