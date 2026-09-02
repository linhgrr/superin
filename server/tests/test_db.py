import pytest
from pymongo.errors import DuplicateKeyError

from server.models import User, UserApp


async def test_user_roundtrip(client):
    user = User(device_id="dev-123")
    await user.insert()
    found = await User.find_one(User.device_id == "dev-123")
    assert found is not None
    assert found.device_id == "dev-123"


async def test_user_device_id_unique(client):
    await User(device_id="dev-dup").insert()
    with pytest.raises(DuplicateKeyError):
        await User(device_id="dev-dup").insert()


async def test_user_app_pair_unique(client):
    await UserApp(user_id="user-1", app_id="app-1").insert()
    with pytest.raises(DuplicateKeyError):
        await UserApp(user_id="user-1", app_id="app-1").insert()


async def test_user_app_same_user_different_app_allowed(client):
    await UserApp(user_id="user-1", app_id="app-1").insert()
    await UserApp(user_id="user-1", app_id="app-2").insert()
