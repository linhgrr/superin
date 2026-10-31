import asyncio
import json
import sys
import unicodedata
from datetime import timedelta

import pytest

from server.agent.dispatch import DEFAULT_MAX_RESULT_CHARS, dispatch
from server.models import Entitlement, UserApp
from server.sdk import CONFIRM_HINT, HINTS, AppContext, not_found, utc_now
from server.tests.confirming import check_deletes_a_set, confirmed, in_chat, refusals
from server.tests.conftest import auth_headers

NOTES = "/v1/apps/notes/notes"


def _models():
    """The plugin's own models module, under the name the loader imported it as.

    Reached through `sys.modules` the way todo's tests do rather than imported at
    the top of this file: `apps/` is not a package, so the only name the module
    exists under is the one `server/loader.py` gave it at app startup -- which
    means after the fixture has built the app.
    """
    return sys.modules["superin_apps.notes.service.models"]


def _tools():
    return sys.modules["superin_apps.notes.service.tools"]


async def _create(client, headers=None, **fields):
    resp = await client.post(NOTES, json=fields, **({"headers": headers} if headers else {}))
    assert resp.status_code == 201, resp.text
    return resp.json()


# ---------------------------------------------------------------- CRUD


async def test_notes_crud(notes_client):
    note = await _create(notes_client, title="Họp thứ ba", body="mang laptop", tags=["work"])
    assert note["title"] == "Họp thứ ba"
    assert note["body"] == "mang laptop"
    assert note["tags"] == ["work"]
    note_id = note["id"]

    listed = (await notes_client.get(NOTES)).json()
    assert [n["id"] for n in listed["items"]] == [note_id]

    updated = (await notes_client.patch(f"{NOTES}/{note_id}", json={"body": "mang cả sạc"})).json()
    assert updated["body"] == "mang cả sạc"
    # The fields the PATCH did not name are untouched -- `None` in NoteUpdate
    # means "leave it alone", not "clear it".
    assert updated["title"] == "Họp thứ ba"
    assert updated["tags"] == ["work"]

    assert (await notes_client.delete(f"{NOTES}/{note_id}")).status_code == 204
    assert (await notes_client.get(NOTES)).json() == {"items": [], "next_cursor": None}


async def test_a_never_edited_note_reports_equal_timestamps(notes_client):
    # created_at == updated_at is how a reader tells an untouched note from an edited one.
    # No client reads createdAt today -- checked, not assumed -- so this pins the row's
    # shape rather than a rendering. Killed by moving create_note's second read after the
    # insert; NOT by splitting it into two adjacent utc_now() calls, which tie at
    # millisecond resolution, so the comment above create_note must not claim otherwise.
    note = await _create(notes_client, title="mới")
    assert note["created_at"] == note["updated_at"]


async def test_patch_bumps_updated_at_even_when_nothing_changed(notes_client):
    # update_note bumps unconditionally, and the empty PATCH is the only way to
    # observe that: "the user touched this note" is what the list ordering is
    # about, so it must not be conditional on a field having a new value.
    note = await _create(notes_client, title="chạm")
    touched = (await notes_client.patch(f"{NOTES}/{note['id']}", json={})).json()
    assert touched["updated_at"] > note["updated_at"]
    assert touched["created_at"] == note["created_at"]


async def test_concurrent_partial_updates_preserve_disjoint_fields(notes_client):
    note = await _create(notes_client, title="Old", body="Old body")

    title, body = await asyncio.gather(
        notes_client.patch(f"{NOTES}/{note['id']}", json={"title": "New"}),
        notes_client.patch(f"{NOTES}/{note['id']}", json={"body": "New body"}),
    )

    assert title.status_code == body.status_code == 200
    stored = next(item for item in (await notes_client.get(NOTES)).json()["items"] if item["id"] == note["id"])
    assert stored["title"] == "New"
    assert stored["body"] == "New body"


async def test_an_edit_moves_the_note_back_to_the_top(notes_client):
    # The whole reason the list sorts by updated_at rather than created_at, and
    # the reason the compound index leads with it.
    old = await _create(notes_client, title="cũ")
    await _create(notes_client, title="mới")
    await notes_client.patch(f"{NOTES}/{old['id']}", json={"body": "vừa sửa"})

    listed = (await notes_client.get(NOTES)).json()
    assert [n["title"] for n in listed["items"]] == ["cũ", "mới"]


async def test_patch_unknown_note_is_404(notes_client):
    resp = await notes_client.patch(f"{NOTES}/000000000000000000000000", json={"title": "x"})
    assert resp.status_code == 404
    assert resp.json()["error"]["code"] == "notes_note_not_found"


@pytest.mark.parametrize("method", ["patch", "delete"])
async def test_malformed_note_id_is_404(notes_client, method):
    kwargs = {"json": {"title": "x"}} if method == "patch" else {}
    resp = await getattr(notes_client, method)(f"{NOTES}/not-an-object-id", **kwargs)
    assert resp.status_code == 404


# ------------------------------------------------------- per-user scoping


async def test_notes_are_scoped_per_user(notes_client, entitled_user):
    await _create(notes_client, title="của dev-notes")
    headers = await entitled_user("dev-second")
    assert (await notes_client.get(NOTES, headers=headers)).json() == {"items": [], "next_cursor": None}


async def test_another_user_cannot_read_patch_or_delete_a_note_by_id(notes_client, entitled_user):
    # Privilege-escalation guard. There is no GET /notes/{id} route, so "read"
    # is the list -- the interesting half is that a well-formed id belonging to
    # someone else answers 404, not 403: 403 would confirm the row exists and
    # turn the endpoint into an existence oracle for guessed ids.
    note = await _create(notes_client, title="riêng tư", body="số tài khoản")
    note_id = note["id"]
    headers = await entitled_user("dev-second")

    visible = {n["id"] for n in (await notes_client.get(NOTES, headers=headers)).json()["items"]}
    assert note_id not in visible

    patched = await notes_client.patch(f"{NOTES}/{note_id}", json={"title": "cướp"}, headers=headers)
    assert patched.status_code == 404
    assert (await notes_client.delete(f"{NOTES}/{note_id}", headers=headers)).status_code == 404

    # Untouched, and still the owner's.
    still = (await notes_client.get(NOTES)).json()["items"]
    assert [n["title"] for n in still] == ["riêng tư"]


# ---------------------------------------------------------- premium gate


async def test_install_is_refused_without_the_premium_entitlement(notes_client):
    # notes declares premium in app.toml; the platform refuses the install for a
    # free user. Asserted on the code, not just the status, because 403 is also
    # what an uninstalled app answers and the two mean different things to the UI.
    resp = await notes_client.post("/v1/store/apps/notes/install", headers=auth_headers(user_id="dev-free"))
    assert resp.status_code == 403
    assert resp.json()["error"]["code"] == "premium_required"


async def test_notes_routes_require_install(notes_client):
    # Entitled but has not installed: the gate is the platform's, applied at
    # mount time -- this asserts it is on, not that the plugin re-implements it.
    await Entitlement(user_id="dev-entitled-no-install", premium_until=utc_now() + timedelta(days=30)).insert()
    headers = auth_headers(user_id="dev-entitled-no-install")
    resp = await notes_client.get(NOTES, headers=headers)
    assert resp.status_code == 403
    assert resp.json()["error"]["code"] == "app_not_installed"


async def test_a_lapsed_subscription_loses_the_notes_routes_at_once(notes_client, notes_user):
    # The install row is not a licence. A user who installed while premium and
    # then downgraded must lose the routes on the very next request, without
    # anything having to uninstall the app for them.
    await _create(notes_client, title="viết khi còn premium")
    await Entitlement.find(Entitlement.user_id == notes_user).delete()

    resp = await notes_client.get(NOTES)
    assert resp.status_code == 403
    assert resp.json()["error"]["code"] == "premium_required"
    # The install row survived -- so the 403 above is the entitlement re-read,
    # not an uninstall side effect.
    assert await UserApp.find(UserApp.user_id == notes_user).count() == 1


# ---------------------------------------------------------------- search


async def test_search_matches_the_title_and_the_body(notes_client):
    await _create(notes_client, title="grocery list", body="nothing special")
    await _create(notes_client, title="nothing special", body="grocery run tomorrow")
    await _create(notes_client, title="unrelated", body="unrelated")

    found = (await notes_client.get(NOTES, params={"q": "grocery"})).json()
    assert len(found["items"]) == 2
    assert "unrelated" not in {n["title"] for n in found["items"]}


async def test_search_stems_english_words(notes_client):
    # default_language stays MongoDB's `english` rather than `none`, and this is
    # the difference that choice buys: the query word is not the stored word.
    await _create(notes_client, title="weekly meeting", body="agenda")
    found = (await notes_client.get(NOTES, params={"q": "meetings"})).json()
    assert [n["title"] for n in found["items"]] == ["weekly meeting"]


async def test_search_excludes_another_users_matching_note(notes_client, entitled_user):
    # The regression a raw `{"$text": ...}` dict could have introduced. The
    # scoped repo still prepends `user_id == caller`, and the text index leads
    # with user_id so the scan never leaves the caller's rows in the first place.
    await _create(notes_client, title="confidential merger", body="secret")
    headers = await entitled_user("dev-second")

    found = (await notes_client.get(NOTES, params={"q": "confidential"}, headers=headers)).json()
    assert found == {"items": [], "next_cursor": None}


async def test_search_matching_nothing_is_an_empty_page(notes_client):
    await _create(notes_client, title="alpha")
    found = (await notes_client.get(NOTES, params={"q": "omega"})).json()
    assert found == {"items": [], "next_cursor": None}


# ------------------------------------------------------------------ tags


async def test_tag_filter_narrows_the_list(notes_client):
    await _create(notes_client, title="a", tags=["work", "urgent"])
    await _create(notes_client, title="b", tags=["home"])

    # Equality against a list field is containment in Mongo -- matching one of
    # two tags is what makes the multikey index the right shape here.
    filtered = (await notes_client.get(NOTES, params={"tag": "urgent"})).json()
    assert [n["title"] for n in filtered["items"]] == ["a"]


async def test_search_and_tag_combine_rather_than_one_winning(notes_client):
    # list_notes' docstring claims they are independent clauses on one query.
    # "search my #work notes" is the obvious thing to want; this is the test
    # that stops a later change from making one of them win.
    await _create(notes_client, title="quarterly report", tags=["work"])
    await _create(notes_client, title="quarterly bills", tags=["home"])

    both = (await notes_client.get(NOTES, params={"q": "quarterly", "tag": "work"})).json()
    assert [n["title"] for n in both["items"]] == ["quarterly report"]


async def test_over_cap_tag_list_is_rejected(notes_client):
    resp = await notes_client.post(NOTES, json={"title": "x", "tags": [f"t{i}" for i in range(21)]})
    assert resp.status_code == 422
    assert resp.json()["error"]["code"] == "validation_error"


async def test_an_oversized_single_tag_is_rejected(notes_client):
    # The per-tag bound matters on its own: without it one 20k-character "tag"
    # walks straight past the body cap.
    resp = await notes_client.post(NOTES, json={"title": "x", "tags": ["t" * 41]})
    assert resp.status_code == 422


async def test_an_empty_tag_is_rejected(notes_client):
    resp = await notes_client.post(NOTES, json={"title": "x", "tags": [""]})
    assert resp.status_code == 422


# ------------------------------------------------------------ validation


async def test_create_rejects_an_empty_title(notes_client):
    resp = await notes_client.post(NOTES, json={"title": ""})
    assert resp.status_code == 422


async def test_create_rejects_an_oversized_title_or_body(notes_client):
    assert (await notes_client.post(NOTES, json={"title": "t" * 201})).status_code == 422
    assert (await notes_client.post(NOTES, json={"title": "ok", "body": "b" * 20_001})).status_code == 422


async def test_patch_is_validated_the_same_way_as_create(notes_client):
    # NoteUpdate reuses NoteTitle/NoteBody/NoteTags, so a cap cannot be enforced
    # on the create path and forgotten on the edit path.
    note = await _create(notes_client, title="ok")
    assert (await notes_client.patch(f"{NOTES}/{note['id']}", json={"title": ""})).status_code == 422
    assert (await notes_client.patch(f"{NOTES}/{note['id']}", json={"tags": ["t" * 41]})).status_code == 422


# ------------------------------------------------------------ pagination


async def _walk(client, params=None):
    """Every id the cursor chain yields, and how many pages it took."""
    seen, cursor, pages = [], None, 0
    while True:
        page_params = dict(params or {})
        if cursor:
            page_params["cursor"] = cursor
        page = (await client.get(NOTES, params=page_params)).json()
        seen.extend(n["id"] for n in page["items"])
        pages += 1
        cursor = page["next_cursor"]
        if cursor is None:
            return seen, pages
        assert pages < 10, "cursor never terminated"


async def test_the_list_walks_without_gaps(notes_client):
    created = [(await _create(notes_client, title=f"n{i}"))["id"] for i in range(5)]
    seen, pages = await _walk(notes_client, {"limit": 2})

    # Newest first, every note exactly once, no duplicates across pages.
    assert seen == list(reversed(created))
    assert len(set(seen)) == 5
    assert pages == 3  # 2 + 2 + 1


async def test_the_list_survives_notes_sharing_an_updated_at(notes_client):
    # The loop above gives each note a distinct millisecond, so it never
    # exercises the _id tiebreaker in the keyset query. Same-millisecond writes
    # do happen; without the tiebreaker, tied rows silently vanish across pages.
    # Forced directly in Mongo, since every write path assigns updated_at itself.
    created = [(await _create(notes_client, title=f"tie{i}"))["id"] for i in range(5)]

    fixed = utc_now()
    async for note in _models().Note.find_all():
        note.updated_at = fixed
        await note.save()

    seen, _ = await _walk(notes_client, {"limit": 2})
    assert sorted(seen) == sorted(created)
    assert len(set(seen)) == 5


async def test_a_search_is_paginated_the_same_way(notes_client):
    # Ordering is -updated_at, -_id in every mode, `q` included -- which is the
    # whole reason relevance ranking was declined, so the cursor chain has to
    # walk a filtered list as cleanly as the plain one.
    created = [(await _create(notes_client, title=f"report {i}"))["id"] for i in range(5)]
    seen, pages = await _walk(notes_client, {"limit": 2, "q": "report"})
    assert seen == list(reversed(created))
    assert pages == 3


async def test_the_last_page_reports_no_next_cursor(notes_client):
    await _create(notes_client, title="only")
    page = (await notes_client.get(NOTES, params={"limit": 10})).json()
    assert len(page["items"]) == 1
    assert page["next_cursor"] is None


async def test_limit_is_clamped(notes_client):
    resp = await notes_client.get(NOTES, params={"limit": 10_000})
    assert resp.status_code == 422
    assert resp.json()["error"]["code"] == "validation_error"


# ----------------------------------------------------------------- tools


async def test_notes_tools_are_registered(notes_client):
    tools = (await notes_client.get("/v1/debug/tools")).json()
    assert {
        "notes.add",
        "notes.search",
        "notes.list",
        "notes.get",
        "notes.update",
        "notes.replace",
        "notes.delete",
    } <= {t["name"] for t in tools}


async def test_notes_add_tool_schema_shares_the_rest_constraints(notes_client):
    # notes.add and POST /notes write the same collection; the tool's exposed
    # parameter schema must enforce the same bounds as NoteCreate, or an
    # oversized title gets in through the AI path but not through REST.
    tools = (await notes_client.get("/v1/debug/tools")).json()
    add = next(t for t in tools if t["name"] == "notes.add")
    props = add["parameters"]["properties"]
    assert props["title"]["minLength"] == 1
    assert props["title"]["maxLength"] == 200
    assert props["body"]["maxLength"] == 20_000


async def test_notes_search_tool_excerpts_a_long_body(notes_client, notes_user):
    # A single body may be 20k characters and the dispatcher truncates the whole
    # serialized result at 8000, so returning bodies whole would blow the budget
    # on one row and hand the model JSON cut mid-string.
    tools_mod = _tools()
    await _create(notes_client, title="long one", body="alpha " + "x" * 5_000)

    rows = (await tools_mod.notes_search(AppContext(user_id=notes_user), "alpha"))["notes"]
    assert len(rows) == 1
    assert len(rows[0]["body"]) == tools_mod.EXCERPT_CHARS + 1  # the ellipsis
    assert rows[0]["body"].endswith("…")


async def test_notes_add_tool_returns_the_whole_body_and_a_card(notes_client, notes_user):
    tools_mod = _tools()
    added = await tools_mod.notes_add(AppContext(user_id=notes_user), "từ chat", "nội dung đầy đủ")

    assert added["body"] == "nội dung đầy đủ"
    # `display` is what the platform turns into a chat card; `noteId` is notes'
    # own key, carried through without the platform reading it.
    assert added["display"] == {
        "app_id": "notes",
        "title": "từ chat",
        "params": {"noteId": added["id"], "excerpt": "nội dung đầy đủ"},
    }


async def test_notes_search_tool_excludes_another_users_note(notes_client):
    # The same scoping guarantee as the REST search, asserted on the AI path:
    # the tool builds its own raw query dict, so it could have regressed alone.
    await _create(notes_client, title="confidential merger")
    rows = (await _tools().notes_search(AppContext(user_id="someone-else"), "confidential"))["notes"]
    assert rows == []


async def test_a_full_page_of_search_results_fits_the_dispatchers_cap(notes_client, notes_user):
    # Measured end to end rather than estimated, because the estimate was wrong once: the
    # comment above SEARCH_LIMIT used to say ten rows at "roughly 500 characters" and the
    # real worst case is about 1,460 a row, most of it `tags`. The platform truncates the
    # serialized result at DEFAULT_MAX_RESULT_CHARS and does it by slicing the string, so
    # going over does not drop a row -- it hands the model JSON cut mid-token.
    #
    # Every field at its cap, on every row of a full page. Asserted against the real
    # serialization of the real tool output, so it also fails if a field is added to the
    # row or a cap is raised, not only if SEARCH_LIMIT is.
    tools_mod = _tools()
    models_mod = _models()

    # Read off the Annotated types rather than retyped, so raising a cap in models.py
    # re-runs this measurement instead of silently invalidating it. Pydantic keeps the
    # constraints as annotated_types objects in FieldInfo.metadata.
    def cap(annotated) -> int:
        return next(m.max_length for m in annotated.__metadata__[0].metadata if hasattr(m, "max_length"))

    title_cap = cap(models_mod.NoteTitle)
    tag_cap = cap(models_mod.NoteTags)
    # NoteTags is Annotated[list[Annotated[str, ...]], ...] -- two levels down for the
    # per-tag bound, which is the one that sets a row's width.
    tag_len = cap(models_mod.NoteTags.__args__[0].__args__[0])
    for i in range(tools_mod.SEARCH_LIMIT):
        await _create(
            notes_client,
            # Distinct trailing digits so the rows are distinguishable; the width is what
            # matters.
            title=("T" * (title_cap - 3)) + f"{i:03d}",
            # Only has to exceed EXCERPT_CHARS: what lands in the row is the excerpt, so
            # that is the width being measured, not the stored body.
            body="capacious " + "x" * (tools_mod.EXCERPT_CHARS * 2),
            tags=["g" * tag_len] * tag_cap,
        )

    rows = (await tools_mod.notes_search(AppContext(user_id=notes_user), "capacious"))["notes"]
    assert len(rows) == tools_mod.SEARCH_LIMIT, "the page must be full, or this measures nothing"
    assert len(json.dumps(rows)) <= DEFAULT_MAX_RESULT_CHARS

    # A delete of 20 missed ids of 64 characters echoes them beside the candidates, still under the cap.
    missed = [f"{i:02d}" + "m" * 62 for i in range(20)]
    answer = await dispatch(tools_mod.notes_delete.__tool__, AppContext(user_id=notes_user), {"note_ids": missed})
    assert answer.error_code == "not_found" and answer.payload["ids"] == missed
    assert not answer.truncated and len(answer.serialized) <= DEFAULT_MAX_RESULT_CHARS
    assert answer.payload["candidates"]


async def test_the_search_tool_bounds_its_query_like_the_rest_route_does(notes_client):
    # The tool was the one user-writable input in this plugin with no ceiling: REST caps
    # `q` at 1..200 and the tool took a bare `str`, so the AI path accepted an empty query
    # and an arbitrarily long one for MongoDB to tokenise. Asserted on the exposed schema,
    # which is what the model is handed and what the platform validates against -- calling
    # the function directly would bypass exactly the layer under test.
    tools = (await notes_client.get("/v1/debug/tools")).json()
    search = next(t for t in tools if t["name"] == "notes.search")
    q_schema = search["parameters"]["properties"]["q"]
    assert q_schema["minLength"] == 1
    assert q_schema["maxLength"] == 200


async def test_a_note_the_tool_created_also_reports_equal_timestamps(notes_client, notes_user):
    # The same property test_a_never_edited_note_reports_equal_timestamps pins on the REST
    # path, and notes.add writes the same collection. Honest about what the fix bought:
    # nothing observable today -- the two default_factory calls it replaced also tie at
    # millisecond resolution, measured, and that mutation kills neither test. What it
    # removes is one write path saying the timestamps are the same instant while the other
    # left it to the clock, and it forecloses the same future edit the REST comment names.
    added = await _tools().notes_add(AppContext(user_id=notes_user), "từ chat")
    assert added["created_at"] == added["updated_at"]


async def test_the_add_card_carries_an_excerpt_and_tags_within_the_param_cap(notes_client, notes_user):
    body = "x" * 500
    tags = [f"tag{i:02d}" + "y" * 30 for i in range(10)]  # 10 tags of 35 chars

    added = await _tools().notes_add(AppContext(user_id=notes_user), title="Ý tưởng", body=body, tags=tags)

    params = added["display"]["params"]
    assert params["noteId"] == added["id"]
    assert len(params["excerpt"]) == 200
    assert params["excerpt"].endswith("…")
    assert len(params["tags"]) <= 200
    # Whole tags only: the cut drops a tag rather than splitting one.
    assert all(tag in tags for tag in params["tags"].split(","))


async def test_an_empty_note_card_has_no_excerpt_or_tags(notes_client, notes_user):
    added = await _tools().notes_add(AppContext(user_id=notes_user), title="Trống")

    assert added["display"]["params"] == {"noteId": added["id"]}


async def test_notes_list_tool_returns_the_newest_notes_excerpted(notes_client, notes_user):
    tools_mod = _tools()
    for i in range(tools_mod.SEARCH_LIMIT + 1):
        await _create(notes_client, title=f"n{i}", body="x" * 500)

    rows = (await tools_mod.notes_list(AppContext(user_id=notes_user)))["notes"]

    assert [r["title"] for r in rows] == [f"n{i}" for i in range(tools_mod.SEARCH_LIMIT, 0, -1)]
    assert all(len(r["body"]) == tools_mod.EXCERPT_CHARS + 1 for r in rows)


async def test_notes_list_tool_filters_by_tag_and_stays_per_user(notes_client, notes_user):
    await _create(notes_client, title="w", tags=["work"])
    await _create(notes_client, title="h", tags=["home"])

    assert [r["title"] for r in (await _tools().notes_list(AppContext(user_id=notes_user), tag="work"))["notes"]] == [
        "w"
    ]
    assert (await _tools().notes_list(AppContext(user_id="someone-else")))["notes"] == []


async def test_notes_update_tool_appends_to_the_body_on_a_new_line(notes_client, notes_user):
    note = await _create(notes_client, title="Ý tưởng", body="một")

    updated = await _tools().notes_update(AppContext(user_id=notes_user), note["id"], append="hai")

    assert updated["body"] == "một\nhai"
    assert updated["title"] == "Ý tưởng"
    assert updated["updated_at"] > note["updated_at"]
    assert updated["display"]["params"] == {"noteId": note["id"], "excerpt": "một\nhai"}


async def test_notes_update_tool_appends_to_an_empty_body_without_a_blank_line(notes_client, notes_user):
    note = await _create(notes_client, title="Trống")

    updated = await _tools().notes_update(AppContext(user_id=notes_user), note["id"], append="mới")

    assert updated["body"] == "mới"


async def test_notes_update_tool_changes_title_and_tags(notes_client, notes_user):
    note = await _create(notes_client, title="cũ", body="giữ", tags=["a"])

    updated = await _tools().notes_update(AppContext(user_id=notes_user), note["id"], title="mới", tags=["b"])

    assert (updated["title"], updated["body"], updated["tags"]) == ("mới", "giữ", ["b"])


async def test_notes_update_tool_refuses_an_append_past_the_body_cap(notes_client, notes_user):
    note = await _create(notes_client, title="đầy", body="x" * 19_999)

    result = await _tools().notes_update(AppContext(user_id=notes_user), note["id"], append="yy")

    assert result == {"error": "too_long"}
    assert (await notes_client.get(NOTES)).json()["items"][0]["body"] == "x" * 19_999


async def test_notes_update_and_delete_tools_report_another_users_note_as_not_found(notes_client):
    note = await _create(notes_client, title="riêng tư")
    stranger = AppContext(user_id="someone-else")

    assert await _tools().notes_update(stranger, note["id"], title="hack") == not_found("note", [])
    assert await _tools().notes_delete(stranger, [note["id"]]) == not_found("note", []) | {"ids": [note["id"]]}
    assert [n["title"] for n in (await notes_client.get(NOTES)).json()["items"]] == ["riêng tư"]


async def test_a_note_miss_lists_the_five_newest_notes_with_a_total(notes_client, notes_user):
    c = AppContext(user_id=notes_user)
    for n in range(7):
        await _tools().notes_add(c, title=f"note {n}", body="b" * 300)
    for wrong in ("0" * 24, "garbage"):
        out = await _tools().notes_update(c, wrong, title="x")
        assert (out["error"], out["entity"], out["total"], out["hint"]) == ("not_found", "note", 7, HINTS["note"])
        # SEARCH_LIMIT rows, not 20 (plan ruling 4), each as notes.list shows it, the body excerpted.
        assert [r["name"] for r in out["candidates"]] == [f"note {n}" for n in range(6, 1, -1)]
    gone = await _tools().notes_delete(c, ["0" * 24])
    assert list(gone["candidates"][0]) == ["id", "name", "body", "tags", "created_at", "updated_at"]
    assert gone["candidates"][0]["body"] == "b" * 200 + "…"
    assert "not_found lists the most recently edited notes" in _tools().notes_update.__tool__.description
    deleting = _tools().notes_delete.__tool__.description
    assert "the most recently edited notes as candidates" in deleting
    assert "call again with every id, the missed ones replaced by the right candidates' ids" in deleting


async def test_notes_delete_tool_removes_the_note(notes_client, notes_user):
    note = await _create(notes_client, title="bỏ")

    out = await confirmed(_tools().notes_delete, AppContext(user_id=notes_user), [note["id"]])
    assert out == {"deleted": [{"id": note["id"], "name": "bỏ"}]}
    assert (await notes_client.get(NOTES)).json()["items"] == []


async def test_notes_delete_asks_first_with_the_note_and_refuses_a_bad_token(notes_client, notes_user):
    note = await _create(notes_client, title="bỏ")
    c = AppContext(user_id=notes_user)
    asked = await _tools().notes_delete(in_chat(c, "t1"), [note["id"]])
    assert (asked["error"], asked["target"]) == ("confirm_needed", {"notes": [{"id": note["id"], "name": "bỏ"}]})
    assert asked["hint"] == CONFIRM_HINT and len(asked["confirm"]) == 22
    assert [r["error"] for r in await refusals(_tools().notes_delete, c, [note["id"]])] == ["confirm_needed"] * 2
    assert len((await notes_client.get(NOTES)).json()["items"]) == 1


# ------------------------------------------------------- notes.get and notes.replace

# Past the list's excerpt, so only notes.get or notes.replace sees the end of it.
LONG = "Ke hoach " + "x" * 400


async def test_get_reads_the_whole_note_and_a_miss_lists_candidates(notes_client, notes_user):
    c = AppContext(user_id=notes_user)
    note = await _create(notes_client, title="Dài", body=LONG + " cuối", tags=["work"])

    out = await _tools().notes_get(c, note["id"])

    assert {k: out[k] for k in note} == note
    assert (out["body"], out["body_start"], out["body_length"], out["more_from"]) == (
        LONG + " cuối",
        0,
        len(LONG + " cuối"),
        None,
    )
    assert ((await _tools().notes_list(c))["notes"])[0]["body"] != out["body"]
    miss = await _tools().notes_get(c, "0" * 24)
    assert (miss["error"], miss["entity"], [r["name"] for r in miss["candidates"]]) == ("not_found", "note", ["Dài"])
    assert await _tools().notes_get(AppContext(user_id="someone-else"), note["id"]) == not_found("note", [])
    assert _tools().notes_get.__tool__.read_only is True


async def test_a_full_get_page_fits_the_dispatchers_cap_with_every_field_at_its_cap(notes_client, notes_user):
    # Measured, not estimated: the title and all 20 tags at their caps, and a body of quotes and newlines, which JSON
    # writes as two characters each -- the widest a typed body serializes.
    t, c = _tools(), AppContext(user_id=notes_user)
    note = await _create(
        notes_client, title="T" * 200, body='"\n' * 10_000, tags=[f"{i:02d}" + "g" * 38 for i in range(20)]
    )

    got = await dispatch(t.notes_get.__tool__, c, {"note_id": note["id"]})

    assert got.ok and not got.truncated
    assert t.BODY_PAGE - 40 <= len(got.payload["body"]) <= t.BODY_PAGE
    assert len(got.serialized) <= DEFAULT_MAX_RESULT_CHARS - 1000, "well inside the cap, not at its edge"


async def test_get_pages_a_long_body_at_word_breaks_and_the_pages_rebuild_it(notes_client, notes_user):
    t, c = _tools(), AppContext(user_id=notes_user)
    # Nine-character words, cut to three pages and a bit: the last word may be cut, which is the body as stored.
    body = " ".join(f"chữ{i:05d}" for i in range(2_000))[: 3 * t.BODY_PAGE + 123]
    note = await _create(notes_client, title="Dài", body=body)

    pages, start = [], 0
    while start is not None:
        page = await t.notes_get(c, note["id"], start=start)
        assert (page["body_start"], page["body_length"]) == (start, len(body))
        assert len(page["body"]) <= t.BODY_PAGE
        pages.append(page["body"])
        start = page["more_from"]

    assert "".join(pages) == body and len(pages) == 4
    # Every page but the last ends after a space: no word is split between two pages.
    assert all(p.endswith(" ") for p in pages[:-1])


async def test_get_cuts_at_the_page_edge_when_no_space_is_near_and_never_splits_a_mark(notes_client, notes_user):
    t, c = _tools(), AppContext(user_id=notes_user)
    solid = await _create(notes_client, title="t", body="x" * (t.BODY_PAGE + 10))
    first = await t.notes_get(c, solid["id"])
    assert (len(first["body"]), first["more_from"]) == (t.BODY_PAGE, t.BODY_PAGE)

    # A decomposed letter sits on the page edge: its marks go to the next page with it.
    letter = unicodedata.normalize("NFD", "ệ")
    marked = await _create(notes_client, title="t", body="x" * (t.BODY_PAGE - 1) + letter + "x" * 10)
    edge = await t.notes_get(c, marked["id"])
    assert edge["more_from"] == t.BODY_PAGE - 1
    assert (await t.notes_get(c, marked["id"], start=edge["more_from"]))["body"].startswith(letter)


async def test_get_refuses_a_start_past_the_end_but_reads_an_empty_body(notes_client, notes_user):
    t, c = _tools(), AppContext(user_id=notes_user)
    note = await _create(notes_client, title="t", body="ngắn")
    assert await t.notes_get(c, note["id"], start=4) == {"error": "start_past_end", "body_length": 4}
    assert await t.notes_get(c, note["id"], start=99) == {"error": "start_past_end", "body_length": 4}
    empty = await _create(notes_client, title="t")
    out = await t.notes_get(c, empty["id"])
    assert (out["body"], out["body_length"], out["more_from"]) == ("", 0, None)
    bad = await dispatch(t.notes_get.__tool__, c, {"note_id": note["id"], "start": -1})
    assert bad.error_code == "tool_invalid_arguments"


async def test_replace_changes_one_passage_past_the_excerpt_and_cards_it(notes_client, notes_user):
    c = AppContext(user_id=notes_user)
    note = await _create(notes_client, title="Kế hoạch", body=LONG + " Chiều thấy mệt.", tags=["a"])

    out = await _tools().notes_replace(c, note["id"], old="mệt", new="vui")

    card = out.pop("display")
    assert out["replaced"] == 1
    assert (out["title"], out["tags"], out["created_at"]) == ("Kế hoạch", ["a"], note["created_at"])
    assert out["updated_at"] > note["updated_at"]
    # notes.update's shape: the body excerpted, as a list row shows it.
    assert out["body"] == LONG[: _tools().EXCERPT_CHARS] + "…"
    assert card["params"]["noteId"] == note["id"]
    assert (await _tools().notes_get(c, note["id"]))["body"] == LONG + " Chiều thấy vui."


async def test_replace_finds_an_unmarked_old_and_keeps_the_rest_of_the_marks(notes_client, notes_user):
    c = AppContext(user_id=notes_user)
    note = await _create(notes_client, title="t", body="Hôm nay Mệt quá, đi ngủ sớm")

    await _tools().notes_replace(c, note["id"], old="met qua", new="vui lắm")

    assert (await _tools().notes_get(c, note["id"]))["body"] == "Hôm nay vui lắm, đi ngủ sớm"
    # A marked old is matched as written: "mệt" is not "Mệt".
    same = await _create(notes_client, title="t", body="Mệt quá")
    assert (await _tools().notes_replace(c, same["id"], old="mệt", new="vui"))["error"] == "not_in_note"


async def test_replace_asks_for_a_longer_old_or_all_when_old_is_there_twice(notes_client, notes_user):
    c = AppContext(user_id=notes_user)
    note = await _create(notes_client, title="t", body="Sáng mệt, chiều cũng mệt")

    twice = await _tools().notes_replace(c, note["id"], old="mệt", new="vui")

    assert (twice["error"], twice["count"]) == ("ambiguous", 2) and "all=true" in twice["hint"]
    assert (await _tools().notes_get(c, note["id"]))["body"] == "Sáng mệt, chiều cũng mệt"
    every = await _tools().notes_replace(c, note["id"], old="met", new="vui", all=True)
    assert every["replaced"] == 2
    assert (await _tools().notes_get(c, note["id"]))["body"] == "Sáng vui, chiều cũng vui"


NOT_IN_NOTE = (
    "old is not in the note's body. Read it with notes.get and copy the words as they are stored, or ask the user."
    " A word in the title is changed with notes.update title, not here."
)


async def test_replace_refuses_what_it_cannot_do_and_writes_nothing(notes_client, notes_user):
    c = AppContext(user_id=notes_user)
    note = await _create(notes_client, title="Đi chạy bộ", body="x" * 19_990 + " end")

    # The title is not the body: a word only in the title is not_in_note, and the hint names notes.update.
    assert await _tools().notes_replace(c, note["id"], old="chạy", new="bơi") == {
        "error": "not_in_note",
        "hint": NOT_IN_NOTE,
    }
    assert await _tools().notes_replace(c, note["id"], old="end", new="y" * 20) == {"error": "too_long"}
    assert (await c.repo(_models().Note).get(note["id"])).body == "x" * 19_990 + " end"
    miss = await _tools().notes_replace(AppContext(user_id="someone-else"), note["id"], old="end", new="e")
    assert (miss["error"], miss["entity"]) == ("not_found", "note")


async def test_replace_checks_the_length_before_it_builds_a_body(notes_client, notes_user, monkeypatch):
    # A one-character old found everywhere, all=true and a long new: building first would allocate hundreds of
    # millions of characters (and slice quadratically) only for the cap to refuse it.
    t, c = _tools(), AppContext(user_id=notes_user)
    small = await _create(notes_client, title="t", body="a" * 300)
    real = t._BODY

    class _NoOversizedBuild:
        @staticmethod
        def validate_python(value):
            assert len(value) <= 20_000, f"built a {len(value)}-character body before checking the cap"
            return real.validate_python(value)

    monkeypatch.setattr(t, "_BODY", _NoOversizedBuild)
    assert await t.notes_replace(c, small["id"], old="a", new="y" * 5000, all=True) == {"error": "too_long"}
    monkeypatch.undo()

    # The worst case the types allow, answered at once, and nothing written.
    full = await _create(notes_client, title="t", body="a" * 20_000)
    assert await t.notes_replace(c, full["id"], old="a", new="y" * 5000, all=True) == {"error": "too_long"}
    assert (await c.repo(_models().Note).get(full["id"])).body == "a" * 20_000
    # Within the cap, the one-pass build changes every place.
    grown = await t.notes_replace(c, small["id"], old="a", new="bc", all=True)
    assert grown["replaced"] == 300
    assert (await c.repo(_models().Note).get(small["id"])).body == "bc" * 300


async def test_replace_can_cut_a_passage_down_to_an_empty_body(notes_client, notes_user):
    c = AppContext(user_id=notes_user)
    note = await _create(notes_client, title="t", body="Đi chạy bộ rất xa")

    assert (await _tools().notes_replace(c, note["id"], old=" rất", new=""))["body"] == "Đi chạy bộ xa"
    # A note may be a title alone, so cutting the whole body is allowed.
    emptied = await _tools().notes_replace(c, note["id"], old="Đi chạy bộ xa", new="")
    assert (emptied["body"], emptied["replaced"]) == ("", 1)
    assert "excerpt" not in emptied["display"]["params"]


async def test_replace_matches_a_decomposed_body_as_it_shows(notes_client, notes_user):
    # Unikey's "Unicode to hop" types decomposed marks; the model copies them back composed.
    c = AppContext(user_id=notes_user)
    note = await _create(notes_client, title="t", body=unicodedata.normalize("NFD", "Hôm nay mệt quá"))

    out = await _tools().notes_replace(c, note["id"], old="mệt", new="vui")

    assert out["body"] == "Hôm nay vui quá"


async def test_the_descriptions_send_word_edits_to_replace_and_name_get(notes_client):
    t = _tools()
    get = t.notes_get.__tool__.description
    assert "Call it before changing the words of a note whose list row is shortened" in get
    for phrase in ("call again with start=more_from until more_from is null", "notes.replace needs no full read"):
        assert phrase in get, phrase
    assert "start_past_end" in get and "truncated" not in get
    update = t.notes_update.__tool__.description
    assert "use notes.replace" in update
    for fn in (t.notes_list, t.notes_search, t.notes_update):
        description = fn.__tool__.description
        assert "notes.get" in description and "notes.replace" in description, fn.__tool__.name
    replace = t.notes_replace.__tool__.description
    for phrase in (
        "old must be in the body once; all=true changes every place it is.",
        "not_in_note",
        "notes.update title",
        "ambiguous",
        "too_long",
        "20000",
        "not_found lists the most recently edited notes",
    ):
        assert phrase in replace, phrase
    for fn in t.TOOLS:
        assert fn.__tool__.description.isascii(), fn.__tool__.name


async def test_notes_delete_takes_a_set_behind_one_confirm(notes_client, notes_user):
    t, c = _tools(), AppContext(user_id=notes_user)

    async def make(n):
        return (await t.notes_add(c, title=f"note {n}"))["id"]

    async def live(ids):
        return {i for i in ids if await c.repo(t.Note).get(i) is not None}

    await check_deletes_a_set(t.notes_delete, c, "note_ids", make, live, "note")
