"""One-time claim of an X-Device-Id user's data by a signed-in user.

Bridges the pre-auth era: a device that used the app before sign-in existed
still owns rows keyed by a device-only User. Idempotent by construction --
that row is deleted at the end, so a second sign-in from the same device
finds no device user and does nothing. X-Device-Id is never an identity."""

from server.models import User, UserApp


async def claim_device_data(device_id: str, user_id: str) -> None:
    device_user = await User.find_one(User.device_id == device_id, User.google_sub == None)  # noqa: E711
    if device_user is None or str(device_user.id) == user_id:
        return
    old = str(device_user.id)
    owned = {ua.app_id for ua in await UserApp.find(UserApp.user_id == user_id).to_list()}
    for ua in await UserApp.find(UserApp.user_id == old).to_list():
        if ua.app_id in owned:
            # Target already has this app — reassigning would collide on the
            # unique (user_id, app_id) index. Drop the device's duplicate;
            # the app was already claimed by this user through some other path.
            await ua.delete()
        else:
            ua.user_id = user_id
            await ua.save()
    # ponytail: only UserApp is reassigned; plugin-owned collections (todo.tasks,
    # ...) still key on the old id. The traversal to fix that now exists --
    # `server/account.py` walks every user-owned Document off
    # `app.state.extra_documents` -- so this becomes a loop over the same list
    # doing `$set: {user_id}` instead of a delete. Still YAGNI: X-Device-Id stopped
    # being an identity before launch, so nobody has device-era plugin data. The
    # reason it is not free is the collision UserApp needed handling for above --
    # a reassign can violate a unique index the delete never touches.
    await device_user.delete()
