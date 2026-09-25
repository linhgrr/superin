from httpx import ASGITransport, AsyncClient

from server.main import create_app
from server.tests.conftest import FIXTURE_APPS, make_settings
from server.tests.lifespan import LifespanManager


class DeadClient:
    class admin:
        @staticmethod
        async def command(_cmd):
            raise ConnectionError("no route to host")


async def test_liveness_does_not_touch_the_database(clean_db):
    # Liveness must answer even when Mongo is unreachable, otherwise an
    # orchestrator restarts a perfectly healthy process during a DB blip.
    app = create_app(settings=make_settings(), apps_dir=FIXTURE_APPS)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            app.state.mongo_client = DeadClient()
            resp = await c.get("/health")
    assert resp.status_code == 200
    assert resp.json() == {"status": "ok"}


async def test_readiness_pings_mongo_and_reports_ok(clean_db):
    app = create_app(settings=make_settings(), apps_dir=FIXTURE_APPS)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            resp = await c.get("/health/ready")
    assert resp.status_code == 200
    assert resp.json() == {"status": "ready"}


async def test_readiness_is_503_when_mongo_is_unreachable(clean_db):
    app = create_app(settings=make_settings(), apps_dir=FIXTURE_APPS)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            app.state.mongo_client = DeadClient()
            resp = await c.get("/health/ready")
    assert resp.status_code == 503
    assert resp.json()["error"]["code"] == "not_ready"


async def test_readiness_is_503_when_mongo_client_is_none(clean_db):
    app = create_app(settings=make_settings(), apps_dir=FIXTURE_APPS)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            app.state.mongo_client = None
            resp = await c.get("/health/ready")
    assert resp.status_code == 503
    assert resp.json()["error"]["code"] == "not_ready"
