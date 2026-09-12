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


def _trigger_app_ids(request: Request) -> set[str]:
    # Only apps that declare triggers can ever send a proactive notification, so
    # a toggle for any other app would control nothing. The registry knows which.
    return {app_id for app_id, loaded in request.app.state.registry.apps.items() if loaded.triggers}


@router.get("/prefs", response_model=NotificationPrefsOut)
async def get_prefs(request: Request, ctx: AppContext = Depends(get_app_context)) -> NotificationPrefsOut:
    trigger_apps = _trigger_app_ids(request)
    installed = {ua.app_id for ua in await UserApp.find(UserApp.user_id == ctx.user_id).to_list()}
    shown = sorted(trigger_apps & installed)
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
    if app_id not in _trigger_app_ids(request):
        raise AppError("unknown_app", status_code=404)
    pref = await NotificationPref.find_one(
        NotificationPref.user_id == ctx.user_id,
        NotificationPref.app_id == app_id,
    )
    if pref is None:
        try:
            await NotificationPref(user_id=ctx.user_id, app_id=app_id, enabled=body.enabled).insert()
            return Response(status_code=204)
        except DuplicateKeyError:
            # Lost the insert race to a concurrent PUT of the same (user, app); fall through to update.
            pref = await NotificationPref.find_one(
                NotificationPref.user_id == ctx.user_id,
                NotificationPref.app_id == app_id,
            )
    pref.enabled = body.enabled
    pref.updated_at = utc_now()
    await pref.save()
    return Response(status_code=204)
