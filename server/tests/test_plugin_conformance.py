"""One contract suite, run against every plugin the loader finds.

The point is that a plugin author writes nothing to be covered by this. Until
now the only privilege-escalation tests were Todo's and the demo fixture's,
both of which happened to be written correctly — so "does a new plugin's route
leak" was answered by whoever reviewed it. These tests read `apps/` at
collection time and parametrize over what is actually there, so Notes and
Expense inherit the whole suite the moment their folders exist.

Deliberately only checks what is mechanically knowable from the registry: the
gate on every route, and the shape of every tool. A plugin's own behaviour is
its own tests' job (`apps/<id>/tests/`).

Reads the repo's real `apps/` rather than the fixture tree, which is the one
place in `server/tests` that does — and it stays green with `apps/` empty,
because an empty registry parametrizes to an empty list. `server/tests`
depending on no *particular* plugin is the rule; this is the suite that
enforces the reverse for all of them.
"""

from datetime import timedelta

import pytest
from httpx import ASGITransport, AsyncClient

from server.loader import discover_apps
from server.main import REPO_APPS_DIR, create_app
from server.models import Entitlement
from server.sdk import CONFIRM_RULE, utc_now
from server.tests.conftest import auth_headers, make_settings
from server.tests.lifespan import LifespanManager

_REGISTRY = discover_apps(REPO_APPS_DIR)


def _routes() -> list[tuple[str, str, str]]:
    """(app_id, method, path) for every route every plugin router mounts.

    Path parameters are filled with a syntactically valid but nonexistent id:
    the gate must answer before a handler ever looks the id up, so what it
    resolves to is irrelevant — and if the gate were skipped, a 404 from the
    handler is exactly the wrong-looking success these tests would catch.
    """
    out = []
    for app_id, loaded in _REGISTRY.apps.items():
        if loaded.router is None:
            continue
        for route in loaded.router.routes:
            path = f"/v1/apps/{app_id}{route.path}"
            for param in getattr(route, "param_convertors", {}):
                path = path.replace(f"{{{param}}}", "000000000000000000000000")
            for method in sorted(route.methods - {"HEAD", "OPTIONS"}):
                # Named params rather than an `ids=` callable: pytest applies
                # that per value, not per tuple, so a route's three fields would
                # be idfied separately and the failing case would not be
                # readable from the test name.
                out.append(pytest.param(app_id, method, path, id=f"{app_id} {method} {path}"))
    return out


def _tools() -> list:
    return [pytest.param(app_id, t, id=f"{app_id} {t.name}") for app_id, a in _REGISTRY.apps.items() for t in a.tools]


ROUTES = _routes()
TOOLS = _tools()


@pytest.fixture
async def plugin_client(clean_db):
    app = create_app(settings=make_settings())
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            yield c


# An empty body, so a POST/PATCH gets past `await request.json()` (which would
# otherwise raise a 422 of its own) and reaches the dependency that must refuse
# it. Body validation runs after dependencies, so a gated route still answers
# 401/403 rather than 422.
def _kwargs(method: str) -> dict:
    return {} if method in {"GET", "DELETE"} else {"json": {}}


@pytest.mark.skipif(not ROUTES, reason="no plugin with a router in apps/")
@pytest.mark.parametrize("app_id,method,path", ROUTES)
async def test_every_plugin_route_requires_a_token(plugin_client, app_id, method, path):
    resp = await plugin_client.request(method, path, **_kwargs(method))
    assert resp.status_code == 401, f"{method} {path} answered {resp.status_code} unauthenticated"
    assert resp.json()["error"]["code"] == "missing_token"


@pytest.mark.skipif(not ROUTES, reason="no plugin with a router in apps/")
@pytest.mark.parametrize("app_id,method,path", ROUTES)
async def test_every_plugin_route_requires_the_app_installed(plugin_client, app_id, method, path):
    resp = await plugin_client.request(method, path, headers=auth_headers("u-conf"), **_kwargs(method))
    assert resp.status_code == 403, f"{method} {path} answered {resp.status_code} without an install"
    assert resp.json()["error"]["code"] == "app_not_installed"


@pytest.mark.skipif(not ROUTES, reason="no plugin with a router in apps/")
@pytest.mark.parametrize("app_id,method,path", ROUTES)
async def test_the_gate_opens_once_installed(plugin_client, app_id, method, path):
    # The counterpart the two tests above need to mean anything: a gate that
    # denied everything unconditionally would pass both of them.
    headers = auth_headers("u-conf")
    if _REGISTRY.apps[app_id].manifest.premium:
        # A premium plugin's install is refused outright without the entitlement,
        # and this test is about the install gate rather than the billing one.
        # Read off the manifest so no plugin has to be named here -- notes is
        # merely the first shipping plugin for which the two gates differ.
        await Entitlement(user_id="u-conf", premium_until=utc_now() + timedelta(days=30)).insert()
    assert (await plugin_client.post(f"/v1/store/apps/{app_id}/install", headers=headers)).status_code == 204
    resp = await plugin_client.request(method, path, headers=headers, **_kwargs(method))
    assert resp.status_code not in (401, 403), f"{method} {path} still refused after install"


@pytest.mark.skipif(not TOOLS, reason="no plugin tools in apps/")
@pytest.mark.parametrize("app_id,tool_def", TOOLS)
def test_every_tool_is_namespaced_under_its_app(app_id, tool_def):
    # `wire_name` only replaces the dot, so nothing else stops two plugins from
    # both declaring a tool called `list` — the second would collide on the wire
    # and take the whole server down at the first chat turn (build_toolset
    # raises). Namespacing makes that structurally impossible instead.
    assert tool_def.name.startswith(f"{app_id}."), f"tool {tool_def.name!r} must be named '{app_id}.<something>'"


@pytest.mark.skipif(not TOOLS, reason="no plugin tools in apps/")
@pytest.mark.parametrize("app_id,tool_def", TOOLS)
def test_every_tool_describes_itself_to_the_model_in_english(app_id, tool_def):
    # A tool description is model-facing text, sitting beside English JSON
    # schemas, and a non-English one is a signal pulling the reply away from the
    # user's own language (2d, AGENTS.md). ASCII is a proxy for English, and a
    # deliberately crude one: it is checkable, and the failure it catches —
    # someone writing a description in their own language — is exactly what 2d
    # had to go back and fix in Todo.
    assert tool_def.description.isascii(), (
        f"tool {tool_def.name!r} has a non-ASCII description: {tool_def.description!r}"
    )
    assert tool_def.description.strip(), f"tool {tool_def.name!r} has no description"


# chat-ask spec §3.1: the chat tools that delete or switch something off, and nothing else, take a confirm token.
_CONFIRMED = {
    "expenses.delete",
    "expenses.income_delete",
    "expenses.category_delete",
    "expenses.budget_off",
    "expenses.loan_delete",
    "expenses.account_delete",
    "expenses.goal_delete",
    "habits.delete",
    "journal.delete",
    "notes.delete",
    "reminders.delete",
    "shopping.remove",
    "shopping.clear_checked",
    "todo.delete",
}


def _takes_confirm(tool_def) -> bool:
    return "confirm" in tool_def.params_schema.get("properties", {})


def test_exactly_the_chat_deletes_take_a_confirm_token():
    assert {p.values[1].name for p in TOOLS if _takes_confirm(p.values[1])} == _CONFIRMED


@pytest.mark.skipif(not TOOLS, reason="no plugin tools in apps/")
@pytest.mark.parametrize("app_id,tool_def", TOOLS)
def test_a_tool_that_takes_confirm_states_the_rule_and_never_requires_it(app_id, tool_def):
    if not _takes_confirm(tool_def):
        return
    # Spec §3.4: the same sentence, word for word, in every one of them.
    assert CONFIRM_RULE in tool_def.description
    assert "confirm" not in tool_def.params_schema.get("required", [])
    assert not tool_def.read_only
