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

from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from pydantic import BaseModel, Field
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
