"""Rotating, reuse-detecting refresh tokens (spec §5 Ca E).

The raw token is opaque high-entropy; only its SHA-256 hash is stored, so a
DB leak cannot be replayed. Every use rotates: the old row is marked used and
a new one issued in the same family. If an already-used token is presented
again it is treated as theft — the whole family is revoked."""

import hashlib
import secrets
from datetime import timedelta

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
    row = await RefreshToken.find_one(RefreshToken.token_hash == _hash(raw))
    # BSON strips tzinfo on read (see server.sdk.datetime_utils), so row.expires_at
    # comes back naive while _utcnow() is aware; as_utc reattaches UTC before compare.
    if row is None or row.revoked or as_utc(row.expires_at) < _utcnow():
        raise AppError("invalid_token", status_code=401)
    if row.used:
        # Reuse of a rotated token: treat as stolen, kill the family.
        await revoke_family(row.family_id)
        raise AppError("token_reuse_detected", status_code=401)
    row.used = True
    await row.save()
    new_raw = await issue_refresh_token(
        row.user_id,
        ttl_seconds=int((row.expires_at - row.created_at).total_seconds()),
        family_id=row.family_id,
    )
    return row.user_id, new_raw
