from server.config import Settings
from server.main import create_app
from server.tests.conftest import FIXTURE_APPS, TEST_DB


def test_timeout_settings_have_bounded_defaults():
    s = Settings()
    # Unbounded is the dangerous default: a hung socket holds a worker forever.
    assert 0 < s.mongo_server_selection_timeout_ms <= 10_000
    assert 0 < s.mongo_connect_timeout_ms <= 10_000
    assert 0 < s.mongo_socket_timeout_ms <= 30_000


def test_cors_defaults_to_deny():
    # An open default would let any origin call the API from a browser with
    # the caller's credentials attached.
    assert Settings().cors_origins == []


def test_cors_middleware_absent_when_no_origins_configured():
    app = create_app(settings=Settings(mongo_db=TEST_DB, jwt_secret="s"), apps_dir=FIXTURE_APPS)
    names = [m.cls.__name__ for m in app.user_middleware]
    assert "CORSMiddleware" not in names


def test_cors_middleware_present_when_origins_configured():
    app = create_app(
        settings=Settings(
            mongo_db=TEST_DB, jwt_secret="s", cors_origins=["https://app.example.com"]
        ),
        apps_dir=FIXTURE_APPS,
    )
    names = [m.cls.__name__ for m in app.user_middleware]
    assert "CORSMiddleware" in names
