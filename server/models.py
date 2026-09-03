from beanie import Document
from pymongo import IndexModel


class User(Document):
    device_id: str

    class Settings:
        name = "users"
        indexes = [IndexModel([("device_id", 1)], unique=True)]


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


CORE_DOCUMENTS = [User, UserApp, RateCounter]
