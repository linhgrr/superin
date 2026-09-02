from server.models import User


async def test_user_roundtrip(client):
    user = User(device_id="dev-123")
    await user.insert()
    found = await User.find_one(User.device_id == "dev-123")
    assert found is not None
    assert found.device_id == "dev-123"
