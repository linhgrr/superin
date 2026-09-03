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


async def test_claim_drops_device_apps_the_user_already_owns(core_db):
    device_user = User(device_id="dev-3")
    await device_user.insert()
    await UserApp(user_id=str(device_user.id), app_id="todo").insert()
    await UserApp(user_id=str(device_user.id), app_id="notes").insert()
    google_user = User(google_sub="g-3", email_normalized="e@f.com")
    await google_user.insert()
    await UserApp(user_id=str(google_user.id), app_id="todo").insert()

    await claim_device_data("dev-3", str(google_user.id))  # must not raise DuplicateKeyError

    apps = await UserApp.find(UserApp.user_id == str(google_user.id)).to_list()
    assert len(apps) == 2  # no duplicate "todo" row
    assert {ua.app_id for ua in apps} == {"todo", "notes"}
    assert await User.find_one(User.id == device_user.id) is None

    # Idempotent: a second claim finds no device user and does nothing further.
    await claim_device_data("dev-3", str(google_user.id))
    apps_again = await UserApp.find(UserApp.user_id == str(google_user.id)).to_list()
    assert {ua.app_id for ua in apps_again} == {"todo", "notes"}
