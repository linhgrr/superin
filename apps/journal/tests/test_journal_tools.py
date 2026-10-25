import sys
from datetime import UTC, date, datetime

import pytest

from server.agent.dispatch import dispatch
from server.sdk import HINTS, AppContext, not_found

ZONE = "Asia/Ho_Chi_Minh"
RUN = "Finished the project and went for a run."
# Vietnamese with its diacritics, an emoji with a variation selector and a newline.
VIETNAMESE = "Hôm nay trời đẹp 🌤️ — đi bộ 5km.\nTối: đọc sách 📚 rất ổn"


def tools():
    return sys.modules["superin_apps.journal.service.tools"]


def ctx(user_id: str, timezone: str | None = ZONE) -> AppContext:
    return AppContext(user_id=user_id, app_id="journal", timezone=timezone)


async def test_write_saves_and_returns_a_card(journal_client, journal_user):
    out = await tools().journal_write(ctx(journal_user), RUN, "great", date(2026, 10, 5))
    card = out.pop("display")
    assert out["text"] == RUN and out["mood"] == "great" and out["day"] == "2026-10-05"
    assert card == {
        "app_id": "journal",
        "title": RUN,
        "params": {"entryId": out["id"], "mood": "great", "day": "2026-10-05", "excerpt": RUN, "event": "saved"},
    }


async def test_the_text_is_stored_byte_for_byte(journal_client, journal_user):
    t, c = tools(), ctx(journal_user)
    out = await t.journal_write(c, VIETNAMESE, "good", date(2026, 10, 5))
    assert out["text"].encode("utf-8") == VIETNAMESE.encode("utf-8")
    listed = await t.journal_list(c, month="2026-10")
    assert listed[0]["text"].encode("utf-8") == VIETNAMESE.encode("utf-8")


async def test_write_keeps_the_models_text_with_no_verbatim_check(journal_client, journal_user):
    # Contract v2 §3.4: no check reads the user's message; "the user's own words" is the description's instruction.
    t, c = tools(), ctx(journal_user)
    out = await t.journal_write(c, "Finished my project, then ran.", "good", date(2026, 10, 5))
    assert out["text"] == "Finished my project, then ran."
    updated = await t.journal_update(c, out["id"], text="hôm nay mệt quá")
    assert updated["text"] == "hôm nay mệt quá"


async def test_write_defaults_to_the_users_local_today(journal_client, journal_user, monkeypatch):
    t = tools()
    monkeypatch.setattr(t, "_today", lambda c: date(2026, 10, 31))
    assert (await t.journal_write(ctx(journal_user), RUN, "good"))["day"] == "2026-10-31"


async def test_today_is_the_zones_date_and_the_entry_lands_in_that_month(journal_client, journal_user, monkeypatch):
    # 2026-10-31 17:30 UTC is already 2026-11-01 00:30 in Ho Chi Minh City.
    t = tools()

    class Frozen(datetime):
        @classmethod
        def now(cls, tz=None):
            return datetime(2026, 10, 31, 17, 30, tzinfo=UTC).astimezone(tz)

    monkeypatch.setattr(t, "datetime", Frozen)
    c = ctx(journal_user)
    assert (await t.journal_write(c, RUN, "good"))["day"] == "2026-11-01"
    assert await t.journal_list(c, month="2026-10") == []
    assert [e["day"] for e in await t.journal_list(c)] == ["2026-11-01"]


async def test_without_a_zone_a_day_must_be_given(journal_client, journal_user):
    t = tools()
    no_zone = ctx(journal_user, timezone=None)
    assert await t.journal_write(no_zone, RUN, "good") == {"error": "timezone_unknown"}
    assert await t.journal_list(no_zone) == {"error": "timezone_unknown"}
    assert (await t.journal_write(no_zone, RUN, "good", date(2026, 10, 2)))["day"] == "2026-10-02"
    assert len(await t.journal_list(no_zone, month="2026-10")) == 1


async def test_tools_refuse_a_future_date_against_the_users_today(journal_client, journal_user, monkeypatch):
    t = tools()
    monkeypatch.setattr(t, "_today", lambda c: date(2026, 10, 5))
    c = ctx(journal_user)
    tomorrow = date(2026, 10, 6)
    assert await t.journal_write(c, RUN, "good", tomorrow) == {"error": "future_date"}
    ok = await t.journal_write(c, RUN, "good", date(2026, 10, 5))
    assert await t.journal_update(c, ok["id"], day=tomorrow) == {"error": "future_date"}
    assert (await t.journal_update(c, ok["id"], day=date(2026, 10, 4)))["day"] == "2026-10-04"
    # Moving an entry across months takes it out of the old month's list and into the new one.
    assert (await t.journal_update(c, ok["id"], day=date(2026, 9, 30)))["day"] == "2026-09-30"
    assert await t.journal_list(c, month="2026-10") == []
    assert [r["id"] for r in await t.journal_list(c, month="2026-09")] == [ok["id"]]


async def test_without_a_zone_the_bound_is_utc_today_plus_one(journal_client, journal_user, monkeypatch):
    t = tools()

    class Frozen(datetime):
        @classmethod
        def now(cls, tz=None):
            return datetime(2026, 10, 5, 12, 0, tzinfo=UTC).astimezone(tz)

    monkeypatch.setattr(t, "datetime", Frozen)
    c = ctx(journal_user, timezone=None)
    assert await t.journal_write(c, RUN, "good", date(2026, 10, 7)) == {"error": "future_date"}
    assert (await t.journal_write(c, RUN, "good", date(2026, 10, 6)))["day"] == "2026-10-06"


async def test_list_is_newest_first_scoped_to_a_month_and_capped(journal_client, journal_user):
    t = tools()
    c = ctx(journal_user)
    # September, so that no day is in the future whenever this runs.
    for i in range(1, 26):
        await t.journal_write(c, f"day {i}", "okay", date(2026, 9, i))
    await t.journal_write(c, "august", "okay", date(2026, 8, 31))
    assert [r["text"] for r in await t.journal_list(c, month="2026-09", limit=3)] == ["day 25", "day 24", "day 23"]
    assert len(await t.journal_list(c, month="2026-09")) == 10
    assert len(await t.journal_list(c, month="2026-09", limit=500)) == 20
    assert [r["text"] for r in await t.journal_list(c, month="2026-08")] == ["august"]


async def test_long_text_is_excerpted_in_the_list_and_on_the_card(journal_client, journal_user):
    t = tools()
    c = ctx(journal_user)
    long = "x" * 120 + "\n" + "y" * 300
    out = await t.journal_write(c, long, "low", date(2026, 10, 5))
    assert out["text"] == long  # the write's own row is whole: the user just dictated it
    excerpt = out["display"]["params"]["excerpt"]
    assert len(excerpt) == 200 and excerpt.endswith("…") and long.startswith(excerpt[:-1])
    title = out["display"]["title"]
    assert len(title) == 80 and title == "x" * 79 + "…"
    row = (await t.journal_list(c, month="2026-10"))[0]
    assert row["text"] == excerpt
    short = await t.journal_write(c, "y" * 200, "low", date(2026, 10, 4))
    assert short["display"]["params"]["excerpt"] == "y" * 200


async def test_update_changes_fields_and_cards_updated(journal_client, journal_user):
    t = tools()
    c = ctx(journal_user)
    saved = await t.journal_write(ctx(journal_user), RUN, "good", date(2026, 10, 5))
    out = await t.journal_update(c, saved["id"], text="went for a long run", mood="great")
    card = out.pop("display")
    assert out["text"] == "went for a long run" and out["mood"] == "great" and out["day"] == "2026-10-05"
    assert out["created_at"] == saved["created_at"]
    assert card["params"]["event"] == "updated" and card["params"]["mood"] == "great"


async def test_an_entry_miss_lists_the_newest_entries_with_a_total(journal_client, journal_user):
    t = tools()
    c = ctx(journal_user)
    assert await t.journal_update(c, "0" * 24, mood="bad") == not_found("entry", [])
    # September, so that no day is in the future whenever this runs.
    for i in range(1, 23):
        await t.journal_write(c, f"day {i}", "okay", date(2026, 9, i))
    for wrong in ("0" * 24, "garbage"):
        out = await t.journal_update(c, wrong, mood="bad")
        assert (out["error"], out["entity"], out["total"], out["hint"]) == ("not_found", "entry", 22, HINTS["entry"])
        # journal.list's order across every month; the text is the candidate's name.
        assert [r["name"] for r in out["candidates"]] == [f"day {i}" for i in range(22, 2, -1)]
    gone = await t.journal_delete(c, "0" * 24)
    assert set(gone["candidates"][0]) == {"id", "name", "mood", "day", "created_at", "updated_at"}
    assert gone["candidates"][0]["day"] == "2026-09-22"
    assert {r["mood"] for r in gone["candidates"]} == {"okay"}


async def test_another_users_tools_cannot_touch_my_entry(journal_client, journal_user):
    t = tools()
    saved = await t.journal_write(ctx(journal_user), RUN, "good", date(2026, 10, 5))
    other = ctx("someone-else")
    assert await t.journal_update(other, saved["id"], mood="bad") == not_found("entry", [])
    assert await t.journal_delete(other, saved["id"]) == not_found("entry", [])
    assert await t.journal_list(other, month="2026-10") == []


async def test_delete_removes_and_answers_the_stored_id(journal_client, journal_user):
    t = tools()
    c = ctx(journal_user)
    saved = await t.journal_write(c, RUN, "good", date(2026, 10, 5))
    assert await t.journal_delete(c, saved["id"].upper()) == {"deleted": saved["id"]}
    assert await t.journal_list(c, month="2026-10") == []


@pytest.mark.parametrize(
    "args",
    [
        {"text": "", "mood": "good"},
        {"text": "   ", "mood": "good"},
        {"text": "x" * 5001, "mood": "good"},
        {"text": "ok", "mood": "meh"},
        {"text": "ok", "mood": "good", "day": "yesterday"},
    ],
)
async def test_dispatch_rejects_what_rest_rejects(journal_client, journal_user, args):
    result = await dispatch(tools().journal_write.__tool__, ctx(journal_user), args)
    assert result.ok is False and result.error_code == "tool_invalid_arguments"


async def test_the_model_sees_mood_as_an_enum_and_is_told_to_keep_the_users_words(journal_client):
    tool = tools().journal_write.__tool__
    assert set(tool.params_schema["properties"]["mood"]["enum"]) == {"great", "good", "okay", "low", "bad"}
    assert tool.params_schema["required"] == ["text", "mood"]
    assert "the user's own words" in tool.description and "Never rewrite" in tool.description
    for t in tools().TOOLS:
        assert "verbatim" not in t.__tool__.description and t.__tool__.description.isascii()
    assert "leave it out for today" not in tools().journal_update.__tool__.description.lower()


async def test_four_tools_registered(journal_client):
    names = {t["name"] for t in (await journal_client.get("/v1/debug/tools")).json()}
    assert {"journal.write", "journal.list", "journal.update", "journal.delete"} <= names
