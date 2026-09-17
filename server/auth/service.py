"""Google sign-in: verify token → resolve user by google_sub → issue tokens.

Email is a display/link field, never the match key: a returning user is found
by google_sub, so a changed Google email keeps the login. If the new email is
one another account already holds, the old email is kept and no merge
happens -- merging two real accounts is not something a sign-in may decide."""

from pydantic import BaseModel
from starlette.concurrency import run_in_threadpool

from server.auth.google import verify_google_id_token
from server.auth.refresh import issue_refresh_token
from server.auth.tokens import issue_access_token
from server.models import User, _utcnow


class TokenPair(BaseModel):
    access_token: str
    refresh_token: str
    # Optional so existing test doubles that build a bare TokenPair(access, refresh)
    # keep compiling on the Kotlin side once codegen adds this field; the two
    # production issuance sites below always fill it.
    user_id: str | None = None


async def _upsert_google_user(sub: str, email: str) -> User:
    normalized = email.lower()
    user = await User.find_one(User.google_sub == sub)
    if user is None:
        user = User(google_sub=sub, email_normalized=normalized, email_original=email)
        await user.insert()
        return user
    if user.email_normalized != normalized:
        clash = await User.find_one(User.email_normalized == normalized)
        if clash is None:  # no conflict → update; else keep old (no merge)
            user.email_normalized = normalized
            user.email_original = email
            user.updated_at = _utcnow()
            await user.save()
    return user


async def sign_in_with_google(id_token: str, settings, device_id: str | None, _verifier=None) -> TokenPair:
    claims = await run_in_threadpool(
        verify_google_id_token,
        id_token,
        settings.google_client_id,
        _verifier=_verifier,
        timeout_seconds=settings.google_verify_timeout_seconds,
    )
    user = await _upsert_google_user(claims.sub, claims.email)
    if device_id:
        from server.auth.claim import claim_device_data

        await claim_device_data(device_id, str(user.id))
    access = issue_access_token(str(user.id), settings.jwt_secret, settings.jwt_access_ttl_seconds)
    refresh = await issue_refresh_token(str(user.id), settings.jwt_refresh_ttl_seconds)
    return TokenPair(access_token=access, refresh_token=refresh, user_id=str(user.id))


async def refresh_tokens(raw_refresh: str, settings) -> TokenPair:
    from server.auth.refresh import rotate_refresh_token

    user_id, new_raw = await rotate_refresh_token(raw_refresh)
    access = issue_access_token(user_id, settings.jwt_secret, settings.jwt_access_ttl_seconds)
    return TokenPair(access_token=access, refresh_token=new_raw, user_id=user_id)
