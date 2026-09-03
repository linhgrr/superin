"""One-time claim of an X-Device-Id user's data by a signed-in user (Ca F).

Idempotent by construction: the device-only User row is deleted at the end,
so a second sign-in from the same device finds no device user and does
nothing. After SP3, X-Device-Id is never an identity again."""

from server.models import User, UserApp


async def claim_device_data(device_id: str, user_id: str) -> None:
    device_user = await User.find_one(User.device_id == device_id, User.google_sub == None)  # noqa: E711
    if device_user is None or str(device_user.id) == user_id:
        return
    old = str(device_user.id)
    await UserApp.find(UserApp.user_id == old).update({"$set": {"user_id": user_id}})
    # ponytail: only UserApp is reassigned for MVP; plugin-owned collections
    # (todo.tasks, ...) still key on the old id. Migrate them here when a
    # plugin's device-era data must survive sign-in — YAGNI until one does.
    await device_user.delete()
