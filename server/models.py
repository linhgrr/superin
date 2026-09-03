from datetime import datetime, timezone

from beanie import Document
from pydantic import Field
from pymongo import IndexModel


def _utcnow() -> datetime:
    return datetime.now(timezone.utc)


class User(Document):
    # device_id: provisional SP1 identity, now optional. Kept only as the key
    # for the one-time device-data claim (SP3 Ca F); never an identity source.
    device_id: str | None = None
    google_sub: str | None = None
    email_normalized: str | None = None
    email_original: str | None = None
    created_at: datetime = Field(default_factory=_utcnow)
    updated_at: datetime = Field(default_factory=_utcnow)

    class Settings:
        name = "users"
        # MongoDB's sparse index only excludes documents where the field is
        # *missing*, not ones where it's explicitly null — and Beanie writes
        # every field, null or not, by default. With two identity paths
        # (device_id-only, google_sub-only) each leaving the other field
        # unset, keep_nulls=False is what actually makes both unique-sparse
        # indexes behave sparsely instead of colliding on a shared null.
        keep_nulls = False
        indexes = [
            IndexModel([("device_id", 1)], unique=True, sparse=True),
            IndexModel([("google_sub", 1)], unique=True, sparse=True),
        ]


class UserApp(Document):
    user_id: str
    app_id: str

    class Settings:
        name = "user_apps"
        indexes = [IndexModel([("user_id", 1), ("app_id", 1)], unique=True)]


class RateCounter(Document):
    """One counter per (user, bucket, window).

    `window_key` is a derived string rather than a timestamp so the whole
    check-and-increment is a single atomic upsert on a unique key: a new
    window is simply a different document.
    """

    user_id: str
    bucket: str
    window_key: str
    used: int = 0

    class Settings:
        name = "rate_counters"
        indexes = [
            IndexModel(
                [("user_id", 1), ("bucket", 1), ("window_key", 1)], unique=True
            ),
        ]


class RefreshToken(Document):
    user_id: str
    family_id: str
    token_hash: str
    used: bool = False
    revoked: bool = False
    expires_at: datetime
    created_at: datetime = Field(default_factory=_utcnow)

    class Settings:
        name = "refresh_tokens"
        indexes = [
            IndexModel([("token_hash", 1)], unique=True),
            IndexModel([("family_id", 1)]),
        ]


class Entitlement(Document):
    user_id: str
    ai_quota_tier: str = "free"
    premium_apps: bool = False
    updated_at: datetime = Field(default_factory=_utcnow)

    class Settings:
        name = "entitlements"
        indexes = [IndexModel([("user_id", 1)], unique=True)]


CORE_DOCUMENTS = [User, UserApp, RateCounter, RefreshToken, Entitlement]
