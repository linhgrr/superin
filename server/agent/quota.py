"""AI message quota.

Deliberately checked before the SSE response begins. Inside the stream a
refusal would be HTTP 200 plus an error event, which every client would have
to special-case; before it, it is an ordinary 429 in the platform envelope
the client already knows how to receive.

Note the client mapping is not there yet: `toUserMessage` has no
`quota_exceeded` branch, so today a refusal renders as the generic
server-error string rather than a paywall. Task 10 adds the branch; until it
does, the behaviour is correct and only the wording is wrong.

Reuses sub-project 3's `consume_ai_quota` (server/auth/quota.py) rather than
a flat per-endpoint limit. That function already resolves the caller's
entitlement tier with a fresh DB read on every call — so a lapsed premium
subscription loses the higher limit immediately, not on a cached value — and
it is itself a thin wrapper over 2a's `ratelimit.consume`: one atomic
`find_one_and_update`, so parallel requests at the limit cannot both slip
through on the last remaining message (spec section 5 rule 4).

`body: ChatRequest` is declared here (unused by this function's own logic)
so FastAPI validates the request body as part of resolving *this*
dependency, before it is called (Task 7 finding, carried from Task 6's
review): a sub-dependency whose own parameters fail validation is never
invoked (see fastapi.dependencies.utils.solve_dependencies — a sub-dependant
with errors is skipped via `continue`, not called), so a malformed body now
short-circuits before `consume_ai_quota` runs. Without this, the dependency
resolved (and burned a quota unit) before the body was ever checked, because
sub-dependencies are solved before the endpoint's own parameters. Naming the
same field ("body", typed ChatRequest) on both this dependency and the
`chat` endpoint is safe — FastAPI dedupes body fields by name across the
dependency tree (`_should_embed_body_fields`), so this does not turn the
request body into a nested `{"body": {...}}` shape.
"""

from fastapi import Depends, Request

from server.agent.protocol import ChatRequest
from server.auth.quota import consume_ai_quota
from server.errors import AppError
from server.sdk import AppContext, get_app_context


async def chat_quota(
    request: Request,
    body: ChatRequest,
    ctx: AppContext = Depends(get_app_context),
) -> AppContext:
    try:
        await consume_ai_quota(ctx.user_id, request.app.state.settings)
    except AppError as exc:
        if exc.code != "rate_limited":
            raise
        # Re-coded: the client shows a paywall for an exhausted plan, and a
        # transient rate limit is a different message and a different action.
        raise AppError(
            "quota_exceeded", status_code=429, limit=exc.params["limit"]
        ) from exc
    return ctx
