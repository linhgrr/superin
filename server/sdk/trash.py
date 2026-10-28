"""The trash (trash spec §1, §2): a mini-app item the user deleted, kept RESTORE_WINDOW so the agent can put it back.

A plugin opts a collection in by exporting `TRASH: list[TrashKind]`. The loader validates it and fills the registry
here, which ScopedRepo.delete reads: a delete in a registered collection writes a TrashItem beside its DeletedId
marker; a collection no app registered (a conversation, a check-in) writes nothing. Deletes that do not go through
ScopedRepo.delete (a reminder's unschedule, a bulk clear) call put_in_trash themselves.

TrashItem is defined here, not in server.models, so a plugin's kind can name it (plugins import server.sdk only);
server.models lists it with the core documents. server.models is imported inside the functions: it imports this
module.
"""

from collections.abc import Awaitable, Callable, Iterable, Iterator, Mapping
from contextlib import contextmanager
from contextvars import ContextVar
from dataclasses import dataclass
from datetime import datetime
from typing import TYPE_CHECKING

from beanie import Document
from pydantic import Field
from pymongo import IndexModel

from server.sdk.datetime_utils import UtcMillis, utc_now

if TYPE_CHECKING:
    from server.sdk.context import AppContext


class TrashItem(Document):
    """A mini-app item this user deleted, kept RESTORE_WINDOW (server.models) so it can be put back
    (trash spec §1).

    Content, unlike DeletedId: the deleted document as stored, so the agent can restore it after the client that
    held the body is gone. Written only for a collection an app registered a trash kind for (the registry below):
    a conversation, or any collection no app registered, never lands here.
    """

    user_id: str
    app_id: str
    # The plugin collection ("expenses.expenses"), or "scheduled_jobs" for a reminder.
    collection: str
    # The id the item had: an ObjectId's hex, or a reminder's key. trash.restore brings it back under this id.
    item_id: str
    # The deleted document as stored (Mongo types kept), without _id and user_id.
    snapshot: dict
    # What the delete took or changed beside it (children, moved rows), per kind (trash spec §2.1).
    extra: dict = Field(default_factory=dict)
    deleted_at: UtcMillis = Field(default_factory=utc_now)
    expires_at: datetime

    class Settings:
        name = "trash"
        indexes = [
            IndexModel([("user_id", 1), ("deleted_at", -1)]),
            IndexModel([("user_id", 1), ("item_id", 1)]),
            IndexModel([("expires_at", 1)], expireAfterSeconds=0),
        ]


# The one collection outside an app's own namespace a kind may name: a reminder is a platform schedule row.
SCHEDULED_JOBS = "scheduled_jobs"


@dataclass(frozen=True)
class TrashKind:
    """One kind of thing an app can put back from the trash (trash spec §2)."""

    # One of the app's own collections, or "scheduled_jobs".
    collection: str
    # What the model reads in trash.list: "expense", "habit", ...
    kind: str
    # The snapshot's short name, as the user knows the item ("Pho", a note's title).
    name: Callable[[dict], str]
    # Puts the item back under its old id: {"id", "name", ...notes}, or {"error": code} for a refusal. Never raises
    # for a refusal. It leaves the TrashItem alone: trash.restore removes it once this returned without an error, and
    # takes back what ScopedRepo.restore put back when it did not (restoring() below).
    restore: Callable[["AppContext", TrashItem], Awaitable[dict]]


# collection -> (app_id, kind). Filled by the loader at boot (load); tests add a fake kind with register/unregister.
_KINDS: dict[str, tuple[str, TrashKind]] = {}


def register(app_id: str, kinds: Iterable[TrashKind]) -> None:
    """Add one app's kinds. A collection another app already registered is a loader error, not a silent override."""
    kinds = list(kinds)
    for kind in kinds:
        owner = _KINDS.get(kind.collection)
        if owner is not None and owner[0] != app_id:
            raise TypeError(f"{app_id}: trash collection {kind.collection!r} is already registered by {owner[0]!r}")
    for kind in kinds:
        _KINDS[kind.collection] = (app_id, kind)


def unregister(app_id: str) -> None:
    for collection in [c for c, (owner, _) in _KINDS.items() if owner == app_id]:
        del _KINDS[collection]


def load(kinds_by_app: Mapping[str, Iterable[TrashKind]]) -> None:
    """Replace the whole registry with what one discover_apps loaded: an app disabled since leaves nothing behind."""
    _KINDS.clear()
    for app_id, kinds in kinds_by_app.items():
        register(app_id, kinds)


def kind_of(collection: str) -> tuple[str, TrashKind] | None:
    return _KINDS.get(collection)


def kinds_for(app_ids: Iterable[str]) -> dict[str, tuple[str, TrashKind]]:
    """collection -> (app_id, kind) for these apps only: the trash tools never reach an app that is not live."""
    wanted = set(app_ids)
    return {collection: entry for collection, entry in _KINDS.items() if entry[0] in wanted}


# While trash.restore runs one kind (trash spec §1.2): how to take back each row ScopedRepo.restore put back. None
# outside one, where restore() (a REST Undo) removes the TrashItem itself.
_TAKE_BACK: ContextVar[list[Callable[[], Awaitable[None]]] | None] = ContextVar("trash_take_back", default=None)


@contextmanager
def restoring() -> Iterator[list[Callable[[], Awaitable[None]]]]:
    """Around one kind's restore (trash.restore): the TrashItem stays until the whole kind succeeded, its follow-up
    writes (check-ins, history, moved rows) included, since they read it. Yields the take-backs restore() noted: a
    kind that fails partway runs them, so its row goes again with its marker back and the item stays restorable."""
    take_back: list[Callable[[], Awaitable[None]]] = []
    token = _TAKE_BACK.set(take_back)
    try:
        yield take_back
    finally:
        _TAKE_BACK.reset(token)


def note_restored(take_back: Callable[[], Awaitable[None]]) -> bool:
    """For ScopedRepo.restore: True when a trash restore is running, which then settles the TrashItem itself."""
    pending = _TAKE_BACK.get()
    if pending is None:
        return False
    pending.append(take_back)
    return True


def _trash_row(user_id: str, collection: str, item_id: str) -> dict:
    return {"user_id": user_id, "collection": collection, "item_id": item_id}


async def write_trash(
    user_id: str,
    app_id: str,
    collection: str,
    item_id: str,
    snapshot: dict,
    extra: dict | None,
    *,
    replace: bool = True,
) -> TrashItem:
    """Insert one TrashItem, no fence: the caller holds the account-deleting fence (ScopedRepo.delete, put_in_trash).

    With `replace`, an older row for the same item then goes, so one item is in the trash once (trash.restore picks by
    item_id). ScopedRepo.delete passes False and calls drop_older_trash once its delete really deleted: two racing
    deletes of one row must not take each other's row out before either knows which one won.
    """
    from server.models import RESTORE_WINDOW

    now = utc_now()
    item = await TrashItem(
        user_id=user_id,
        app_id=app_id,
        collection=collection,
        item_id=item_id,
        snapshot=_stored(snapshot),
        extra=dict(extra or {}),
        deleted_at=now,
        expires_at=now + RESTORE_WINDOW,
    ).insert()
    if replace:
        await drop_older_trash(item)
    return item


def _stored(snapshot: dict) -> dict:
    # As stored: the id is item_id, the owner is user_id.
    return {k: v for k, v in snapshot.items() if k not in ("_id", "user_id")}


async def drop_older_trash(item: TrashItem) -> None:
    """Remove every other row for this item: one item is in the trash once."""
    await TrashItem.get_motor_collection().delete_many(
        _trash_row(item.user_id, item.collection, item.item_id) | {"_id": {"$ne": item.id}}
    )


async def refresh_trash_snapshot(item: TrashItem, snapshot: dict) -> None:
    """Store the body the delete really took, when it differs from the one read before it (an edit in between)."""
    await TrashItem.get_motor_collection().update_one({"_id": item.id}, {"$set": {"snapshot": _stored(snapshot)}})


async def put_in_trash(
    ctx: "AppContext", collection: str, item_id: str, snapshot: dict, extra: dict | None = None
) -> None:
    """Keep a deleted item for a delete that bypasses ScopedRepo.delete (trash spec §1.1): a reminder before its
    unschedule (collection "scheduled_jobs", item_id its key), one row of a bulk clear.

    Writes nothing for a collection no app registered, the same rule as ScopedRepo.delete. Same account fence too:
    an account going away while this wrote takes the row back out and raises.
    """
    from server.account_state import ensure_account_active
    from server.errors import AppError

    entry = kind_of(collection)
    if entry is None:
        return
    app_id, _ = entry
    if ctx.app_id is not None and ctx.app_id != app_id:
        # A plugin bug, not a user's miss: one app must never write into another's trash.
        raise ValueError(f"{ctx.app_id}: trash collection {collection!r} belongs to {app_id!r}")
    await ensure_account_active(ctx.user_id)
    item = await write_trash(ctx.user_id, app_id, collection, item_id, snapshot, extra)
    try:
        await ensure_account_active(ctx.user_id)
    except AppError:
        await TrashItem.get_motor_collection().delete_one({"_id": item.id})
        raise


async def drop_from_trash(ctx: "AppContext", collection: str, item_id: str) -> bool:
    """Remove an item's TrashItem once it is back (trash spec §1.2) by a path that is not ScopedRepo.restore: a
    reminder's restore. True when there was one."""
    result = await TrashItem.get_motor_collection().delete_many(_trash_row(ctx.user_id, collection, item_id))
    return result.deleted_count > 0


async def add_to_trash_extra(ctx: "AppContext", collection: str, item_id: str, extra: dict) -> None:
    """Add keys to an item's `extra` after its delete wrote it, for what the delete only learns afterwards (the rows it
    moved, the links it cleared). Plain BSON values only. A no-op when the item is not in the trash."""
    await TrashItem.get_motor_collection().update_many(
        _trash_row(ctx.user_id, collection, item_id), {"$set": {f"extra.{k}": v for k, v in extra.items()}}
    )
