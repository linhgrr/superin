from server.agent.memory import MemoryProvider, NoopMemory
from server.sdk import AppContext


async def test_noop_recall_returns_nothing():
    assert await NoopMemory().recall(AppContext(user_id="u1"), "hi") == []


async def test_noop_remember_is_a_no_op_and_does_not_raise():
    await NoopMemory().remember(AppContext(user_id="u1"), "hi", "hello")


def test_noop_satisfies_the_protocol():
    # Section 8: sub-project 5 swaps in a real provider without touching the
    # loop. That only holds if the protocol is actually structural.
    assert isinstance(NoopMemory(), MemoryProvider)
