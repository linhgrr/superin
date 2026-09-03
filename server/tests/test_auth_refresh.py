import pytest

from server.auth.refresh import issue_refresh_token, rotate_refresh_token
from server.errors import AppError
from server.models import RefreshToken


async def test_rotate_returns_user_and_new_token(core_db):
    raw = await issue_refresh_token("user-1", ttl_seconds=3600)
    user_id, new_raw = await rotate_refresh_token(raw)
    assert user_id == "user-1"
    assert new_raw != raw


async def test_reused_token_revokes_family(core_db):
    raw = await issue_refresh_token("user-1", ttl_seconds=3600)
    _, new_raw = await rotate_refresh_token(raw)  # raw now used
    # Attacker replays the stolen original:
    with pytest.raises(AppError) as ei:
        await rotate_refresh_token(raw)
    assert ei.value.code == "token_reuse_detected"
    # The legitimately-rotated token is also dead now — whole family revoked:
    with pytest.raises(AppError):
        await rotate_refresh_token(new_raw)
    assert await RefreshToken.find(RefreshToken.user_id == "user-1").count() >= 1


async def test_unknown_token_is_invalid(core_db):
    with pytest.raises(AppError) as ei:
        await rotate_refresh_token("never-issued")
    assert ei.value.code == "invalid_token"
