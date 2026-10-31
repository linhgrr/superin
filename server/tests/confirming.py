"""How the delete tools' tests call a tool the way a chat does (chat-ask spec §3.2).

A chat delete answers confirm_needed first, and deletes only when it is called again with the token, in the next turn
of the same conversation. `in_chat` binds the turn a call belongs to; `confirmed` plays both turns; `refusals` plays
the tokens a delete must refuse.
"""

from dataclasses import replace
from typing import Any

from server.agent.dispatch import dispatch
from server.sdk import AppContext, TrashItem

CONVERSATION = "c-confirm"


def in_chat(
    ctx: AppContext,
    turn: str,
    *,
    previous: str | None = None,
    answer: tuple[str, ...] = (),
    asked: tuple[str, ...] = (),
) -> AppContext:
    return replace(ctx, conversation_id=CONVERSATION, turn_id=turn, previous_turn=previous, answer=answer, asked=asked)


async def confirmed(fn, ctx: AppContext, *args: Any, **kwargs: Any) -> dict:
    """The tool's answer once the user said yes: called in turn t1, then again with t1's token in turn t2. An answer
    from t1 that is not confirm_needed (a miss, a refusal) comes back as it is."""
    first = await fn(in_chat(ctx, "t1"), *args, **kwargs)
    if first.get("error") != "confirm_needed":
        return first
    return await fn(in_chat(ctx, "t2", previous="t1"), *args, confirm=first["confirm"], **kwargs)


async def refusals(fn, ctx: AppContext, *args: Any, **kwargs: Any) -> list[dict]:
    """The answers to two tokens a delete must refuse: its own, in the turn that issued it, and the same token in
    another conversation. Each must be confirm_needed, with nothing deleted."""
    first = await fn(in_chat(ctx, "t1"), *args, **kwargs)
    assert first.get("error") == "confirm_needed", first
    same_turn = await fn(in_chat(ctx, "t1"), *args, confirm=first["confirm"], **kwargs)
    other = replace(in_chat(ctx, "t2", previous="t1"), conversation_id="c-other")
    elsewhere = await fn(other, *args, confirm=first["confirm"], **kwargs)
    return [same_turn, elsewhere]


async def check_deletes_a_set(fn, ctx: AppContext, arg: str, make, live, entity: str) -> None:
    """What every list-id delete tool must do (consistency spec §3), checked on four rows of the caller's.

    `make(n)` creates a row and answers its id, `live(ids)` answers which of those ids still exist, `entity` is the
    not_found entity of a miss. Three ids with one repeated are one confirm and three rows in the trash; a token
    for that set authorises no other set; one id that misses deletes and asks nothing; 21 ids and none are refused
    before the tool runs.
    """
    from server.models import PendingConfirm  # imported late: server.models imports the SDK

    ids = [await make(n) for n in range(4)]
    three, spare = ids[:3], ids[3]
    tokens = await PendingConfirm.find_all().count()
    asked = await fn(in_chat(ctx, "t1"), **{arg: [*three, three[0]]})
    assert asked["error"] == "confirm_needed", asked
    assert await PendingConfirm.find_all().count() == tokens + 1
    target_rows = next(iter(asked["target"].values()))
    assert [row["id"] for row in target_rows] == three
    assert all(row["name"] for row in target_rows)

    # The token is for exactly these three: another set gets a new ask, and nothing is deleted.
    other = await fn(in_chat(ctx, "t2", previous="t1"), **{arg: three[:2]}, confirm=asked["confirm"])
    assert other["error"] == "confirm_needed" and other["confirm"] != asked["confirm"], other
    assert await live(ids) == set(ids)

    # One confirm for the set; the repeated id counts once; every row goes to the trash.
    done = await confirmed(fn, ctx, **{arg: [*three, three[0]]})
    assert [row["id"] for row in done["deleted"]] == three, done
    assert await live(ids) == {spare}
    for item_id in three:
        assert await TrashItem.find_one(TrashItem.item_id == item_id) is not None, item_id

    # A miss: the app's not_found with the missed ids; nothing asked, nothing deleted.
    tokens = await PendingConfirm.find_all().count()
    miss = await fn(in_chat(ctx, "t1"), **{arg: [spare, "0" * 24]})
    assert (miss["error"], miss["entity"], miss["ids"]) == ("not_found", entity, ["0" * 24]), miss
    assert await PendingConfirm.find_all().count() == tokens
    assert await live(ids) == {spare}

    # 1 to 20 ids of at most 64 characters: 21, none and a 65-character id never reach the tool.
    for bad in (["0" * 24] * 21, [], ["0" * 65]):
        refused = await dispatch(fn.__tool__, ctx, {arg: bad})
        assert refused.error_code == "tool_invalid_arguments", refused.serialized
