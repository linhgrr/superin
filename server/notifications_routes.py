from fastapi import APIRouter, Depends, Request, Response
from pydantic import BaseModel
from pymongo.errors import DuplicateKeyError

from server.errors import AppError
from server.models import NotificationPref, UserApp
from server.notifications import proactive_enabled
from server.sdk import AppContext, get_app_context, utc_now

router = APIRouter(prefix="/v1/notifications")


class NotificationPrefOut(BaseModel):
    app_id: str
    enabled: bool


class NotificationPrefsOut(BaseModel):
    prefs: list[NotificationPrefOut]


class NotificationPrefIn(BaseModel):
    enabled: bool


def _notifying_app_ids(request: Request) -> set[str]:
    # An app says in its manifest whether it can notify (by trigger or by schedule), and
    # only those get a toggle: a switch for any other app would control nothing.
    return {app_id for app_id, loaded in request.app.state.registry.apps.items() if loaded.manifest.notifications}


@router.get("/prefs", response_model=NotificationPrefsOut)
async def get_prefs(request: Request, ctx: AppContext = Depends(get_app_context)) -> NotificationPrefsOut:
    notifying_apps = _notifying_app_ids(request)
    installed = {ua.app_id for ua in await UserApp.find(UserApp.user_id == ctx.user_id).to_list()}
    shown = sorted(notifying_apps & installed)
    return NotificationPrefsOut(
        prefs=[
            NotificationPrefOut(app_id=app_id, enabled=await proactive_enabled(ctx.user_id, app_id)) for app_id in shown
        ],
    )


@router.put("/prefs/{app_id}", status_code=204)
async def set_pref(
    app_id: str,
    body: NotificationPrefIn,
    request: Request,
    ctx: AppContext = Depends(get_app_context),
) -> Response:
    if app_id not in _notifying_app_ids(request):
        raise AppError("unknown_app", status_code=404)
    repo = ctx.repo(NotificationPref)
    pref = await repo.find_one(NotificationPref.app_id == app_id)
    if pref is None:
        try:
            await repo.insert(app_id=app_id, enabled=body.enabled)
            return Response(status_code=204)
        except DuplicateKeyError:
            # Lost the insert race to a concurrent PUT of the same (user, app); fall through to update.
            pref = await repo.find_one(NotificationPref.app_id == app_id)
    if (
        pref is None
        or await repo.update(
            str(pref.id),
            {"enabled": body.enabled, "updated_at": utc_now()},
        )
        is None
    ):
        raise AppError("unknown_app", status_code=404)
    return Response(status_code=204)
