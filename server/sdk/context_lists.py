from collections.abc import Awaitable, Callable
from dataclasses import dataclass

from server.sdk.context import AppContext


@dataclass(frozen=True)
class ContextList:
    """One small list a plugin preloads into the chat prompt (tool contract v2 §5): ids and names, no state.

    entity is what the rows are ("expenses accounts"), columns how a row reads ("id: name, currency"), rows the rows
    already formatted that way, in the list tool's own order, and tool the tool that lists them all. The platform
    renders and caps the lists; a plugin never formats the block itself.
    """

    entity: str
    columns: str
    rows: tuple[str, ...]
    tool: str


# What a plugin module may export as CONTEXT: one indexed read per entity, the same rows for unchanged data.
ContextHook = Callable[[AppContext], Awaitable[list[ContextList]]]
