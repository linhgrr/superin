"""One error shape for every failure path.

Every error response *raised inside the application* is
`{"error": {"code", "params", "request_id"}}` — including the 404 Starlette
raises itself for an unknown route or method. A client that can branch on
`code` for some failures but has to sniff HTTP status for others is a client
that will get it wrong.

Two things sit outside that boundary — not bugs, just the edge of what an
ASGI exception handler can do, named here so nobody has to rediscover them:

- A `StreamingResponse` that fails after its first chunk: the status line and
  headers are already on the wire by the time the generator raises, so no
  handler can rewrite them into an envelope — the client sees a 200 with a
  truncated body. Nothing in this repo uses `StreamingResponse` today, but
  sub-project 2c's chat-agent SSE stream will, and it will need its own
  mid-stream error framing; this module does not attempt to provide one.
- A malformed request that never reaches ASGI at all (a bad request line, an
  invalid `Content-Length`, broken chunked encoding): uvicorn/h11 answers
  those itself, as `text/plain` prose, before the application — and this
  module — ever runs.

`code` is a stable machine token; `params` carries structured values the
client needs to render a message. User-facing prose never appears here (spec
section 4b): the backend emits codes, the client renders text.

The response is built through the Pydantic models below rather than as a bare
dict, so the shape is declared in exactly one place and appears in the OpenAPI
schema like any other DTO.
"""

from collections.abc import Mapping
from typing import Any

from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from pydantic import BaseModel, Field, field_validator
from starlette.exceptions import HTTPException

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


def _safe_str(value: Any) -> str:
    """`str(value)` that cannot raise.

    `str()` runs arbitrary user code (`__str__`/`__repr__`), and a value
    whose `__str__` raises would otherwise propagate out of `_json_safe`.
    Falls back to a placeholder naming the value's type; if even
    `type(value).__name__` is somehow unavailable, falls back further to a
    bare placeholder rather than risk raising there too.
    """
    try:
        return str(value)
    except Exception:
        try:
            return f"<unrepresentable:{type(value).__name__}>"
        except Exception:
            return "<unrepresentable>"


def _json_safe(value: Any) -> Any:
    """Coerce `value` into something plain JSON can represent, recursing into
    dicts, lists, tuples and sets.

    A param is not always one of the JSON-native types (an ObjectId, a
    datetime — anything a caller reaches for without checking); rather than
    trust every future `AppError(...)` call site to only ever pass
    JSON-native values, params are made serializable-by-construction here.
    An error handler that raises is strictly worse than one that renders a
    param imprecisely: the raise costs the caller the real error code and
    status, replacing a coded 4xx with a bare internal_error/500 (see
    ApiErrorBody._sanitize_params below).

    This function cannot raise. Every branch either returns a JSON-native
    value outright or routes through `_safe_str`, which is itself total; a
    dict key that is not already `str` is likewise normalised through
    `_safe_str` rather than passed through, since `json.dumps` rejects a key
    that is none of `str`/`int`/`float`/`bool`/`None`.
    """
    if isinstance(value, dict):
        return {
            (k if isinstance(k, str) else _safe_str(k)): _json_safe(v)
            for k, v in value.items()
        }
    if isinstance(value, (list, tuple, set)):
        # Sets have no defined order; not sorted here, and must not be --
        # elements may not be comparable (e.g. a set of mixed types).
        return [_json_safe(v) for v in value]
    if value is None or isinstance(value, (str, int, float, bool)):
        return value
    return _safe_str(value)


class ApiErrorBody(BaseModel):
    """The `error` object carried by every failure response."""

    code: str
    params: dict[str, Any] = Field(default_factory=dict)
    request_id: str | None = None

    @field_validator("params", mode="before")
    @classmethod
    def _sanitize_params(cls, value: dict[str, Any]) -> dict[str, Any]:
        return {k: _json_safe(v) for k, v in value.items()}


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
    params: dict[str, Any],
    headers: Mapping[str, str] | None = None,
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
        # ApiErrorBody._sanitize_params has already made every value in
        # `params` JSON-native, so mode="json" here only needs to handle
        # `code`/`request_id` (plain strings) — it can't fail on `params`.
        # exclude_none drops request_id when there is no middleware.
        content=envelope.model_dump(mode="json", exclude_none=True),
        headers=headers,
    )


def register_exception_handlers(app: FastAPI) -> None:
    @app.exception_handler(AppError)
    async def _app_error(request: Request, exc: AppError):
        # params logged under one key, not splatted with **: a param named
        # `event` collides with structlog's own positional argument
        # (BoundLogger.warning(event, ...)), which previously raised inside
        # this handler and downgraded a correctly-coded 4xx into a bare
        # internal_error/500. Splatting would also mean any future param
        # carrying user data (an email, a title) lands in logs by default,
        # rather than as an opt-in.
        # Sanitized through _json_safe before logging, not just before the
        # response: a non-str key anywhere in exc.params (e.g. a nested dict
        # param) raises inside structlog's JSONRenderer under json.dumps,
        # which has no `default=`-style fallback for keys — production-only,
        # since ConsoleRenderer just reprs the dict.
        logger.warning("app_error", code=exc.code, params=_json_safe(exc.params))
        return _response(request, exc.status_code, exc.code, exc.params)

    # Registered on starlette.exceptions.HTTPException — the base class —
    # rather than fastapi.HTTPException (a subclass). Starlette's own router
    # raises the *base* class directly for an unmatched route or method
    # (Router.not_found), so a handler keyed on the fastapi subclass would
    # never match it via MRO lookup and that 404 would fall through to
    # FastAPI's own default {"detail": ...} handler — the exact shape this
    # task exists to eliminate. Keying on the base class still matches any
    # fastapi.HTTPException a route raises, since its MRO includes the base.
    @app.exception_handler(HTTPException)
    async def _http_error(request: Request, exc: HTTPException):
        # A dict detail carrying a code is honoured, unfiltered, so a
        # third-party dependency raising HTTPException still lands in the
        # envelope. Dead in the current dependency tree — every HTTPException
        # raised by fastapi/starlette itself passes a plain string detail,
        # and first-party code now raises AppError exclusively — but kept
        # because it's a documented FastAPI pattern our own code used until
        # this task, and the cost of keeping it is a few lines. Note it
        # forwards every non-`code` key straight into `params` unfiltered:
        # if a future dependency's dict detail ever carries something
        # sensitive, that goes into `params` uninspected.
        # `exc.detail` is typed `str` by starlette.exceptions.HTTPException,
        # so narrow through an Any-typed local rather than subscripting the
        # annotated attribute directly (which a type checker rejects even
        # though fastapi's subclass widens it to Any at runtime).
        detail: Any = exc.detail
        if isinstance(detail, dict) and "code" in detail:
            code = detail["code"]
            params = {k: v for k, v in detail.items() if k != "code"}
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
