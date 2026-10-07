"""AI message quota.

Deliberately checked before the SSE response begins. Inside the stream a
refusal would be HTTP 200 plus an error event, which every client would have
to special-case; before it, it is an ordinary 429 in the platform envelope
the client already knows how to receive.

Reuses `consume_ai_quota` (server/auth/quota.py) rather than a flat
per-endpoint limit. That function already resolves the caller's entitlement
tier with a fresh DB read on every call — so a lapsed premium subscription
loses the higher limit immediately, not on a cached value — and it is itself
a thin wrapper over `ratelimit.consume`: one atomic `find_one_and_update`, so
parallel requests at the limit cannot both slip through on the last remaining
message.

`body: ChatRequest` is declared here, unused by this function's own logic, so
that FastAPI validates the request body while resolving *this* dependency,
before it is called: a sub-dependency whose own parameters fail validation is
never invoked (fastapi.dependencies.utils.solve_dependencies skips a
sub-dependant with errors via `continue`), so a malformed body
short-circuits before `consume_ai_quota` runs. Without it the dependency
resolved — and burned a quota unit — before the body was ever checked,
because sub-dependencies are solved before the endpoint's own parameters.
Naming the
same field ("body", typed ChatRequest) on both this dependency and the
`chat` endpoint is safe — FastAPI dedupes body fields by name across the
dependency tree (`_should_embed_body_fields`), so this does not turn the
request body into a nested `{"body": {...}}` shape.
"""

from fastapi import Depends, Request

from server.agent.models import Message
from server.agent.protocol import ChatRequest
from server.auth.quota import consume_ai_quota
from server.errors import AppError
from server.sdk import AppContext, get_app_context


async def chat_quota(
    request: Request,
    body: ChatRequest,
    ctx: AppContext = Depends(get_app_context),
) -> AppContext:
    # A retry of a message the server already has replays that turn (loop._replay): it was paid
    # for once, and a dropped connection must not charge the user twice.
    key = body.client_message_id
    if key and await ctx.repo(Message).find_one(Message.client_message_id == key) is not None:
        return ctx
    try:
        await consume_ai_quota(ctx.user_id, request.app.state)
    except AppError as exc:
        if exc.code != "rate_limited":
            raise
        # Re-coded: the client shows a paywall for an exhausted plan, and a
        # transient rate limit is a different message and a different action.
        # `resets_at` is what lets it say when the messages come back.
        raise AppError(
            "quota_exceeded", status_code=429, limit=exc.params["limit"], resets_at=exc.params.get("resets_at")
        ) from exc
    return ctx
