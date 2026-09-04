from server.config import Settings


def test_auth_settings_have_safe_defaults():
    s = Settings(_env_file=None)  # in-code defaults, not a developer's local .env
    # A blank signing secret must never silently sign real tokens; the auth
    # service refuses to start on it (Task 3), but the default is blank so a
    # real value must be provided by env, not baked into the image.
    assert s.jwt_secret == ""
    assert 0 < s.jwt_access_ttl_seconds <= 3600      # short access token
    assert s.jwt_refresh_ttl_seconds >= 7 * 24 * 3600
    assert s.google_client_id == ""
    assert s.quota_free_monthly > 0
    assert s.quota_premium_monthly > s.quota_free_monthly
    # Stub billing must default OFF so a real deployment cannot accidentally
    # grant free premium; local/dev turns it on explicitly.
    assert s.billing_stub_enabled is False


def test_auth_libs_importable():
    import jwt  # PyJWT
    from google.oauth2 import id_token  # google-auth

    assert hasattr(jwt, "encode") and hasattr(jwt, "decode")
    assert hasattr(id_token, "verify_oauth2_token")
