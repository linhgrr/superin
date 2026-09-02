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

from fastapi import Depends, Header, HTTPException
from pymongo.errors import DuplicateKeyError

from server.models import User, UserApp


@dataclass
class AppContext:
    user_id: str


async def get_app_context(x_device_id: str = Header(default="")) -> AppContext:
    if not x_device_id:
        raise HTTPException(status_code=401, detail={"code": "missing_device_id"})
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
            raise HTTPException(
                status_code=403,
                detail={"code": "app_not_installed", "app_id": app_id},
            )
        return ctx

    return dep
