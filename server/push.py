from __future__ import annotations

from typing import Any, Protocol

from google.auth.transport.requests import AuthorizedSession
from google.oauth2.service_account import Credentials
from starlette.concurrency import run_in_threadpool

from server.logging_config import get_logger
from server.models import Device

logger = get_logger(__name__)

_MESSAGING_SCOPE = "https://www.googleapis.com/auth/firebase.messaging"
_SEND_URL = "https://fcm.googleapis.com/v1/projects/{project_id}/messages:send"
_DEAD_TOKEN_CODES = {"NOT_FOUND", "UNREGISTERED"}
# Web Push (the iPhone Home Screen app, reached through FCM): every push is time-bound -- a task
# coming due, a reminder, a composed nudge -- so one still undelivered after a day is noise.
_WEB_TTL_SECONDS = "86400"


class PushSender(Protocol):
    async def send_to_user(
        self,
        user_id: str,
        title: str,
        body: str,
        data: dict[str, str] | None = None,
    ) -> None: ...

    async def send_data_to_user(self, user_id: str, data: dict[str, str], *, high_priority: bool = False) -> None: ...


class NoopPush:
    async def send_to_user(
        self,
        user_id: str,
        title: str,
        body: str,
        data: dict[str, str] | None = None,
    ) -> None:
        return None

    async def send_data_to_user(self, user_id: str, data: dict[str, str], *, high_priority: bool = False) -> None:
        return None


class _Response(Protocol):
    status_code: int
    text: str

    def json(self) -> Any: ...


class _Session(Protocol):
    def post(self, url: str, *, json: dict[str, Any]) -> _Response: ...


class FcmPush:
    def __init__(self, project_id: str, session: _Session) -> None:
        self._project_id = project_id
        self._session = session

    @classmethod
    def from_service_account_file(cls, path: str) -> FcmPush:
        credentials = Credentials.from_service_account_file(
            path,
            scopes=[_MESSAGING_SCOPE],
        )
        if not credentials.project_id:
            raise ValueError("Firebase service account has no project_id")
        return cls(credentials.project_id, AuthorizedSession(credentials))

    async def send_to_user(
        self,
        user_id: str,
        title: str,
        body: str,
        data: dict[str, str] | None = None,
    ) -> None:
        await self._send_payload(
            user_id,
            {
                "notification": {"title": title, "body": body},
                "data": {str(key): str(value) for key, value in (data or {}).items()},
            },
        )

    async def send_data_to_user(self, user_id: str, data: dict[str, str], *, high_priority: bool = False) -> None:
        payload: dict[str, Any] = {"data": {str(key): str(value) for key, value in data.items()}}
        if high_priority:
            # Time-based pushes (server/schedules.py): Doze batches normal-priority data
            # messages, and a reminder that lands late has failed.
            payload["android"] = {"priority": "high"}
        await self._send_payload(user_id, payload, high_priority=high_priority)

    async def _send_payload(self, user_id: str, payload: dict[str, Any], *, high_priority: bool = False) -> None:
        try:
            devices = await Device.find(Device.user_id == user_id).to_list()
        except Exception:
            logger.exception("push_device_lookup_failed", user_id=user_id)
            return

        url = _SEND_URL.format(project_id=self._project_id)
        # Web Push's own delivery headers, the web's counterpart of Android's priority. Only a web
        # token gets them, so an Android message stays exactly what it was.
        webpush = {"headers": {"Urgency": "high" if high_priority else "normal", "TTL": _WEB_TTL_SECONDS}}

        # ponytail: sequential sync-in-threadpool is fine for low notification volume;
        # batch or async HTTP if volume grows.
        for device in devices:
            message: dict[str, Any] = {"token": device.fcm_token, **payload}
            if device.platform == "web":
                message["webpush"] = webpush
            try:
                response = await run_in_threadpool(self._session.post, url, json={"message": message})
                if response.status_code == 404 or _has_dead_token_error(response):
                    await device.delete()
                elif response.status_code >= 400:
                    logger.warning(
                        "push_send_rejected",
                        user_id=user_id,
                        status_code=response.status_code,
                    )
            except Exception:
                logger.exception("push_send_failed", user_id=user_id)


def _has_dead_token_error(response: _Response) -> bool:
    if response.status_code < 400:
        return False
    payload = response.json()
    if not isinstance(payload, dict):
        return False
    error = payload.get("error")
    if not isinstance(error, dict):
        return False

    codes = {error.get("status")}
    details = error.get("details", [])
    if isinstance(details, list):
        codes.update(detail.get("errorCode") for detail in details if isinstance(detail, dict))
    return bool(codes & _DEAD_TOKEN_CODES)
