"""Request-scoped logging context.

Binds a request id — and, for a mini-app's own routes, which mini-app — into
structlog's contextvars, so every log line emitted while handling a request
carries them, including lines from code that has no access to the request
object. Emits exactly one access log line per request.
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

# Which mini-app a request belongs to, so a plugin's 403 or 500 is not
# indistinguishable from the platform's own in an aggregator -- the operator's
# first question about a misbehaving mini-app.
#
# Derived from the path here rather than bound in the dependency that already
# knows it (`server/entitlements.py`'s `installed_context`), because a contextvar
# set inside the app does not propagate back out to this middleware: the access
# line below would never see it, which is the line worth having it on. Binding
# before `call_next` reaches both directions. The mount prefix this matches is
# built in `server/main.py`, and a plugin router cannot be mounted anywhere else.
#
# Only a plugin's own routes. `/v1/store/apps/<id>/install` is the platform
# acting on a plugin, not the plugin running, and conflating the two would
# attribute a store bug to whichever mini-app it was about.
_PLUGIN_PATH = re.compile(r"^/v1/apps/(?P<app_id>[^/]+)")


class RequestContextMiddleware(BaseHTTPMiddleware):
    async def dispatch(self, request: Request, call_next):
        supplied = request.headers.get(REQUEST_ID_HEADER)
        request_id = supplied if supplied and _SAFE_REQUEST_ID.match(supplied) else str(uuid.uuid4())
        structlog.contextvars.clear_contextvars()
        structlog.contextvars.bind_contextvars(request_id=request_id)
        if plugin := _PLUGIN_PATH.match(request.url.path):
            structlog.contextvars.bind_contextvars(app_id=plugin["app_id"])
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
