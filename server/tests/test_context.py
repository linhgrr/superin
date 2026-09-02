"""server/sdk/context.py: get_app_context's find-then-insert race.

Two concurrent first-ever requests from the same never-seen device id both
see User.find_one(...) return None, and both try to insert — the loser hits
the unique index on User.device_id (server/models.py) and, before the fix,
that DuplicateKeyError propagated uncaught into an HTTP 500. This is
reachable today (two StoreViewModel instances each firing a refresh from a
LaunchedEffect, or a double-tapped Install button) and only gets more likely
once a chat stream runs alongside the store.
"""
import asyncio

from server.models import User
from server.sdk.context import get_app_context


async def test_concurrent_first_requests_from_unseen_device_do_not_500(client):
    # `client` (see conftest.py) already ran create_app's lifespan against a
    # freshly-dropped test database, so User is a registered beanie
    # Document — we can call the dependency function directly without
    # going through a real HTTP request.
    device_id = "dev-race-fresh-device"

    results = await asyncio.gather(
        *[get_app_context(x_device_id=device_id) for _ in range(10)]
    )

    # No request failed (asyncio.gather would have raised if any of the 10
    # coroutines raised an exception instead of returning an AppContext).
    user_ids = {ctx.user_id for ctx in results}
    assert len(user_ids) == 1, "all concurrent resolutions must agree on one user"

    rows = await User.find(User.device_id == device_id).to_list()
    assert len(rows) == 1, "the unique index must still only have let one row through"
    assert str(rows[0].id) == user_ids.pop()
