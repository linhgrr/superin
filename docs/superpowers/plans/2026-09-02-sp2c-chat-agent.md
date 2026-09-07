# Sub-project 2c — Chat Agent Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make the app's main screen do what the product is for — chat with an AI agent that can call the tools of every plugin the user has installed, streamed to the phone, with results shown as cards that open the plugin's own UI.

**Architecture:** The agent loop runs on the backend, built on **Pydantic AI** so the tool-calling loop, retries and provider abstraction are library concerns rather than ours. The existing plugin `ToolDef` registry becomes the agent's toolset — a plugin needs no change to be reachable from chat. The turn is streamed to Android over **SSE** as a sequence of one flat `ChatEvent` model (so the wire protocol goes through the same Pydantic → OpenAPI → Kotlin codegen as everything else). Conversation history is server-side, which is what makes sub-project 5's memory work possible later.

**Tech Stack:** Pydantic AI (`pydantic-ai-slim`), `sse-starlette`, FastAPI, Beanie/MongoDB, structlog (from 2a); Kotlin/Compose with Ktor 3's SSE client plugin.

**Spec:** `docs/superpowers/specs/2026-09-02-superin-platform-design.md` — section 4 (chat agent), section 7 (fake-LLM testing), section 8 (memory foundation), section 10 item 2c, and section 11's "Validate tool-argument theo schema".

**Predecessors:** 2a (error envelope, quota counter, pagination, logging — all consumed here) and 2b (string resources, `AppRegistry.routeOf` for card deep-links, collision-proof routes so `chat` cannot be shadowed).

## Global Constraints

- Python ≥ 3.12, deps via `uv`; tests via `uv run pytest` from the repo root.
- All API paths are prefixed `/v1`, except `/health*`.
- **No test may call a real LLM.** Every agent test uses Pydantic AI's own fake models (`FunctionModel` / `TestModel`) via `Agent.override`. A test that needs network or an API key is a broken test (spec section 7).
- **One cheap model for everyone.** There is no model selection, no tier-based model, no premium model. Premium means more messages (spec section 5). The model string is one config value.
- Every error response is `{"error": {"code", "params", "request_id"}}`; application code raises `AppError`, never `HTTPException`; plugins import `AppError` from `server.sdk` (established in 2a).
- **That envelope guarantee stops at the point a streamed response begins, and this plan is where that stops being theoretical.** 2a's review verified two escapes: a `StreamingResponse` that fails after its status line and headers are sent (the client sees a truncated 200, not an error envelope), and uvicorn/h11 protocol-level 400s that never reach the application. The first is reachable *by design* here. So: everything decidable before the stream opens — identity, quota, request validation — is decided before the stream opens and comes back as a normal envelope; anything that fails after it travels as a `ChatEvent` with `type: "error"`. A client that has begun reading a stream must never be expecting an envelope. Task 6 exists precisely to move the quota check to the pre-stream side of that line.
- Every user-visible Android string is a resource; error text comes from `Throwable.toUserMessage(): UserMessage` (established in 2b). `tools/lint/check_composable_strings.py` will fail the build on a literal in `Text(`.
- Plugin isolation is unchanged and enforced: `apps/*/service` may import only stdlib, third-party, and `server.sdk`. **A plugin must need zero changes to be usable from chat** — if this plan ends up editing `apps/todo` to make chat work beyond adding a card, the design is wrong.
- Backend never returns prose; the client renders text from codes.
- **Kotlin work goes through this repo's `kta-*` tooling** (in `.claude/`), but each tool has a scope:
  - **`kta-compose-developer`** is a Jetpack Compose specialist and **refuses non-UI work**. Dispatch it for the `@Composable` code: Task 9's `ChatScreen` and Task 10's card view. Task 8 (the SSE client) and Task 9's `ChatViewModel` are non-UI Kotlin and go to a general implementer.
  - **`kta-unit-test`** for Kotlin tests; **`kta-code-review`** on every Kotlin diff, in addition to the task review — it is framework-agnostic, so it applies to UI and non-UI Kotlin alike.
  - `kta-compose-optimizer` is a good fit *here* for polishing the chat message list once it exists — it needs exactly one `@Composable` and iterates via `AskUserQuestion`, so run it interactively after Task 10 lands, not inside autonomous execution.
- Conventional commits. Prefer an established library or framework feature over hand-rolling; name which one you used.

## Two findings from reading the existing code, before any task

**1. `todo.add` and friends are named `todo.add`, and that name cannot go on the wire.** OpenAI's function-calling schema requires tool names to match `^[a-zA-Z0-9_-]{1,64}$` — a dot is invalid, and other providers are similarly restrictive. Spec section 4 says "tool namespace theo app (`todo.add`)", which stays true as the *plugin-facing* name; Task 4 maps it to a wire-safe name and keeps an explicit dict for the reverse lookup rather than parsing the name back apart.

**2. `todo.list` is unbounded.** `apps/todo/service/tools.py`'s `todo_list` returns every task the user has. Through the REST layer 2a bounded that with pagination, but the tool path has no limit — a user with 500 tasks gets 500 objects injected into the model's context, on every turn that calls it. That is a cost and a context-window failure, not a style problem. Task 2 caps tool results at the platform level *and* Task 2 Step 8 bounds `todo.list` itself, which is the one plugin edit this plan makes for a reason other than cards.

## File Structure

```
server/
├── config.py                # MODIFY — llm_model, llm_api_key, agent_max_rounds, tool caps
├── main.py                  # MODIFY — include the agent router
├── models.py                # MODIFY — nothing; conversation models live in agent/
├── migrations/              # MODIFY — one migration for the new indexes
└── agent/                   # NEW
    ├── __init__.py
    ├── models.py            # Conversation, Message, ToolCallRecord documents
    ├── protocol.py          # ChatEvent, ChatCard, ChatRequest — the wire contract
    ├── registry.py          # ToolDef -> Pydantic AI Tool, wire-name mapping
    ├── dispatch.py          # validated tool invocation + result cap + card extraction
    ├── memory.py            # MemoryProvider protocol + NoopMemory
    ├── loop.py              # run_turn(): provider-agnostic agent loop
    └── api.py               # POST /v1/chat (SSE), conversation history

server/sdk/
└── tools.py                 # MODIFY — ToolDef gains params_model (validation)

apps/todo/service/
└── tools.py                 # MODIFY — bounded todo.list; a display card on todo.add

platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/
├── PlatformHttp.kt          # MODIFY — install(SSE)
└── generated/               # ChatEvent.kt etc. arrive here via codegen

app/src/main/kotlin/com/superin/app/
├── ChatApi.kt               # NEW — SSE client for /v1/chat
├── ChatViewModel.kt         # NEW — streaming state machine
└── ui/
    ├── ChatScreen.kt        # NEW — replaces ChatPlaceholderScreen
    └── ChatCard.kt          # NEW — card + deep-link into the plugin
```

---

### Task 1: Conversation storage

**Files:**
- Create: `server/agent/__init__.py`, `server/agent/models.py`
- Create: `server/migrations/20260903000000_chat_indexes.py`
- Test: `server/tests/test_agent_models.py`

**Interfaces:**
- Produces: `Conversation`, `Message`, `ToolCallRecord`; `AGENT_DOCUMENTS` list for Beanie init. Every later task reads and writes through these.
- Consumes: `UtcMillis`, `utc_now` (2a Task 7); `ScopedRepo` via `ctx.repo` (2a Task 8).

**Why storage first.** Spec section 4 requires the whole turn — message, tool calls, results — persisted server-side, and section 8 names that stored history as the raw material for sub-project 5's memory. Building the loop first and bolting on persistence afterwards is how tool calls end up unrecorded.

- [ ] **Step 1: Write the failing test**

`server/tests/test_agent_models.py`:

```python
import pytest
from beanie import init_beanie
from motor.motor_asyncio import AsyncIOMotorClient

from server.agent.models import AGENT_DOCUMENTS, Conversation, Message, ToolCallRecord
from server.config import Settings
from server.sdk import AppContext
from server.tests.conftest import TEST_DB


@pytest.fixture
async def agent_db(clean_db):
    client = AsyncIOMotorClient(Settings().mongodb_uri)
    await init_beanie(database=client[TEST_DB], document_models=AGENT_DOCUMENTS)
    yield
    client.close()


async def test_a_conversation_is_scoped_to_its_owner(agent_db):
    alice = AppContext(user_id="alice")
    bob = AppContext(user_id="bob")
    await alice.repo(Conversation).insert(title="mine")
    await bob.repo(Conversation).insert(title="theirs")

    mine = await alice.repo(Conversation).find().to_list()
    assert [c.title for c in mine] == ["mine"]


async def test_messages_carry_the_owner_so_they_can_be_scoped(agent_db):
    # Denormalizing user_id onto Message is what lets ctx.repo(Message)
    # work at all — without it, reading a conversation's messages would
    # require trusting a conversation_id supplied by the caller.
    alice = AppContext(user_id="alice")
    conversation = await alice.repo(Conversation).insert(title=None)
    await alice.repo(Message).insert(
        conversation_id=str(conversation.id), role="user", content="hi"
    )
    found = await alice.repo(Message).find().to_list()
    assert found[0].user_id == "alice"


async def test_another_users_conversation_id_yields_no_messages(agent_db):
    bob_conversation = await AppContext(user_id="bob").repo(Conversation).insert(title=None)
    await AppContext(user_id="bob").repo(Message).insert(
        conversation_id=str(bob_conversation.id), role="user", content="secret"
    )
    leaked = (
        await AppContext(user_id="alice")
        .repo(Message)
        .find(Message.conversation_id == str(bob_conversation.id))
        .to_list()
    )
    assert leaked == []


async def test_tool_calls_are_stored_structurally_not_as_text(agent_db):
    # Section 8: this is memory's raw material. A rendered string would be
    # useless for that.
    alice = AppContext(user_id="alice")
    conversation = await alice.repo(Conversation).insert(title=None)
    await alice.repo(Message).insert(
        conversation_id=str(conversation.id),
        role="assistant",
        content="done",
        tool_calls=[
            ToolCallRecord(
                tool="todo.add", args={"title": "milk"}, ok=True, result_summary="{...}"
            )
        ],
    )
    stored = (await alice.repo(Message).find().to_list())[0]
    assert stored.tool_calls[0].tool == "todo.add"
    assert stored.tool_calls[0].args == {"title": "milk"}


async def test_created_at_is_utc_aware(agent_db):
    conversation = await AppContext(user_id="alice").repo(Conversation).insert(title=None)
    assert conversation.created_at.tzinfo is not None
```

- [ ] **Step 2: Run to verify it fails**

Run: `uv run pytest server/tests/test_agent_models.py -v`
Expected: FAIL — `No module named 'server.agent'`

- [ ] **Step 3: Implement**

`server/agent/__init__.py`: empty.

`server/agent/models.py`:

```python
"""Conversation storage.

History is server-side (spec section 4): the phone is a view, not the record.
Two reasons this matters beyond convenience — a turn's tool calls are stored
structurally so sub-project 5's memory has something to read (section 8), and
a user switching devices keeps their conversations.

`user_id` is denormalized onto Message on purpose. Without it, listing a
conversation's messages would mean trusting a `conversation_id` from the
caller and doing a join to check ownership; with it, every read goes through
`ctx.repo(Message)` and carries the owner filter automatically.
"""

from typing import Any, Literal

from beanie import Document
from pydantic import BaseModel, Field
from pymongo import IndexModel

from server.sdk import UtcMillis, utc_now

Role = Literal["user", "assistant"]


class ToolCallRecord(BaseModel):
    tool: str
    args: dict[str, Any]
    ok: bool
    # A summary rather than the full payload: a tool can return a large list,
    # and the conversation document is read on every turn.
    result_summary: str


class Conversation(Document):
    user_id: str
    title: str | None = None
    created_at: UtcMillis = Field(default_factory=utc_now)
    updated_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "conversations"
        indexes = [
            IndexModel([("user_id", 1), ("updated_at", -1), ("_id", -1)]),
        ]


class Message(Document):
    user_id: str
    conversation_id: str
    role: Role
    content: str = ""
    tool_calls: list[ToolCallRecord] = Field(default_factory=list)
    created_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "messages"
        indexes = [
            IndexModel([("user_id", 1), ("conversation_id", 1), ("created_at", 1), ("_id", 1)]),
        ]


AGENT_DOCUMENTS = [Conversation, Message]
```

Note there is no `role="tool"`: a tool call belongs to the assistant turn that made it, recorded in `tool_calls`. A separate tool role would give two places to look for the same fact.

- [ ] **Step 4: Register the documents**

In `server/main.py`, extend the document list handed to Beanie:

```python
from server.agent.models import AGENT_DOCUMENTS
```

```python
    app.state.plugin_documents = registry.all_documents() + AGENT_DOCUMENTS
```

`plugin_documents` is now a misnomer for a list holding core documents too; rename it to `app.state.extra_documents` and update `server/db.py`'s `getattr(app.state, "plugin_documents", [])` to match, in the same commit.

- [ ] **Step 5: Add the migration**

`server/migrations/20260903000000_chat_indexes.py`, following the pattern from 2a Task 5:

```python
"""Create the chat indexes on an existing deployment.

Beanie creates a Document's declared indexes on `init_beanie`, so a fresh
deployment needs nothing. This exists for one that is already running: the
index build on a populated `messages` collection should be a deliberate,
observable step rather than a side effect of the next deploy's startup.
"""

from beanie import free_fall_migration

from server.agent.models import Conversation, Message


class Forward:
    @free_fall_migration(document_models=[Conversation, Message])
    async def create_indexes(self, session):
        await Conversation.get_motor_collection().create_index(
            [("user_id", 1), ("updated_at", -1), ("_id", -1)]
        )
        await Message.get_motor_collection().create_index(
            [("user_id", 1), ("conversation_id", 1), ("created_at", 1), ("_id", 1)]
        )


class Backward:
    @free_fall_migration(document_models=[Conversation, Message])
    async def drop_indexes(self, session):
        await Conversation.get_motor_collection().drop_index(
            [("user_id", 1), ("updated_at", -1), ("_id", -1)]
        )
        await Message.get_motor_collection().drop_index(
            [("user_id", 1), ("conversation_id", 1), ("created_at", 1), ("_id", 1)]
        )
```

- [ ] **Step 6: Run and commit**

```bash
uv run pytest server/tests/test_agent_models.py -v
uv run pytest -v
```

```bash
git add server/agent server/main.py server/db.py server/migrations server/tests/test_agent_models.py
git commit -m "feat(agent): server-side conversation storage"
```

---

### Task 2: Validated tool dispatch (discharges the section 11 tool-argument gap)

**Files:**
- Modify: `server/sdk/tools.py`
- Create: `server/agent/dispatch.py`
- Modify: `server/config.py`
- Modify: `apps/todo/service/tools.py`
- Test: `server/tests/test_tool_dispatch.py`, and the existing `server/tests/test_tools.py`

**Interfaces:**
- Produces: `ToolDef.params_model: type[BaseModel]`; `dispatch(tool_def, ctx, raw_args) -> DispatchResult` where `DispatchResult` has `payload: Any`, `card: ChatCard | None`, `ok: bool`, `error_code: str | None`. Task 4 wraps this; Task 5 records it.
- Consumes: `AppContext`, `ChatCard` (Task 3's protocol module — write `protocol.py` first if the implementer prefers; the import is one-directional).

**The gap being closed** (spec section 11, verbatim): *"`ToolDef.params_schema` đã được build nhưng chưa có gì validate argument thực tế của một tool call theo đúng schema đó — một lệnh gọi tool có thể vượt qua giới hạn mà schema quảng cáo."* The schema is currently built by `create_model(...).model_json_schema()` and the model itself is **thrown away**. Keeping it turns validation from a thing we would have to write into a thing we already have.

This matters more with an LLM than with a REST client: the arguments come from a language model, so a `title` of 50,000 characters or a missing required field is a normal Tuesday, not an attack.

- [ ] **Step 1: Write the failing test**

`server/tests/test_tool_dispatch.py`:

```python
import pytest

from server.agent.dispatch import dispatch
from server.sdk import AppContext, tool


@tool("t.echo", "echo a bounded string")
async def echo(ctx: AppContext, text: str, times: int = 1) -> dict:
    return {"text": text * times}


@tool("t.card", "return a display card")
async def with_card(ctx: AppContext) -> dict:
    return {"value": 1, "display": {"app_id": "todo", "title": "Card title"}}


@tool("t.boom", "always fails")
async def boom(ctx: AppContext) -> dict:
    raise LookupError("no such thing")


@tool("t.big", "returns a lot")
async def big(ctx: AppContext) -> list[dict]:
    return [{"i": i, "pad": "x" * 200} for i in range(500)]


CTX = AppContext(user_id="u1")


async def test_valid_arguments_reach_the_tool():
    result = await dispatch(echo.__tool__, CTX, {"text": "ab", "times": 2})
    assert result.ok
    assert result.payload == {"text": "abab"}


async def test_a_missing_required_argument_is_refused_before_the_tool_runs():
    result = await dispatch(echo.__tool__, CTX, {})
    assert not result.ok
    assert result.error_code == "tool_invalid_arguments"
    # The tool must not have been entered at all.
    assert result.payload is None


async def test_a_wrong_typed_argument_is_coerced_or_refused_not_passed_through():
    # The concrete hole: nothing checked the LLM's arguments against the
    # schema the tool advertised.
    result = await dispatch(echo.__tool__, CTX, {"text": "a", "times": "not-an-int"})
    assert not result.ok
    assert result.error_code == "tool_invalid_arguments"


async def test_an_unexpected_argument_does_not_reach_the_tool():
    result = await dispatch(echo.__tool__, CTX, {"text": "a", "nonsense": True})
    # Either refused or dropped — but never forwarded as a kwarg, which
    # would be a TypeError surfacing as an opaque 500.
    if result.ok:
        assert result.payload == {"text": "a"}
    else:
        assert result.error_code == "tool_invalid_arguments"


async def test_a_display_key_becomes_a_card_and_leaves_the_payload():
    result = await dispatch(with_card.__tool__, CTX, {})
    assert result.card is not None
    assert result.card.title == "Card title"
    # The model must not see the card: it is UI, not information.
    assert result.payload == {"value": 1}


async def test_a_tool_exception_is_a_structured_failure_not_a_crash():
    # Spec section 4: a tool raising must not kill the chat turn; the model
    # gets a structured error and decides what to do.
    result = await dispatch(boom.__tool__, CTX, {})
    assert not result.ok
    assert result.error_code == "tool_failed"
    assert "no such thing" not in str(result.payload or "")


async def test_an_oversized_result_is_capped():
    result = await dispatch(big.__tool__, CTX, {}, max_result_chars=2_000)
    assert result.ok
    assert result.truncated
    assert len(result.serialized) <= 2_000 + 200  # cap plus the notice


async def test_a_result_within_the_cap_is_not_marked_truncated():
    result = await dispatch(echo.__tool__, CTX, {"text": "a"}, max_result_chars=2_000)
    assert not result.truncated
```

- [ ] **Step 2: Run to verify it fails**

Run: `uv run pytest server/tests/test_tool_dispatch.py -v`
Expected: FAIL — `No module named 'server.agent.dispatch'`

- [ ] **Step 3: Keep the params model instead of discarding it**

In `server/sdk/tools.py`, change `_params_schema` to `_params_model` and store both on `ToolDef`:

```python
@dataclass
class ToolDef:
    name: str
    description: str
    fn: Callable
    params_model: type[BaseModel]

    @property
    def params_schema(self) -> dict[str, Any]:
        """JSON schema advertised to the model. Derived from params_model so
        the schema and the validation can never disagree — they used to be
        able to, because the model was built and then thrown away."""
        return self.params_model.model_json_schema()
```

```python
def _params_model(fn: Callable) -> type[BaseModel]:
    sig = inspect.signature(fn, eval_str=True)
    params = list(sig.parameters.values())
    if not params or params[0].name != "ctx":
        raise TypeError(f"tool {fn.__name__} must take ctx as its first parameter")
    fields: dict[str, Any] = {}
    for param in params[1:]:  # bỏ tham số ctx
        annotation = param.annotation if param.annotation is not inspect.Parameter.empty else str
        default = param.default if param.default is not inspect.Parameter.empty else ...
        fields[param.name] = (annotation, default)
    return create_model(f"{fn.__name__}_params", **fields)


def tool(name: str, description: str):
    def deco(fn: Callable) -> Callable:
        fn.__tool__ = ToolDef(
            name=name, description=description, fn=fn, params_model=_params_model(fn)
        )
        return fn

    return deco
```

`params_schema` stays a `ToolDef` attribute from the caller's point of view, so `server/tests/test_tools.py` and `server/store.py` keep working. Run them to confirm rather than assuming.

- [ ] **Step 4: Implement dispatch**

`server/agent/dispatch.py`:

```python
"""Invoke a plugin tool on behalf of the model.

Three jobs the agent loop must not have to think about:

1. **Validate arguments** against the tool's own params model. The arguments
   come from a language model, so a missing required field or a wildly wrong
   type is routine. Before this existed, `ToolDef.params_schema` advertised
   a contract nothing enforced (spec section 11).
2. **Never let a tool failure kill the turn.** A raising tool becomes a
   structured error the model can read and react to (spec section 4).
3. **Bound the result.** A tool can return an unbounded list; injecting all
   of it into the model's context costs money and can exceed the window.
"""

import json
from dataclasses import dataclass
from typing import Any

from pydantic import ValidationError

from server.agent.protocol import ChatCard
from server.logging_config import get_logger
from server.sdk import AppContext, ToolDef

logger = get_logger(__name__)

DEFAULT_MAX_RESULT_CHARS = 8_000


@dataclass
class DispatchResult:
    ok: bool
    payload: Any = None
    serialized: str = ""
    card: ChatCard | None = None
    error_code: str | None = None
    truncated: bool = False


def _serialize(payload: Any, max_chars: int) -> tuple[str, bool]:
    text = json.dumps(payload, ensure_ascii=False, default=str)
    if len(text) <= max_chars:
        return text, True
    # Truncate the serialized form rather than the payload: the payload's
    # shape is the tool's business, and a half-removed list is more
    # confusing to a model than an explicit notice.
    return (
        text[:max_chars] + f'… [truncated at {max_chars} characters]',
        False,
    )


async def dispatch(
    tool_def: ToolDef,
    ctx: AppContext,
    raw_args: dict[str, Any],
    max_result_chars: int = DEFAULT_MAX_RESULT_CHARS,
) -> DispatchResult:
    try:
        validated = tool_def.params_model.model_validate(raw_args)
    except ValidationError as exc:
        # Log the detail, tell the model only that its arguments were wrong
        # plus which fields — enough to retry, without echoing back data.
        fields = [".".join(str(p) for p in e["loc"]) for e in exc.errors()]
        logger.info("tool_invalid_arguments", tool=tool_def.name, fields=fields)
        payload = {"error": "invalid_arguments", "fields": fields}
        serialized, _ = _serialize(payload, max_result_chars)
        return DispatchResult(
            ok=False, error_code="tool_invalid_arguments", serialized=serialized
        )

    try:
        result = await tool_def.fn(ctx, **validated.model_dump())
    except Exception as exc:
        # Structured, and deliberately without the exception message: a
        # tool's message can carry another user's data or internal detail,
        # and it would go straight into the model's context and from there
        # into the reply text.
        logger.exception("tool_failed", tool=tool_def.name)
        payload = {"error": "tool_failed", "tool": tool_def.name}
        serialized, _ = _serialize(payload, max_result_chars)
        return DispatchResult(ok=False, error_code="tool_failed", serialized=serialized)

    card = None
    if isinstance(result, dict) and "display" in result:
        # A tool opts into a card by adding a `display` key. The platform
        # takes it out before the model sees the result: a card is UI, and
        # feeding it back to the model wastes context and invites it to
        # describe the card instead of the fact.
        raw_card = result.pop("display")
        try:
            card = ChatCard.model_validate(raw_card)
        except ValidationError:
            logger.warning("tool_bad_display", tool=tool_def.name)

    serialized, fit = _serialize(result, max_result_chars)
    return DispatchResult(
        ok=True, payload=result, serialized=serialized, card=card, truncated=not fit
    )
```

- [ ] **Step 5: Add the cap to config**

In `server/config.py`:

```python
    tool_max_result_chars: int = 8_000
```

- [ ] **Step 6: Run to verify it passes**

Run: `uv run pytest server/tests/test_tool_dispatch.py server/tests/test_tools.py -v`
Expected: PASS. `test_tools.py` exercises `params_schema`, which is now a property — if it fails, the property's output differs from the old dict and that difference needs explaining, not papering over.

- [ ] **Step 7: Bound `todo.list` and give `todo.add` a card**

In `apps/todo/service/tools.py` — the only plugin edit this plan makes, for the reason given in the findings section above:

```python
@tool(
    "todo.add",
    "Thêm một task mới vào danh sách việc cần làm",
)
async def todo_add(ctx: AppContext, title: TaskTitle) -> dict:
    task = await ctx.repo(TodoTask).insert(title=title)
    out = to_out(task).model_dump(mode="json")
    # `display` is stripped by the platform before the model sees this and
    # rendered as a card in chat; tapping it opens the Todo screen.
    out["display"] = {"app_id": "todo", "title": task.title, "subtitle": "Đã thêm"}
    return out


@tool(
    "todo.list",
    "Liệt kê các task; mặc định chỉ task chưa xong. limit tối đa 50.",
)
async def todo_list(ctx: AppContext, include_done: bool = False, limit: int = 20) -> list[dict]:
    # Bounded on purpose: an unbounded list goes straight into the model's
    # context on every turn that calls this.
    capped = max(1, min(limit, 50))
    query = ctx.repo(TodoTask).find()
    if not include_done:
        query = query.find(TodoTask.done == False)  # noqa: E712
    tasks = await query.sort("-created_at", "-_id").limit(capped).to_list()
    return [to_out(t).model_dump(mode="json") for t in tasks]
```

`todo_complete` keeps its behaviour; only its `TodoTask.get`/ownership check moves to `ctx.repo(TodoTask).get(task_id)`, which 2a Task 8 already required.

- [ ] **Step 8: Verify isolation still holds and commit**

```bash
uv run pytest -v
uv run python tools/lint/check_isolation.py
uv run python tools/codegen/generate.py && git status --porcelain
```

Expected: green; lint exit 0 (it proves the tool file goes through `ctx.repo`); codegen clean.

```bash
git add server/sdk/tools.py server/agent/dispatch.py server/config.py apps/todo/service/tools.py server/tests
git commit -m "feat(agent): validate tool arguments and bound tool results"
```

---

### Task 3: Wire protocol and the memory seam

**Files:**
- Create: `server/agent/protocol.py`, `server/agent/memory.py`
- Test: `server/tests/test_agent_protocol.py`, `server/tests/test_memory.py`

**Interfaces:**
- Produces: `ChatRequest`, `ChatCard`, `ChatEvent` (+ helper constructors); `MemoryProvider` protocol and `NoopMemory`. Task 7 streams `ChatEvent`; Tasks 9-11 consume the generated Kotlin.
- Consumes: nothing.

**One flat event model, not a discriminated union.** A `Union[TextDelta, ToolStarted, …]` is the natural Python shape, but openapi-generator's Kotlin output for a `oneOf` is a sealed-class approximation that varies by version and does not round-trip cleanly with kotlinx-serialization. Since "backend is the source of truth for generated types" is a project rule with a CI gate behind it, the wire model has to be one that generates cleanly. So: one model, a `type` discriminator, and nullable fields per variant. The Kotlin side switches on `type`.

**`ChatCard` carries no URL.** The card names the `app_id`; the client turns that into a route with `AppRegistry.routeOf(appId)` from 2b. The backend has no business knowing the client's route strings, and if it encoded them, 2b's route change would have silently broken every stored card.

- [ ] **Step 1: Write the failing test**

`server/tests/test_agent_protocol.py`:

```python
import json

from server.agent.protocol import ChatCard, ChatEvent, ChatRequest


def test_a_text_event_carries_only_text():
    event = ChatEvent.text("xin ")
    assert event.type == "text"
    assert event.text == "xin "
    # exclude_none keeps the stream small: this is sent once per token.
    assert json.loads(event.to_sse_data()) == {"type": "text", "text": "xin "}


def test_a_card_event_names_an_app_not_a_url():
    # The client owns route strings (AppRegistry.routeOf); a URL here would
    # have been silently invalidated by 2b's route change.
    event = ChatEvent.card(ChatCard(app_id="todo", title="Mua sữa"))
    payload = json.loads(event.to_sse_data())
    assert payload["card"]["app_id"] == "todo"
    assert "url" not in payload["card"]
    assert "route" not in payload["card"]


def test_an_error_event_carries_a_code_not_prose():
    event = ChatEvent.error("quota_exceeded")
    assert json.loads(event.to_sse_data()) == {
        "type": "error",
        "error_code": "quota_exceeded",
    }


def test_a_done_event_names_the_persisted_message():
    # The client needs this to reconcile its optimistic local message with
    # the stored one.
    event = ChatEvent.done(message_id="abc", conversation_id="conv1")
    payload = json.loads(event.to_sse_data())
    assert payload["message_id"] == "abc"
    assert payload["conversation_id"] == "conv1"


def test_every_event_type_is_constructible_and_flat():
    # Guards the codegen constraint: if a variant ever becomes a nested
    # union, the generated Kotlin stops being one data class.
    for event in (
        ChatEvent.text("a"),
        ChatEvent.tool_started("todo.add"),
        ChatEvent.tool_finished("todo.add", ok=True),
        ChatEvent.card(ChatCard(app_id="todo", title="t")),
        ChatEvent.done(message_id="m", conversation_id="c"),
        ChatEvent.error("internal_error"),
    ):
        payload = json.loads(event.to_sse_data())
        assert all(not isinstance(v, dict) for k, v in payload.items() if k != "card")


def test_a_chat_request_without_a_conversation_id_starts_a_new_one():
    assert ChatRequest(message="hi").conversation_id is None


def test_an_empty_message_is_rejected():
    import pytest
    from pydantic import ValidationError

    with pytest.raises(ValidationError):
        ChatRequest(message="   ")
```

`server/tests/test_memory.py`:

```python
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
```

- [ ] **Step 2: Run to verify they fail**

Run: `uv run pytest server/tests/test_agent_protocol.py server/tests/test_memory.py -v`
Expected: FAIL — modules do not exist.

- [ ] **Step 3: Implement the protocol**

`server/agent/protocol.py`:

```python
"""The chat wire contract.

Deliberately ONE flat model with a `type` discriminator rather than a union
of per-variant models. The natural Python shape would be
`Union[TextDelta, ToolStarted, ...]`, but openapi-generator's Kotlin output
for a `oneOf` is a version-dependent sealed-class approximation that does not
round-trip cleanly with kotlinx-serialization — and "the backend generates the
client's types" is a project rule with a CI gate behind it. A shape that
generates cleanly wins over a shape that reads better in Python.
"""

from typing import Literal

from pydantic import BaseModel, Field, field_validator

EventType = Literal["text", "tool_started", "tool_finished", "card", "done", "error"]


class ChatRequest(BaseModel):
    message: str = Field(min_length=1, max_length=4_000)
    conversation_id: str | None = None

    @field_validator("message")
    @classmethod
    def _not_blank(cls, value: str) -> str:
        stripped = value.strip()
        if not stripped:
            raise ValueError("message must not be blank")
        return stripped


class ChatCard(BaseModel):
    """A tappable result in the chat stream.

    Names an app rather than a URL: the client derives the destination with
    AppRegistry.routeOf(app_id). The backend does not know the client's route
    strings, and should not — 2b changed them.
    """

    app_id: str
    title: str
    subtitle: str | None = None


class ChatEvent(BaseModel):
    type: EventType
    text: str | None = None
    tool: str | None = None
    ok: bool | None = None
    card: ChatCard | None = None
    message_id: str | None = None
    conversation_id: str | None = None
    error_code: str | None = None

    def to_sse_data(self) -> str:
        # exclude_none because this is emitted once per streamed token; the
        # difference between 8 null fields and 0 is most of the payload.
        return self.model_dump_json(exclude_none=True)

    @classmethod
    def text_delta(cls, value: str) -> "ChatEvent":
        return cls(type="text", text=value)

    # `text` shadows the field name, so the constructor is aliased for
    # readability at call sites while the field keeps its wire name.
    text_ = text_delta

    @classmethod
    def tool_started(cls, tool: str) -> "ChatEvent":
        return cls(type="tool_started", tool=tool)

    @classmethod
    def tool_finished(cls, tool: str, ok: bool) -> "ChatEvent":
        return cls(type="tool_finished", tool=tool, ok=ok)

    @classmethod
    def card_event(cls, card: ChatCard) -> "ChatEvent":
        return cls(type="card", card=card)

    @classmethod
    def done(cls, message_id: str, conversation_id: str) -> "ChatEvent":
        return cls(type="done", message_id=message_id, conversation_id=conversation_id)

    @classmethod
    def error(cls, code: str) -> "ChatEvent":
        return cls(type="error", error_code=code)
```

A naming collision to resolve rather than work around: a classmethod cannot be called `text` while a field is called `text`. Name the constructors `text_delta` and `card_event`, and update the test's `ChatEvent.text(...)` / `ChatEvent.card(...)` calls to match — the test was written before this was noticed, and the field names are the ones that matter because they are the wire contract.

- [ ] **Step 4: Implement the memory seam**

`server/agent/memory.py`:

```python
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
```

- [ ] **Step 5: Run and commit**

```bash
uv run pytest server/tests/test_agent_protocol.py server/tests/test_memory.py -v
```

```bash
git add server/agent server/tests
git commit -m "feat(agent): chat wire protocol and the memory seam"
```

---

### Task 4: Plugin tools as an agent toolset

**Files:**
- Create: `server/agent/registry.py`
- Modify: `server/config.py`
- Test: `server/tests/test_agent_registry.py`

**Interfaces:**
- Produces: `wire_name(tool_name: str) -> str`; `build_toolset(tool_defs, ctx, max_result_chars) -> tuple[list[Tool], dict[str, ToolDef]]`. Task 5's loop consumes both.
- Consumes: `dispatch` (Task 2), `ToolDef`.

**Step 1 verifies the library API before any code is written**, because two things here depend on Pydantic AI's surface and a plan that guesses at them is worse than one that says so.

- [ ] **Step 1: Add the dependency and confirm the two APIs this task needs**

```bash
uv add "pydantic-ai-slim[openai]"
```

`pydantic-ai-slim` rather than `pydantic-ai`: the full package pulls every provider's SDK, and this project uses exactly one cheap model behind one config value.

Then confirm, and write what you found into the task report:

```bash
uv run python -c "
import pydantic_ai, inspect
from pydantic_ai import Agent
from pydantic_ai.tools import Tool
print('pydantic_ai', pydantic_ai.__version__)
print('Tool.from_schema:', hasattr(Tool, 'from_schema'))
print('Agent.iter:', hasattr(Agent, 'iter'))
print('Agent.run_stream:', hasattr(Agent, 'run_stream'))
print('Agent.override:', hasattr(Agent, 'override'))
from pydantic_ai.models.function import FunctionModel; print('FunctionModel ok')
from pydantic_ai.models.test import TestModel; print('TestModel ok')
"
```

- If `Tool.from_schema` exists, use it: we already hold `params_model`, so handing over an explicit schema is the direct route.
- If it does not, build a wrapper whose `__signature__` is the tool's own signature with `ctx` replaced by `RunContext`, which is what Pydantic AI's schema extraction reads. Step 3 shows this form, since it works either way.
- `Agent.iter` is what Task 5 needs for per-node streaming; if it is absent in the pinned version, Task 5 falls back to `run_stream` and says so.

**Do not proceed past this step without recording the actual output.** Everything after it is conditional on these answers.

- [ ] **Step 2: Write the failing test**

`server/tests/test_agent_registry.py`:

```python
import re

from server.agent.registry import build_toolset, wire_name
from server.sdk import AppContext, tool


@tool("todo.add", "add a task")
async def todo_add(ctx: AppContext, title: str) -> dict:
    return {"title": title, "user": ctx.user_id}


@tool("expense.log", "log an expense")
async def expense_log(ctx: AppContext, amount: int, note: str = "") -> dict:
    return {"amount": amount, "note": note}


def test_wire_names_satisfy_the_provider_pattern():
    # OpenAI requires ^[a-zA-Z0-9_-]{1,64}$ for a function name, so the dot
    # in "todo.add" cannot go on the wire. This is the concrete reason this
    # mapping exists.
    for name in ("todo.add", "expense.log"):
        assert re.fullmatch(r"[a-zA-Z0-9_-]{1,64}", wire_name(name)), name


def test_wire_names_stay_unique_across_apps():
    assert wire_name("todo.add") != wire_name("expense.add")


def test_the_reverse_map_resolves_a_wire_name_to_its_tool():
    # A dict, not string parsing: app ids and tool names both allow
    # underscores, so splitting a wire name back apart is ambiguous.
    _, by_wire = build_toolset([todo_add.__tool__], AppContext(user_id="u1"), 8_000)
    assert by_wire[wire_name("todo.add")].name == "todo.add"


def test_the_schema_handed_to_the_model_comes_from_the_params_model():
    tools, _ = build_toolset([expense_log.__tool__], AppContext(user_id="u1"), 8_000)
    schema = expense_log.__tool__.params_schema
    assert set(schema["properties"]) == {"amount", "note"}
    # ctx is the platform's, not the model's, and must never be advertised.
    assert "ctx" not in schema["properties"]
    assert len(tools) == 1


async def test_a_tool_call_receives_the_request_context_not_a_model_supplied_one():
    # The user identity comes from the request, never from the model. If the
    # model could supply it, a prompt could read another user's data.
    _, by_wire = build_toolset([todo_add.__tool__], AppContext(user_id="u1"), 8_000)
    from server.agent.dispatch import dispatch

    result = await dispatch(by_wire[wire_name("todo.add")], AppContext(user_id="u1"), {"title": "x"})
    assert result.payload["user"] == "u1"
```

- [ ] **Step 3: Implement**

`server/agent/registry.py`:

```python
"""Turn the plugin tool registry into an agent toolset.

A plugin declares tools with `@tool("todo.add", ...)` and knows nothing about
the agent — that is the isolation guarantee, and this module is what preserves
it.

Two things happen here:

1. **Wire naming.** Providers restrict function names (OpenAI:
   `^[a-zA-Z0-9_-]{1,64}$`), so the plugin-facing `todo.add` cannot go on the
   wire. It becomes `todo__add`, and a dict maps back — not string splitting,
   because both app ids and tool names may contain underscores, which makes
   splitting ambiguous.
2. **Context injection.** The tool's first parameter is the platform's
   `AppContext`, carrying the authenticated user. It is removed from the
   schema the model sees and supplied from the request, so no prompt can
   choose whose data a tool reads.
"""

import inspect
from typing import Any

from pydantic_ai import RunContext
from pydantic_ai.tools import Tool

from server.agent.dispatch import dispatch
from server.sdk import AppContext, ToolDef


def wire_name(tool_name: str) -> str:
    return tool_name.replace(".", "__")


def build_toolset(
    tool_defs: list[ToolDef],
    ctx: AppContext,
    max_result_chars: int,
) -> tuple[list[Tool], dict[str, ToolDef]]:
    """Toolset for one request, plus a wire-name -> ToolDef map.

    Built per request because `ctx` is per request. Sharing one toolset
    across users would mean a captured identity, which is the failure mode
    worth paying an object allocation to make impossible.
    """
    tools: list[Tool] = []
    by_wire: dict[str, ToolDef] = {}

    for tool_def in tool_defs:
        name = wire_name(tool_def.name)
        if name in by_wire:
            # wire_name is not injective ("todo.add" and "todo__add" both map
            # to "todo__add"). Silently overwriting would hand Agent two
            # identically-named tools and break every tool call for that user,
            # so fail loudly at build time naming both sides.
            raise ValueError(
                f"tool name collision on the wire: {by_wire[name].name!r} and "
                f"{tool_def.name!r} both map to {name!r}"
            )
        by_wire[name] = tool_def
        tools.append(_as_agent_tool(tool_def, name, ctx, max_result_chars))

    return tools, by_wire


def _as_agent_tool(
    tool_def: ToolDef, name: str, ctx: AppContext, max_result_chars: int
) -> Tool:
    # No `RunContext` parameter, and `takes_ctx` stays False below: this
    # wrapper never reads pydantic-ai's context, only the request's own `ctx`,
    # closed over above. A wrapper with zero named parameters cannot be broken
    # by a plugin tool that declares a same-named parameter of its own — every
    # model kwarg lands in `**kwargs` and can never double-bind.
    async def call(**kwargs: Any) -> str:
        # Returns the serialized form, capped: this string goes into the
        # model's context, so its size is a cost and a context-window
        # concern, not a formatting detail. dispatch() also turns a raising
        # tool into a structured error so one bad tool cannot end the turn.
        result = await dispatch(tool_def, ctx, kwargs, max_result_chars=max_result_chars)
        return result.serialized

    # `tool_def.params_model` already excludes `ctx` (server/sdk/tools.py), so
    # the advertised schema is exactly the tool's declared parameters.
    return Tool.from_schema(
        call, name=name, description=tool_def.description,
        json_schema=tool_def.params_schema,
    )
```

> **Amended 2026-09-04, after Task 4's review (fix `d73e8bd`).** As first written this
> block patched `__signature__` with a leading `run_ctx: RunContext[Any]` parameter and
> passed `takes_ctx=True`. That shipped, and the late review found it **Critical**: a
> plugin tool legitimately declaring its own parameter named `run_ctx` made the model
> send `run_ctx=...`, which double-bound and raised an unhandled `TypeError` before
> `dispatch()`'s error isolation could run — breaking the global constraint that *a
> plugin must need zero changes to be usable from chat*. Picking a rarer parameter name
> would only have narrowed the window, so the parameter is gone entirely: pydantic-ai
> passes `RunContext` positionally and `takes_ctx` only controls whether it is prepended
> (verified in `pydantic_ai/_function_schema.py`, 2.37.0), so with `takes_ctx` unset the
> wrapper is invoked as `call(**kwargs)` and the collision is impossible by construction.
> `Tool.from_schema` (the Step 1 probe confirmed it exists) replaces the signature
> patching, which is why `inspect` and `RunContext` are no longer needed here.

- [ ] **Step 4: Add the model config**

In `server/config.py`:

```python
    # One cheap model for every user — premium buys more messages, not a
    # better model (spec section 5). Provider-prefixed so switching provider
    # is a config change: "openai:gpt-4o-mini", "groq:llama-3.1-8b-instant", …
    llm_model: str = "openai:gpt-4o-mini"
    llm_api_key: str = ""
    agent_max_rounds: int = 10
    agent_system_prompt: str = (
        "Bạn là trợ lý của Superin. Dùng tool khi cần thao tác dữ liệu của user. "
        "Trả lời ngắn gọn."
    )
```

Add to `.env.example`:

```bash
# The one model every user gets. Provider prefix selects the provider.
# SUPERIN_LLM_MODEL=openai:gpt-4o-mini
# SUPERIN_LLM_API_KEY=sk-...
# SUPERIN_AGENT_MAX_ROUNDS=10
```

- [ ] **Step 5: Run and commit**

```bash
uv run pytest server/tests/test_agent_registry.py -v
uv run python tools/codegen/generate.py && git status --porcelain
```

The codegen check matters here: `create_app()` now imports Pydantic AI at module load, and codegen calls `app.openapi()` with no API key and no database. If that import or `create_app` needs a key, this fails — and it must not, because CI generates types without secrets.

```bash
git add server/agent/registry.py server/config.py .env.example pyproject.toml uv.lock server/tests
git commit -m "feat(agent): expose plugin tools as an agent toolset"
```

---

### Task 5: The agent loop

**Files:**
- Create: `server/agent/loop.py`
- Test: `server/tests/test_agent_loop.py`

**Interfaces:**
- Produces: `async def run_turn(ctx, request, tool_defs, settings, memory, model=None) -> AsyncIterator[ChatEvent]` — an async generator of events that also persists the turn before yielding `done`. Task 7 wraps it in SSE.
- Consumes: `build_toolset` (Task 4), `Conversation`/`Message` (Task 1), `MemoryProvider` (Task 3), `ChatEvent` (Task 3).

**Every test here uses a fake model.** Pydantic AI ships `FunctionModel` (you script the responses) and `TestModel` (it calls every tool once). That is the whole of spec section 7's "fake LLM" requirement, and it means these tests are free, offline and deterministic.

- [ ] **Step 1: Write the failing test**

`server/tests/test_agent_loop.py`:

```python
import pytest
from beanie import init_beanie
from motor.motor_asyncio import AsyncIOMotorClient
from pydantic_ai.messages import ModelMessage, ModelResponse, TextPart, ToolCallPart
from pydantic_ai.models.function import AgentInfo, FunctionModel

from server.agent.memory import NoopMemory
from server.agent.models import AGENT_DOCUMENTS, Conversation, Message
from server.agent.protocol import ChatRequest
from server.agent.registry import wire_name
from server.agent.loop import run_turn
from server.config import Settings
from server.sdk import AppContext, tool
from server.tests.conftest import TEST_DB

CTX = AppContext(user_id="u1")


@tool("todo.add", "add a task")
async def todo_add(ctx: AppContext, title: str) -> dict:
    return {"id": "t1", "title": title, "display": {"app_id": "todo", "title": title}}


@tool("todo.boom", "always fails")
async def todo_boom(ctx: AppContext) -> dict:
    raise RuntimeError("kaboom")


@pytest.fixture
async def agent_db(clean_db):
    client = AsyncIOMotorClient(Settings().mongodb_uri)
    await init_beanie(database=client[TEST_DB], document_models=AGENT_DOCUMENTS)
    yield
    client.close()


def _replies(*scripted):
    """FunctionModel that returns each scripted response in turn."""
    calls = {"n": 0}

    def respond(messages: list[ModelMessage], info: AgentInfo) -> ModelResponse:
        index = min(calls["n"], len(scripted) - 1)
        calls["n"] += 1
        return scripted[index]

    return FunctionModel(respond)


async def _collect(events):
    return [event async for event in events]


async def test_a_text_only_turn_streams_text_then_done(agent_db):
    model = _replies(ModelResponse(parts=[TextPart("Xin chào")]))
    events = await _collect(
        run_turn(CTX, ChatRequest(message="hi"), [], Settings(), NoopMemory(), model=model)
    )
    assert [e.type for e in events] == ["text", "done"]
    assert "".join(e.text or "" for e in events) == "Xin chào"


async def test_a_tool_call_emits_started_finished_and_a_card(agent_db):
    model = _replies(
        ModelResponse(parts=[ToolCallPart(wire_name("todo.add"), {"title": "Mua sữa"})]),
        ModelResponse(parts=[TextPart("Đã thêm")]),
    )
    events = await _collect(
        run_turn(
            CTX,
            ChatRequest(message="thêm mua sữa"),
            [todo_add.__tool__],
            Settings(),
            NoopMemory(),
            model=model,
        )
    )
    types = [e.type for e in events]
    assert "tool_started" in types
    assert "tool_finished" in types
    assert "card" in types
    card = next(e for e in events if e.type == "card")
    assert card.card.title == "Mua sữa"


async def test_a_failing_tool_does_not_end_the_turn(agent_db):
    # Spec section 4: the model gets a structured error and carries on.
    model = _replies(
        ModelResponse(parts=[ToolCallPart(wire_name("todo.boom"), {})]),
        ModelResponse(parts=[TextPart("Xin lỗi, không thực hiện được")]),
    )
    events = await _collect(
        run_turn(
            CTX,
            ChatRequest(message="x"),
            [todo_boom.__tool__],
            Settings(),
            NoopMemory(),
            model=model,
        )
    )
    assert events[-1].type == "done"
    finished = next(e for e in events if e.type == "tool_finished")
    assert finished.ok is False
    assert any(e.type == "text" for e in events)


async def test_the_round_cap_is_enforced(agent_db):
    # A model that only ever calls tools must not loop forever.
    model = _replies(ModelResponse(parts=[ToolCallPart(wire_name("todo.add"), {"title": "x"})]))
    settings = Settings(agent_max_rounds=3)
    events = await _collect(
        run_turn(
            CTX, ChatRequest(message="x"), [todo_add.__tool__], settings, NoopMemory(), model=model
        )
    )
    assert sum(1 for e in events if e.type == "tool_started") <= 3
    # And it still terminates with an event the client can act on.
    assert events[-1].type in {"done", "error"}


async def test_the_turn_is_persisted_with_its_tool_calls(agent_db):
    model = _replies(
        ModelResponse(parts=[ToolCallPart(wire_name("todo.add"), {"title": "Mua sữa"})]),
        ModelResponse(parts=[TextPart("Đã thêm")]),
    )
    events = await _collect(
        run_turn(
            CTX,
            ChatRequest(message="thêm mua sữa"),
            [todo_add.__tool__],
            Settings(),
            NoopMemory(),
            model=model,
        )
    )
    done = events[-1]
    stored = await CTX.repo(Message).find().sort("created_at").to_list()
    assert [m.role for m in stored] == ["user", "assistant"]
    assert stored[0].content == "thêm mua sữa"
    assert stored[1].tool_calls[0].tool == "todo.add"
    assert str(stored[1].id) == done.message_id


async def test_an_existing_conversation_is_continued_not_duplicated(agent_db):
    first = await _collect(
        run_turn(
            CTX,
            ChatRequest(message="one"),
            [],
            Settings(),
            NoopMemory(),
            model=_replies(ModelResponse(parts=[TextPart("a")])),
        )
    )
    conversation_id = first[-1].conversation_id

    await _collect(
        run_turn(
            CTX,
            ChatRequest(message="two", conversation_id=conversation_id),
            [],
            Settings(),
            NoopMemory(),
            model=_replies(ModelResponse(parts=[TextPart("b")])),
        )
    )
    assert await CTX.repo(Conversation).count() == 1
    assert await CTX.repo(Message).count() == 4


async def test_another_users_conversation_id_is_refused(agent_db):
    # Without this check, a caller could append to — and read — someone
    # else's conversation by guessing an id.
    stranger = await AppContext(user_id="bob").repo(Conversation).insert(title=None)
    events = await _collect(
        run_turn(
            CTX,
            ChatRequest(message="x", conversation_id=str(stranger.id)),
            [],
            Settings(),
            NoopMemory(),
            model=_replies(ModelResponse(parts=[TextPart("a")])),
        )
    )
    assert events[-1].type == "error"
    assert events[-1].error_code == "conversation_not_found"
    assert await AppContext(user_id="bob").repo(Message).count() == 0


async def test_memory_recall_is_consulted_and_a_failure_does_not_break_the_turn(agent_db):
    class Recalling:
        def __init__(self):
            self.asked = False

        async def recall(self, ctx, message):
            self.asked = True
            return ["user prefers Vietnamese"]

        async def remember(self, ctx, user_message, reply):
            raise RuntimeError("memory backend down")

    memory = Recalling()
    events = await _collect(
        run_turn(
            CTX,
            ChatRequest(message="hi"),
            [],
            Settings(),
            memory,
            model=_replies(ModelResponse(parts=[TextPart("ok")])),
        )
    )
    assert memory.asked
    # A memory write failing must not fail a turn the user paid quota for.
    assert events[-1].type == "done"
```

- [ ] **Step 2: Run to verify it fails**

Run: `uv run pytest server/tests/test_agent_loop.py -v`
Expected: FAIL — `server.agent.loop` does not exist.

- [ ] **Step 3: Implement**

`server/agent/loop.py`:

```python
"""One chat turn.

Pydantic AI owns the tool-calling loop, retries and provider abstraction. This
module owns what is ours: which tools exist for this user, the round cap,
turning the run into a stream of ChatEvents, persisting the turn, and making
sure no single failure — a tool, the memory backend, the model itself — takes
down a turn the user has already paid quota for.

The model is a parameter with a default rather than a module global so every
test can pass a FunctionModel. No test in this repo may reach a real provider
(spec section 7).
"""

from collections.abc import AsyncIterator

from pydantic_ai import Agent
from pydantic_ai.models import Model
from pydantic_ai.usage import UsageLimits

from server.agent.dispatch import dispatch
from server.agent.memory import MemoryProvider
from server.agent.models import Conversation, Message, ToolCallRecord
from server.agent.protocol import ChatEvent, ChatRequest
from server.agent.registry import build_toolset
from server.config import Settings
from server.logging_config import get_logger
from server.sdk import AppContext, ToolDef, utc_now

logger = get_logger(__name__)


async def _resolve_conversation(ctx: AppContext, conversation_id: str | None) -> Conversation | None:
    if conversation_id is None:
        return await ctx.repo(Conversation).insert(title=None)
    # ctx.repo scopes by user_id, so another user's id resolves to None —
    # indistinguishable from a nonexistent one, which is the point.
    return await ctx.repo(Conversation).get(conversation_id)


async def _history(ctx: AppContext, conversation_id: str, limit: int = 20) -> list[str]:
    """Recent turns as plain text, oldest first.

    Text rather than replayed ModelMessages: the stored shape is ours, not
    Pydantic AI's, and pinning our storage to a library's message format
    would make a library upgrade a data migration.
    """
    recent = (
        await ctx.repo(Message)
        .find(Message.conversation_id == conversation_id)
        .sort("-created_at", "-_id")
        .limit(limit)
        .to_list()
    )
    return [f"{m.role}: {m.content}" for m in reversed(recent) if m.content]


async def run_turn(
    ctx: AppContext,
    request: ChatRequest,
    tool_defs: list[ToolDef],
    settings: Settings,
    memory: MemoryProvider,
    model: Model | str | None = None,
) -> AsyncIterator[ChatEvent]:
    conversation = await _resolve_conversation(ctx, request.conversation_id)
    if conversation is None:
        yield ChatEvent.error("conversation_not_found")
        return

    conversation_id = str(conversation.id)
    await ctx.repo(Message).insert(
        conversation_id=conversation_id, role="user", content=request.message
    )

    tools, by_wire = build_toolset(tool_defs, ctx, settings.tool_max_result_chars)

    try:
        recalled = await memory.recall(ctx, request.message)
    except Exception:
        # Memory is an enhancement; its failure is not the user's problem.
        logger.exception("memory_recall_failed")
        recalled = []

    prompt_parts = [settings.agent_system_prompt]
    if recalled:
        prompt_parts.append("Ghi nhớ về user: " + "; ".join(recalled))
    history = await _history(ctx, conversation_id)
    if history:
        prompt_parts.append("Lịch sử gần đây:\n" + "\n".join(history))

    agent = Agent(
        model or settings.llm_model,
        tools=tools,
        system_prompt="\n\n".join(prompt_parts),
    )

    reply_chunks: list[str] = []
    tool_records: list[ToolCallRecord] = []

    try:
        async for event in _stream(agent, request.message, by_wire, ctx, settings):
            if event.type == "text" and event.text:
                reply_chunks.append(event.text)
            if event.type == "tool_finished":
                pass  # recorded inside _stream via tool_records
            yield event
    except Exception:
        logger.exception("agent_run_failed")
        yield ChatEvent.error("llm_unavailable")
        return

    reply = "".join(reply_chunks)
    assistant = await ctx.repo(Message).insert(
        conversation_id=conversation_id,
        role="assistant",
        content=reply,
        tool_calls=tool_records,
    )

    conversation.updated_at = utc_now()
    if conversation.title is None:
        conversation.title = request.message[:60]
    await conversation.save()

    try:
        await memory.remember(ctx, request.message, reply)
    except Exception:
        logger.exception("memory_remember_failed")

    yield ChatEvent.done(message_id=str(assistant.id), conversation_id=conversation_id)
```

`_stream` is where Task 4 Step 1's finding decides the shape. Two forms, both acceptable — implement the one the pinned version supports and say which in the report:

**If `Agent.iter` is available** (preferred: it exposes tool calls as they happen, which is what `tool_started` needs):

```python
async def _stream(agent, message, by_wire, ctx, settings):
    """Walk the run graph, translating nodes into ChatEvents.

    UsageLimits(request_limit=...) is the round cap from spec section 4 — a
    library-enforced bound rather than a counter of our own, so it cannot
    drift from the retries Pydantic AI does internally.
    """
    limits = UsageLimits(request_limit=settings.agent_max_rounds)
    async with agent.iter(message, usage_limits=limits) as run:
        async for node in run:
            async for event in _node_events(node, run, by_wire, ctx, settings):
                yield event
```

with `_node_events` matching on the node types the installed version exposes (`Agent.iter`'s node classes are `UserPromptNode`, `ModelRequestNode`, `CallToolsNode`, `End`): emit `ChatEvent.text_delta` for text parts, and for each tool call emit `tool_started`, run `dispatch`, append a `ToolCallRecord`, emit `card_event` if `DispatchResult.card` is set, then `tool_finished`.

**If it is not**, drive `agent.run_stream` for text and take tool visibility from the run's messages after completion, emitting `tool_started`/`tool_finished` around each recorded call. This loses live tool progress — say so in the report so the UI expectation in Task 10 is adjusted rather than silently wrong.

**One thing to get right either way:** the `dispatch` call inside the loop is what produces cards and `ToolCallRecord`s, so Pydantic AI must not also be invoking the plugin function separately. The `Tool` wrapper from Task 4 *is* the dispatch call — do not add a second one.

- [ ] **Step 4: Run to verify it passes**

Run: `uv run pytest server/tests/test_agent_loop.py -v`
Expected: PASS (9 tests). `test_the_round_cap_is_enforced` failing with a hang means the cap is not wired to `UsageLimits` — fix the cap, do not raise the test's tolerance.

- [ ] **Step 5: Commit**

```bash
git add server/agent/loop.py server/tests/test_agent_loop.py
git commit -m "feat(agent): the chat turn loop with a bounded round count"
```

---

### Task 6: Quota before the stream

**Files:**
- Create: `server/agent/quota.py`
- Test: `server/tests/test_chat_quota.py`

**Interfaces:**
- Produces: `chat_quota` FastAPI dependency raising `AppError("quota_exceeded", 429, ...)`.
- Consumes: `consume` from 2a's `server/ratelimit.py`.

**Checked before the response starts, not inside the stream.** Spec section 5 wants a structured error the app turns into a paywall. Inside an SSE stream that means HTTP 200 plus an error event — a client would have to special-case it. Before the stream it is an ordinary 429 in the standard envelope, which 2b's `toUserMessage` already maps and the client already handles.

Spec section 5 rule 1 also requires the check to be a mandatory dependency, not a call the endpoint could forget.

- [ ] **Step 1: Write the failing test**

`server/tests/test_chat_quota.py`:

```python
import asyncio

import pytest

from server.agent.quota import chat_quota
from server.config import Settings
from server.errors import AppError
from server.ratelimit import consume


async def test_a_turn_within_quota_passes(clean_db):
    settings = Settings(ai_chat_free_limit=2)
    ctx = await _run(chat_quota, settings, "u1")
    assert ctx.user_id == "u1"


async def test_the_turn_past_quota_is_a_429_with_the_limit_in_params(clean_db):
    settings = Settings(ai_chat_free_limit=1)
    await _run(chat_quota, settings, "u1")
    with pytest.raises(AppError) as excinfo:
        await _run(chat_quota, settings, "u1")
    assert excinfo.value.code == "quota_exceeded"
    assert excinfo.value.status_code == 429
    # The app shows a paywall; the limit is what it displays.
    assert excinfo.value.params["limit"] == 1


async def test_quota_is_per_user(clean_db):
    settings = Settings(ai_chat_free_limit=1)
    await _run(chat_quota, settings, "u1")
    await _run(chat_quota, settings, "u2")  # must not raise


async def test_parallel_turns_cannot_exceed_the_limit(clean_db):
    # Spec section 5 rule 4 names this scenario explicitly.
    settings = Settings(ai_chat_free_limit=3)
    results = await asyncio.gather(
        *(_run(chat_quota, settings, "u1") for _ in range(10)),
        return_exceptions=True,
    )
    granted = [r for r in results if not isinstance(r, Exception)]
    assert len(granted) == 3


async def test_the_chat_bucket_is_separate_from_other_buckets(clean_db):
    settings = Settings(ai_chat_free_limit=1)
    await consume("u1", "some_other_bucket", limit=1, window_seconds=60)
    await _run(chat_quota, settings, "u1")  # must not raise
```

`_run` is a small helper that builds the dependency and calls it with an `AppContext`; write it to match how the dependency is actually declared once Step 2 is done.

- [ ] **Step 2: Implement**

`server/agent/quota.py`:

```python
"""AI message quota.

Deliberately checked before the SSE response begins. Inside the stream a
refusal would be HTTP 200 plus an error event, which every client would have
to special-case; before it, it is an ordinary 429 in the platform envelope
that the existing client error path already handles.

The counter itself is 2a's atomic Mongo counter — durable because this is
billing-relevant, and a single `find_one_and_update` because spec section 5
rule 4 requires parallel requests not to slip past the limit.
"""

from fastapi import Depends, Request

from server.errors import AppError
from server.ratelimit import consume
from server.sdk import AppContext, get_app_context


async def chat_quota(
    request: Request,
    ctx: AppContext = Depends(get_app_context),
) -> AppContext:
    settings = request.app.state.settings
    try:
        await consume(
            ctx.user_id,
            "ai_chat",
            limit=settings.ai_chat_free_limit,
            window_seconds=settings.ai_chat_window_seconds,
        )
    except AppError as exc:
        if exc.code != "rate_limited":
            raise
        # Re-coded: the client shows a paywall for an exhausted plan, and a
        # transient rate limit is a different message and a different action.
        raise AppError(
            "quota_exceeded",
            status_code=429,
            limit=settings.ai_chat_free_limit,
        ) from exc
    return ctx
```

> **Amended 2026-09-04 — sub-project 3 has landed, so the "until then" above is over.**
> This section was written expecting to ship a flat `ai_chat_free_limit` /
> `ai_chat_window_seconds` pair and let SP3 replace it later. SP3 arrived first (its
> own plan, `2026-09-03-sp3a-auth-backend.md:1559`, instructs that the chat endpoint
> "must call `consume_ai_quota` before the stream opens"), so **the code blocks above
> are historical**: what shipped in `server/agent/quota.py` reuses SP3's
> `consume_ai_quota` (`server/auth/quota.py`) plus `server/entitlements.py`, and adds
> no config of its own — a second pair of knobs on the same `"ai_chat"` bucket would
> have competed with SP3's. The differences that follow from that, all verified in
> review: the window is **monthly**, not daily, which is what spec §5 actually says
> ("N tin nhắn AI/tháng"); the limits are SP3's already-pinned 100 (free) / 2000
> (premium); and the entitlement tier is re-read from the DB on every call, so a
> lapsed subscription drops to the free limit immediately rather than on a cached
> value. Premium still varies only the message count — `entitlements.py:26` is the
> sole tier branch and `settings.llm_model` remains one global value, because there
> is one cheap model for everyone.
>
> **Failure mode, decided here rather than left to fall out of the code:** the gate
> **fails closed**. A pymongo error is not an `AppError`, so it bypasses the `except`
> and reaches the global handler — no grant is issued. That is deliberate: the
> industry norm of failing rate-limit *enforcement* open (Stripe, Envoy, Kong,
> Cloudflare, Google Service Control) rests on metering staying durable and being
> reconciled afterwards, and this gate's single `find_one_and_update` is enforcement
> *and* metering in one write, so a Mongo outage would lose the record, not delay it.
> Failing open could not buy availability here anyway: the entitlement read, the
> conversation get/insert, the history read and the user-message insert all hit Mongo
> before the LLM is ever called, so a permissive gate would only turn a clean
> pre-stream error into a 200 whose SSE body dies mid-stream. Deferred follow-up
> (out of 2c's scope, needs its own review because it touches 2a's shared
> `server/errors.py`): map `PyMongoError` to a 503 `service_unavailable` at the root
> so DB outages stop borrowing `internal_error`, and add the matching
> `superin_error_server_down` branch on the client.
>
> **Done, with the scope narrowed.** Registering on `PyMongoError` wholesale would
> have been wrong: `DuplicateKeyError` and `ConfigurationError` are `PyMongoError`
> too, and both are bugs — a 503 promises a retry that fails identically forever and
> hides the bug behind a transient-looking blip. The handler covers the availability
> family only: `ConnectionFailure`, which reaches `AutoReconnect` /
> `ServerSelectionTimeoutError` / `NetworkTimeout` / `NotPrimaryError` /
> `WaitQueueTimeoutError` by MRO, plus `ExecutionTimeout` and `WTimeoutError`, which
> sit under `OperationFailure` beside `DuplicateKeyError` and so are named
> individually. It also sends `Retry-After`. Everything else keeps falling through to
> the 500. `test_a_pymongo_bug_is_still_a_500_not_a_fake_outage` pins the narrowing,
> and fails if a future change follows this bullet's original wording.

- [ ] **Step 3: Run and commit**

```bash
uv run pytest server/tests/test_chat_quota.py -v
```

```bash
git add server/agent/quota.py server/tests/test_chat_quota.py
git commit -m "feat(agent): enforce chat quota before the stream opens"
```

---

### Task 7: The SSE endpoint

**Files:**
- Create: `server/agent/api.py`
- Modify: `server/main.py`
- Test: `server/tests/test_chat_api.py`

**Interfaces:**
- Produces: `POST /v1/chat` (SSE), `GET /v1/conversations`, `GET /v1/conversations/{id}/messages`; `router`.
- Consumes: everything above.

- [ ] **Step 1: Add the dependency**

```bash
uv add sse-starlette
```

`sse-starlette`'s `EventSourceResponse` handles the framing, keep-alive pings and client-disconnect detection. Hand-rolling `text/event-stream` over `StreamingResponse` means reimplementing all three.

- [ ] **Step 2: Write the failing test**

`server/tests/test_chat_api.py`:

```python
import json

from asgi_lifespan import LifespanManager
from httpx import ASGITransport, AsyncClient
from pydantic_ai.messages import ModelResponse, TextPart
from pydantic_ai.models.function import FunctionModel

from server.config import Settings
from server.main import create_app
from server.tests.conftest import FIXTURE_APPS, TEST_DB


def _sse_events(body: str) -> list[dict]:
    return [
        json.loads(line[len("data: "):])
        for line in body.splitlines()
        if line.startswith("data: ")
    ]


async def _client(app):
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            yield c


def _app(**overrides):
    app = create_app(
        settings=Settings(mongo_db=TEST_DB, **overrides), apps_dir=FIXTURE_APPS
    )
    # No test may reach a real provider (spec section 7).
    app.state.test_model = FunctionModel(
        lambda messages, info: ModelResponse(parts=[TextPart("Xin chào")])
    )
    return app


async def test_a_chat_turn_streams_sse(clean_db):
    async for c in _client(_app()):
        resp = await c.post(
            "/v1/chat",
            json={"message": "hi"},
            headers={"X-Device-Id": "d1"},
        )
    assert resp.status_code == 200
    assert resp.headers["content-type"].startswith("text/event-stream")
    events = _sse_events(resp.text)
    assert [e["type"] for e in events][-1] == "done"


async def test_a_missing_device_id_is_refused_before_any_stream(clean_db):
    async for c in _client(_app()):
        resp = await c.post("/v1/chat", json={"message": "hi"})
    assert resp.status_code == 401
    assert resp.json()["error"]["code"] == "missing_device_id"


async def test_exceeding_quota_is_a_429_envelope_not_a_stream(clean_db):
    async for c in _client(_app(ai_chat_free_limit=1)):
        first = await c.post("/v1/chat", json={"message": "a"}, headers={"X-Device-Id": "d1"})
        second = await c.post("/v1/chat", json={"message": "b"}, headers={"X-Device-Id": "d1"})
    assert first.status_code == 200
    assert second.status_code == 429
    assert second.json()["error"]["code"] == "quota_exceeded"
    assert second.json()["error"]["params"]["limit"] == 1


async def test_a_blank_message_is_a_validation_error(clean_db):
    async for c in _client(_app()):
        resp = await c.post("/v1/chat", json={"message": "  "}, headers={"X-Device-Id": "d1"})
    assert resp.status_code == 422
    assert resp.json()["error"]["code"] == "validation_error"


async def test_only_installed_apps_tools_are_offered(clean_db):
    # Spec section 4 step 2 and section 5: an uninstalled app's tools must
    # not be reachable from chat. This is an entitlement boundary, not a
    # convenience.
    seen = {}

    def record(messages, info):
        seen["tools"] = [t.name for t in info.function_tools]
        return ModelResponse(parts=[TextPart("ok")])

    app = _app()
    app.state.test_model = FunctionModel(record)
    async for c in _client(app):
        await c.post("/v1/chat", json={"message": "hi"}, headers={"X-Device-Id": "d1"})
    assert seen["tools"] == []  # nothing installed for this device yet


async def test_conversations_are_listed_newest_first_and_paginated(clean_db):
    async for c in _client(_app()):
        headers = {"X-Device-Id": "d1"}
        await c.post("/v1/chat", json={"message": "one"}, headers=headers)
        await c.post("/v1/chat", json={"message": "two"}, headers=headers)
        page = (await c.get("/v1/conversations", params={"limit": 1}, headers=headers)).json()
    assert len(page["items"]) == 1
    assert page["next_cursor"] is not None


async def test_another_devices_conversation_messages_are_not_readable(clean_db):
    async for c in _client(_app()):
        mine = await c.post("/v1/chat", json={"message": "x"}, headers={"X-Device-Id": "d1"})
        conversation_id = _sse_events(mine.text)[-1]["conversation_id"]
        resp = await c.get(
            f"/v1/conversations/{conversation_id}/messages",
            headers={"X-Device-Id": "d2"},
        )
    assert resp.status_code == 404
    assert resp.json()["error"]["code"] == "conversation_not_found"
```

- [ ] **Step 3: Implement**

`server/agent/api.py`:

```python
"""Chat endpoints.

`POST /v1/chat` returns SSE. Note what is checked *before* the stream opens:
identity, quota, and request validation — all of which produce a normal JSON
error envelope. Once an EventSourceResponse has begun, the status code is
already 200 and any failure has to travel as an event, so anything that can
be decided up front is decided up front.
"""

from fastapi import APIRouter, Depends, Query, Request
from sse_starlette.sse import EventSourceResponse

from server.agent.loop import run_turn
from server.agent.memory import NoopMemory
from server.agent.models import Conversation, Message
from server.agent.protocol import ChatCard, ChatEvent, ChatRequest
from server.agent.quota import chat_quota
from server.errors import AppError
from server.models import UserApp
from server.pagination import DEFAULT_LIMIT, MAX_LIMIT, Page, decode_cursor, encode_cursor
from server.sdk import AppContext, ToolDef, get_app_context

router = APIRouter(prefix="/v1")


class ConversationOut(Page[Conversation]):
    """Declared so codegen emits a Kotlin page type for conversations."""


async def _installed_tools(request: Request, ctx: AppContext) -> list[ToolDef]:
    """Tools of the apps this user has installed — and only those.

    An uninstalled app's tools being reachable from chat would be an
    entitlement bypass: install is the entitlement (spec section 5).
    """
    installed = {
        row.app_id for row in await ctx.repo(UserApp).find().to_list()
    }
    registry = request.app.state.registry
    return [
        tool_def
        for app_id, loaded in registry.apps.items()
        if app_id in installed
        for tool_def in loaded.tools
    ]


@router.post(
    "/chat",
    responses={
        200: {
            "description": (
                "Server-Sent Events. Each `data:` line is one ChatEvent JSON object; "
                "the stream ends with a `done` or `error` event."
            ),
            "model": ChatEvent,
        }
    },
)
async def chat(
    body: ChatRequest,
    request: Request,
    ctx: AppContext = Depends(chat_quota),
) -> EventSourceResponse:
    settings = request.app.state.settings
    tool_defs = await _installed_tools(request, ctx)
    # Tests inject a fake model here; production leaves it unset and the loop
    # falls back to settings.llm_model.
    model = getattr(request.app.state, "test_model", None)

    # No try/except here on purpose, and that is load-bearing rather than an
    # omission: `run_turn` guarantees it never raises after its first yield
    # (ruling R-T5a), turning any later failure — model, tool, or persistence —
    # into a `ChatEvent{type:"error"}` itself. The guard lives at that single
    # choke point instead of being re-implemented per caller. Do not "simplify"
    # that guard away in `loop.py`: without it this wrapper ends the stream with
    # neither `done` nor `error` and the client waits forever.
    async def stream():
        async for event in run_turn(
            ctx, body, tool_defs, settings, NoopMemory(), model=model
        ):
            yield {"data": event.to_sse_data()}

    return EventSourceResponse(stream())


@router.get("/conversations", response_model=ConversationOut)
async def list_conversations(
    ctx: AppContext = Depends(get_app_context),
    limit: int = Query(default=DEFAULT_LIMIT, ge=1, le=MAX_LIMIT),
    cursor: str | None = Query(default=None),
) -> ConversationOut:
    ...  # keyset pagination on (updated_at, _id), exactly as 2a Task 9's
         # list_tasks does; see that task for the clause and cursor handling


@router.get("/conversations/{conversation_id}/messages", response_model=list[Message])
async def list_messages(
    conversation_id: str,
    ctx: AppContext = Depends(get_app_context),
) -> list[Message]:
    conversation = await ctx.repo(Conversation).get(conversation_id)
    if conversation is None:
        # Another user's id and a nonexistent id are the same answer, so an
        # id cannot be probed for existence.
        raise AppError("conversation_not_found", status_code=404)
    return (
        await ctx.repo(Message)
        .find(Message.conversation_id == conversation_id)
        .sort("created_at", "_id")
        .to_list()
    )
```

The `...` in `list_conversations` is the one place this plan points at another task's code instead of repeating it: the keyset clause, the `limit + 1` fetch and the cursor encoding are identical to 2a Task 9's `list_tasks`, on `updated_at` instead of `created_at`. Copy that implementation and change the sort field.

Returning `Message` documents directly as a `response_model` exposes Beanie's `id` and the internal `user_id`. Add a `MessageOut` model in `server/agent/protocol.py` with `id`, `role`, `content`, `tool_calls`, `created_at` — and no `user_id` — and use that. (Stated as a step below rather than left implicit, because "return the Document" is exactly how an internal field leaks into a public API.)

- [ ] **Step 4: Add `MessageOut` and use it**

In `server/agent/protocol.py`:

```python
class ToolCallOut(BaseModel):
    tool: str
    ok: bool


class MessageOut(BaseModel):
    """Public shape of a stored message.

    Deliberately excludes `user_id` (the caller's own id, of no use to them
    and a habit worth not forming) and tool arguments (they can contain the
    user's data verbatim, and the client has no use for them).
    """

    id: str
    role: str
    content: str
    tool_calls: list[ToolCallOut] = Field(default_factory=list)
    created_at: UtcMillis
```

and a `to_message_out(message: Message) -> MessageOut` helper beside it. Change the endpoint's `response_model` to `list[MessageOut]`.

- [ ] **Step 5: Wire the router**

In `server/main.py`:

```python
from server.agent import api as agent_api
```

```python
    app.include_router(agent_api.router)
```

Place it before the plugin routers, alongside `store.router`.

- [ ] **Step 6: Run, regenerate, commit**

```bash
uv run pytest -v
uv run python tools/codegen/generate.py
git status --porcelain
```

Expected: tests green, and `platform/android/sdk/.../generated/` gains `ChatEvent.kt`, `ChatCard.kt`, `ChatRequest.kt`, `MessageOut.kt`, `ToolCallOut.kt` and the conversation page type. Commit the generated files with this task — that is the drift gate working.

If `ChatEvent.kt` did not generate as a single data class, the protocol drifted toward a union; fix `protocol.py`, not the generated output.

```bash
git add server pyproject.toml uv.lock platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/generated
git commit -m "feat(agent): SSE chat endpoint and conversation history"
```

> **Amendment 2026-09-05 (shipped as `05acd79` + `8d9611e` + `1b5efcf` + `5ed2463`).**
> Two Criticals and one Important came out of this task's review; the shipped
> endpoint differs from the code above in five ways that later tasks depend on.
>
> 1. **The toolset re-checks entitlement, not just install (R-T7a).** `_installed_tools`
>    filtering on `UserApp` alone was the only path to a plugin's tools that skipped
>    the live entitlement read every other surface performs, so a lapsed premium
>    subscription kept working through chat while its REST route correctly 403'd.
>    It now reads `resolve_entitlement` once per request — only when something
>    installed is premium — and *filters* the offending app's tools out rather than
>    raising, so one lapsed app cannot break the whole turn.
> 2. **The model is resolved once in `create_app`, not per turn (R-T7b).** `Agent(...)`
>    resolves its model eagerly, so building it inside `run_turn` meant a missing
>    provider key raised *after* `EventSourceResponse` had committed the 200. A
>    failed resolution logs and leaves `app.state.model = None` rather than crashing
>    the app (this server is a monolith; auth/store/billing must survive an
>    unconfigured LLM), and a `require_model` dependency declared **before**
>    `chat_quota` turns that into a pre-stream 503 that burns no quota. FastAPI's
>    parameter-declaration dependency ordering was verified to be a real guarantee,
>    not incidental. The `app.state.test_model` hook is gone — tests set
>    `app.state.model` like everything else.
> 3. **`run_turn` never raises at all (R-T7c, supersedes R-T5a).** R-T5a's carve-out
>    for failures "before the first yield" was wrong: nothing inside the generator can
>    become an HTTP envelope once the response has committed. The whole body is now
>    guarded; `CancelledError`/`GeneratorExit` still propagate.
> 4. **A `BackgroundTask` closes the generator, not `aclosing` (R-T7d).** sse-starlette
>    signals disconnect by *cancelling* the task, and when that lands in its own
>    `await send(...)` both generators are parked at their yields, off the stack —
>    `aclosing` in the endpoint measured as a strict no-op (21 → 22 leaked model
>    rounds). `EventSourceResponse(..., background=BackgroundTask(_close_events))`
>    with an **`async def`** wrapper drives it to 0. Note `BackgroundTask(events.aclose)`
>    silently no-ops: starlette threadpools it and drops the coroutine.
> 5. **`Settings` needs `extra="ignore"`, and pays for it.** `.env` must hold the
>    provider's own key (`OPENAI_API_KEY`) — `SUPERIN_LLM_API_KEY` never existed as
>    anything but dead config — and pydantic-settings rejects unknown `.env` keys by
>    default, which would kill every entrypoint. `extra="ignore"` also silences
>    *misspelled* `SUPERIN_` keys, so `config.unknown_dotenv_keys()` warns at startup.
>
> **Wire contract pinned here (R-T7f), and Tasks 9-10 code against it:** every stream
> ends with exactly one terminal event, `done` or `error`; nothing follows it; a stream
> reaching EOF without one is itself an error the client must synthesize locally; clients
> ignore event `type`s they do not know. The `error` event keeps its flat `error_code`
> rather than carrying the full `{code, params, request_id}` envelope — no stream error
> carries params, and `request_id` already travels as the `X-Request-Id` response header.

---

### Task 8: Android SSE client

> **Amendment 2026-09-05 — read before the code below; parts of it are stale.**
> Sub-project 3b (Android Google Sign-In) landed after this task was written and
> changed the constructor every snippet here uses. **Repo code wins over this plan.**
>
> - `PlatformHttp(baseUrl, deviceId, engine)` no longer exists. It is now
>   `PlatformHttp(baseUrl: String, tokenStore: TokenStore, engine: HttpClientEngine =
>   OkHttp.create())`, with a Ktor `Auth`/`bearer` provider that attaches the access
>   token proactively and refreshes on 401. Every `deviceId = "d1"` in the test code
>   below must become a `TokenStore` — use whatever fake the SP3b tests already use
>   rather than inventing one.
> - `PlatformJson` is `internal` to `:platform-sdk`, so `ChatApi` in `:app` cannot see
>   it. Add a public accessor on `PlatformHttp` (not a public top-level `Json`, which
>   invites a plugin to reconfigure the shared instance).
> - **The wire contract is now binding (Task 7, R-T7f).** Every stream ends with
>   exactly one terminal event, `done` or `error`. The `send()` sketch below simply
>   completes when `incoming` ends, which silently turns a truncated stream into a
>   successful empty turn — a dropped mobile connection would look like the assistant
>   answering with nothing. The flow must instead track whether a terminal event
>   arrived and, on EOF without one, emit a synthesized local error (this is what the
>   Anthropic and OpenAI SDKs do). Skipping an unknown `type` stays correct and is
>   required.
> - The `error` event carries a flat `error_code`, not an envelope object.

**Files:**
- Modify: `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/PlatformHttp.kt`
- Create: `app/src/main/kotlin/com/superin/app/ChatApi.kt`
- Test: `app/src/test/kotlin/com/superin/app/ChatApiTest.kt`

**Interfaces:**
- Produces: `ChatApi.send(message: String, conversationId: String?): Flow<ChatEvent>`; `ChatApi.conversations(...)`, `ChatApi.messages(id)`.
- Consumes: the generated `ChatEvent`, `ChatRequest`, `MessageOut`.

**Verified before writing this task:** Ktor 3.0.3's `ktor-client-core` already contains the SSE client plugin (`io.ktor.client.plugins.sse` is present in the cached `ktor-client-core-jvm-3.0.3.jar`). No new artifact is needed — `install(SSE)` and the `client.sse { }` builder are available with the dependencies this project already has.

- [ ] **Step 1: Write the failing test**

`app/src/test/kotlin/com/superin/app/ChatApiTest.kt`, following the MockEngine pattern the other tests in this module use:

```kotlin
package com.superin.app

import com.superin.platform.sdk.PlatformHttp
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

private val SSE_HEADERS =
    headersOf(HttpHeaders.ContentType, ContentType.Text.EventStream.toString())

private fun sseApi(body: String, status: HttpStatusCode = HttpStatusCode.OK): ChatApi =
    ChatApiImpl(
        PlatformHttp(
            baseUrl = "http://test",
            deviceId = "d1",
            engine = MockEngine { respond(body, status, SSE_HEADERS) },
        )
    )

class ChatApiTest {
    @Test
    fun `text events are emitted in order and the stream ends at done`() = runTest {
        val events = sseApi(
            """
            data: {"type":"text","text":"Xin "}

            data: {"type":"text","text":"chào"}

            data: {"type":"done","message_id":"m1","conversation_id":"c1"}

            """.trimIndent() + "\n",
        ).send("hi", null).toList()

        assertEquals(listOf("text", "text", "done"), events.map { it.type })
        assertEquals("Xin chào", events.filter { it.type == "text" }.joinToString("") { it.text!! })
        assertEquals("c1", events.last().conversationId)
    }

    @Test
    fun `a card event carries the app id so the client can route to it`() = runTest {
        val events = sseApi(
            """data: {"type":"card","card":{"app_id":"todo","title":"Mua sữa"}}""" + "\n\n" +
                """data: {"type":"done","message_id":"m","conversation_id":"c"}""" + "\n\n",
        ).send("x", null).toList()

        val card = events.first { it.type == "card" }.card!!
        assertEquals("todo", card.appId)
    }

    @Test
    fun `an unknown event type does not break the stream`() = runTest {
        // Forward compatibility: a backend that learns a new event type must
        // not crash an older app.
        val events = sseApi(
            """data: {"type":"something_new"}""" + "\n\n" +
                """data: {"type":"done","message_id":"m","conversation_id":"c"}""" + "\n\n",
        ).send("x", null).toList()
        assertEquals("done", events.last().type)
    }

    @Test
    fun `a 429 before the stream surfaces as an ApiException with the quota code`() = runTest {
        // The paywall path: the quota refusal is a normal envelope, not an event.
        val api = ChatApiImpl(
            PlatformHttp(
                baseUrl = "http://test",
                deviceId = "d1",
                engine = MockEngine {
                    respond(
                        """{"error":{"code":"quota_exceeded","params":{"limit":50}}}""",
                        HttpStatusCode.TooManyRequests,
                        headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                },
            )
        )
        val thrown = assertFailsWith<com.superin.platform.sdk.ApiException> {
            api.send("x", null).toList()
        }
        assertEquals("quota_exceeded", thrown.error.code)
        assertEquals(50, thrown.error.paramInt("limit"))
    }
}
```

- [ ] **Step 2: Run to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --rerun-tasks`
Expected: FAIL — `ChatApi` unresolved.

- [ ] **Step 3: Install the SSE plugin**

In `PlatformHttp.kt`, add to the `HttpClient` configuration:

```kotlin
        install(SSE)
```

importing `io.ktor.client.plugins.sse.SSE`. It ships in `ktor-client-core`, already an `api` dependency of `:platform-sdk` — no catalog change.

- [ ] **Step 4: Implement**

`app/src/main/kotlin/com/superin/app/ChatApi.kt`:

```kotlin
package com.superin.app

import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.PlatformJson
import com.superin.platform.sdk.generated.ChatEvent
import com.superin.platform.sdk.generated.ChatRequest
import io.ktor.client.HttpClient
import io.ktor.client.plugins.sse.sse
import io.ktor.client.request.setBody
import io.ktor.http.HttpMethod
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

interface ChatApi {
    /**
     * One chat turn. The flow completes when the server sends `done`; a
     * refusal before the stream opens (quota, auth) is thrown as an
     * ApiException by PlatformHttp's response validator rather than
     * arriving as an event.
     */
    fun send(message: String, conversationId: String?): Flow<ChatEvent>
}

class ChatApiImpl(private val http: PlatformHttp) : ChatApi {
    private val client: HttpClient = http.client

    override fun send(message: String, conversationId: String?): Flow<ChatEvent> = flow {
        client.sse(
            request = {
                method = HttpMethod.Post
                url("/v1/chat")
                setBody(ChatRequest(message = message, conversationId = conversationId))
            },
        ) {
            incoming.collect { serverEvent ->
                val data = serverEvent.data ?: return@collect
                // An event this app version does not understand is skipped,
                // not fatal: the backend may learn new event types before
                // this build is updated. `ignoreUnknownKeys` on PlatformJson
                // covers new *fields*; this covers a new `type`.
                val event = runCatching {
                    PlatformJson.decodeFromString<ChatEvent>(data)
                }.getOrNull() ?: return@collect
                emit(event)
            }
        }
    }
}
```

`PlatformJson` needs to become `public` (it was `internal` in 2a) — or add a public `PlatformHttp.json` accessor. Prefer the accessor: exposing the whole `Json` instance as a top-level public value invites a plugin to reconfigure it.

Add a `conversations`/`messages` pair alongside, plain `client.get` calls returning the generated page and `MessageOut` types.

- [ ] **Step 5: Run and commit**

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug --rerun-tasks
```

```bash
git add platform/android/sdk app/src
git commit -m "feat(app): SSE chat client"
```

---

### Task 9: Chat screen

> **Amendment 2026-09-05 — read before the code below; parts of it will not compile.**
> Task 8 shipped `ChatApi` and sub-project 3b shipped the i18n/auth layer, both after
> this section was written. **Repo code wins over this plan.**
>
> 1. **`ChatEvent.type` is an enum, not a `String`.** The generated DTO has
>    `ChatEvent.Type.text` / `.card` / `.done` / `.error`; `ChatEvent(type = "text", …)`
>    does not compile. See `app/src/test/kotlin/com/superin/app/ChatApiTest.kt` for the
>    shape that does (`it.type.value` for the wire string, `ChatEvent.Type.text` for
>    comparisons).
> 2. **`kotlin.test` is not on this project's classpath in any module.** Use
>    `org.junit.Test` and `org.junit.Assert.*` (`assertThrows` to capture a thrown
>    exception's fields), as every existing test in `:app` and `:platform-sdk` does.
> 3. **A truncated stream throws, it does not arrive as an event.** `ChatApi.send()`
>    throws `ChatStreamTruncatedException` when the stream reaches EOF without a
>    terminal `done`/`error` — a dropped mobile connection, which is the common case
>    on this client. The ViewModel's collector therefore needs a `catch`, and the test
>    list below is missing that case: add one asserting a truncated stream ends the
>    turn with `error` set and `streaming` false, exactly like an `error` event does.
>    Do NOT let it fall into the same arm as a genuine `internal_error`; the user
>    should be told the connection dropped, not that the server broke.
> 4. **Cancellation must not become an error.** `send()` is collected in
>    `viewModelScope`, so leaving the screen cancels it. Follow the established shape —
>    `catch (e: CancellationException) { throw e }` before the general `catch` — the
>    same one `AuthViewModel` and `StoreViewModel` use and that `AuthViewModelTest`
>    pins. A test for this is also missing below; add it.
> 5. **`toUserMessage` has no `quota_exceeded` branch yet** (`ErrorMessages.kt`), which
>    is why `server/agent/quota.py`'s header says a refusal currently renders as the
>    generic server-error string. `quotaExhausted` is a separate flag so the paywall
>    does not depend on that branch — but add the branch here rather than in Task 10,
>    together with 2b's still-open `conflict` (409) arm, since this is the task that
>    first makes a coded error visible to a user. New strings need both
>    `values/strings.xml` and `values-vi/strings.xml`.
> 6. **Compose stability.** `ChatMessage` and the `List<ChatCard>` it carries cross a
>    `@Composable` parameter boundary for the first time here, and `ChatCard` is a
>    generated class in another module that cannot be annotated. Apply the repo's own
>    stability rules rather than leaving the recomposition cost to chance.
>
>    *(Corrected 2026-09-05, after the implementer rightly pushed back: this item
>    originally also cited "2b finding F2" as requiring `@Immutable` on `UserMessage`.
>    That citation pointed at sub-project 2b's SDD ledger, which was deleted when 2b
>    closed — unciteable for anyone reading this plan, which is my error. On the
>    substance it was over-reach too: `UserMessage` holds a `List<Any>`, so annotating
>    it `@Immutable` would be a promise the type cannot keep, and the composables that
>    take it are rare error leaves where skipping buys nothing measurable. `UserMessage`
>    stays unannotated deliberately.)*
>
> `kta-compose-optimizer` is deliberately NOT run as part of this task: it targets a
> single `@Composable` and blocks on questions, so it belongs to an interactive pass
> after Task 10 lands.

**Files:**
- Create: `app/src/main/kotlin/com/superin/app/ChatViewModel.kt`
- Create: `app/src/main/kotlin/com/superin/app/ui/ChatScreen.kt`
- Delete: `app/src/main/kotlin/com/superin/app/ui/ChatPlaceholderScreen.kt`
- Modify: `app/src/main/kotlin/com/superin/app/MainActivity.kt`, `SuperinApp.kt`
- Modify: `app/src/main/res/values/strings.xml`, `values-vi/strings.xml`
- Test: `app/src/test/kotlin/com/superin/app/ChatViewModelTest.kt`

**Interfaces:**
- Produces: `ChatViewModel` with `messages: StateFlow<List<ChatMessage>>`, `streaming: StateFlow<Boolean>`, `error: StateFlow<UserMessage?>`, `quotaExhausted: StateFlow<Boolean>`, `send(text)`.
- Consumes: `ChatApi` (Task 8), `UserMessage`/`toUserMessage` (2b).

**Dispatch implementation to the `kta-compose-developer` agent** per the Global Constraints, and give it this task's brief. Then run `kta-code-review` on the diff.

- [ ] **Step 1: Write the failing test**

`app/src/test/kotlin/com/superin/app/ChatViewModelTest.kt`:

```kotlin
package com.superin.app

import com.superin.platform.sdk.ApiError
import com.superin.platform.sdk.ApiException
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.generated.ChatEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private class FakeChatApi(private val script: List<ChatEvent>, private val fail: Throwable? = null) : ChatApi {
    var lastConversationId: String? = null
        private set
    var calls = 0
        private set

    override fun send(message: String, conversationId: String?): Flow<ChatEvent> = flow {
        calls++
        lastConversationId = conversationId
        fail?.let { throw it }
        script.forEach { emit(it) }
    }
}

private fun text(t: String) = ChatEvent(type = "text", text = t)
private fun done(id: String, conv: String) =
    ChatEvent(type = "done", messageId = id, conversationId = conv)

class ChatViewModelTest {
    @Test
    fun `the user message appears immediately and the reply accumulates`() = runTest {
        val vm = ChatViewModel(FakeChatApi(listOf(text("Xin "), text("chào"), done("m", "c"))))
        vm.send("hi")
        advanceUntilIdle()

        assertEquals(listOf("hi", "Xin chào"), vm.messages.value.map { it.text })
        assertEquals(listOf(true, false), vm.messages.value.map { it.fromUser })
    }

    @Test
    fun `streaming is true during the turn and false after`() = runTest {
        val vm = ChatViewModel(FakeChatApi(listOf(text("a"), done("m", "c"))))
        vm.send("hi")
        assertTrue(vm.streaming.value)
        advanceUntilIdle()
        assertFalse(vm.streaming.value)
    }

    @Test
    fun `the conversation id from done is reused on the next turn`() = runTest {
        // Without this every message starts a new conversation and the agent
        // has no history.
        val api = FakeChatApi(listOf(text("a"), done("m", "conv-1")))
        val vm = ChatViewModel(api)
        vm.send("one")
        advanceUntilIdle()
        vm.send("two")
        advanceUntilIdle()
        assertEquals("conv-1", api.lastConversationId)
    }

    @Test
    fun `a card event is attached to the reply message`() = runTest {
        val card = ChatCard(appId = "todo", title = "Mua sữa")
        val vm = ChatViewModel(
            FakeChatApi(listOf(ChatEvent(type = "card", card = card), text("Đã thêm"), done("m", "c")))
        )
        vm.send("x")
        advanceUntilIdle()
        assertEquals(listOf(card), vm.messages.value.last().cards)
    }

    @Test
    fun `an exhausted quota sets the paywall flag rather than a generic error`() = runTest {
        val vm = ChatViewModel(
            FakeChatApi(emptyList(), ApiException(ApiError("quota_exceeded"), 429))
        )
        vm.send("x")
        advanceUntilIdle()
        assertTrue(vm.quotaExhausted.value)
    }

    @Test
    fun `any other failure becomes a user message and leaves the draft recoverable`() = runTest {
        val vm = ChatViewModel(FakeChatApi(emptyList(), ApiException(ApiError("internal_error"), 500)))
        vm.send("x")
        advanceUntilIdle()
        assertFalse(vm.quotaExhausted.value)
        assertTrue(vm.error.value != null)
    }

    @Test
    fun `a second send while streaming is ignored`() = runTest {
        val api = FakeChatApi(listOf(text("a"), done("m", "c")))
        val vm = ChatViewModel(api)
        vm.send("one")
        vm.send("two")
        advanceUntilIdle()
        assertEquals(1, api.calls)
    }

    @Test
    fun `an error event in the stream ends the turn with an error`() = runTest {
        val vm = ChatViewModel(
            FakeChatApi(listOf(text("partial"), ChatEvent(type = "error", errorCode = "llm_unavailable")))
        )
        vm.send("x")
        advanceUntilIdle()
        assertFalse(vm.streaming.value)
        assertTrue(vm.error.value != null)
    }
}
```

- [ ] **Step 2: Run to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --rerun-tasks`
Expected: FAIL — `ChatViewModel` unresolved.

- [ ] **Step 3: Implement the ViewModel**

`app/src/main/kotlin/com/superin/app/ChatViewModel.kt`:

```kotlin
package com.superin.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.platform.sdk.ApiException
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.generated.ChatEvent
import com.superin.platform.sdk.toUserMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

data class ChatMessage(
    val text: String,
    val fromUser: Boolean,
    val cards: List<ChatCard> = emptyList(),
)

class ChatViewModel(private val api: ChatApi) : ViewModel() {
    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages

    private val _streaming = MutableStateFlow(false)
    val streaming: StateFlow<Boolean> = _streaming

    private val _error = MutableStateFlow<UserMessage?>(null)
    val error: StateFlow<UserMessage?> = _error

    /** Separate from [error]: an exhausted plan is a paywall, not a failure. */
    private val _quotaExhausted = MutableStateFlow(false)
    val quotaExhausted: StateFlow<Boolean> = _quotaExhausted

    private var conversationId: String? = null

    fun send(text: String) {
        // One turn at a time: a second stream would interleave its deltas
        // into the same reply bubble.
        if (_streaming.value || text.isBlank()) return
        _error.value = null
        _streaming.value = true
        _messages.value = _messages.value + ChatMessage(text.trim(), fromUser = true)

        viewModelScope.launch {
            // The reply is appended as one message whose text grows, so the
            // UI shows a single bubble filling in rather than one per token.
            var replyIndex = -1
            try {
                api.send(text.trim(), conversationId).collect { event ->
                    when (event.type) {
                        "text" -> {
                            if (replyIndex < 0) {
                                _messages.value = _messages.value + ChatMessage("", fromUser = false)
                                replyIndex = _messages.value.lastIndex
                            }
                            _messages.value = _messages.value.mapIndexed { i, m ->
                                if (i == replyIndex) m.copy(text = m.text + (event.text ?: "")) else m
                            }
                        }
                        "card" -> {
                            val card = event.card ?: return@collect
                            if (replyIndex < 0) {
                                _messages.value = _messages.value + ChatMessage("", fromUser = false)
                                replyIndex = _messages.value.lastIndex
                            }
                            _messages.value = _messages.value.mapIndexed { i, m ->
                                if (i == replyIndex) m.copy(cards = m.cards + card) else m
                            }
                        }
                        "done" -> conversationId = event.conversationId ?: conversationId
                        "error" -> _error.value = chatErrorMessage(event.errorCode)
                        // tool_started / tool_finished are progress signals the
                        // first version does not render; ignored, not an error.
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is ApiException && e.error.code == "quota_exceeded") {
                    _quotaExhausted.value = true
                } else {
                    _error.value = e.toUserMessage()
                }
            } finally {
                _streaming.value = false
            }
        }
    }
}
```

`chatErrorMessage(code)` maps a stream error code to a `UserMessage`; add it to `:platform-sdk` beside `toUserMessage` so `llm_unavailable` and `conversation_not_found` get their own resources in both `values/` and `values-vi/`, following 2b Task 4's pattern.

- [ ] **Step 4: Build the screen**

`app/src/main/kotlin/com/superin/app/ui/ChatScreen.kt` — a `LazyColumn` of bubbles (user right-aligned, assistant left), a trailing typing indicator while `streaming`, an input row, a paywall notice when `quotaExhausted`, and the error line. Every string via `stringResource`; Task 8 of 2b's gate will reject a literal in `Text(`. New strings needed in both `values/` and `values-vi/`: `chat_input_placeholder`, `chat_action_send`, `chat_thinking`, `chat_quota_exhausted`, `chat_error_llm_unavailable`, `chat_error_conversation_gone`.

Delete `ChatPlaceholderScreen.kt`, construct `chatApi = ChatApiImpl(http)` in `SuperinApp`, and in `MainActivity` replace the placeholder destination:

```kotlin
                composable("chat") {
                    ChatScreen(viewModel { ChatViewModel(app.chatApi) })
                }
```

- [ ] **Step 5: Run and commit**

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug --rerun-tasks
uv run python tools/lint/check_composable_strings.py
```

```bash
git add app/src platform/android/sdk
git commit -m "feat(app): chat screen with streaming replies"
```

---

### Task 10: Cards that open the plugin

> **Amendment 2026-09-05 — read before the code below.**
>
> 1. **`kotlin.test` is on no module's classpath in this repo.** Use `org.junit.Test`
>    and `org.junit.Assert.*`, like every existing test in `:app` and `:platform-sdk`.
> 2. **Do not create `app/.../ui/ChatCard.kt`.** Task 9 already ships a `ChatCardItem`
>    composable inside `ChatScreen.kt` that renders title and subtitle — this task adds
>    the tap, it does not build the card. A file named `ChatCard.kt` would also collide
>    by name with the generated `ChatCard` DTO, which is exactly the kind of confusion
>    to avoid. Put `routeForCard` in a **non-Compose** file
>    (`app/src/main/kotlin/com/superin/app/CardRouting.kt`) so it is unit-testable
>    without any UI harness.
> 3. **Keep the untestable surface to one line, deliberately.** This project has no
>    Compose UI test infrastructure at all — no `androidTest` source sets, no
>    Compose-UI-test or Robolectric dependency — so nothing can pin that a composable
>    actually wires a flag to `clickable`/`enabled`. Task 9's paywall bug survived
>    review for exactly that reason. So `routeForCard` must be a pure function carrying
>    all the logic and all the tests, leaving the composable with nothing but
>    `if (route != null) Modifier.clickable { onOpen(route) } else Modifier`.
> 4. **`MainActivity` already has what you need**: `entries = remember { AppRegistry.load() }`
>    at line ~67, and a `navController.navigate(AppRegistry.routeOf(appId))` call at
>    line ~108 that the Store screen already uses. Thread the installed ids and an
>    `onOpen` callback into `ChatScreen`; do not add a second way to navigate.
> 5. **`SUPERIN_LLM_API_KEY` no longer exists.** Task 7 deleted it as dead config
>    (R-T7e): pydantic-ai reads the provider's own variable, so a real key goes in
>    `.env` as `OPENAI_API_KEY` and `load_dotenv()` picks it up. Step 3's command is
>    therefore wrong as written.
>
>    **Superseded after Task 10 shipped** (commit `9115847`): the setting exists again,
>    and reading this note as current would be wrong. The finding that killed the
>    original field stands — a config knob nothing reads is worse than none — but the
>    remedy changed rather than the diagnosis: `server/config.py`'s `llm_api_key`
>    (accepting `SUPERIN_LLM_API_KEY` or a bare `LLM_API_KEY`) is now read by
>    `create_app`, which exports it as the provider's own `<PROVIDER>_API_KEY` before
>    resolving the model. One knob instead of making the operator learn each provider's
>    variable name.
> 6. **Step 3's manual end-to-end run is BLOCKED and must not be faked.** No LLM
>    provider key is configured in this project yet, and with `app.state.model == null`
>    every chat request correctly returns a pre-stream 503 `service_unavailable`, so no
>    reply can stream and no card can appear. Do the code and the unit tests, then
>    report the four observations as **not performed, blocked on a provider key** —
>    do not describe an emulator session that did not happen. The controller will run
>    the end-to-end pass with the user once a key exists.

**Files:**
- Create: `app/src/main/kotlin/com/superin/app/ui/ChatCard.kt`
- Modify: `app/src/main/kotlin/com/superin/app/ui/ChatScreen.kt`, `MainActivity.kt`
- Test: `app/src/test/kotlin/com/superin/app/ChatCardRoutingTest.kt`

**Interfaces:**
- Consumes: `AppRegistry.routeOf` (2b Task 1), `ChatCard` (generated).

**This is the payoff of 2b Task 1.** The card knows an `app_id`; the client turns it into a route. Because the platform owns route naming, a card can be routed without the backend knowing anything about navigation, and a plugin cannot have claimed a colliding route.

- [ ] **Step 1: Write the failing test**

```kotlin
package com.superin.app

import com.superin.platform.sdk.AppRegistry
import com.superin.platform.sdk.generated.ChatCard
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ChatCardRoutingTest {
    @Test
    fun `a card routes to its plugin's namespaced route`() {
        assertEquals("apps/todo", routeForCard(ChatCard(appId = "todo", title = "t"), setOf("todo")))
    }

    @Test
    fun `a card for an app that is not installed is not tappable`() {
        // An uninstalled app has no registered destination, so navigating
        // would throw. The card renders as plain text instead.
        assertNull(routeForCard(ChatCard(appId = "ghost", title = "t"), setOf("todo")))
    }

    @Test
    fun `the route matches what the registry would produce`() {
        // Guards against this file growing its own copy of the naming rule.
        assertEquals(
            AppRegistry.routeOf("todo"),
            routeForCard(ChatCard(appId = "todo", title = "t"), setOf("todo")),
        )
    }
}
```

- [ ] **Step 2: Implement**

```kotlin
/**
 * The destination a card opens, or null when its plugin is not installed on
 * this build — in which case the card must not be tappable, because there is
 * no registered destination and navigate() would throw.
 *
 * Delegates to AppRegistry.routeOf rather than formatting a route here: one
 * place names routes, so a change there cannot leave this behind.
 */
fun routeForCard(card: ChatCard, availableAppIds: Set<String>): String? =
    if (card.appId in availableAppIds) AppRegistry.routeOf(card.appId) else null
```

Then a `ChatCardView` composable: a Material `Card` showing title and subtitle, `clickable` only when `routeForCard` is non-null, calling an `onOpen: (String) -> Unit` the screen wires to `navController.navigate`. Pass the installed ids down from `MainActivity`, which already has `entries` from `AppRegistry.load()`.

- [ ] **Step 3: Run, verify by hand, commit**

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug --rerun-tasks
```

Then on an emulator with the backend running and a real `SUPERIN_LLM_API_KEY`: install Todo from the Store, go to Chat, send "thêm việc mua sữa", and confirm the reply streams in, a card appears, tapping it opens the Todo screen, and the task is actually there. **Report each of those four observations** — this is the first end-to-end exercise of the whole product and no unit test covers it.

```bash
git add app/src
git commit -m "feat(app): chat cards deep-link into the plugin"
```

---

### Task 11: Docs, CI, and closing the spec

**Files:**
- Modify: `README.md`, `.github/workflows/ci.yml`
- Modify: `docs/superpowers/specs/2026-09-02-superin-platform-design.md`
- Test: `server/tests/test_chat_e2e.py`

- [ ] **Step 1: Write an end-to-end backend test**

`server/tests/test_chat_e2e.py`: install the Todo app for a device via the store endpoint, then post a chat turn with a `FunctionModel` scripted to call `todo__add`, and assert the task actually exists through the Todo REST endpoint afterwards. This is the one test that proves the whole chain — store install → tool visibility → dispatch → plugin write — and it costs nothing because the model is fake.

```python
async def test_a_chat_turn_creates_a_real_task_through_the_plugin(clean_db):
    # The full chain in one test: installing an app makes its tools visible
    # to the agent, and a tool call writes through the plugin's own service.
    ...
```

Write it against the real `apps/` directory (not `FIXTURE_APPS`) so the actual Todo plugin is exercised, and assert both the tool result and the REST read.

- [ ] **Step 2: Add the required env var to CI and document the setup**

The backend job needs no LLM key — every test uses a fake model. Add an explicit assertion of that: a test that fails if `SUPERIN_LLM_API_KEY` is set during the suite would be overreach, but a README line saying "the test suite never contacts a provider; set the key only to run the app" is worth having.

In `README.md`, document: the chat endpoint and its SSE event shape; `SUPERIN_LLM_MODEL` / `SUPERIN_LLM_API_KEY` / `SUPERIN_AGENT_MAX_ROUNDS`; how to add a tool to a plugin (the `@tool` decorator, the `TOOLS` export, and that nothing else is needed for it to appear in chat); and the `display` key convention for cards.

- [ ] **Step 3: Full verification**

```bash
uv run pytest -v
uv run python tools/lint/check_isolation.py
uv run python tools/lint/check_composable_strings.py
uv run python tools/codegen/generate.py && git status --porcelain
./gradlew :platform-sdk:testDebugUnitTest :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest :app:lintDebug :apps-todo-ui:assembleDebug :apps-todo-ui:testDebugUnitTest --rerun-tasks
```

- [ ] **Step 4: Update the spec**

Mark sub-project 2 done in section 10. Remove "Validate tool-argument theo schema" from section 11 (Task 2 discharged it) and confirm every remaining section 11 entry is either discharged or explicitly reassigned — after 2a/2b/2c the only one left should be cross-process device id, which section 11 already assigns to sub-project 6. In section 4, record what was found in practice: tool wire names cannot contain a dot, and a tool result has to be capped.

```bash
git add README.md .github/workflows/ci.yml docs server/tests/test_chat_e2e.py
git commit -m "docs: chat agent setup, tool authoring, and spec closure"
```

---

## Self-Review

**Spec coverage (section 4).** Agent loop steps 1-4 — Tasks 5 and 7. SSE — Task 7. Tools only from installed apps — Task 7 Step 3's `_installed_tools`, with a test asserting an uninstalled app offers none. One main agent loading all tools — Task 4 (the subagent upgrade threshold stays documented, not built; the spec sets it at ~50 tools and there are 3). Tool namespace per app — Task 4, with the dot-to-`__` finding. Cards with deep-link — Tasks 3, 7, 10. Tool exception → structured error, turn survives — Task 2's `dispatch` plus Task 5's test. Quota before the loop → paywall — Task 6. Section 7's fake LLM — Tasks 5, 7, 11. Section 8's `MemoryProvider` — Task 3. Section 11's tool-argument validation — Task 2.

**Not in this plan, deliberately.** Retry-on-network-loss ("app hiện retry; backend không ghi lượt dở dang", section 4): the backend half holds — a failed turn yields an `error` event and no assistant message is written — and Task 9's error state is what the user sees, but a retry *button* that resends the last message is UI polish and is not built. Subagent-per-app dispatch: the spec's own threshold is ~50 tools; building it now would be speculative. Conversation list/switcher UI: the endpoints exist (Task 7) and are paginated, but the app shows one running conversation; a history screen is not part of "the main screen is chat".

**Placeholder scan.** One deliberate `...` and one deliberate prose step, both flagged in place: Task 7 Step 3's `list_conversations` body points at 2a Task 9's keyset implementation rather than duplicating twenty lines that must stay identical, and Task 9 Step 4 describes the chat screen's composition rather than dictating a layout — that is the `kta-compose-developer` agent's job and it discovers this project's own conventions, which a plan cannot quote. Task 11 Step 1 gives the e2e test's assertions in prose plus a signature; the chain it must exercise is named precisely.

**Type consistency.** `ToolDef.params_model` (Task 2) is read by `dispatch` (Task 2) and `params_schema` (Task 4's test). `DispatchResult{ok, payload, serialized, card, error_code, truncated}` (Task 2) is consumed by Task 4's wrapper (`.serialized`) and Task 5's loop (`.card`, `.ok`). `ChatEvent` fields `type/text/tool/ok/card/message_id/conversation_id/error_code` (Task 3) are what Task 5 emits, Task 7 serializes, Task 8 parses as generated Kotlin (`messageId`, `conversationId`, `errorCode` after the generator's camel-casing), and Task 9 switches on. `ChatCard{app_id, title, subtitle}` (Task 3) → Kotlin `appId` (Tasks 8, 10). `run_turn(ctx, request, tool_defs, settings, memory, model)` (Task 5) is called with exactly those in Task 7. `MemoryProvider.recall/remember` (Task 3) matches the loop's calls (Task 5).

**The one dependency worth stating.** Task 4 Step 1 verifies two Pydantic AI APIs and **must record its findings before Task 5 is dispatched** — Task 5's `_stream` has two forms and which one is correct is decided by that output. A controller that skips ahead will hand Task 5's implementer a choice it has no basis to make.
