import sys
import unicodedata
from datetime import UTC, date, datetime
from typing import get_args

import pytest

from server.agent.dispatch import DEFAULT_MAX_RESULT_CHARS, dispatch
from server.sdk import CONFIRM_HINT, HINTS, SEARCH_MISS, AppContext, not_found
from server.tests.confirming import check_deletes_a_set, confirmed, in_chat, refusals

ZONE = "Asia/Ho_Chi_Minh"
RUN = "Finished the project and went for a run."
# Vietnamese with its diacritics, an emoji with a variation selector and a newline.
VIETNAMESE = "Hôm nay trời đẹp 🌤️ — đi bộ 5km.\nTối: đọc sách 📚 rất ổn"


def tools():
    return sys.modules["superin_apps.journal.service.tools"]


def models():
    return sys.modules["superin_apps.journal.service.models"]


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
    listed = (await t.journal_list(c, month="2026-10"))["entries"]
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
    assert (await t.journal_list(c, month="2026-10"))["entries"] == []
    assert [e["day"] for e in (await t.journal_list(c))["entries"]] == ["2026-11-01"]


async def test_without_a_zone_a_day_must_be_given(journal_client, journal_user):
    t = tools()
    no_zone = ctx(journal_user, timezone=None)
    assert await t.journal_write(no_zone, RUN, "good") == {"error": "timezone_unknown"}
    assert await t.journal_list(no_zone) == {"error": "timezone_unknown"}
    assert (await t.journal_write(no_zone, RUN, "good", date(2026, 10, 2)))["day"] == "2026-10-02"
    assert len((await t.journal_list(no_zone, month="2026-10"))["entries"]) == 1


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
    assert (await t.journal_list(c, month="2026-10"))["entries"] == []
    assert [r["id"] for r in (await t.journal_list(c, month="2026-09"))["entries"]] == [ok["id"]]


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
    assert [r["text"] for r in (await t.journal_list(c, month="2026-09", limit=3))["entries"]] == [
        "day 25",
        "day 24",
        "day 23",
    ]
    assert len((await t.journal_list(c, month="2026-09"))["entries"]) == 10
    assert len((await t.journal_list(c, month="2026-09", limit=500))["entries"]) == t.LIST_CAP
    assert [r["text"] for r in (await t.journal_list(c, month="2026-08"))["entries"]] == ["august"]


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
    row = (await t.journal_list(c, month="2026-10"))["entries"][0]
    assert row["text"] == excerpt and row["truncated"] is True
    short = await t.journal_write(c, "y" * 200, "low", date(2026, 10, 4))
    assert (await t.journal_list(c, month="2026-10"))["entries"][1]["truncated"] is False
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
        # journal.list's order across every month; the text is the candidate's name. MISS_ROWS (19), not 20: 20 rows
        # at every field's cap would pass the result cap (audit A1 §1.4).
        assert [r["name"] for r in out["candidates"]] == [f"day {i}" for i in range(22, 3, -1)]
    gone = await t.journal_delete(c, ["0" * 24])
    first = gone["candidates"][0]
    assert list(first) == ["id", "name", "mood", "day", "created_at", "updated_at", "truncated"]
    assert first["truncated"] is False
    assert gone["candidates"][0]["day"] == "2026-09-22"
    assert {r["mood"] for r in gone["candidates"]} == {"okay"}


async def test_another_users_tools_cannot_touch_my_entry(journal_client, journal_user):
    t = tools()
    saved = await t.journal_write(ctx(journal_user), RUN, "good", date(2026, 10, 5))
    other = ctx("someone-else")
    assert await t.journal_update(other, saved["id"], mood="bad") == not_found("entry", [])
    assert await t.journal_delete(other, [saved["id"]]) == not_found("entry", []) | {"ids": [saved["id"]]}
    assert (await t.journal_list(other, month="2026-10"))["entries"] == []


async def test_delete_removes_and_answers_the_stored_id(journal_client, journal_user):
    t = tools()
    c = ctx(journal_user)
    saved = await t.journal_write(c, RUN, "good", date(2026, 10, 5))
    assert await confirmed(t.journal_delete, c, [saved["id"].upper()]) == {
        "deleted": [{"id": saved["id"], "name": RUN, "day": "2026-10-05"}]
    }
    assert (await t.journal_list(c, month="2026-10"))["entries"] == []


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


async def test_five_tools_registered(journal_client):
    names = {t["name"] for t in (await journal_client.get("/v1/debug/tools")).json()}
    assert {"journal.write", "journal.list", "journal.get", "journal.update", "journal.delete"} <= names


EXCERPT_SENT = (
    "That is the list's excerpt, not the whole entry. To change some words use journal.replace; to rewrite it, read"
    " it with journal.get and send the whole new text; to add to it, use append."
)
LONG = " ".join(["Sang nay troi dep, toi di bo quanh ho."] * 30)  # 1,169 characters


async def test_get_reads_the_whole_entry_and_a_miss_lists_candidates(journal_client, journal_user):
    t, c = tools(), ctx(journal_user)
    whole = "Hôm nay " + "y" * 4990
    saved = await t.journal_write(c, whole, "good", date(2026, 10, 5))
    out = await t.journal_get(c, saved["id"].upper())
    assert out == {k: v for k, v in saved.items() if k != "display"}
    assert out["text"] == whole and "truncated" not in out
    miss = await t.journal_get(c, "0" * 24)
    assert (miss["error"], miss["entity"], miss["hint"]) == ("not_found", "entry", HINTS["entry"])
    assert [(r["id"], len(r["name"]), r["truncated"]) for r in miss["candidates"]] == [(saved["id"], 200, True)]
    assert await t.journal_get(ctx("someone-else"), saved["id"]) == not_found("entry", [])
    assert t.journal_get.__tool__.read_only is True


async def test_sending_the_lists_excerpt_back_writes_nothing(journal_client, journal_user):
    t, c = tools(), ctx(journal_user)
    saved = await t.journal_write(c, LONG, "good", date(2026, 10, 5))
    row = (await t.journal_list(c, month="2026-10"))["entries"][0]
    assert row["truncated"] is True
    assert await t.journal_update(c, saved["id"], text=row["text"]) == {"error": "excerpt_sent", "hint": EXCERPT_SENT}
    assert (await t.journal_get(c, saved["id"]))["text"] == LONG
    # The guard is exact: an edited excerpt still gets through (the exact replace that fixes it is wave 2).
    edited = row["text"].replace("dep", "xau", 1)
    assert (await t.journal_update(c, saved["id"], text=edited))["text"] == edited
    # A short entry's row is the whole text: sending it back is an ordinary edit.
    short = await t.journal_write(c, "y" * 200, "low", date(2026, 10, 4))
    assert (await t.journal_update(c, short["id"], text="y" * 200))["text"] == "y" * 200


async def test_append_adds_the_users_words_on_a_new_line_and_checks_the_whole(journal_client, journal_user):
    t, c = tools(), ctx(journal_user)
    saved = await t.journal_write(c, LONG, "good", date(2026, 10, 5))
    out = await t.journal_update(c, saved["id"], append="toi di ngu som")
    card = out.pop("display")
    assert out["text"] == LONG + "\ntoi di ngu som" and card["params"]["event"] == "updated"
    full = await t.journal_write(c, "z" * 4990, "okay", date(2026, 10, 4))
    # Exactly the cap fits; one character more is too_long, and nothing is written.
    assert len((await t.journal_update(c, full["id"], append="a" * 9))["text"]) == 5000
    assert await t.journal_update(c, full["id"], append="b") == {"error": "too_long"}
    assert len((await t.journal_get(c, full["id"]))["text"]) == 5000
    # An empty stored text (no client writes one, but the row allows it) takes append alone.
    m = models()
    blank = await m.Entry(user_id=journal_user, text="", mood="okay", day=date(2026, 10, 3)).insert()
    assert (await t.journal_update(c, str(blank.id), append="first words"))["text"] == "first words"


async def test_update_checks_run_in_the_specs_order(journal_client, journal_user, monkeypatch):
    t = tools()
    monkeypatch.setattr(t, "_today", lambda c: date(2026, 10, 5))
    c = ctx(journal_user)
    saved = await t.journal_write(c, LONG, "good", date(2026, 10, 5))
    excerpt = (await t.journal_list(c, month="2026-10"))["entries"][0]["text"]
    tomorrow = date(2026, 10, 6)
    # future_date, then text_and_append, then the miss, then excerpt_sent (audit A1 §1.2).
    assert await t.journal_update(c, "0" * 24, text="a", append="b", day=tomorrow) == {"error": "future_date"}
    assert await t.journal_update(c, "0" * 24, text="a", append="b") == {"error": "text_and_append"}
    assert await t.journal_update(c, saved["id"], text="a", append="b") == {"error": "text_and_append"}
    assert (await t.journal_update(c, "0" * 24, text=excerpt))["error"] == "not_found"
    assert (await t.journal_update(c, saved["id"], text=excerpt))["error"] == "excerpt_sent"


async def test_a_full_list_and_a_full_miss_fit_the_dispatchers_cap(journal_client, journal_user):
    # Audit A1 §1.4, measured as Notes' test_a_full_page_of_search_results_fits_the_dispatchers_cap: every field at its
    # cap on every row, serialized by dispatch itself, so a new field or a raised cap re-runs the measure.
    t, m = tools(), models()
    text_cap = m.EntryText.__metadata__[0].max_length
    longest_mood = max(get_args(m.Mood), key=len)
    await m.Entry.insert_many(
        [
            m.Entry(user_id=journal_user, text="ệ" * text_cap, mood=longest_mood, day=date(2026, 9, d))
            for d in range(1, 26)
        ]
    )
    c = ctx(journal_user)
    listed = await dispatch(t.journal_list.__tool__, c, {"month": "2026-09", "limit": t.LIST_CAP})
    assert len(listed.payload["entries"]) == t.LIST_CAP, "the page must be full, or this measures nothing"
    assert listed.ok and not listed.truncated and len(listed.serialized) <= DEFAULT_MAX_RESULT_CHARS
    miss = await dispatch(t.journal_update.__tool__, c, {"entry_id": "0" * 24, "mood": "bad"})
    assert miss.error_code == "not_found" and len(miss.payload["candidates"]) == t.MISS_ROWS
    assert miss.payload["total"] == 25 and not miss.truncated
    whole = await dispatch(t.journal_get.__tool__, c, {"entry_id": listed.payload["entries"][0]["id"]})
    assert len(whole.payload["text"]) == text_cap and not whole.truncated
    # A delete of 20 missed ids of 64 characters echoes them beside the candidates, still under the cap.
    missed = [f"{i:02d}" + "m" * 62 for i in range(20)]
    gone = await dispatch(t.journal_delete.__tool__, c, {"entry_ids": missed})
    assert gone.error_code == "not_found" and gone.payload["ids"] == missed and gone.payload["candidates"]
    assert not gone.truncated and len(gone.serialized) <= DEFAULT_MAX_RESULT_CHARS


async def test_the_descriptions_send_the_model_to_get_before_rewriting_a_truncated_entry(journal_client):
    t = tools()
    get = t.journal_get.__tool__.description
    assert get.startswith("Read one journal entry in full by its id (from journal.list or journal.write's result)")
    assert "Call it before changing the text of an entry whose list row is truncated." in get
    listing = t.journal_list.__tool__.description
    assert "A row with truncated true is an excerpt; journal.get has the whole text." in listing
    update = t.journal_update.__tool__.description
    for phrase in (
        "text replaces the whole entry: use it only to rewrite all of it.",
        'To change a word or a sentence in it ("sua chu met thanh vui", "change tired to happy"), use journal.replace',
        "When the entry's list row is truncated, read it with journal.get first and send the whole new text, never"
        " the excerpt.",
        "To add to an entry, use append (the user's added words; it goes at the end on a new line).",
        "Leave out what stays the same.",
        "excerpt_sent",
        "text_and_append",
        "too_long",
        "future_date",
        "not_found lists the newest entries as candidates",
        "Never rewrite, summarize, correct, translate or add to them.",
    ):
        assert phrase in update, phrase
    replace = t.journal_replace.__tool__.description
    for phrase in (
        "by its id (from journal.list)",
        "it never needs the whole text.",
        "old must be in the entry once; all=true changes every place it is.",
        "not_in_entry",
        "ambiguous",
        "empty",
        "too_long",
        "not_found lists the newest entries as candidates",
    ):
        assert phrase in replace, phrase
    for fn in t.TOOLS:
        assert fn.__tool__.description.isascii()


async def test_delete_asks_first_with_the_entry_and_refuses_a_bad_token(journal_client, journal_user):
    t, c = tools(), ctx(journal_user)
    saved = await t.journal_write(c, RUN, "good", date(2026, 10, 5))
    asked = await t.journal_delete(in_chat(c, "t1"), [saved["id"]])
    assert (asked["error"], asked["target"]) == (
        "confirm_needed",
        {"entries": [{"id": saved["id"], "name": RUN, "day": "2026-10-05"}]},
    )
    assert asked["hint"] == CONFIRM_HINT
    assert [r["error"] for r in await refusals(t.journal_delete, c, [saved["id"]])] == ["confirm_needed"] * 2
    assert len((await t.journal_list(c, month="2026-10"))["entries"]) == 1


async def test_q_searches_the_last_12_months_by_default_with_a_total(journal_client, journal_user, monkeypatch):
    """Tool contract v2 §6: no month means this month and the 11 before it, on the whole text, folded."""
    t, c = tools(), ctx(journal_user)
    monkeypatch.setattr(t, "_today", lambda ctx: date(2026, 10, 27))
    recent = await t.journal_write(c, "Đi Đà Lạt với cả nhà", "great", date(2026, 10, 5))
    edge = await t.journal_write(c, "Lần đầu tới ĐÀ LẠT", "good", date(2025, 11, 1))
    await t.journal_write(c, "Đà Lạt năm ngoái", "good", date(2025, 10, 31))
    await t.journal_write(c, "Ở nhà đọc sách", "okay", date(2026, 10, 6))

    found = await t.journal_list(c, q="da lat")

    assert [e["id"] for e in found["entries"]] == [recent["id"], edge["id"]] and found["total"] == 2
    one = await t.journal_list(c, q="da lat", limit=1)
    assert [e["id"] for e in one["entries"]] == [recent["id"]] and one["total"] == 2


async def test_q_with_a_month_searches_only_that_month(journal_client, journal_user):
    t, c = tools(), ctx(journal_user)
    await t.journal_write(c, "Chạy 5km", "good", date(2026, 9, 12))
    october = await t.journal_write(c, "Chạy 10km", "great", date(2026, 10, 2))

    found = await t.journal_list(c, month="2026-10", q="chay")

    assert [e["id"] for e in found["entries"]] == [october["id"]] and found["total"] == 1


async def test_q_matches_past_the_list_excerpt(journal_client, journal_user):
    t, c = tools(), ctx(journal_user)
    long = await t.journal_write(c, "a" * 300 + " cuối bài có chữ hoa sen", "okay", date(2026, 10, 2))

    found = await t.journal_list(c, month="2026-10", q="hoa sen")

    assert [(e["id"], e["truncated"]) for e in found["entries"]] == [(long["id"], True)]


async def test_a_q_that_matches_nothing_lists_the_newest_entries_with_the_search_hint(journal_client, journal_user):
    t, c = tools(), ctx(journal_user)
    await t.journal_write(c, RUN, "great", date(2026, 10, 5))

    missed = await t.journal_list(c, month="2026-10", q="biển")

    assert (missed["error"], missed["entity"], missed["hint"]) == ("not_found", "entry", SEARCH_MISS)
    assert [row["name"] for row in missed["candidates"]] == [RUN]


async def test_replace_changes_one_passage_of_a_long_entry_and_cards_it(journal_client, journal_user):
    t, c = tools(), ctx(journal_user)
    text = LONG + " Chieu ve toi thay mệt."
    saved = await t.journal_write(c, text, "good", date(2026, 10, 5))

    out = await t.journal_replace(c, saved["id"], old="mệt", new="vui")

    card = out.pop("display")
    assert out["text"] == LONG + " Chieu ve toi thay vui." and out["replaced"] == 1
    assert (out["mood"], out["day"], out["created_at"]) == ("good", "2026-10-05", saved["created_at"])
    assert card["params"]["event"] == "updated"
    assert (await t.journal_get(c, saved["id"]))["text"] == out["text"]


async def test_replace_finds_an_unmarked_old_and_keeps_the_rest_of_the_marks(journal_client, journal_user):
    t, c = tools(), ctx(journal_user)
    saved = await t.journal_write(c, "Hôm nay Mệt quá, đi ngủ sớm", "low", date(2026, 10, 5))

    out = await t.journal_replace(c, saved["id"], old="met qua", new="vui lắm")

    assert out["text"] == "Hôm nay vui lắm, đi ngủ sớm"
    # A marked old is matched as written: "mệt" is not "Mệt".
    same = await t.journal_write(c, "Mệt quá", "low", date(2026, 10, 5))
    assert (await t.journal_replace(c, same["id"], old="mệt", new="vui"))["error"] == "not_in_entry"


async def test_replace_asks_for_a_longer_old_or_all_when_old_is_there_twice(journal_client, journal_user):
    t, c = tools(), ctx(journal_user)
    saved = await t.journal_write(c, "Sáng mệt, chiều cũng mệt", "low", date(2026, 10, 5))

    twice = await t.journal_replace(c, saved["id"], old="mệt", new="vui")

    assert (twice["error"], twice["count"]) == ("ambiguous", 2) and "all=true" in twice["hint"]
    assert (await t.journal_get(c, saved["id"]))["text"] == "Sáng mệt, chiều cũng mệt"
    longer = await t.journal_replace(c, saved["id"], old="chiều cũng mệt", new="chiều thì vui")
    assert longer["text"] == "Sáng mệt, chiều thì vui"
    every = await t.journal_replace(c, saved["id"], old="vui", new="ổn", all=True)
    assert (every["text"], every["replaced"]) == ("Sáng mệt, chiều thì ổn", 1)


async def test_replace_with_all_changes_every_match(journal_client, journal_user):
    t, c = tools(), ctx(journal_user)
    saved = await t.journal_write(c, "Sáng mệt, chiều cũng mệt", "low", date(2026, 10, 5))

    out = await t.journal_replace(c, saved["id"], old="met", new="vui", all=True)

    assert (out["text"], out["replaced"]) == ("Sáng vui, chiều cũng vui", 2)


async def test_replace_refuses_what_it_cannot_do_and_writes_nothing(journal_client, journal_user):
    t, c = tools(), ctx(journal_user)
    saved = await t.journal_write(c, "Đi chạy bộ", "good", date(2026, 10, 5))

    missing = await t.journal_replace(c, saved["id"], old="bơi", new="đạp xe")
    assert missing == {"error": "not_in_entry", "hint": NOT_IN_ENTRY}
    assert (await t.journal_replace(c, saved["id"], old="Đi chạy bộ", new=" "))["error"] == "empty"
    assert (await t.journal_replace(c, saved["id"], old="bộ", new="y" * 5000)) == {"error": "too_long"}
    assert (await t.journal_get(c, saved["id"]))["text"] == "Đi chạy bộ"
    miss = await t.journal_replace(ctx("someone-else"), saved["id"], old="bộ", new="b")
    assert (miss["error"], miss["entity"]) == ("not_found", "entry")


async def test_replace_can_delete_a_passage(journal_client, journal_user):
    t, c = tools(), ctx(journal_user)
    saved = await t.journal_write(c, "Đi chạy bộ rất xa", "good", date(2026, 10, 5))

    assert (await t.journal_replace(c, saved["id"], old=" rất", new=""))["text"] == "Đi chạy bộ xa"


NOT_IN_ENTRY = (
    "old is not in the entry. Read it with journal.get and copy the words as they are stored, or ask the user."
)


async def test_replace_matches_a_decomposed_entry_as_it_shows(journal_client, journal_user):
    # Unikey's "Unicode to hop" types decomposed marks; the model copies them back composed.
    t, c = tools(), ctx(journal_user)
    saved = await t.journal_write(c, unicodedata.normalize("NFD", "Hôm nay mệt quá"), "low", date(2026, 10, 5))

    out = await t.journal_replace(c, saved["id"], old="mệt", new="vui")

    assert out["text"] == "Hôm nay vui quá"


async def test_replace_refuses_a_result_past_the_cap_before_building_it(journal_client, journal_user):
    t, c = tools(), ctx(journal_user)
    saved = await t.journal_write(c, "a" * 4000, "okay", date(2026, 10, 5))

    out = await t.journal_replace(c, saved["id"], old="a", new="b" * 5000, all=True)

    assert out == {"error": "too_long"}
    assert (await t.journal_get(c, saved["id"]))["text"] == "a" * 4000
    # The one-pass build keeps the text between the matches.
    many = await t.journal_write(c, "x-y-z", "okay", date(2026, 10, 5))
    assert (await t.journal_replace(c, many["id"], old="-", new=" + ", all=True))["text"] == "x + y + z"


async def test_a_range_counts_moods_and_days_over_every_entry_not_only_the_rows(journal_client, journal_user):
    # Range-reads spec §3: 30 entries over 10 days, rows capped, the counts cover all of them.
    t, c = tools(), ctx(journal_user)
    for i in range(30):
        await t.journal_write(c, f"entry {i}", "good" if i % 3 else "low", date(2026, 10, 1 + i % 10))
    await t.journal_write(c, "outside", "bad", date(2026, 10, 20))

    out = await t.journal_list(c, from_day=date(2026, 10, 1), to_day=date(2026, 10, 10), limit=5)

    assert (out["from_day"], out["to_day"]) == ("2026-10-01", "2026-10-10")
    assert len(out["entries"]) == 5 and out["total"] == 30 and out["days_written"] == 10
    assert out["moods"] == {"great": 0, "good": 20, "okay": 0, "low": 10, "bad": 0}
    assert "complete" not in out


async def test_an_empty_range_answers_zeros_not_a_miss(journal_client, journal_user):
    out = await tools().journal_list(ctx(journal_user), from_day=date(2026, 1, 1), to_day=date(2026, 1, 7))
    assert out["entries"] == [] and out["total"] == 0 and out["days_written"] == 0
    assert out["moods"] == {"great": 0, "good": 0, "okay": 0, "low": 0, "bad": 0}


async def test_a_month_answers_its_days_and_the_default_is_this_month(journal_client, journal_user, monkeypatch):
    t, c = tools(), ctx(journal_user)
    monkeypatch.setattr(t, "_today", lambda ctx: date(2026, 10, 27))
    await t.journal_write(c, "a", "great", date(2026, 10, 5))
    await t.journal_write(c, "b", "okay", date(2026, 9, 5))

    out = await t.journal_list(c)

    assert (out["from_day"], out["to_day"], out["total"]) == ("2026-10-01", "2026-10-31", 1)
    assert out["moods"]["great"] == 1 and out["days_written"] == 1


async def test_a_bad_period_is_refused(journal_client, journal_user):
    t, c = tools(), ctx(journal_user)
    both = await t.journal_list(c, month="2026-10", from_day=date(2026, 10, 1))
    assert both["error"] == "invalid_range"
    assert (await t.journal_list(c, to_day=date(2026, 10, 1)))["error"] == "invalid_range"
    assert (await t.journal_list(c, from_day=date(2026, 10, 2), to_day=date(2026, 10, 1)))["error"] == "invalid_range"
    no_zone = ctx(journal_user, None)
    assert await t.journal_list(no_zone, from_day=date(2026, 10, 1)) == {"error": "timezone_unknown"}


async def test_q_with_a_range_counts_only_the_matches_and_names_the_search_span(
    journal_client, journal_user, monkeypatch
):
    t, c = tools(), ctx(journal_user)
    monkeypatch.setattr(t, "_today", lambda ctx: date(2026, 10, 27))
    await t.journal_write(c, "Đi Đà Lạt", "great", date(2026, 10, 5))
    await t.journal_write(c, "Lại Đà Lạt", "great", date(2026, 10, 5))
    await t.journal_write(c, "Ở nhà", "low", date(2026, 10, 6))

    ranged = await t.journal_list(c, q="da lat", from_day=date(2026, 10, 1), to_day=date(2026, 10, 7))
    assert (ranged["total"], ranged["days_written"], ranged["moods"]["great"], ranged["moods"]["low"]) == (2, 1, 2, 0)
    unbounded = await t.journal_list(c, q="da lat")
    assert (unbounded["from_day"], unbounded["to_day"]) == ("2025-11-01", "2026-10-31")


async def test_a_q_scan_that_hits_the_cap_says_it_is_incomplete(journal_client, journal_user, monkeypatch):
    t, c = tools(), ctx(journal_user)
    monkeypatch.setattr(t, "SCAN_CAP", 2)
    for d in (1, 2, 3):
        await t.journal_write(c, "walk", "good", date(2026, 10, d))

    out = await t.journal_list(c, month="2026-10", q="walk")

    assert out["total"] == 2 and out["complete"] is False


async def test_journal_delete_takes_a_set_behind_one_confirm(journal_client, journal_user):
    t, c = tools(), ctx(journal_user)

    async def make(n):
        return (await t.journal_write(c, f"entry {n}", "good", date(2026, 10, 1 + n)))["id"]

    async def live(ids):
        return {i for i in ids if await c.repo(models().Entry).get(i) is not None}

    await check_deletes_a_set(t.journal_delete, c, "entry_ids", make, live, "entry")
