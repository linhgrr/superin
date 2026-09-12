# Agent-Composed Proactive Notifications (SP6.5) — Design

**Status:** Reviewed (Fable, 2026-09-12): **SHIP-WITH-FIXES** — every must-fix
and should-fix folded in below; the three open questions are now settled
decisions. Ready for the implementation plan.

**Goal:** Add a second proactive-notification delivery mode in which a plugin
trigger can ask the **agent** to compose the notification prose (using the real
agent loop + the user's installed tools), instead of the client rendering a fixed
localized template. This realizes the original platform design §9
(`docs/superpowers/specs/2026-09-02-superin-platform-design.md`, line 289:
"có sự kiện → cho agent compose thông báo ngắn (dùng chính agent loop + tool hiện
có) → đẩy FCM push"), which SP6 deliberately deferred in favor of the templated
path.

**Builds on:** SP6 (A1/A2/B/C1/C2), all merged. The templated path
(trigger → `TriggerEvent(type, params)` → data-only FCM → client localizes by
`type`) stays exactly as shipped and is the default.

## Decisions (settled)

Product-owner decisions (1–3), then the three review questions resolved (4–6):

1. **Opt-in per trigger event.** A plugin decides, per emitted event, whether it
   is delivered templated (default) or agent-composed. No global batching
   threshold; the plugin author owns the choice.
2. **Full agent loop + tools.** The composer reuses the real agent machinery
   (`build_toolset` + a pydantic-ai `Agent` on the same cheap model), so it can
   call the user's installed tools to enrich the message — not a constrained
   restate-only call. **Bounded, though:** the composer gets only **read-only**
   tools (see §2), a low round cap, a tool-call cap, and a hard timeout.
3. **Tap → Chat.** An agent-composed notification opens the Chat tab.
4. **Q1 — keep templated and composed separate.** One composed notification per
   user per scan; templated events deliver as before. Folding templated events
   into the summary would override the author's per-event choice (Decision 1) and
   lose the templated deep link (todo's `taskId` route) into a generic Chat tap.
5. **Q2 — v1 opens the Chat tab with no seeded context.** The tab opens knowing
   nothing about the notification; the "seed a conversation so the agent greets
   proactively" variant is a named follow-up increment (§13), small because the
   client already has `loadConversation(id)`.
6. **Q3 — capture locale + timezone on device register, store on `Device`.**
   `POST /v1/devices` already fires at every signed-in app start, on sign-in, and
   on FCM-token rotation — fresher than auth, and the one write the push subsystem
   already owns. A push is addressed to a device, so its language and clock live
   next to the token they are for. (See §8. Rejected: an `Accept-Language` header
   on every request — a write per request for no gain.)

## Non-goals

- No per-event LLM storm: all of one user's agent-flagged events from a single
  scan are composed by **one** agent run into **one** notification.
- No new user-facing setting: the existing per-app proactive toggle
  (`NotificationPref`) and the existing daily notification quota govern this path
  too. An agent-composed notification counts as **one** unit against that quota.
- No streaming and no chat persistence for the composed message (it is not a chat
  turn). Tapping opens a fresh Chat surface with no notification context (Q2).
- No change to `server/agent/loop.py` (`run_turn` is chat/SSE-specific); the
  composer is a new, bounded, non-streaming call beside it. It *imports*
  `loop._current_time_prompt` (§2) — importing a helper is not changing the file.

## Architecture

### 1. Trigger contract — `server/sdk/triggers.py`

`TriggerEvent` gains one optional, backward-compatible field:

```python
@dataclass(frozen=True)
class TriggerEvent:
    key: str
    type: str
    params: dict[str, str]
    compose: bool = False   # False → templated (client localizes by `type`);
                            # True  → agent composes the prose server-side.
```

Existing triggers (todo `todo_due_soon`) are unaffected — `compose` defaults
False. A plugin opts a specific event in by setting `compose=True`.

**A compose-flagged event still needs a working client template.** `type` +
`params` are what the fallback path (§4) sends, and
`NotificationPresenter.resolve()` today only knows `todo_due`
(`NotificationPresenter.kt`) — every other `type` renders a bare fallback title,
no body, no deep link. So the rule for authors is explicit: *setting
`compose=True` does not remove the obligation to ship a client template for that
`type`*; the template is the degraded-mode copy, same as any templated event.

### 2. Read-only tool marking — `server/sdk/tools.py`

The composer runs **unattended**, every scan, holding the full chat toolset —
which today includes mutating tools (`todo.add`, `todo.complete`, notes writes).
A model told to "compose a notification" that "helpfully" completes an overdue
task would do so with nobody watching. Decision 2 ("full agent loop + tools")
means *enrichment*, i.e. reads — not writes.

Add a read/write marker, default-safe so no existing tool changes behavior:

```python
@dataclass
class ToolDef:
    name: str
    description: str
    fn: Callable
    params_model: type[BaseModel]
    read_only: bool = False          # NEW; default False preserves every tool

def tool(name: str, description: str, *, read_only: bool = False):
    ...  # sets ToolDef(..., read_only=read_only)
```

Mark the list/get tools in the todo and notes plugins `read_only=True` (e.g.
`todo.list`; leave `todo.add`/`todo.complete` at the default). The composer
(§3) filters `tool_defs` to `read_only` ones before building its toolset. Chat is
unaffected — it uses the full list as today.

### 3. Notification composer — new `server/agent/compose.py`

A single bounded call that turns a user's agent-flagged events into one
`NotificationDraft`, reusing the existing toolset builder and model.

```python
class NotificationDraft(BaseModel):
    title: str          # plain str — clipped to 80 chars in code, NOT Field(max_length=…)
    body: str           # plain str — clipped to 240 chars in code

async def compose_notification(
    ctx: AppContext,            # AppContext(user_id) — same as the scheduler uses
    events: list[TriggerEvent], # this user's surviving compose-flagged events (claimed, §4)
    apps: list[LoadedApp],      # user's installed+entitled apps (from §5 helper) —
                                #   tools AND names both derive from this one list
    model: Model,               # app.state.model (already resolved, non-None here)
    settings: Settings,
    locale: str | None,         # user's stored locale; None → English
    timezone: str | None,       # user's stored zone; feeds _current_time_prompt
) -> NotificationDraft | None:  # None on any failure → caller falls back
```

Implementation notes (buildable, no placeholders):

- **Read-only toolset.** Filter to read-only tool defs, then build the toolset:
  `read_defs = [td for loaded in apps for td in loaded.tools if td.read_only]`;
  `tools, _by_wire = build_toolset(read_defs, ctx, settings.tool_max_result_chars)`
  (`build_toolset` lives in `server/agent/registry.py`).
- **Plain-str output, clipped in code.** `output_type=NotificationDraft` with
  **plain `str`** fields. `Field(max_length=…)` would turn an over-long draft into
  a validation failure → an output retry → another model request against the round
  cap → likely `UsageLimitExceeded` → `None` → fallback: discarding a good draft
  over a few characters. Instead accept any string and `title[:80]` / `body[:240]`
  after the run.
- **Composer prompt** (English, model-facing, same convention as
  `agent_system_prompt`): compose ONE short push notification that
  restates/summarizes the listed proactive events for the user; write title and
  body **in the user's language** (`locale`, else English); you MAY call the
  provided read tools to add useful context; **never invent facts** not supported
  by the events or tool results; **no urgency or scarcity language** beyond the
  facts, **no links or URLs**; return only title + body. Prepend
  `loop._current_time_prompt(timezone)` so any time the model writes ("due in 2
  hours") is in the user's zone, not UTC — this is the most likely real
  hallucination, since `todo_due` params carry only `title` and the model would
  otherwise read a raw UTC `due_at` off a tool call.
- The events are serialized into the run input as a compact structured list
  (`type` + `params` per event), plus the installed-app names (from `apps`).
- **Bound it three ways:**
  ```python
  async with asyncio.timeout(settings.notify_compose_timeout_seconds):
      result = await agent.run(prompt, usage_limits=UsageLimits(
          request_limit=settings.notify_compose_max_rounds,
          tool_calls_limit=settings.notify_compose_max_tool_calls,
      ))
  ```
  The timeout matters because `scan_once` is one serial loop over all users — one
  hung provider call would otherwise stall every user's notifications. (Note:
  in tool-mode structured output the final answer is itself a `final_result` tool
  call and consumes one request, so `request_limit=3` allows at most **two**
  enrichment rounds. Say so in the config comment.)
- **URL guard.** A prompt-injected todo title is a vector; if the drafted title
  or body matches `https?://`, treat it as failure → `return None` (fallback).
  Blast radius is the user's own notification, so a regex is proportionate.
- Wrap the whole body in try/except: on `asyncio.TimeoutError`,
  `UsageLimitExceeded`, any provider error, a validation failure, an empty/blank
  draft, or a URL hit → log and `return None`. Nothing escapes (best-effort, like
  the scheduler).

### 4. Scheduler — `server/scheduler.py` (`_scan_user`)

**Gate before partition.** At the top of `_scan_user`, compute once:
`compose_available = app.state.model is not None and settings.notify_compose_enabled`.
If false, treat **every** event as `compose=False` (templated) — this collapses
the "model unavailable / kill-switch off" degradation into the existing path
instead of a third branch.

Per proactive-enabled installed trigger app, gather events (unchanged). Route by
`event.compose`:

- **Templated events** (`compose == False`, or any event when
  `compose_available` is false): the existing per-event path, unchanged —
  `already_notified` → `consume_notification_quota` (return on exhaust) →
  `mark_notified` → `send_data_to_user({type, **params})`.
- **Agent-flagged events** (`compose == True` and `compose_available`): collected
  across all of the user's apps during the per-app loop, then processed **once**
  after it, in this order (the ordering is the correctness fix — see below):
  1. **Dedup:** drop events failing `already_notified` (by `key`).
  2. If none survive → done.
  3. **Quota once:** `consume_notification_quota(user)` for the whole batch; if
     exhausted → return (defer; survivors stay unmarked and retry a later scan).
  4. **Claim before compose:** `mark_notified` each survivor's `key`; keep only
     the newly-claimed ones (`mark_notified` returns False for a key an
     overlapping scan already took). If none were newly claimed → done. *This is
     the "Claim before sending" invariant already commented at
     `server/scheduler.py:45`, applied one step earlier so the LLM never runs on
     an event another scan is also composing.*
  5. **Compose the claimed set:** `draft = await compose_notification(ctx,
     claimed, apps, model, settings, locale, timezone)`.
  6. `draft is None` → **fallback:** send each *already-claimed* survivor via the
     templated contract (`send_data_to_user({type, **params})`, no re-mark — they
     are already marked from step 4), reusing the quota unit from step 3. Done.
  7. Else → `send_data_to_user(agent_message_payload(draft))` (§6). Done.

Best-effort try/except at every level (a failing compose, send, or scan never
escapes), consistent with C1.

**Why claim-before-compose (fix A1).** SP6's templated path marks immediately
before send — one DB round-trip of overlap window. If we instead composed
*before* marking, the window would widen to full LLM latency, and two overlapping
scans would both *compose* the same events (2× spend) before either could claim —
and "drop the loser" is impossible once the loser's facts are already in the
prose. Claiming first keeps the window narrow and guarantees the composed set is
exactly what this scan owns.

**Accepted edges (unchanged philosophy from SP6):**
- Quota is consumed in step 3 before the (rare) step-4 all-lost-claim return, so a
  fully-overlapped scan can burn one quota unit with nothing sent. Rare; accepted.
- A compose failure after claim (step 6) whose templated send *also* fails leaves
  those events lost (already marked, never delivered) — identical to today's
  accepted best-effort behavior at `scheduler.py:46`.

Quota metering: one agent-composed notification = one unit; the step-6 fallback
may emit up to N templated notifications from the one consumed unit — accepted,
since it is an error path.

**Ponytail note:** the per-user composer call is serial inside `scan_once`
(`~users × compose_latency` wall-clock). Mark it with a `ponytail:` comment;
upgrade path is `asyncio.gather` under a `Semaphore(5)` if user volume grows. Not
built now.

### 5. Entitled toolset helper (small refactor) — `server/entitlements.py`

The composer needs the user's installed **and currently entitled** apps — the
same set the chat turn uses. Extract the entitlement filter out of
`server/agent/api.py::_live_apps` into a reusable, `Request`-free helper beside
`resolve_entitlement`:

```python
async def entitled_apps(registry, user_id: str) -> list[LoadedApp]:
    """Installed ∩ currently-entitled mini-apps for this user."""
    # installed = UserApp.find(UserApp.user_id == user_id); intersect with
    # registry.apps; if any is premium, gate on
    # resolve_entitlement(user_id).premium_active(utc_now()).
```

`_live_apps` becomes `return await entitled_apps(request.app.state.registry,
ctx.user_id)` (two lines), and the scheduler calls the same helper. The
"lapsed-premium app's tools disappear immediately" invariant stays in one place.
Returning `LoadedApp` (not tools) is deliberate: both callers need two
projections — the toolset **and** the app names for the prompt — from one filter.

### 6. Data-message contract (composed path)

A new reserved `type` carries the composed prose as data (the client shows it
verbatim because the agent already localized it):

```
{ "type": "agent_message",
  "title": "<composed title>",
  "body":  "<composed body>" }
```

No `deep_link` field: the composed path always opens Chat (Decision 3), so the
client hardcodes it — a server-supplied route would only "work" because
`MainActivity` wraps `navigate` in `runCatching`, and buys nothing. `server/push.py`
needs no change (it already sends an arbitrary `data` dict via
`send_data_to_user`); the scheduler builds this payload from the
`NotificationDraft`.

### 7. Client — `app/.../push/NotificationPresenter.kt`

Add one branch to `resolve(data)`:

```kotlin
"agent_message" -> Content(
    title = data["title"].orEmpty().ifBlank { fallbackTitle() },
    body = data["body"],                 // already localized by the agent; shown verbatim
    deepLinkRoute = "chat",              // composed path always opens Chat
)
```

`MainActivity` already navigates `EXTRA_DEEP_LINK_ROUTE` (C2); `"chat"` is a valid
NavHost destination, so tap → Chat works with no new wiring. No new string
resources (the composed text is the prose), no toggle-UI change (the per-app
toggle already governs whether the app's triggers fire at all).

**BigTextStyle for the composed body.** The presenter uses `setContentText` only
(`NotificationPresenter.kt`), which collapses a long body to one line. A composed
body can run to 240 chars, so apply `NotificationCompat.BigTextStyle` for the
`agent_message` branch (native, ~2 lines) so the whole message is readable when
expanded. Templated notifications keep their current single-line rendering.

### 8. Locale + timezone capture — `server/devices_routes.py`, `server/models.py`

Agent-composed prose must be in the user's language, and a proactive push has no
user message to mirror; the composer's clock must be the user's zone (§3). Both
travel with the device, captured on register (Decision 6):

- **`DeviceRegisterIn`** gains `locale: str | None = None` and
  `timezone: str | None = None`. Reuse `ChatRequest._known_timezone_or_none`
  (`server/agent/protocol.py`) to validate `timezone` (unknown zone → None, never
  a rejected register).
- **`Device`** gains `locale: str | None = None`, `timezone: str | None = None`,
  written in both the insert and the update branches of `register_device`.
- **Client `DeviceApi`** fills them from `Locale.getDefault().toLanguageTag()` and
  `TimeZone.getDefault().id` when it registers.
- **Scheduler** reads the user's **most-recently-updated** `Device`
  (`Device.find(user_id).sort("-updated_at").first_or_none()`) and passes its
  `locale`/`timezone` to `compose_notification`; both `None` → English/UTC.

This is a DTO change (`DeviceRegisterIn` is a codegen model) → **one codegen
regen** (see §11). Templated notifications are unaffected (they localize on the
client).

### 9. Config — `server/config.py`

```python
notify_compose_enabled: bool = True         # kill switch for the composed path
notify_compose_max_rounds: int = 3          # request cap: ≤2 enrichment rounds
                                            #   (the final_result call is the 3rd)
notify_compose_max_tool_calls: int = 4      # read-tool call cap per composer run
notify_compose_timeout_seconds: float = 25  # hard wall on the serial composer call
```

Gated the same way as the rest of SP6: the scheduler only runs when `fcm_enabled`
is true; the composed path additionally needs a resolved model (folded into the
§4 gate). The kill switch is the load-bearing safety control — see the Apple
Intelligence precedent in "safety" below.

## Error handling, cost & safety (summary)

- **Cost bound:** quota is consumed *before* the LLM, so ≤ one composer run per
  user per scan, each ≤ `notify_compose_max_rounds` requests and
  `notify_compose_max_tool_calls` tool calls — negligible on the cheap model.
  Composer skipped entirely when a user has no surviving compose-flagged events.
- **Graceful degradation:** model unavailable or kill-switch off (gate, §4),
  composer failure/timeout/URL-hit, or an empty draft → the events fall back to
  the shipped templated delivery, so a user is never silently dropped —
  *provided* the `type` has a client template (§1).
- **Hallucination containment:** read-only tools (no unattended writes, §2); the
  composer prompt forbids ungrounded facts, urgency/scarcity language, and links;
  the user's real clock is injected; a URL in the output is rejected; lengths are
  clipped. Residual risk: "full agent loop + tools" is inherently less
  deterministic than a template — accepted per Decision 2, contained by the kill
  switch. *(Precedent: Apple Intelligence's Jan 2025 news-summary hallucinations
  were mitigated by exactly two things we keep — an instant off switch and
  server-side control; server-side is what lets the kill switch work without a
  client release.)*
- **At-most-once:** `NotifiedEvent` unique index, marking each underlying event
  key before compose (§4); single-instance scheduler assumed and index-guarded.

## Testing strategy (plans will detail)

- **Backend (pytest):** composer unit test with a pydantic-ai `FunctionModel`
  (no real provider, per repo rule) — **for tool-mode structured output the
  function must return a `ToolCallPart(tool_name="final_result", …)`, not text**;
  scheduler test that a `compose=True` event → one `agent_message` payload;
  fallback tests (gate off → templated; composer returns None → templated, no
  re-mark); claim-before-compose (an overlapping mark makes the composer see only
  its own claimed set); dedup + quota interplay; read-only filter (a write tool is
  absent from the composer toolset); locale + timezone threaded into the composer;
  URL-in-draft → fallback.
- **Client (JUnit4/Robolectric):** `NotificationPresenter` renders an
  `agent_message` (verbatim title/body, blank-title fallback, always `chat`
  destination, BigTextStyle applied); a `Shell`/deep-link test that `"chat"`
  navigates to the Chat tab; `DeviceApi` sends locale + timezone.
- **Codegen:** **one expected regen** — `DeviceRegisterIn` gains `locale` +
  `timezone` (§8). `NotificationDraft`, `TriggerEvent.compose`, `ToolDef.read_only`
  and the `agent_message` data contract are server-internal or wire-only (no
  endpoint DTO); confirm codegen drift is otherwise clean.

## Rollout

1. Ship with `notify_compose_enabled = True` but no plugin actually setting
   `compose=True` → zero behavior change (all events templated).
2. Flip one todo event (or a new expense-threshold trigger) to `compose=True` to
   exercise the path in the FCM e2e (the emulator flow already established).
   Ensure that `type` still has a client template for the fallback (§1).
3. The e2e proof mirrors the C2 run: create a due-soon todo whose trigger is
   compose-flagged → observe an `agent_message` notification with agent-written
   prose in the device locale → tap → Chat.

## Follow-ups (named, not in this increment)

- **Seed the Chat conversation (Q2 next step).** Server inserts the draft as an
  assistant `Message` in a new `Conversation`; the composed notification
  deep-links `chat?conversation=<id>`; the client uses its existing
  `loadConversation(id)`. Turns the context-free tab open (Decision 5) into a
  proactive greeting.
- **Quiet hours** on **both** paths, now that a per-device timezone exists (§8):
  a few lines at the top of `_scan_user` that *delay* rather than drop (Braze/
  OneSignal semantics). Independent of the daily cap we already have.
- **Second `NotificationChannel`** for assistant-composed pushes, so a user can
  mute those without muting reminders (the Apple per-app-disable lesson, native,
  ~3 lines).
- **Parallel composer** (`asyncio.gather` + `Semaphore`) — the ponytail upgrade in
  §4, only if per-scan wall-clock becomes a problem.
