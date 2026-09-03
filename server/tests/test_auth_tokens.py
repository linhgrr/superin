import time

import pytest

from server.auth.tokens import issue_access_token, verify_access_token
from server.errors import AppError

SECRET = "test-secret-not-for-prod"


def test_round_trip_returns_user_id():
    tok = issue_access_token("user-1", SECRET, ttl_seconds=900)
    assert verify_access_token(tok, SECRET) == "user-1"


def test_expired_token_is_rejected():
    tok = issue_access_token("user-1", SECRET, ttl_seconds=-1)
    with pytest.raises(AppError) as ei:
        verify_access_token(tok, SECRET)
    assert ei.value.code == "invalid_token"
    assert ei.value.status_code == 401


def test_wrong_secret_is_rejected():
    tok = issue_access_token("user-1", SECRET, ttl_seconds=900)
    with pytest.raises(AppError) as ei:
        verify_access_token(tok, "a-different-secret")
    assert ei.value.code == "invalid_token"


def test_garbage_is_rejected_not_crashed():
    with pytest.raises(AppError) as ei:
        verify_access_token("not.a.jwt", SECRET)
    assert ei.value.code == "invalid_token"
