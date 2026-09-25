"""Subscription state resolved to entitlements, read at request time.

Never cached in a JWT: a cancelled subscription must lose access
immediately, so entitlement is a fresh DB read on every gated request."""

from fastapi import Depends, Request

from server.errors import AppError
from server.loader import LoadedApp
from server.models import Entitlement, UserApp
from server.sdk import utc_now
from server.sdk.context import AppContext, get_app_context


async def resolve_entitlement(user_id: str) -> Entitlement:
    ent = await Entitlement.find_one(Entitlement.user_id == user_id)
    return ent or Entitlement(user_id=user_id)  # unpersisted free default


async def entitled_apps(registry, user_id: str) -> list[LoadedApp]:
    """Installed ∩ currently-entitled mini-apps for this user.

    The single source of "which apps are live for this user", shared by the chat
    turn (server/agent/api.py) and the notification composer (server/scheduler.py).
    A lapsed premium app disappears here, so its tools vanish from both surfaces
    at once. Returns LoadedApp (not tools) because both callers also need the app
    names for their prompt.
    """
    installed = {row.app_id for row in await UserApp.find(UserApp.user_id == user_id).to_list()}
    apps = [loaded for app_id, loaded in registry.apps.items() if app_id in installed]
    premium_ok = True
    if any(loaded.manifest.premium for loaded in apps):
        premium_ok = (await resolve_entitlement(user_id)).premium_active(utc_now())
    return [loaded for loaded in apps if premium_ok or not loaded.manifest.premium]


async def require_app_entitlement(manifest, user_id: str) -> None:
    """403 `premium_required` if the app is premium and the user is not
    entitled. A fresh DB read every call (never a cached/JWT flag), so a
    cancelled subscription loses access to a premium app immediately — not
    only at install time. `manifest` is any object with `.premium`/`.id`."""
    if manifest.premium:
        ent = await resolve_entitlement(user_id)
        if not ent.premium_active(utc_now()):
            raise AppError("premium_required", status_code=403, app_id=manifest.id)


def installed_context(app_id: str):
    """Dependency that admits only a user who has installed `app_id` and is
    currently entitled to it.

    Attached by `create_app` to every plugin router at mount time
    (`include_router(dependencies=[...])`), so the check is a property of the
    mount, not of each route: a plugin route that declares nothing at all is
    still gated, and one that declares `Depends(get_app_context)` for the user
    id gets the cached result of the same call rather than a second token
    verification. Deliberately not exported from `server.sdk` -- a plugin has
    no reason to reach for it and no way to opt out of it.
    """

    async def dep(request: Request, ctx: AppContext = Depends(get_app_context)) -> AppContext:
        installed = await UserApp.find_one(UserApp.user_id == ctx.user_id, UserApp.app_id == app_id)
        if installed is None:
            raise AppError("app_not_installed", status_code=403, app_id=app_id)
        # A premium app must re-check live entitlement on every call, not just
        # at install: a user who downgrades loses access at once, the install
        # row alone never keeps it. Fresh DB read (see require_app_entitlement).
        app = request.app.state.registry.apps.get(app_id)
        if app is not None:
            await require_app_entitlement(app.manifest, ctx.user_id)
        # Bind the plugin identity onto the per-request AppContext. FastAPI solves this
        # router-level dependency first and caches get_app_context per request, so the
        # route's own `Depends(get_app_context)` receives this same, now-bound, object --
        # so bound in place, past AppContext's frozen guard, not as a replace() copy.
        object.__setattr__(ctx, "app_id", app_id)
        return ctx

    return dep


def monthly_quota(premium: bool, settings) -> int:
    return settings.quota_premium_monthly if premium else settings.quota_free_monthly
