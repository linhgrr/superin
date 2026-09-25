from httpx import ASGITransport, AsyncClient

from server.config import Settings
from server.main import create_app
from server.tests.conftest import FIXTURE_APPS, TEST_DB, make_user
from server.tests.lifespan import LifespanManager


def _app():
    return create_app(
        settings=Settings(mongo_db=TEST_DB, jwt_secret="s", google_client_id="c"),
        apps_dir=FIXTURE_APPS,
    )


async def test_refresh_issues_new_pair_and_old_refresh_dies(core_db):
    from server.auth.refresh import issue_refresh_token

    user_id = await make_user()
    raw = await issue_refresh_token(user_id, ttl_seconds=3600)
    async with LifespanManager(_app()) as m:
        t = ASGITransport(app=m.app)
        async with AsyncClient(transport=t, base_url="http://t") as c:
            r = await c.post("/v1/auth/refresh", json={"refresh_token": raw})
            assert r.status_code == 200
            assert r.json()["user_id"] == user_id
            new = r.json()["refresh_token"]
            # Reusing the old raw now trips reuse detection:
            again = await c.post("/v1/auth/refresh", json={"refresh_token": raw})
            assert again.status_code == 401
            assert again.json()["error"]["code"] == "token_reuse_detected"
            # And the family is revoked, so `new` is dead too:
            assert (await c.post("/v1/auth/refresh", json={"refresh_token": new})).status_code == 401
