"""Deleting an account has to reach a mini-app's collections too.

The failure mode this guards is silent by construction: delete an account, get a
204, and a plugin's rows stay behind forever under an id nobody can authenticate
as. Nothing surfaces that -- not the client, not the logs, not the next sign-in.
So these tests assert on the collections themselves rather than on the response.

The demo fixture plugin owns `demo.things`, which is what makes "every plugin's
data" testable without depending on a real plugin being present.
"""

from datetime import timedelta

import pytest
from beanie import PydanticObjectId
from httpx import ASGITransport, AsyncClient

from server import account
from server.account import _CORE_OWNED, delete_user_data
from server.agent.models import AgentAction, Conversation, Message, Report
from server.billing_routes import get_play_verifier
from server.main import create_app
from server.models import (
    CORE_DOCUMENTS,
    AccountDeletion,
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
from server.sdk import utc_now
from server.tests.conftest import FIXTURE_APPS, auth_headers, make_settings
from server.tests.lifespan import LifespanManager


@pytest.fixture
async def client(clean_db):
    app = create_app(settings=make_settings(), apps_dir=FIXTURE_APPS)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            yield c


def _demo_thing():
    """The fixture plugin's Document, reached the way the loader exposes it."""
    import sys

    return sys.modules["superin_apps.demo.service.models"].DemoThing


async def _populate(client, user_id: str) -> None:
    """Give the user a row in every collection deletion has to reach."""
    headers = auth_headers(user_id)
    assert (await client.post("/v1/store/apps/demo/install", headers=headers)).status_code == 204
    assert (await client.get("/v1/apps/demo/echo", headers=headers)).status_code == 200
    await _demo_thing()(user_id=user_id, label="a note").insert()
    conversation = await Conversation(user_id=user_id, title=None).insert()
    await Message(user_id=user_id, conversation_id=str(conversation.id), role="user", content="hi").insert()
    await AgentAction(user_id=user_id, conversation_id=str(conversation.id), app_id="demo", tool="demo.echo").insert()
    await Report(
        user_id=user_id, message_id="m", conversation_id=str(conversation.id), text="hi", reason="offensive"
    ).insert()
    await Entitlement(user_id=user_id, premium_until=utc_now() + timedelta(days=30)).insert()
    await RateCounter(
        user_id=user_id,
        bucket="ai_chat",
        window_key="w",
        used=3,
        expires_at=utc_now() + timedelta(hours=1),
    ).insert()
    await UserMemory(user_id=user_id, facts=["prefers concise replies"], updated_at=utc_now()).insert()
    await Device(user_id=user_id, fcm_token=f"token-{user_id}").insert()
    await NotificationPref(user_id=user_id, app_id="demo", enabled=False).insert()
    await NotifiedEvent(user_id=user_id, event_key="demo:event").insert()


async def test_deleting_an_account_reaches_a_plugins_own_collection(client):
    user = str(PydanticObjectId())
    await User(id=PydanticObjectId(user), google_sub=f"sub-{user}").insert()
    await _populate(client, user)
    assert await _demo_thing().find(_demo_thing().user_id == user).count() == 1

    assert (await client.delete("/v1/account", headers=auth_headers(user))).status_code == 204

    # The point of the whole endpoint: the shell knows nothing about `demo.things`,
    # and it is gone anyway, because the registry could list the Document and the
    # loader guarantees it has a user_id.
    assert await _demo_thing().find(_demo_thing().user_id == user).count() == 0
    assert await UserApp.find(UserApp.user_id == user).count() == 0
    assert await Entitlement.find(Entitlement.user_id == user).count() == 0
    assert await RateCounter.find(RateCounter.user_id == user).count() == 0
    assert await UserMemory.find(UserMemory.user_id == user).count() == 0
    assert await Device.find(Device.user_id == user).count() == 0
    assert await NotificationPref.find(NotificationPref.user_id == user).count() == 0
    assert await NotifiedEvent.find(NotifiedEvent.user_id == user).count() == 0
    # Chat history is the most personal data in the app and the easiest to forget:
    # it is registered through the same `extra_documents` list as a plugin's, not
    # through CORE_DOCUMENTS, and the first version of the endpoint left it behind.
    assert await Conversation.find(Conversation.user_id == user).count() == 0
    assert await Message.find(Message.user_id == user).count() == 0
    assert await AgentAction.find(AgentAction.user_id == user).count() == 0
    assert await Report.find(Report.user_id == user).count() == 0
    assert await User.get(PydanticObjectId(user)) is None


async def test_another_users_data_is_untouched(client):
    # The counterpart to reaching everything: reaching only the caller's own rows.
    # A `delete()` with a missing filter would pass every assertion above.
    victim, bystander = str(PydanticObjectId()), str(PydanticObjectId())
    for uid in (victim, bystander):
        await User(id=PydanticObjectId(uid), google_sub=f"sub-{uid}").insert()
        await _populate(client, uid)

    assert (await client.delete("/v1/account", headers=auth_headers(victim))).status_code == 204

    assert await _demo_thing().find(_demo_thing().user_id == bystander).count() == 1
    assert await Message.find(Message.user_id == bystander).count() == 1
    assert await UserApp.find(UserApp.user_id == bystander).count() == 1
    assert await Entitlement.find(Entitlement.user_id == bystander).count() == 1
    assert await UserMemory.find(UserMemory.user_id == bystander).count() == 1
    assert await Device.find(Device.user_id == bystander).count() == 1
    assert await NotificationPref.find(NotificationPref.user_id == bystander).count() == 1
    assert await NotifiedEvent.find(NotifiedEvent.user_id == bystander).count() == 1
    assert await User.get(PydanticObjectId(bystander)) is not None


async def test_deletion_leaves_no_usable_session(client):
    # Refresh tokens are deleted first, before anything that could fail. A
    # half-finished deletion must not leave a live session pointing at an account
    # that is partly gone.
    user = str(PydanticObjectId())
    await User(id=PydanticObjectId(user), google_sub=f"sub-{user}").insert()
    await RefreshToken(
        user_id=user,
        family_id="f1",
        token_hash="h1",
        expires_at=utc_now() + timedelta(days=30),
    ).insert()

    assert (await client.delete("/v1/account", headers=auth_headers(user))).status_code == 204

    assert await RefreshToken.find(RefreshToken.user_id == user).count() == 0


async def test_a_second_deletion_is_not_an_error(client):
    # Play's flow can retry, and a client that loses the response has no way to
    # tell a completed deletion from a failed one. The second call finds nothing
    # and says so the same way.
    user = str(PydanticObjectId())
    await User(id=PydanticObjectId(user), google_sub=f"sub-{user}").insert()
    await _populate(client, user)

    first = await client.delete("/v1/account", headers=auth_headers(user))
    second = await client.delete("/v1/account", headers=auth_headers(user))

    assert (first.status_code, second.status_code) == (204, 204)


async def test_a_deletion_that_failed_part_way_can_be_retried(client):
    """The recovery path, through the real endpoint.

    The first call writes the tombstone, then fails inside the sweep. Everything that
    check normally guards is now refused for this user -- which is the point -- but the
    deletion itself has to remain reachable, or the account sits half-deleted with no
    way to finish until the tombstone expires on its own.
    """
    user = str(PydanticObjectId())
    await User(id=PydanticObjectId(user), google_sub=f"sub-{user}").insert()
    await _populate(client, user)

    failing = [True]
    original = Entitlement.find

    def explode_once(*args, **kwargs):
        if failing[0]:
            failing[0] = False
            raise RuntimeError("the collection was briefly unreachable")
        return original(*args, **kwargs)

    Entitlement.find = explode_once
    try:
        with pytest.raises(RuntimeError):
            await client.delete("/v1/account", headers=auth_headers(user))
    finally:
        Entitlement.find = original

    # The tombstone stands, so ordinary access stays closed even though rows survive.
    assert await AccountDeletion.find_one(AccountDeletion.user_id == user) is not None
    assert (await client.get("/v1/store/apps", headers=auth_headers(user))).status_code == 401
    assert await User.get(PydanticObjectId(user)) is not None

    # ...and the owner can still finish what they started.
    assert (await client.delete("/v1/account", headers=auth_headers(user))).status_code == 204
    assert await _demo_thing().find(_demo_thing().user_id == user).count() == 0
    assert await Entitlement.find(Entitlement.user_id == user).count() == 0
    assert await User.get(PydanticObjectId(user)) is None


async def test_a_row_written_during_the_sweep_does_not_survive_it(client, monkeypatch):
    """A request already past the tombstone check can still write while the sweep runs.

    `POST /v1/store/apps/{id}/install` is the shape of it: the fence is read once when
    the request is authorised and the `UserApp` row lands afterwards, so a sweep of one
    pass leaves that row behind, owned by an id nobody can authenticate as. Driven here
    by writing from inside the sweep, which is that interleaving exactly and repeats.
    """
    user = str(PydanticObjectId())
    await User(id=PydanticObjectId(user), google_sub=f"sub-{user}").insert()
    await _populate(client, user)

    original = account.delete_declared_plugin_data
    wrote = []

    async def write_during_the_sweep(user_id, database, collection_names):
        removed = await original(user_id, database, collection_names)
        if not wrote:
            wrote.append(True)
            await UserApp(user_id=user_id, app_id="demo").insert()
        return removed

    monkeypatch.setattr(account, "delete_declared_plugin_data", write_during_the_sweep)

    assert (await client.delete("/v1/account", headers=auth_headers(user))).status_code == 204

    assert wrote, "the write never happened, so this asserts nothing"
    assert await UserApp.find(UserApp.user_id == user).count() == 0


async def test_the_user_row_goes_last(client):
    # Not cosmetic. Delete the User first and a failure part-way leaves rows owned
    # by an id nobody can sign in as, so nothing can ever reach them again; delete
    # it last and the account can simply call again. This pins the ordering by
    # failing the step after it and checking what survived.
    user = str(PydanticObjectId())
    await User(id=PydanticObjectId(user), google_sub=f"sub-{user}").insert()
    await Entitlement(user_id=user).insert()

    class Exploding:
        user_id = "unused"

        @staticmethod
        def find(*_args, **_kwargs):
            raise RuntimeError("plugin collection is unreachable")

    with pytest.raises(RuntimeError):
        await delete_user_data(user, [Exploding])

    # The account is still there to try again with -- which is the only reason the
    # leftovers below are recoverable at all.
    assert await User.get(PydanticObjectId(user)) is not None
    assert await Entitlement.find(Entitlement.user_id == user).count() == 0


async def test_a_user_who_owns_nothing_deletes_cleanly(client):
    user = str(PydanticObjectId())
    await User(id=PydanticObjectId(user), google_sub=f"sub-{user}").insert()

    assert (await client.delete("/v1/account", headers=auth_headers(user))).status_code == 204

    assert await User.get(PydanticObjectId(user)) is None


def test_every_user_owned_collection_is_reached():
    """The guard for the next Document someone adds.

    Chat history was missed on the first pass: Conversation and Message key on
    `user_id` but arrive through `extra_documents` rather than CORE_DOCUMENTS, so
    an endpoint that took only `registry.all_documents()` deleted the account and
    kept every message in it. A hand-kept list of collections is exactly the kind
    that goes stale, so this derives the answer from what Beanie is initialised
    with and will fail for the next one regardless of which list it arrives in.

    `User` is absent from `owned` because it keys on its own `id`, not a
    `user_id`; the endpoint handles it separately after both the registered and
    manifest-declared collection inventories have been drained.
    """
    app = create_app(settings=make_settings(), apps_dir=FIXTURE_APPS)
    registered = [*CORE_DOCUMENTS, *app.state.extra_documents]
    owned = {d for d in registered if "user_id" in d.model_fields and d is not AccountDeletion}
    reached = {*_CORE_OWNED, *app.state.extra_documents}

    missed = sorted(d.__name__ for d in owned - reached)
    assert not missed, f"account deletion never touches: {missed}"


class _RecordingVerifier:
    """A fake PlayVerifier whose `cancel` records its calls (and, on demand,
    raises) -- `verify`/`acknowledge` are unused by the deletion path."""

    def __init__(self, raise_on_cancel: bool = False) -> None:
        self._raise_on_cancel = raise_on_cancel
        self.calls: list[tuple[str, str]] = []

    async def verify(self, purchase_token: str):
        raise NotImplementedError

    async def acknowledge(self, product_id: str, purchase_token: str) -> None:
        return None

    async def cancel(self, product_id: str, purchase_token: str) -> None:
        self.calls.append((product_id, purchase_token))
        if self._raise_on_cancel:
            raise RuntimeError("Play is unreachable")


async def test_deletion_cancels_active_subscription(clean_db):
    user = str(PydanticObjectId())
    verifier = _RecordingVerifier()
    app = create_app(settings=make_settings(), apps_dir=FIXTURE_APPS)
    app.dependency_overrides[get_play_verifier] = lambda: verifier
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            await User(id=PydanticObjectId(user), google_sub=f"sub-{user}").insert()
            await Entitlement(
                user_id=user, purchase_token="tok-xyz", premium_until=utc_now() + timedelta(days=30)
            ).insert()

            resp = await c.delete("/v1/account", headers=auth_headers(user))

            assert resp.status_code == 204
            assert verifier.calls == [(make_settings().premium_product_id, "tok-xyz")]
            assert await Entitlement.find(Entitlement.user_id == user).count() == 0
            assert await User.get(PydanticObjectId(user)) is None


async def test_deletion_succeeds_even_when_cancel_raises(clean_db):
    # Best-effort: a verifier that fails to cancel must not break deletion.
    user = str(PydanticObjectId())
    verifier = _RecordingVerifier(raise_on_cancel=True)
    app = create_app(settings=make_settings(), apps_dir=FIXTURE_APPS)
    app.dependency_overrides[get_play_verifier] = lambda: verifier
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            await User(id=PydanticObjectId(user), google_sub=f"sub-{user}").insert()
            await Entitlement(
                user_id=user, purchase_token="tok-xyz", premium_until=utc_now() + timedelta(days=30)
            ).insert()

            resp = await c.delete("/v1/account", headers=auth_headers(user))

            assert resp.status_code == 204
            assert verifier.calls == [(make_settings().premium_product_id, "tok-xyz")]
            assert await User.get(PydanticObjectId(user)) is None


async def test_deletion_skips_cancel_when_there_is_no_purchase_token(clean_db):
    user = str(PydanticObjectId())
    verifier = _RecordingVerifier()
    app = create_app(settings=make_settings(), apps_dir=FIXTURE_APPS)
    app.dependency_overrides[get_play_verifier] = lambda: verifier
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            await User(id=PydanticObjectId(user), google_sub=f"sub-{user}").insert()
            await Entitlement(user_id=user, premium_until=utc_now() + timedelta(days=30)).insert()

            resp = await c.delete("/v1/account", headers=auth_headers(user))

            assert resp.status_code == 204
            assert verifier.calls == []
