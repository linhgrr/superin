"""Rotating, reuse-detecting refresh tokens (spec §5 Ca E).

The raw token is opaque high-entropy; only its SHA-256 hash is stored, so a
DB leak cannot be replayed. Every use rotates: the old row is marked used and
a new one issued in the same family. If an already-used token is presented
again it is treated as theft — the whole family is revoked."""

import hashlib
import secrets
from datetime import timedelta

from pymongo import ReturnDocument

from server.errors import AppError
from server.models import RefreshToken, _utcnow
from server.sdk.datetime_utils import as_utc


def _hash(raw: str) -> str:
    # A 256-bit random token needs no slow KDF: it is not guessable, so a fast
    # digest is correct here (unlike a password). ponytail: stdlib hashlib.
    return hashlib.sha256(raw.encode()).hexdigest()


async def issue_refresh_token(user_id: str, ttl_seconds: int, family_id: str | None = None) -> str:
    raw = secrets.token_urlsafe(32)
    await RefreshToken(
        user_id=user_id,
        family_id=family_id or secrets.token_urlsafe(16),
        token_hash=_hash(raw),
        expires_at=_utcnow() + timedelta(seconds=ttl_seconds),
    ).insert()
    return raw


async def revoke_family(family_id: str) -> None:
    await RefreshToken.find(RefreshToken.family_id == family_id).update(
        {"$set": {"revoked": True}}
    )


async def rotate_refresh_token(raw: str) -> tuple[str, str]:
    token_hash = _hash(raw)
    # Atomic claim, same shape as ratelimit.consume's find_one_and_update: the
    # used:False->True flip and the read of who won it are ONE operation. A
    # read-row-then-save version lets N concurrent replays of a stolen token
    # all pass the "not used yet" check and all "succeed" — exactly what Ca E
    # reuse detection exists to prevent.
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
