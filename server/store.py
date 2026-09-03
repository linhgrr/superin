from fastapi import APIRouter, Depends, Request, Response
from pydantic import BaseModel
from pymongo.errors import DuplicateKeyError

from server.entitlements import resolve_entitlement
from server.errors import AppError
from server.models import UserApp
from server.sdk import AppContext, get_app_context

router = APIRouter(prefix="/v1/store")


class StoreAppOut(BaseModel):
    id: str
    name: str
    description: str
    icon: str
    premium: bool
    installed: bool


def _registry(request: Request):
    return request.app.state.registry


@router.get("/apps", response_model=list[StoreAppOut])
async def catalog(
    request: Request, ctx: AppContext = Depends(get_app_context)
) -> list[StoreAppOut]:
    registry = _registry(request)
    installed = {
        ua.app_id
        for ua in await UserApp.find(UserApp.user_id == ctx.user_id).to_list()
    }
    return [
        StoreAppOut(
            id=a.manifest.id,
            name=a.manifest.name,
            description=a.manifest.description,
            icon=a.manifest.icon,
            premium=a.manifest.premium,
            installed=a.manifest.id in installed,
        )
        for a in registry.apps.values()
    ]


@router.post("/apps/{app_id}/install", status_code=204)
async def install(
    app_id: str, request: Request, ctx: AppContext = Depends(get_app_context)
) -> Response:
    if app_id not in _registry(request).apps:
        raise AppError("unknown_app", status_code=404)
    manifest = _registry(request).apps[app_id].manifest
    if manifest.premium:
        ent = await resolve_entitlement(ctx.user_id)
        if not ent.premium_apps:
            raise AppError("premium_required", status_code=403, app_id=app_id)
    try:
        await UserApp(user_id=ctx.user_id, app_id=app_id).insert()
    except DuplicateKeyError:
        pass
    return Response(status_code=204)


@router.delete("/apps/{app_id}/install", status_code=204)
async def uninstall(
    app_id: str, ctx: AppContext = Depends(get_app_context)
) -> Response:
    await UserApp.find(
        UserApp.user_id == ctx.user_id, UserApp.app_id == app_id
    ).delete()
    return Response(status_code=204)
