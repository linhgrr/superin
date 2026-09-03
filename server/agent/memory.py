"""The seam sub-project 5 plugs into.

v1 is a no-op. It exists now, with the loop already calling it, because
retrofitting a memory hook into a working agent loop later means changing the
loop — and the loop is the part with the tool-calling, streaming and quota
logic that nobody wants to re-verify. See spec section 8.
"""

from typing import Protocol, runtime_checkable

from server.sdk import AppContext


@runtime_checkable
class MemoryProvider(Protocol):
    async def recall(self, ctx: AppContext, message: str) -> list[str]:
        """Facts worth adding to the system prompt for this message."""
        ...

    async def remember(self, ctx: AppContext, user_message: str, reply: str) -> None:
        """Record a completed turn. Must not raise: a memory failure is not
        a reason to fail a chat turn the user already paid quota for."""
        ...


class NoopMemory:
    async def recall(self, ctx: AppContext, message: str) -> list[str]:
        return []

    async def remember(self, ctx: AppContext, user_message: str, reply: str) -> None:
        return None
