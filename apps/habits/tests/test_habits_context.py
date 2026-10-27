import sys
from datetime import date

import pytest

from server.sdk import AppContext

ZONE = "Asia/Ho_Chi_Minh"
TODAY = date(2026, 10, 5)


@pytest.fixture
def tools(habits_client, monkeypatch):
    module = sys.modules["superin_apps.habits.service.tools"]
    monkeypatch.setattr(module, "_today", lambda ctx: TODAY if ctx.timezone else None)
    monkeypatch.setattr(sys.modules["superin_apps.habits.service.context"], "_today", module._today)
    return module


def context():
    return sys.modules["superin_apps.habits.service"].CONTEXT


def ctx(user_id: str, timezone: str | None = ZONE) -> AppContext:
    return AppContext(user_id=user_id, app_id="habits", timezone=timezone)


async def test_the_preloaded_list_is_each_habits_id_and_name_in_list_order(tools, habits_user):
    c = ctx(habits_user)
    reading = await tools.habits_create(c, name="Đọc sách")
    water = await tools.habits_create(c, name="Uống nước")

    [entry] = await context()(c)

    assert (entry.entity, entry.columns, entry.tool) == ("habits", "id: name", "habits.list")
    assert entry.rows == (f"{reading['id']}: Đọc sách", f"{water['id']}: Uống nước")


async def test_checking_in_leaves_the_list_as_it_was(tools, habits_user):
    """The block sits in the cached prefix: no streak or check-in may change it."""
    c = ctx(habits_user)
    habit = await tools.habits_create(c, name="Chạy bộ")
    before = await context()(c)

    await tools.habits_check_in(c, habit_id=habit["id"])

    assert await context()(c) == before


async def test_a_paused_row_is_marked_with_its_day_back(tools, habits_user):
    c = ctx(habits_user)
    run = await tools.habits_create(c, name="Run")
    read = await tools.habits_create(c, name="Read")
    swim = await tools.habits_create(c, name="Swim")
    await tools.habits_update(c, habit_id=run["id"], paused=True, resume_on=date(2026, 10, 12))
    await tools.habits_update(c, habit_id=read["id"], paused=True)

    [entry] = await context()(c)

    assert entry.columns == "id: name"
    assert entry.rows == (
        f"{run['id']}: Run (paused, back 2026-10-12)",
        f"{read['id']}: Read (paused)",
        f"{swim['id']}: Swim",
    )


async def test_without_a_zone_no_row_is_marked(tools, habits_user):
    c = ctx(habits_user)
    habit = await tools.habits_create(c, name="Run")
    await tools.habits_update(c, habit_id=habit["id"], paused=True)

    [entry] = await context()(ctx(habits_user, timezone=None))

    assert entry.rows == (f"{habit['id']}: Run",)
