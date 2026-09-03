"""Access-token JWT. Refresh tokens are opaque + DB-backed (see refresh.py),
not JWTs, so they can be revoked; the access token is a stateless JWT with a
short TTL, verified on every request by get_app_context."""

import time

import jwt

from server.errors import AppError

_ALG = "HS256"
_TYP = "access"


def issue_access_token(user_id: str, secret: str, ttl_seconds: int) -> str:
    now = int(time.time())
    payload = {"sub": user_id, "typ": _TYP, "iat": now, "exp": now + ttl_seconds}
    return jwt.encode(payload, secret, algorithm=_ALG)


def verify_access_token(token: str, secret: str) -> str:
    try:
        payload = jwt.decode(token, secret, algorithms=[_ALG])
    except jwt.PyJWTError as exc:
        # One code for every failure: an attacker must not learn whether a
        # token was expired vs forged vs malformed.
        raise AppError("invalid_token", status_code=401) from exc
    if payload.get("typ") != _TYP or not payload.get("sub"):
        raise AppError("invalid_token", status_code=401)
    return payload["sub"]
