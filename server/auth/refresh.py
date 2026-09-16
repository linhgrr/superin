"""Rotating, reuse-detecting refresh tokens.

The raw token is opaque high-entropy; only its SHA-256 hash is stored, so a
DB leak cannot be replayed. Every use rotates: the old row is marked used and
a new one issued in the same family. If an already-used token is presented
again it is treated as theft — the whole family is revoked."""

import hashlib
import secrets
from datetime import timedelta

from pymongo import ReturnDocument

from server.account_state import ensure_account_active, ensure_account_exists
from server.errors import AppError
from server.models import RefreshToken, RefreshTokenFamily, _utcnow
from server.sdk.datetime_utils import as_utc


async def _ensure_issuable(user_id: str) -> None:
    """Both halves of the deletion fence: no tombstone, and the identity still exists."""
    await ensure_account_active(user_id)
    await ensure_account_exists(user_id)


async def _discard(token: RefreshToken, family_id: str | None) -> None:
    """Take back the rows one failed issuance wrote, and nothing else.

    `family_id` only when this call minted it: a rotation is handed the family its
    chain already had, and removing that would delete the other tokens' revocation
    state. Deleted rather than marked revoked -- the raw token never left this
    function, so there is no reuse to detect later, and a revoked row that no one can
    present is a row the deletion sweep has already walked past.
    """
    await token.delete()
    if family_id is not None:
        await RefreshTokenFamily.find(RefreshTokenFamily.family_id == family_id).delete()


def _hash(raw: str) -> str:
    # A 256-bit random token needs no slow KDF: it is not guessable, so a fast
    # digest is correct here (unlike a password). ponytail: stdlib hashlib.
    return hashlib.sha256(raw.encode()).hexdigest()


async def issue_refresh_token(user_id: str, ttl_seconds: int, family_id: str | None = None) -> str:
    # Account deletion is a lifecycle fence, not merely a collection sweep. In
    # particular, a refresh already rotating while deletion starts must not be
    # able to recreate a usable session after the token collection was drained.
    await _ensure_issuable(user_id)
    expires_at = _utcnow() + timedelta(seconds=ttl_seconds)
    created_family = family_id is None
    if created_family:
        family_id = secrets.token_urlsafe(16)
        await RefreshTokenFamily(
            user_id=user_id,
            family_id=family_id,
            expires_at=expires_at,
        ).insert()
    else:
        family = await RefreshTokenFamily.find_one(
            RefreshTokenFamily.family_id == family_id,
            RefreshTokenFamily.revoked == False,  # noqa: E712
        )
        if family is None:
            raise AppError("invalid_token", status_code=401)
        if as_utc(family.expires_at) < expires_at:
            await RefreshTokenFamily.find(RefreshTokenFamily.family_id == family_id).update(
                {"$max": {"expires_at": expires_at}}
            )
    raw = secrets.token_urlsafe(32)
    token = await RefreshToken(
        user_id=user_id,
        family_id=family_id,
        token_hash=_hash(raw),
        expires_at=expires_at,
    ).insert()
    # Close the insert-after-revoke race: a family revoked between the first
    # check and this insert must never yield a usable token.
    active = await RefreshTokenFamily.find_one(
        RefreshTokenFamily.family_id == family_id,
        RefreshTokenFamily.revoked == False,  # noqa: E712
    )
    if active is None:
        await _discard(token, family_id if created_family else None)
        raise AppError("invalid_token", status_code=401)
    # Close the same race against deletion. The fence at the top of this function only
    # held until the first await after it: a deletion that started since has already
    # swept both collections, so the rows written above would outlive the account and
    # hand it a working session -- and one that survives the tombstone's own expiry.
    # Re-read the fence and take back exactly what this call created, never the family
    # a rotation was handed (that one belongs to the chain already there, and the
    # sweep owns it).
    try:
        await _ensure_issuable(user_id)
    except AppError:
        await _discard(token, family_id if created_family else None)
        raise
    return raw


async def revoke_family(family_id: str) -> None:
    await RefreshTokenFamily.find(RefreshTokenFamily.family_id == family_id).update({"$set": {"revoked": True}})
    await RefreshToken.find(RefreshToken.family_id == family_id).update({"$set": {"revoked": True}})


async def rotate_refresh_token(raw: str) -> tuple[str, str]:
    token_hash = _hash(raw)
    # Atomic claim, same shape as ratelimit.consume's find_one_and_update: the
    # used:False->True flip and the read of who won it are ONE operation. A
    # read-row-then-save version lets N concurrent replays of a stolen token
    # all pass the "not used yet" check and all "succeed" — exactly what reuse
    # detection exists to prevent.
    claimed = await RefreshToken.get_motor_collection().find_one_and_update(
        {"token_hash": token_hash, "used": False, "revoked": False},
        {"$set": {"used": True}},
        return_document=ReturnDocument.AFTER,
    )
    if claimed is None:
        row = await RefreshToken.find_one(RefreshToken.token_hash == token_hash)
        if row is not None and row.used and not row.revoked:
            # Someone (legit rotation or attacker) already claimed this
            # token; presenting it again is the theft signal — kill the
            # family. Already-revoked or never-issued falls through to the
            # generic invalid_token below instead of re-revoking.
            await revoke_family(row.family_id)
            raise AppError("token_reuse_detected", status_code=401)
        raise AppError("invalid_token", status_code=401)
    # BSON strips tzinfo on read (see server.sdk.datetime_utils), so the
    # claimed doc's expires_at comes back naive while _utcnow() is aware;
    # as_utc reattaches UTC before compare. An expired-but-unused token is
    # invalid, not reuse — it was still claimed above, but that's harmless
    # since it's dead either way.
    if as_utc(claimed["expires_at"]) < _utcnow():
        raise AppError("invalid_token", status_code=401)
    new_raw = await issue_refresh_token(
        claimed["user_id"],
        ttl_seconds=int((claimed["expires_at"] - claimed["created_at"]).total_seconds()),
        family_id=claimed["family_id"],
    )
    return claimed["user_id"], new_raw
