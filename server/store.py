from fastapi import APIRouter, Depends, Request, Response
from pydantic import BaseModel, Field
from pymongo.errors import DuplicateKeyError

from server.entitlements import require_app_entitlement, resolve_entitlement
from server.errors import AppError
from server.models import UserApp
from server.sdk import AppContext, get_app_context, utc_now

router = APIRouter(prefix="/v1/store")


class StoreAppOut(BaseModel):
    """One row of the store catalogue.

    No `description`: it is a sentence, so it has a language, and the backend does
    not know the caller's -- the backend emits codes and data, the client renders
    prose. Each plugin ships its own description as a string
    resource and exposes it through `AppEntry.descriptionRes`; the client joins the
    two on `id`. `name` stays because a product name is not prose.
    """

    id: str
    name: str
    icon: str
    premium: bool
    installed: bool
    # The app posts pushes (manifest); the client keys its notification status and permission ask on it.
    notifications: bool = False
    entitled: bool = Field(
        default=False,
        description="Whether this installed app is currently usable by the caller",
    )


def _registry(request: Request):
    return request.app.state.registry


@router.get("/apps", response_model=list[StoreAppOut])
async def catalog(request: Request, ctx: AppContext = Depends(get_app_context)) -> list[StoreAppOut]:
    registry = _registry(request)
    installed = {ua.app_id for ua in await UserApp.find(UserApp.user_id == ctx.user_id).to_list()}
    premium_active = True
    if any(app.manifest.premium and app.manifest.id in installed for app in registry.apps.values()):
        premium_active = (await resolve_entitlement(ctx.user_id, request.app.state)).premium_active(utc_now())
    return [
        StoreAppOut(
            id=a.manifest.id,
            name=a.manifest.name,
            icon=a.manifest.icon,
            premium=a.manifest.premium,
            installed=a.manifest.id in installed,
            notifications=a.manifest.notifications,
            entitled=a.manifest.id in installed and (not a.manifest.premium or premium_active),
        )
        for a in registry.apps.values()
    ]


async def add_install(user_id: str, app_id: str) -> bool:
    """The install row, idempotently; True when this call wrote it.

    The unique (user_id, app_id) index makes a double tap, a retried request, or the agent's apps.install racing a
    tap a no-op rather than a second row. Entitlement is the caller's check.
    """
    try:
        await UserApp(user_id=user_id, app_id=app_id).insert()
    except DuplicateKeyError:
        return False
    return True


@router.post("/apps/{app_id}/install", status_code=204)
async def install(app_id: str, request: Request, ctx: AppContext = Depends(get_app_context)) -> Response:
    if app_id not in _registry(request).apps:
        raise AppError("unknown_app", status_code=404)
    manifest = _registry(request).apps[app_id].manifest
    await require_app_entitlement(manifest, ctx.user_id, request.app.state)
    await add_install(ctx.user_id, app_id)
    return Response(status_code=204)


@router.delete("/apps/{app_id}/install", status_code=204)
async def uninstall(app_id: str, ctx: AppContext = Depends(get_app_context)) -> Response:
    await UserApp.find(UserApp.user_id == ctx.user_id, UserApp.app_id == app_id).delete()
    return Response(status_code=204)
