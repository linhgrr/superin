"""Billing routes, kept out of server/auth: verifying a purchase is a
separate concern from signing in."""

from fastapi import APIRouter, Depends, Request
from pydantic import BaseModel

from server import ratelimit
from server.auth.quota import ai_quota_usage
from server.billing import PlayVerifier, apply_purchase
from server.entitlements import resolve_entitlement
from server.errors import AppError
from server.sdk import AppContext, UtcMillis, get_app_context, utc_now

router = APIRouter(prefix="/v1/billing")

# Every verify is a Google Play Developer API call, and that quota is shared by the
# whole app: one account looping on this endpoint must not starve everyone else's
# purchases. A real client posts at purchase time and on foreground sync -- a few
# an hour at most.
_VERIFY_PER_HOUR = 30


class VerifyIn(BaseModel):
    purchase_token: str


class EntitlementOut(BaseModel):
    premium_active: bool
    premium_until: UtcMillis | None
    # The plan's AI-message allowance: used in the current window, the limit, and when
    # the window resets. Profile's usage bar and the chat's near-limit notice read it.
    messages_used: int
    messages_limit: int
    messages_reset_at: UtcMillis


async def _out(user_id: str, ent, settings) -> EntitlementOut:
    premium = ent.premium_active(utc_now())
    used, limit, reset_at = await ai_quota_usage(user_id, premium, settings)
    return EntitlementOut(
        premium_active=premium,
        premium_until=ent.premium_until,
        messages_used=used,
        messages_limit=limit,
        messages_reset_at=reset_at,
    )


def get_play_verifier(request: Request) -> PlayVerifier | None:
    """A tiny Depends over `app.state.play_verifier` (selected at startup by
    `create_app`'s lifespan) so tests inject a fake verifier via
    `app.dependency_overrides` instead of monkeypatching `app.state`."""
    return request.app.state.play_verifier


@router.get("/entitlement", response_model=EntitlementOut)
async def entitlement(request: Request, ctx: AppContext = Depends(get_app_context)) -> EntitlementOut:
    """The caller's plan, so the client can tell a subscriber from a free user
    (Profile status, a paywall that does not offer what is already owned). Fresh
    DB read, same as every gate."""
    state = request.app.state
    return await _out(ctx.user_id, await resolve_entitlement(ctx.user_id, state), state.settings)


@router.post("/verify", response_model=EntitlementOut)
async def verify_purchase(
    body: VerifyIn,
    request: Request,
    ctx: AppContext = Depends(get_app_context),
    verifier: PlayVerifier | None = Depends(get_play_verifier),
) -> EntitlementOut:
    if verifier is None:
        # No real verifier wired at startup (see create_app's lifespan);
        # refuse rather than grant blindly.
        raise AppError("billing_disabled", status_code=503)
    await ratelimit.consume(ctx.user_id, "billing_verify", _VERIFY_PER_HOUR, 3600)
    ent = await apply_purchase(
        user_id=ctx.user_id,
        purchase_token=body.purchase_token,
        verifier=verifier,
        settings=request.app.state.settings,
    )
    return await _out(ctx.user_id, ent, request.app.state.settings)
