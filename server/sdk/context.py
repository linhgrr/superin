"""App-context identity for plugin requests.

Identity comes from a verified JWT access token (`Authorization: Bearer
<token>`), issued by the Google sign-in flow (see server/auth/). The token's
`sub` claim is the user id; there is no other identity path. `X-Device-Id` is
no longer trusted for identity — a caller cannot become another user by
sending a header, only by holding a validly-signed access token.
"""

from dataclasses import dataclass
from typing import Generic, TypeVar

from beanie import Document, PydanticObjectId
from bson.errors import InvalidId
from fastapi import Depends, Header, Request

from server.auth.tokens import verify_access_token
from server.errors import AppError
from server.models import UserApp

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


async def get_app_context(
    request: Request, authorization: str = Header(default="")
) -> AppContext:
    scheme, _, token = authorization.partition(" ")
    if scheme.lower() != "bearer" or not token:
        raise AppError("missing_token", status_code=401)
    user_id = verify_access_token(token, request.app.state.settings.jwt_secret)
    return AppContext(user_id=user_id)


def installed_context(app_id: str):
    async def dep(ctx: AppContext = Depends(get_app_context)) -> AppContext:
        installed = await UserApp.find_one(
            UserApp.user_id == ctx.user_id, UserApp.app_id == app_id
        )
        if installed is None:
            raise AppError("app_not_installed", status_code=403, app_id=app_id)
        # ponytail: gates on the install row only, NOT on live premium
        # entitlement — a user who installed a premium app then downgraded
        # keeps its routes/tools until they uninstall. Latent today (no
        # premium app ships in the MVP; premium *quota* already drops on the
        # next consume). Upgrade path: when the first premium app ships,
        # re-resolve entitlement here (and at agent tool-load) for apps whose
        # manifest is premium, and/or auto-uninstall on downgrade.
        return ctx

    return dep
