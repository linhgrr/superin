"""Account deletion: every row this user owns, platform and plugin alike.

Required rather than nice to have. Google Play's Data deletion policy makes an
in-app path to deleting an account a condition of listing an app that has
accounts, and GDPR Article 17 makes it a right independent of any store. Neither
is satisfiable one collection at a time: a mini-app owns its own collections, and
the shell has no idea what they are.

It works because two things are already true and both are enforced at boot rather
than by convention. Every plugin Document carries a `user_id`
(`server/loader.py`'s `_documents` refuses to load one that does not), and
`app.state.extra_documents` already lists every Document Beanie was initialised
with beyond the platform's core. So "everything this user owns" is expressible
without the platform knowing a single plugin's schema, and a new mini-app is
covered by deletion the day it is added, with no edit here.
"""

from collections.abc import Iterable

from beanie import Document, PydanticObjectId
from fastapi import APIRouter, Depends, Request, Response

from server.logging_config import get_logger
from server.models import (
    Device,
    Entitlement,
    NotificationPref,
    NotifiedEvent,
    RateCounter,
    RefreshToken,
    User,
    UserApp,
    UserMemory,
)
from server.sdk import AppContext, get_app_context

logger = get_logger(__name__)

router = APIRouter(prefix="/v1/account")

# The platform's own collections keyed by `user_id`, in the order they are deleted.
# Sessions first: whatever else happens after, the account's tokens stop working, so
# a half-finished deletion cannot leave a usable session behind.
_CORE_OWNED: list[type[Document]] = [
    RefreshToken,
    Entitlement,
    UserApp,
    RateCounter,
    UserMemory,
    Device,
    NotificationPref,
    NotifiedEvent,
]


async def delete_user_data(user_id: str, documents: Iterable[type[Document]]) -> dict[str, int]:
    """Delete every row `user_id` owns. Returns rows removed per collection.

    `documents` is everything registered with Beanie beyond [_CORE_OWNED] --
    `app.state.extra_documents`, which is every plugin's Documents plus the chat
    agent's. Passing that whole set rather than naming a subset is deliberate: the
    first version of this took only `registry.all_documents()` and therefore left
    Conversation and Message behind, which is to say it deleted the account and
    kept the chat history. `test_every_user_owned_collection_is_reached` is the
    guard, because the next Document to be added will be added by someone who has
    never read this file.

    The `User` row goes last, and that ordering is the whole recovery story. Fail
    part-way with it still present and the account can sign in and delete again;
    fail part-way with it already gone and the leftovers belong to an id nobody
    can authenticate as, so nothing can ever reach them. The endpoint is
    idempotent either way -- a second call deletes whatever the first missed.
    """
    removed: dict[str, int] = {}
    for model in [*_CORE_OWNED, *documents]:
        result = await model.find(model.user_id == user_id).delete()
        # A collection with nothing in it is the normal case (a user who never
        # opened that mini-app), so only report the ones that had rows.
        if result is not None and result.deleted_count:
            removed[model.get_settings().name] = result.deleted_count

    user = await User.get(PydanticObjectId(user_id))
    if user is not None:
        await user.delete()
        removed[User.get_settings().name] = 1
    return removed


@router.delete("", status_code=204)
async def delete_account(request: Request, ctx: AppContext = Depends(get_app_context)) -> Response:
    """Delete the caller's account and everything it owns.

    Only ever the caller's own id, taken from the verified token -- there is no
    parameter to pass someone else's. Deleting a user is the one operation where
    an admin override and a privilege-escalation bug are the same code path, so
    the endpoint does not have one.
    """
    removed = await delete_user_data(ctx.user_id, request.app.state.extra_documents)
    # At INFO and with counts only, never the rows: this is the audit trail for a
    # deletion someone may ask about later, and it must not itself retain the data
    # the user asked to have removed.
    logger.info("account_deleted", user_id=ctx.user_id, removed=removed)
    return Response(status_code=204)
