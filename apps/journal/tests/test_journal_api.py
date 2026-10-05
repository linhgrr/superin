import sys
import unicodedata
from datetime import date, datetime

import pytest

from server.tests.conftest import auth_headers

BASE = "/v1/apps/journal/entries"
# Vietnamese with its diacritics, an emoji with a variation selector, a newline, and two words
# spelled decomposed (NFD): none of it may be normalised on the way in or out.
VERBATIM = "Hôm nay trời đẹp 🌤️ — đi bộ 5km.\nTối: đọc sách 📚 " + unicodedata.normalize("NFD", "rất ổn")


def entry(**overrides) -> dict:
    body = {"text": "Finished the project and went for a run.", "mood": "great", "day": "2026-10-05"}
    return body | overrides


def restorable(row: dict) -> dict:
    """The restore body: the row DELETE returned, minus its id (which is the path)."""
    return {k: v for k, v in row.items() if k != "id"}


async def test_create_then_read_the_month(journal_client):
    created = await journal_client.post(BASE, json=entry())
    assert created.status_code == 201
    row = created.json()
    assert row["mood"] == "great" and row["day"] == "2026-10-05"
    assert row["created_at"] == row["updated_at"]
    month = (await journal_client.get(BASE, params={"month": "2026-10"})).json()
    assert month == {"items": [row]}


async def test_the_text_round_trips_byte_for_byte(journal_client):
    assert unicodedata.normalize("NFC", VERBATIM) != VERBATIM  # the NFD part is really there
    row = (await journal_client.post(BASE, json=entry(text=VERBATIM))).json()
    assert row["text"].encode("utf-8") == VERBATIM.encode("utf-8")
    listed = (await journal_client.get(BASE, params={"month": "2026-10"})).json()["items"][0]
    assert listed["text"].encode("utf-8") == VERBATIM.encode("utf-8")


async def test_outer_whitespace_is_trimmed_and_blank_is_refused(journal_client):
    row = (await journal_client.post(BASE, json=entry(text="  ran 5k \n"))).json()
    assert row["text"] == "ran 5k"
    assert (await journal_client.post(BASE, json=entry(text=" \n "))).status_code == 422


async def test_newest_day_first_then_newest_written_first(journal_client):
    first = (await journal_client.post(BASE, json=entry(text="morning", day="2026-10-05"))).json()
    older = (await journal_client.post(BASE, json=entry(text="back-dated", day="2026-10-02"))).json()
    second = (await journal_client.post(BASE, json=entry(text="evening", day="2026-10-05"))).json()
    month = (await journal_client.get(BASE, params={"month": "2026-10"})).json()
    assert [i["id"] for i in month["items"]] == [second["id"], first["id"], older["id"]]


async def test_month_bounds(journal_client):
    for day in ["2026-09-30", "2026-10-01", "2026-10-31", "2026-11-01"]:
        await journal_client.post(BASE, json=entry(day=day))
    october = (await journal_client.get(BASE, params={"month": "2026-10"})).json()
    assert [i["day"] for i in october["items"]] == ["2026-10-31", "2026-10-01"]


async def test_the_month_list_is_capped(journal_client, monkeypatch):
    monkeypatch.setattr(sys.modules["superin_apps.journal.service.api"], "MONTH_CAP", 2)
    for day in ["2026-10-01", "2026-10-02", "2026-10-03"]:
        await journal_client.post(BASE, json=entry(day=day))
    month = (await journal_client.get(BASE, params={"month": "2026-10"})).json()
    assert [i["day"] for i in month["items"]] == ["2026-10-03", "2026-10-02"]


@pytest.mark.parametrize(
    "bad",
    [
        {"text": ""},
        {"text": "x" * 5001},
        {"mood": "meh"},
        {"mood": "Great"},
        {"day": "2026-13-01"},
        {"day": "yesterday"},
    ],
)
async def test_create_rejects_invalid_fields(journal_client, bad):
    assert (await journal_client.post(BASE, json=entry(**bad))).status_code == 422


@pytest.mark.parametrize("bad", [{"text": "  "}, {"text": "x" * 5001}])
async def test_patch_rejects_invalid_text(journal_client, bad):
    row = (await journal_client.post(BASE, json=entry())).json()
    assert (await journal_client.patch(f"{BASE}/{row['id']}", json=bad)).status_code == 422


async def test_five_thousand_characters_fit(journal_client):
    assert (await journal_client.post(BASE, json=entry(text="x" * 5000))).status_code == 201


@pytest.mark.parametrize("month", ["2026-1", "2026-13", "26-10", "october"])
async def test_month_must_be_yyyy_mm(journal_client, month):
    assert (await journal_client.get(BASE, params={"month": month})).status_code == 422


async def test_patch_changes_only_given_fields_and_stamps_updated_at(journal_client):
    row = (await journal_client.post(BASE, json=entry())).json()
    patched = await journal_client.patch(f"{BASE}/{row['id']}", json={"mood": "good", "day": "2026-10-04"})
    assert patched.status_code == 200
    body = patched.json()
    assert body | {"updated_at": None} == row | {"mood": "good", "day": "2026-10-04", "updated_at": None}
    assert datetime.fromisoformat(body["updated_at"]) >= datetime.fromisoformat(row["updated_at"])


async def test_an_empty_patch_changes_nothing(journal_client):
    row = (await journal_client.post(BASE, json=entry())).json()
    assert (await journal_client.patch(f"{BASE}/{row['id']}", json={})).json() == row


async def test_patch_unknown_or_malformed_is_404(journal_client):
    assert (await journal_client.patch(f"{BASE}/{'0' * 24}", json={"mood": "bad"})).status_code == 404
    assert (await journal_client.patch(f"{BASE}/nope", json={"mood": "bad"})).status_code == 404


async def test_delete_returns_the_row_and_restore_keeps_its_id_and_times(journal_client):
    row = (await journal_client.post(BASE, json=entry(text=VERBATIM))).json()
    deleted = await journal_client.delete(f"{BASE}/{row['id']}")
    assert deleted.status_code == 200 and deleted.json() == row
    assert (await journal_client.delete(f"{BASE}/{row['id']}")).status_code == 404
    assert (await journal_client.get(BASE, params={"month": "2026-10"})).json()["items"] == []
    restored = await journal_client.post(f"{BASE}/{row['id']}/restore", json=restorable(deleted.json()))
    assert restored.status_code == 200 and restored.json() == row
    assert (await journal_client.get(BASE, params={"month": "2026-10"})).json()["items"] == [row]
    again = await journal_client.post(f"{BASE}/{row['id']}/restore", json=restorable(row))
    assert again.status_code == 404


async def test_delete_returns_the_row_as_edited_so_undo_keeps_the_edit(journal_client):
    row = (await journal_client.post(BASE, json=entry())).json()
    assert (await journal_client.patch(f"{BASE}/{row['id']}", json={"text": "Edited."})).status_code == 200
    gone = (await journal_client.delete(f"{BASE}/{row['id']}")).json()
    assert gone["text"] == "Edited."
    assert (await journal_client.post(f"{BASE}/{row['id']}/restore", json=restorable(gone))).status_code == 200
    month = (await journal_client.get(BASE, params={"month": "2026-10"})).json()
    assert [i["text"] for i in month["items"]] == ["Edited."]


def _without_request_id(resp) -> dict:
    body = resp.json()
    body["error"].pop("request_id", None)
    return body


async def test_restore_never_confirms_an_id(journal_client, entitled_user):
    other = await entitled_user("dev-journal-other")
    mine = (await journal_client.post(BASE, json=entry())).json()
    body = restorable(mine)
    never = await journal_client.post(f"{BASE}/{'0' * 24}/restore", json=body)
    own_live = await journal_client.post(f"{BASE}/{mine['id']}/restore", json=body)
    theirs_live = await journal_client.post(f"{BASE}/{mine['id']}/restore", json=body, headers=other)
    assert (await journal_client.delete(f"{BASE}/{mine['id']}")).status_code == 200
    theirs_deleted = await journal_client.post(f"{BASE}/{mine['id']}/restore", json=body, headers=other)
    for resp in (never, own_live, theirs_live, theirs_deleted):
        assert resp.status_code == 404
        assert _without_request_id(resp) == _without_request_id(never)
    assert never.json()["error"]["code"] == "journal_not_found"
    # The squat attempt created nothing, and the owner's Undo still works.
    assert (await journal_client.get(BASE, params={"month": "2026-10"}, headers=other)).json()["items"] == []
    back = await journal_client.post(f"{BASE}/{mine['id']}/restore", json=body)
    assert back.status_code == 200 and back.json()["id"] == mine["id"]


async def test_restore_rejects_a_malformed_id(journal_client):
    row = (await journal_client.post(BASE, json=entry())).json()
    assert (await journal_client.post(f"{BASE}/nope/restore", json=restorable(row))).status_code == 422


async def test_users_never_see_or_touch_each_others_entries(journal_client, entitled_user):
    row = (await journal_client.post(BASE, json=entry())).json()
    other = await entitled_user("dev-journal-other")
    assert (await journal_client.get(BASE, params={"month": "2026-10"}, headers=other)).json() == {"items": []}
    assert (await journal_client.patch(f"{BASE}/{row['id']}", json={"mood": "bad"}, headers=other)).status_code == 404
    assert (await journal_client.delete(f"{BASE}/{row['id']}", headers=other)).status_code == 404
    assert (await journal_client.get(BASE, params={"month": "2026-10"})).json()["items"] == [row]


async def test_install_is_refused_without_premium(journal_client):
    resp = await journal_client.post("/v1/store/apps/journal/install", headers=auth_headers(user_id="dev-free"))
    assert resp.status_code == 403


async def test_routes_require_install(journal_client):
    resp = await journal_client.get(BASE, params={"month": "2026-10"}, headers=auth_headers(user_id="dev-nobody"))
    assert resp.status_code == 403


async def test_month_helpers(journal_client):
    # Through sys.modules, as Expenses' tests do: the loader imports the plugin as
    # superin_apps.journal.service once the app (the fixture) is up.
    entries = sys.modules["superin_apps.journal.service.entries"]
    assert entries.month_range("2026-12") == (date(2026, 12, 1), date(2027, 1, 1))
    assert entries.month_range("2026-02") == (date(2026, 2, 1), date(2026, 3, 1))
    assert entries.month_of(date(2026, 3, 9)) == "2026-03"
