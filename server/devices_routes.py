from fastapi import APIRouter, Depends, Response
from pydantic import BaseModel, field_validator
from pymongo import ReturnDocument

from server.account_state import ensure_account_active
from server.errors import AppError
from server.models import Device
from server.sdk import AppContext, get_app_context, utc_now
from server.sdk.datetime_utils import known_timezone_or_none

router = APIRouter(prefix="/v1/devices")


class DeviceRegisterIn(BaseModel):
    fcm_token: str
    platform: str = "android"
    locale: str | None = None
    timezone: str | None = None

    @field_validator("timezone")
    @classmethod
    def _tz(cls, value: str | None) -> str | None:
        return known_timezone_or_none(value)


class DeviceUnregisterIn(BaseModel):
    fcm_token: str


@router.post("", status_code=204)
async def register_device(body: DeviceRegisterIn, ctx: AppContext = Depends(get_app_context)) -> Response:
    collection = Device.get_motor_collection()
    await collection.find_one_and_update(
        {"fcm_token": body.fcm_token},
        {
            "$set": {
                "user_id": ctx.user_id,
                "platform": body.platform,
                "locale": body.locale,
                "timezone": body.timezone,
                "updated_at": utc_now(),
            },
            "$setOnInsert": {"fcm_token": body.fcm_token},
        },
        upsert=True,
        return_document=ReturnDocument.AFTER,
    )
    try:
        await ensure_account_active(ctx.user_id)
    except AppError:
        await collection.delete_one({"fcm_token": body.fcm_token, "user_id": ctx.user_id})
        raise
    return Response(status_code=204)


@router.post("/unregister", status_code=204)
async def unregister_device(body: DeviceUnregisterIn, ctx: AppContext = Depends(get_app_context)) -> Response:
    await Device.find(
        Device.fcm_token == body.fcm_token,
        Device.user_id == ctx.user_id,
    ).delete()
    return Response(status_code=204)
