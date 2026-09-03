"""App-context identity for plugin requests.

SECURITY (provisional, sub-project 1 only): identity here is derived solely
from the client-supplied `X-Device-Id` header, with no proof of possession.
Any caller can send any device id and act as that user — this is a
deliberate placeholder, not authentication. It MUST be replaced before any
deployment by the real auth flow (Google Sign-In + JWT) planned for
sub-project 3; see docs/superpowers/specs/2026-09-02-superin-platform-design.md
section 5.
"""

from dataclasses import dataclass
from typing import Generic, TypeVar

from beanie import Document, PydanticObjectId
from bson.errors import InvalidId
from fastapi import Depends, Header
from pymongo.errors import DuplicateKeyError

from server.errors import AppError
from server.models import User, UserApp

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
        return await self._model.find_one(
            self._model.user_id == self._user_id, *clauses
        )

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
        doc = self._model(user_id=self._user_id, **fields)
        await doc.insert()
        return doc

    async def count(self, *clauses) -> int:
        return await self.find(*clauses).count()


@dataclass
class AppContext:
    user_id: str

    def repo(self, model: type[TDoc]) -> ScopedRepo[TDoc]:
        return ScopedRepo(model, self.user_id)


async def get_app_context(x_device_id: str = Header(default="")) -> AppContext:
    if not x_device_id:
        raise AppError("missing_device_id", status_code=401)
    user = await User.find_one(User.device_id == x_device_id)
    if user is None:
        user = User(device_id=x_device_id)
        try:
            await user.insert()
        except DuplicateKeyError:
            # Lost a race: two concurrent first-ever requests from the same
            # device (two StoreViewModel instances each firing a refresh
            # from a LaunchedEffect, a double-tapped Install, a chat stream
            # running alongside the store, ...) both saw find_one() return
            # None and both tried to insert. The unique index on device_id
            # (see server/models.py) rejects the loser's insert rather than
            # creating a duplicate row — re-read the winner's row instead of
            # letting DuplicateKeyError bubble up into an uncaught 500.
            user = await User.find_one(User.device_id == x_device_id)
            if user is None:
                # Would mean the winner's row vanished between the
                # DuplicateKeyError and this re-read (e.g. concurrently
                # deleted) — genuinely unexpected, so don't swallow it.
                raise
    return AppContext(user_id=str(user.id))


def installed_context(app_id: str):
    async def dep(ctx: AppContext = Depends(get_app_context)) -> AppContext:
        installed = await UserApp.find_one(
            UserApp.user_id == ctx.user_id, UserApp.app_id == app_id
        )
        if installed is None:
            raise AppError("app_not_installed", status_code=403, app_id=app_id)
        return ctx

    return dep
