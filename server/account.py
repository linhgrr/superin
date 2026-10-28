"""Account deletion: every row this user owns, platform and plugin alike.

Required rather than nice to have. Google Play's Data deletion policy makes an
in-app path to deleting an account a condition of listing an app that has
accounts, and GDPR Article 17 makes it a right independent of any store. Neither
is satisfiable one collection at a time: a mini-app owns its own collections, and
the shell has no idea what they are.

It works because every plugin declares its collection inventory in `app.toml`,
and an enabled plugin's declarations are checked against the Documents its service
actually exports. Registered Documents are deleted through Beanie; manifest-declared
collections are also deleted directly, so disabling or breaking a plugin import cannot
strand its users' data. A new mini-app is covered by deletion the day it is added,
without teaching the platform its schema.
"""

from collections.abc import Iterable

from beanie import Document, PydanticObjectId
from fastapi import APIRouter, Depends, Header, Request, Response

from server.account_state import mark_account_deleting
from server.agent.memory import drain_user_memory_tasks
from server.billing import PlayVerifier
from server.billing_routes import get_play_verifier
from server.config import Settings
from server.logging_config import get_logger
from server.models import (
    DeletedId,
    Device,
    Entitlement,
    NotificationPref,
    NotifiedEvent,
    PendingConfirm,
    RateCounter,
    RefreshToken,
    RefreshTokenFamily,
    ScheduledJob,
    TrashItem,
    User,
    UserApp,
    UserMemory,
)
from server.sdk import AppContext
from server.sdk.context import bearer_user_id

logger = get_logger(__name__)

router = APIRouter(prefix="/v1/account")

# How many times the sweep below is allowed to run before the User row goes.
# Two is the working number: one pass to drain what is there, one to prove nothing
# came back. The third is slack for a writer that was unusually slow.
_SWEEP_PASSES = 3

# The platform's own collections keyed by `user_id`, in the order they are deleted.
# Sessions first: whatever else happens after, the account's tokens stop working, so
# a half-finished deletion cannot leave a usable session behind.
_CORE_OWNED: list[type[Document]] = [
    RefreshToken,
    RefreshTokenFamily,
    Entitlement,
    UserApp,
    RateCounter,
    UserMemory,
    Device,
    NotificationPref,
    NotifiedEvent,
    ScheduledJob,
    DeletedId,
    TrashItem,
    PendingConfirm,
]


async def delete_user_data(user_id: str, documents: Iterable[type[Document]]) -> dict[str, int]:
    """Delete every row keyed by `user_id`. Returns rows removed per collection.

    `documents` is everything registered with Beanie beyond [_CORE_OWNED] --
    `app.state.extra_documents`, which is every enabled plugin's Documents plus the
    chat agent's. Passing that whole set rather than naming a subset is deliberate: the
    first version of this took only `registry.all_documents()` and therefore left
    Conversation and Message behind, which is to say it deleted the account and
    kept the chat history. `test_every_user_owned_collection_is_reached` is the
    guard, because the next Document to be added will be added by someone who has
    never read this file.

    The caller deletes the `User` row only after this and the manifest inventory
    both finish. That ordering is the whole recovery story: fail part-way while
    the identity still exists and a later authenticated attempt can reach the
    leftovers; fail after deleting it and those rows are orphaned forever.
    """
    removed: dict[str, int] = {}
    for model in [*_CORE_OWNED, *documents]:
        result = await model.find(model.user_id == user_id).delete()
        # A collection with nothing in it is the normal case (a user who never
        # opened that mini-app), so only report the ones that had rows.
        if result is not None and result.deleted_count:
            removed[model.get_settings().name] = result.deleted_count

    return removed


async def _cancel_subscription_if_any(user_id: str, verifier: PlayVerifier | None, settings: Settings) -> None:
    """Best-effort: cancel any live Play subscription before the Entitlement
    row is swept below, so a deleted account does not keep billing the buyer.

    Never allowed to block or fail deletion -- no verifier configured (stub/
    unconfigured deployment) or no purchase_token on file both skip silently,
    and any error the verifier itself doesn't already swallow is caught here
    too, since a test double or a future verifier is not guaranteed to.
    """
    if verifier is None:
        return
    entitlement = await Entitlement.find_one(Entitlement.user_id == user_id)
    if entitlement is None or not entitlement.purchase_token:
        return
    try:
        await verifier.cancel(settings.premium_product_id, entitlement.purchase_token)
    except Exception:
        logger.exception("play_cancel_on_deletion_failed", user_id=user_id)


async def delete_declared_plugin_data(user_id: str, database, collection_names: Iterable[str]) -> dict[str, int]:
    removed: dict[str, int] = {}
    for name in sorted(set(collection_names)):
        result = await database[name].delete_many({"user_id": user_id})
        if result.deleted_count:
            removed[name] = result.deleted_count
    return removed


async def get_deleting_context(request: Request, authorization: str = Header(default="")) -> AppContext:
    """Identity for the deletion endpoint, and only it.

    Deliberately without `ensure_account_active`: this route writes the tombstone that
    check reads, so applying it here makes the endpoint refuse its own retry. A
    deletion that failed part-way could then never be finished, and the owner could not
    sign in either, until the tombstone expired on its own -- with half their rows still
    in the database in the meantime.

    Nothing else is relaxed. The id still comes from a verified access token and is
    still only ever the caller's own, the route still only deletes, and every other
    route keeps the fence -- so a pending deletion still cannot read or write anything.
    """
    return AppContext(user_id=bearer_user_id(request, authorization))


@router.delete("", status_code=204)
async def delete_account(
    request: Request,
    ctx: AppContext = Depends(get_deleting_context),
    verifier: PlayVerifier | None = Depends(get_play_verifier),
) -> Response:
    """Delete the caller's account and everything it owns. Idempotent and retryable.

    Only ever the caller's own id, taken from the verified token -- there is no
    parameter to pass someone else's. Deleting a user is the one operation where
    an admin override and a privilege-escalation bug are the same code path, so
    the endpoint does not have one.

    Calling it again is how both a lost response and a part-way failure are recovered:
    the sweep deletes what is left, finds the rest already gone, and answers 204 the
    same way. That is the whole reason the `User` row goes last.
    """
    await mark_account_deleting(ctx.user_id, request.app.state.settings.jwt_access_ttl_seconds)
    await drain_user_memory_tasks(ctx.user_id)
    await _cancel_subscription_if_any(ctx.user_id, verifier, request.app.state.settings)
    database = request.app.state.mongo_client[request.app.state.settings.mongo_db]
    removed: dict[str, int] = {}
    # Swept more than once. The tombstone above turns away every *new* authenticated
    # request, but one already past that check can still write a row of its own while
    # this runs -- a store install, a rate counter, a notification claim -- and a single
    # pass would leave it behind, owned by an id nobody can authenticate as. A second
    # pass takes those back at the cost of a few no-op deletes, and it does so for every
    # collection at once; the alternative is a fence inside every user-scoped writer,
    # which the next writer to be added would not have.
    # ponytail: bounded at _SWEEP_PASSES, so a request that outlives all of them still
    # leaks a row; the retry above is what cleans that up. Make the fence per-write only
    # if that stops being true.
    for _ in range(_SWEEP_PASSES):
        swept = await delete_user_data(ctx.user_id, request.app.state.extra_documents)
        swept.update(await delete_declared_plugin_data(ctx.user_id, database, request.app.state.app_collections))
        if not swept:
            break
        for name, count in swept.items():
            removed[name] = removed.get(name, 0) + count
    user = await User.get(PydanticObjectId(ctx.user_id))
    if user is not None:
        await user.delete()
        removed[User.get_settings().name] = 1
    # At INFO and with counts only, never the rows: this is the audit trail for a
    # deletion someone may ask about later, and it must not itself retain the data
    # the user asked to have removed.
    logger.info("account_deleted", user_id=ctx.user_id, removed=removed)
    return Response(status_code=204)
