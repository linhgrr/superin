from fastapi import APIRouter, Depends, Response
from pydantic import BaseModel

from server.models import Device
from server.sdk import AppContext, get_app_context, utc_now

router = APIRouter(prefix="/v1/devices")


class DeviceRegisterIn(BaseModel):
    fcm_token: str
    platform: str = "android"


class DeviceUnregisterIn(BaseModel):
    fcm_token: str


@router.post("", status_code=204)
async def register_device(body: DeviceRegisterIn, ctx: AppContext = Depends(get_app_context)) -> Response:
    device = await Device.find_one(Device.fcm_token == body.fcm_token)
    if device is None:
        await Device(
            user_id=ctx.user_id,
            fcm_token=body.fcm_token,
            platform=body.platform,
        ).insert()
    else:
        device.user_id = ctx.user_id
        device.platform = body.platform
        device.updated_at = utc_now()
        await device.save()
    return Response(status_code=204)


@router.post("/unregister", status_code=204)
async def unregister_device(body: DeviceUnregisterIn, ctx: AppContext = Depends(get_app_context)) -> Response:
    await Device.find(
        Device.fcm_token == body.fcm_token,
        Device.user_id == ctx.user_id,
    ).delete()
    return Response(status_code=204)
