# Chat: let the LLM judge, not regexes — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Remove the three places where hand-written regexes or word lists try to understand what the user said, and give the LLM the tools it was missing. The conversation that exposed the problem is below.

**Why (owner, 2026-10-23).** A real conversation went wrong in four ways:

1. The user said "tạo cho tớ mục tiêu mua nhà, 20 triệu yên" and the fund was created.
2. The user then asked for a due date. No tool can set a due date on a fund, so the model offered to recreate the fund and delete the old one. No tool can delete a fund either.
3. The recreate call failed with `ask_currency` twice. "oke làm đi" and "xác nhận" can never pass `_names_currency`, which only reads the current message.
4. The model also said that 416,667 JPY is "8,3 man". It is 41.7 man.

The owner's rulings:
- "nếu người dùng không nói rõ đơn vị tiền tệ thì llm luôn phải hỏi lại, còn nếu đã có thì xử lý luôn, hoặc trong các tình huống hoặc số lượng đã quá rõ ràng để đoán nhận đơn vị thì cũng làm luôn".
- "tớ rất không thích regex như vậy vì có thể không cover được hết các rule".
- Fold all three regex sites in (currency, fund names, the memory language-fact filter), together with `goal_update` and a duplicate-name guard.

**Architecture:** Server and chat changes, plus one new card event on both clients. The LLM decides. The server checks only structure (ids, ISO codes, types). Wherever the LLM's input does not resolve, the server answers with the candidates so that the LLM can choose.

**Tech Stack:** FastAPI + Beanie (Mongo 4.4 in prod), pydantic-ai agents, Kotlin/Compose, Next.js. DeepSeek is the model, and it costs the owner money: evals use `--runs 1` and `--only` the touched cases.

**Specs this plan amends:**
- `docs/superpowers/specs/2026-10-05-mini-apps-wave2-design.md`: §1's "A tool never takes from memory or locale a fact the user did not type" rule (line 86) and the `expenses.log` row (line 209).
- `docs/superpowers/specs/2026-10-22-expenses-funds-design.md`: §5.1 (goal tools) and §5.2 (card).

## Global Constraints

- **The LLM decides the currency.** `expenses.log`, `expenses.account_create`, `expenses.lend` and `expenses.goal_create` lose the `currency_evidence` parameter.
  - The server keeps no rule that reads the user's text: delete `_NAMES_A_CURRENCY`, `_names_currency`, and the "every recent expense shares one currency" default.
  - A tool given a `currency` uses it.
  - A tool given none answers `{"error": "ask_currency", "used": [...]}`. `used` holds the user's recent currencies, most used first, as `_recent_currencies` returns them today.
  - The description says to pass `currency` when the user named it anywhere in this conversation, or when the conversation or the amount leaves no doubt. Otherwise leave it out. When `ask_currency`'s `used` holds one currency and nothing points elsewhere, that is no doubt: call again with it. Ask an open question naming the options only when `used` holds several or none.
  - `currency_assumed` disappears from results.
- **No regex or word list interprets user language** anywhere in `server/` or `apps/*/service/`.
  - What stays: format checks (ObjectId, `^[A-Z]{3}$`, months, HH:MM, request ids), the composer's URL guard, and `plain()` (case, accent and space folding for exact-name matches).
  - The eval's own scoring regexes in `tools/evals/language_drift.py` stay, because they measure and never run for users.
- **Unresolved names go back to the LLM.** When a name matches no row or several, the tool returns the candidates with their ids, and the description says to call again with an id. This is already true for accounts, funds and categories; keep it true.
- **Chat never deletes or renames a fund** (Phase 3 rule). `goal_update` edits only `target` and `due`.
- **Wire and card shapes** stay the existing goal card's: `_goal_card`, spec §5.2, exactly 8 params. `goal_update` reuses the `goal_added` event, whose label "Fund updated" / "Đã cập nhật quỹ" already fits a target or due edit. There is no new event, so every installed Android build renders it (review change 5).
- **Tools answer dicts and never raise** (wave-2 §1.4). A new tool error is a `{"error": "<code>"}` dict, not an `AppError`, and needs no strings.
- **Every `@tool` needs a tool label on both clients:** `ExpensesAppEntry.toolLabel` and the web `expensesToolLabel`, plus an `expenses_tool_<name>` string in EN/VI. `AppEntryConformanceTest` fails the gate otherwise.
- **Strings:** EN `values/strings.xml` + VI `values-vi/strings.xml`, then codegen (`~/.local/bin/uv.exe run python tools/codegen/generate.py`, then `cd web && npm run gen:api`). Revert `web/src/generated/tokens.css` line-ending noise with `git checkout --`.
- **Tests:** test titles stay identical across clients (parity lint `tools/lint/check_parity.py`).
- **Conventions:** errors are `AppError("expenses_…")`; tool descriptions are ASCII only (Vietnamese written unaccented); `LIVE_PUSH_TYPES` stays empty; `CUSTOM_CATEGORIES` stays False; never commit `app-marketing-context.md`; never use a bare `git stash`.
- **Commits** are conventional and end with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

---

### Task 1: The LLM picks the currency

**Files:**
- Modify: `apps/expenses/service/tools.py`. Covers `_CURRENCY`, `_NAMES_A_CURRENCY`, `_names_currency`, `_currency_or_ask`, `USUAL_CURRENCY_OF` / `_recent_currencies` (keep `_recent_currencies` for `used`), and the four tools that call `_currency_or_ask` (`expenses_log`, `expenses_account_create`, `expenses_lend`, `expenses_goal_create`).
- Modify: `apps/expenses/tests/test_expenses_tools.py`, `apps/expenses/tests/test_expenses_chat.py` (every `currency_evidence` / `ask_currency` / `currency_assumed` case).
- Modify: `tools/evals/tool_routing.py`.
  - No case passes `currency_evidence`.
  - Fix `_reset`'s comment ("the usual currency an unnamed 50k is logged in"): the model now judges it.
  - Add one case that must ask, `en-expense/must-ask`: seed a USD expense beside the VND one, send "lunch 14", set `asks=True`, and check that nothing is written.

**Interfaces:**
- `_currency_or_ask(ctx, currency: str | None) -> str | dict` returns the code, or `{"error": "ask_currency", "used": [...]}` when `currency is None`. It has no `named` bool.
- `goal_create` with an `account` keeps today's rule: the fund takes the account's currency. A different explicit `currency` still reaches `create_goal`, which refuses it (`goal_account`). The `_names_currency` reconciliation there goes.

- [ ] **Step 1: Write the failing tests.**
  - log with `currency="JPY"` and no other evidence logs JPY.
  - log with no `currency` answers `ask_currency` with `used`, even when every recent expense is in VND (the old default is gone).
  - The same two cases for `account_create`, `lend` and `goal_create`.
  - Delete or rewrite every test of evidence matching, such as `"$14"` or `"50k dong"`.
- [ ] **Step 2: Run them.** Capture the RED run: `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest apps/expenses/tests/test_expenses_tools.py -q -p no:cacheprovider`.
- [ ] **Step 3: Implement.**
  - Rewrite `_CURRENCY` (ASCII) to say:
    - Pass `currency` (ISO 4217) when the user named it anywhere in this conversation ("20 trieu yen", "$14", "50k dong").
    - Also pass it when the conversation or the amount leaves no doubt, such as a currency agreed on earlier in this chat, or the user's own words about where they live or get paid.
    - Otherwise leave it out. The result `ask_currency` lists the user's recent currencies in `used`.
    - When `used` holds one currency and nothing in the message points elsewhere, that is no doubt: call again with it.
    - Ask only when `used` holds several or none. Ask an open question naming them ("VND hay JPY?"), never a yes/no question, then call again with `currency`.
    - Remove the "trailing k" and "never guess" sentences.
  - Delete the regex, `_names_currency` and their ponytail comments.
  - Drop `currency_evidence` from the four signatures, and `currency_assumed` from their results.
- [ ] **Step 4: Get the tests green.** Run the touched files, then the full expenses suite once (~9-15 min).
- [ ] **Step 5: Lint.** `~/.local/bin/uv.exe run ruff check apps/expenses tools/evals` and `ruff format --check`.
- [ ] **Step 6: Commit.** `refactor(expenses): the model picks the currency; drop the evidence regex`.

### Task 2: Fund chat tools — `goal_update`, no duplicates, no fund-word regex

**Files:**
- Modify: `apps/expenses/service/goals.py` (`_FUND_WORDS`, `_bare`, `find_goals`).
- Modify: `apps/expenses/service/tools.py` (`_GOAL_CREATE`, `_GOAL_ADD`, `_GOALS`, `expenses_goal_create`, the new `expenses_goal_update`, `TOOLS`).
- Modify: `apps/expenses/app.toml` if tools are listed there.
- Modify: `apps/expenses/tests/test_expenses_goals*.py` (or wherever the goal tool tests live).
- Modify: `tools/evals/tool_routing.py` (new cases, below).
- Modify: `server/legal/privacy.html` only if it lists chat capabilities (check; it likely does not).

**Interfaces:**
- `find_goals(rows, text)` matches an id, else `plain(name) == plain(text)` with no word stripping. Callers already return `unknown_fund` / `ambiguous_fund` with the candidates, and the descriptions already say to call again with an id.
- Factor `goal_add`'s resolve block into `async def _goal_of(ctx, text) -> <the goal row> | dict`, which `goal_add` and `goal_update` both use. Its `unknown_goal` / `ambiguous_goal` answers are unchanged.
- `@tool("expenses.goal_update", _GOAL_UPDATE) async def expenses_goal_update(ctx, goal: GoalName, target: Amount | None = None, due: Day | None = None, clear_due: bool = False) -> dict`
  - It resolves `goal` through `_goal_of`.
  - Editing a linked fund's target or due is allowed.
  - Carry `add_to_goal`'s ponytail comment: `edit_goal` is read-then-`$set`, and one reply's tool calls run concurrently.
  - It writes through the same storage path the REST whole-goal edit uses (`edit_goal` with a `GoalIn` built from the row, `target`/`due` replaced), so its checks run: the currency stays, `check_goal`. `due` takes any date, past or future (spec §1.1); `check_day` never runs on it (it rejects dates past tomorrow).
  - `clear_due=True` removes the date. `due` and `clear_due` together answers `{"error": "due_conflict"}` (a tool dict, no AppError).
  - It returns `_goal_row(out) | {"display": _goal_card(out, "goal_added")}`.
  - Neither `target` nor `due` nor `clear_due` given → `{"error": "nothing_to_update"}`.
- `expenses_goal_create`: when a goal whose `plain(name)` equals `plain(name)` already exists, it returns `{"error": "goal_exists", "goal": _goal_row(<that goal's GoalOut>)}` and creates nothing. The REST create stays unchanged: names are not unique there (spec §1.1).
- Descriptions (ASCII):
  - `_GOAL_CREATE` adds: "goal_exists means the user already has a fund with that name: offer to change it with expenses.goal_update instead of creating another. A second fund with the same name is made on the Funds screen."
  - `_GOAL_ADD`, `_GOAL_UPDATE` and `_FUND` (the log tool's fund parameter) say: "goal is the fund's name without the word fund (quy), as expenses.goal_create takes it, or its id from expenses.goals." This replaces the deleted `_FUND_WORDS` stripping without a second tool call.
  - `_GOAL_UPDATE`: "Change one of the user's funds: its target amount, or the day they want it by (due, YYYY-MM-DD), or clear_due to remove the date ("dat han quy Mua nha 23/10/2030", "doi muc tieu quy Tet thanh 15tr"). It never renames or deletes a fund: the user does that on the Funds screen, which the card's Open button opens. The result's pace is how much to save a month; quote it as given, in the fund's currency, and never convert it to other units."
  - `_GOALS` and `_GOAL_ADD` each gain the sentence: "Renaming or deleting a fund happens on the Funds screen; no tool does it."

- [ ] **Step 1: Write the failing tests.**
  - `find_goals` no longer matches "quy Tet" to "Tết". The tool then answers `unknown_fund` with the list.
  - goal_update sets due → the result's `pace` is present (the card has no pace param: exactly 8, spec §5.2).
  - goal_update clear_due works, a target edit works, and a non-matching name answers `unknown_goal` with candidates.
  - An empty update answers `nothing_to_update`.
  - goal_create with an existing name answers `goal_exists` and inserts nothing; REST create with a duplicate name still succeeds.
- [ ] **Step 2: Run them.** Capture the RED run.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Get the tests green.** Touched files, then the full expenses suite once.
- [ ] **Step 5: Add two routing eval cases.** No live run here; Task 5 runs them.
  - `vi-fund/dat-han`: the run seeded with a JPY fund "Mua nha" (no due; `_FUNDS` needs a currency column and `Fund` a `due` field); message "dat han quy Mua nha la 23/10/2030" → `expenses.goal_update`, never `goal_create`.
  - `vi-fund/dat-han` also needs a `State.fund_due(name, date)` predicate.
  - `vi-fund/tao-trung`: an existing fund "Tet"; message "tao quy Tet 10tr" → `goal_create`, which answers `goal_exists`.
    - Set `asks=True`, because the reply must offer to update instead.
    - Check `len(s.funds) == len(_FUNDS)` and `_funds_as_seeded()`.
  - Follow the file's existing case shape.
- [ ] **Step 6: Commit.** `feat(expenses): goal_update in chat, no duplicate fund names, no fund-word regex`.

### Task 3: The `goal_update` tool label on Android and web

There is no card, `GOAL_EVENTS` or card-string change: `goal_update` reuses `goal_added` (review change 5).

**Files:**
- Modify: `apps/expenses/ui/src/main/kotlin/ExpensesAppEntry.kt`. Add `"expenses.goal_update" -> R.string.expenses_tool_goal_update` to `toolLabel`.
- Modify: `res/values/strings.xml` and `res/values-vi/strings.xml`. Add `expenses_tool_goal_update`, matching the sibling `expenses_tool_goal_*` strings' wording style. Read them first.
- Modify: `web/src/apps/expenses/expensesLogic.ts`. Add the `expensesToolLabel` case.
- Test: `AppEntryConformanceTest` must cover the tool label (it parses every `@tool`, so it goes red before the label exists). Extend the existing tool-label tests on both clients, if any, with one identical title.

- [ ] **Step 1: Write the failing tests** on both clients.
- [ ] **Step 2: Run them.** Capture the RED run.
  - Gradle: `JAVA_TOOL_OPTIONS="-Djdk.net.unixdomain.tmpdir=C:/dev/.udstmp" bash /c/dev/gradle-locked.sh :app:testDebugUnitTest --tests '*AppEntryConformanceTest*' :apps-expenses-ui:testDebugUnitTest --console=plain -q` (unsandboxed).
  - Web: `cd web && npx vitest run src/apps/expenses`.
- [ ] **Step 3: Implement.** Run codegen for the strings.
- [ ] **Step 4: Get it green.**
  - Gradle: `:apps-expenses-ui:testDebugUnitTest ktlintCheck`.
  - Web: `npm run typecheck`, `npm run lint`, vitest on expenses.
  - `uv run python tools/lint/check_parity.py`.
- [ ] **Step 5: Commit.** `feat(expenses): label the goal_update tool on both clients`.

### Task 4: Memory — the merge model flags language facts; no regex

**Files:**
- Modify: `server/agent/memory.py` (`_LANGUAGE_WORD`, `_LANGUAGE_NAME`, `_SPEAKING`, `_LANGUAGE_LAST`, `_is_language_fact`, `FactMemory.recall`, `FactMemory.merge`, `_merge_prompt`).
- Create: `server/maintenance/purge_language_facts.py` (plus `server/maintenance/__init__.py` if missing), a one-off backfill.
  - It lives in `server/`, because the prod image copies only `server/` and `apps/`, and Mongo is reachable only on the compose network.
- Modify: `server/tests/test_memory*.py` (the filter tests).
- Modify: `tools/evals/language_drift.py` (CASES that seed stored language facts; see Step 5).

**Interfaces:**
- The merge agent's `output_type` becomes `list[MergedFact]`, where `class MergedFact(BaseModel): text: str; about_language: bool`.
  - The `about_language` field description: "true when the fact says which language the user communicates in or wants replies in (speaks, writes, prefers); false for a language they study or teach, or a country or currency".
  - `merge` computes two lists:
    - `returned = _normalize_facts([f.text for f in output], max_facts)`
    - `kept = _normalize_facts([f.text for f in output if not f.about_language], max_facts)`
  - It rejects on `_would_wipe(current, returned)` and stores `kept`. Filtering before the cap means a language fact never takes a slot from a real one.
  - The prompt keeps "never record which language…" and adds: "mark any such fact about_language: true instead of rewording it".
- `recall` returns the stored facts unfiltered (`memory.facts[: self._max_facts]`).
- The backfill script:
  - Prod run: `docker compose exec api uv run --no-sync python -m server.maintenance.purge_language_facts --mongo mongodb://mongo:27017 --db <prod db> [--apply]`. It inherits the container's LLM key.
  - For each `user_memories` row, it makes one model call with the same `MergedFact` schema ("classify each fact; return them unchanged") and drops the flagged facts.
  - Dry-run by default: it prints user ids and the dropped facts.
  - `--apply` writes the changes.
  - It reuses the server's model factory and settings.
  - It exposes its classifier as a function that the eval imports.

- [ ] **Step 1: Write the failing tests.**
  - A FunctionModel/TestModel merge returning `[{"text": "User likes cats", "about_language": false}, {"text": "User speaks Japanese", "about_language": true}]` stores only the cat fact.
  - recall returns stored facts as they are.
  - The backfill run on a seeded Mongo with a fake model drops only the flagged facts, and only with `--apply`.
  - Delete the regex filter tests.
- [ ] **Step 2: Run them.** Capture the RED run.
- [ ] **Step 3: Implement.** Delete the four regexes and `_is_language_fact`.
- [ ] **Step 4: Get the server tests green.** `SUPERIN_MONGODB_URI=mongodb://localhost:27024 ~/.local/bin/uv.exe run pytest server/tests -q -p no:cacheprovider -k memory`, then the full `server/tests` once.
- [ ] **Step 5: Change the eval.**
  - MERGES switches to `output_type=list[MergedFact]` and checks two things:
    - (a) the unflagged texts hold no language fact (keep the eval's own regex: it measures);
    - (b) the flagged texts are exactly the seeded language facts.
  - The three legacy-fact CASES get a CLASSIFY step before seeding:
    - Run the backfill's classifier over `_FACTS_EN` / `_FACTS_VI`.
    - Print PASS/FAIL that exactly "User communicates in Vietnamese." / "Người dùng dùng tiếng Việt" were flagged.
    - Seed the kept list, then run the chat.
  - Update the comment above CASES.
  - Do not run the eval live; Task 5 does.
- [ ] **Step 6: Commit.** `refactor(agent): the merge model flags language facts; drop the regex filter`.

### Task 5 (controller): Specs, evals and the backfill

- [ ] **Step 1: Amend the specs.**
  - Wave-2 §1 line 86 and the `expenses.log` row now state the owner's 2026-10-23 rule: the model picks; it asks when unclear.
  - Funds §5.1 gains `goal_update` and `goal_exists`.
  - Funds §5.1's "(plan 1) Matching ignores … a leading quỹ or a trailing fund does not count" is rewritten: matching is exact after `plain()`, and the model passes the name without "quỹ".
  - Funds §5.2 says `goal_added` covers money moved and a target or due edit.
  - §8's "delete and rename tools" stays out of scope.
- [ ] **Step 2: Run the routing eval.** `--runs 1 --only vi-expense/control vi-expense/card-payment vi-expense/bill-owed vi-lend/cho-muon vi-lend/no-toi vi-lend/muon vi-fund/tao vi-fund/chi-tu-quy vi-fund/chi-control vi-fund/de-danh vi-fund/dat-han vi-fund/tao-trung en-expense/must-ask`.
- [ ] **Step 3: Run the language eval.** `--runs 1 --only en-expense/en-facts en-reminder/en-facts en-expense/vi-facts vi-unaccented/en-facts vi-accented/en-facts merge/en-facts merge/vi-facts`.
- [ ] **Step 4: Gate.** `bash tools/local/gate.sh all`, unsandboxed, with the emulator closed.
- [ ] **Step 5: Merge and deploy, in this order** (review change 10).
  1. Merge into a detached `origin/master` with `--no-ff`.
  2. Back up prod Mongo, as the deploy script does.
  3. Run the backfill on prod as a dry-run inside the running (old) api container; this needs the script, see below.
  4. Read its output, then run it with `--apply`.
  5. Run `deploy-server.sh --skip-gate`.
  6. Push master.
  - The old image has no script. Copy it in with `docker compose cp` before running it. The backfilled list is a subset of what the old server's recall filter already hides, so running it before the deploy is safe.
