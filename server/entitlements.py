"""Subscription state resolved to entitlements, read at request time.

Never cached in a JWT: a subscription Play revokes must lose access
immediately, so entitlement is a fresh DB read on every gated request. A natural
expiry is the one exception, holding PREMIUM_GRACE for the renewal's RTDN to land."""

from dataclasses import dataclass

from fastapi import Depends, Request

from server import ratelimit
from server.billing import apply_purchase, lapse
from server.errors import AppError
from server.loader import LoadedApp
from server.logging_config import get_logger
from server.models import Entitlement, UserApp
from server.sdk import utc_now
from server.sdk.context import AppContext, get_app_context

logger = get_logger(__name__)


async def resolve_entitlement(user_id: str, state) -> Entitlement:
    """The caller's entitlement; `state` is `app.state`, for its Play verifier and settings.

    A bound token whose premium_until has outrun even PREMIUM_GRACE means the RTDN that
    would have moved it never landed, so Play is asked here instead, once a minute at most.
    """
    ent = await Entitlement.find_one(Entitlement.user_id == user_id)
    if ent is None:
        return Entitlement(user_id=user_id)  # unpersisted free default
    if (
        ent.premium_until is not None
        and ent.purchase_token is not None
        and not ent.premium_active(utc_now())
        and state.play_verifier is not None
        and await ratelimit.try_consume(user_id, "entitlement_reverify", 1, 60)
    ):
        try:
            return await apply_purchase(
                user_id=user_id,
                purchase_token=ent.purchase_token,
                verifier=state.play_verifier,
                settings=state.settings,
            )
        except AppError as exc:
            if exc.status_code == 402:
                await lapse(ent)  # Play says it is over: a cleared premium_until is never asked again
            else:
                logger.warning("entitlement_reverify_failed", code=exc.code)
        except Exception:
            # Best effort: Play unreachable must leave the old answer, not fail the gated request.
            logger.exception("entitlement_reverify_failed")
    return ent


@dataclass(frozen=True)
class AppAccess:
    """One read of a user's installs and, when it matters, their plan (install-upsell spec §2.1)."""

    installed: frozenset[str]
    # False both on the free plan and when the plan was not read (no `plan_for_all` and no premium app installed),
    # so a caller that needs the plan must pass `plan_for_all=True`.
    premium_active: bool

    def usable(self, manifest) -> bool:
        return manifest.id in self.installed and (not manifest.premium or self.premium_active)


async def app_access(state, user_id: str, *, plan_for_all: bool = False) -> AppAccess:
    """The plan is read only when a premium app is in question: an installed one (the scheduler's case), or with
    `plan_for_all` any registered one (chat, which offers them)."""
    installed = frozenset(row.app_id for row in await UserApp.find(UserApp.user_id == user_id).to_list())
    needs_plan = any(
        loaded.manifest.premium and (plan_for_all or app_id in installed)
        for app_id, loaded in state.registry.apps.items()
    )
    premium_active = needs_plan and (await resolve_entitlement(user_id, state)).premium_active(utc_now())
    return AppAccess(installed, premium_active)


async def entitled_apps(state, user_id: str, access: AppAccess | None = None) -> list[LoadedApp]:
    """Installed ∩ currently-entitled mini-apps for this user.

    The single source of "which apps are live for this user", shared by the chat
    turn (server/agent/api.py) and the notification composer (server/scheduler.py).
    A lapsed premium app disappears here, so its tools vanish from both surfaces
    at once. Returns LoadedApp (not tools) because both callers also need the app
    names for their prompt. A caller that already holds an `AppAccess` passes it to skip the reads.
    """
    access = access or await app_access(state, user_id)
    return [loaded for loaded in state.registry.apps.values() if access.usable(loaded.manifest)]


async def require_app_entitlement(manifest, user_id: str, state) -> None:
    """403 `premium_required` if the app is premium and the user is not
    entitled. A fresh DB read every call (never a cached/JWT flag), so a
    cancelled subscription loses access to a premium app immediately — not
    only at install time. `manifest` is any object with `.premium`/`.id`."""
    if manifest.premium:
        ent = await resolve_entitlement(user_id, state)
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
            await require_app_entitlement(app.manifest, ctx.user_id, request.app.state)
        # Bind the plugin identity onto the per-request AppContext. FastAPI caches
        # get_app_context per request, so the route's own `Depends(get_app_context)` is this
        # same object -- hence bound in place, past AppContext's frozen guard, not as a
        # replace() copy the route would never see.
        object.__setattr__(ctx, "app_id", app_id)
        return ctx

    return dep


def monthly_quota(premium: bool, settings) -> int:
    return settings.quota_premium_monthly if premium else settings.quota_free_monthly
