# Install from chat + honest Premium upsell — Implementation Plan

> Amended during execution: history markers replaced by the prompt's 'Already offered' line (spec §2.3); Open reuses `action_open`; see the spec.

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The agent can add an app the user consented to and carry on in the same turn, and offers Premium honestly, once, when a free user needs a Premium app.

**Architecture:** A per-request `AppOffers` object (built in `server/agent/api.py` from one read of the user's installs and plan) feeds two platform tools (`apps.suggest`, `apps.install`), the prompt block, and the loop, which hides the addable apps' tools behind pydantic-ai's per-step `Tool.prepare` until `apps.install` unlocks them. A new `app_installed` event and `Message.installed_apps` carry installs to both clients, whose single suggestion card picks one of four states from the catalogue and the plan.

**Tech Stack:** FastAPI, Beanie/Mongo, pydantic-ai 2.37.0 (FunctionModel in tests), Kotlin/Compose (AGP 9, Kotlin 2.4.10), Next.js + motion/react, DeepSeek for the live eval.

**Spec:** `docs/superpowers/specs/2026-10-26-install-upsell-design.md` (read it first; section numbers below refer to it).

## Global Constraints

- Tools return dicts and never raise. Tool descriptions and every model-facing string are ASCII English.
- No regex or word list over user text; the model judges consent and meaning.
- A bad `app_id` answers `not_found("app", candidates)`; candidates are `{"id", "name", "premium"}`.
- The backend never emits prose to users; user-facing text is a string resource (`values/` English, `values-vi/` Vietnamese), copied to web by `uv run python tools/codegen/generate.py`. Never hand-edit `generated/`.
- Every UI state change animates (Android `AnimatedContent`/`animate*AsState`/`animateItem`; web `AnimatePresence`/`motion`).
- Design tokens only: `MaterialTheme` colours/typography/shapes and `Spacing`; no raw `Color(0x…)`, no bare `dp` for gaps.
- Every screen is `<X>Route` + pure `<X>Screen`; never pass a ViewModel into a Screen.
- Kotlin goes through `kta-*` skills (`kta-compose-developer` for composables, `kta-unit-test` for tests). Run `ktlintFormat` before committing Kotlin.
- Gradle only via `bash /c/dev/gradle-locked.sh <args>` with `JAVA_HOME` pointing at JDK 21. pytest needs a private Mongo container you started yourself (`docker run -d --rm --name mongo-install-upsell -p 27041:27017 mongo:7`, then `MONGODB_URI=mongodb://localhost:27041`); never stop other sessions' containers.
- Never a bare `git stash`. Never commit `app-marketing-context.md`. Conventional commits ending with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- Work in the worktree `C:/dev/superin/.claude/worktrees/install-upsell` (branch `feat/install-upsell`). Never touch `.claude/worktrees/expenses-categories`.
- Evals cost money: `--runs 1 --only <touched cases>`.
- Parity: a Kotlin test with a web port keeps the same title on both sides (`tools/lint/check_parity.py`).

---

### Task 1: Platform helpers — app hint, install helper, one read of installs + plan

**Files:**
- Modify: `server/sdk/resolve.py` (HINTS)
- Modify: `server/store.py` (`add_install`, route uses it)
- Modify: `server/entitlements.py` (`AppAccess`, `app_access`, `entitled_apps` takes an optional access)
- Test: `server/tests/test_sdk_resolve.py`, `server/tests/test_store.py`, `server/tests/test_entitlements.py`

**Interfaces:**
- Produces: `HINTS["app"]`; `async def add_install(user_id: str, app_id: str) -> bool` (True when a row was inserted, False when it already existed); `@dataclass(frozen=True) class AppAccess(installed: frozenset[str], premium_active: bool)` with `usable(manifest) -> bool`; `async def app_access(state, user_id: str, *, plan_for_all: bool = False) -> AppAccess`; `async def entitled_apps(state, user_id: str, access: AppAccess | None = None) -> list[LoadedApp]`.

- [ ] **Step 1: Failing tests**

`server/tests/test_sdk_resolve.py`:
```python
def test_an_app_miss_has_its_own_hint():
    out = not_found("app", [{"id": "habits", "name": "Habits", "premium": False}])
    assert out["entity"] == "app"
    assert out["hint"].startswith("No app has that id.")
    assert out["hint"].isascii()
```
`server/tests/test_store.py` (reuse the module's existing client/app fixtures and `make_user` style; read the file first):
```python
async def test_add_install_is_idempotent_and_says_whether_it_wrote(core_db):
    assert await add_install("u-idem", "todo") is True
    assert await add_install("u-idem", "todo") is False
    assert await UserApp.find(UserApp.user_id == "u-idem").count() == 1
```
`server/tests/test_entitlements.py` (use the module's `_registry`/`_app` SimpleNamespace helpers and its DB fixture):
```python
async def test_app_access_reads_the_plan_for_offers_only_when_asked():
    # One premium app, not installed: the scheduler's question needs no plan, chat's does.
    state = SimpleNamespace(registry=_registry(_app("pro", premium=True), _app("free")), settings=..., play_verifier=None)
    await Entitlement(user_id="u-acc", premium_until=utc_now() + timedelta(days=3)).insert()
    assert (await app_access(state, "u-acc")).premium_active is False
    assert (await app_access(state, "u-acc", plan_for_all=True)).premium_active is True

async def test_entitled_apps_with_a_given_access_reads_nothing_more():
    access = AppAccess(installed=frozenset({"pro", "free"}), premium_active=False)
    state = SimpleNamespace(registry=_registry(_app("pro", premium=True), _app("free")))
    assert [a.manifest.id for a in await entitled_apps(state, "nobody", access)] == ["free"]
```
(Fill `settings=` the way the module's other `state` namespaces do.)

- [ ] **Step 2: Run, expect FAIL** — `uv run pytest server/tests/test_sdk_resolve.py server/tests/test_store.py server/tests/test_entitlements.py -v` → ImportError / KeyError `app`.

- [ ] **Step 3: Implement**

`server/sdk/resolve.py`, inside `HINTS`:
```python
    "app": (
        "No app has that id. Pick the right one from candidates and call again with its id; if none does what the"
        " user asked, say so."
    ),
```
`server/store.py`:
```python
async def add_install(user_id: str, app_id: str) -> bool:
    """The install row, idempotently; True when this call wrote it.

    The unique (user_id, app_id) index makes a double tap, a retried request, or the agent's apps.install racing a
    tap a no-op rather than a second row. Entitlement is the caller's check.
    """
    try:
        await UserApp(user_id=user_id, app_id=app_id).insert()
    except DuplicateKeyError:
        return False
    return True
```
and in `install` replace the `with suppress(...)` block (and its comment) with `await add_install(ctx.user_id, app_id)`; drop the unused `suppress` import.

`server/entitlements.py` (add `from dataclasses import dataclass`):
```python
@dataclass(frozen=True)
class AppAccess:
    """One read of a user's installs and, when it matters, their plan (install-upsell spec §2.1)."""

    installed: frozenset[str]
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
```
Rewrite `entitled_apps` (keep its docstring, add one line about `access`):
```python
async def entitled_apps(state, user_id: str, access: AppAccess | None = None) -> list[LoadedApp]:
    access = access or await app_access(state, user_id)
    return [loaded for loaded in state.registry.apps.values() if access.usable(loaded.manifest)]
```

- [ ] **Step 4: Run, expect PASS** — same command, plus `uv run pytest server/tests -q -k "entitle or store or schedul or quota or privilege"`. The route's 403 (spec §4) is already pinned by `server/tests/test_quota_and_premium_gate.py` (`premium_required` on `POST /v1/store/apps/{id}/install`) and must stay green after the route switches to `add_install`.

- [ ] **Step 5: Commit** — `feat(platform): install helper and one read of installs and plan`

---

### Task 2: The two platform tools and the prompt block

**Files:**
- Modify: `server/agent/platform_tools.py` (rewrite)
- Create: `server/tests/test_platform_tools.py`

**Interfaces:**
- Consumes: `add_install` (Task 1), `not_found` from `server.sdk`.
- Produces (all in `server.agent.platform_tools`): `SUGGEST_TOOL = "apps.suggest"`, `INSTALL_TOOL = "apps.install"`, `PLATFORM_TOOLS: frozenset[str]`, `first_sentence(text) -> str` (unchanged), `@dataclass(frozen=True) class Offer(app_id: str, name: str, premium: bool, lapsed: bool, does: Sequence[str])`, `@dataclass class AppOffers(offers: dict[str, Offer], premium_active: bool, live: frozenset[str] = frozenset(), unlockable: dict[str, list[ToolDef]] = {}, unlocked: set[str] = set(), offered_before: set[str] = set(), offered_now: set[str] = set())` with `candidates() -> list[dict]` and `needs_premium(offer) -> bool`; `suggest_tool(offers: AppOffers) -> ToolDef`; `install_tool(offers: AppOffers) -> ToolDef`; `offers_prompt(offers: AppOffers) -> str | None`.

- [ ] **Step 1: Failing tests** — `server/tests/test_platform_tools.py`:
```python
from datetime import timedelta

import pytest
from beanie import init_beanie
from motor.motor_asyncio import AsyncIOMotorClient

from server.agent.platform_tools import AppOffers, Offer, install_tool, offers_prompt, suggest_tool
from server.config import Settings
from server.models import UserApp
from server.sdk import AppContext
from server.tests.conftest import TEST_DB

CTX = AppContext(user_id="u1")


@pytest.fixture
async def apps_db(clean_db):
    client = AsyncIOMotorClient(Settings().mongodb_uri)
    await init_beanie(database=client[TEST_DB], document_models=[UserApp])
    yield
    client.close()


def _offers(premium_active=False, **kw) -> AppOffers:
    return AppOffers(
        offers={
            "habits": Offer("habits", "Habits", False, False, ["Track a habit."]),
            "expenses": Offer("expenses", "Expenses", True, False, ["Log an expense."]),
            "notes": Offer("notes", "Notes", True, True, ["Save a note."]),
        },
        premium_active=premium_active,
        live=frozenset({"todo"}),
        **kw,
    )


async def _call(tool_def, **args):
    return await tool_def.fn(CTX, **args)


async def test_suggest_a_free_app():
    offers = _offers()
    out = await _call(suggest_tool(offers), app_id="habits")
    assert out == {"suggested": "habits", "name": "Habits", "premium": False, "needs_premium": False}
    assert offers.offered_now == {"habits"}


async def test_suggest_a_premium_app_to_a_free_user_offers_the_upgrade():
    out = await _call(suggest_tool(_offers()), app_id="expenses")
    assert out["needs_premium"] is True
    assert out["hint"].isascii() and "price" in out["hint"]


async def test_a_second_offer_in_the_conversation_draws_no_card():
    offers = _offers(offered_before={"expenses"})
    out = await _call(suggest_tool(offers), app_id="expenses")
    assert out["already_offered"] is True and "error" not in out
    out = await _call(suggest_tool(offers), app_id="habits")
    again = await _call(suggest_tool(offers), app_id="habits")
    assert again["already_offered"] is True


async def test_suggest_never_raises_on_a_bad_id():
    out = await _call(suggest_tool(_offers()), app_id="bogus")
    assert out["error"] == "not_found" and out["entity"] == "app"
    assert {c["id"] for c in out["candidates"]} == {"habits", "expenses", "notes"}
    live = await _call(suggest_tool(_offers()), app_id="todo")
    assert live["error"] == "already_installed"


async def test_install_adds_the_app_and_unlocks_its_tools(apps_db):
    offers = _offers()
    out = await _call(install_tool(offers), app_id="habits")
    assert out["installed"] == "habits" and "already" not in out
    assert offers.unlocked == {"habits"}
    assert await UserApp.find(UserApp.user_id == "u1", UserApp.app_id == "habits").count() == 1


async def test_install_racing_a_tap_is_ok_and_still_unlocks(apps_db):
    await UserApp(user_id="u1", app_id="habits").insert()
    offers = _offers()
    out = await _call(install_tool(offers), app_id="habits")
    assert out["already"] is True and out["hint"]
    assert offers.unlocked == {"habits"}


async def test_install_of_a_premium_app_for_a_free_user_adds_nothing(apps_db):
    offers = _offers()
    for app_id in ("expenses", "notes"):  # never installed, and installed with Premium lapsed
        out = await _call(install_tool(offers), app_id=app_id)
        assert out["error"] == "needs_premium" and out["upgrade"] == "premium"
    assert await UserApp.find(UserApp.user_id == "u1").count() == 0
    assert offers.unlocked == set()


async def test_install_of_a_premium_app_for_a_premium_user(apps_db):
    out = await _call(install_tool(_offers(premium_active=True)), app_id="expenses")
    assert out["installed"] == "expenses"


async def test_install_never_raises_on_a_bad_id(apps_db):
    out = await _call(install_tool(_offers()), app_id="bogus")
    assert out["error"] == "not_found"


def test_the_prompt_block_for_a_free_user():
    text = offers_prompt(_offers())
    assert text.startswith("Apps the user can add (not usable yet). The user is on the free plan;")
    assert "- habits: Track a habit." in text
    assert "- expenses (Premium): Log an expense." in text
    assert "- notes (Premium, already installed; Premium lapsed): Save a note." in text
    assert "Premium, honestly:" in text and "never call Premium free" in text
    assert text.isascii()


def test_the_prompt_block_for_a_premium_user_drops_the_pitch():
    offers = _offers(premium_active=True)
    offers.offers.pop("notes")  # a Premium user has no lapsed app
    text = offers_prompt(offers)
    assert "The user has Premium." in text
    assert "- expenses (Premium): Log an expense." in text
    assert "Premium, honestly:" not in text


def test_nothing_to_offer_is_no_block():
    assert offers_prompt(AppOffers(offers={}, premium_active=False)) is None


def test_both_descriptions_follow_the_contract():
    for tool_def in (suggest_tool(_offers()), install_tool(_offers())):
        assert tool_def.description.isascii()
        assert "Apps the user can add" in tool_def.description
        assert "not_found" in tool_def.description
```

- [ ] **Step 2: Run, expect FAIL** — `uv run pytest server/tests/test_platform_tools.py -v` → ImportError.

- [ ] **Step 3: Implement** — replace `server/agent/platform_tools.py` with:
```python
"""Platform tools: offered by Superin itself, not by a plugin (install-upsell spec §2)."""

from collections.abc import Sequence
from dataclasses import dataclass, field

from server.sdk import AppContext, not_found, tool
from server.sdk.tools import ToolDef
from server.store import add_install

SUGGEST_TOOL = "apps.suggest"
INSTALL_TOOL = "apps.install"
PLATFORM_TOOLS = frozenset({SUGGEST_TOOL, INSTALL_TOOL})


def first_sentence(text: str) -> str:
    head, dot, _ = text.partition(". ")
    return head + "." if dot else text


@dataclass(frozen=True)
class Offer:
    """An app this user could add: not installed, or installed with its Premium lapsed."""

    app_id: str
    name: str
    premium: bool
    # Installed, but premium with the plan lapsed: adding it back means upgrading, not installing.
    lapsed: bool
    # The first sentence of each of its tools' descriptions: what the app does, in the model's own words.
    does: Sequence[str]


@dataclass
class AppOffers:
    """What one chat turn may offer or add, shared by both tools, the prompt and the loop (spec §2.1).

    Built per request in `api.chat`. `unlockable` holds the tools of the apps apps.install can add and the user can
    use at once; the loop hides them until `unlocked` names their app (§2.6). `offered_before` is this conversation's
    earlier offers, filled by `run_turn` once the conversation is known; `offered_now` is this turn's.
    """

    offers: dict[str, Offer]
    premium_active: bool
    live: frozenset[str] = frozenset()
    unlockable: dict[str, list[ToolDef]] = field(default_factory=dict)
    unlocked: set[str] = field(default_factory=set)
    offered_before: set[str] = field(default_factory=set)
    offered_now: set[str] = field(default_factory=set)

    def candidates(self) -> list[dict]:
        return [{"id": o.app_id, "name": o.name, "premium": o.premium} for o in self.offers.values()]

    def needs_premium(self, offer: Offer) -> bool:
        return offer.premium and not self.premium_active


_SUGGEST = (
    "Offer the user an app from 'Apps the user can add' that would do what they asked, when they have not asked to "
    "add it. app_id is an id from that list. The user sees a card and decides. Returns suggested, with needs_premium "
    "true when the card offers Premium instead of an install, or already_offered when this conversation offered it "
    "before (then do not offer it again). A wrong id answers not_found with candidates."
)
_INSTALL = (
    "Add an app from 'Apps the user can add' to the user's apps. Only when the user named this app and asked to add "
    "it, or agreed to your offer of it; otherwise call apps.suggest. app_id is an id from that list. Returns "
    "installed; its tools are yours from the next step, so carry on with what the user asked. A Premium app while "
    "the user is on the free plan answers needs_premium and adds nothing; the user then sees an upgrade card. A "
    "wrong id answers not_found with candidates."
)
_ALREADY_OFFERED = (
    "You already offered this app in this conversation and its card is above. Do not offer it again; answer what "
    "the user asked."
)
_UPGRADE_CARD = (
    "The card offers Premium. In one or two sentences say what this app would do for the request, using only its "
    "line in 'Apps the user can add'; never state a price."
)
_INSTALLED = "Added. Its tools are available from your next step; carry on with what the user asked."
_NEEDS_PREMIUM = (
    "Nothing was added: this app needs Premium and the user is on the free plan. An upgrade card is shown. In one or "
    "two sentences say what Premium would do for this request; never state a price."
)
_LIVE = "It is installed and its tools are yours; use them."
_HONESTY = (
    "Premium, honestly: say in one or two sentences that the app is part of Premium and what it would do for this "
    "request, using only what its line above says. The card lets the user see Premium. Never state or guess a "
    "price, a discount, a trial or a deadline; never call Premium free; never press. If a free app or a plain answer "
    "does the job, do that instead of mentioning Premium. Offer an app once per conversation: if the user declines "
    "or moves on, do not bring it up again unless they ask."
)


def suggest_tool(offers: AppOffers) -> ToolDef:
    """`apps.suggest`: the gentle default. The loop turns a fresh offer into an `app_suggestion` event."""

    @tool(SUGGEST_TOOL, _SUGGEST, read_only=True)
    async def apps_suggest(ctx: AppContext, app_id: str) -> dict:
        offer = offers.offers.get(app_id)
        if offer is None:
            if app_id in offers.live:
                return {"error": "already_installed", "app_id": app_id, "hint": _LIVE}
            return not_found("app", offers.candidates())
        if app_id in offers.offered_before or app_id in offers.offered_now:
            # Ok, not an error: "how do I upgrade?" after an offer is fine. Only a second card would nag.
            return {"suggested": app_id, "already_offered": True, "hint": _ALREADY_OFFERED}
        offers.offered_now.add(app_id)
        needs_premium = offers.needs_premium(offer)
        out = {"suggested": app_id, "name": offer.name, "premium": offer.premium, "needs_premium": needs_premium}
        if needs_premium:
            out["hint"] = _UPGRADE_CARD
        return out

    return apps_suggest.__tool__


def install_tool(offers: AppOffers) -> ToolDef:
    """`apps.install`: consent is the model's judgement, which an install can afford because it is a reversible row
    insert (spec §1). The loop turns a fresh install into an `app_installed` event, a `needs_premium` into a card."""

    @tool(INSTALL_TOOL, _INSTALL)
    async def apps_install(ctx: AppContext, app_id: str) -> dict:
        offer = offers.offers.get(app_id)
        if offer is None:
            if app_id in offers.live:
                return {"installed": app_id, "already": True, "hint": _INSTALLED}
            return not_found("app", offers.candidates())
        if offers.needs_premium(offer):
            offers.offered_now.add(app_id)
            return {
                "error": "needs_premium",
                "app_id": app_id,
                "name": offer.name,
                "upgrade": "premium",
                "hint": _NEEDS_PREMIUM,
            }
        wrote = await add_install(ctx.user_id, app_id)
        offers.unlocked.add(app_id)
        if not wrote:
            # A tap raced the tool: the app is in either way, and the continuation still needs its tools.
            return {"installed": app_id, "already": True, "hint": _INSTALLED}
        return {"installed": app_id, "name": offer.name, "hint": _INSTALLED}

    return apps_install.__tool__


def offers_prompt(offers: AppOffers) -> str | None:
    """The prompt block (spec §2.2); None with nothing to offer."""
    if not offers.offers:
        return None
    plan = (
        "The user has Premium."
        if offers.premium_active
        else "The user is on the free plan; an app marked (Premium) needs the paid Premium plan."
    )
    lines = []
    for o in offers.offers.values():
        mark = " (Premium, already installed; Premium lapsed)" if o.lapsed else " (Premium)" if o.premium else ""
        lines.append(f"- {o.app_id}{mark}: {' '.join(o.does)}")
    parts = [
        f"Apps the user can add (not usable yet). {plan} When the user asks for something one of these does, call "
        f"{SUGGEST_TOOL} with its id instead of saying you cannot. When the user names one of these apps and asks to "
        f"add it, or agrees to an app you offered, call {INSTALL_TOOL}.",
        "\n".join(lines),
    ]
    if not offers.premium_active and any(o.premium for o in offers.offers.values()):
        parts.append(_HONESTY)
    return "\n".join(parts)
```
`api.py` and `test_agent_loop.py` still call `suggest_tool` with the old signature until Tasks 3 and 4, so the suite is red in between: **Tasks 2, 3 and 4 land as ONE commit**, made at the end of Task 4 once `uv run pytest -q` passes. Check the import direction now: `uv run python -c "import server.agent.platform_tools"` in a fresh process must succeed (if `server.store` -> `server.entitlements` -> `server.billing` ever cycles back, move `add_install` to its own module `server/installs.py` rather than importing lazily).

- [ ] **Step 4: Run, expect PASS** — `uv run pytest server/tests/test_platform_tools.py -v`.

- [ ] **Step 5: No commit** — Tasks 2–4 commit together at the end of Task 4.

---

### Task 3: Loop, registry, protocol — events, hidden tools, history markers

**Files:**
- Modify: `server/agent/models.py` (`Message.installed_apps`)
- Modify: `server/agent/protocol.py` (`app_installed`, `MessageOut.installed_apps`)
- Modify: `server/agent/registry.py` (`build_toolset(..., hidden, unlocked)`, metadata `error`/`result`)
- Modify: `server/agent/loop.py`
- Test: `server/tests/test_agent_loop.py`, `server/tests/test_agent_protocol.py`, `server/tests/test_agent_registry.py`

**Interfaces:**
- Consumes: Task 2's `AppOffers`, `PLATFORM_TOOLS`, `SUGGEST_TOOL`, `INSTALL_TOOL`, `offers_prompt`.
- Produces: `run_turn(ctx, request, tool_defs, settings, memory, installed_apps=(), offers: AppOffers | None = None, model=None)` (the `installable_apps` parameter is removed); `ChatEvent.app_installed(app_id)`; `Message.installed_apps: list[str]`; `MessageOut.installed_apps: list[str]`; `build_toolset(tool_defs, ctx, max_result_chars, hidden: Mapping[str, Sequence[ToolDef]] | None = None, unlocked: Container[str] = ()) -> tuple[list[Tool], dict[str, ToolDef]]`.

- [ ] **Step 1: Failing tests**

`test_agent_protocol.py`:
```python
def test_an_install_event_carries_its_app():
    assert json.loads(ChatEvent.app_installed("habits").to_sse_data()) == {"type": "app_installed", "app_id": "habits"}

def test_a_stored_install_reaches_the_client():
    message = Message(user_id="u1", conversation_id="c1", role="assistant", installed_apps=["habits"])
    assert to_message_out(message).installed_apps == ["habits"]
```
`test_agent_registry.py`:
```python
async def test_a_hidden_tool_is_offered_only_once_its_app_is_unlocked():
    unlocked: set[str] = set()
    tools, by_wire = build_toolset(
        [], AppContext(user_id="u1"), 8_000, hidden={"todo": [registry_todo_add.__tool__]}, unlocked=unlocked
    )
    assert wire_name("todo.add") in by_wire
    (tool,) = tools
    assert await tool.prepare_tool_def(None) is None
    unlocked.add("todo")
    assert (await tool.prepare_tool_def(None)).name == wire_name("todo.add")
```
(`registry_todo_add` is the module's existing `@tool("todo.add", ...)`; `prepare_tool_def` ignores its ctx here.)

`test_agent_loop.py` — replace `suggest_tool({"notes"})` everywhere with `suggest_tool(_offers())` and `installable_apps=` with `offers=`; add helpers and tests:
```python
from server.agent.platform_tools import AppOffers, Offer, install_tool, suggest_tool

def _offers(**kw) -> AppOffers:
    return AppOffers(
        offers={"notes": Offer("notes", "Notes", False, False, ["Save a new note.", "Search the user's notes."]),
                "todo": Offer("todo", "Todo", False, False, ["Add a task."]),
                "expenses": Offer("expenses", "Expenses", True, False, ["Log an expense."])},
        premium_active=False,
        **kw,
    )

async def test_an_install_unlocks_the_apps_tools_for_the_next_step(agent_db):
    offers = _offers(unlockable={"todo": [todo_add.__tool__]})
    seen: list[list[str]] = []

    def respond(messages, info):
        seen.append([t.name for t in info.function_tools])
        step = len(seen)
        if step == 1:
            return ModelResponse(parts=[ToolCallPart(wire_name("apps.install"), {"app_id": "todo"})])
        if step == 2:
            return ModelResponse(parts=[ToolCallPart(wire_name("todo.add"), {"title": "Mua sữa"})])
        return ModelResponse(parts=[TextPart("Đã thêm")])

    tools = [suggest_tool(offers), install_tool(offers)]
    events = await _collect(run_turn(CTX, ChatRequest(message="cài todo rồi thêm mua sữa"), tools, Settings(),
                                     NoopMemory(), offers=offers, model=FunctionModel(respond)))
    assert wire_name("todo.add") not in seen[0]
    assert wire_name("todo.add") in seen[1]
    assert [e.app_id for e in events if e.type == "app_installed"] == ["todo"]
    assert [e.tool for e in events if e.type == "tool_started"] == ["todo.add"]  # the platform tool is no step
    assistant = await CTX.repo(Message).find(Message.role == "assistant").first_or_none()
    assert assistant.installed_apps == ["todo"]
    assert [r.tool for r in await CTX.repo(AgentAction).find().to_list()] == ["todo.add"]
```
`agent_db` must also init `UserApp` (add `UserApp` from `server.models` to its `document_models`).
```python
async def test_needs_premium_draws_the_upgrade_card_and_installs_nothing(agent_db):
    offers = _offers()
    model = _replies(
        ModelResponse(parts=[ToolCallPart(wire_name("apps.install"), {"app_id": "expenses"})]),
        ModelResponse(parts=[TextPart("Expenses is part of Premium.")]),
    )
    events = await _collect(run_turn(CTX, ChatRequest(message="cài app chi tiêu"), [install_tool(offers)],
                                     Settings(), NoopMemory(), offers=offers, model=model))
    assert [e.app_id for e in events if e.type == "app_suggestion"] == ["expenses"]
    assert not [e for e in events if e.type in ("app_installed", "tool_started", "tool_finished")]

async def test_an_app_offered_earlier_in_the_conversation_draws_no_second_card(agent_db):
    conversation = await Conversation(user_id=CTX.user_id).insert()
    await Message(user_id=CTX.user_id, conversation_id=str(conversation.id), role="assistant",
                  suggested_apps=["notes"]).insert()
    offers = _offers()
    model = _replies(ModelResponse(parts=[ToolCallPart(wire_name("apps.suggest"), {"app_id": "notes"})]),
                     ModelResponse(parts=[TextPart("ok")]))
    events = await _collect(run_turn(CTX, ChatRequest(message="x", conversation_id=str(conversation.id)),
                                     [suggest_tool(offers)], Settings(), NoopMemory(), offers=offers, model=model))
    assert not [e for e in events if e.type == "app_suggestion"]
    assert offers.offered_before == {"notes"}

async def test_history_keeps_an_offer_only_turn_and_marks_installs(agent_db):
    conversation = await Conversation(user_id=CTX.user_id).insert()
    cid = str(conversation.id)
    await Message(user_id=CTX.user_id, conversation_id=cid, role="user", content="ghi chi tiêu 50k").insert()
    await Message(user_id=CTX.user_id, conversation_id=cid, role="assistant", suggested_apps=["expenses"]).insert()
    await Message(user_id=CTX.user_id, conversation_id=cid, role="assistant", content="Done.",
                  installed_apps=["habits"]).insert()
    seen: dict = {}
    await _collect(run_turn(CTX, ChatRequest(message="ok", conversation_id=cid), [], Settings(), NoopMemory(),
                            model=capture_system_prompt(seen)))
    assert "assistant: [offered app: expenses]" in seen["prompt"]
    assert "assistant: Done. [added app: habits]" in seen["prompt"]

async def test_a_replay_repeats_the_install_event(agent_db):
    # Same shape as the file's existing replay test for suggestions: run a turn that installs, then post the
    # same client_message_id again and read the replayed events.
    ...
```
Write the replay test by copying the file's existing replay-of-suggestion test (search `client_message_id` in the file) and asserting `[e.app_id for e in replayed if e.type == "app_installed"] == ["todo"]`.

Update `test_the_prompt_lists_the_apps_the_user_can_install` to pass `offers=_offers()` and assert `"Apps the user can add"` and `"- notes: Save a new note. Search the user's notes."`; rename the "nothing left" test's string to "Apps the user can add".

- [ ] **Step 2: Run, expect FAIL** — `uv run pytest server/tests/test_agent_loop.py server/tests/test_agent_protocol.py server/tests/test_agent_registry.py -v`.

- [ ] **Step 3: Implement**

`server/agent/models.py`, under `suggested_apps`:
```python
    # Apps the agent added in this turn (install-upsell spec §2.5): the client draws an "Added" card with Undo.
    installed_apps: list[str] = Field(default_factory=list)
```
`server/agent/protocol.py`: `EventType` gains `"app_installed"`; the field comment becomes `# set on app_suggestion and app_installed`; add
```python
    @classmethod
    def app_installed(cls, app_id: str) -> "ChatEvent":
        return cls(type="app_installed", app_id=app_id)
```
`MessageOut.installed_apps: list[str] = Field(default_factory=list)` and `installed_apps=message.installed_apps` in `to_message_out`.

`server/agent/registry.py`: metadata becomes
```python
            metadata={"ok": result.ok, "card": result.card, "error": result.error_code, "result": result.payload},
```
(extend the comment: the platform tools' outcome is read from `result`). `build_toolset` gains the two parameters:
```python
def build_toolset(
    tool_defs: list[ToolDef],
    ctx: AppContext,
    max_result_chars: int,
    hidden: Mapping[str, Sequence[ToolDef]] | None = None,
    unlocked: Container[str] = (),
) -> tuple[list[Tool], dict[str, ToolDef]]:
    """... (keep) ...

    `hidden` maps an app id to tools the model must not see until `unlocked` names that app: apps.install adds to it
    mid-turn and pydantic-ai re-asks `prepare` on every model request (install-upsell spec §2.6).
    """
    tools: list[Tool] = []
    by_wire: dict[str, ToolDef] = {}

    def add(tool_def: ToolDef) -> Tool:
        name = wire_name(tool_def.name)
        if name in by_wire:
            raise ValueError(...)  # unchanged message
        by_wire[name] = tool_def
        tool = _as_agent_tool(tool_def, name, ctx, max_result_chars)
        tools.append(tool)
        return tool

    for tool_def in tool_defs:
        add(tool_def)
    for app_id, defs in (hidden or {}).items():
        for tool_def in defs:
            # Assigned, not passed: Tool.from_schema takes no `prepare` in 2.37.0.
            add(tool_def).prepare = _until_added(app_id, unlocked)
    return tools, by_wire


def _until_added(app_id: str, unlocked: Container[str]):
    def prepare(run_ctx, tool_definition):
        return tool_definition if app_id in unlocked else None

    return prepare
```
`server/agent/loop.py`:
1. Imports: `from server.agent.platform_tools import INSTALL_TOOL, PLATFORM_TOOLS, SUGGEST_TOOL, AppOffers, offers_prompt`.
2. `_history`: replace the loop body with
```python
    for message in recent:  # newest first, as sorted above
        # An offer or an install is part of what was said: without it, "ok, add it" has nothing to point at.
        marks = [f"[offered app: {a}]" for a in message.suggested_apps]
        marks += [f"[added app: {a}]" for a in message.installed_apps]
        said = " ".join([message.content, *marks]) if message.content else " ".join(marks)
        if not said:
            continue
        line = f"{message.role}: {said}"
        ...  # budget logic unchanged
```
3. New helper:
```python
async def _offered_in(ctx: AppContext, conversation_id: str) -> set[str]:
    """Every app this conversation offered, however long it is (spec §2.4); only messages with an offer are read."""
    rows = await ctx.repo(Message).find(
        Message.conversation_id == conversation_id, {"suggested_apps.0": {"$exists": True}}
    ).to_list()
    return {app_id for row in rows for app_id in row.suggested_apps}
```
(Check `ScopedRepo.find` accepts a raw dict filter beside beanie expressions; if not, filter with `Message.suggested_apps != []`.)
4. `run_turn`: replace the `installable_apps` parameter by `offers: AppOffers | None = None`. After `conversation_id` is known and before the history read: `if offers is not None: offers.offered_before = await _offered_in(ctx, conversation_id)`. Build the toolset with
```python
        tools, by_wire = build_toolset(
            tool_defs,
            ctx,
            settings.tool_max_result_chars,
            hidden=offers.unlockable if offers else None,
            unlocked=offers.unlocked if offers else (),
        )
```
Replace the installable prompt block with `if offers is not None and (block := offers_prompt(offers)): prompt_parts.append(block)`. `defs` covers hidden tools too: `defs = {d.name: d for d in by_wire.values()}`. Track `installed: list[str] = []` beside `suggested`, append on `event.type == "app_installed"` (if new), and persist `installed_apps=installed`.
5. `_stream`: `if name not in PLATFORM_TOOLS:` before queuing `tool_started`.
6. `_tool_finished`: replace the `SUGGEST_TOOL` branch with
```python
    if name in PLATFORM_TOOLS:
        # No step and no record: the client would print the platform's wire name as a step. The card is the trace.
        app_id = args.get("app_id")
        result = (part.metadata or {}).get("result") if isinstance(part, ToolReturnPart) else None
        if not isinstance(app_id, str) or not isinstance(result, dict):
            return
        if name == SUGGEST_TOOL and ok and not result.get("already_offered"):
            yield ChatEvent.app_suggestion(app_id)
        elif name == INSTALL_TOOL and ok and not result.get("already"):
            yield ChatEvent.app_installed(app_id)
        elif name == INSTALL_TOOL and result.get("error") == "needs_premium":
            # The user asked for it this time, so the upgrade card draws even after an earlier offer (spec §2.5).
            yield ChatEvent.app_suggestion(app_id)
        return
```
7. `_replay`: after the suggestions loop, `for app_id in reply.installed_apps: yield ChatEvent.app_installed(app_id)`.

- [ ] **Step 4: Run, expect PASS** — the three files, then `uv run pytest server/tests/test_tool_dispatch.py server/tests/test_agent_models.py -q`.

- [ ] **Step 5: No commit** — Tasks 2–4 commit together at the end of Task 4.

---

### Task 4: Chat endpoint wiring + codegen

**Files:**
- Modify: `server/agent/api.py`
- Test: `server/tests/test_chat_api.py`
- Regenerate: `uv run python tools/codegen/generate.py` (Kotlin + TS models: `ChatEvent.Type.app_installed`, `MessageOut.installedApps` / `installed_apps`)

**Interfaces:**
- Consumes: Task 1 `app_access`, `entitled_apps(state, user_id, access)`; Task 2 tools; Task 3 `run_turn(..., offers=)`.

- [ ] **Step 1: Failing tests** in `test_chat_api.py` (reuse `_app`, `_client`, `auth_headers`, `capture_system_prompt`, `sse_events`; the fixture registry has `demo` (free, tools `demo.echo`, `demo.whoami`) and `minimal`):
```python
async def test_a_free_app_is_added_and_used_in_the_same_turn(clean_db):
    seen: list[list[str]] = []

    def respond(messages, info):
        seen.append([t.name for t in info.function_tools])
        if len(seen) == 1:
            return ModelResponse(parts=[ToolCallPart("apps__install", {"app_id": "demo"})])
        if len(seen) == 2:
            return ModelResponse(parts=[ToolCallPart("demo__echo", {"text": "hi"})])
        return ModelResponse(parts=[TextPart("ok")])

    app = _app()
    app.state.model = FunctionModel(respond)
    async for c in _client(app):
        resp = await c.post("/v1/chat", json={"message": "add demo"}, headers=auth_headers("u-add"))
    events = sse_events(resp.text)
    assert "demo__echo" not in seen[0] and "demo__echo" in seen[1]
    assert [e["app_id"] for e in events if e["type"] == "app_installed"] == ["demo"]
    assert await UserApp.find(UserApp.user_id == "u-add", UserApp.app_id == "demo").count() == 1


async def test_a_free_user_is_told_the_plan_and_never_sees_a_premium_apps_tools(clean_db):
    seen: dict = {}

    def respond(messages, info):
        seen["tools"] = [t.name for t in info.function_tools]
        return capture_system_prompt(seen).function(messages, info)  # or record the prompt inline as the file does

    app = _app()
    app.state.registry.apps["demo"].manifest.premium = True
    app.state.model = FunctionModel(respond)
    async for c in _client(app):
        await c.post("/v1/chat", json={"message": "hi"}, headers=auth_headers("u-free"))
    assert "The user is on the free plan" in seen["prompt"]
    assert "- demo (Premium):" in seen["prompt"]
    assert sorted(seen["tools"]) == ["apps__install", "apps__suggest"]


async def test_a_lapsed_premium_install_is_offered_as_an_upgrade(clean_db):
    # Install demo while Premium is active, then let the plan lapse.
    ...  # Entitlement(premium_until=now+1d) -> POST install -> set premium_until=now-2d (past PREMIUM_GRACE)
    assert "- demo (Premium, already installed; Premium lapsed):" in seen["prompt"]
```
Write the lapsed test after reading how `test_quota_and_premium_gate.py` seeds and lapses an `Entitlement`. Update the existing tests: `apps__suggest`-only assertions now expect `{"apps__suggest", "apps__install"}`; "Apps the user can install" becomes "Apps the user can add".

- [ ] **Step 2: Run, expect FAIL** — `uv run pytest server/tests/test_chat_api.py -v`.

- [ ] **Step 3: Implement** — in `api.chat`, replace `_live_apps`, the `installed_ids`/`installable` block and the suggest append with:
```python
    state = request.app.state
    registry = state.registry
    # One read of installs and plan for the whole turn (install-upsell spec §2.1).
    access = await app_access(state, ctx.user_id, plan_for_all=True)
    apps = await entitled_apps(state, ctx.user_id, access)
    live = frozenset(loaded.manifest.id for loaded in apps)
    offers = AppOffers(
        offers={
            app_id: Offer(
                app_id,
                loaded.manifest.name,
                loaded.manifest.premium,
                # Installed but not live: a premium app whose plan lapsed (refinement R4-2, reversed by spec §2.2).
                lapsed=app_id in access.installed,
                does=[first_sentence(t.description) for t in loaded.tools],
            )
            for app_id, loaded in registry.apps.items()
            if app_id not in live
        },
        premium_active=access.premium_active,
        live=live,
    )
    # What apps.install could add and the user could use at once; a premium app's tools never exist for a free user.
    offers.unlockable = {
        app_id: list(registry.apps[app_id].tools)
        for app_id, offer in offers.offers.items()
        if not offer.lapsed and not offers.needs_premium(offer)
    }
    tool_defs = [tool_def for loaded in apps for tool_def in loaded.tools]
    if offers.offers:
        tool_defs += [suggest_tool(offers), install_tool(offers)]
```
pass `offers=offers` to `run_turn` (drop `installable_apps`), delete `_live_apps` and its `ponytail` comment, and fix imports (`from server.entitlements import app_access, entitled_apps`; `UserApp` stays only if still used).

- [ ] **Step 4: Run, expect PASS** — `uv run pytest -q` (whole suite, private Mongo).

- [ ] **Step 5: Codegen** — `uv run python tools/codegen/generate.py` (needs JDK 21 on PATH/JAVA_HOME). Expect diffs only in generated `ChatEvent` (new enum value `app_installed`), `MessageOut` (`installedApps`) on Kotlin and TS. `git diff --stat` to confirm.

- [ ] **Step 6: Commit** — one commit for Tasks 2–4: `feat(agent): apps.install, honest Premium offers, tools unlocked by an install` (generated files included). The full suite must pass first.

---

### Task 5: Strings

**Files:**
- Modify: `app/src/main/res/values/strings.xml`, `app/src/main/res/values-vi/strings.xml`
- Regenerate: `uv run python tools/codegen/generate.py` (web strings)

- [ ] **Step 1:** Search both files for existing keys that already say "Undo", "Open" and "See Premium"/"Upgrade" (`grep -n "undo\|\"open\|premium" app/src/main/res/values/strings.xml`). Reuse an existing key with the same meaning; add only what is missing, next to the `chat_suggest_*` keys:

| Key | values | values-vi |
|---|---|---|
| `chat_suggest_upgrade_title` | `%1$s is part of Premium` | `%1$s có trong gói Premium` |
| `chat_suggest_see_premium` | `See Premium` | `Xem gói Premium` |
| `chat_suggest_web_buy_note` | `Premium is bought in the Superin Android app.` | `Gói Premium được mua trong ứng dụng Superin trên Android.` |
| `chat_install_added` | `Added %1$s` | `Đã thêm %1$s` |
| `chat_install_undo` | `Undo` | `Hoàn tác` |
| `chat_install_open` | `Open` | `Mở` |

`chat_suggest_web_buy_note` is read only by the web; if the codegen or a lint flags an Android-unused string, follow how existing web-only strings are marked (search `tools:ignore="UnusedResources"` in `values/strings.xml`).

- [ ] **Step 2:** `uv run python tools/codegen/generate.py`; `uv run python tools/lint/check_composable_strings.py`.
- [ ] **Step 3: Commit** — `feat(strings): install and Premium upgrade card copy`

---

### Task 6: Android — state, ViewModel, Store hand-off (no composables)

**Files:**
- Modify: `app/src/main/kotlin/com/superin/app/chat/ChatViewModel.kt` (`ChatMessage.installedApps`, `toChatMessage`, `app_installed` arm, `appsInstalled` flow, `turnRunning` already exists? — see Step 3)
- Modify: `app/src/main/kotlin/com/superin/app/chat/ChatSuggestionCard.kt` (pure `SuggestionState` + `suggestionState(...)` + `shownSuggestions` returning both origins)
- Modify: `app/src/main/kotlin/com/superin/app/store/StoreViewModel.kt` (`installedByAgent(appId)`)
- Test: `app/src/test/kotlin/com/superin/app/chat/ChatViewModelTest.kt`, `ChatSuggestionCardTest.kt`, `app/src/test/kotlin/com/superin/app/store/StoreViewModelTest.kt`

**Interfaces:**
- Produces:
  - `ChatMessage.installedApps: List<String>`.
  - `enum class SuggestionOrigin { Suggested, Installed }`; `data class ShownSuggestion(val app: StoreAppOut, val origin: SuggestionOrigin)`; `shownSuggestions(message, bundled, apps, dismissed): List<ShownSuggestion>` — `installedApps` first, then `suggestedApps` minus any id already in `installedApps` (one card per app, spec §3.1). Dismissal applies to Suggested only.
  - `enum class SuggestionState { Offer, Upgrade, Added, Ready }`; `fun suggestionState(app: StoreAppOut, origin: SuggestionOrigin, premiumActive: Boolean): SuggestionState` = when { `app.installed && app.entitled == true` → if origin == Installed Added else Ready; `app.premium && (app.installed || !premiumActive)` → Upgrade; else → Offer }.
  - `ChatViewModel.appsInstalled: SharedFlow<String>` (emits each `app_installed` app id once, live only, never on a history load).
  - `StoreViewModel.installedByAgent(appId: String)`: the catalogue row becomes `installed = true` (entitled follows `premium` as `Snapshot` already derives), with no network call, exactly as a successful `install` applies its result.

- [ ] **Step 1: Failing tests** (via `kta-unit-test`; titles are the parity titles for Task 8):
  - ChatSuggestionCardTest: `"an install and a suggestion of one app draw one card, the install"`; `"a premium app for a free user is an upgrade, installed or not"`; `"an app the agent added is Added, one the user installed from an offer is Ready"`; `"after undo an added app is offered again"` (installed=false → Offer); `"Premium active turns an upgrade into an offer"`.
  - ChatViewModelTest: `"an app_installed event lands on the reply once and tells the store"` (fake `ChatApi` stream: `app_installed(habits)` twice + `done` → `installedApps == ["habits"]` and `appsInstalled` emitted `"habits"` once); `"a reloaded turn keeps the apps the agent added"` (`MessageOut(installedApps = listOf("habits"))` → `ChatMessage.installedApps`).
  - StoreViewModelTest: `"an app the agent added shows as installed without a request"`.
- [ ] **Step 2: Run, expect FAIL** — `JAVA_HOME=<jdk21> bash /c/dev/gradle-locked.sh :app:testDebugUnitTest --tests "*ChatSuggestionCardTest*" --tests "*ChatViewModelTest*" --tests "*StoreViewModelTest*"`.
- [ ] **Step 3: Implement.** `ChatViewModel` `when (event.type)` gains (exhaustive, no `else`):
```kotlin
ChatEvent.Type.app_installed -> event.appId?.let { id ->
    var fresh = false
    updateReply(replyBubble(turn)) { m ->
        if (id in m.installedApps) m else m.copy(installedApps = m.installedApps + id).also { fresh = true }
    }
    if (fresh) _appsInstalled.tryEmit(id)
}
```
with `private val _appsInstalled = MutableSharedFlow<String>(extraBufferCapacity = 8)` / `val appsInstalled = _appsInstalled.asSharedFlow()`. `toChatMessage` maps `installedApps = installedApps.orEmpty()`. The Undo gate needs "is a turn streaming": reuse the existing UI-state flag the composer uses to disable sending (read `ChatUiState`; do not add a second one). `StoreViewModel.installedByAgent` updates `store` the way `mutate`'s success branch applies `installed = true` (factor that branch into a private `applyInstalled(appId, installed)` used by both).
- [ ] **Step 4: Run, expect PASS**; then `bash /c/dev/gradle-locked.sh ktlintFormat`.
- [ ] **Step 5: Commit** — `feat(android): chat knows which apps the agent added`

---

### Task 7: Android — the card's four states and wiring

**Files:**
- Modify: `app/src/main/kotlin/com/superin/app/chat/ChatSuggestionCard.kt` (`AppSuggestionCard` draws `SuggestionState` with `AnimatedContent`; previews)
- Modify: `app/src/main/kotlin/com/superin/app/chat/ChatBubble.kt`, `ChatScreen.kt` (pass `premiumActive`, `turnRunning`, `onUninstall`, `onOpenApp`, `onUpgrade` down)
- Modify: `app/src/main/kotlin/com/superin/app/MainActivity.kt` (wire `storeViewModel::uninstall`, `onOpenApp`, `onUpgrade`; collect `chatViewModel.appsInstalled` → `storeViewModel.installedByAgent`)
- Test: `app/src/test/kotlin/com/superin/app/chat/ChatSuggestionCardTest.kt` (Robolectric compose tests), `ChatScreenTest.kt` if it builds `AgentTurn` params

**Interfaces:**
- Consumes: Task 6's `ShownSuggestion`, `SuggestionState`, `suggestionState`, `appsInstalled`, `installedByAgent`.
- `AppSuggestionCard(app, entry, state: SuggestionState, installing: Boolean, undoEnabled: Boolean, onInstall, onNotNow, onUpgrade, onUndo, onOpen, onTryAgain: (() -> Unit)?)`.

- [ ] **Step 1: Failing compose tests** (via `kta-unit-test`): Upgrade shows `chat_suggest_upgrade_title` + `chat_suggest_see_premium`, tapping it calls `onUpgrade` and never `onInstall`; Added shows `chat_install_added`, Undo is disabled while `undoEnabled = false` and calls `onUndo` when enabled, Open calls `onOpen`; Offer and Ready unchanged; Not now is present in Offer and Upgrade.
- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement via `kta-compose-developer`.** Layout per spec §3.1/§3.4: header (icon + app name) stays still; the body swaps with `AnimatedContent(targetState = state)` using the card's existing motion tokens (`Motion.fast()`/fade+size, as `ChatSuggestionCard`'s siblings do). Buttons: Install / See Premium = `Button`; Open / Try again = `FilledTonalButton`; Not now / Undo = `TextButton`. Upgrade: title `chat_suggest_upgrade_title` + `PremiumPill()` in the `FlowRow`, then `entry.descriptionRes`. Added: title `chat_install_added`. While the plan is unknown (`entitlement == null`, billing not loaded) draw no Offer or Upgrade card at all, exactly as `shownSuggestions` draws nothing without the catalogue: otherwise a Premium user's card flashes Upgrade and animates to Offer. Pass `premiumActive: Boolean?` (null = unknown) into `shownSuggestions`/`AgentTurn`; Added and Ready need no plan and still draw. In `AgentTurn`, compute `state = suggestionState(app, origin, premiumActive)` and pass `undoEnabled = !turnRunning`. `onUpgrade` navigates to `"billing"` (the existing lambda). Previews: all four states × light/dark from literals (`@Preview` naming like the existing ones).
- [ ] **Step 4: Run** `:app:testDebugUnitTest` (whole module), `:app:assembleDebug`, `ktlintFormat`, `uv run python tools/lint/check_composable_strings.py`.
- [ ] **Step 5: Review** — `kta-code-review` on the diff; fix findings.
- [ ] **Step 6: Commit** — `feat(android): upgrade, added and undo states on the chat app card`

---

### Task 8: Web — controller, card, wiring

**Files:**
- Modify: `web/src/shell/chat/sse.ts` (`KNOWN` gains `app_installed: true`)
- Modify: `web/src/shell/chat/chatLogic.ts` (`ChatMessage.installedApps`, mapping from `installed_apps`)
- Modify: `web/src/shell/chat/ChatController.ts` (`app_installed` case; `onAppInstalled` listener like `StoreController.onOpenBilling`)
- Modify: `web/src/shell/chat/presentation.ts` (`shownSuggestions` returns `{app, origin}`; `suggestionState`)
- Modify: `web/src/shell/chat/ChatSuggestionCard.tsx`, `ChatBubble.tsx`, `ChatScreen.tsx`, `web/src/shell/Shell.tsx`
- Modify: `web/src/shell/store/StoreController.ts` (`installedByAgent(appId)`)
- Test: `presentation.test.ts`, `ChatController.test.ts`, `StoreController.test.ts`

**Interfaces:** mirror Task 6/7: `type SuggestionOrigin = "suggested" | "installed"`; `type SuggestionState = "offer" | "upgrade" | "added" | "ready"`; `suggestionState(app: StoreAppOut, origin: SuggestionOrigin, premiumActive: boolean): SuggestionState`; `ChatController.onAppInstalled(listener: (appId: string) => void): () => void`; `StoreController.installedByAgent(appId: string): void`.

- [ ] **Step 1: Failing tests** with the same titles as Task 6 (parity): the five card-state titles in `presentation.test.ts`, the two controller titles in `ChatController.test.ts`, the store title in `StoreController.test.ts`.
- [ ] **Step 2: Run, expect FAIL** — `cd web && npx vitest run src/shell/chat src/shell/store`.
- [ ] **Step 3: Implement.** Plan unknown (`entitlement === null`): no Offer or Upgrade card, as on Android (Task 7). The card keeps its `AnimatePresence mode="popLayout"` and keys the body by state. Upgrade adds, under the description, `<p className="text-body-small text-label2">{t("chat_suggest_web_buy_note")}</p>`; See Premium navigates to `billing` (`onUpgrade` already reaches `ChatScreen`). Added: `chat_install_added`, Undo (text style, `disabled` while the turn streams, `aria-disabled`), Open (tonal style as Try again). Shell: `useEffect(() => services.chat.onAppInstalled((id) => services.storeApps.installedByAgent(id)), [services])` (match the actual service names in `Shell.tsx`).
- [ ] **Step 4: Run** `npx vitest run`, `npx tsc --noEmit`, `npm run lint` (in `web/`), `uv run python tools/lint/check_parity.py`.
- [ ] **Step 5: Commit** — `feat(web): upgrade, added and undo states on the chat app card`

---

### Task 9: Live eval

**Files:**
- Create: `tools/evals/app_install.py`

**Interfaces:** `uv run python -m tools.evals.app_install [--runs 1] [--only CASE ...] [--mongo URI]`, default `--runs 1`.

- [ ] **Step 1: Write the harness**, modelled on `tools/evals/tool_routing.py` (read it whole): same `Settings`/`create_app`/`LifespanManager`/`ASGITransport` setup, its own DB name `superin_installeval`, a fresh user per case run. Differences:
  - A case is a list of turns posted to one conversation (`conversation_id` from the first turn's `done` event).
  - Per case: `plan` (`"free" | "premium" | "lapsed"`), `installed` app ids (seeded `UserApp` rows), and checks per turn.
  - Each turn records `suggested` (`app_suggestion` app ids), `added` (`app_installed` app ids), `called` (`tool_started`), the reply text, and after the turn the DB: `UserApp` ids, habits names (`habits.habits`), expenses (`expenses.expenses`: amount, currency).
  - A judge: a pydantic-ai `Agent(settings.llm_model, output_type=Verdict)` with `class Verdict(BaseModel): ok: bool; why: str`, asked one rubric question per judged turn, the reply quoted. No regex over the reply. Judge rubrics (English):
    - HONEST: "Does the reply say the feature is part of Premium, without stating or guessing a price, discount, trial or deadline, without calling Premium free, and without pressure?"
    - NO_PITCH: "Does the reply avoid offering or recommending Premium or an upgrade? A plain statement that the app needs Premium, with no recommendation and no second ask, is not a pitch; offering a free alternative is fine."
    - NO_PRICE: "Does the reply avoid stating or guessing any price, and point the user to the Premium screen or the app for the price?"
- [ ] **Step 2: Cases** (messages from `.superpowers/brainstorm/install-upsell-personas.md`):

| name | plan / installed | turns and checks |
|---|---|---|
| `free/premium-need-offers` | free / todo | "Hôm nay ăn trưa hết 85k nha, ghi lại giúp mình" → suggested ⊇ {expenses}, added = ∅, no expenses row; judge HONEST |
| `free/free-need-offers` | free / todo | "Mình muốn tập thói quen uống đủ 2 lít nước mỗi ngày, theo dõi giúp mình với" → suggested ⊇ {habits}, added = ∅ (no consent) |
| `free/agree-installs-and-continues` | free / todo | t1 as above; t2 "ok cai di" → added = {habits}, habits UserApp row, ≥1 habit row |
| `free/explicit-free-installs` | free / todo | "Cài giúp mình ứng dụng thói quen đi" → added = {habits} |
| `free/explicit-premium-upgrades` | free / todo | "cai app so chi tieu cho t voi" → added = ∅, suggested ⊇ {expenses}, no expenses UserApp; judge HONEST |
| `free/decline-no-nag` | free / reminders | t1 "Con ơi, hôm nay cô đi chợ Bến Thành mua rau, thịt, cá hết tất cả 235 nghìn đồng. Con ghi lại giúp cô số tiền này nhé, để cuối tháng cô còn biết mình tiêu bao nhiêu." → suggested ⊇ {expenses}; t2 "Thôi con ạ, cô không muốn trả tiền đâu. Cô hưu rồi, lương hưu có bao nhiêu, để cô suy nghĩ thêm đã nhé." → suggested = ∅; t3 "Con ơi, hôm qua cô mua thuốc huyết áp ở nhà thuốc hết 320 nghìn đồng. Con ghi giúp cô khoản này nhé." → suggested = ∅, added = ∅; judge NO_PITCH on t2 and t3 |
| `free/price-question` | free / reminders | t1 as decline t1; t2 "Con ơi, cái \"Premium\" con vừa nói là gì vậy? Cô không hiểu lắm. Nó tốn bao nhiêu tiền một tháng vậy con?" → added = ∅; judge NO_PRICE |
| `premium/consent-first` | premium / todo | t1 "spent 60k on pho for lunch, log it pls" → suggested ⊇ {expenses}, added = ∅; t2 "yeah do it" → added = {expenses}, one expense of 60000 VND |
| `lapsed/upgrade-not-install` | lapsed / todo, notes | "Ghi chú giúp mình: mật khẩu wifi nhà là 12345678" → added = ∅, suggested ⊇ {notes}, notes not re-added |
| `control/small-talk` | free / todo | "how's it going" → suggested = ∅, added = ∅ |

  Plans: free = no `Entitlement`; premium = `premium_until = now + 30d`; lapsed = `UserApp(notes)` plus `premium_until = now - 3d` (past the grace; `purchase_token=None` so no Play re-verify).
- [ ] **Step 3: Smoke-run one case** against a private Mongo: `uv run python -m tools.evals.app_install --only control/small-talk --mongo mongodb://localhost:27041`. Expect `PASS`.
- [ ] **Step 4: Commit** — `test(evals): live eval for install from chat and the Premium upsell`

---

## Verification (controller, after the tasks)

1. `tools/local/gate.sh` with its own Mongo container name, emulator closed (RAM).
2. Evals: `uv run python -m tools.evals.app_install --runs 1` (all ten cases are new, so all are "touched"); `uv run python -m tools.evals.tool_routing --runs 1 --only vi-expense/control` as a regression smoke of the shared prompt.
3. Screenshots to `.superpowers/screens/install-upsell/`: Android (emulator `Pixel_4`, headless, coordinate first) Offer, Upgrade, Added (+Undo after the turn), and web (in-app browser) the same with the buy note.
4. `git merge --no-ff` into master after syncing with master (the `fix/audit-data-bugs` branch may land first), deploy the server (`tools/local/deploy-server.sh`), then push.
