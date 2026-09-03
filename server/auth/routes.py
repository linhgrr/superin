from fastapi import APIRouter, Header, Request
from pydantic import BaseModel

from server.auth.service import TokenPair, sign_in_with_google

router = APIRouter(prefix="/v1/auth")


class GoogleSignInIn(BaseModel):
    id_token: str


@router.post("/google", response_model=TokenPair)
async def google_sign_in(
    body: GoogleSignInIn, request: Request, x_device_id: str = Header(default="")
) -> TokenPair:
    return await sign_in_with_google(
        body.id_token, request.app.state.settings, device_id=x_device_id or None
    )
