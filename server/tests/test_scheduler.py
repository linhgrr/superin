from asgi_lifespan import LifespanManager

from server.main import create_app
from server.scheduler import start_scheduler
from server.tests.conftest import FIXTURE_APPS, make_settings


def test_scheduler_is_disabled_when_fcm_is_off():
    app = create_app(settings=make_settings(fcm_enabled=False))

    assert start_scheduler(app) is None
    assert app.state.scheduler_task is None


async def test_lifespan_starts_and_stops_enabled_scheduler(clean_db):
    app = create_app(
        settings=make_settings(fcm_enabled=True),
        apps_dir=FIXTURE_APPS,
    )

    async with LifespanManager(app):
        task = app.state.scheduler_task
        assert task is not None
        assert task.done() is False

    assert task.done() is True
