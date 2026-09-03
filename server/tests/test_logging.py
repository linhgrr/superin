import json
import logging

from server.logging_config import configure_logging, get_logger


def test_json_logs_carry_event_and_level(capsys):
    configure_logging(json_logs=True, level="INFO")
    get_logger("test").info("hello", extra_field=7)
    line = capsys.readouterr().out.strip()
    payload = json.loads(line)
    assert payload["event"] == "hello"
    assert payload["extra_field"] == 7
    assert payload["level"] == "info"
    assert "timestamp" in payload


def test_level_filtering_drops_debug(capsys):
    configure_logging(json_logs=True, level="INFO")
    get_logger("test").debug("should not appear")
    assert capsys.readouterr().out.strip() == ""


def test_stdlib_logging_is_routed_through_structlog(capsys):
    # uvicorn and pymongo log through stdlib logging, not structlog. If those
    # records bypass our formatter, half of production's log output is a
    # different shape and un-parseable by a log aggregator.
    configure_logging(json_logs=True, level="INFO")
    logging.getLogger("uvicorn.error").info("from stdlib")
    payload = json.loads(capsys.readouterr().out.strip())
    assert payload["event"] == "from stdlib"


from asgi_lifespan import LifespanManager
from httpx import ASGITransport, AsyncClient

from server.config import Settings
from server.main import create_app
from server.tests.conftest import FIXTURE_APPS, TEST_DB


async def test_request_id_is_returned_and_logged(clean_db, capsys):
    app = create_app(settings=Settings(mongo_db=TEST_DB, jwt_secret="s"), apps_dir=FIXTURE_APPS)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            resp = await c.get("/health")

    assert resp.status_code == 200
    request_id = resp.headers["x-request-id"]
    assert request_id

    access_lines = [
        json.loads(line)
        for line in capsys.readouterr().out.splitlines()
        if line.startswith("{") and '"http_request"' in line
    ]
    assert len(access_lines) == 1
    entry = access_lines[0]
    assert entry["request_id"] == request_id
    assert entry["method"] == "GET"
    assert entry["path"] == "/health"
    assert entry["status_code"] == 200
    assert isinstance(entry["duration_ms"], float)


async def test_client_supplied_request_id_is_honoured(clean_db, capsys):
    # A gateway or mobile client that already has a correlation id must be
    # able to pass it in, or traces break at the process boundary.
    app = create_app(settings=Settings(mongo_db=TEST_DB, jwt_secret="s"), apps_dir=FIXTURE_APPS)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            resp = await c.get("/health", headers={"X-Request-Id": "abc-123"})

    assert resp.headers["x-request-id"] == "abc-123"


async def test_malformed_client_request_id_is_replaced(clean_db, capsys):
    # The header is client-controlled and echoed into every log line for the
    # request, so an over-long or otherwise non-matching value must not be
    # honoured verbatim — it would otherwise inflate every log line a client
    # can trigger. A generated id is minted instead of rejecting the request.
    app = create_app(settings=Settings(mongo_db=TEST_DB, jwt_secret="s"), apps_dir=FIXTURE_APPS)
    bogus = "x" * 200  # exceeds the 128-char cap
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            resp = await c.get("/health", headers={"X-Request-Id": bogus})

    assert resp.status_code == 200
    request_id = resp.headers["x-request-id"]
    assert request_id != bogus
    assert request_id  # still a non-empty, generated id


async def test_request_id_reaches_a_logger_inside_a_handler(clean_db, capsys):
    # The point of binding into structlog.contextvars, rather than passing
    # request_id as a kwarg on the middleware's own log call: code deep in a
    # handler, with no access to the request, still logs the correlation id.
    # Without this test, an implementation that hardcodes the kwarg on that
    # one line passes the whole suite while breaking correlation everywhere.
    app = create_app(settings=Settings(mongo_db=TEST_DB, jwt_secret="s"), apps_dir=FIXTURE_APPS)

    @app.get("/logs-from-handler")
    async def logs_from_handler():
        get_logger("handler").info("from_handler")
        return {"ok": True}

    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            resp = await c.get(
                "/logs-from-handler", headers={"X-Request-Id": "trace-handler"}
            )

    assert resp.headers["x-request-id"] == "trace-handler"
    handler_lines = [
        json.loads(line)
        for line in capsys.readouterr().out.splitlines()
        if line.startswith("{") and '"from_handler"' in line
    ]
    assert len(handler_lines) == 1
    assert handler_lines[0]["request_id"] == "trace-handler"
