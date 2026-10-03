"""Platform tools: offered by Superin itself, not by a plugin."""

from collections.abc import Collection

from server.sdk import AppContext, tool
from server.sdk.tools import ToolDef

SUGGEST_TOOL = "apps.suggest"


def first_sentence(text: str) -> str:
    head, dot, _ = text.partition(". ")
    return head + "." if dot else text


def suggest_tool(installable: Collection[str]) -> ToolDef:
    """`apps.suggest`, valid only for the apps this user could install right now.

    Built per request because validity is per user. The loop turns a successful call into
    an `app_suggestion` event (loop.py `_tool_finished`); installing stays the user's call.
    """

    @tool(
        SUGGEST_TOOL,
        "Offer the user an app from the Store that would let you do what they asked. "
        "Only for an app listed under 'Apps the user can install'; the user decides whether to install it.",
        read_only=True,
    )
    async def apps_suggest(ctx: AppContext, app_id: str) -> dict:
        if app_id not in installable:
            raise LookupError(f"not an installable app: {app_id}")
        return {"suggested": app_id}

    return apps_suggest.__tool__
