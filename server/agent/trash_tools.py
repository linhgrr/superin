"""Platform tools over the trash (trash spec §3): trash.list and trash.restore.

Built per request in `api.chat` for the user's live apps only: a lapsed Premium app's items are neither listed nor
restored. dispatch binds ctx.app_id to "trash" (the tool's prefix); a restore runs the item's kind as its own app.
"""

from collections.abc import Mapping
from dataclasses import replace
from typing import Annotated
from zoneinfo import ZoneInfo

from beanie.operators import In
from pydantic import Field

from server.errors import AppError
from server.logging_config import get_logger
from server.sdk import NEWEST_CANDIDATES, AppContext, TrashItem, TrashKind, as_utc, not_found, tool, utc_now
from server.sdk import trash as trash_registry
from server.sdk.datetime_utils import known_timezone_or_none
from server.sdk.tools import ToolDef

logger = get_logger(__name__)

LIST_TOOL = "trash.list"
RESTORE_TOOL = "trash.restore"
# A row's name is a label, not the item: a long note title is cut here (trash spec §3).
NAME_CHARS = 60
# One restore call takes at most as many ids as trash.list shows.
TrashIds = Annotated[list[str], Field(min_length=1, max_length=NEWEST_CANDIDATES)]

_LIST = (
    "List what the user deleted in their apps in the last 30 days, newest first, at most 20 rows. Use it when the"
    " user wants back something they deleted ('khoi phuc', 'lay lai', 'undo', 'nham roi') and this conversation has"
    " not shown you its id. app_id (optional) keeps one app's items, e.g. expenses or habits. Returns items, each with"
    " id (the item's own id, the one trash.restore takes), app, kind, name and deleted_at (YYYY-MM-DD HH:MM on the"
    " user's clock), and total, how many items the trash holds. Empty items means there is nothing to restore: say"
    " so, and never add a new item instead. A wrong app_id answers not_found with candidates. Items stay 30 days,"
    " then are gone for good."
)
_RESTORE = (
    "Put back items the user deleted, each under its old id, so ids you saw before work again. item_ids are 1-20 ids"
    " from trash.list, or the id a delete returned earlier in this conversation. Restore only what the user asked"
    " for. Returns restored, each with id, app, kind and name plus any note its app adds (tell the user what did not"
    " come back as it was); failed, each with id and its app's error (and hint), for an item its app refused, such as"
    " a limit or a time that has passed: tell the user why; and not_found for ids not in the trash, with those ids"
    " and candidates (the newest trash rows): pick the right one and call again, or ask. When nothing came back the"
    " whole result is an error: not_found with ids and candidates, or the first refusal with failed."
)


def _name(kind: TrashKind, item: TrashItem) -> str:
    try:
        name = kind.name(item.snapshot)
    except Exception:
        # A snapshot the kind cannot read (an older shape) still lists, under its kind.
        logger.exception("trash_name_failed", app_id=item.app_id, kind=kind.kind)
        name = ""
    return str(name or kind.kind)[:NAME_CHARS]


def _clock(ctx: AppContext, when) -> str:
    """deleted_at on the user's clock (trash spec §3); UTC, said so, when the turn has no zone."""
    zone = known_timezone_or_none(ctx.timezone)
    if zone is None:
        return as_utc(when).strftime("%Y-%m-%d %H:%M") + " UTC"
    return as_utc(when).astimezone(ZoneInfo(zone)).strftime("%Y-%m-%d %H:%M")


def _clauses(ctx: AppContext, collections: list[str]) -> list:
    # The TTL monitor runs about once a minute: an expired row is gone already, whatever Mongo still holds.
    return [TrashItem.user_id == ctx.user_id, In(TrashItem.collection, collections), TrashItem.expires_at > utc_now()]


def trash_tools(apps: Mapping[str, str]) -> list[ToolDef]:
    """trash.list and trash.restore over these live apps (id -> name); [] when none of them has a trash kind."""
    kinds = trash_registry.kinds_for(apps)
    if not kinds:
        return []
    with_trash = {app_id: name for app_id, name in apps.items() if any(owner == app_id for owner, _ in kinds.values())}

    def row(ctx: AppContext, item: TrashItem) -> dict:
        kind = kinds[item.collection][1]
        return {
            "id": item.item_id,
            "app": item.app_id,
            "kind": kind.kind,
            "name": _name(kind, item),
            "deleted_at": _clock(ctx, item.deleted_at),
        }

    async def newest(ctx: AppContext, app_id: str | None = None) -> tuple[list[dict], int]:
        collections = [c for c, (owner, _) in kinds.items() if app_id is None or owner == app_id]
        clauses = _clauses(ctx, collections)
        total = await TrashItem.find(*clauses).count()
        items = await TrashItem.find(*clauses).sort("-deleted_at", "-_id").limit(NEWEST_CANDIDATES).to_list()
        return [row(ctx, item) for item in items], total

    @tool(LIST_TOOL, _LIST, read_only=True)
    async def trash_list(ctx: AppContext, app_id: str | None = None) -> dict:
        if app_id is not None and app_id not in with_trash:
            return not_found("app", [{"id": a, "name": n} for a, n in with_trash.items()])
        rows, total = await newest(ctx, app_id)
        return {"items": rows, "total": total}

    async def restore_one(ctx: AppContext, item: TrashItem) -> dict:
        kind = kinds[item.collection][1]
        try:
            # As the item's own app, not "trash": its schedule calls and confirm keys are that app's.
            out = await kind.restore(replace(ctx, app_id=item.app_id), item)
        except AppError as exc:
            # A refusal app code raises on its REST path (a cap, an ended schedule): tools never raise.
            return {"error": exc.code}
        except Exception:
            logger.exception("trash_restore_failed", app_id=item.app_id, kind=kind.kind)
            return {"error": "restore_failed"}
        if not isinstance(out, dict):
            logger.error("trash_restore_bad_result", app_id=item.app_id, kind=kind.kind)
            return {"error": "restore_failed"}
        if "error" not in out:
            # The kind's own restore already took it out (trash spec §2); this makes sure a restored item never lists.
            await TrashItem.get_motor_collection().delete_one({"_id": item.id})
        return out

    @tool(RESTORE_TOOL, _RESTORE)
    async def trash_restore(ctx: AppContext, item_ids: TrashIds) -> dict:
        collections = list(kinds)
        restored: list[dict] = []
        failed: list[dict] = []
        missing: list[str] = []
        first_error: str | None = None
        # Two spellings of one id are one item.
        for item_id in dict.fromkeys(item_ids):
            item = (
                await TrashItem.find(*_clauses(ctx, collections), TrashItem.item_id == item_id)
                .sort("-deleted_at")
                .first_or_none()
            )
            if item is None:
                missing.append(item_id)
                first_error = first_error or "not_found"
                continue
            out = await restore_one(ctx, item)
            if "error" in out:
                failed.append({"id": item_id, **out})
                first_error = first_error or str(out["error"])
                continue
            notes = {k: v for k, v in out.items() if k not in ("id", "name")}
            kind = kinds[item.collection][1]
            name = str(out.get("name") or _name(kind, item))[:NAME_CHARS]
            restored.append({"id": item_id, "app": item.app_id, "kind": kind.kind, "name": name, **notes})

        miss: dict = {}
        if missing:
            rows, total = await newest(ctx)
            miss = not_found("trash", rows, total=total) | {"ids": missing}
        if not restored:
            # Nothing came back: an error, so the trace step ends red (trash spec §3).
            out = {"error": first_error} | {k: v for k, v in miss.items() if k != "error"}
            if failed:
                out["failed"] = failed
            return out
        result: dict = {"restored": restored}
        if failed:
            result["failed"] = failed
        if missing:
            result["not_found"] = {k: v for k, v in miss.items() if k not in ("error", "entity")}
        return result

    return [trash_list.__tool__, trash_restore.__tool__]
