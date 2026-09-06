from fastapi import APIRouter, Header, Request, Response
from pydantic import BaseModel

from server.auth.refresh import _hash, revoke_family
from server.auth.service import TokenPair, refresh_tokens, sign_in_with_google
from server.models import RefreshToken

router = APIRouter(prefix="/v1/auth")


class GoogleSignInIn(BaseModel):
    id_token: str


class RefreshIn(BaseModel):
    refresh_token: str


@router.post("/google", response_model=TokenPair)
async def google_sign_in(
    body: GoogleSignInIn, request: Request, x_device_id: str = Header(default="")
) -> TokenPair:
    return await sign_in_with_google(
        body.id_token, request.app.state.settings, device_id=x_device_id or None
    )


@router.post("/refresh", response_model=TokenPair)
async def refresh(body: RefreshIn, request: Request) -> TokenPair:
    return await refresh_tokens(body.refresh_token, request.app.state.settings)


@router.post("/logout", status_code=204)
async def logout(body: RefreshIn) -> Response:
    row = await RefreshToken.find_one(RefreshToken.token_hash == _hash(body.refresh_token))
    if row is not None:
        await revoke_family(row.family_id)
    return Response(status_code=204)
