# Sub-project 2a — Prod Hardening Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make the FastAPI backend operationally production-ready — observable, bounded, paginated, rate-limited, migratable — and pay off the two backend debts sub-project 1 deliberately deferred.

**Architecture:** Every item is a thin cross-cutting layer added to the existing `create_app()` factory or the existing plugin SDK, using the library mechanism that already exists rather than a bespoke one: `structlog` for logging, FastAPI exception handlers for the error envelope, `CORSMiddleware` for CORS, Motor's own timeout kwargs for DB bounds, `beanie.migrations` for schema evolution, and an atomic `find_one_and_update` for quota. Nothing here changes the plugin discovery contract.

**Tech Stack:** Python 3.12, FastAPI, Beanie/Motor on MongoDB, structlog, pytest. Android side touched only where an API contract change forces it (Task 9).

**Spec:** `docs/superpowers/specs/2026-09-02-superin-platform-design.md` — section 10 item 2a, section 11, and section 5's entitlement rules (quota must be atomic).

**Predecessor:** sub-project 1, complete. Its decision log is `docs/superpowers/decisions/2026-09-02-sub-project-1-rulings.md`; rulings R58 and R60 are the two debts Tasks 8 and 7 discharge.

## Global Constraints

- Python ≥ 3.12; deps managed by `uv`; tests run `uv run pytest` from repo root.
- All API paths prefixed `/v1`, **except** `/health*` which stays at root (load balancers and container orchestrators expect it there).
- Backend must not connect to the DB at import time or in `create_app()` — only inside the lifespan. `tools/codegen/generate.py` calls `app.openapi()` with no MongoDB available, and the CI drift gate depends on that.
- Code under any `generated/` directory is never hand-edited — only produced by `uv run python tools/codegen/generate.py`.
- Isolation rules (enforced by `tools/lint/check_isolation.py`): `apps/*/service` may import only stdlib, third-party, and `server.sdk`; `apps/*/ui` may declare no `project(":` dependency at all; no plugin may reference another plugin.
- Conventional commits (`feat:`, `fix:`, `test:`, `chore:`, `refactor:`, `docs:`).
- **Every error response, with no exceptions, is `{"error": {"code": "<machine_code>", "params": {...}, "request_id": "..."}}`** — established in Task 2, which converts the whole codebase onto it. Application code raises `AppError`, never `HTTPException`; plugins import `AppError` from `server.sdk`. No error body ever contains prose for a user to read (spec section 4b): the backend emits codes, the client renders text.
- Prefer an established library or an existing framework feature over hand-rolling. Name which one you used.
- **Kotlin and Compose work goes through this repo's `kta-*` tooling** (in `.claude/`), not straight into an editor:
  - **`kta-compose-developer` is for `@Composable` work only** — it is a Jetpack Compose specialist that refuses non-UI work. Neither of this plan's Kotlin halves qualifies: Task 2 steps 9-15 are a `@Serializable` data class, Ktor client configuration and a `when` expression; Task 9 steps 8-9 are an API interface and a ViewModel. Both go to a general implementer. Task 9's `TodoScreen` change (one trailing `LazyColumn` item) is the only Composable edit here and is too small to be worth its own dispatch. Reserve that agent for 2b Tasks 5 and 7 and 2c Tasks 9 and 10, which are real screens.
  - Writing Kotlin unit tests: **`kta-unit-test`** skill.
  - Reviewing any Kotlin diff: **`kta-code-review`** skill, in addition to the task review.
  - `kta-compose-optimizer` needs exactly one `@Composable` and iterates through `AskUserQuestion`, so it is a poor fit for autonomous execution here; leave it for the chat UI in 2c. `kta-module` applies only if a new Gradle module appears — none does in 2a. The design/PRD pipeline skills (`kta-idea-pipeline`, `kta-prd-pipeline`, `kta-design-spec`, `kta-compose-design-tokens`) are product-phase and out of scope for 2a.

## File Structure

```
server/
├── config.py            # MODIFY  — settings for logging, CORS, DB timeouts, rate limits
├── main.py              # MODIFY  — wire logging, middleware, handlers, health, CORS
├── db.py                # MODIFY  — Motor timeout kwargs
├── models.py            # MODIFY  — RateCounter document
├── logging_config.py    # NEW     — structlog configuration (one responsibility: how logs are formatted)
├── middleware.py        # NEW     — request-id binding + access log
├── errors.py            # NEW     — AppError + the four exception handlers
├── store.py             # MODIFY  — raise AppError instead of HTTPException
├── health.py            # NEW     — /health (liveness) and /health/ready (readiness)
├── pagination.py        # NEW     — keyset cursor encode/decode + Page envelope
├── ratelimit.py         # NEW     — atomic Mongo counter, dependency factory
├── migrations/          # NEW     — beanie migration scripts
│   └── 20260902000000_baseline_indexes.py
└── sdk/
    ├── __init__.py      # MODIFY  — export AppError, UtcMillis, ScopedRepo, Page
    ├── context.py       # MODIFY  — AppError raises + AppContext.repo(Model)
    └── datetime_utils.py# MODIFY  — add UtcMillis annotated type

platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/
├── ApiError.kt          # NEW     — envelope DTO + ApiException
├── PlatformHttp.kt      # MODIFY  — response validator turning non-2xx into ApiException
└── ErrorMessages.kt     # MODIFY  — map by error code, not HTTP status

apps/todo/
├── service/models.py    # MODIFY  — created_at: UtcMillis, TodoTaskPage
├── service/api.py       # MODIFY  — AppError + scoped repo + paginated list
├── service/tools.py     # MODIFY  — scoped repo
└── ui/src/main/kotlin/
    ├── TodoApi.kt       # MODIFY  — paginated list signature
    ├── TodoViewModel.kt # MODIFY  — page accumulation + loadMore()
    └── TodoScreen.kt    # MODIFY  — "Tải thêm" affordance

tools/lint/check_isolation.py  # MODIFY — forbid raw Document.find( in plugin service code
tools/codegen/postprocess.py   # MODIFY — skip the envelope schemas (see Task 2 Step 7)
```

**Two tasks span both languages, and that is not incidental.** Task 2 (the error envelope) and Task 9 (pagination) each change a contract the Android client consumes. Splitting either into a backend task and a client task would leave the repo failing CI in between, so each commits both halves.

---

### Task 1: Structured logging with request correlation

**Files:**
- Create: `server/logging_config.py`
- Create: `server/middleware.py`
- Modify: `server/config.py`
- Modify: `server/main.py`
- Test: `server/tests/test_logging.py`

**Interfaces:**
- Produces: `configure_logging(json_logs: bool, level: str) -> None`; `RequestContextMiddleware` (Starlette `BaseHTTPMiddleware` subclass); `get_logger(name: str) -> structlog.BoundLogger`. Every later task logs through `get_logger(__name__)`.
- Consumes: `Settings` from `server/config.py`.

- [ ] **Step 1: Add the dependency**

```bash
uv add structlog
```

Expected: `pyproject.toml` gains `structlog>=24` under `[project] dependencies`, `uv.lock` updated. Logging is runtime behavior, not tooling, so it belongs in the main dependency list — not the `dev` group.

- [ ] **Step 2: Write the failing test**

`server/tests/test_logging.py`:

```python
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
```

- [ ] **Step 3: Run the tests to verify they fail**

Run: `uv run pytest server/tests/test_logging.py -v`
Expected: FAIL — `ModuleNotFoundError: No module named 'server.logging_config'`

- [ ] **Step 4: Implement the logging configuration**

`server/logging_config.py`:

```python
"""structlog configuration.

Single responsibility: decide how a log line is shaped. Nothing here knows
about HTTP; request-scoped fields are bound by `server.middleware`.

stdlib `logging` is routed through the same pipeline on purpose — uvicorn,
motor and pymongo all log through stdlib, and if those records skipped this
formatter then a log aggregator would receive two different shapes from one
process.
"""

import logging
import sys

import structlog


def configure_logging(json_logs: bool, level: str) -> None:
    shared_processors = [
        structlog.contextvars.merge_contextvars,
        structlog.stdlib.add_log_level,
        structlog.processors.TimeStamper(fmt="iso", utc=True),
        structlog.processors.StackInfoRenderer(),
        structlog.processors.format_exc_info,
    ]
    renderer = (
        structlog.processors.JSONRenderer()
        if json_logs
        else structlog.dev.ConsoleRenderer(colors=False)
    )

    structlog.configure(
        processors=[*shared_processors, renderer],
        wrapper_class=structlog.make_filtering_bound_logger(
            logging.getLevelNamesMapping()[level.upper()]
        ),
        logger_factory=structlog.PrintLoggerFactory(file=sys.stdout),
        cache_logger_on_first_use=False,
    )

    # Route stdlib records (uvicorn, pymongo) through the same renderer.
    handler = logging.StreamHandler(sys.stdout)
    handler.setFormatter(
        structlog.stdlib.ProcessorFormatter(
            foreign_pre_chain=shared_processors, processor=renderer
        )
    )
    root = logging.getLogger()
    root.handlers = [handler]
    root.setLevel(level.upper())


def get_logger(name: str) -> structlog.stdlib.BoundLogger:
    return structlog.get_logger(name)
```

Note `cache_logger_on_first_use=False`: the tests call `configure_logging` repeatedly, and caching would pin the first configuration for the whole session.

- [ ] **Step 5: Run the tests to verify they pass**

Run: `uv run pytest server/tests/test_logging.py -v`
Expected: PASS (3 tests)

- [ ] **Step 6: Write the failing middleware test**

Append to `server/tests/test_logging.py`:

```python
import json

from asgi_lifespan import LifespanManager
from httpx import ASGITransport, AsyncClient

from server.config import Settings
from server.main import create_app
from server.tests.conftest import FIXTURE_APPS, TEST_DB


async def test_request_id_is_returned_and_logged(clean_db, capsys):
    app = create_app(settings=Settings(mongo_db=TEST_DB), apps_dir=FIXTURE_APPS)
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
    app = create_app(settings=Settings(mongo_db=TEST_DB), apps_dir=FIXTURE_APPS)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            resp = await c.get("/health", headers={"X-Request-Id": "abc-123"})

    assert resp.headers["x-request-id"] == "abc-123"
```

- [ ] **Step 7: Run to verify they fail**

Run: `uv run pytest server/tests/test_logging.py -v -k request`
Expected: FAIL — `KeyError: 'x-request-id'`

- [ ] **Step 8: Implement the middleware**

`server/middleware.py`:

```python
"""Request-scoped logging context.

Binds a request id into structlog's contextvars so every log line emitted
while handling a request carries it — including lines from code that has no
access to the request object. Emits exactly one access log line per request.
"""

import time
import uuid

import structlog
from starlette.middleware.base import BaseHTTPMiddleware
from starlette.requests import Request

from server.logging_config import get_logger

logger = get_logger(__name__)

REQUEST_ID_HEADER = "X-Request-Id"


class RequestContextMiddleware(BaseHTTPMiddleware):
    async def dispatch(self, request: Request, call_next):
        request_id = request.headers.get(REQUEST_ID_HEADER) or str(uuid.uuid4())
        structlog.contextvars.clear_contextvars()
        structlog.contextvars.bind_contextvars(request_id=request_id)
        request.state.request_id = request_id

        started = time.perf_counter()
        try:
            response = await call_next(request)
        except Exception:
            # The exception handlers in server/errors.py turn this into a
            # response, but BaseHTTPMiddleware sees it raised. Log it here so
            # a failed request always produces exactly one access line.
            logger.exception(
                "http_request",
                method=request.method,
                path=request.url.path,
                status_code=500,
                duration_ms=round((time.perf_counter() - started) * 1000, 3),
            )
            raise

        logger.info(
            "http_request",
            method=request.method,
            path=request.url.path,
            status_code=response.status_code,
            duration_ms=round((time.perf_counter() - started) * 1000, 3),
        )
        response.headers[REQUEST_ID_HEADER] = request_id
        return response
```

- [ ] **Step 9: Add the settings and wire it up**

In `server/config.py`, add to `Settings`:

```python
    log_level: str = "INFO"
    log_json: bool = True
```

In `server/main.py`, add the imports and wire logging + middleware inside `create_app`, immediately after `app.state.settings` is assigned:

```python
from server.logging_config import configure_logging
from server.middleware import RequestContextMiddleware
```

```python
    configure_logging(
        json_logs=app.state.settings.log_json,
        level=app.state.settings.log_level,
    )
    app.add_middleware(RequestContextMiddleware)
```

- [ ] **Step 10: Run the full suite**

Run: `uv run pytest -v`
Expected: PASS, all previously-passing tests still green (83 passed, 1 skipped before this task, plus the 5 new ones).

- [ ] **Step 11: Commit**

```bash
git add pyproject.toml uv.lock server/logging_config.py server/middleware.py server/config.py server/main.py server/tests/test_logging.py
git commit -m "feat(obs): structured logging with request correlation"
```

---

### Task 2: One error envelope, backend and client

**Files:**
- Create: `server/errors.py`
- Modify: `server/main.py`, `server/sdk/__init__.py`, `server/sdk/context.py`, `server/store.py`
- Modify: `apps/todo/service/api.py`
- Modify: `tools/codegen/postprocess.py`
- Create: `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ApiError.kt`
- Modify: `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/PlatformHttp.kt`
- Modify: `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ErrorMessages.kt`
- Modify: `apps/todo/ui/src/main/kotlin/TodoApi.kt` (a stale comment)
- Test: `server/tests/test_errors.py`, `platform/android/sdk/src/test/kotlin/ApiErrorTest.kt`

**Interfaces:**
- Produces (Python): `AppError(code: str, status_code: int = 400, **params)`; `ApiErrorBody` / `ErrorEnvelope` Pydantic models; `register_exception_handlers(app: FastAPI) -> None`. `AppError` is **re-exported from `server.sdk`** — plugins may not import `server.errors` (the isolation lint allows plugins only stdlib, third-party, and `server.sdk`). Tasks 3, 6, 8 and 9 raise it.
- Produces (Kotlin): `ApiError(code, params, requestId)`; `ApiException(error, httpStatus)`; `Throwable.toUserMessage()` branching on `error.code`.
- Consumes: `get_logger` from Task 1; `request.state.request_id` from Task 1's middleware.

**The envelope.** Every error response, with no exceptions, is:

```json
{"error": {"code": "quota_exceeded", "params": {"limit": 50}, "request_id": "8f1c…"}}
```

This is the shape spec section 4b already documents. Three deliberate choices:

- **`params` is nested, not flattened.** A param named `code` or `request_id` can never collide with the envelope's own keys, and the Kotlin side deserializes a clean `Map<String, JsonElement>` instead of an open-ended object.
- **`request_id` travels in the body.** Task 1's middleware already has it. A user sends a screenshot, you grep one id and get every log line for that request. It costs nothing to include and is the difference between a diagnosable and an undiagnosable bug report.
- **No prose, ever.** Per spec section 4b the backend emits machine codes; the client renders text. This task ends with a test asserting every error code is a single machine token.

**Why this replaces `{"detail": ...}` outright rather than extending it.** Two findings from reading the current code:

1. **The Android client never reads the error body at all.** `toUserMessage()` branches purely on HTTP status; the `{"detail":...}` bodies in the Kotlin test fixtures are filler that nothing asserts on. So the backend carefully emits `app_not_installed` and the client throws it away, mapping `403 → "Ứng dụng chưa được cài đặt."` That is already wrong the moment 403 means anything else — and Task 6's `rate_limited` plus sub-project 3's auth failures make 401/403/429 ambiguous immediately.
2. `{"detail": ...}` is FastAPI's default key, not a designed contract. It arrives as a bare string for unhandled errors and as a list for validation errors, so "read `detail.code`" is not true of every response today.

Keeping it would mean shipping a half-normalized envelope that every later sub-project has a reason not to finish. So this task converts **every** raise site and updates the client to parse the code.

**Note on the Kotlin half.** `toUserMessage()` still returns hardcoded Vietnamese strings; sub-project 2b replaces them with `@StringRes`. What matters here is that the `when (error.code)` branch structure exists — that is the shape 2b needs, and retrofitting it later would mean touching every call site twice.

- [ ] **Step 1: Write the failing backend test**

`server/tests/test_errors.py`:

```python
import re

from asgi_lifespan import LifespanManager
from fastapi import FastAPI, HTTPException
from httpx import ASGITransport, AsyncClient
from pydantic import BaseModel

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

    return app


async def _request(app, method: str, path: str, **kwargs):
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            return await c.request(method, path, **kwargs)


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
    from server.tests.conftest import FIXTURE_APPS, TEST_DB

    app = create_app(settings=Settings(mongo_db=TEST_DB), apps_dir=FIXTURE_APPS)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            unauthorized = await c.get("/v1/apps/demo/echo")
            forbidden = await c.get("/v1/apps/demo/echo", headers={"X-Device-Id": "d1"})
            # POST .../install, not GET .../{app_id}: there is no such GET
            # route, so a GET would return the framework's not_found and this
            # test would pass without ever exercising `unknown_app`.
            missing = await c.post(
                "/v1/store/apps/nope/install", headers={"X-Device-Id": "d1"}
            )
            unmatched = await c.get("/v1/nope")

    for resp in (unauthorized, forbidden, missing, unmatched):
        code = resp.json()["error"]["code"]
        assert re.fullmatch(r"[a-z0-9_]+", code), f"not a machine code: {code!r}"


async def test_request_id_is_echoed_into_the_error_body(clean_db):
    from server.config import Settings
    from server.main import create_app
    from server.tests.conftest import FIXTURE_APPS, TEST_DB

    app = create_app(settings=Settings(mongo_db=TEST_DB), apps_dir=FIXTURE_APPS)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            resp = await c.get(
                "/v1/apps/demo/echo",
                headers={"X-Device-Id": "d1", "X-Request-Id": "trace-me"},
            )
    # Without this, a user's error report cannot be tied to a log line.
    assert resp.json()["error"]["request_id"] == "trace-me"
```

- [ ] **Step 2: Run to verify it fails**

Run: `uv run pytest server/tests/test_errors.py -v`
Expected: FAIL — `ModuleNotFoundError: No module named 'server.errors'`

- [ ] **Step 3: Implement the envelope**

`server/errors.py`:

```python
"""One error shape for every failure path.

Every error response is `{"error": {"code", "params", "request_id"}}` — no
exceptions, including the 404 Starlette raises for an unknown route. A client
that can branch on `code` for some failures but has to sniff HTTP status for
others is a client that will get it wrong.

`code` is a stable machine token; `params` carries structured values the
client needs to render a message. User-facing prose never appears here (spec
section 4b): the backend emits codes, the client renders text.

The response is built through the Pydantic models below rather than as a bare
dict, so the shape is declared in exactly one place and appears in the OpenAPI
schema like any other DTO.
"""

from typing import Any

from fastapi import FastAPI, HTTPException, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from pydantic import BaseModel, Field

from server.logging_config import get_logger

logger = get_logger(__name__)

# Framework-raised HTTPExceptions carry English prose in `detail`, not a code.
# Map the statuses Starlette itself raises onto codes of our own.
_STATUS_CODES = {
    400: "bad_request",
    401: "unauthorized",
    403: "forbidden",
    404: "not_found",
    405: "method_not_allowed",
    409: "conflict",
    422: "validation_error",
    429: "rate_limited",
}


class ApiErrorBody(BaseModel):
    """The `error` object carried by every failure response."""

    code: str
    params: dict[str, Any] = Field(default_factory=dict)
    request_id: str | None = None


class ErrorEnvelope(BaseModel):
    error: ApiErrorBody


class AppError(Exception):
    """A domain failure with a stable machine code.

    Raise this instead of HTTPException everywhere in application code —
    including from plugins, which import it from `server.sdk`.
    """

    def __init__(self, code: str, status_code: int = 400, **params) -> None:
        super().__init__(code)
        self.code = code
        self.status_code = status_code
        self.params = params


def _response(
    request: Request,
    status_code: int,
    code: str,
    params: dict,
    headers: dict | None = None,
) -> JSONResponse:
    envelope = ErrorEnvelope(
        error=ApiErrorBody(
            code=code,
            params=params,
            request_id=getattr(request.state, "request_id", None),
        )
    )
    return JSONResponse(
        status_code=status_code,
        # mode="json" so a param that isn't natively JSON (a datetime, an
        # ObjectId) serializes instead of blowing up inside the handler —
        # where the failure would be re-caught as a bare internal_error.
        # exclude_none drops request_id when there is no middleware.
        content=envelope.model_dump(mode="json", exclude_none=True),
        headers=headers,
    )


def register_exception_handlers(app: FastAPI) -> None:
    @app.exception_handler(AppError)
    async def _app_error(request: Request, exc: AppError):
        logger.warning("app_error", code=exc.code, **exc.params)
        return _response(request, exc.status_code, exc.code, exc.params)

    @app.exception_handler(HTTPException)
    async def _http_error(request: Request, exc: HTTPException):
        # A dict detail carrying a code is honoured so a third-party
        # dependency raising HTTPException still lands in the envelope.
        if isinstance(exc.detail, dict) and "code" in exc.detail:
            code = exc.detail["code"]
            params = {k: v for k, v in exc.detail.items() if k != "code"}
        else:
            code = _STATUS_CODES.get(exc.status_code, "http_error")
            params = {}
        return _response(request, exc.status_code, code, params, headers=exc.headers)

    @app.exception_handler(RequestValidationError)
    async def _validation_error(request: Request, exc: RequestValidationError):
        fields = [{"loc": list(e["loc"]), "type": e["type"]} for e in exc.errors()]
        logger.info("validation_error", fields=fields)
        return _response(request, 422, "validation_error", {"fields": fields})

    @app.exception_handler(Exception)
    async def _unhandled(request: Request, exc: Exception):
        # Log the exception server-side, return only a code. The message can
        # contain a connection string, query contents, or another user's data.
        logger.exception("unhandled_error", path=request.url.path)
        return _response(request, 500, "internal_error", {})
```

Two details that are easy to drop and hard to notice:

- `headers=exc.headers` on the `HTTPException` branch — without it `WWW-Authenticate` on a 401 and `Allow` on a 405 silently vanish. Step 1's `test_http_exception_headers_survive` is the guard.
- Registering the `HTTPException` handler is what brings Starlette's unknown-route 404 into the envelope. Without it exactly one response shape escapes, which is the failure mode this task exists to end.

- [ ] **Step 4: Convert every raise site**

`server/sdk/context.py` — replace both `HTTPException` raises and drop the now-unused import:

```python
from server.errors import AppError
```

```python
        raise AppError("missing_device_id", status_code=401)
```

```python
            raise AppError("app_not_installed", status_code=403, app_id=app_id)
```

`server/store.py:51`:

```python
        raise AppError("unknown_app", status_code=404)
```

`apps/todo/service/api.py` — a plugin, so it imports from `server.sdk`, never `server.errors`:

```python
from server.sdk import AppError
```

```python
        raise AppError("task_not_found", status_code=404)
```

Re-export in `server/sdk/__init__.py`, adding `AppError` to both the imports and `__all__`:

```python
from server.errors import AppError
```

- [ ] **Step 5: Declare the envelope in OpenAPI and wire the handlers**

In `server/main.py`, register the handlers right after the middleware is added and before any router is included, and declare the envelope as the documented response for every route:

```python
from server.errors import ErrorEnvelope, register_exception_handlers
```

```python
    app = FastAPI(
        title="superin",
        responses={
            "4XX": {"model": ErrorEnvelope, "description": "Coded client error"},
            "5XX": {"model": ErrorEnvelope, "description": "Coded server error"},
        },
    )
```

(keep whatever arguments `create_app` already passes to `FastAPI`; add only `responses`)

```python
    register_exception_handlers(app)
```

The `responses` declaration is not decoration: it puts the envelope in `components.schemas`, so the error contract is part of the generated OpenAPI document rather than folklore.

- [ ] **Step 6: Run the backend suite and update existing assertions**

```bash
grep -rn '\["detail"\]' server apps
```

Expected hits include `server/tests/test_loader.py:37`. Each becomes `resp.json()["error"]["code"]`; a test that asserted `detail` was a string now asserts the code.

Run: `uv run pytest -v`
Expected: PASS, with no test left reading `detail`.

- [ ] **Step 7: Keep the envelope out of codegen, deliberately and in writing**

The new `components.schemas` entries make openapi-generator emit `ErrorEnvelope.kt` and `ApiErrorBody.kt`. Both must be skipped, because `params` is an open map of heterogeneous JSON (an int for `limit`, a list of objects for `fields`) and the generator renders that as `Map<String, kotlin.Any>` — which has no `kotlinx.serialization` serializer and will not compile. The correct Kotlin type is `Map<String, JsonElement>`, which no generator will produce.

In `tools/codegen/postprocess.py`:

```python
# HTTPValidationError/ValidationError*: FastAPI's own 422 models, superseded by
# the platform envelope. ErrorEnvelope/ApiErrorBody: our envelope, hand-written
# in Kotlin as platform/.../ApiError.kt because its `params` is an open map of
# heterogeneous JSON — the generator emits Map<String, kotlin.Any> for that,
# which has no kotlinx serializer. server/tests/test_errors.py pins the Kotlin
# field names against the Pydantic model so the two cannot drift.
SKIP_CLASSES = {
    "HTTPValidationError",
    "ValidationError",
    "ValidationErrorLocInner",
    "ErrorEnvelope",
    "ApiErrorBody",
}
```

Then:

```bash
uv run python tools/codegen/generate.py && git status --porcelain
```

Expected: clean. If a new `.kt` appeared under a `generated/` directory, the skip list is wrong.

- [ ] **Step 8: Commit the backend half**

```bash
git add server apps/todo/service/api.py tools/codegen/postprocess.py
git commit -m "feat(api): one error envelope for every failure path"
```

- [ ] **Step 9: Write the failing Kotlin test**

`platform/android/sdk/src/test/kotlin/ApiErrorTest.kt`:

```kotlin
package com.superin.platform.sdk

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

private val JSON = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())

private fun httpReturning(status: HttpStatusCode, body: String): PlatformHttp =
    PlatformHttp(
        baseUrl = "http://test",
        deviceId = "dev-1",
        engine = MockEngine { respond(body, status, JSON) },
    )

class ApiErrorTest {
    @Test
    fun `non-2xx becomes an ApiException carrying the parsed code and params`() = runTest {
        val http = httpReturning(
            HttpStatusCode.TooManyRequests,
            """{"error":{"code":"rate_limited","params":{"limit":50},"request_id":"r-1"}}""",
        )
        val thrown = assertFailsWith<ApiException> { http.client.get("/v1/anything") }
        assertEquals("rate_limited", thrown.error.code)
        assertEquals(50, thrown.error.paramInt("limit"))
        assertEquals("r-1", thrown.error.requestId)
        assertEquals(429, thrown.httpStatus)
    }

    @Test
    fun `an unparseable error body still yields an ApiException with the status`() = runTest {
        // A proxy or gateway can return HTML. Losing the status here would turn
        // every infrastructure failure into an indistinguishable "connection error".
        val http = httpReturning(HttpStatusCode.BadGateway, "<html>502 Bad Gateway</html>")
        val thrown = assertFailsWith<ApiException> { http.client.get("/v1/anything") }
        assertEquals(UNKNOWN_ERROR_CODE, thrown.error.code)
        assertEquals(502, thrown.httpStatus)
    }

    @Test
    fun `a structured param survives without a typed model for it`() = runTest {
        val http = httpReturning(
            HttpStatusCode.UnprocessableEntity,
            """{"error":{"code":"validation_error","params":{"fields":[{"loc":["body","n"]}]}}}""",
        )
        val thrown = assertFailsWith<ApiException> { http.client.get("/v1/anything") }
        assertEquals("validation_error", thrown.error.code)
    }

    @Test
    fun `a successful response is untouched by the validator`() = runTest {
        val http = PlatformHttp(
            baseUrl = "http://test",
            deviceId = "dev-1",
            engine = MockEngine { respond("""{"ok":true}""", HttpStatusCode.OK, JSON) },
        )
        assertEquals(200, http.client.get("/v1/anything").status.value)
    }

    @Test
    fun `messages are chosen by code, not by http status`() {
        // The bug this task fixes: 403 used to mean "app not installed" and
        // nothing else, so any other 403 showed a wrong message.
        assertEquals(
            "Ứng dụng chưa được cài đặt.",
            ApiException(ApiError("app_not_installed"), 403).toUserMessage(),
        )
        assertEquals(
            "Không có quyền truy cập.",
            ApiException(ApiError("forbidden"), 403).toUserMessage(),
        )
    }

    @Test
    fun `an unmapped code falls back to the status without crashing`() {
        assertEquals(
            "Lỗi máy chủ (418).",
            ApiException(ApiError("some_future_code"), 418).toUserMessage(),
        )
    }
}
```

- [ ] **Step 10: Run to verify it fails**

Run: `./gradlew :platform-sdk:testDebugUnitTest --rerun-tasks`
Expected: FAIL — `ApiException`, `ApiError` and `UNKNOWN_ERROR_CODE` are unresolved.

- [ ] **Step 11: Implement the client types**

`platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ApiError.kt`:

```kotlin
package com.superin.platform.sdk

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

/** Code used when an error response cannot be parsed as the platform envelope. */
const val UNKNOWN_ERROR_CODE: String = "unknown_error"

/**
 * The backend's error payload: a stable machine `code` plus structured `params`.
 *
 * Hand-written rather than generated, which is the exception to this project's
 * codegen rule and deliberate: `params` holds heterogeneous JSON, and
 * openapi-generator renders an open map as Map<String, kotlin.Any>, which has
 * no kotlinx serializer. server/tests/test_errors.py pins these field names
 * against the Pydantic model in server/errors.py so the two cannot drift.
 *
 * The backend never sends prose (spec section 4b) — turning a code into text is
 * the client's job, in [toUserMessage].
 */
@Serializable
data class ApiError(
    val code: String,
    val params: Map<String, JsonElement> = emptyMap(),
    @SerialName("request_id") val requestId: String? = null,
) {
    fun paramInt(name: String): Int? = paramString(name)?.toIntOrNull()

    fun paramString(name: String): String? = (params[name] as? JsonPrimitive)?.content
}

@Serializable
internal data class ErrorEnvelope(val error: ApiError)

/**
 * A non-2xx response from the platform backend, with the error payload already
 * parsed. Thrown by [PlatformHttp]'s response validator, so no caller has to
 * remember to read the body — which is exactly what used to go wrong: the
 * backend emitted codes and every client branched on HTTP status instead.
 */
class ApiException(
    val error: ApiError,
    val httpStatus: Int,
) : Exception("${error.code} (HTTP $httpStatus)")
```

- [ ] **Step 12: Convert responses in `PlatformHttp`**

Hoist the JSON configuration to a shared internal value first — two `Json` instances are how `ignoreUnknownKeys` ends up set on one and not the other:

```kotlin
internal val PlatformJson = Json { ignoreUnknownKeys = true }
```

Have `ContentNegotiation` install `json(PlatformJson)`, then add the validator to the same `HttpClient` block, keeping `expectSuccess = true`:

```kotlin
        HttpResponseValidator {
            handleResponseExceptionWithRequest { cause, _ ->
                val response = (cause as? ResponseException)?.response
                    ?: return@handleResponseExceptionWithRequest
                // ResponseException has already cached the body text, so reading
                // it here is safe. runCatching covers a non-JSON body (an HTML
                // page from a proxy) and a JSON body in some other shape; either
                // way the HTTP status is preserved.
                val error = runCatching {
                    PlatformJson.decodeFromString<ErrorEnvelope>(response.bodyAsText()).error
                }.getOrElse { ApiError(code = UNKNOWN_ERROR_CODE) }
                throw ApiException(error, response.status.value)
            }
        }
```

New imports: `io.ktor.client.plugins.HttpResponseValidator`, `io.ktor.client.plugins.ResponseException`, `io.ktor.client.statement.bodyAsText`.

Step 9's `an unparseable error body still yields an ApiException with the status` is what verifies the cached-body assumption. If it fails, the body was consumed — switch to `cause.message`-free handling by reading `(cause as? ResponseException)?.response?.bodyAsText()` inside `validateResponse` instead, and report the change.

- [ ] **Step 13: Rewrite `toUserMessage` to branch on the code**

`ErrorMessages.kt`, replacing the whole file body:

```kotlin
package com.superin.platform.sdk

import kotlinx.serialization.SerializationException

/**
 * Maps a Throwable caught around a PlatformHttp call to a short, user-facing
 * Vietnamese message.
 *
 * Branching is on the backend's error `code`, not the HTTP status: one status
 * covers several distinct failures (403 is both "app not installed" and a
 * genuine permission denial; 429 is a rate limit or an exhausted plan quota),
 * so a status-based mapping is guaranteed to show a wrong message eventually.
 *
 * A SerializationException (Ktor's JsonConvertException extends it) stays its
 * own branch: in a Pydantic -> OpenAPI -> Kotlin codegen pipeline, a response
 * that doesn't match the generated DTO is a distinct and likely failure, not a
 * dropped connection.
 *
 * The strings here are hardcoded Vietnamese. Sub-project 2b replaces them with
 * string resources; the `when (code)` structure is what makes that a mechanical
 * change rather than a rewrite.
 */
fun Throwable.toUserMessage(): String = when (this) {
    is ApiException -> when (error.code) {
        "missing_device_id", "unauthorized" -> "Chưa xác định được thiết bị."
        "app_not_installed" -> "Ứng dụng chưa được cài đặt."
        "forbidden" -> "Không có quyền truy cập."
        "unknown_app" -> "Không tìm thấy ứng dụng."
        "task_not_found", "not_found" -> "Không tìm thấy."
        "rate_limited" -> "Bạn đã dùng hết lượt, thử lại sau."
        "invalid_cursor" -> "Danh sách đã thay đổi, hãy tải lại."
        "validation_error", "bad_request" -> "Dữ liệu không hợp lệ."
        "internal_error", "not_ready" -> "Máy chủ đang gặp sự cố."
        else -> "Lỗi máy chủ ($httpStatus)."
    }
    is SerializationException -> "Lỗi xử lý dữ liệu từ máy chủ."
    else -> "Lỗi kết nối."
}
```

`invalid_cursor` is Task 9's code; mapping it here means Task 9 does not have to reopen this file.

- [ ] **Step 14: Pin the two languages against each other**

The envelope is the one DTO codegen does not produce, so this test takes codegen's place. Append to `server/tests/test_errors.py`:

```python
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
```

- [ ] **Step 15: Fix the stale Kotlin fixtures and the stale comment**

The error bodies in `apps/todo/ui/src/test/kotlin/TodoViewModelTest.kt` (lines 139, 211, 233) and `app/src/test/kotlin/com/superin/app/StoreViewModelTest.kt` (line 91) are the old shape. Nothing asserted on them, which is precisely why the client's failure to read the body went unnoticed — so make them real envelopes and let the tests exercise the mapping:

```kotlin
"""{"error":{"code":"app_not_installed","params":{"app_id":"todo"}}}"""
```

```kotlin
"""{"error":{"code":"task_not_found","params":{}}}"""
```

```kotlin
"""{"error":{"code":"unknown_app","params":{}}}"""
```

```kotlin
"""{"error":{"code":"internal_error","params":{}}}"""
```

Where such a test asserts on a displayed error string, it now asserts the message the code maps to.

Also correct the now-wrong comment in `apps/todo/ui/src/main/kotlin/TodoApi.kt`, which says a non-2xx "already raises a Ktor ResponseException":

```kotlin
    // No status-code handling here: PlatformHttp's response validator turns any non-2xx into
    // an ApiException carrying the backend's parsed error code (app_not_installed,
    // task_not_found, ...) before .body() would run. Let it propagate to the ViewModel, which
    // maps the code to a message via toUserMessage().
```

- [ ] **Step 16: Run everything**

```bash
./gradlew :platform-sdk:testDebugUnitTest :app:testDebugUnitTest :apps-todo-ui:testDebugUnitTest --rerun-tasks
uv run pytest -v
uv run python tools/lint/check_isolation.py
```

Expected: BUILD SUCCESSFUL, pytest green, lint exit 0. The lint matters here: it proves `apps/todo/service/api.py` imports `AppError` from `server.sdk` and not `server.errors`.

- [ ] **Step 17: Commit the client half**

```bash
git add platform/android/sdk apps/todo/ui app/src/test server/tests/test_errors.py
git commit -m "feat(sdk): parse the error envelope and map messages by code"
```

---

### Task 3: Liveness and readiness endpoints

**Files:**
- Create: `server/health.py`
- Modify: `server/main.py`
- Test: `server/tests/test_health.py`

**Interfaces:**
- Produces: `router` (APIRouter) with `GET /health` and `GET /health/ready`.
- Consumes: `app.state.mongo_client` set by `server/db.py`'s lifespan.

**Why this matters:** `/health` currently returns `{"status": "ok"}` without touching MongoDB, so a load balancer keeps routing traffic to a process whose database is gone. Liveness ("is the process alive, should you restart it?") and readiness ("can it serve traffic right now?") are different questions and need different endpoints.

- [ ] **Step 1: Write the failing test**

Replace the contents of `server/tests/test_health.py` with:

```python
from asgi_lifespan import LifespanManager
from httpx import ASGITransport, AsyncClient

from server.config import Settings
from server.main import create_app
from server.tests.conftest import FIXTURE_APPS, TEST_DB


async def test_liveness_does_not_touch_the_database(clean_db):
    # Liveness must answer even when Mongo is unreachable, otherwise an
    # orchestrator restarts a perfectly healthy process during a DB blip.
    app = create_app(settings=Settings(mongo_db=TEST_DB), apps_dir=FIXTURE_APPS)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            app.state.mongo_client = None  # simulate a dead client
            resp = await c.get("/health")
    assert resp.status_code == 200
    assert resp.json() == {"status": "ok"}


async def test_readiness_pings_mongo_and_reports_ok(clean_db):
    app = create_app(settings=Settings(mongo_db=TEST_DB), apps_dir=FIXTURE_APPS)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            resp = await c.get("/health/ready")
    assert resp.status_code == 200
    assert resp.json() == {"status": "ready"}


async def test_readiness_is_503_when_mongo_is_unreachable(clean_db):
    class DeadClient:
        class admin:
            @staticmethod
            async def command(_cmd):
                raise ConnectionError("no route to host")

    app = create_app(settings=Settings(mongo_db=TEST_DB), apps_dir=FIXTURE_APPS)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            app.state.mongo_client = DeadClient()
            resp = await c.get("/health/ready")
    assert resp.status_code == 503
    assert resp.json()["error"]["code"] == "not_ready"
```

- [ ] **Step 2: Run to verify it fails**

Run: `uv run pytest server/tests/test_health.py -v`
Expected: FAIL — `/health/ready` returns 404.

- [ ] **Step 3: Implement**

`server/health.py`:

```python
"""Liveness and readiness.

Two different questions, deliberately two endpoints:

- `GET /health` — liveness. Is this process running? Must never touch the
  database: a DB blip should not make an orchestrator kill healthy processes.
- `GET /health/ready` — readiness. Can this process serve traffic right now?
  Pings MongoDB, so a load balancer stops sending traffic to a replica whose
  database is unreachable.

Both live at the root rather than under `/v1` because that is where
orchestrators and load balancers look.
"""

from fastapi import APIRouter, Request

from server.errors import AppError
from server.logging_config import get_logger

logger = get_logger(__name__)

router = APIRouter()


@router.get("/health")
async def liveness() -> dict:
    return {"status": "ok"}


@router.get("/health/ready")
async def readiness(request: Request) -> dict:
    client = getattr(request.app.state, "mongo_client", None)
    if client is None:
        raise AppError("not_ready", status_code=503, reason="no_client")
    try:
        await client.admin.command("ping")
    except Exception as exc:
        logger.warning("readiness_failed", error=type(exc).__name__)
        raise AppError("not_ready", status_code=503, reason="db_unreachable") from exc
    return {"status": "ready"}
```

- [ ] **Step 4: Wire it up and remove the inline endpoint**

In `server/main.py`: delete the inline `@app.get("/health")` function, add `from server import health`, and include the router:

```python
    app.include_router(health.router)
```

- [ ] **Step 5: Run to verify it passes**

Run: `uv run pytest server/tests/test_health.py -v`
Expected: PASS (3 tests)

- [ ] **Step 6: Commit**

```bash
git add server/health.py server/main.py server/tests/test_health.py
git commit -m "feat(ops): split liveness from readiness and ping mongo"
```

---

### Task 4: Bound every database operation, and CORS

**Files:**
- Modify: `server/config.py`
- Modify: `server/db.py`
- Modify: `server/main.py`
- Test: `server/tests/test_db_config.py`

**Interfaces:**
- Produces: `Settings.mongo_server_selection_timeout_ms`, `Settings.mongo_connect_timeout_ms`, `Settings.mongo_socket_timeout_ms`, `Settings.cors_origins: list[str]`.

**Why together:** both are one-line configuration changes to `create_app`/`db_lifespan` with no shared logic, and splitting them would give a reviewer two trivial diffs instead of one coherent "bound the edges" change.

Motor's default `serverSelectionTimeoutMS` is 30 seconds and its socket timeout is unbounded — so a single unreachable primary can hold a request open for 30s, and a hung socket can hold one forever. That exhausts the worker pool under load.

- [ ] **Step 1: Write the failing test**

`server/tests/test_db_config.py`:

```python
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
    app = create_app(settings=Settings(mongo_db=TEST_DB), apps_dir=FIXTURE_APPS)
    names = [m.cls.__name__ for m in app.user_middleware]
    assert "CORSMiddleware" not in names


def test_cors_middleware_present_when_origins_configured():
    app = create_app(
        settings=Settings(mongo_db=TEST_DB, cors_origins=["https://app.example.com"]),
        apps_dir=FIXTURE_APPS,
    )
    names = [m.cls.__name__ for m in app.user_middleware]
    assert "CORSMiddleware" in names
```

- [ ] **Step 2: Run to verify it fails**

Run: `uv run pytest server/tests/test_db_config.py -v`
Expected: FAIL — `AttributeError: 'Settings' object has no attribute 'mongo_server_selection_timeout_ms'`

- [ ] **Step 3: Add the settings**

In `server/config.py`, add to `Settings`:

```python
    # Motor defaults to 30s server selection and an unbounded socket timeout,
    # which lets one unreachable primary or one hung socket tie up a worker.
    mongo_server_selection_timeout_ms: int = 5_000
    mongo_connect_timeout_ms: int = 5_000
    mongo_socket_timeout_ms: int = 10_000

    # Empty means deny: no CORS middleware is installed at all. Set explicit
    # origins to enable it — never "*", which with credentials is an open door.
    cors_origins: list[str] = []
```

`pydantic-settings` parses a JSON array from the environment, so `SUPERIN_CORS_ORIGINS='["https://app.example.com"]'` works with no custom parsing.

- [ ] **Step 4: Apply the timeouts**

In `server/db.py`, replace the client construction:

```python
    client = AsyncIOMotorClient(
        settings.mongodb_uri,
        serverSelectionTimeoutMS=settings.mongo_server_selection_timeout_ms,
        connectTimeoutMS=settings.mongo_connect_timeout_ms,
        socketTimeoutMS=settings.mongo_socket_timeout_ms,
    )
```

- [ ] **Step 5: Add CORS conditionally**

In `server/main.py`, after `register_exception_handlers(app)`:

```python
from fastapi.middleware.cors import CORSMiddleware
```

```python
    if app.state.settings.cors_origins:
        app.add_middleware(
            CORSMiddleware,
            allow_origins=app.state.settings.cors_origins,
            allow_credentials=True,
            allow_methods=["*"],
            allow_headers=["*"],
        )
```

- [ ] **Step 6: Run to verify it passes**

Run: `uv run pytest server/tests/test_db_config.py -v`
Expected: PASS (4 tests)

- [ ] **Step 7: Document the new env vars**

Add to `.env.example`:

```bash
# Comma-free JSON array. Empty (the default) installs no CORS middleware at
# all, which is the safe default for a mobile-only client.
# SUPERIN_CORS_ORIGINS=["https://app.example.com"]

# MongoDB operation bounds, in milliseconds.
# SUPERIN_MONGO_SERVER_SELECTION_TIMEOUT_MS=5000
# SUPERIN_MONGO_CONNECT_TIMEOUT_MS=5000
# SUPERIN_MONGO_SOCKET_TIMEOUT_MS=10000

# Logging. log_json=false gives human-readable console output for local dev.
# SUPERIN_LOG_LEVEL=INFO
# SUPERIN_LOG_JSON=true
```

- [ ] **Step 8: Commit**

```bash
git add server/config.py server/db.py server/main.py server/tests/test_db_config.py .env.example
git commit -m "feat(ops): bound mongo timeouts and add opt-in CORS"
```

---

### Task 5: Migration baseline with `beanie.migrations`

**Files:**
- Create: `server/migrations/20260902000000_baseline_indexes.py`
- Create: `server/migrations/__init__.py`
- Modify: `README.md`
- Test: `server/tests/test_migrations.py`

**Interfaces:**
- Produces: a migrations directory the `beanie` CLI can run. Later schema changes add a file here rather than mutating documents ad hoc.

**Why now, before Tasks 7-9:** those tasks change stored shapes (`created_at` serializer, a new counter collection). Without a migration story in place first, the answer to "how does an existing deployment get from the old shape to the new one?" is "nobody knows".

Beanie ships its own migration runner (`beanie migrate`), so this is configuration, not a new mechanism.

- [ ] **Step 1: Write the failing test**

`server/tests/test_migrations.py`:

```python
from pathlib import Path

MIGRATIONS_DIR = Path(__file__).resolve().parent.parent / "migrations"


def test_migrations_directory_exists_and_is_importable():
    assert MIGRATIONS_DIR.is_dir()
    assert (MIGRATIONS_DIR / "__init__.py").is_file()


def test_every_migration_declares_forward_and_backward():
    # beanie's runner requires both classes. A migration missing Backward
    # cannot be rolled back, which is exactly when you need it most.
    import ast

    scripts = sorted(p for p in MIGRATIONS_DIR.glob("*.py") if p.name != "__init__.py")
    assert scripts, "expected at least the baseline migration"
    for script in scripts:
        tree = ast.parse(script.read_text(encoding="utf-8"))
        classes = {n.name for n in ast.walk(tree) if isinstance(n, ast.ClassDef)}
        assert "Forward" in classes, f"{script.name} has no Forward"
        assert "Backward" in classes, f"{script.name} has no Backward"


def test_migration_filenames_sort_chronologically():
    # beanie applies migrations in filename order, so a non-sortable name
    # silently reorders history.
    scripts = [p.stem for p in MIGRATIONS_DIR.glob("*.py") if p.name != "__init__.py"]
    for stem in scripts:
        prefix = stem.split("_", 1)[0]
        assert prefix.isdigit() and len(prefix) == 14, (
            f"{stem}: expected a 14-digit YYYYMMDDHHMMSS prefix"
        )
```

- [ ] **Step 2: Run to verify it fails**

Run: `uv run pytest server/tests/test_migrations.py -v`
Expected: FAIL — the migrations directory does not exist.

- [ ] **Step 3: Create the baseline migration**

`server/migrations/__init__.py`: empty file.

`server/migrations/20260902000000_baseline_indexes.py`:

```python
"""Baseline: record the index state sub-project 1 shipped.

Beanie creates the indexes declared in each Document's `Settings.indexes`
on `init_beanie`, so this migration does not create them. It exists to give
the migration history a documented starting point: a deployment that has
run this is known to be at the sub-project 1 schema, so later migrations
have a defined "from" state.

Run with:
    uv run beanie migrate -uri "$SUPERIN_MONGODB_URI" -db superin -p server/migrations
"""

from beanie import Document, free_fall_migration


class Marker(Document):
    """Marker collection recording that the baseline was applied."""

    name: str

    class Settings:
        name = "schema_baseline"


class Forward:
    @free_fall_migration(document_models=[Marker])
    async def record_baseline(self, session):
        existing = await Marker.find_one(Marker.name == "sub-project-1")
        if existing is None:
            await Marker(name="sub-project-1").insert(session=session)


class Backward:
    @free_fall_migration(document_models=[Marker])
    async def remove_baseline(self, session):
        await Marker.find(Marker.name == "sub-project-1").delete(session=session)
```

- [ ] **Step 4: Run to verify it passes**

Run: `uv run pytest server/tests/test_migrations.py -v`
Expected: PASS (3 tests)

- [ ] **Step 5: Apply it against the local database**

```bash
uv run beanie migrate -uri "mongodb://localhost:27017/?directConnection=true" -db superin_migrate_check -p server/migrations
```

Expected: completes without error. Note `?directConnection=true` — the local MongoDB is a single-node replica set advertising `127.0.0.1`, and migrations need a session, which needs a replica set.

- [ ] **Step 6: Document it in the README**

Add a subsection under the backend setup section:

````markdown
### Migrations

Schema changes go in `server/migrations/` as `YYYYMMDDHHMMSS_description.py`,
each with a `Forward` and a `Backward` class. Beanie applies them in filename
order:

```bash
uv run beanie migrate -uri "$SUPERIN_MONGODB_URI" -db superin -p server/migrations
```

Migrations need a MongoDB session, which needs a replica set. Locally that
means appending `?directConnection=true` to the URI.
````

- [ ] **Step 7: Commit**

```bash
git add server/migrations README.md server/tests/test_migrations.py
git commit -m "feat(db): add beanie migration baseline and runner docs"
```

---

### Task 6: Atomic rate limiting and AI quota

**Files:**
- Create: `server/ratelimit.py`
- Modify: `server/models.py`
- Modify: `server/config.py`
- Test: `server/tests/test_ratelimit.py`

**Interfaces:**
- Produces: `RateCounter` Document; `consume(user_id: str, bucket: str, limit: int, window_seconds: int) -> int` returning the new usage count and raising `AppError("rate_limited", status_code=429, ...)` when the limit is reached; `rate_limit(bucket: str, limit_setting: str)` FastAPI dependency factory.
- Consumes: `AppError` from Task 2, `AppContext` from `server/sdk/context.py`.

**The rule this must satisfy** (spec section 5, entitlement rule 3, verbatim): *"Quota đếm atomic: `find_one_and_update` với điều kiện `{used: {$lt: limit}}` trong một lệnh — chặn race song song lách quota."* A read-then-write implementation lets N concurrent requests all read `used = limit - 1` and all proceed. The whole point is that this cannot happen, so **the test must actually run concurrent requests**, not assert on a mock.

- [ ] **Step 1: Add the shared Beanie fixture these tests need**

`clean_db` in `server/tests/conftest.py` only calls `drop_database` — it never calls `init_beanie`. So any test that touches a Document directly (rather than through an HTTP request, where the lifespan initialises Beanie) fails with `CollectionWasNotInitialized`. Task 8 needs the same thing, and sub-project 2c needs it three more times, so it goes in `conftest.py` once rather than being repeated per file:

```python
@pytest.fixture
async def core_db(core_db):
    """Beanie initialised against the test database.

    `clean_db` only drops the database. Tests that go through an HTTP request
    get Beanie initialised by the app's lifespan; tests that call a Document
    or a repo directly need this.
    """
    from beanie import init_beanie

    from server.models import CORE_DOCUMENTS

    settings = make_settings()
    mc = AsyncIOMotorClient(settings.mongodb_uri)
    try:
        await init_beanie(database=mc[TEST_DB], document_models=CORE_DOCUMENTS)
        yield
    finally:
        mc.close()
```

- [ ] **Step 2: Write the failing test**

`server/tests/test_ratelimit.py`:

```python
import asyncio

import pytest

from server.errors import AppError
from server.ratelimit import RateCounter, consume


async def test_consume_increments_and_returns_usage(core_db):
    assert await consume("u1", "ai_chat", limit=3, window_seconds=60) == 1
    assert await consume("u1", "ai_chat", limit=3, window_seconds=60) == 2


async def test_consume_raises_once_the_limit_is_reached(core_db):
    for _ in range(2):
        await consume("u1", "ai_chat", limit=2, window_seconds=60)
    with pytest.raises(AppError) as excinfo:
        await consume("u1", "ai_chat", limit=2, window_seconds=60)
    assert excinfo.value.code == "rate_limited"
    assert excinfo.value.status_code == 429
    assert excinfo.value.params["limit"] == 2


async def test_concurrent_consumers_cannot_exceed_the_limit(core_db):
    # The reason this module exists. Twenty callers race for five slots;
    # a read-then-write implementation lets more than five through.
    limit = 5
    results = await asyncio.gather(
        *(consume("u1", "ai_chat", limit=limit, window_seconds=60) for _ in range(20)),
        return_exceptions=True,
    )
    granted = [r for r in results if not isinstance(r, Exception)]
    refused = [r for r in results if isinstance(r, AppError)]
    assert len(granted) == limit
    assert len(refused) == 20 - limit
    # And the granted counts are exactly 1..limit with no duplicates, proving
    # each increment was atomic rather than several readers landing on one value.
    assert sorted(granted) == list(range(1, limit + 1))


async def test_buckets_and_users_are_independent(core_db):
    await consume("u1", "ai_chat", limit=1, window_seconds=60)
    # Same bucket, different user: unaffected.
    assert await consume("u2", "ai_chat", limit=1, window_seconds=60) == 1
    # Same user, different bucket: unaffected.
    assert await consume("u1", "login", limit=1, window_seconds=60) == 1


async def test_a_new_window_resets_the_count(core_db):
    await consume("u1", "ai_chat", limit=1, window_seconds=60)
    # Age the stored window so the next call falls into a fresh one.
    counter = await RateCounter.find_one(RateCounter.user_id == "u1")
    counter.window_key = "expired-window"
    await counter.save()
    assert await consume("u1", "ai_chat", limit=1, window_seconds=60) == 1
```

- [ ] **Step 3: Run to verify it fails**

Run: `uv run pytest server/tests/test_ratelimit.py -v`
Expected: FAIL — `ModuleNotFoundError: No module named 'server.ratelimit'`

- [ ] **Step 4: Add the document**

In `server/models.py`:

```python
class RateCounter(Document):
    """One counter per (user, bucket, window).

    `window_key` is a derived string rather than a timestamp so the whole
    check-and-increment is a single atomic upsert on a unique key: a new
    window is simply a different document.
    """

    user_id: str
    bucket: str
    window_key: str
    used: int = 0

    class Settings:
        name = "rate_counters"
        indexes = [
            IndexModel(
                [("user_id", 1), ("bucket", 1), ("window_key", 1)], unique=True
            ),
        ]
```

and extend the export:

```python
CORE_DOCUMENTS = [User, UserApp, RateCounter]
```

- [ ] **Step 5: Implement**

`server/ratelimit.py`:

```python
"""Atomic, Mongo-backed rate limiting and AI quota.

Mongo rather than Redis on purpose: the AI quota is billing-relevant, so it
must be durable and auditable. A Redis counter that is lost hands users free
quota, and it would add an infrastructure component to deploy for speed this
project does not yet need. See sub-project 1's decision log for the reasoning.

The check and the increment are ONE `find_one_and_update` with a
`used < limit` filter. Any read-then-write version lets N concurrent callers
all observe `limit - 1` and all proceed.
"""

import time

from fastapi import Depends

from server.errors import AppError
from server.logging_config import get_logger
from server.models import RateCounter
from server.sdk.context import AppContext, get_app_context

logger = get_logger(__name__)


def _window_key(window_seconds: int) -> str:
    return f"{window_seconds}:{int(time.time()) // window_seconds}"


async def consume(user_id: str, bucket: str, limit: int, window_seconds: int) -> int:
    """Take one unit from the caller's allowance. Returns the new usage count.

    Raises AppError("rate_limited") when the allowance is exhausted.
    """
    window = _window_key(window_seconds)
    collection = RateCounter.get_motor_collection()
    updated = await collection.find_one_and_update(
        {
            "user_id": user_id,
            "bucket": bucket,
            "window_key": window,
            "used": {"$lt": limit},
        },
        {"$inc": {"used": 1}},
        upsert=True,
        return_document=True,
    )
    if updated is None:
        logger.info("rate_limited", bucket=bucket, limit=limit)
        raise AppError(
            "rate_limited",
            status_code=429,
            bucket=bucket,
            limit=limit,
            retry_after_seconds=window_seconds,
        )
    return updated["used"]
```

**Note the one subtlety worth understanding:** with `upsert=True` and a filter containing `used: {"$lt": limit}`, MongoDB inserts a new document when no match exists — and the unique index makes a concurrent second insert fail rather than duplicate. A `DuplicateKeyError` here has two possible causes, not one: the counter is at the limit (the filter no longer matches, so the upsert tried to insert), OR the window's document didn't exist yet and two callers both matched nothing — a cold-start race — and the unique index rejected the loser's insert even though quota remained. Conflating the two under-counts: refusing the cold-start loser is a spurious 429. Disambiguate by retrying once, without `upsert`, against the same filter — the document now exists (the winner created it, or the counter is genuinely at the limit), so a second `None` means "at limit" and nothing else:

```python
from pymongo.errors import DuplicateKeyError
```

and wrap the call:

```python
    try:
        updated = await collection.find_one_and_update(...)
    except DuplicateKeyError:
        # Retry as a plain conditional update (no upsert): the document
        # exists now, so None here means "at limit" and nothing else.
        updated = await collection.find_one_and_update(..., upsert=False)
```

- [ ] **Step 6: Run to verify it passes**

Run: `uv run pytest server/tests/test_ratelimit.py -v`
Expected: PASS (5 tests). If `test_concurrent_consumers_cannot_exceed_the_limit` fails with more than `limit` grants, the atomicity is wrong — do not adjust the test to match the implementation.

- [ ] **Step 7: Add the dependency factory and settings**

In `server/config.py`:

```python
    ai_chat_free_limit: int = 50
    ai_chat_window_seconds: int = 30 * 24 * 3600
```

Append to `server/ratelimit.py`:

```python
def rate_limit(bucket: str, limit: int, window_seconds: int):
    """FastAPI dependency enforcing a limit for the authenticated caller."""

    async def dep(ctx: AppContext = Depends(get_app_context)) -> AppContext:
        await consume(ctx.user_id, bucket, limit=limit, window_seconds=window_seconds)
        return ctx

    return dep
```

- [ ] **Step 8: Run the full suite and commit**

Run: `uv run pytest -v`

```bash
git add server/ratelimit.py server/models.py server/config.py server/tests/test_ratelimit.py
git commit -m "feat(quota): atomic mongo-backed rate limiting"
```

---

### Task 7: `UtcMillis` annotated type (discharges ruling R60)

**Files:**
- Modify: `server/sdk/datetime_utils.py`
- Modify: `server/sdk/__init__.py`
- Modify: `apps/todo/service/models.py`
- Test: `server/tests/test_sdk_datetime.py`

**Interfaces:**
- Produces: `UtcMillis` — an `Annotated[datetime, ...]` usable as a Pydantic field type.
- Consumes: existing `utc_now()` and `as_utc()`.

**The debt being paid.** Today `created_at` round-trips correctly only because *two* separate disciplines are followed: every plugin uses `utc_now()` as its default factory, and every read path goes through a `to_out()` that calls `as_utc()`. Nothing enforces either. A plugin that returns a `Document` directly via `response_model`, or sets the field explicitly, silently reintroduces the bug sub-project 1 fixed. Moving normalization to the *serialization boundary* makes the invariant hold for any value however it entered Mongo.

**Watch the codegen gate.** Changing a field's serializer can change the OpenAPI schema and therefore the generated Kotlin. Step 5 checks this explicitly.

- [ ] **Step 1: Write the failing test**

Append to `server/tests/test_sdk_datetime.py`:

```python
from datetime import datetime, timedelta, timezone

from pydantic import BaseModel

from server.sdk import UtcMillis


class Model(BaseModel):
    at: UtcMillis


def test_naive_input_is_treated_as_utc():
    # This is the Mongo read path: BSON datetimes come back without tzinfo.
    m = Model(at=datetime(2026, 9, 2, 10, 0, 0, 123000))
    assert m.at.tzinfo is not None
    assert m.model_dump()["at"].utcoffset() == timedelta(0)


def test_non_utc_offset_is_converted():
    m = Model(at=datetime(2026, 9, 2, 17, 0, 0, tzinfo=timezone(timedelta(hours=7))))
    assert m.at.hour == 10
    assert m.at.utcoffset() == timedelta(0)


def test_sub_millisecond_precision_is_dropped_to_match_bson():
    # BSON stores milliseconds. Keeping microseconds in memory means the
    # create response differs from every later read of the same record.
    m = Model(at=datetime(2026, 9, 2, 10, 0, 0, 123456, tzinfo=timezone.utc))
    assert m.at.microsecond == 123000


def test_json_serialization_always_carries_an_offset():
    m = Model(at=datetime(2026, 9, 2, 10, 0, 0, 123000))
    dumped = m.model_dump(mode="json")["at"]
    assert dumped.endswith("+00:00") or dumped.endswith("Z")
```

- [ ] **Step 2: Run to verify it fails**

Run: `uv run pytest server/tests/test_sdk_datetime.py -v -k Utc`
Expected: FAIL — `ImportError: cannot import name 'UtcMillis'`

- [ ] **Step 3: Implement**

Append to `server/sdk/datetime_utils.py`:

```python
from typing import Annotated

from pydantic import BeforeValidator


def _to_utc_millis(value):
    """Normalize any datetime onto tz-aware UTC at millisecond precision."""
    if isinstance(value, datetime):
        aware = as_utc(value)
        return aware.replace(microsecond=(aware.microsecond // 1000) * 1000)
    return value


UtcMillis = Annotated[datetime, BeforeValidator(_to_utc_millis)]
"""A UTC datetime at BSON's millisecond precision.

Use this as the field type wherever a datetime crosses the API boundary.
Unlike relying on `utc_now()` at write time plus `as_utc()` at read time,
this holds regardless of how the value got into the document — including
values written before this type existed, and values a plugin sets by hand.
"""
```

`BeforeValidator` runs on every construction, including when Beanie builds a document from a raw Mongo dict — which is exactly the read path that used to yield a naive value.

- [ ] **Step 4: Export it and adopt it in Todo**

In `server/sdk/__init__.py`, add `UtcMillis` to the imports from `server.sdk.datetime_utils` and to `__all__`.

In `apps/todo/service/models.py`, change both datetime fields to the new type:

```python
from server.sdk import UtcMillis, utc_now
```

```python
class TodoTask(Document):
    user_id: str
    title: str
    done: bool = False
    created_at: UtcMillis = Field(default_factory=utc_now)
```

```python
class TodoTaskOut(BaseModel):
    id: str
    title: str
    done: bool
    created_at: UtcMillis
```

Then **remove** the `as_utc(...)` call from `to_out`, so the field type is the single place the invariant lives:

```python
def to_out(task: TodoTask) -> TodoTaskOut:
    return TodoTaskOut(
        id=str(task.id),
        title=task.title,
        done=task.done,
        created_at=task.created_at,
    )
```

Leaving it would be worse than redundant. A reader seeing both cannot tell which one is load-bearing, so the next plugin author copies the `as_utc` discipline instead of trusting the type — which is the two-discipline invariant this task exists to retire. The existing `test_created_at_identical_string_between_create_and_read` regression test is what makes removing it safe: if `UtcMillis` does not actually cover the read path, that test fails immediately.

- [ ] **Step 5: Verify the codegen gate**

```bash
uv run python tools/codegen/generate.py
git status --porcelain
```

Expected: clean. `BeforeValidator` affects validation, not the JSON schema, so the OpenAPI output and the generated Kotlin should be unchanged. **If anything under a `generated/` path did change, stop and report it** — the Kotlin DTO type may have shifted and the Android side would need updating in this task rather than later.

- [ ] **Step 6: Run the full suite and commit**

Run: `uv run pytest -v`
Expected: PASS, including the existing `test_created_at_identical_string_between_create_and_read`.

```bash
git add server/sdk/datetime_utils.py server/sdk/__init__.py apps/todo/service/models.py server/tests/test_sdk_datetime.py
git commit -m "feat(sdk): normalize utc datetimes at the serialization boundary"
```

---

### Task 8: Scoped repository (discharges ruling R58)

**Files:**
- Modify: `server/sdk/context.py`
- Modify: `server/sdk/__init__.py`
- Modify: `apps/todo/service/api.py`
- Modify: `apps/todo/service/tools.py`
- Modify: `tools/lint/check_isolation.py`
- Modify: `tools/lint/test_check_isolation.py`
- Test: `server/tests/test_scoped_repo.py`

**Interfaces:**
- Produces: `AppContext.repo(model)` returning a `ScopedRepo` with `find(*clauses)`, `find_one(*clauses)`, `get(doc_id)`, `insert(**fields)`, `count(*clauses)`. Every query it issues carries `model.user_id == ctx.user_id`.
- Consumes: `AppContext` (unchanged constructor).

**The debt being paid.** Spec sections 3 and 6 promise the platform hands a plugin a handle it *cannot forget* to scope by user. What shipped is `AppContext(user_id)` plus per-query discipline — correct in Todo, unenforced everywhere. The final review named this the branch's most significant spec deviation, and sub-project 4 writes two more plugins against this contract.

Two halves, and both are needed: the **helper** makes scoping the easy path, and the **lint rule** makes the unscoped path fail CI. A helper alone is documentation.

- [ ] **Step 1: Write the failing test**

`server/tests/test_scoped_repo.py`:

```python
import pytest
from beanie import Document

from server.sdk import AppContext


class Thing(Document):
    user_id: str
    label: str

    class Settings:
        name = "test.things"


@pytest.fixture
async def things(clean_db):
    # Task 6 added a `core_db` fixture for CORE_DOCUMENTS; this test needs a
    # throwaway Document of its own registered too, so it initialises Beanie
    # itself rather than layering on core_db.
    from beanie import init_beanie
    from motor.motor_asyncio import AsyncIOMotorClient

    from server.config import Settings
    from server.models import CORE_DOCUMENTS
    from server.tests.conftest import TEST_DB

    client = AsyncIOMotorClient(Settings().mongodb_uri)
    try:
        await init_beanie(
            database=client[TEST_DB], document_models=[*CORE_DOCUMENTS, Thing]
        )
        yield
    finally:
        client.close()


async def test_insert_stamps_the_owner(things):
    ctx = AppContext(user_id="alice")
    thing = await ctx.repo(Thing).insert(label="mine")
    assert thing.user_id == "alice"


async def test_find_only_returns_the_callers_documents(things):
    await AppContext(user_id="alice").repo(Thing).insert(label="a")
    await AppContext(user_id="bob").repo(Thing).insert(label="b")

    labels = [t.label for t in await AppContext(user_id="alice").repo(Thing).find().to_list()]
    assert labels == ["a"]


async def test_get_refuses_another_users_document(things):
    other = await AppContext(user_id="bob").repo(Thing).insert(label="b")
    # Guessing a real id must be indistinguishable from a missing one.
    assert await AppContext(user_id="alice").repo(Thing).get(str(other.id)) is None


async def test_get_tolerates_a_malformed_id(things):
    assert await AppContext(user_id="alice").repo(Thing).get("not-an-object-id") is None


async def test_extra_clauses_are_combined_with_the_owner_filter(things):
    repo = AppContext(user_id="alice").repo(Thing)
    await repo.insert(label="keep")
    await repo.insert(label="skip")
    found = await repo.find(Thing.label == "keep").to_list()
    assert [t.label for t in found] == ["keep"]


async def test_count_is_scoped(things):
    await AppContext(user_id="alice").repo(Thing).insert(label="a")
    await AppContext(user_id="bob").repo(Thing).insert(label="b")
    assert await AppContext(user_id="alice").repo(Thing).count() == 1
```

- [ ] **Step 2: Run to verify it fails**

Run: `uv run pytest server/tests/test_scoped_repo.py -v`
Expected: FAIL — `AttributeError: 'AppContext' object has no attribute 'repo'`

- [ ] **Step 3: Implement the repository**

In `server/sdk/context.py`, add above `AppContext`:

```python
from typing import Generic, TypeVar

from beanie import Document, PydanticObjectId
from bson.errors import InvalidId

TDoc = TypeVar("TDoc", bound=Document)


class ScopedRepo(Generic[TDoc]):
    """A per-user view of one document collection.

    Every query this issues carries `user_id == <caller>`. Plugins should
    reach their collections only through here: `tools/lint/check_isolation.py`
    fails a plugin that calls `SomeDocument.find(...)` directly, because a
    forgotten filter there is a cross-user data leak.
    """

    def __init__(self, model: type[TDoc], user_id: str) -> None:
        self._model = model
        self._user_id = user_id

    def find(self, *clauses):
        return self._model.find(self._model.user_id == self._user_id, *clauses)

    async def find_one(self, *clauses) -> TDoc | None:
        return await self._model.find_one(
            self._model.user_id == self._user_id, *clauses
        )

    async def get(self, doc_id: str) -> TDoc | None:
        """Fetch by id, or None if it is missing, malformed, or another user's.

        All three collapse to None deliberately: distinguishing them would
        let a caller probe which ids exist.
        """
        try:
            oid = PydanticObjectId(doc_id)
        except (InvalidId, ValueError):
            return None
        return await self.find_one(self._model.id == oid)

    async def insert(self, **fields) -> TDoc:
        doc = self._model(user_id=self._user_id, **fields)
        await doc.insert()
        return doc

    async def count(self, *clauses) -> int:
        return await self.find(*clauses).count()
```

and add the accessor to `AppContext`:

```python
@dataclass
class AppContext:
    user_id: str

    def repo(self, model: type[TDoc]) -> ScopedRepo[TDoc]:
        return ScopedRepo(model, self.user_id)
```

Export `ScopedRepo` from `server/sdk/__init__.py` and add it to `__all__`.

- [ ] **Step 4: Run to verify it passes**

Run: `uv run pytest server/tests/test_scoped_repo.py -v`
Expected: PASS (6 tests)

- [ ] **Step 5: Migrate the Todo plugin onto it**

In `apps/todo/service/api.py`, replace `_get_owned` and the direct queries. The whole helper disappears — that is the point:

```python
@router.get("/tasks", response_model=list[TodoTaskOut])
async def list_tasks(ctx: AppContext = Ctx) -> list[TodoTaskOut]:
    tasks = await ctx.repo(TodoTask).find().sort("-created_at").to_list()
    return [to_out(t) for t in tasks]


@router.post("/tasks", response_model=TodoTaskOut, status_code=201)
async def create_task(body: TodoTaskCreate, ctx: AppContext = Ctx) -> TodoTaskOut:
    task = await ctx.repo(TodoTask).insert(title=body.title)
    return to_out(task)


async def _owned_or_404(task_id: str, ctx: AppContext) -> TodoTask:
    task = await ctx.repo(TodoTask).get(task_id)
    if task is None:
        raise AppError("task_not_found", status_code=404)
    return task
```

`AppError` is already imported from `server.sdk` here — Task 2 converted this file's raises. Update `patch_task` and `delete_task` to call `_owned_or_404`, and apply the same change in `apps/todo/service/tools.py`, replacing each `TodoTask.find(TodoTask.user_id == ctx.user_id, ...)` with `ctx.repo(TodoTask).find(...)`.

- [ ] **Step 6: Add the lint rule that makes it mandatory**

In `tools/lint/check_isolation.py`, extend `_py_violations`. Detect a call to `.find(`, `.find_one(`, `.get(`, or `.find_all(` whose receiver is a name bound to a Beanie `Document` subclass in that module — in practice, any `Name.method(` where `Name` is a class defined in or imported into the plugin's `models` module. Keep it simple and syntactic: flag `<CapitalizedName>.find(`, `.find_one(`, `.find_all(`, and `.get(` when `<CapitalizedName>` is not `ctx` or `self`:

```python
_RAW_QUERY_PATTERN = re.compile(
    r"\b([A-Z][A-Za-z0-9_]*)\.(find|find_one|find_all|get)\s*\("
)
```

Report: `f"{py}: truy vấn thẳng {name}.{method}() — phải đi qua ctx.repo({name}) để luôn scope theo user_id"`.

- [ ] **Step 7: Add the lint tests, including a must-pass case**

In `tools/lint/test_check_isolation.py`:

```python
def test_raw_document_query_in_plugin_is_caught(tmp_path):
    _write(
        tmp_path,
        "todo/service/api.py",
        "from .models import TodoTask\n"
        "async def f(ctx):\n"
        "    return await TodoTask.find(TodoTask.user_id == ctx.user_id).to_list()\n",
    )
    violations = check_apps_dir(tmp_path)
    assert len(violations) == 1
    assert "ctx.repo(TodoTask)" in violations[0]


def test_scoped_repo_query_passes(tmp_path):
    # The sanctioned form must not be flagged, or the rule is unusable.
    _write(
        tmp_path,
        "todo/service/api.py",
        "from .models import TodoTask\n"
        "async def f(ctx):\n"
        "    return await ctx.repo(TodoTask).find().to_list()\n",
    )
    assert check_apps_dir(tmp_path) == []
```

- [ ] **Step 8: Prove the rule bites, then verify the real repo**

```bash
uv run pytest tools/lint -v
uv run python tools/lint/check_isolation.py
```

Expected: tests pass, and the real repo returns exit 0 — which only happens if Step 5's migration was complete. If it reports a violation in `apps/todo`, a query was missed; fix the query, not the rule.

- [ ] **Step 9: Run the full suite and commit**

Run: `uv run pytest -v`

```bash
git add server/sdk/context.py server/sdk/__init__.py apps/todo/service tools/lint server/tests/test_scoped_repo.py
git commit -m "feat(sdk): scoped repository so plugins cannot forget the user filter"
```

- [ ] **Step 10: Update the spec, since this closes a documented deviation**

In `docs/superpowers/specs/2026-09-02-superin-platform-design.md`, section 6, replace the paragraph beginning *"Collections app con: prefix theo app id"* so it describes the delivered mechanism, and remove the corresponding entry from section 11's carried-forward list.

```bash
git add docs/superpowers/specs/2026-09-02-superin-platform-design.md
git commit -m "docs: spec now describes the delivered scoped repository"
```

---

### Task 9: Keyset pagination, end to end

**Files:**
- Create: `server/pagination.py`
- Modify: `server/sdk/__init__.py`
- Modify: `apps/todo/service/models.py`
- Modify: `apps/todo/service/api.py`
- Modify: `apps/todo/ui/src/main/kotlin/TodoApi.kt`
- Modify: `apps/todo/ui/src/main/kotlin/TodoViewModel.kt`
- Modify: `apps/todo/ui/src/main/kotlin/TodoScreen.kt`
- Test: `server/tests/test_pagination.py`, `server/tests/test_todo.py`, `apps/todo/ui/src/test/kotlin/TodoViewModelTest.kt`

**Interfaces:**
- Produces: `Page[T]` (Pydantic generic with `items: list[T]` and `next_cursor: str | None`, generated as Kotlin `TodoTaskPage.items` / `.nextCursor`); `MAX_LIMIT` / `DEFAULT_LIMIT`; `encode_cursor(created_at: datetime, doc_id: str) -> str`; `decode_cursor(cursor: str) -> tuple[datetime, str]` raising `AppError("invalid_cursor")`.
- Consumes: `AppError` (Task 2), `ScopedRepo` via `ctx.repo` (Task 8), `UtcMillis` (Task 7).

**This task changes an API contract**, so it necessarily spans both languages: `GET /v1/apps/todo/tasks` stops returning a bare JSON array and starts returning `{"items": [...], "next_cursor": ...}`. The generated Kotlin DTO changes, and the Android client must change with it or CI's Android job fails. Doing the halves in separate tasks would leave the repo red in between.

**Keyset, not offset.** `skip` degrades linearly on MongoDB and the existing compound index already exists to serve this query. A cursor of `(created_at, _id)` is stable under concurrent inserts, which `skip` is not — with `skip`, a row inserted between page requests shifts every later page and the client silently misses an item.

- [ ] **Step 1: Write the failing backend test**

`server/tests/test_pagination.py`:

```python
import pytest

from server.pagination import decode_cursor, encode_cursor
from server.sdk.datetime_utils import utc_now


def test_cursor_round_trips():
    at = utc_now()
    cursor = encode_cursor(at, "68b6f0000000000000000001")
    got_at, got_id = decode_cursor(cursor)
    assert got_at == at
    assert got_id == "68b6f0000000000000000001"


def test_malformed_cursor_is_rejected_with_a_code():
    from server.errors import AppError

    with pytest.raises(AppError) as excinfo:
        decode_cursor("not-base64-at-all")
    assert excinfo.value.code == "invalid_cursor"
    assert excinfo.value.status_code == 400
```

And the API-level test, appended to `server/tests/test_todo.py`:

```python
async def test_task_list_is_paginated_and_walks_without_gaps(todo_client):
    created = []
    for i in range(5):
        resp = await todo_client.post("/v1/apps/todo/tasks", json={"title": f"t{i}"})
        created.append(resp.json()["id"])

    seen = []
    cursor = None
    pages = 0
    while True:
        params = {"limit": 2}
        if cursor:
            params["cursor"] = cursor
        page = (await todo_client.get("/v1/apps/todo/tasks", params=params)).json()
        seen.extend(item["id"] for item in page["items"])
        pages += 1
        cursor = page["next_cursor"]
        if cursor is None:
            break
        assert pages < 10, "cursor never terminated"

    # Newest first, every task exactly once, no duplicates across pages.
    assert seen == list(reversed(created))
    assert len(set(seen)) == 5
    assert pages == 3  # 2 + 2 + 1


async def test_last_page_reports_no_next_cursor(todo_client):
    await todo_client.post("/v1/apps/todo/tasks", json={"title": "only"})
    page = (await todo_client.get("/v1/apps/todo/tasks", params={"limit": 10})).json()
    assert len(page["items"]) == 1
    assert page["next_cursor"] is None


async def test_limit_is_clamped(todo_client):
    resp = await todo_client.get("/v1/apps/todo/tasks", params={"limit": 10_000})
    assert resp.status_code == 422
    assert resp.json()["error"]["code"] == "validation_error"
```

- [ ] **Step 2: Run to verify they fail**

Run: `uv run pytest server/tests/test_pagination.py server/tests/test_todo.py -v`
Expected: FAIL — no `server.pagination` module; the list endpoint returns a list, not an object.

- [ ] **Step 3: Implement the pagination helper**

`server/pagination.py`:

```python
"""Keyset (cursor) pagination.

Offset pagination is wrong here for two independent reasons: MongoDB's `skip`
scans and discards, so page N costs O(N); and an insert between two page
requests shifts every subsequent page, so a client silently misses rows.

The cursor is the sort key of the last row returned — `(created_at, _id)`.
`_id` breaks ties so the ordering is total, which is what makes the cursor
stable. It is opaque base64 to discourage clients from constructing one.
"""

import base64
import binascii
import json
from datetime import datetime
from typing import Generic, TypeVar

from pydantic import BaseModel

from server.errors import AppError
from server.sdk.datetime_utils import as_utc

T = TypeVar("T")

MAX_LIMIT = 100
DEFAULT_LIMIT = 20


class Page(BaseModel, Generic[T]):
    items: list[T]
    next_cursor: str | None = None


def encode_cursor(created_at: datetime, doc_id: str) -> str:
    payload = json.dumps({"at": as_utc(created_at).isoformat(), "id": doc_id})
    return base64.urlsafe_b64encode(payload.encode()).decode()


def decode_cursor(cursor: str) -> tuple[datetime, str]:
    try:
        payload = json.loads(base64.urlsafe_b64decode(cursor.encode()))
        return datetime.fromisoformat(payload["at"]), payload["id"]
    except (binascii.Error, UnicodeDecodeError, json.JSONDecodeError, KeyError, ValueError) as exc:
        raise AppError("invalid_cursor", status_code=400) from exc
```

- [ ] **Step 4: Apply it to the Todo list endpoint**

In `apps/todo/service/models.py`, add the page type so codegen emits a Kotlin DTO for it:

```python
from server.pagination import Page


class TodoTaskPage(Page[TodoTaskOut]):
    pass
```

In `apps/todo/service/api.py`:

```python
from beanie import PydanticObjectId
from fastapi import Query

from server.pagination import DEFAULT_LIMIT, MAX_LIMIT, decode_cursor, encode_cursor


@router.get("/tasks", response_model=TodoTaskPage)
async def list_tasks(
    ctx: AppContext = Ctx,
    limit: int = Query(default=DEFAULT_LIMIT, ge=1, le=MAX_LIMIT),
    cursor: str | None = Query(default=None),
) -> TodoTaskPage:
    repo = ctx.repo(TodoTask)
    clauses = []
    if cursor:
        at, doc_id = decode_cursor(cursor)
        # Strictly "older than the last row seen", with _id breaking ties on
        # identical timestamps so no row is returned twice or skipped.
        clauses.append(
            {
                "$or": [
                    {"created_at": {"$lt": at}},
                    {"created_at": at, "_id": {"$lt": PydanticObjectId(doc_id)}},
                ]
            }
        )
    # Fetch one extra to learn whether another page exists without a count().
    rows = (
        await repo.find(*clauses)
        .sort("-created_at", "-_id")
        .limit(limit + 1)
        .to_list()
    )
    has_more = len(rows) > limit
    rows = rows[:limit]
    next_cursor = (
        encode_cursor(rows[-1].created_at, str(rows[-1].id)) if has_more and rows else None
    )
    return TodoTaskPage(items=[to_out(t) for t in rows], next_cursor=next_cursor)
```

- [ ] **Step 5: Widen the index to cover the tiebreaker**

In `apps/todo/service/models.py`, update `TodoTask.Settings.indexes`:

```python
        indexes = [IndexModel([("user_id", 1), ("created_at", -1), ("_id", -1)])]
```

The `_id` component matters: without it the tiebreaking comparison is not index-covered and every page does an in-memory sort.

- [ ] **Step 6: Run the backend tests**

Run: `uv run pytest server/tests -v`
Expected: PASS. `test_task_list_is_paginated_and_walks_without_gaps` failing with duplicates means the tiebreaker is wrong.

- [ ] **Step 7: Regenerate the Kotlin DTOs**

```bash
uv run python tools/codegen/generate.py
git status --porcelain
```

Expected: `apps/todo/ui/src/main/kotlin/generated/` gains `TodoTaskPage.kt` and shows as modified. **This is the drift gate working** — the generated files must be committed with this task.

- [ ] **Step 8: Update the Android client**

In `apps/todo/ui/src/main/kotlin/TodoApi.kt`, change the list call to return the page and pass paging params:

```kotlin
    override suspend fun list(limit: Int, cursor: String?): TodoTaskPage =
        client.get("/v1/apps/todo/tasks") {
            url {
                parameters.append("limit", limit.toString())
                cursor?.let { parameters.append("cursor", it) }
            }
        }.body()
```

Update the `TodoApi` interface signature to match, and import `com.superin.apps.todo.generated.TodoTaskPage`.

Then make `TodoViewModel` actually consume the pages. Loading only the first page and stopping would mean a user with more than `limit` tasks silently cannot see the rest — a functional regression, not a deferred UX nicety, so it is part of this task:

```kotlin
class TodoViewModel(private val api: TodoApi) : ViewModel() {
    private val _tasks = MutableStateFlow<List<TodoTaskOut>>(emptyList())
    val tasks: StateFlow<List<TodoTaskOut>> = _tasks

    private val _nextCursor = MutableStateFlow<String?>(null)
    /** True while the server has more tasks than the client has loaded. */
    val hasMore: StateFlow<Boolean> = _nextCursor.map { it != null }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private inline fun launchGuarded(
        crossinline onSuccess: () -> Unit = {},
        crossinline block: suspend () -> Unit,
    ) {
        viewModelScope.launch {
            try {
                block()
                _error.value = null
                onSuccess()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _error.value = e.toUserMessage()
            }
        }
    }

    /** Replaces the list with the first page. Any mutation ends here, which is
     *  why a mutation returns the user to the top of a paged list. */
    private suspend fun reload() {
        val page = api.list(cursor = null)
        _tasks.value = page.items
        _nextCursor.value = page.nextCursor
    }

    fun refresh() = launchGuarded { reload() }

    fun loadMore() {
        val cursor = _nextCursor.value ?: return
        launchGuarded {
            val page = api.list(cursor = cursor)
            // Append rather than replace, and guard against a double-tap
            // appending the same page twice.
            val known = _tasks.value.mapTo(mutableSetOf()) { it.id }
            _tasks.value = _tasks.value + page.items.filterNot { it.id in known }
            _nextCursor.value = page.nextCursor
        }
    }

    fun add(title: String, onSuccess: () -> Unit = {}) =
        launchGuarded(onSuccess) { api.create(title); reload() }

    fun toggle(task: TodoTaskOut) =
        launchGuarded { api.setDone(task.id, !task.done); reload() }

    fun remove(task: TodoTaskOut) = launchGuarded { api.delete(task.id); reload() }
}
```

The reload moved out of `launchGuarded` and into each caller: `loadMore` must append, not reload, so a single hardcoded reload inside the guard no longer fits. `onSuccess` still fires only after both the mutation and the reload succeed, which is what `TodoScreen` relies on to keep a failed add's text in the input.

New imports for `TodoViewModel.kt`: `kotlinx.coroutines.flow.SharingStarted`, `kotlinx.coroutines.flow.map`, `kotlinx.coroutines.flow.stateIn`.

Give `TodoApi.list` a default so callers stay readable:

```kotlin
    suspend fun list(limit: Int = 20, cursor: String? = null): TodoTaskPage
```

- [ ] **Step 8b: Give the UI a way to reach the later pages**

In `TodoScreen.kt`, collect `hasMore` and append one trailing item to the `LazyColumn`. Without this the ViewModel's `loadMore()` is unreachable and the regression is only half fixed:

```kotlin
    val hasMore by vm.hasMore.collectAsState()
```

```kotlin
            if (hasMore) {
                item {
                    TextButton(
                        onClick = { vm.loadMore() },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Tải thêm") }
                }
            }
```

placed directly after the existing `items(tasks, key = { it.id }) { ... }` block, inside the same `LazyColumn`.

- [ ] **Step 9: Update the Android test and run both builds**

In `apps/todo/ui/src/test/kotlin/TodoViewModelTest.kt`, every handler that responds to `GET /v1/apps/todo/tasks` must now return the page shape. Change the list bodies from `[{...}]` to:

```kotlin
"""{"items":[{"id":"1","title":"Mua sua","done":false,"created_at":"2026-09-02T10:00:00+00:00"}],"next_cursor":null}"""
```

Then add a test for the paging path, following whatever MockEngine + `StandardTestDispatcher` setup the existing tests in this file already use:

```kotlin
    @Test
    fun `loadMore appends the next page and stops when the cursor runs out`() = runTest {
        var call = 0
        val vm = todoViewModel { request ->
            call++
            val cursor = request.url.parameters["cursor"]
            when {
                cursor == null -> respondJson(
                    """{"items":[{"id":"1","title":"a","done":false,"created_at":"2026-09-02T10:00:02+00:00"}],"next_cursor":"c1"}"""
                )
                cursor == "c1" -> respondJson(
                    """{"items":[{"id":"2","title":"b","done":false,"created_at":"2026-09-02T10:00:01+00:00"}],"next_cursor":null}"""
                )
                else -> error("unexpected cursor $cursor")
            }
        }

        vm.refresh()
        advanceUntilIdle()
        assertEquals(listOf("1"), vm.tasks.value.map { it.id })
        assertTrue(vm.hasMore.value)

        vm.loadMore()
        advanceUntilIdle()
        // Appended, not replaced — the bug a first-page-only client would have.
        assertEquals(listOf("1", "2"), vm.tasks.value.map { it.id })
        assertFalse(vm.hasMore.value)

        // With no cursor left, loadMore is a no-op rather than a repeat request.
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(2, call)
    }
```

If the existing file has no `todoViewModel { ... }` / `respondJson(...)` helpers, write this test against its existing construction pattern instead of introducing new helpers — matching the file matters more than the shape above.

Run:
```bash
./gradlew :apps-todo-ui:testDebugUnitTest :app:assembleDebug --rerun-tasks
```
Expected: BUILD SUCCESSFUL. If a build reports everything `UP-TO-DATE`, re-run with `--rerun-tasks` before trusting it.

- [ ] **Step 10: Commit both halves together**

```bash
git add server/pagination.py server/sdk/__init__.py apps/todo server/tests/test_pagination.py server/tests/test_todo.py
git commit -m "feat(api): keyset pagination for task lists"
```

---

### Task 10: Wire-up review and README

**Files:**
- Modify: `README.md`
- Modify: `.github/workflows/ci.yml`
- Test: `server/tests/test_app_wiring.py`

**Interfaces:**
- Consumes: everything above. Produces no new interface — this task proves the pieces are actually connected and documents them.

**Why this is a task and not an afterthought:** each earlier task tested its unit. Nothing yet asserts that a real request through the assembled app gets a request id, a coded error, and a bounded database — the failure mode where every unit test passes and the wiring is wrong.

- [ ] **Step 1: Write the failing integration test**

`server/tests/test_app_wiring.py`:

```python
import json

from asgi_lifespan import LifespanManager
from httpx import ASGITransport, AsyncClient

from server.config import Settings
from server.main import create_app
from server.tests.conftest import FIXTURE_APPS, TEST_DB


async def test_assembled_app_correlates_logs_and_codes_errors(clean_db, capsys):
    app = create_app(settings=Settings(mongo_db=TEST_DB), apps_dir=FIXTURE_APPS)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            # A domain failure: plugin route without installing the app.
            forbidden = await c.get(
                "/v1/apps/demo/echo", headers={"X-Device-Id": "d1"}
            )
            ready = await c.get("/health/ready")

    assert forbidden.status_code == 403
    assert forbidden.json()["error"]["code"] == "app_not_installed"
    assert forbidden.headers["x-request-id"]
    assert ready.status_code == 200

    lines = [
        json.loads(line)
        for line in capsys.readouterr().out.splitlines()
        if line.startswith("{")
    ]
    access = [entry for entry in lines if entry.get("event") == "http_request"]
    assert len(access) == 2
    # Every access line carries a request id, and the two requests differ.
    assert all(entry["request_id"] for entry in access)
    assert access[0]["request_id"] != access[1]["request_id"]


async def test_mongo_client_uses_the_configured_timeouts(clean_db):
    settings = Settings(mongo_db=TEST_DB, mongo_socket_timeout_ms=7777)
    app = create_app(settings=settings, apps_dir=FIXTURE_APPS)
    async with LifespanManager(app):
        options = app.state.mongo_client.options
        assert options.socket_timeout == 7.777
```

- [ ] **Step 2: Run to verify it fails, then make it pass**

Run: `uv run pytest server/tests/test_app_wiring.py -v`

If it fails, the wiring is genuinely wrong — fix `create_app`, not the test. Expected order inside `create_app`: settings → `configure_logging` → `RequestContextMiddleware` → `register_exception_handlers` → CORS (conditional) → health router → store router → plugin routers.

- [ ] **Step 3: Document the operational surface in the README**

Add a section covering: the two health endpoints and what each is for; the error envelope shape with an example; `X-Request-Id` (accepted and echoed); the logging env vars and that `SUPERIN_LOG_JSON=false` gives readable local output; the CORS default-deny; and the migration command from Task 5.

- [ ] **Step 4: Add the readiness check to CI**

In `.github/workflows/ci.yml`'s backend job, the mongo service already has a healthcheck. Nothing to change for readiness itself — but confirm the new `structlog` dependency is installed by the existing `uv sync`/`uv run` steps and that no step assumes the old bare-string `/health` response.

- [ ] **Step 5: Full verification**

```bash
uv run pytest -v
uv run python tools/lint/check_isolation.py
uv run python tools/codegen/generate.py && git status --porcelain
./gradlew :platform-sdk:testDebugUnitTest :app:assembleDebug :app:testDebugUnitTest :apps-todo-ui:assembleDebug :apps-todo-ui:testDebugUnitTest --rerun-tasks
```

Expected: pytest green; lint exit 0; codegen leaves the tree clean; Gradle BUILD SUCCESSFUL.

- [ ] **Step 6: Commit**

```bash
git add README.md server/tests/test_app_wiring.py .github/workflows/ci.yml
git commit -m "test(api): assert the assembled app wiring, document ops surface"
```

---

## Self-Review

**Spec coverage (section 10, item 2a).** structlog + request-id → Task 1. Global exception handler + error envelope → Task 2. `/health` liveness/readiness → Task 3. Pagination cursor-based → Task 9. CORS env default-deny → Task 4. Rate limit + AI quota on Mongo → Task 6. DB timeouts → Task 4. `beanie.migrations` → Task 5. Section 11 debts: scoped DB handle → Task 8; annotated UTC type → Task 7. **Not in this plan, deliberately:** route namespacing and tab state (Android navigation — belong to 2b/2c), tool-argument validation (needs the 2c dispatcher), release-build concerns and R8 keep rules (belong with a release config), cross-process device-id safety (superseded by real auth in sub-project 3).

**Placeholder scan.** No "TBD"/"TODO"/"add error handling" steps; every code step carries the actual code. Two steps describe rather than quote, both deliberately: Task 10 Step 3 enumerates README content item by item, and Task 9 Step 9's Kotlin paging test says to match the existing test file's construction helpers rather than invent new ones — a plan cannot quote helpers it has not read, and inventing parallel ones would be the worse outcome.

**Nothing is left half-standardized.** Three places where an earlier draft of this plan deferred work, and why each is now in scope:
- *The error envelope* kept FastAPI's `detail` key "for compatibility" — with a client that never read the body. Task 2 converts every raise site, both languages, and pins them against each other.
- *`to_out`'s `as_utc` call* was to stay as belt-and-braces beside `UtcMillis`. Two guards where one is load-bearing teaches the next plugin author to copy the wrong one, so Task 7 removes it under the existing round-trip test.
- *Android was to load page one only*, called a UX nicety. It is a functional regression for any user past `limit` tasks, so Task 9 ships accumulation, `loadMore()`, and the UI affordance that reaches it.

**One accepted divergence from the codegen rule, with its own gate.** `ApiError.kt` is hand-written Kotlin rather than generated, because `params` is an open map of heterogeneous JSON and openapi-generator emits `Map<String, kotlin.Any>` for that, which has no `kotlinx.serialization` serializer. The envelope is still declared once in Python (`server/errors.py`), registered in the OpenAPI document, excluded from distribution in `SKIP_CLASSES` with the reason in a comment, and pinned field-for-field by `test_kotlin_envelope_field_names_match_the_pydantic_model`. That test is what codegen would otherwise be doing.

**Type consistency.** `AppContext.repo(model) -> ScopedRepo` (Task 8) is used by Task 9's `list_tasks`. `Page[T]` with `items` / `next_cursor` (Task 9) matches `TodoTaskPage` and the Kotlin `TodoTaskPage.items`. `AppError(code, status_code, **params)` (Task 2) is raised by Tasks 3, 6, 8 and 9, and every code it emits — `not_ready`, `rate_limited`, `invalid_cursor`, `task_not_found`, `validation_error`, `internal_error` — has a branch in Task 2's `toUserMessage`, with `else` covering codes added later. `consume(user_id, bucket, limit, window_seconds) -> int` (Task 6) matches its `rate_limit` wrapper. `get_logger(__name__)` (Task 1) is used by Tasks 2, 3, and 6. `UtcMillis` (Task 7) is the field type Task 9's cursor reads via `rows[-1].created_at`.

**One latent bug this plan fixes rather than documents.** `toUserMessage()` mapped HTTP 403 to "Ứng dụng chưa được cài đặt." and nothing else, while the Android client never read the error body at all — so the backend's machine codes were emitted and discarded. Task 6 adds a second meaning to 429 and sub-project 3's auth adds several to 401/403, at which point that mapping shows a wrong message. Task 2 makes the client parse `code` instead, which is also the structural half of the i18n work spec section 4b schedules for 2b.

**One ordering dependency worth stating plainly:** Task 2 must land before Tasks 3, 6, 8 and 9 — they all raise `AppError`, and Task 8 assumes Task 2 already put its import into `apps/todo/service/api.py`. Task 8 must land before Task 9, which queries through `ctx.repo`. Task 7 should land before Task 9 so the cursor encodes an already-normalized datetime. Otherwise the tasks are independent.
