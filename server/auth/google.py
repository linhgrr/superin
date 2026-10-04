"""Verify a Google ID token server-side; never trust a client-sent email.

The heavy lifting is google-auth's verify_oauth2_token, which checks the
signature against Google's JWKS and validates iss/aud/exp. It is injected as
`_verifier` so tests exercise the claim-handling without a network call."""

from pydantic import BaseModel

from server.errors import AppError


class GoogleClaims(BaseModel):
    sub: str
    email: str
    email_verified: bool


# google-auth verifies iat/exp with zero tolerance by default, so a token minted
# a second or two ahead of this server's clock is rejected as "used too early" —
# which hits the very first, freshest token most. A minute, not seconds: a dev box
# with its time service off was measured 26 s behind, and the VPS's NTP shares the
# outbound link that periodically drops. The replay window barely moves: a Google ID
# token lives an hour, and `exp` gets the same minute.
_CLOCK_SKEW_SECONDS = 60


def _default_verifier(token, request, audience, timeout_seconds: float):
    from google.auth.transport import requests as google_requests
    from google.oauth2 import id_token

    transport = request or google_requests.Request()

    def bounded_request(*args, **kwargs):
        # google-auth calls this with the certs URL positionally and passes no
        # timeout of its own; force our bound in. The kwargs-only signature this
        # replaced raised TypeError on that positional arg, so every real
        # sign-in 401'd -- a path the injected-verifier tests never exercise.
        kwargs["timeout"] = timeout_seconds
        return transport(*args, **kwargs)

    return id_token.verify_oauth2_token(
        token,
        bounded_request,
        audience,
        clock_skew_in_seconds=_CLOCK_SKEW_SECONDS,
    )


def verify_google_id_token(token: str, client_id: str, _verifier=None, timeout_seconds: float = 10) -> GoogleClaims:
    try:
        payload = (
            _verifier(token, None, client_id)
            if _verifier is not None
            else _default_verifier(token, None, client_id, timeout_seconds)
        )
    except Exception as exc:
        # google-auth raises ValueError for every check failure (bad
        # signature, wrong aud, expired). One opaque code out.
        raise AppError("invalid_google_token", status_code=401) from exc
    if not payload.get("email_verified"):
        # Google has not proven ownership of this email; refuse it as the
        # linking key -- only a verified email may link an account.
        raise AppError("invalid_google_token", status_code=401)
    try:
        return GoogleClaims(
            sub=payload["sub"],
            email=payload["email"],
            email_verified=payload["email_verified"],
        )
    except KeyError as exc:
        raise AppError("invalid_google_token", status_code=401) from exc
