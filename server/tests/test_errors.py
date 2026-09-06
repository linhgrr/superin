import re

import pytest
from asgi_lifespan import LifespanManager
from fastapi import FastAPI, HTTPException
from httpx import ASGITransport, AsyncClient
from pydantic import BaseModel
from pymongo.errors import (
    ConfigurationError,
    DuplicateKeyError,
    ExecutionTimeout,
    ServerSelectionTimeoutError,
    WTimeoutError,
)

from server.errors import AppError, register_exception_handlers


class Body(BaseModel):
    n: int


def build_app() -> FastAPI:
    app = FastAPI()
    register_exception_handlers(app)

    @app.get("/boom")
    async def boom():
        raise RuntimeError("internal detail that must not leak")

    @app.get("/known")
    async def known():
        raise AppError("quota_exceeded", status_code=429, limit=50)

    @app.get("/framework")
    async def framework():
        raise HTTPException(status_code=404)

    @app.post("/validated")
    async def validated(body: Body):
        return {"ok": body.n}

    @app.get("/db/{kind}")
    async def db(kind: str):
        raise {
            # Not ConnectionFailure itself: the point is that the handler is reached
            # through the MRO by the subclass a real outage actually raises.
            "selection": ServerSelectionTimeoutError("no server"),
            "maxtime": ExecutionTimeout("maxTimeMS exceeded"),
            "wtimeout": WTimeoutError("write concern timed out", 64, None),
            "duplicate": DuplicateKeyError("E11000 duplicate key"),
            "config": ConfigurationError("bad option"),
        }[kind]

    return app


async def _request(app, method: str, path: str, **kwargs):
    async with LifespanManager(app) as manager:
        # raise_app_exceptions=False: Starlette's ServerErrorMiddleware always
        # re-raises an unhandled exception after sending our 500 response (so
        # a real ASGI server can still log it) — see
        # starlette/middleware/errors.py. httpx's ASGITransport defaults to
        # propagating that re-raise into the test instead of returning the
        # response that was already sent; this is exactly the /boom case
        # below, so it must be disabled here to observe the response at all.
        transport = ASGITransport(app=manager.app, raise_app_exceptions=False)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            return await c.request(method, path, **kwargs)


@pytest.mark.parametrize("kind", ["selection", "maxtime", "wtimeout"])
async def test_a_database_outage_is_a_503_not_an_internal_error(kind):
    # A DB outage is transient: 503 plus Retry-After tells the client and any load
    # balancer that retrying is worth it, where 500 says the request itself is broken.
    resp = await _request(build_app(), "GET", f"/db/{kind}")
    assert resp.status_code == 503
    assert resp.json()["error"]["code"] == "service_unavailable"
    assert resp.headers["Retry-After"] == "5"


@pytest.mark.parametrize("kind", ["duplicate", "config"])
async def test_a_pymongo_bug_is_still_a_500_not_a_fake_outage(kind):
    # The counterpart, and the reason the handler is not registered on PyMongoError
    # wholesale: DuplicateKeyError and ConfigurationError are both PyMongoError, and
    # both are bugs. Answering them with 503 would promise a retry that fails
    # identically forever, and would hide the bug behind a transient-looking blip.
    resp = await _request(build_app(), "GET", f"/db/{kind}")
    assert resp.status_code == 500
    assert resp.json()["error"]["code"] == "internal_error"
    assert "Retry-After" not in resp.headers


async def test_app_error_renders_code_and_nested_params():
    resp = await _request(build_app(), "GET", "/known")
    assert resp.status_code == 429
    assert resp.json() == {"error": {"code": "quota_exceeded", "params": {"limit": 50}}}


async def test_unhandled_exception_is_a_coded_500_that_leaks_nothing():
    resp = await _request(build_app(), "GET", "/boom")
    assert resp.status_code == 500
    assert resp.json() == {"error": {"code": "internal_error", "params": {}}}
    # The message must not reach the client: depending on what raised it can
    # carry a connection string, query contents, or another user's data.
    assert "internal detail" not in resp.text


async def test_validation_error_keeps_machine_readable_field_info():
    resp = await _request(build_app(), "POST", "/validated", json={"n": "not-an-int"})
    assert resp.status_code == 422
    error = resp.json()["error"]
    assert error["code"] == "validation_error"
    # Codes and locations, so a client can point at the offending field.
    # Deliberately NOT pydantic's `msg` (English prose) or `input` (echoes
    # back whatever the caller sent, which can be user data).
    assert error["params"]["fields"][0]["loc"] == ["body", "n"]
    assert set(error["params"]["fields"][0]) == {"loc", "type"}


async def test_framework_raised_http_exception_is_also_enveloped():
    # Starlette raises HTTPException itself for unknown routes and wrong
    # methods. Those must not be the one response shape that escapes.
    resp = await _request(build_app(), "GET", "/framework")
    assert resp.json() == {"error": {"code": "not_found", "params": {}}}

    resp = await _request(build_app(), "GET", "/no-such-route")
    assert resp.status_code == 404
    assert resp.json()["error"]["code"] == "not_found"


async def test_http_exception_headers_survive():
    # Dropping these would silently break WWW-Authenticate on 401 and Allow
    # on 405 — invisible in a JSON-body assertion, visible to a real client.
    app = build_app()

    @app.get("/needs-auth")
    async def needs_auth():
        raise HTTPException(status_code=401, headers={"WWW-Authenticate": "Bearer"})

    resp = await _request(app, "GET", "/needs-auth")
    assert resp.headers["www-authenticate"] == "Bearer"


async def test_every_error_code_is_a_machine_token(clean_db):
    # Spec section 4b: the backend never returns text for a user to read.
    from server.config import Settings
    from server.main import create_app
    from server.tests.conftest import FIXTURE_APPS, JWT_SECRET, TEST_DB, auth_headers

    app = create_app(
        settings=Settings(mongo_db=TEST_DB, jwt_secret=JWT_SECRET), apps_dir=FIXTURE_APPS
    )
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            unauthorized = await c.get("/v1/apps/demo/echo")
            forbidden = await c.get("/v1/apps/demo/echo", headers=auth_headers("d1"))
            # POST .../install, not GET .../{app_id}: there is no such GET
            # route, so a GET would return the framework's not_found and this
            # test would pass without ever exercising `unknown_app`.
            missing = await c.post(
                "/v1/store/apps/nope/install", headers=auth_headers("d1")
            )
            unmatched = await c.get("/v1/nope")

    for resp in (unauthorized, forbidden, missing, unmatched):
        code = resp.json()["error"]["code"]
        assert re.fullmatch(r"[a-z0-9_]+", code), f"not a machine code: {code!r}"


async def test_request_id_is_echoed_into_the_error_body(clean_db):
    from server.config import Settings
    from server.main import create_app
    from server.tests.conftest import FIXTURE_APPS, JWT_SECRET, TEST_DB, auth_headers

    app = create_app(
        settings=Settings(mongo_db=TEST_DB, jwt_secret=JWT_SECRET), apps_dir=FIXTURE_APPS
    )
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            resp = await c.get(
                "/v1/apps/demo/echo",
                headers={**auth_headers("d1"), "X-Request-Id": "trace-me"},
            )
    # Without this, a user's error report cannot be tied to a log line.
    assert resp.json()["error"]["request_id"] == "trace-me"


async def test_app_error_param_named_event_does_not_collide_with_structlog():
    # `event` is structlog's own positional kwarg
    # (BoundLogger.warning(event, *args, **kw)). Splatting **exc.params
    # straight into the log call means a param happening to be named `event`
    # raises TypeError *inside the AppError handler itself* — which is then
    # re-caught as a bare internal_error, silently downgrading a correctly
    # understood 429 into a 500. `AppError("rate_limited", event="chat")` is
    # an entirely natural thing for a future call site to write.
    app = build_app()

    @app.get("/collide")
    async def collide():
        raise AppError("quota_exceeded", status_code=429, event="collides")

    resp = await _request(app, "GET", "/collide")
    assert resp.status_code == 429
    assert resp.json()["error"]["code"] == "quota_exceeded"


async def test_app_error_param_with_a_non_json_native_value_still_serializes():
    # An ObjectId (or any other value plain JSON can't represent) previously
    # blew up inside envelope.model_dump(mode="json"), and that failure was
    # re-caught as a bare internal_error -- losing the real code and status
    # for a failure the handler understood perfectly. Beanie/pymongo code is
    # exactly where an ObjectId ends up in an AppError's params by accident.
    from bson import ObjectId

    app = build_app()

    @app.get("/oid")
    async def oid():
        raise AppError("task_not_found", status_code=404, oid=ObjectId())

    resp = await _request(app, "GET", "/oid")
    assert resp.status_code == 404
    assert resp.json()["error"]["code"] == "task_not_found"


async def test_unmatched_route_maps_to_not_found():
    # Pins the specific mapping in _STATUS_CODES, not just "looks like a
    # machine token" (test_every_error_code_is_a_machine_token would pass
    # just as happily if every framework status mapped to "http_error").
    resp = await _request(build_app(), "GET", "/no-such-route")
    assert resp.status_code == 404
    assert resp.json()["error"]["code"] == "not_found"


async def test_wrong_method_on_existing_route_maps_to_method_not_allowed():
    # /known is GET-only; Starlette's router raises the 405 itself before any
    # route handler runs, through the same base-class HTTPException path as
    # the 404 above.
    resp = await _request(build_app(), "POST", "/known")
    assert resp.status_code == 405
    assert resp.json()["error"]["code"] == "method_not_allowed"


@pytest.mark.parametrize(
    ("status_code", "expected_code"),
    [(401, "unauthorized"), (403, "forbidden")],
)
async def test_explicit_http_exception_status_maps_to_the_expected_code(
    status_code, expected_code
):
    # A real request through a route that raises a plain (codeless)
    # HTTPException, so this exercises _STATUS_CODES rather than calling the
    # handler function directly. Deleting _STATUS_CODES entirely (returning
    # "http_error" for every framework status) would still satisfy
    # test_every_error_code_is_a_machine_token; this pins the actual mapping
    # a client branches on.
    app = build_app()

    @app.get("/status-only")
    async def status_only():
        raise HTTPException(status_code=status_code)

    resp = await _request(app, "GET", "/status-only")
    assert resp.status_code == status_code
    assert resp.json()["error"]["code"] == expected_code


class Exploding:
    def __str__(self):
        raise RuntimeError("boom")


async def test_str_raising_param_does_not_downgrade_the_coded_status():
    # _json_safe's own fallback used to be `return str(value)`, and str() runs
    # arbitrary user code (__str__/__repr__). A value whose __str__ raises
    # propagated out of ApiErrorBody(...) construction, out of _response, and
    # was caught only by the bare-Exception handler -- so a 429 came back as
    # a 500 internal_error, the exact failure this module exists to prevent.
    app = build_app()

    @app.get("/explode")
    async def explode():
        raise AppError("rate_limited", status_code=429, limit=Exploding())

    resp = await _request(app, "GET", "/explode")
    assert resp.status_code == 429
    assert resp.json()["error"]["code"] == "rate_limited"


async def test_non_string_nested_dict_key_is_rendered_as_a_string():
    # AppError(code, **params) forces string keys at the top level, but a
    # nested dict param (e.g. meta={some_object: 1}) can still carry a
    # non-str key, and json.dumps raises TypeError on anything but
    # str/int/float/bool/None keys.
    #
    # Goes through the AppError path directly. This used to have to be
    # routed through HTTPException's dict-detail path instead, because
    # _app_error logged exc.params raw (unsanitized) and that raised first,
    # under JSON logging, before _json_safe ever ran -- see
    # test_app_error_nested_dict_key_survives_json_logging below, which pins
    # that specific failure. Now that _app_error logs _json_safe(exc.params),
    # this exercises the same _json_safe key coercion end to end through the
    # path the brief's own example names.
    from bson import ObjectId

    app = build_app()
    oid = ObjectId()

    @app.get("/nested-key")
    async def nested_key():
        raise AppError("rate_limited", status_code=429, meta={oid: 1})

    resp = await _request(app, "GET", "/nested-key")
    assert resp.status_code == 429
    error = resp.json()["error"]
    assert error["code"] == "rate_limited"
    assert error["params"]["meta"] == {str(oid): 1}


async def test_app_error_nested_dict_key_survives_json_logging():
    # _app_error used to log exc.params raw and unsanitized:
    # logger.warning("app_error", code=exc.code, params=exc.params), before
    # _json_safe ever ran. Under structlog's JSONRenderer (json_logs=True,
    # production's configuration), a value structlog can't serialize falls
    # back to repr() via JSONRenderer's own `default=` handler -- but
    # json.dumps has no equivalent hook for dict *keys*, so a non-str key
    # anywhere inside exc.params raised TypeError unconditionally, inside
    # the logging call itself, before _response/_json_safe were ever
    # reached. That TypeError was then caught only by the bare-Exception
    # handler -- downgrading a correctly-coded 429 to a bare 500
    # internal_error, in production only: ConsoleRenderer (the local/dev
    # default) reprs the whole dict and never raises, so this was invisible
    # locally and under every test that doesn't force JSON logging.
    import logging

    from bson import ObjectId

    import structlog

    from server.logging_config import configure_logging

    # configure_logging has two global side effects, not one: structlog's
    # own processor/renderer config, and the stdlib root logger's handlers
    # and level (it does `root.handlers = [handler]; root.setLevel(...)`).
    # Restoring only the former leaves the latter clobbered for every test
    # that runs after this one in the same process.
    prev_config = structlog.get_config()
    root_logger = logging.getLogger()
    prev_handlers = list(root_logger.handlers)
    prev_level = root_logger.level
    configure_logging(json_logs=True, level="INFO")
    try:
        app = build_app()
        oid = ObjectId()

        @app.get("/app-error-nested-key")
        async def app_error_nested_key():
            raise AppError("rate_limited", status_code=429, meta={oid: 1})

        resp = await _request(app, "GET", "/app-error-nested-key")
    finally:
        structlog.configure(**prev_config)
        root_logger.handlers = prev_handlers
        root_logger.setLevel(prev_level)

    assert resp.status_code == 429
    error = resp.json()["error"]
    assert error["code"] == "rate_limited"
    assert error["params"]["meta"] == {str(oid): 1}


async def test_tuple_and_set_params_render_as_json_arrays():
    # Previously fell through to the str() fallback, rendering as the string
    # "(1, 2)" rather than a JSON array a client can actually read.
    app = build_app()

    @app.get("/seq")
    async def seq():
        raise AppError("rate_limited", status_code=429, pair=(1, 2), tags={"a", "b"})

    resp = await _request(app, "GET", "/seq")
    assert resp.status_code == 429
    params = resp.json()["error"]["params"]
    assert params["pair"] == [1, 2]
    assert set(params["tags"]) == {"a", "b"}


async def test_nested_exploding_value_inside_list_inside_dict_is_contained():
    # Proves the guard sits at the leaf (wherever _json_safe recurses to),
    # not only at the top level of params.
    app = build_app()

    @app.get("/nested-explode")
    async def nested_explode():
        raise AppError(
            "rate_limited", status_code=429, meta={"items": [Exploding()]}
        )

    resp = await _request(app, "GET", "/nested-explode")
    assert resp.status_code == 429
    assert resp.json()["error"]["code"] == "rate_limited"


async def test_cyclic_dict_param_does_not_downgrade_the_coded_status():
    # A self-referential dict (d["self"] = d) recurses without end in a
    # _json_safe with no depth cap, ending in RecursionError -- caught only
    # by the bare-Exception handler, the same 429->500 degradation class as
    # test_str_raising_param_does_not_downgrade_the_coded_status, just
    # reached through unbounded recursion instead of a raising __str__.
    app = build_app()
    cyclic: dict = {}
    cyclic["self"] = cyclic

    @app.get("/cyclic")
    async def cyclic_route():
        raise AppError("rate_limited", status_code=429, meta=cyclic)

    resp = await _request(app, "GET", "/cyclic")
    assert resp.status_code == 429
    assert resp.json()["error"]["code"] == "rate_limited"


async def test_very_deeply_nested_param_does_not_downgrade_the_coded_status():
    # pydantic-core's own JSON serializer misreports plain, non-cyclic
    # nesting past roughly 100 levels as a circular reference (`ValueError:
    # Circular reference detected (depth exceeded)`) inside
    # envelope.model_dump(mode="json") in _response -- a hole adjacent to
    # _json_safe rather than in it, but closed by the same fix: _json_safe's
    # depth cap means whatever it hands to _response is never deep enough
    # (well under 100 levels) to trip pydantic-core's own limit.
    app = build_app()
    deep: dict = {"leaf": 1}
    for _ in range(200):
        deep = {"nested": deep}

    @app.get("/deep")
    async def deep_route():
        raise AppError("rate_limited", status_code=429, meta=deep)

    resp = await _request(app, "GET", "/deep")
    assert resp.status_code == 429
    assert resp.json()["error"]["code"] == "rate_limited"


async def test_bool_dict_key_keeps_its_json_shape():
    # A dict key that is already one of the five types json.dumps accepts
    # as a key (str/int/float/bool/None) must not be re-coerced through
    # _safe_str: str(True) == "True", but json.dumps({True: 1}) -- and
    # pydantic-core's own key stringification, which is what actually
    # renders this key at response-serialization time -- renders it "true".
    # Pins the shape the round-2 "normalise every non-str key" instruction
    # silently changed, which round 4 reverses for keys that were already
    # legal.
    app = build_app()

    @app.get("/bool-key")
    async def bool_key():
        raise AppError("rate_limited", status_code=429, meta={True: "yes"})

    resp = await _request(app, "GET", "/bool-key")
    assert resp.status_code == 429
    assert resp.json()["error"]["params"]["meta"] == {"true": "yes"}


async def test_none_dict_key_renders_as_json_null():
    # The one key type not passed through: pydantic-core renders a None key
    # as "None", Python's spelling, while rendering the bool keys beside it
    # as "true"/"false", JSON's. Probed against the real serializer, not
    # assumed -- an earlier round's report claimed None "should render
    # correctly (null)" and it did not. _json_key maps it so a rendered key
    # set is JSON-shaped throughout.
    app = build_app()

    @app.get("/none-key")
    async def none_key():
        raise AppError("conflict", status_code=409, meta={None: 1, True: 2})

    resp = await _request(app, "GET", "/none-key")
    assert resp.status_code == 409
    assert resp.json()["error"]["params"]["meta"] == {"null": 1, "true": 2}


from pathlib import Path

_KT_PATH = (
    Path(__file__).resolve().parents[2]
    / "platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ApiError.kt"
)


def _split_top_level(text: str) -> list[str]:
    """Split on commas that are not nested inside <>, () or []."""
    parts: list[str] = []
    current: list[str] = []
    depth = 0
    for ch in text:
        if ch in "<([":
            depth += 1
        elif ch in ">)]":
            depth -= 1
        if ch == "," and depth == 0:
            parts.append("".join(current))
            current = []
        else:
            current.append(ch)
    parts.append("".join(current))
    return parts


def _kotlin_wire_names(source: str) -> set[str]:
    """Wire-level field names of the Kotlin ApiError: the @SerialName when one
    is present, otherwise the property name."""
    body = re.search(r"data class ApiError\((.*?)\n\)", source, re.S)
    assert body, "could not find the ApiError primary constructor"
    names = set()
    for chunk in _split_top_level(body.group(1)):
        serial = re.search(r'@SerialName\("([^"]+)"\)', chunk)
        prop = re.search(r"\bval\s+([A-Za-z_]\w*)", chunk)
        if serial:
            names.add(serial.group(1))
        elif prop:
            names.add(prop.group(1))
    return names


def test_kotlin_envelope_field_names_match_the_pydantic_model():
    # Rename a field on either side and this fails here, rather than at
    # runtime on a user's phone as a silently-null error code.
    from server.errors import ApiErrorBody

    assert _kotlin_wire_names(_KT_PATH.read_text(encoding="utf-8")) == set(
        ApiErrorBody.model_fields
    )
