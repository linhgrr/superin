"""Verify a Google ID token server-side (spec §5: never trust client email).

The heavy lifting is google-auth's verify_oauth2_token, which checks the
signature against Google's JWKS and validates iss/aud/exp. It is injected as
`_verifier` so tests exercise the claim-handling without a network call."""

from pydantic import BaseModel

from server.errors import AppError


class GoogleClaims(BaseModel):
    sub: str
    email: str
    email_verified: bool


def _default_verifier(token, request, audience):
    from google.auth.transport import requests as google_requests
    from google.oauth2 import id_token
    return id_token.verify_oauth2_token(token, request or google_requests.Request(), audience)


def verify_google_id_token(token: str, client_id: str, _verifier=None) -> GoogleClaims:
    verify = _verifier or _default_verifier
    try:
        payload = verify(token, None, client_id)
    except Exception as exc:
        # google-auth raises ValueError for every check failure (bad
        # signature, wrong aud, expired). One opaque code out.
        raise AppError("invalid_google_token", status_code=401) from exc
    if not payload.get("email_verified"):
        # Google has not proven ownership of this email; refuse it as the
        # linking key (spec §5 "chỉ một email đã verify").
        raise AppError("invalid_google_token", status_code=401)
    try:
        return GoogleClaims(
            sub=payload["sub"], email=payload["email"],
            email_verified=payload["email_verified"],
        )
    except KeyError as exc:
        raise AppError("invalid_google_token", status_code=401) from exc
