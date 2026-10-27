import asyncio

from structlog.testing import capture_logs

from server.agent import context_block
from server.agent.context_block import HEADING, MAX_CHARS, MAX_ROWS, gather, render
from server.sdk import AppContext, ContextList

CTX = AppContext(user_id="u1")


def _list(entity: str, n: int, tool: str = "x.list") -> ContextList:
    return ContextList(entity, "id: name", tuple(f"id{i}: Name {i}" for i in range(n)), tool)


def _wide(entity: str, n: int, tool: str) -> ContextList:
    # Rows as wide as real ones: a 24-hex id and a name.
    return ContextList(entity, "id: name", tuple(f"{i:024x}: Name {i}" for i in range(n)), tool)


def test_no_lists_render_no_block():
    assert render([]) is None


def test_a_list_renders_one_row_per_line_under_the_heading():
    block = render([ContextList("habits", "id: name", ("h1: Đọc sách", "h2: Chạy bộ"), "habits.list")])

    assert block == "\n".join([HEADING, "habits (id: name):", "- h1: Đọc sách", "- h2: Chạy bộ"])


def test_a_name_cannot_pass_for_a_row_of_its_own():
    """A name is the user's own text: a line break in it must not start a new row in the system prompt."""
    block = render([ContextList("habits", "id: name", ("h1: Run\n- h9: Fake; h8: x",), "habits.list")])

    assert block is not None
    assert block.splitlines()[-1] == "- h1: Run - h9: Fake; h8: x"


def test_an_empty_list_says_none_rather_than_disappearing():
    block = render([ContextList("expenses funds", "id: name, currency", (), "expenses.goals")])

    assert block is not None
    assert block.endswith("expenses funds (id: name, currency): none")


def test_a_long_list_keeps_its_first_rows_and_says_how_many_more():
    block = render([_list("habits", MAX_ROWS + 5, "habits.list")])

    assert block is not None
    assert f"- id{MAX_ROWS - 1}: Name {MAX_ROWS - 1}" in block
    assert f"id{MAX_ROWS}: " not in block
    assert block.endswith("\n- and 5 more: call habits.list")


def test_past_the_char_cap_lists_turn_into_counts_from_the_last_app_back():
    lists = [_wide("a things", 30, "a.list"), _wide("b things", 30, "b.list"), _wide("c things", 30, "c.list")]
    assert sum(len(row) for entry in lists for row in entry.rows) > MAX_CHARS  # the case this test is about

    block = render(lists)

    assert block is not None
    assert len(block) <= MAX_CHARS
    lines = block.splitlines()
    assert lines[-1] == "c things: 30; call c.list"
    assert lines[1:3] == ["a things (id: name):", f"- {0:024x}: Name 0"]


def test_the_same_lists_render_the_same_bytes():
    lists = [_list("a things", 40), _list("b things", 3)]

    assert render(lists) == render(list(lists))


async def test_gather_runs_hooks_in_app_id_order_with_each_apps_own_context():
    seen: list[str | None] = []

    def hook_for(app_id: str):
        async def hook(ctx: AppContext) -> list[ContextList]:
            seen.append(ctx.app_id)
            return [_list(f"{app_id} things", 1)]

        return hook

    lists = await gather(CTX, [("habits", hook_for("habits")), ("expenses", hook_for("expenses"))])

    assert seen == ["expenses", "habits"]
    assert [entry.entity for entry in lists] == ["expenses things", "habits things"]


async def test_a_failing_hook_skips_its_app_and_is_logged():
    async def broken(ctx: AppContext) -> list[ContextList]:
        raise RuntimeError("mongo down")

    async def fine(ctx: AppContext) -> list[ContextList]:
        return [_list("habits", 1)]

    with capture_logs() as logs:
        lists = await gather(CTX, [("expenses", broken), ("habits", fine)])

    assert [entry.entity for entry in lists] == ["habits"]
    assert any(log["event"] == "app_context_failed" and log["app_id"] == "expenses" for log in logs)


async def test_a_hook_that_hangs_is_skipped_once_its_time_is_up(monkeypatch):
    monkeypatch.setattr(context_block, "HOOK_SECONDS", 0.01)

    async def hangs(ctx: AppContext) -> list[ContextList]:
        await asyncio.sleep(10)
        return [_list("expenses things", 1)]

    with capture_logs() as logs:
        lists = await gather(CTX, [("expenses", hangs)])

    assert lists == []
    assert any(log["event"] == "app_context_failed" for log in logs)
