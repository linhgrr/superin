"""How the delete tools' tests call a tool the way a chat does (chat-ask spec §3.2).

A chat delete answers confirm_needed first, and deletes only when it is called again with the token, in the next turn
of the same conversation. `in_chat` binds the turn a call belongs to; `confirmed` plays both turns; `refusals` plays
the tokens a delete must refuse.
"""

from dataclasses import replace
from typing import Any

from server.sdk import AppContext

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
