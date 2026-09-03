from server.auth.claim import claim_device_data
from server.models import User, UserApp


async def test_claim_moves_device_apps_to_user_once(core_db):
    device_user = User(device_id="dev-1")
    await device_user.insert()
    await UserApp(user_id=str(device_user.id), app_id="todo").insert()
    google_user = User(google_sub="g-1", email_normalized="a@b.com")
    await google_user.insert()

    await claim_device_data("dev-1", str(google_user.id))
    assert await UserApp.find(UserApp.user_id == str(google_user.id)).count() == 1
    # Device user is gone → a second claim is a no-op, not a double move.
    await claim_device_data("dev-1", str(google_user.id))
    assert await UserApp.find(UserApp.user_id == str(google_user.id)).count() == 1


async def test_claim_with_no_device_user_is_noop(core_db):
    google_user = User(google_sub="g-2", email_normalized="c@d.com")
    await google_user.insert()
    await claim_device_data("never-seen", str(google_user.id))  # must not raise
