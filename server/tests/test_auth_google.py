import pytest

from server.auth.google import GoogleClaims, verify_google_id_token
from server.errors import AppError

CLIENT_ID = "my-client.apps.googleusercontent.com"


def _fake_verifier(payload):
    def verify(token, request, audience):
        assert audience == CLIENT_ID
        return payload
    return verify


def test_valid_token_yields_claims():
    payload = {"sub": "g-1", "email": "a@b.com", "email_verified": True, "aud": CLIENT_ID}
    claims = verify_google_id_token("tok", CLIENT_ID, _verifier=_fake_verifier(payload))
    assert claims == GoogleClaims(sub="g-1", email="a@b.com", email_verified=True)


def test_unverified_email_is_rejected():
    payload = {"sub": "g-1", "email": "a@b.com", "email_verified": False, "aud": CLIENT_ID}
    with pytest.raises(AppError) as ei:
        verify_google_id_token("tok", CLIENT_ID, _verifier=_fake_verifier(payload))
    assert ei.value.code == "invalid_google_token"


def test_verifier_raising_is_rejected():
    def boom(token, request, audience):
        raise ValueError("bad signature")
    with pytest.raises(AppError) as ei:
        verify_google_id_token("tok", CLIENT_ID, _verifier=boom)
    assert ei.value.code == "invalid_google_token"
