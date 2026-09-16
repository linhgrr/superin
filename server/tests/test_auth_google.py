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


def test_default_verifier_allows_clock_skew(monkeypatch):
    # A fresh token whose iat is a hair ahead of this server's clock must not be
    # rejected as "used too early" — the default verifier passes a skew tolerance.
    from google.auth.transport import requests as google_requests
    from google.oauth2 import id_token

    from server.auth import google as g

    captured = {}

    def fake_verify(token, request, audience, clock_skew_in_seconds=0):
        captured["skew"] = clock_skew_in_seconds
        request(url="https://example.invalid/certs", method="GET")
        return {"sub": "g-1", "email": "a@b.com", "email_verified": True}

    class FakeTransport:
        def __call__(self, **kwargs):
            captured["timeout"] = kwargs["timeout"]

    monkeypatch.setattr(google_requests, "Request", lambda: FakeTransport())

    monkeypatch.setattr(id_token, "verify_oauth2_token", fake_verify)
    verify_google_id_token("tok", CLIENT_ID)  # real _default_verifier path
    assert captured["skew"] == g._CLOCK_SKEW_SECONDS > 0
    assert captured["timeout"] == 10
