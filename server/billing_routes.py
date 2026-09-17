"""Billing routes, kept out of server/auth: verifying a purchase is a
separate concern from signing in."""

from fastapi import APIRouter, Depends, Request
from pydantic import BaseModel

from server.billing import StubPlayVerifier, apply_purchase
from server.errors import AppError
from server.sdk import AppContext, UtcMillis, get_app_context, utc_now

router = APIRouter(prefix="/v1/billing")


class VerifyIn(BaseModel):
    purchase_token: str


class EntitlementOut(BaseModel):
    premium_active: bool
    premium_until: UtcMillis | None


@router.post("/verify", response_model=EntitlementOut)
async def verify_purchase(
    body: VerifyIn, request: Request, ctx: AppContext = Depends(get_app_context)
) -> EntitlementOut:
    if not request.app.state.settings.billing_stub_enabled:
        # No real verifier wired yet; refuse rather than grant blindly.
        raise AppError("billing_disabled", status_code=503)
    ent = await apply_purchase(
        user_id=ctx.user_id,
        purchase_token=body.purchase_token,
        verifier=StubPlayVerifier(),
        settings=request.app.state.settings,
    )
    return EntitlementOut(premium_active=ent.premium_active(utc_now()), premium_until=ent.premium_until)
