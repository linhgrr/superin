# Consistency Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Every app's tools name the day, the verbs, funds and list results the same way, and the piled-up
entities can be deleted several at once with one confirm.

**Architecture:** Model-facing renames and shape changes in each app's `service/tools.py` (and context hooks),
client label maps that know both old and new tool names, the routing eval's case names kept in step.

**Tech Stack:** FastAPI + pydantic-ai tools via `server.sdk.tool`; Android Compose; Next.js.

**Spec:** `docs/superpowers/specs/2026-10-30-consistency-design.md`.

## Global Constraints

- Tool names, parameters and results only; REST routes, REST bodies and chat cards unchanged.
- Tools return dicts and never raise; descriptions ASCII, list every outcome, name the keys they return.
- No regex or word list over user text.
- Every tool result stays under dispatch's 8,000 characters.
- `tools/evals/tool_routing.py` and `tools/evals/ask_persona_cases.py`: rename tool names in `must_call`/
  `must_not_call` and anything parsing results, so the suite still loads (`_all_cases()` must run); the eval is NOT
  run (owner's call).
- Python via `~/.local/bin/uv.exe run`; tests on `SUPERIN_MONGODB_URI=mongodb://localhost:27031`, one pytest at a
  time; ruff check + format; `tools/lint/check_isolation.py`, `tools/lint/check_parity.py`.
- Commit trailer `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`. Never commit `app-marketing-context.md`
  or `docs/superpowers/plans/2a-task*-report.md`. No bare `git stash`.

---

### Task 1: `day` everywhere (spec §1)
Rename the parameters in the table, their description sentences and shared fragments; tests that call the tools by
keyword follow. Commit `refactor(tools): the day something happened is day in every app`.

### Task 2: one name per thing (spec §2)
`shopping.remove` → `shopping.delete` (`removed` → `deleted`); `expenses.goal*`/`goals` → `fund*`/`funds`,
`goal_id` → `fund_id`; context hooks, hints, trash notes, tests. Clients: Android `apps/shopping/ui` and
`apps/expenses/ui` `*AppEntry.kt` `toolLabel` maps and the web `*Logic.ts` label switches gain the new names and
keep the old ones; client tests for one new and one old name each, same titles on both (parity lint). Commit
`refactor(tools): shopping.delete and fund tools, named as the user says them`.

### Task 3: delete several at once (spec §3)
The six list-id deletes, one confirm for the set, miss = nothing deleted, `{"deleted": [rows]}`. Model the code on
`shopping.delete`. Tests per tool: three ids one confirm; one missing id deletes nothing; duplicates collapsed; 21
ids refused by validation; each deleted row lands in the trash. Commit `feat(tools): delete several at once in every app
that piles things up`.

### Task 4: one shape for lists (spec §4)
The table's tools; caps from a size test at field caps; descriptions name the keys. Commit
`refactor(tools): every list answers its rows and total`.
