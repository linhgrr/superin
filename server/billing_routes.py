"""Billing routes, kept out of server/auth: verifying a purchase is a
separate concern from signing in."""

from fastapi import APIRouter, Depends, Request
from pydantic import BaseModel

from server.billing import StubPlayVerifier, apply_purchase
from server.errors import AppError
from server.sdk import AppContext, get_app_context

router = APIRouter(prefix="/v1/billing")


class VerifyIn(BaseModel):
    purchase_token: str


class EntitlementOut(BaseModel):
    ai_quota_tier: str
    premium_apps: bool


@router.post("/verify", response_model=EntitlementOut)
async def verify_purchase(
    body: VerifyIn, request: Request, ctx: AppContext = Depends(get_app_context)
) -> EntitlementOut:
    if not request.app.state.settings.billing_stub_enabled:
        # No real verifier wired yet; refuse rather than grant blindly.
        raise AppError("billing_disabled", status_code=503)
    ent = await apply_purchase(ctx.user_id, body.purchase_token, StubPlayVerifier())
    return EntitlementOut(ai_quota_tier=ent.ai_quota_tier, premium_apps=ent.premium_apps)
