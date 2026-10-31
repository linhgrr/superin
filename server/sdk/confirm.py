"""Confirm before delete (chat-ask spec §3): the one call every chat delete tool makes.

A delete tool resolves its target first, so a miss is still not_found with candidates, and then asks this gate.
Without a valid token the gate issues one and answers confirm_needed with the target, and the tool deletes nothing.
The model asks the user with chat.ask, and only in the next turn, after the user agreed, calls again with the token.
Everything the gate checks is structured data: the token, what it was issued for, by whom and when. It never reads
the user's words.
"""

import json
import secrets
from collections.abc import Awaitable, Callable
from datetime import timedelta
from typing import Annotated, Any

from pydantic import Field

from server.errors import AppError
from server.logging_config import get_logger
from server.sdk.context import AppContext
from server.sdk.datetime_utils import utc_now
from server.sdk.resolve import FIT_CHARS

logger = get_logger(__name__)

CONFIRM_TTL = timedelta(minutes=10)

# The one sentence every delete tool's description carries, word for word (spec §3.4).
CONFIRM_RULE = (
    "Deleting needs the user's yes: call it first without confirm; the result confirm_needed deletes nothing and"
    " returns target and a token under confirm; ask with chat.ask (the delete option's value is that token, marked"
    " destructive) and, only after the user agrees in their next message, call again with the same arguments plus"
    " confirm=<token>. Recent conversation shows each live token as [confirm <token> for <tool> <arguments>]: pass"
    " exactly those arguments."
)
CONFIRM_HINT = (
    "Nothing was deleted. Ask the user with chat.ask whether to delete the target above, naming it in the question,"
    " with two options: one to delete, marked destructive, whose value is the token in this result's confirm field"
    " (that exact string, not the word confirm), and one to keep it, whose value is keep. Only after the user agrees"
    " in their next message, call this tool again with the same arguments and confirm set to that token. If they"
    " decline, delete nothing. A confirm_needed after you already passed a token means that token no longer applies"
    " (used, expired, or the target changed): ask again with this new token."
)


def canonical_key(key: dict[str, Any]) -> str:
    """What pins a token to its target: the same arguments always give the same string."""
    return json.dumps(key, sort_keys=True, separators=(",", ":"), ensure_ascii=True)


def call_arguments(key: str) -> str:
    """A stored key as the arguments that claim its token: the next turn shows them beside the token (spec §3.4).

    A key's fields are named after the delete tool's own arguments, so the model calls again with exactly them. A
    field whose name starts with an underscore pins the target without being an argument (shopping.clear_checked pins
    the bought ids it takes none of), so it is left out here.
    """
    return canonical_key({name: value for name, value in json.loads(key).items() if not name.startswith("_")})


async def confirm_gate(
    ctx: AppContext, *, tool: str, key: dict[str, Any], target: dict[str, Any], confirm: str | None
) -> dict | None:
    """None when `confirm` is a valid token for exactly this delete, which it uses up; otherwise the confirm_needed
    answer with a fresh token, and the caller deletes nothing.

    Valid means issued to this user, in this conversation, for this tool and this key, in the turn right before this
    one (the user's next message only, spec §3.3), and neither used nor expired. Outside a chat turn, and on a
    conversation's first turn, no token is valid. A token among the options this turn's tap answered, but not among
    the values tapped, was declined: it is voided for good. The claim is one atomic update, so a double call deletes
    once.

    `key` names its fields after the tool's own arguments and holds the stored values (see `call_arguments`): the next
    turn shows it beside the token as the arguments to call again with.
    """
    from server.models import PendingConfirm  # server.models imports the SDK

    now = utc_now()
    canonical = canonical_key(key)
    collection = PendingConfirm.get_motor_collection()
    if confirm and confirm in ctx.asked and confirm not in ctx.answer:
        # The user tapped another option of the ask this token was offered in: a no, whatever the model does next.
        # Scoped like the claim below: a declined tap voids only a token this conversation could have claimed.
        await collection.update_one(
            {"token": confirm, "user_id": ctx.user_id, "conversation_id": ctx.conversation_id, "used_at": None},
            {"$set": {"used_at": now}},
        )
    elif confirm and ctx.conversation_id is not None and ctx.previous_turn is not None:
        claimed = await collection.find_one_and_update(
            {
                "token": confirm,
                "user_id": ctx.user_id,
                "conversation_id": ctx.conversation_id,
                "tool": tool,
                "key": canonical,
                "issued_turn": ctx.previous_turn,
                "used_at": None,
                # The TTL monitor runs about once a minute: an expired token is not a yes.
                "expires_at": {"$gt": now},
            },
            {"$set": {"used_at": now}},
        )
        if claimed is not None:
            # A tap is proven by the token among this turn's tapped values; anything else is a typed yes.
            logger.info("delete_confirmed", tool=tool, confirm_via="tap" if confirm in ctx.answer else "typed")
            return None
    token = secrets.token_urlsafe(16)
    await ctx.repo(PendingConfirm).insert(
        token=token,
        conversation_id=ctx.conversation_id,
        tool=tool,
        key=canonical,
        issued_turn=ctx.turn_id,
        expires_at=now + CONFIRM_TTL,
    )
    return {"error": "confirm_needed", "confirm": token, "target": target, "hint": CONFIRM_HINT}


# The ids a delete tool takes (consistency spec §3): one call deletes one to twenty things, behind one confirm.
# An id is at most 64 characters (a Mongo id is 24, a reminder's key shorter): the missed ones are echoed back, and
# twenty unbounded strings would push the miss's candidates past dispatch's 8,000 characters.
DeleteIds = Annotated[list[Annotated[str, Field(max_length=64)]], Field(min_length=1, max_length=20)]

# What the plural deletes' descriptions say about a miss: the set is sent again whole (a delete asks once per set).
MISS_RETRY = (
    " pick the right ones from candidates and call again with every id, the missed ones replaced by the right"
    " candidates' ids, or ask the user."
)
# What the plural deletes' descriptions say about a partly done delete.
PARTIAL_RULE = (
    " Success returns deleted, plus failed (id and error code of each row that could not be deleted) and already_gone"
    " (ids that were deleted by someone else since the read), each only when not empty: name to the user only the"
    " rows in deleted as deleted, and tell them about the others. When nothing at all was deleted the result is an"
    " error."
)


async def delete_set(
    ctx: AppContext,
    *,
    tool: str,
    arg: str,
    plural: str,
    ids: list[str],
    confirm: str | None,
    get: Callable[[str], Awaitable[Any | None]],
    remove: Callable[[Any], Awaitable[dict | None]],
    show: Callable[[Any], dict],
    miss: Callable[[], Awaitable[dict]],
    ident: Callable[[Any], str] = lambda row: str(row.id),
) -> dict:
    """The delete tools' one shape for a set of ids (consistency spec §3), as shopping.delete answers it.

    `get` reads a row by id (None: no such row), `ident` is a row's id, `show` names a row in the confirm target,
    `remove` deletes one row with the app's own side effects and answers the row as it went (None: it was gone
    already), `miss` is the app's not_found with candidates. Any id that misses: nothing is asked or deleted, and the
    result is `miss` with the missed ids under `ids`. One token covers the whole set (the key is the sorted ids). A
    yes after which every row had vanished is the miss again, not a success. A row's failure is caught: success is
    `{"deleted": [rows that went], "failed": [{id, error}]?, "already_gone": [ids]?}` (empty keys left out), and
    when nothing at all was deleted the result is an error dict.
    """
    found = {item_id: await get(item_id) for item_id in dict.fromkeys(ids)}
    missed = [item_id for item_id, row in found.items() if row is None]
    if missed:
        return await _missed(miss, missed)
    # Two spellings of one id are one row.
    rows = list({ident(row): row for row in found.values()}.values())
    asked = await confirm_gate(
        ctx,
        tool=tool,
        key={arg: sorted(ident(row) for row in rows)},
        target={plural: [show(row) for row in rows]},
        confirm=confirm,
    )
    if asked is not None:
        return asked
    gone: list[dict] = []
    failed: list[dict] = []
    already_gone: list[str] = []
    for row in rows:
        try:
            out = await remove(row)
        except AppError as e:
            failed.append({"id": ident(row), "error": e.code})
        except Exception:
            # One row's failure must not hide the rows already deleted: the model is told which went and which did not.
            logger.exception("delete_row_failed", tool=tool, id=ident(row))
            failed.append({"id": ident(row), "error": "delete_failed"})
        else:
            if out is None:
                already_gone.append(ident(row))
            else:
                gone.append(out)
    if not gone:
        if not failed:
            # Every row went between the yes and the delete: nothing was deleted, so it is the miss, not a success.
            return await _missed(miss, already_gone)
        # Nothing was deleted: an error, so the trace ends red. The one code every row failed with, else delete_failed.
        codes = {f["error"] for f in failed}
        out = {"error": codes.pop() if len(codes) == 1 else "delete_failed", "failed": failed}
        return out | {"already_gone": already_gone} if already_gone else out
    result: dict = {"deleted": gone}
    if failed:
        result["failed"] = failed
    if already_gone:
        result["already_gone"] = already_gone
    return result


async def _missed(miss: Callable[[], Awaitable[dict]], ids: list[str]) -> dict:
    """The app's not_found with the missed ids under `ids`, its candidates cut from the tail until the whole answer
    fits dispatch's 8,000 characters (the ids, at most 20 of 64 characters, share the room with them)."""
    out = await miss() | {"ids": ids}
    candidates = out.get("candidates")
    if isinstance(candidates, list):
        while candidates and len(json.dumps(out, ensure_ascii=False, default=str)) > FIT_CHARS:
            candidates = candidates[:-1]
            out["candidates"] = candidates
    return out


def shorten(text: str, limit: int = 80) -> str:
    """A name as a delete's target and result list it: twenty rows of 500-character titles would pass dispatch's
    8,000 characters."""
    return text if len(text) <= limit else text[: limit - 3] + "..."
