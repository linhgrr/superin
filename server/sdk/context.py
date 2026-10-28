"""App-context identity for plugin requests.

Identity comes from a verified JWT access token (`Authorization: Bearer
<token>`), issued by the Google sign-in flow (see server/auth/). The token's
`sub` claim is the user id; there is no other identity path. `X-Device-Id` is
no longer trusted for identity — a caller cannot become another user by
sending a header, only by holding a validly-signed access token.
"""

from dataclasses import dataclass
from datetime import datetime
from functools import partial
from typing import Generic, TypeVar

from beanie import Document, PydanticObjectId
from bson.errors import InvalidId
from fastapi import Header, Request
from pymongo import ReturnDocument

from server.auth.tokens import verify_access_token
from server.errors import AppError
from server.logging_config import get_logger
from server.sdk import trash
from server.sdk.schedules import Repeat, Schedule
from server.sdk.trash import TrashItem

logger = get_logger(__name__)

TDoc = TypeVar("TDoc", bound=Document)


class ScopedRepo(Generic[TDoc]):
    """A per-user view of one document collection.

    Every query this issues carries `user_id == <caller>`. Plugins should
    reach their collections only through here: `tools/lint/check_isolation.py`
    fails a plugin that calls `SomeDocument.find(...)` directly, because a
    forgotten filter there is a cross-user data leak.
    """

    def __init__(self, model: type[TDoc], user_id: str) -> None:
        self._model = model
        self._user_id = user_id

    def find(self, *clauses):
        return self._model.find(self._model.user_id == self._user_id, *clauses)

    async def find_one(self, *clauses) -> TDoc | None:
        return await self._model.find_one(self._model.user_id == self._user_id, *clauses)

    async def get(self, doc_id: str) -> TDoc | None:
        """Fetch by id, or None if it is missing, malformed, or another user's.

        All three collapse to None deliberately: distinguishing them would
        let a caller probe which ids exist.
        """
        try:
            oid = PydanticObjectId(doc_id)
        except (InvalidId, ValueError):
            return None
        return await self.find_one(self._model.id == oid)

    async def insert(self, **fields) -> TDoc:
        # _id is collection-global, so a caller-chosen one can probe or squat other users' ids.
        # Restoring a deleted document under its id goes through restore(), nowhere else.
        if fields.keys() & {"id", "_id"}:
            raise TypeError("insert() mints its own id; use restore() to bring back a deleted document")
        return await self._save(self._model(user_id=self._user_id, **fields))

    async def _save(self, doc: TDoc) -> TDoc:
        from server.account_state import ensure_account_active

        await ensure_account_active(self._user_id)
        await doc.insert()
        try:
            await ensure_account_active(self._user_id)
        except AppError:
            await self._model.get_motor_collection().delete_one({"_id": doc.id, "user_id": self._user_id})
            raise
        return doc

    async def update(self, doc_id: str, fields: dict) -> TDoc | None:
        """Atomically update only these fields, scoped to the caller, without upsert."""
        from server.account_state import ensure_account_active

        try:
            oid = PydanticObjectId(doc_id)
        except (InvalidId, ValueError):
            return None
        await ensure_account_active(self._user_id)
        raw = await self._model.get_motor_collection().find_one_and_update(
            {"_id": oid, "user_id": self._user_id},
            {"$set": fields},
            return_document=ReturnDocument.AFTER,
        )
        if raw is not None:
            try:
                await ensure_account_active(self._user_id)
            except AppError:
                await self._model.get_motor_collection().delete_one({"_id": oid, "user_id": self._user_id})
                raise
        return self._model.model_validate(raw) if raw is not None else None

    async def delete(self, doc_id: str, *, extra: dict | None = None) -> TDoc | None:
        """The deleted document, or None for missing/malformed/another user's -- the same collapse as get().

        In a collection an app registered a trash kind for, the document also goes to the trash (trash spec §1.1)
        with `extra`: what the caller's delete took or changed beside it. Elsewhere `extra` is ignored.
        """
        from server.account_state import ensure_account_active
        from server.models import RESTORE_WINDOW, DeletedId
        from server.sdk.datetime_utils import utc_now

        try:
            oid = PydanticObjectId(doc_id)
        except (InvalidId, ValueError):
            return None
        await ensure_account_active(self._user_id)
        rows = self._model.get_motor_collection()
        mine = {"_id": oid, "user_id": self._user_id}
        collection = self._model.get_settings().name
        entry = trash.kind_of(collection)
        before = trashed = None

        async def unkeep() -> None:
            if trashed is not None:
                await TrashItem.get_motor_collection().delete_one({"_id": trashed.id})

        if entry is not None:
            # The trash row goes in before the delete (trash spec §1.1): should it fail, the delete fails with the
            # document still there, never a delete the user is told failed whose content was kept nowhere.
            before = await rows.find_one(mine)
            if before is None:
                return None
            app_id = entry[0]
            trashed = await trash.write_trash(self._user_id, app_id, collection, str(oid), before, extra, replace=False)
        try:
            raw = await rows.find_one_and_delete(mine)
        except Exception:
            await unkeep()
            raise
        if raw is None:
            # Deleted by another call between the read and here: that call's trash row is the one that stays.
            await unkeep()
            return None
        # Only after a delete that really deleted: a marker written for a 0-count delete would let
        # a caller mint one for an id that is not theirs, and restore() would become a probe again.
        # ponytail: two writes, no transaction (standalone Mongo); if this one fails, that one Undo
        # answers 404, and trash.restore answers not_restorable for the trash row written above.
        marker = await DeletedId(
            user_id=self._user_id,
            collection=collection,
            doc_id=oid,
            expires_at=utc_now() + RESTORE_WINDOW,
        ).insert()
        try:
            await ensure_account_active(self._user_id)
        except AppError:
            # Deletion raced past the sweep; do not leave an id, or a body, behind for a gone account.
            await DeletedId.get_motor_collection().delete_one({"_id": marker.id})
            await unkeep()
            raise
        if trashed is not None:
            # The item is deleted and kept: tidying its trash row must not turn that into a failed delete.
            try:
                if raw != before:
                    await trash.refresh_trash_snapshot(trashed, raw)
                await trash.drop_older_trash(trashed)
            except Exception:
                logger.exception("trash_settle_failed", collection=collection)
        return self._model.model_validate(raw)

    async def restore(self, doc_id: str, **fields) -> TDoc | None:
        """Put back a document this user deleted within RESTORE_WINDOW, under its own id.

        None for every other id: never existed, malformed, another user's (live or deleted),
        the caller's own live row, already restored, expired. It is one indexed query either
        way, so a caller cannot tell those cases apart -- the same rule as get(). Claiming the
        marker is atomic, so a double tap restores once.
        """
        from server.models import DeletedId
        from server.sdk.datetime_utils import utc_now

        try:
            oid = PydanticObjectId(doc_id)
        except (InvalidId, ValueError):
            return None
        # Built before the claim: bad fields must raise while the user's one Undo is still unspent.
        doc = self._model(user_id=self._user_id, id=oid, **fields)
        collection = self._model.get_settings().name
        claimed = await DeletedId.get_motor_collection().find_one_and_delete(
            {
                "user_id": self._user_id,
                "collection": collection,
                "doc_id": oid,
                # The TTL monitor only runs about once a minute; an expired marker is not a claim.
                "expires_at": {"$gt": utc_now()},
            }
        )
        if claimed is None:
            return None
        try:
            saved = await self._save(doc)
        except Exception:
            # A save that failed (a unique key lost to a race, a Mongo blip) spends nothing: the Undo, and the
            # trash, can try again.
            await self._unclaim(claimed)
            raise
        if not trash.note_restored(partial(self._take_back, oid, claimed)):
            # A REST Undo: back is back, it leaves the trash (trash spec §1.2). A trash restore removes the item
            # itself once its whole kind succeeded (trash.restoring).
            await TrashItem.get_motor_collection().delete_many(
                {"user_id": self._user_id, "collection": collection, "item_id": str(oid)}
            )
        return saved

    async def _unclaim(self, claimed: dict) -> None:
        """Put a claimed restore marker back, under the same account fence as every write here."""
        from server.account_state import ensure_account_active
        from server.models import DeletedId

        await DeletedId.get_motor_collection().insert_one(claimed)
        try:
            await ensure_account_active(self._user_id)
        except AppError:
            # The account is going: leave no id behind for it.
            await DeletedId.get_motor_collection().delete_one({"_id": claimed["_id"]})

    async def _take_back(self, oid: PydanticObjectId, claimed: dict) -> None:
        """Undo one restore() whose trash restore failed after it: the row goes again and its marker comes back."""
        await self._model.get_motor_collection().delete_one({"_id": oid, "user_id": self._user_id})
        await self._unclaim(claimed)

    async def count(self, *clauses) -> int:
        return await self.find(*clauses).count()


# Frozen: a plugin that reassigned user_id would read another user's rows through repo(),
# and one that reassigned app_id would schedule as another app. The platform alone binds
# them -- with dataclasses.replace, or installed_context()'s one object.__setattr__.
@dataclass(frozen=True)
class AppContext:
    user_id: str
    # The plugin this context acts for. Bound by the platform, never by the plugin:
    # dispatch() sets it per tool from the tool's `<app_id>.` prefix, installed_context()
    # for every route of a plugin's router, and the trigger scan (scheduler.py) per trigger.
    app_id: str | None = None
    # The chat request's IANA zone (already validated), when this ctx serves a chat turn.
    timezone: str | None = None
    # The chat turn this context serves (chat-ask spec §3.3), bound by run_turn: its conversation, the id of its user
    # message, and the option values that message tapped. None and () outside a chat turn, where no delete can be
    # confirmed.
    conversation_id: str | None = None
    turn_id: str | None = None
    answer: tuple[str, ...] = ()
    # The id of the conversation's user message right before this turn's: a token is good only in the turn after the
    # one that issued it. None for a conversation's first message, and outside a chat turn.
    previous_turn: str | None = None
    # When this turn taps an ask's options, every option value of that ask: a token among them that the tap left out
    # was declined. () otherwise.
    asked: tuple[str, ...] = ()

    def repo(self, model: type[TDoc]) -> ScopedRepo[TDoc]:
        return ScopedRepo(model, self.user_id)

    def _plugin_id(self) -> str:
        if self.app_id is None:
            raise RuntimeError("schedule calls need a plugin identity; the platform binds AppContext.app_id")
        return self.app_id

    async def schedule(
        self,
        key: str,
        *,
        type: str,
        params: dict[str, str],
        at: datetime | None = None,
        repeat: Repeat | None = None,
        deliver_late: bool = False,
    ) -> Schedule:
        """Create or replace (by `key`) this user's push at `at`, or on `repeat`.

        At fire time the platform sends `{**params, "type": type, "app_id": <this app>}`
        as a high-priority data push. With `deliver_late=False`, a fire that is more than
        the grace window late is skipped.
        """
        from server import schedules as store  # server.models imports this module

        return await store.upsert(
            self.user_id,
            self._plugin_id(),
            key,
            type=type,
            params=params,
            at=at,
            repeat=repeat,
            deliver_late=deliver_late,
        )

    async def unschedule(self, key: str) -> bool:
        from server import schedules as store

        return await store.delete(self.user_id, self._plugin_id(), key)

    async def schedules(self) -> list[Schedule]:
        from server import schedules as store

        return await store.list_for(self.user_id, self._plugin_id())


def bearer_user_id(request: Request, authorization: str) -> str:
    """The caller's id from a verified access token, with no lifecycle fence applied.

    Split out for one caller: `server/account.py`'s DELETE endpoint, which is the only
    route that must still answer its owner *while* the deletion tombstone stands. A
    deletion that fails part-way would otherwise be unretryable -- the tombstone it
    already wrote turns the retry away -- and the account would sit half-deleted until
    the tombstone expired. Every other route goes through [get_app_context], which adds
    the fence, so nothing here widens what a pending deletion may write.
    """
    scheme, _, token = authorization.partition(" ")
    if scheme.lower() != "bearer" or not token:
        raise AppError("missing_token", status_code=401)
    return verify_access_token(token, request.app.state.settings.jwt_secret)


async def get_app_context(request: Request, authorization: str = Header(default="")) -> AppContext:
    from server.account_state import ensure_account_active

    user_id = bearer_user_id(request, authorization)
    await ensure_account_active(user_id)
    return AppContext(user_id=user_id)
