"""Request-scoped logging context.

Binds a request id into structlog's contextvars so every log line emitted
while handling a request carries it — including lines from code that has no
access to the request object. Emits exactly one access log line per request.
"""

import re
import time
import uuid

import structlog
from starlette.middleware.base import BaseHTTPMiddleware
from starlette.requests import Request

from server.logging_config import get_logger

logger = get_logger(__name__)

REQUEST_ID_HEADER = "X-Request-Id"

# A client-supplied request id is reflected verbatim into the response
# header and into every log line for the request, so it must be bounded:
# otherwise a client can force an arbitrarily large or odd string into every
# log line it causes the server to emit (a log-volume/cost concern, not a
# correctness one). Raw CRLF injection via this header was probed against a
# real uvicorn/h11 server and found unreachable over normal HTTP/1.1 — h11's
# request-line parsing makes it impossible to smuggle a bare CRLF inside a
# single header's value, so that is NOT the reason for this pattern; do not
# re-add CRLF-specific escaping to "fix" a vulnerability that isn't there.
_SAFE_REQUEST_ID = re.compile(r"^[A-Za-z0-9._-]{1,128}$")


class RequestContextMiddleware(BaseHTTPMiddleware):
    async def dispatch(self, request: Request, call_next):
        supplied = request.headers.get(REQUEST_ID_HEADER)
        request_id = (
            supplied
            if supplied and _SAFE_REQUEST_ID.match(supplied)
            else str(uuid.uuid4())
        )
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
