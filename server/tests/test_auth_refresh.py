import asyncio

import pytest
from beanie import PydanticObjectId

from server.account_state import mark_account_deleting
from server.auth.refresh import issue_refresh_token, rotate_refresh_token
from server.errors import AppError
from server.models import RefreshToken, RefreshTokenFamily, User
from server.tests.conftest import make_user


async def test_rotate_returns_user_and_new_token(core_db):
    user = await make_user()
    raw = await issue_refresh_token(user, ttl_seconds=3600)
    user_id, new_raw = await rotate_refresh_token(raw)
    assert user_id == user
    assert new_raw != raw


async def test_reused_token_revokes_family(core_db):
    user = await make_user()
    raw = await issue_refresh_token(user, ttl_seconds=3600)
    _, new_raw = await rotate_refresh_token(raw)  # raw now used
    # Attacker replays the stolen original:
    with pytest.raises(AppError) as ei:
        await rotate_refresh_token(raw)
    assert ei.value.code == "token_reuse_detected"
    # The legitimately-rotated token is also dead now — whole family revoked:
    with pytest.raises(AppError):
        await rotate_refresh_token(new_raw)
    assert await RefreshToken.find(RefreshToken.user_id == user).count() >= 1


async def test_unknown_token_is_invalid(core_db):
    with pytest.raises(AppError) as ei:
        await rotate_refresh_token("never-issued")
    assert ei.value.code == "invalid_token"


async def test_deleted_account_cannot_issue_or_rotate_a_session(core_db):
    user = await make_user()
    raw = await issue_refresh_token(user, ttl_seconds=3600)
    await mark_account_deleting(user, access_ttl_seconds=3600)

    with pytest.raises(AppError) as issue_error:
        await issue_refresh_token(user, ttl_seconds=3600)
    assert issue_error.value.code == "invalid_token"

    with pytest.raises(AppError) as rotate_error:
        await rotate_refresh_token(raw)
    assert rotate_error.value.code == "invalid_token"


async def test_an_identity_that_does_not_exist_gets_no_session(core_db):
    # The tombstone is short-lived by design -- it only has to outlast an access
    # token. The missing User row is what says "this account is gone" afterwards, so
    # a refresh arriving a day later must not be able to mint a fresh family.
    user = await make_user()
    await User.find(User.id == PydanticObjectId(user)).delete()

    with pytest.raises(AppError) as ei:
        await issue_refresh_token(user, ttl_seconds=3600)
    assert ei.value.code == "invalid_token"
    assert await RefreshTokenFamily.find(RefreshTokenFamily.user_id == user).count() == 0
    assert await RefreshToken.find(RefreshToken.user_id == user).count() == 0


async def test_deletion_that_lands_mid_issue_leaves_no_family_or_token(core_db, monkeypatch):
    """The post-write half of the fence.

    The check at the top of `issue_refresh_token` only holds until its next await.
    A DELETE /v1/account landing in that gap has already swept both collections, so
    without the second check the rows written after it survive the sweep and hand a
    deleted account a session that outlives the tombstone. Driven by deleting the
    account from inside the insert, which is that interleaving exactly and repeats.
    """
    user = await make_user()
    original_insert = RefreshToken.insert

    async def delete_the_account_first(self, *args, **kwargs):
        monkeypatch.setattr(RefreshToken, "insert", original_insert)
        await mark_account_deleting(user, access_ttl_seconds=3600)
        await RefreshTokenFamily.find(RefreshTokenFamily.user_id == user).delete()
        await RefreshToken.find(RefreshToken.user_id == user).delete()
        await User.find(User.id == PydanticObjectId(user)).delete()
        return await original_insert(self, *args, **kwargs)

    monkeypatch.setattr(RefreshToken, "insert", delete_the_account_first)

    with pytest.raises(AppError) as ei:
        await issue_refresh_token(user, ttl_seconds=3600)

    assert ei.value.code == "invalid_token"
    # Both rows this call created are gone again: the family it minted and the token.
    assert await RefreshTokenFamily.find(RefreshTokenFamily.user_id == user).count() == 0
    assert await RefreshToken.find(RefreshToken.user_id == user).count() == 0


async def test_rotation_into_a_deleting_account_keeps_the_existing_family(core_db):
    # A rotation is handed a family it did not create, so the cleanup above must not
    # delete it -- the deletion sweep owns that row, and taking it here would hide
    # from the sweep's own accounting what was removed.
    user = await make_user()
    raw = await issue_refresh_token(user, ttl_seconds=3600)
    family = await RefreshTokenFamily.find_one(RefreshTokenFamily.user_id == user)
    await mark_account_deleting(user, access_ttl_seconds=3600)

    with pytest.raises(AppError):
        await rotate_refresh_token(raw)

    assert await RefreshTokenFamily.find_one(RefreshTokenFamily.family_id == family.family_id) is not None


async def test_concurrent_rotation_only_one_wins(core_db):
    # An attacker who stole `raw` can replay it in parallel with the legit
    # client's own rotation. Exactly one caller may claim the token; every
    # other concurrent caller must be refused (reuse or invalid), never
    # silently issued a second child token in the same family.
    user = await make_user()
    raw = await issue_refresh_token(user, ttl_seconds=3600)
    results = await asyncio.gather(
        *(rotate_refresh_token(raw) for _ in range(10)),
        return_exceptions=True,
    )
    succeeded = [r for r in results if not isinstance(r, Exception)]
    failed = [r for r in results if isinstance(r, AppError)]
    assert len(succeeded) <= 1
    assert len(failed) >= 9
    for _user_id, successor in succeeded:
        with pytest.raises(AppError):
            await rotate_refresh_token(successor)
