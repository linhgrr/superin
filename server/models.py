from datetime import UTC, datetime, timedelta

from beanie import Document, PydanticObjectId
from pydantic import Field
from pymongo import IndexModel

from server.sdk.datetime_utils import UtcMillis, as_utc, utc_now

# Defined in the sdk so a plugin's trash kind can name it (plugins import server.sdk only); a core document here.
from server.sdk.trash import TrashItem


def _utcnow() -> datetime:
    return datetime.now(UTC)


class User(Document):
    # device_id: the identity the app used before sign-in existed, now
    # optional. Kept only as the key for the one-time device-data claim
    # (server/auth/claim.py); never an identity source.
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
    expires_at: datetime

    class Settings:
        name = "rate_counters"
        indexes = [
            IndexModel([("user_id", 1), ("bucket", 1), ("window_key", 1)], unique=True),
            IndexModel([("expires_at", 1)], expireAfterSeconds=0),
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
            IndexModel([("expires_at", 1)], expireAfterSeconds=0),
        ]


class RefreshTokenFamily(Document):
    """Durable revocation state independent of individual token rows."""

    user_id: str
    family_id: str
    revoked: bool = False
    expires_at: datetime

    class Settings:
        name = "refresh_token_families"
        indexes = [
            IndexModel([("family_id", 1)], unique=True),
            IndexModel([("user_id", 1)]),
            IndexModel([("expires_at", 1)], expireAfterSeconds=0),
        ]


class AccountDeletion(Document):
    """Short-lived tombstone that rejects access tokens issued before deletion."""

    user_id: str
    expires_at: datetime

    class Settings:
        name = "account_deletions"
        indexes = [
            IndexModel([("user_id", 1)], unique=True),
            IndexModel([("expires_at", 1)], expireAfterSeconds=0),
        ]


# How long a deleted plugin document can still be put back by ScopedRepo.restore. The window
# lives here rather than in the TTL index, which expires each marker at its own expires_at, so
# changing it never needs a collMod.
RESTORE_WINDOW = timedelta(days=30)


class DeletedId(Document):
    """This user deleted this plugin document, so ScopedRepo.restore may re-create it under its
    own id. Ids only, never content: the document itself is erased at delete time.

    It exists so that restore never lets a caller choose an _id. _id is collection-global, so an
    unscoped "insert under this id" would confirm another user's ids (409 vs 200) and could
    squat ids that have not been minted yet.
    """

    user_id: str
    collection: str
    doc_id: PydanticObjectId
    expires_at: datetime

    class Settings:
        name = "deleted_ids"
        indexes = [
            IndexModel([("user_id", 1), ("collection", 1), ("doc_id", 1)]),
            IndexModel([("expires_at", 1)], expireAfterSeconds=0),
        ]


class PendingConfirm(Document):
    """A chat delete waiting for the user's yes (chat-ask spec §3.3), issued by sdk.confirm_gate.

    Ids and keys only, never content. Single use: claiming it sets used_at, and the TTL index drops it once expired.
    """

    user_id: str
    token: str
    conversation_id: str | None = None
    tool: str
    # The canonical JSON of what the tool would delete (confirm.canonical_key): a yes to one row never deletes another.
    key: str
    # The id of the user message whose turn issued it: a token is good only in the turn right after it.
    issued_turn: str | None = None
    expires_at: datetime
    used_at: datetime | None = None

    class Settings:
        name = "pending_confirms"
        indexes = [
            IndexModel([("token", 1)], unique=True),
            IndexModel([("expires_at", 1)], expireAfterSeconds=0),
        ]


# How long premium outlives a passed premium_until. Google renews at the expiry instant and the
# renewal's RTDN lands seconds later (prod, 2026-10-06: a Journal delete ~5 s after the old
# expiry got premium_required), so a strict compare locks a paying user out at every renewal.
# A lapse Play reported clears premium_until instead, so it gets no grace.
PREMIUM_GRACE = timedelta(hours=1)


class Entitlement(Document):
    user_id: str
    # Google's expiryTime, stored verbatim (UTC). Premium is derived from it, never
    # cached: a fresh read every gated request means a lapse needs no flag flip.
    premium_until: datetime | None = None
    # The Play purchase token, bound to this user under the unique index below so a
    # leaked token cannot grant premium to a second account.
    purchase_token: str | None = None
    updated_at: datetime = Field(default_factory=_utcnow)

    def premium_active(self, now: datetime) -> bool:
        # `as_utc`: Mongo strips the tz on read, same trap `server/auth/refresh.py`
        # guards against for RefreshToken.expires_at — a naive value straight out of
        # a fresh find_one() compared to an aware `now` would raise, not just misfire.
        return self.premium_until is not None and as_utc(self.premium_until) + PREMIUM_GRACE > now

    class Settings:
        name = "entitlements"
        # keep_nulls=False so many null-token free users do not collide on the
        # unique sparse index.
        keep_nulls = False
        indexes = [
            IndexModel([("user_id", 1)], unique=True),
            IndexModel([("purchase_token", 1)], unique=True, sparse=True),
        ]


class UserMemory(Document):
    user_id: str
    facts: list[str] = Field(default_factory=list)
    updated_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "user_memories"
        indexes = [IndexModel([("user_id", 1)], unique=True)]


class Device(Document):
    user_id: str
    fcm_token: str
    platform: str = "android"
    # Captured at register so a proactive push (which has no request) can be
    # composed in the user's language and clock. Null → English / UTC.
    locale: str | None = None
    timezone: str | None = None
    updated_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "devices"
        indexes = [
            IndexModel([("fcm_token", 1)], unique=True),
            # The scheduler's latest-device read (_user_locale_tz), once per scanned user.
            IndexModel([("user_id", 1), ("updated_at", -1)]),
        ]


class NotificationPref(Document):
    user_id: str
    app_id: str
    enabled: bool = True
    updated_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "notification_prefs"
        indexes = [IndexModel([("user_id", 1), ("app_id", 1)], unique=True)]


class NotifiedEvent(Document):
    user_id: str
    event_key: str
    created_at: UtcMillis = Field(default_factory=utc_now)
    expires_at: datetime = Field(default_factory=lambda: _utcnow() + timedelta(days=365))

    class Settings:
        name = "notified_events"
        indexes = [
            IndexModel([("user_id", 1), ("event_key", 1)], unique=True),
            IndexModel([("expires_at", 1)], expireAfterSeconds=0),
        ]


class ScheduledJob(Document):
    """One pending push at a known time (server/schedules.py).

    Platform-owned. A plugin reaches it only through `AppContext.schedule`, which binds
    `app_id` itself, so one plugin can never read or cancel another's rows.
    """

    user_id: str
    app_id: str
    key: str
    type: str
    params: dict[str, str] = Field(default_factory=dict)
    at: UtcMillis | None = None
    # Repeat.model_dump(mode="json"); kept as a dict so a Repeat field added later
    # never breaks reading older rows.
    repeat: dict | None = None
    deliver_late: bool = False
    next_fire_at: UtcMillis
    created_at: UtcMillis = Field(default_factory=utc_now)
    updated_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "scheduled_jobs"
        indexes = [
            IndexModel([("user_id", 1), ("app_id", 1), ("key", 1)], unique=True),
            IndexModel([("next_fire_at", 1)]),
        ]


CORE_DOCUMENTS = [
    User,
    UserApp,
    RateCounter,
    RefreshToken,
    RefreshTokenFamily,
    AccountDeletion,
    DeletedId,
    TrashItem,
    PendingConfirm,
    Entitlement,
    UserMemory,
    Device,
    NotificationPref,
    NotifiedEvent,
    ScheduledJob,
]
