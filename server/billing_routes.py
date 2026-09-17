"""Billing routes, kept out of server/auth: verifying a purchase is a
separate concern from signing in."""

from fastapi import APIRouter, Depends, Request
from pydantic import BaseModel

from server.billing import PlayVerifier, apply_purchase
from server.errors import AppError
from server.sdk import AppContext, UtcMillis, get_app_context, utc_now

router = APIRouter(prefix="/v1/billing")


class VerifyIn(BaseModel):
    purchase_token: str


class EntitlementOut(BaseModel):
    premium_active: bool
    premium_until: UtcMillis | None


def get_play_verifier(request: Request) -> PlayVerifier | None:
    """A tiny Depends over `app.state.play_verifier` (selected at startup by
    `create_app`'s lifespan) so tests inject a fake verifier via
    `app.dependency_overrides` instead of monkeypatching `app.state`."""
    return request.app.state.play_verifier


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
    ent = await apply_purchase(
        user_id=ctx.user_id,
        purchase_token=body.purchase_token,
        verifier=verifier,
        settings=request.app.state.settings,
    )
    return EntitlementOut(premium_active=ent.premium_active(utc_now()), premium_until=ent.premium_until)
