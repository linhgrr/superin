"""The confirm gate (chat-ask spec §3.3): a token deletes once, for its target, in the next turn of its conversation."""

import asyncio
import json
from dataclasses import replace
from datetime import timedelta

from server.errors import AppError
from server.models import PendingConfirm
from server.sdk import CONFIRM_HINT, CONFIRM_TTL, AppContext, as_utc, confirm_gate, delete_set, utc_now
from server.sdk import confirm as confirm_module
from server.tests.confirming import in_chat

CTX = AppContext(user_id="u1", app_id="notes")
TARGET = {"id": "n1", "name": "Lich hoc"}


async def _ask(ctx=None, **overrides) -> dict:
    args = {"tool": "notes.delete", "key": {"id": "n1"}, "target": TARGET, "confirm": None} | overrides
    return await confirm_gate(ctx or in_chat(CTX, "t1"), **args)


def _next_turn(**kw) -> AppContext:
    """The turn right after t1, the one that issued the tokens below."""
    return in_chat(CTX, "t2", previous="t1", **kw)


async def test_a_call_without_a_token_issues_one_and_names_the_target(core_db):
    asked = await _ask()
    assert (asked["error"], asked["target"], asked["hint"]) == ("confirm_needed", TARGET, CONFIRM_HINT)
    assert len(asked["confirm"]) == 22
    row = await PendingConfirm.find_one(PendingConfirm.token == asked["confirm"])
    assert (row.user_id, row.conversation_id, row.tool, row.key, row.issued_turn, row.used_at) == (
        "u1",
        "c-confirm",
        "notes.delete",
        '{"id":"n1"}',
        "t1",
        None,
    )
    # Mongo hands a datetime back naive; it is UTC.
    assert abs((as_utc(row.expires_at) - utc_now()) - CONFIRM_TTL) < timedelta(seconds=5)


async def test_a_token_goes_ahead_once_in_the_next_turn(core_db):
    token = (await _ask())["confirm"]
    assert await _ask(_next_turn(), confirm=token) is None
    again = await _ask(in_chat(CTX, "t3", previous="t2"), confirm=token)
    assert again["error"] == "confirm_needed" and again["confirm"] != token


async def test_two_claims_at_once_go_ahead_once(core_db):
    # A double call races on one token: the claim is one atomic update, so one delete goes ahead.
    token = (await _ask())["confirm"]
    answers = await asyncio.gather(_ask(_next_turn(), confirm=token), _ask(_next_turn(), confirm=token))
    assert sorted(answer is None for answer in answers) == [False, True]


async def test_a_token_is_refused_in_the_turn_that_issued_it(core_db):
    token = (await _ask())["confirm"]
    assert (await _ask(in_chat(CTX, "t1"), confirm=token))["error"] == "confirm_needed"
    assert (await _ask(in_chat(CTX, "t1", previous="t0"), confirm=token))["error"] == "confirm_needed"


async def test_a_token_is_refused_two_turns_later(core_db):
    # Next message only (owner decision): a yes belongs to the message right after the question.
    token = (await _ask())["confirm"]
    refused = await _ask(in_chat(CTX, "t3", previous="t2"), confirm=token)
    assert refused["error"] == "confirm_needed" and refused["confirm"] != token


async def test_a_token_is_bound_to_its_user_conversation_tool_and_key(core_db):
    token = (await _ask())["confirm"]
    for ctx, overrides in (
        (in_chat(AppContext(user_id="u2", app_id="notes"), "t2", previous="t1"), {}),
        (replace(_next_turn(), conversation_id="c-other"), {}),
        (_next_turn(), {"tool": "todo.delete"}),
        (_next_turn(), {"key": {"id": "n2"}}),
    ):
        assert (await _ask(ctx, confirm=token, **overrides))["error"] == "confirm_needed"
    # None of them used it up.
    assert await _ask(_next_turn(), confirm=token) is None


async def test_an_expired_token_is_refused(core_db):
    token = (await _ask())["confirm"]
    await PendingConfirm.get_motor_collection().update_one(
        {"token": token}, {"$set": {"expires_at": utc_now() - timedelta(seconds=1)}}
    )
    assert (await _ask(_next_turn(), confirm=token))["error"] == "confirm_needed"


async def test_outside_a_chat_turn_no_token_goes_ahead(core_db):
    token = (await _ask())["confirm"]
    assert (await _ask(CTX, confirm=token))["error"] == "confirm_needed"


async def test_the_key_is_canonical_whatever_the_argument_order(core_db):
    token = (await _ask(key={"currency": "VND", "month": "2026-10"}))["confirm"]
    assert await _ask(_next_turn(), confirm=token, key={"month": "2026-10", "currency": "VND"}) is None


async def test_a_tapped_keep_voids_the_token_for_good(core_db):
    token = (await _ask())["confirm"]
    # The user tapped "keep", and the model deletes anyway in that same turn.
    declined = await _ask(_next_turn(answer=("keep",), asked=(token, "keep")), confirm=token)
    assert declined["error"] == "confirm_needed" and declined["confirm"] != token
    row = await PendingConfirm.find_one(PendingConfirm.token == token)
    assert row.used_at is not None
    # Not even a typed yes in that turn brings it back.
    assert (await _ask(_next_turn(), confirm=token))["error"] == "confirm_needed"


async def test_a_tap_in_another_conversation_does_not_void_the_token(core_db):
    token = (await _ask())["confirm"]
    elsewhere = replace(_next_turn(answer=("keep",), asked=(token, "keep")), conversation_id="c-other")
    assert (await _ask(elsewhere, confirm=token))["error"] == "confirm_needed"
    assert await _ask(_next_turn(), confirm=token) is None


async def test_a_tapped_yes_among_the_asked_values_goes_ahead(core_db):
    token = (await _ask())["confirm"]
    assert await _ask(_next_turn(answer=(token,), asked=(token, "keep")), confirm=token) is None


class _Log:
    def __init__(self) -> None:
        self.infos: list[tuple[str, dict]] = []

    def info(self, event: str, **values) -> None:
        self.infos.append((event, values))


async def test_a_tapped_yes_and_a_typed_yes_are_logged_apart(core_db, monkeypatch):
    log = _Log()
    monkeypatch.setattr(confirm_module, "logger", log)
    tapped = (await _ask())["confirm"]
    typed = (await _ask())["confirm"]
    assert await _ask(_next_turn(answer=(tapped,), asked=(tapped, "keep")), confirm=tapped) is None
    assert await _ask(_next_turn(), confirm=typed) is None
    assert log.infos == [
        ("delete_confirmed", {"tool": "notes.delete", "confirm_via": "tap"}),
        ("delete_confirmed", {"tool": "notes.delete", "confirm_via": "typed"}),
    ]


class _Row:
    def __init__(self, row_id: str):
        self.id = row_id


async def _delete(ids, remove, *, rows=("a", "b", "c"), miss=None):
    """delete_set over fake rows, called in turn t1 and again with the token in t2."""

    async def get(item_id):
        return _Row(item_id) if item_id in rows else None

    async def default_miss():
        return {"error": "not_found", "entity": "note", "candidates": []}

    kwargs = {
        "tool": "notes.delete",
        "arg": "note_ids",
        "plural": "notes",
        "ids": ids,
        "get": get,
        "remove": remove,
        "show": lambda row: {"id": row.id},
        "miss": miss or default_miss,
    }
    asked = await delete_set(in_chat(CTX, "t1"), confirm=None, **kwargs)
    assert asked["error"] == "confirm_needed", asked
    return await delete_set(_next_turn(), confirm=asked["confirm"], **kwargs)


async def test_delete_set_reports_a_row_that_failed_and_one_that_was_gone(core_db):
    async def remove(row):
        if row.id == "b":
            raise AppError("invalid_token", status_code=401)
        if row.id == "c":
            return None
        return {"id": row.id}

    out = await _delete(["a", "b", "c"], remove)
    assert out == {"deleted": [{"id": "a"}], "failed": [{"id": "b", "error": "invalid_token"}], "already_gone": ["c"]}


async def test_delete_set_catches_an_unexpected_error_per_row(core_db):
    async def remove(row):
        if row.id == "b":
            raise RuntimeError("boom")
        return {"id": row.id}

    out = await _delete(["a", "b", "c"], remove)
    assert out == {"deleted": [{"id": "a"}, {"id": "c"}], "failed": [{"id": "b", "error": "delete_failed"}]}


async def test_delete_set_with_nothing_deleted_is_an_error(core_db):
    async def fails(row):
        raise AppError("invalid_token", status_code=401)

    out = await _delete(["a", "b"], fails)
    assert out["error"] == "invalid_token" and [f["id"] for f in out["failed"]] == ["a", "b"]

    async def gone(row):
        return None

    out = await _delete(["a", "b"], gone)
    assert (out["error"], out["ids"]) == ("not_found", ["a", "b"])


async def test_a_miss_with_twenty_long_ids_stays_under_the_dispatchers_cap(core_db):
    async def miss():
        return {"error": "not_found", "entity": "note", "candidates": [{"id": "x" * 24, "name": "n" * 380}] * 20}

    long_ids = ["m" * 64 + str(n) for n in range(20)]
    out = await delete_set(
        in_chat(CTX, "t1"),
        tool="notes.delete",
        arg="note_ids",
        plural="notes",
        ids=long_ids,
        confirm=None,
        get=lambda item_id: asyncio.sleep(0, None),
        remove=lambda row: asyncio.sleep(0, None),
        show=lambda row: {},
        miss=miss,
    )
    assert out["ids"] == long_ids and 0 < len(out["candidates"]) < 20
    assert len(json.dumps(out, ensure_ascii=False)) <= 8000
