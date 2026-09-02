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


CORE_DOCUMENTS = [User, UserApp]
