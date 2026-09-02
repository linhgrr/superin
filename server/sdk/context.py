from dataclasses import dataclass

from fastapi import Depends, Header, HTTPException

from server.models import User, UserApp


@dataclass
class AppContext:
    user_id: str


async def get_app_context(x_device_id: str = Header(default="")) -> AppContext:
    if not x_device_id:
        raise HTTPException(status_code=401, detail={"code": "missing_device_id"})
    user = await User.find_one(User.device_id == x_device_id)
    if user is None:
        user = User(device_id=x_device_id)
        await user.insert()
    return AppContext(user_id=str(user.id))


def installed_context(app_id: str):
    async def dep(ctx: AppContext = Depends(get_app_context)) -> AppContext:
        installed = await UserApp.find_one(
            UserApp.user_id == ctx.user_id, UserApp.app_id == app_id
        )
        if installed is None:
            raise HTTPException(
                status_code=403,
                detail={"code": "app_not_installed", "app_id": app_id},
            )
        return ctx

    return dep
