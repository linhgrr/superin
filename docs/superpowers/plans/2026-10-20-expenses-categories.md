# Expenses Phase 1 · Plan 1 — Custom categories — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Expenses categories become the user's own: seven editable defaults plus categories they add, rename, re-emoji and delete (expenses move to Other, with Undo), from chat, Android and web.

**Architecture:**
- **Server:** a new `expenses.categories` collection and `apps/expenses/service/categories.py` holding every rule (seeding, lookup by key or name, create/update/delete/restore). `Expense.category` stays a string key, so stored expenses need no migration; the closed `Category` Literal goes away. REST gains `/categories` routes and the month read gains `categories` + `custom_categories`. Tools resolve a category by key or name and gain four category tools.
- **Rollout:** `CUSTOM_CATEGORIES = False` ships with this plan. Creating is refused until the owner's Android build with this plan is live on Play (old builds decode a category as a closed enum).
- **Clients:** the `ExpenseCategory` enum becomes `DefaultCategory` (the seven defaults' label and glyph) plus a `CategoryLook` resolved from the user's list. One categories sheet with two pages (list ↔ edit); the expense editor adds a category inline. Web mirrors Android line for line.

**Tech Stack:** FastAPI + Beanie 1.30 (Mongo 4.4 in prod), pydantic 2.13, pytest. Kotlin / Compose Material 3, Ktor + MockEngine, Robolectric, JUnit4. Next.js + React + motion, vitest, openapi-typescript.

**Spec:** `docs/superpowers/specs/2026-10-20-expenses-budget-design.md` §1 (categories), §6 (tests), §7 (release). The wave-2 spec `docs/superpowers/specs/2026-10-05-mini-apps-wave2-design.md` §1 conventions still apply. Read both before any task.

## Global Constraints

- Repo rules in `AGENTS.md` are binding.
  - `apps/expenses/service` imports only stdlib, third-party packages and `server.sdk`.
  - `apps/expenses/ui` declares no `project(":` dependency.
  - Data access goes through `ctx.repo(Model)` only (`tools/lint/check_isolation.py`).
  - Never hand-edit a `generated/` folder; run `uv run python tools/codegen/generate.py` (it also writes `web/src/generated/api.d.ts`, the web strings and icons).
  - Errors are `AppError("expenses_…")`, each with a string of the same name in `values/` and `values-vi/` and an entry in both clients' `EXPENSES_MESSAGES`.
  - The backend never emits prose.
- Model-facing text (tool names, descriptions) is English literals. Every user-facing string is a resource, EN `values/` + VI `values-vi/`, prefix `expenses_`. Vietnamese says **"danh mục"** for category, as the existing strings do. No literal in `Text(`.
- Colours only from `MaterialTheme.colorScheme` / web theme classes, text styles from typography, gaps from `Spacing`. Every UI state change animates (owner rule).
- Every screen is `<X>Route` + `<X>Screen`; a Screen never receives a ViewModel; Screens and sheets have light and dark `@Preview`s.
- No new Gradle, npm or Python dependency.
- Prod Mongo is 4.4: no 5.0+ operators.
- **Category rules (spec §1):** key `^[a-z0-9_]{1,32}$`, stable forever; name 1..40 after trim; emoji 1..16 chars; defaults `food, transport, shopping, bills, entertainment, health, other` in that order; custom key `"c" + secrets.token_hex(4)`; cap 50; `other` cannot be deleted; a custom category always has a name.
- **No model with a defaulted field is used as both a request body and a response** (FastAPI would split it into `-Input`/`-Output` and break codegen's owner map). `CategoryDeleted` is both, so every field is required.
- Stage explicit paths only (`git add <paths>`), check `git diff --cached --stat` before each commit. Never commit `app-marketing-context.md`. Conventional commits ending with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- Kotlin work routes through kta-* tooling: `@Composable` code → `kta-compose-developer`; Kotlin tests → `kta-unit-test`; every Kotlin diff gets `kta-code-review`. Every implementer invokes `ponytail:ponytail` before writing code.
- **Environment:** pytest needs `docker run -d --rm --name superin-gate-mongo -p 27019:27017 mongo:7` once, then `SUPERIN_MONGODB_URI=mongodb://localhost:27019 uv run pytest …`. Gradle (Git Bash): `export JAVA_HOME="/c/Program Files/Amazon Corretto/jdk21.0.2_13"` and run through `bash /c/dev/gradle-locked.sh …`. Never two Gradle builds at once; close any emulator before a full Gradle run. Web: `cd web && npm test`, `npm run typecheck`, `npm run lint`.
- Deliberate deviations from the spec, settled while writing this plan (already folded into the spec): edit is `PUT /categories/{key}` with both fields (generated Kotlin cannot send an explicit `null`); sheets never stack, so the expense editor adds a category inline and one categories sheet has two pages; `POST /categories` takes only `{name, emoji}` until plan 2 adds `month`/`limits`; one insert attempt for a custom key (a 32-bit collision inside one user's ≤50 keys is not a real case).

---

## File structure

```
apps/expenses/
  app.toml                              collections += "expenses.categories"
  service/models.py                     Category Literal → CategoryKey/CategoryRef/CategoryName/CategoryEmoji;
                                        ExpenseCategory document; CategoryIn/Out, MovedLimit, CategoryDeleted;
                                        ExpenseMonth += categories, custom_categories
  service/categories.py      (new)      CUSTOM_CATEGORIES, DEFAULTS, plain(), user_categories(), find_category(),
                                        category_keys(), require_key(), create/update/delete/restore_category(), to_category_out()
  service/api.py                        /categories routes; expense writes check the key; restore maps a gone key to other
  service/tools.py                      category by key or name; card += categoryName, categoryEmoji; 4 new tools
  tests/test_expenses_categories.py (new)  REST + rules
  tests/test_expenses_api.py            month read carries categories
  tests/test_expenses_tools.py          card params, resolution, new tools
  ui/src/main/kotlin/ExpenseCategory.kt DefaultCategory, CategoryLook, lookOf(), CategoryGlyph
  ui/src/main/kotlin/ExpensesApi.kt     categories(), createCategory(), updateCategory(), deleteCategory(), restoreCategory()
  ui/src/main/kotlin/ExpensesViewModel.kt  content += categories, customCategories; category mutations
  ui/src/main/kotlin/ExpenseEditor.kt   draft.category is a key; chips from the user's list; inline add row
  ui/src/main/kotlin/CategoriesSheet.kt (new)  list page + edit page + delete confirm
  ui/src/main/kotlin/ExpensesScreen.kt  looks by key; "Manage categories" row; sheet + Undo snackbar wiring
  ui/src/main/kotlin/ExpensesChatCard.kt card's category from params
  ui/src/main/kotlin/ExpensesAppEntry.kt toolLabel for 4 tools
  ui/src/main/res/values{,-vi}/strings.xml
web/src/apps/expenses/
  expensesApi.ts, expensesLogic.ts, ExpensesController.ts, ExpenseEditorSheet.tsx, CategoriesSheet.tsx (new),
  ExpensesScreen.tsx, ExpensesChatCard.tsx, + their tests
server/legal/privacy.html               expenses line mentions categories
```

---

### Task 1: Server — category data, seeding, and key checks on expense writes

**Files:**
- Create: `apps/expenses/service/categories.py`
- Modify: `apps/expenses/service/models.py`, `apps/expenses/service/api.py`, `apps/expenses/app.toml`
- Test: `apps/expenses/tests/test_expenses_categories.py` (new), `apps/expenses/tests/test_expenses_api.py`

**Interfaces:**
- Produces (models.py): `CategoryKey`, `CategoryRef`, `CategoryName`, `CategoryEmoji` (Annotated str types); `ExpenseCategory` (Document: `user_id, key, name, emoji, position, created_at`); `CategoryIn {name: str|None, emoji: str|None}` (both required); `CategoryOut {key, name, emoji, is_default}`; `MovedLimit {currency, from_month, amount: Money}`; `CategoryDeleted {id, position, category: CategoryOut, moved_expense_ids: list[str], moved_limits: list[MovedLimit]}`; `ExpenseMonth.categories: list[CategoryOut]`, `ExpenseMonth.custom_categories: bool`.
- Produces (categories.py): `CUSTOM_CATEGORIES: bool`, `DEFAULTS: dict[str, str]` (key → English label, in order), `OTHER = "other"`, `CATEGORY_CAP = 50`, `plain(text) -> str`, `async user_categories(ctx) -> list[ExpenseCategory]`, `find_category(rows, text) -> ExpenseCategory | None`, `async category_keys(ctx) -> set[str]`, `async require_key(ctx, key) -> None`, `to_category_out(row) -> CategoryOut`, `custom_categories_on() -> bool`. (create/update/delete/restore come in Task 2.)

- [ ] **Step 1: Write the failing tests**

`apps/expenses/tests/test_expenses_categories.py`:

```python
import asyncio
import sys

from server.tests.conftest import auth_headers

CATS = "/v1/apps/expenses/categories"
EXPENSES = "/v1/apps/expenses/expenses"
DEFAULT_KEYS = ["food", "transport", "shopping", "bills", "entertainment", "health", "other"]


def categories_module():
    return sys.modules["superin_apps.expenses.service.categories"]


def lunch(**overrides) -> dict:
    body = {"amount": "14.00", "currency": "USD", "title": "Lunch", "category": "food", "spent_on": "2026-10-05"}
    return body | overrides


async def test_first_read_seeds_the_seven_defaults_in_order(expenses_client):
    rows = (await expenses_client.get(CATS)).json()
    assert [r["key"] for r in rows] == DEFAULT_KEYS
    assert all(r["is_default"] and r["name"] is None and r["emoji"] is None for r in rows)


async def test_two_concurrent_first_reads_seed_once(expenses_client):
    first, second = await asyncio.gather(expenses_client.get(CATS), expenses_client.get(CATS))
    assert first.status_code == second.status_code == 200
    assert [r["key"] for r in (await expenses_client.get(CATS)).json()] == DEFAULT_KEYS


async def test_categories_are_per_user(expenses_client, entitled_user):
    other = await entitled_user("dev-expenses-2")
    await expenses_client.put(f"{CATS}/food", json={"name": "Ăn", "emoji": None})
    theirs = (await expenses_client.get(CATS, headers=other)).json()
    assert theirs[0] == {"key": "food", "name": None, "emoji": None, "is_default": True}


async def test_an_expense_must_name_one_of_the_users_categories(expenses_client):
    assert (await expenses_client.post(EXPENSES, json=lunch(category="rent"))).status_code == 422
    assert (await expenses_client.post(EXPENSES, json=lunch(category="Food"))).status_code == 422  # pattern
    row = (await expenses_client.post(EXPENSES, json=lunch())).json()
    patched = await expenses_client.patch(f"{EXPENSES}/{row['id']}", json={"category": "rent"})
    assert patched.status_code == 422 and patched.json()["error"]["code"] == "expenses_unknown_category"


async def test_the_month_read_carries_the_categories_and_the_switch(expenses_client, monkeypatch):
    month = (await expenses_client.get(EXPENSES, params={"month": "2026-10"})).json()
    assert [c["key"] for c in month["categories"]] == DEFAULT_KEYS
    assert month["custom_categories"] is False
    monkeypatch.setattr(categories_module(), "CUSTOM_CATEGORIES", True)
    month = (await expenses_client.get(EXPENSES, params={"month": "2026-10"})).json()
    assert month["custom_categories"] is True
```

An `AppError` answers `{"error": {"code": ..., "params": ..., "request_id": ...}}` (server/errors.py `ErrorEnvelope`).

- [ ] **Step 2: Run them to see them fail**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27019 uv run pytest apps/expenses/tests/test_expenses_categories.py -q`
Expected: FAIL (404 on `/categories`, `KeyError` on `categories`).

- [ ] **Step 3: Models**

In `apps/expenses/service/models.py`:

1. Replace the `Category = Literal[...]` line and its comment with:

```python
# A category is the user's own (spec §1): a stable key into expenses.categories. Output models
# carry it as a plain str. Pre-Phase-1 Android builds decode it as a closed enum, which is why
# categories.CUSTOM_CATEGORIES keeps every key one of the seven defaults until their successor ships.
CategoryKey = Annotated[str, Field(pattern=r"^[a-z0-9_]{1,32}$")]
# What a tool may say instead of a key: the user's name for it (categories.find_category).
CategoryRef = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=40)]
CategoryName = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=40)]
# One grapheme, which the clients check; the server only bounds the length.
CategoryEmoji = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=16)]
```

Add `StringConstraints` to the pydantic import and drop `Literal` from the typing import if nothing else uses it.

2. `Expense.category: str`; `ExpenseIn.category: CategoryKey`; `ExpenseUpdate.category: CategoryKey | None = None`; `ExpenseOut.category: str`; `CategoryTotal.category: str`.

3. Add after `Expense`:

```python
class ExpenseCategory(Document):
    user_id: str
    key: str
    # None: the default's label, which the clients localize (expenses_category_<key>).
    name: str | None = None
    # None: the default's glyph, or Other's for a custom category.
    emoji: str | None = None
    position: int
    created_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "expenses.categories"
        # One row per key per user: it also makes a concurrent first-read seed insert each default once.
        indexes = [IndexModel([("user_id", 1), ("key", 1)], unique=True)]


class CategoryIn(BaseModel):
    # Both keys required, either may be null: the edit sheet always sends both, so null can mean
    # "back to the default" (spec §1.3).
    name: CategoryName | None
    emoji: CategoryEmoji | None


class CategoryOut(BaseModel):
    key: str
    name: str | None
    emoji: str | None
    is_default: bool


class MovedLimit(BaseModel):
    currency: str
    from_month: str
    amount: Money


ObjectIdStr = Annotated[str, Field(pattern=r"^[0-9a-f]{24}$")]


class CategoryDeleted(BaseModel):
    """What DELETE /categories/{key} answers and the only body its restore takes (wave-2 §1.4).

    Every field required: it is both a response and a request body, and a defaulted field would
    split it into -Input/-Output schemas.
    """

    id: ObjectIdStr
    position: int
    category: CategoryOut
    moved_expense_ids: list[ObjectIdStr]
    # Always empty until plan 2 folds limits into Other.
    moved_limits: list[MovedLimit]
```

4. `ExpenseMonth` gains `categories: list[CategoryOut]` and `custom_categories: bool`.

5. `DOCUMENTS = [Expense, ExpenseCategory]`.

In `apps/expenses/app.toml`: `collections = ["expenses.expenses", "expenses.categories"]`.

- [ ] **Step 4: `categories.py` (reads and checks)**

Create `apps/expenses/service/categories.py`:

```python
"""The user's own categories (spec §1): seeded defaults, lookup by key or name, and the rules
REST and the tools share."""

import unicodedata

from server.sdk import AppContext, AppError

from .models import CategoryOut, ExpenseCategory

# ponytail: a rollout switch, not config (spec §1.1, §7). Pre-Phase-1 Android builds decode a
# category as a closed enum, so no custom key may exist until the build that reads strings is
# live on Play. Flip to True then; delete the switch once no older build is in use.
CUSTOM_CATEGORIES = False

# The seven seeded keys in their order, with the English label a tool may match and speak.
# The clients localize these labels themselves (expenses_category_<key>).
DEFAULTS = {
    "food": "Food",
    "transport": "Transport",
    "shopping": "Shopping",
    "bills": "Bills",
    "entertainment": "Entertainment",
    "health": "Health",
    "other": "Other",
}
OTHER = "other"
# ponytail: a flat cap; raise it if someone reaches it.
CATEGORY_CAP = 50


def custom_categories_on() -> bool:
    # Read at call time, so a test's monkeypatch of the module global is seen.
    return CUSTOM_CATEGORIES


def plain(text: str) -> str:
    # Case, diacritics and spacing do not count: "Cà Phê" and "ca phe" are one name.
    folded = unicodedata.normalize("NFKD", text.casefold().replace("đ", "d"))
    return " ".join("".join(c for c in folded if not unicodedata.combining(c)).split())


async def user_categories(ctx: AppContext) -> list[ExpenseCategory]:
    """The user's categories in position order, seeding the defaults on the first read.

    Other is seeded last, so its presence means a seed finished. A concurrent first read loses
    each insert to the unique index and moves on.
    """
    from pymongo.errors import DuplicateKeyError

    repo = ctx.repo(ExpenseCategory)
    rows = await repo.find().sort("position").to_list()
    if any(r.key == OTHER for r in rows):
        return rows
    for position, key in enumerate(DEFAULTS):
        try:
            await repo.insert(key=key, position=position)
        except DuplicateKeyError:
            pass
    return await repo.find().sort("position").to_list()


def find_category(rows: list[ExpenseCategory], text: str) -> ExpenseCategory | None:
    """A key, else a name: the user's own, or a default's English label (spec §1.4)."""
    for row in rows:
        if row.key == text:
            return row
    wanted = plain(text)
    for row in rows:
        names = {row.name, DEFAULTS.get(row.key)} - {None}
        if any(plain(n) == wanted for n in names):
            return row
    return None


async def category_keys(ctx: AppContext) -> set[str]:
    return {r.key for r in await user_categories(ctx)}


async def require_key(ctx: AppContext, key: str) -> None:
    if key not in await category_keys(ctx):
        raise AppError("expenses_unknown_category", status_code=422)


def to_category_out(row: ExpenseCategory) -> CategoryOut:
    return CategoryOut(key=row.key, name=row.name, emoji=row.emoji, is_default=row.key in DEFAULTS)
```

(`DuplicateKeyError` is pymongo's, a third-party import; it is imported at module top in the final code if ruff prefers — keep it top-level: `from pymongo.errors import DuplicateKeyError`.)

- [ ] **Step 5: REST — the list route, the month read, key checks**

In `apps/expenses/service/api.py`:

```python
from .categories import OTHER, category_keys, custom_categories_on, require_key, to_category_out, user_categories
from .models import CategoryOut  # plus the existing imports


@router.get("/categories", response_model=list[CategoryOut])
async def read_categories(ctx: AppContext = Ctx) -> list[CategoryOut]:
    return [to_category_out(r) for r in await user_categories(ctx)]
```

`read_month` adds to its `ExpenseMonth(...)`:

```python
        categories=[to_category_out(r) for r in await user_categories(ctx)],
        custom_categories=custom_categories_on(),
```

`create_expense`: `await require_key(ctx, body.category)` before the insert.
`update_expense`: `if body.category is not None: await require_key(ctx, body.category)` before the update.
`restore_expense`: Undo must not fail because the category went meanwhile:

```python
    fields = body.model_dump()
    # The category may have been deleted since; its expenses live in Other now, and so does this one.
    if fields["category"] not in await category_keys(ctx):
        fields["category"] = OTHER
    expense = await ctx.repo(Expense).restore(expense_id, **fields)
```

- [ ] **Step 6: Run the tests**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27019 uv run pytest apps/expenses/tests -q`
Expected: the new file passes except `test_categories_are_per_user` (needs PUT, Task 2) — mark it `@pytest.mark.skip("PUT lands in Task 2")` for this commit and remove the mark in Task 2. The existing API and tool tests still pass (`test_create_rejects_invalid_fields`'s `{"category": "rent"}` is now refused by the key check). If a tool test fails because `Category` disappeared from `tools.py`'s imports, apply the one-line import fix from Task 3 Step 3 now (`Category` → `CategoryRef`).

- [ ] **Step 7: Lint and commit**

```bash
uv run ruff check apps/expenses && uv run ruff format apps/expenses
uv run python tools/lint/check_isolation.py
git add apps/expenses/app.toml apps/expenses/service/models.py apps/expenses/service/categories.py apps/expenses/service/api.py apps/expenses/service/tools.py apps/expenses/tests/test_expenses_categories.py
git diff --cached --stat
git commit -m "feat(expenses): the user's own categories, seeded with the seven defaults

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 2: Server — create, edit, delete and restore a category

**Files:**
- Modify: `apps/expenses/service/categories.py`, `apps/expenses/service/api.py`
- Test: `apps/expenses/tests/test_expenses_categories.py`

**Interfaces:**
- Consumes: Task 1's models and helpers.
- Produces: `async create_category(ctx, body: CategoryIn) -> ExpenseCategory`, `async update_category(ctx, key, body: CategoryIn) -> ExpenseCategory`, `async delete_category(ctx, key) -> CategoryDeleted`, `async restore_category(ctx, key, body: CategoryDeleted) -> ExpenseCategory`. Routes: `POST /categories` (201 `CategoryOut`), `PUT /categories/{key}` (`CategoryOut`), `DELETE /categories/{key}` (`CategoryDeleted`), `POST /categories/{key}/restore` (`CategoryOut`). Errors: `expenses_custom_categories_off` 403, `expenses_category_name_required` 422, `expenses_category_limit` 409, `expenses_category_locked` 409, `expenses_not_found` 404.

- [ ] **Step 1: Write the failing tests** (append to `test_expenses_categories.py`; remove Task 1's skip mark)

```python
import pytest


@pytest.fixture
def custom_on(monkeypatch):
    monkeypatch.setattr(categories_module(), "CUSTOM_CATEGORIES", True)


async def test_creating_is_refused_while_the_switch_is_off(expenses_client):
    r = await expenses_client.post(CATS, json={"name": "Coffee", "emoji": "☕"})
    assert r.status_code == 403


async def test_create_appends_a_custom_category(expenses_client, custom_on):
    r = await expenses_client.post(CATS, json={"name": "  Coffee ", "emoji": "☕"})
    assert r.status_code == 201
    made = r.json()
    assert made["name"] == "Coffee" and made["emoji"] == "☕" and made["is_default"] is False
    assert made["key"].startswith("c") and len(made["key"]) == 9
    assert [c["key"] for c in (await expenses_client.get(CATS)).json()][-1] == made["key"]
    assert (await expenses_client.post(EXPENSES, json=lunch(category=made["key"]))).status_code == 201


async def test_a_custom_category_needs_a_name(expenses_client, custom_on):
    assert (await expenses_client.post(CATS, json={"name": None, "emoji": "☕"})).status_code == 422
    made = (await expenses_client.post(CATS, json={"name": "Coffee", "emoji": None})).json()
    assert (await expenses_client.put(f"{CATS}/{made['key']}", json={"name": None, "emoji": None})).status_code == 422


async def test_the_cap_is_fifty(expenses_client, custom_on):
    for i in range(50 - 7):
        assert (await expenses_client.post(CATS, json={"name": f"C{i}", "emoji": None})).status_code == 201
    assert (await expenses_client.post(CATS, json={"name": "One too many", "emoji": None})).status_code == 409


async def test_put_renames_a_default_and_null_restores_it(expenses_client):
    renamed = await expenses_client.put(f"{CATS}/food", json={"name": "Ăn uống ngoài", "emoji": "🍜"})
    assert renamed.json() == {"key": "food", "name": "Ăn uống ngoài", "emoji": "🍜", "is_default": True}
    back = await expenses_client.put(f"{CATS}/food", json={"name": None, "emoji": None})
    assert back.json() == {"key": "food", "name": None, "emoji": None, "is_default": True}
    assert (await expenses_client.put(f"{CATS}/nope", json={"name": "x", "emoji": None})).status_code == 404


async def test_other_cannot_be_deleted_but_can_be_renamed(expenses_client):
    assert (await expenses_client.delete(f"{CATS}/other")).status_code == 409
    assert (await expenses_client.put(f"{CATS}/other", json={"name": "Lặt vặt", "emoji": None})).status_code == 200


async def test_delete_moves_every_month_into_other_then_restore_moves_them_back(expenses_client):
    sept = (await expenses_client.post(EXPENSES, json=lunch(spent_on="2026-09-03"))).json()
    octo = (await expenses_client.post(EXPENSES, json=lunch())).json()
    bills = (await expenses_client.post(EXPENSES, json=lunch(category="bills"))).json()
    deleted = await expenses_client.delete(f"{CATS}/food")
    assert deleted.status_code == 200
    body = deleted.json()
    assert body["category"]["key"] == "food" and body["position"] == 0 and body["moved_limits"] == []
    assert sorted(body["moved_expense_ids"]) == sorted([sept["id"], octo["id"]])
    month = (await expenses_client.get(EXPENSES, params={"month": "2026-10"})).json()
    assert {i["id"]: i["category"] for i in month["items"]} == {octo["id"]: "other", bills["id"]: "bills"}
    assert "food" not in [c["key"] for c in month["categories"]]
    # A key that is gone is refused for new writes.
    assert (await expenses_client.post(EXPENSES, json=lunch())).status_code == 422

    restored = await expenses_client.post(f"{CATS}/food/restore", json=body)
    assert restored.status_code == 200 and restored.json()["key"] == "food"
    assert [c["key"] for c in (await expenses_client.get(CATS)).json()] == DEFAULT_KEYS
    month = (await expenses_client.get(EXPENSES, params={"month": "2026-10"})).json()
    assert {i["id"]: i["category"] for i in month["items"]} == {octo["id"]: "food", bills["id"]: "bills"}
    assert (await expenses_client.post(f"{CATS}/food/restore", json=body)).status_code == 404  # once


async def test_restore_leaves_an_expense_recategorised_meanwhile(expenses_client):
    row = (await expenses_client.post(EXPENSES, json=lunch())).json()
    body = (await expenses_client.delete(f"{CATS}/food")).json()
    await expenses_client.patch(f"{EXPENSES}/{row['id']}", json={"category": "bills"})
    await expenses_client.post(f"{CATS}/food/restore", json=body)
    month = (await expenses_client.get(EXPENSES, params={"month": "2026-10"})).json()
    assert month["items"][0]["category"] == "bills"


async def test_restore_only_takes_what_this_user_deleted(expenses_client, entitled_user):
    body = (await expenses_client.delete(f"{CATS}/food")).json()
    other = await entitled_user("dev-expenses-2")
    assert (await expenses_client.post(f"{CATS}/food/restore", json=body, headers=other)).status_code == 404
    assert (await expenses_client.post(f"{CATS}/bills/restore", json=body)).status_code == 404  # key mismatch


async def test_undoing_an_expense_delete_after_its_category_went_lands_in_other(expenses_client):
    row = (await expenses_client.post(EXPENSES, json=lunch())).json()
    gone = (await expenses_client.delete(f"{EXPENSES}/{row['id']}")).json()
    await expenses_client.delete(f"{CATS}/food")
    restored = await expenses_client.post(f"{EXPENSES}/{row['id']}/restore", json=lunch() | {"spent_on": gone["spent_on"]})
    assert restored.status_code == 200 and restored.json()["category"] == "other"
```

- [ ] **Step 2: Run them to see them fail**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27019 uv run pytest apps/expenses/tests/test_expenses_categories.py -q`
Expected: FAIL (405/404 on the new routes).

- [ ] **Step 3: The rules** (append to `categories.py`)

```python
import secrets

from beanie import PydanticObjectId
from beanie.operators import In, Set

from .models import CategoryDeleted, CategoryIn, Expense


def _not_found() -> AppError:
    return AppError("expenses_not_found", status_code=404)


async def _row(ctx: AppContext, key: str) -> ExpenseCategory:
    row = next((r for r in await user_categories(ctx) if r.key == key), None)
    if row is None:
        raise _not_found()
    return row


async def create_category(ctx: AppContext, body: CategoryIn) -> ExpenseCategory:
    if not CUSTOM_CATEGORIES:
        raise AppError("expenses_custom_categories_off", status_code=403)
    if body.name is None:
        raise AppError("expenses_category_name_required", status_code=422)
    rows = await user_categories(ctx)
    if len(rows) >= CATEGORY_CAP:
        raise AppError("expenses_category_limit", status_code=409)
    # ponytail: one attempt; two 32-bit keys colliding inside one user's 50 is not a real case.
    return await ctx.repo(ExpenseCategory).insert(
        key=f"c{secrets.token_hex(4)}", name=body.name, emoji=body.emoji, position=rows[-1].position + 1
    )


async def update_category(ctx: AppContext, key: str, body: CategoryIn) -> ExpenseCategory:
    row = await _row(ctx, key)
    if body.name is None and key not in DEFAULTS:
        raise AppError("expenses_category_name_required", status_code=422)
    updated = await ctx.repo(ExpenseCategory).update(str(row.id), {"name": body.name, "emoji": body.emoji})
    if updated is None:
        raise _not_found()
    return updated


async def delete_category(ctx: AppContext, key: str) -> CategoryDeleted:
    if key == OTHER:
        raise AppError("expenses_category_locked", status_code=409)
    row = await _row(ctx, key)
    # The category goes first, so no write after this can validate against the key: the
    # expenses found below are all there will be.
    gone = await ctx.repo(ExpenseCategory).delete(str(row.id))
    if gone is None:
        raise _not_found()
    expenses = ctx.repo(Expense)
    # ponytail: every moved id goes back to the client for Undo (spec §1.3); a server-side undo
    # token if someone's history makes this heavy.
    moved = [e.id for e in await expenses.find(Expense.category == key).to_list()]
    if moved:
        await expenses.find(In(Expense.id, moved)).update(Set({Expense.category: OTHER}))
    return CategoryDeleted(
        id=str(gone.id),
        position=gone.position,
        category=to_category_out(gone),
        moved_expense_ids=[str(i) for i in moved],
        moved_limits=[],
    )


async def restore_category(ctx: AppContext, key: str, body: CategoryDeleted) -> ExpenseCategory:
    if body.category.key != key:
        raise _not_found()
    # ScopedRepo.restore brings back only a document this user deleted, once (wave-2 §1.4).
    row = await ctx.repo(ExpenseCategory).restore(
        body.id, key=key, name=body.category.name, emoji=body.category.emoji, position=body.position
    )
    if row is None:
        raise _not_found()
    ids = [PydanticObjectId(i) for i in body.moved_expense_ids]
    if ids:
        # Only those still in Other: one the user recategorised meanwhile stays where they put it.
        await ctx.repo(Expense).find(In(Expense.id, ids), Expense.category == OTHER).update(
            Set({Expense.category: key})
        )
    return row
```

Move the new imports to the module top with the others (`categories.py` must not import `api`/`tools`; `models` only).

- [ ] **Step 4: The routes** (in `api.py`)

```python
CategoryPath = Annotated[str, Path(pattern=r"^[a-z0-9_]{1,32}$")]


@router.post("/categories", response_model=CategoryOut, status_code=201)
async def add_category(body: CategoryIn, ctx: AppContext = Ctx) -> CategoryOut:
    return to_category_out(await create_category(ctx, body))


@router.put("/categories/{key}", response_model=CategoryOut)
async def put_category(key: CategoryPath, body: CategoryIn, ctx: AppContext = Ctx) -> CategoryOut:
    return to_category_out(await update_category(ctx, key, body))


@router.delete("/categories/{key}", response_model=CategoryDeleted)
async def remove_category(key: CategoryPath, ctx: AppContext = Ctx) -> CategoryDeleted:
    return await delete_category(ctx, key)


@router.post("/categories/{key}/restore", response_model=CategoryOut)
async def undo_remove_category(key: CategoryPath, body: CategoryDeleted, ctx: AppContext = Ctx) -> CategoryOut:
    return to_category_out(await restore_category(ctx, key, body))
```

- [ ] **Step 5: Run the tests**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27019 uv run pytest apps/expenses/tests -q`
Expected: PASS.

- [ ] **Step 6: Lint and commit**

```bash
uv run ruff check apps/expenses && uv run ruff format apps/expenses && uv run python tools/lint/check_isolation.py
git add apps/expenses/service/categories.py apps/expenses/service/api.py apps/expenses/tests/test_expenses_categories.py
git diff --cached --stat
git commit -m "feat(expenses): add, rename, delete and restore a category; deleting moves its expenses to Other

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 3: Server — tools, card params, privacy line

**Files:**
- Modify: `apps/expenses/service/tools.py`, `server/legal/privacy.html`
- Test: `apps/expenses/tests/test_expenses_tools.py`

**Interfaces:**
- Consumes: Task 1–2 (`user_categories`, `find_category`, `create_category`, `update_category`, `delete_category`, `DEFAULTS`, `plain`).
- Produces: card params `{expenseId, amount, currency, category, categoryName, categoryEmoji, spentOn, monthTotal, event}` (`categoryName`/`categoryEmoji` are `""` when unset); tools `expenses.categories`, `expenses.category_create`, `expenses.category_update`, `expenses.category_delete`; tool errors `unknown_category` (with `categories`), `custom_categories_off`, `category_name_required`, `category_limit`, `category_locked`, `not_found`.

- [ ] **Step 1: Write the failing tests** (in `test_expenses_tools.py`)

Update `test_log_writes_and_returns_a_card_with_the_month_category_total`'s expected params to add `"categoryName": "", "categoryEmoji": ""`. Then add:

```python
def categories_module():
    return sys.modules["superin_apps.expenses.service.categories"]


async def test_log_takes_a_category_by_name_and_the_card_carries_its_look(expenses_client, expenses_user):
    t = tools()
    await expenses_client.put("/v1/apps/expenses/categories/food", json={"name": "Ăn uống", "emoji": "🍜"})
    out = await t.expenses_log(ctx(expenses_user), Decimal("45000"), "VND", "VND", "Bún chả", "an uong", date(2026, 10, 5))
    assert out["category"] == "food"
    assert out["display"]["params"]["categoryName"] == "Ăn uống"
    assert out["display"]["params"]["categoryEmoji"] == "🍜"
    by_label = await t.expenses_log(ctx(expenses_user), Decimal("1"), "USD", "USD", "Bus", "Transport", date(2026, 10, 5))
    assert by_label["category"] == "transport"


async def test_an_unknown_category_lists_the_users_categories_and_writes_nothing(expenses_client, expenses_user):
    t = tools()
    out = await t.expenses_log(ctx(expenses_user), Decimal("3"), "USD", "USD", "Latte", "coffee", date(2026, 10, 5))
    assert out["error"] == "unknown_category"
    assert [c["key"] for c in out["categories"]][:2] == ["food", "transport"]
    assert out["categories"][0] == {"key": "food", "name": "Food", "emoji": None, "is_default": True}
    assert await t.expenses_list(ctx(expenses_user), month="2026-10") == []


async def test_category_tools_create_rename_and_delete(expenses_client, expenses_user, monkeypatch):
    t = tools()
    assert (await t.expenses_category_create(ctx(expenses_user), "Coffee", "☕")) == {"error": "custom_categories_off"}
    monkeypatch.setattr(categories_module(), "CUSTOM_CATEGORIES", True)
    made = await t.expenses_category_create(ctx(expenses_user), "Coffee", "☕")
    assert made["name"] == "Coffee" and made["is_default"] is False
    renamed = await t.expenses_category_update(ctx(expenses_user), "coffee", name="Cà phê")
    assert renamed["name"] == "Cà phê" and renamed["emoji"] == "☕"
    await t.expenses_log(ctx(expenses_user), Decimal("3"), "USD", "USD", "Latte", "ca phe", date(2026, 10, 5))
    assert await t.expenses_category_delete(ctx(expenses_user), "Cà phê") == {"deleted": made["key"], "moved_expenses": 1}
    assert await t.expenses_category_delete(ctx(expenses_user), "other") == {"error": "category_locked"}
    assert (await t.expenses_categories(ctx(expenses_user)))[-1]["key"] == "other"
```

- [ ] **Step 2: Run them to see them fail**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27019 uv run pytest apps/expenses/tests/test_expenses_tools.py -q`
Expected: FAIL.

- [ ] **Step 3: Tools**

In `tools.py`:

1. Imports: `from .categories import DEFAULTS, create_category, delete_category, find_category, plain as _plain, update_category, user_categories` and from models `CategoryEmoji, CategoryIn, CategoryName, CategoryRef, ExpenseCategory` (drop `Category`). Delete the local `_plain` definition (the import replaces it; its users stay unchanged). Add `from server.sdk import AppError` to the existing sdk import.

2. Helpers:

```python
_CATEGORY = (
    " category is the user's category: its key or its name from expenses.categories. When none"
    " fits, the result is unknown_category with the user's categories: pick one of them, or ask the"
    " user whether to create one -- never create one they did not ask for."
)


def _category_row(row: ExpenseCategory) -> dict:
    # A default the user never renamed speaks its English label; the model talks in the user's language anyway.
    return {"key": row.key, "name": row.name or DEFAULTS.get(row.key, row.key), "emoji": row.emoji, "is_default": row.key in DEFAULTS}


async def _resolve(ctx: AppContext, text: str) -> tuple[ExpenseCategory | None, dict | None]:
    rows = await user_categories(ctx)
    row = find_category(rows, text)
    return row, None if row else {"error": "unknown_category", "categories": [_category_row(r) for r in rows]}


def _error(e: AppError) -> dict:
    return {"error": e.code.removeprefix("expenses_")}
```

3. `_card(ctx, expense, event, category: ExpenseCategory | None)` adds, after `"category": expense.category,`:

```python
            "categoryName": (category.name if category else None) or "",
            "categoryEmoji": (category.emoji if category else None) or "",
```

4. `expenses_log`: parameter `category: CategoryRef`; append `+ _CATEGORY` to its description. After the date checks:

```python
    row, missing = await _resolve(ctx, category)
    if missing:
        return missing
```

insert with `category=row.key`, and `await _card(ctx, expense, "logged", row)`.

5. `expenses_list`: `category: CategoryRef | None = None`; when given, resolve and filter on `row.key` (return `missing` if unknown). Description `+ " category narrows it to one category (key or name)."` replacing the old sentence.

6. `expenses_update`: `category: CategoryRef | None = None`; resolve when given and put `row.key` in `given`; card category: `find_category(await user_categories(ctx), expense.category)`.

7. New tools:

```python
@tool("expenses.categories", "The user's expense categories in their order: key, name, emoji, and whether it is a default.", read_only=True)
async def expenses_categories(ctx: AppContext) -> list[dict]:
    return [_category_row(r) for r in await user_categories(ctx)]


@tool(
    "expenses.category_create",
    "Create an expense category. Only when the user asked for a new category or agreed to one you"
    " proposed. emoji is one emoji that fits it.",
)
async def expenses_category_create(ctx: AppContext, name: CategoryName, emoji: CategoryEmoji | None = None) -> dict:
    try:
        return _category_row(await create_category(ctx, CategoryIn(name=name, emoji=emoji)))
    except AppError as e:
        return _error(e)


@tool(
    "expenses.category_update",
    "Rename a category or change its emoji. category is its key or name; leave out what stays the same.",
)
async def expenses_category_update(
    ctx: AppContext, category: CategoryRef, name: CategoryName | None = None, emoji: CategoryEmoji | None = None
) -> dict:
    row, missing = await _resolve(ctx, category)
    if missing:
        return missing
    try:
        body = CategoryIn(name=name if name is not None else row.name, emoji=emoji if emoji is not None else row.emoji)
        return _category_row(await update_category(ctx, row.key, body))
    except AppError as e:
        return _error(e)


@tool(
    "expenses.category_delete",
    "Delete a category; its expenses move to Other. Confirm with the user first. Other itself cannot be deleted.",
)
async def expenses_category_delete(ctx: AppContext, category: CategoryRef) -> dict:
    row, missing = await _resolve(ctx, category)
    if missing:
        return missing
    try:
        gone = await delete_category(ctx, row.key)
    except AppError as e:
        return _error(e)
    return {"deleted": row.key, "moved_expenses": len(gone.moved_expense_ids)}
```

`TOOLS` appends the four.

- [ ] **Step 4: Privacy line**

In `server/legal/privacy.html` line ~157 change "the expenses you log (amount, currency, description, category and date)" to "the expenses you log (amount, currency, description, category and date) and the expense categories you name". Check for a Vietnamese copy of the page (`grep -rn "khoản chi" server/legal`) and make the same change there ("và các danh mục chi tiêu bạn đặt tên").

- [ ] **Step 5: Run the backend tests**

Run: `SUPERIN_MONGODB_URI=mongodb://localhost:27019 uv run pytest apps/expenses server/tests -q`
Expected: PASS (server tests include the legal page and tool registry checks).

- [ ] **Step 6: Commit**

```bash
uv run ruff check apps/expenses && uv run ruff format apps/expenses && uv run python tools/lint/check_isolation.py
git add apps/expenses/service/tools.py apps/expenses/tests/test_expenses_tools.py server/legal/privacy.html
git diff --cached --stat
git commit -m "feat(expenses): tools take a category by key or name, and four category tools

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 4: Codegen and the Android data layer

**Files:**
- Regenerate: `apps/expenses/ui/src/main/kotlin/generated/*`, `web/src/generated/*`
- Modify: `apps/expenses/ui/src/main/kotlin/ExpenseCategory.kt`, `ExpensesApi.kt`, `ExpensesViewModel.kt`, `ExpenseFormat.kt`, `ExpenseEditor.kt` (draft only), `ExpensesScreen.kt` and `ExpensesChatCard.kt` (only what stops compiling), `ExpensesAppEntry.kt`, `res/values{,-vi}/strings.xml`
- Test: `apps/expenses/ui/src/test/kotlin/ExpensesViewModelTest.kt`, `ExpenseEditorTest.kt`, `ExpensesChatCardTest.kt`

**Interfaces:**
- Consumes: the OpenAPI from Tasks 1–3.
- Produces (Kotlin):
  - `internal enum class DefaultCategory(val key: String, @StringRes val label: Int, @DrawableRes val icon: Int)` with `companion fun of(key: String): DefaultCategory?`; `internal const val OTHER_KEY = "other"`.
  - `internal data class CategoryLook(val label: String, val emoji: String?, @DrawableRes val icon: Int)`; `@Composable internal fun lookOf(key: String, categories: List<CategoryOut>): CategoryLook`; `@Composable internal fun defaultLabel(key: String): String`; `@Composable internal fun CategoryGlyph(look: CategoryLook, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current)`.
  - `ExpensesApi.createCategory(CategoryIn): CategoryOut`, `updateCategory(key, CategoryIn): CategoryOut`, `deleteCategory(key): CategoryDeleted`, `restoreCategory(CategoryDeleted): CategoryOut`.
  - `ExpensesContent.categories: List<CategoryOut>`, `ExpensesContent.customCategories: Boolean`.
  - `ExpensesViewModel.createCategory(input, onCreated: (CategoryOut) -> Unit)`, `updateCategory(key, input, onSuccess)`, `deleteCategory(key, onDeleted: (CategoryDeleted) -> Unit)`, `restoreCategory(deleted)`.
  - `ExpenseDraft.category: String` (a key).
  - `ExpenseCard.categoryKey: String`, `categoryName: String?`, `categoryEmoji: String?` (replacing `category: ExpenseCategory`).
  - `EXPENSES_MESSAGES` gains the five category codes.

- [ ] **Step 1: Codegen**

Run: `uv run python tools/codegen/generate.py`
Expected: `generated/` gains `CategoryIn.kt`, `CategoryOut.kt`, `CategoryDeleted.kt`, `MovedLimit.kt`; `ExpenseOut.category`, `ExpenseIn.category`, `ExpenseUpdate.category`, `CategoryTotal.category` become `kotlin.String`; `ExpenseMonth` gains `categories` and `customCategories`; `web/src/generated/api.d.ts` changes to match. Check `CategoryIn`'s generated fields are `val name: kotlin.String?` and `val emoji: kotlin.String?` **without** `= null` defaults (required + nullable), so both are always sent. If the generator added defaults, the server's `CategoryIn` fields are not marked required: fix the model, not the generated file.

- [ ] **Step 2: Strings** (both files; VI in `values-vi/`)

```xml
    <string name="expenses_unknown_category">That category no longer exists.</string>
    <string name="expenses_category_locked">Other can\'t be deleted.</string>
    <string name="expenses_category_limit">You have as many categories as you can have.</string>
    <string name="expenses_category_name_required">Give the category a name.</string>
    <string name="expenses_custom_categories_off">New categories are coming soon.</string>
    <string name="expenses_categories_manage">Manage categories</string>
    <string name="expenses_categories_title">Categories</string>
    <string name="expenses_category_add">Add</string>
    <string name="expenses_category_new">New category</string>
    <string name="expenses_category_edit">Edit category</string>
    <string name="expenses_category_field_emoji">Emoji</string>
    <string name="expenses_category_field_name">Name</string>
    <string name="expenses_category_restore_name">Restore default name</string>
    <string name="expenses_category_custom">Custom</string>
    <string name="expenses_category_locked_hint">Can\'t be deleted</string>
    <string name="expenses_category_delete">Delete category</string>
    <string name="expenses_category_delete_title">Delete “%1$s”?</string>
    <string name="expenses_category_delete_body">Its expenses move to %1$s.</string>
    <string name="expenses_category_deleted">Category deleted</string>
    <plurals name="expenses_category_moved">
        <item quantity="one">Moved %1$d expense to %2$s</item>
        <item quantity="other">Moved %1$d expenses to %2$s</item>
    </plurals>
    <string name="expenses_cancel">Cancel</string>
    <string name="expenses_tool_categories">Looked at your categories</string>
    <string name="expenses_tool_category_create">Created a category</string>
    <string name="expenses_tool_category_update">Changed a category</string>
    <string name="expenses_tool_category_delete">Deleted a category</string>
```

VI:

```xml
    <string name="expenses_unknown_category">Danh mục này không còn nữa.</string>
    <string name="expenses_category_locked">Không xoá được danh mục Khác.</string>
    <string name="expenses_category_limit">Bạn đã có số danh mục tối đa.</string>
    <string name="expenses_category_name_required">Hãy đặt tên cho danh mục.</string>
    <string name="expenses_custom_categories_off">Sắp có thể tạo danh mục mới.</string>
    <string name="expenses_categories_manage">Quản lý danh mục</string>
    <string name="expenses_categories_title">Danh mục</string>
    <string name="expenses_category_add">Thêm</string>
    <string name="expenses_category_new">Danh mục mới</string>
    <string name="expenses_category_edit">Sửa danh mục</string>
    <string name="expenses_category_field_emoji">Biểu tượng</string>
    <string name="expenses_category_field_name">Tên</string>
    <string name="expenses_category_restore_name">Khôi phục tên mặc định</string>
    <string name="expenses_category_custom">Tự tạo</string>
    <string name="expenses_category_locked_hint">Không xoá được</string>
    <string name="expenses_category_delete">Xoá danh mục</string>
    <string name="expenses_category_delete_title">Xoá “%1$s”?</string>
    <string name="expenses_category_delete_body">Các khoản chi của nó sẽ chuyển vào %1$s.</string>
    <string name="expenses_category_deleted">Đã xoá danh mục</string>
    <plurals name="expenses_category_moved">
        <item quantity="other">Đã chuyển %1$d khoản chi vào %2$s</item>
    </plurals>
    <string name="expenses_cancel">Huỷ</string>
    <string name="expenses_tool_categories">Đã xem danh mục</string>
    <string name="expenses_tool_category_create">Đã tạo danh mục</string>
    <string name="expenses_tool_category_update">Đã sửa danh mục</string>
    <string name="expenses_tool_category_delete">Đã xoá danh mục</string>
```

Also: `expenses_data_expenses` EN → "The amount, currency, description, category and date of each expense you log, and the categories you name"; VI → "Số tiền, loại tiền, mô tả, danh mục và ngày của mỗi khoản chi bạn ghi, cùng các danh mục bạn đặt tên".

- [ ] **Step 3: `ExpenseCategory.kt`** (replace the file)

```kotlin
package com.superin.apps.expenses

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.superin.apps.expenses.generated.CategoryOut

/** The category every expense of a deleted one moves to (apps/expenses/service/categories.py `OTHER`). */
internal const val OTHER_KEY = "other"

/** The seven seeded categories (categories.py `DEFAULTS`): how one reads until the user renames it or gives it an emoji. */
internal enum class DefaultCategory(val key: String, @StringRes val label: Int, @DrawableRes val icon: Int) {
    Food("food", R.string.expenses_category_food, R.drawable.expenses_ic_food),
    Transport("transport", R.string.expenses_category_transport, R.drawable.expenses_ic_transport),
    Shopping("shopping", R.string.expenses_category_shopping, R.drawable.expenses_ic_shopping),
    Bills("bills", R.string.expenses_category_bills, R.drawable.expenses_ic_bills),
    Entertainment("entertainment", R.string.expenses_category_entertainment, R.drawable.expenses_ic_entertainment),
    Health("health", R.string.expenses_category_health, R.drawable.expenses_ic_health),
    Other("other", R.string.expenses_category_other, R.drawable.expenses_ic_other),
    ;

    companion object {
        fun of(key: String): DefaultCategory? = entries.firstOrNull { it.key == key }
    }
}

/** One category as the screen draws it: a label, and an emoji or else a glyph. */
internal data class CategoryLook(val label: String, val emoji: String?, @DrawableRes val icon: Int)

/** A default's own label; any other key reads as Other's. */
@Composable
internal fun defaultLabel(key: String): String = stringResource((DefaultCategory.of(key) ?: DefaultCategory.Other).label)

/**
 * [key] as the user named it, or as the default reads. A key missing from [categories] (deleted
 * while this month was loaded) reads as Other, where its expenses now are. A custom category with
 * no emoji takes Other's glyph.
 */
@Composable
internal fun lookOf(key: String, categories: List<CategoryOut>): CategoryLook {
    val row = categories.firstOrNull { it.key == key } ?: categories.firstOrNull { it.key == OTHER_KEY }
    val shownKey = row?.key ?: key
    val default = DefaultCategory.of(shownKey) ?: DefaultCategory.Other
    return CategoryLook(row?.name ?: defaultLabel(shownKey), row?.emoji, default.icon)
}

/** Decorative: every caller also shows [CategoryLook.label]. */
@Composable
internal fun CategoryGlyph(look: CategoryLook, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    if (look.emoji != null) {
        Text(look.emoji, modifier, style = MaterialTheme.typography.titleMedium)
    } else {
        Icon(painterResource(look.icon), contentDescription = null, modifier, tint = tint)
    }
}
```

- [ ] **Step 4: `ExpensesApi.kt`**

```kotlin
private const val CATEGORIES_PATH = "/v1/apps/expenses/categories"

internal val EXPENSES_MESSAGES = mapOf(
    "expenses_not_found" to UserMessage(R.string.expenses_not_found),
    "expenses_unknown_category" to UserMessage(R.string.expenses_unknown_category),
    "expenses_category_locked" to UserMessage(R.string.expenses_category_locked),
    "expenses_category_limit" to UserMessage(R.string.expenses_category_limit),
    "expenses_category_name_required" to UserMessage(R.string.expenses_category_name_required),
    "expenses_custom_categories_off" to UserMessage(R.string.expenses_custom_categories_off),
)

    // in class ExpensesApi:
    suspend fun createCategory(input: CategoryIn): CategoryOut = client.post(CATEGORIES_PATH) { setBody(input) }.body()

    /** Both fields, always: null puts a default's name or emoji back. */
    suspend fun updateCategory(key: String, input: CategoryIn): CategoryOut =
        client.put("$CATEGORIES_PATH/$key") { setBody(input) }.body()

    /** What came off, moved expense ids included: the only body [restoreCategory] may be given. */
    suspend fun deleteCategory(key: String): CategoryDeleted = client.delete("$CATEGORIES_PATH/$key").body()

    suspend fun restoreCategory(deleted: CategoryDeleted): CategoryOut =
        client.post("$CATEGORIES_PATH/${deleted.category.key}/restore") { setBody(deleted) }.body()
```


- [ ] **Step 5: ViewModel, draft, format, card parse** — failing tests first

`ExpensesViewModelTest.kt`: extend the file's `month()` helper with the categories and add four tests (they use the file's existing `Server`, `vmOver`, `idle`, `content`):

```kotlin
private const val CATEGORIES_JSON =
    """[{"key":"food","name":null,"emoji":null,"is_default":true},""" +
        """{"key":"c1a2b3c4","name":"Coffee","emoji":"☕","is_default":false},""" +
        """{"key":"other","name":null,"emoji":null,"is_default":true}]"""

private fun month(items: List<String>, totals: String = "[]", previous: String = "[]", custom: Boolean = true) =
    """{"items":[${items.joinToString(",")}],"totals":$totals,"previous_totals":$previous,""" +
        """"categories":$CATEGORIES_JSON,"custom_categories":$custom}"""

private val GONE_ID = "b".repeat(24)

// Answers both DELETE (CategoryDeleted) and restore (CategoryOut): the client ignores unknown keys.
private val CATEGORY_WRITE =
    """{"id":"${"a".repeat(24)}","position":1,"key":"c1a2b3c4","name":"Coffee","emoji":"☕","is_default":false,""" +
        """"category":{"key":"c1a2b3c4","name":"Coffee","emoji":"☕","is_default":false},""" +
        """"moved_expense_ids":["$GONE_ID"],"moved_limits":[]}"""

@Test
fun `the month carries the user's categories and whether new ones are allowed`() = runTest(dispatcher) {
    val vm = vmOver(Server(mapOf("2026-10" to month(emptyList(), custom = false))))
    vm.refresh()
    idle()
    assertEquals(listOf("food", "c1a2b3c4", "other"), content(vm).categories.map { it.key })
    assertFalse(content(vm).customCategories)
}

@Test
fun `deleting a category hands back what DELETE returned, and restoring sends exactly that`() = runTest(dispatcher) {
    val server = Server()
    val vm = vmOver(server, writeAnswer = CATEGORY_WRITE)
    vm.refresh()
    idle()
    var got: CategoryDeleted? = null
    vm.deleteCategory("c1a2b3c4") { got = it }
    idle()
    assertEquals(listOf(GONE_ID), got?.movedExpenseIds)
    vm.restoreCategory(got!!)
    idle()
    val restore = server.log.single { it.startsWith("POST /v1/apps/expenses/categories/c1a2b3c4/restore") }
    assertTrue(restore.contains("\"moved_expense_ids\":[\"$GONE_ID\"]"))
    assertEquals(3, server.gets.size) // the first load, then one reload per write
}

@Test
fun `creating a category hands the new row to onCreated, then the month reloads`() = runTest(dispatcher) {
    val server = Server()
    val vm = vmOver(server, writeAnswer = """{"key":"c9","name":"Pets","emoji":"🐶","is_default":false}""")
    vm.refresh()
    idle()
    var created: CategoryOut? = null
    vm.createCategory(CategoryIn(name = "Pets", emoji = "🐶")) { created = it }
    idle()
    assertEquals("c9", created?.key)
    assertTrue(server.log.any { it.startsWith("POST /v1/apps/expenses/categories ") && it.contains("\"name\":\"Pets\"") })
    assertEquals(2, server.gets.size)
}

@Test
fun `editing sends both fields, nulls included, so a reset reaches the server`() = runTest(dispatcher) {
    val server = Server()
    val vm = vmOver(server, writeAnswer = """{"key":"food","name":null,"emoji":null,"is_default":true}""")
    vm.refresh()
    idle()
    vm.updateCategory("food", CategoryIn(name = null, emoji = null))
    idle()
    assertTrue(server.log.contains("PUT /v1/apps/expenses/categories/food {\"name\":null,\"emoji\":null}"))
}
```

The last test is why the edit is a PUT with required fields. If it fails because the generated `CategoryIn` omits nulls, the server model is wrong (Task 4 Step 1), not the test.

`ExpenseEditorTest.kt`: drafts use a key string (`category = "food"`). Add:

```kotlin
@Test
fun `a draft keeps the category key, a custom one included`() {
    val draft = ExpenseDraft("3", "USD", "Latte", "c1a2b3c4", LocalDate.of(2026, 10, 5))
    assertEquals("c1a2b3c4", draft.toInput().category)
    assertEquals("c1a2b3c4", draft.toUpdate().category)
}
```

`ExpensesChatCardTest.kt`: the `LUNCH` fixture takes `categoryKey = "food"` in place of `ExpenseCategory.Food`. Add:

```kotlin
@Test
fun `a card carries the category's own name and emoji, and an older card without them still parses`() {
    val base = mapOf(
        "expenseId" to "e1",
        "amount" to "14",
        "currency" to "USD",
        "category" to "c1a2b3c4",
        "spentOn" to "2026-10-05",
        "monthTotal" to "14",
        "event" to "logged",
    )
    val card = ChatCard(appId = "expenses", title = "Latte", params = base + mapOf("categoryName" to "Coffee", "categoryEmoji" to "☕"))
    val named = expenseCardOf(card)!!
    assertEquals(Triple("c1a2b3c4", "Coffee", "☕"), Triple(named.categoryKey, named.categoryName, named.categoryEmoji))
    val blank = expenseCardOf(card.copy(params = base + mapOf("categoryName" to "", "categoryEmoji" to "")))!!
    assertNull(blank.categoryName)
    assertNull(blank.categoryEmoji)
    assertNull(expenseCardOf(card.copy(params = base))!!.categoryName)
}

@Test
fun `a renamed category's card shows its name`() {
    show(LUNCH.copy(categoryName = "Eating out"))
    compose.onNodeWithText("Eating out", useUnmergedTree = true).assertIsDisplayed()
}
```

Run: `bash /c/dev/gradle-locked.sh :apps-expenses-ui:testDebugUnitTest --console=plain -q` → FAIL (compile errors first).

Implementation:

`ExpensesViewModel.kt`:

```kotlin
data class ExpensesContent(
    val month: YearMonth,
    val currentMonth: YearMonth,
    val items: List<ExpenseOut>,
    val totals: List<CurrencyTotal>,
    val previousTotals: List<CurrencyTotal>,
    val selectedCurrency: String?,
    // The user's categories in their order, and whether they may add one (categories.py CUSTOM_CATEGORIES).
    val categories: List<CategoryOut> = emptyList(),
    val customCategories: Boolean = false,
) { … unchanged getters … }

    fun createCategory(input: CategoryIn, onCreated: (CategoryOut) -> Unit = {}) =
        mutate(onSuccess = {}) { onCreated(api.createCategory(input)) }

    fun updateCategory(key: String, input: CategoryIn, onSuccess: () -> Unit = {}) =
        mutate(onSuccess) { api.updateCategory(key, input) }

    /** [onDeleted] gets what DELETE returned; Undo restores that, not anything kept on screen. */
    fun deleteCategory(key: String, onDeleted: (CategoryDeleted) -> Unit = {}) =
        mutate(onSuccess = {}) { onDeleted(api.deleteCategory(key)) }

    fun restoreCategory(deleted: CategoryDeleted) = mutate(onSuccess = {}) { api.restoreCategory(deleted) }
```

and `show()` passes `page.categories, page.customCategories` into `ExpensesContent`.

`ExpenseEditor.kt` `ExpenseDraft`: `val category: String` (a key); `toUpdate()` → `category = category`; `toInput()` → `category = category`; `of(e)` → `e.category`. Preview: `"food"`.

`ExpenseFormat.kt` `toInput()`: `category = category`.

`ExpensesChatCard.kt` `ExpenseCard`: replace `val category: ExpenseCategory` with

```kotlin
    val categoryKey: String,
    // The user's name and emoji for it, from the card; null on a default they never renamed or on a
    // card stored before categories were the user's (the client localizes by key then).
    val categoryName: String? = null,
    val categoryEmoji: String? = null,
```

parse: `categoryKey = p["category"] ?: return null, categoryName = p["categoryName"]?.ifEmpty { null }, categoryEmoji = p["categoryEmoji"]?.ifEmpty { null }`. In the composable, `val category = card.categoryName ?: defaultLabel(card.categoryKey)`. Preview: `categoryKey = "food"`.

`ExpensesScreen.kt`: only the compile fixes here — `ExpenseCategory.of(x.category.value)` → `lookOf(x.category, content.categories)` (thread `categories` into `CategoryCard`, `CategoryBar`, `ExpenseRow`), draw with `CategoryGlyph(look, …)` and `look.label`; `openEditor`'s new draft uses `category = content.categories.firstOrNull()?.key ?: OTHER_KEY` (the first category, food unless the user deleted it). Preview data: `ExpenseOut(..., "food", ...)`, `CategoryTotal("food", …)`, and `categories = listOf(CategoryOut("food", null, null, true), CategoryOut("bills", null, null, true), CategoryOut("other", null, null, true))`.

`ExpensesAppEntry.kt` `toolLabel` adds:

```kotlin
        "expenses.categories" -> R.string.expenses_tool_categories
        "expenses.category_create" -> R.string.expenses_tool_category_create
        "expenses.category_update" -> R.string.expenses_tool_category_update
        "expenses.category_delete" -> R.string.expenses_tool_category_delete
```

The editor's chip row: temporary compile fix only — iterate `content.categories` (pass `categories: List<CategoryOut>` into `ExpenseEditorSheet`), `selected = draft.category == c.key`, label/glyph via `lookOf(c.key, categories)`. Task 5 adds the inline Add.

- [ ] **Step 6: Run the Android unit tests**

Run: `bash /c/dev/gradle-locked.sh :apps-expenses-ui:testDebugUnitTest :app:testDebugUnitTest --tests "*AppEntryConformance*" ktlintCheck --console=plain -q`
Expected: PASS. (`AppEntryConformanceTest` checks every tool in `tools.py` has a label.)

- [ ] **Step 7: Commit** (after `kta-code-review` on the Kotlin diff)

```bash
git add apps/expenses/ui web/src/generated
git diff --cached --stat
git commit -m "feat(expenses-ui): categories are the user's: generated types, look by key, category mutations

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

(`web/src/generated` is committed here because the generator wrote it; the web code that uses it lands in Task 6. Run `cd web && npm run typecheck` now: if it fails on `Category` being `string`, fix only the type errors in `web/src/apps/expenses` minimally in this commit — `categoryOf` keeps returning a key, `CATEGORIES` stays the seven defaults for icons — so master never holds a broken web build.)

---

### Task 5: Android UI — inline add, the categories sheet, delete with Undo

**Files:**
- Create: `apps/expenses/ui/src/main/kotlin/CategoriesSheet.kt`
- Modify: `ExpenseEditor.kt`, `ExpensesScreen.kt`
- Test: `apps/expenses/ui/src/test/kotlin/ExpensesScreenTest.kt`, `ExpenseEditorTest.kt`, new `CategoriesSheetTest.kt`

**Interfaces:**
- Consumes: Task 4's `lookOf`, `CategoryGlyph`, `defaultLabel`, `OTHER_KEY`, the ViewModel's four category calls, `ExpensesContent.categories/customCategories`.
- Produces:
  - `ExpenseEditorSheet(…, categories: List<CategoryOut>, canAddCategory: Boolean, onAddCategory: (CategoryIn, (CategoryOut) -> Unit) -> Unit, …)`.
  - `@Composable internal fun CategoriesSheet(categories: List<CategoryOut>, canAdd: Boolean, error: UserMessage?, onCreate: (CategoryIn, () -> Unit) -> Unit, onUpdate: (String, CategoryIn, () -> Unit) -> Unit, onDelete: (CategoryOut) -> Unit, onDismiss: () -> Unit)`.
  - `ExpensesScreen` gains `onCreateCategory`, `onUpdateCategory`, `onDeleteCategory: (String, (CategoryDeleted) -> Unit) -> Unit`, `onRestoreCategory: (CategoryDeleted) -> Unit`; `ExpensesRoute` wires them to the ViewModel.

Hand this task to the `kta-compose-developer` agent with the spec §1.5, the mockups `.superpowers/brainstorm/1407-1792513979/content/editors.html` (② ③ ④) and the code below as the contract.

- [ ] **Step 1: Write the failing Robolectric tests**

`CategoriesSheetTest.kt` (the harness of `ExpensesChatCardTest.kt`: Robolectric `sdk=36`, `qualifiers = "en-rUS"`):

```kotlin
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class, qualifiers = "en-rUS")
class CategoriesSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private fun string(id: Int, vararg args: Any) = RuntimeEnvironment.getApplication().getString(id, *args)

    private val cats = listOf(
        CategoryOut("food", null, null, true),
        CategoryOut("c1a2b3c4", "Coffee", "☕", false),
        CategoryOut("other", null, null, true),
    )

    private fun show(
        categories: List<CategoryOut> = cats,
        canAdd: Boolean = true,
        onUpdate: (String, CategoryIn, () -> Unit) -> Unit = { _, _, _ -> },
        onDelete: (CategoryOut) -> Unit = {},
    ) = compose.setContent {
        SuperinTheme { CategoriesSheet(categories, canAdd, null, { _, _ -> }, onUpdate, onDelete, {}) }
    }

    @Test
    fun `the list shows every category, marks custom ones, and Other says it cannot be deleted`() {
        show()
        val texts = listOf(
            "Food",
            "Coffee",
            "Other",
            string(R.string.expenses_category_custom),
            string(R.string.expenses_category_locked_hint),
        )
        for (text in texts) compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `Add is absent while new categories are not allowed`() {
        show(canAdd = false)
        compose.onNodeWithText("＋ " + string(R.string.expenses_category_add)).assertDoesNotExist()
    }

    @Test
    fun `a default's Restore default name saves a null name and keeps the emoji`() {
        var sent: Pair<String, CategoryIn>? = null
        show(
            categories = listOf(CategoryOut("food", "Eating out", "🍜", true)) + cats.drop(1),
            onUpdate = { k, i, _ -> sent = k to i },
        )
        compose.onNodeWithText("Eating out", useUnmergedTree = true).performClick()
        compose.onNodeWithText(string(R.string.expenses_category_restore_name)).performClick()
        compose.onNodeWithText(string(R.string.expenses_save)).performClick()
        assertEquals("food" to CategoryIn(name = null, emoji = "🍜"), sent)
    }

    @Test
    fun `a custom category's Save is disabled with an empty name`() {
        show()
        compose.onNodeWithText("Coffee", useUnmergedTree = true).performClick()
        compose.onNode(hasSetTextAction() and hasText("Coffee")).performTextReplacement("")
        compose.onNodeWithText(string(R.string.expenses_save)).assertIsNotEnabled()
    }

    @Test
    fun `Delete asks first, names Other, and only the dialog's Delete calls onDelete`() {
        var deleted: CategoryOut? = null
        show(onDelete = { deleted = it })
        compose.onNodeWithText("Coffee", useUnmergedTree = true).performClick()
        compose.onNodeWithText(string(R.string.expenses_category_delete)).performScrollTo().performClick()
        assertNull(deleted)
        compose.onNodeWithText(string(R.string.expenses_category_delete_body, "Other")).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.expenses_delete)).performClick()
        assertEquals("c1a2b3c4", deleted?.key)
    }

    @Test
    fun `Other's edit page has no Delete`() {
        show()
        compose.onNodeWithText("Other", useUnmergedTree = true).performClick()
        compose.onNodeWithText(string(R.string.expenses_category_delete)).assertDoesNotExist()
    }

    @Test
    fun `firstGrapheme keeps one emoji whole`() {
        assertEquals("👍🏽", firstGrapheme("👍🏽x"))
        assertEquals("🇻🇳", firstGrapheme("🇻🇳🍜"))
        assertEquals("", firstGrapheme(""))
    }
}
```

`ExpensesScreenTest.kt`: `content()` gains `categories: List<CategoryOut> = CATS, custom: Boolean = true`, passed into `ExpensesContent`. `ExpensesScreenUnderTest` gains `onCreateCategory`, `onUpdateCategory`, `onDeleteCategory` and `onRestoreCategory`, each defaulting to a no-op. Add:

```kotlin
private val CATS = listOf(
    CategoryOut("food", null, null, true),
    CategoryOut("bills", null, null, true),
    CategoryOut("c1a2b3c4", "Coffee", "☕", false),
    CategoryOut("other", null, null, true),
)

@Test
fun `a renamed category with an emoji shows its name and emoji in the bars and the rows`() {
    val renamed = listOf(CategoryOut("food", "Eating out", "🍜", true)) + CATS.drop(1)
    compose.setContent { ExpensesScreenUnderTest(ScreenState.Data(content(categories = renamed))) }
    compose.onAllNodesWithText("Eating out", useUnmergedTree = true).onFirst().assertIsDisplayed()
    compose.onAllNodesWithText("🍜", useUnmergedTree = true).onFirst().assertIsDisplayed()
}

@Test
fun `an expense whose key is missing from the list reads as Other`() {
    compose.setContent {
        ExpensesScreenUnderTest(ScreenState.Data(content(items = listOf(GROCERIES.copy(category = "gone")))))
    }
    compose.onAllNodesWithText("Other", useUnmergedTree = true).onFirst().assertIsDisplayed()
}

@Test
fun `the editor's chips are the user's categories, and Add creates one inline`() {
    var created: CategoryIn? = null
    compose.setContent {
        ExpensesScreenUnderTest(
            ScreenState.Data(content()),
            onCreateCategory = { input, done ->
                created = input
                done(CategoryOut("c9", "Pets", null, false))
            },
        )
    }
    compose.onNodeWithText(string(R.string.expenses_add)).performClick()
    compose.onNodeWithText("Coffee", useUnmergedTree = true).assertIsDisplayed()
    compose.onNodeWithText("＋ " + string(R.string.expenses_category_add), useUnmergedTree = true)
        .performScrollTo()
        .performClick()
    compose.onNode(hasSetTextAction() and hasText(string(R.string.expenses_category_field_name)))
        .performTextInput("Pets")
    compose.onNodeWithText(string(R.string.expenses_category_add)).performClick()
    assertEquals(CategoryIn(name = "Pets", emoji = null), created)
}

@Test
fun `Manage categories opens the sheet; deleting closes it and Undo sends what DELETE returned`() {
    val gone = CategoryDeleted(
        id = "a".repeat(24),
        position = 2,
        category = CATS[2],
        movedExpenseIds = listOf("e1"),
        movedLimits = emptyList(),
    )
    var restored: CategoryDeleted? = null
    compose.setContent {
        ExpensesScreenUnderTest(
            ScreenState.Data(content()),
            onDeleteCategory = { _, done -> done(gone) },
            onRestoreCategory = { restored = it },
        )
    }
    compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(string(R.string.expenses_categories_manage)))
    compose.onNodeWithText(string(R.string.expenses_categories_manage)).performClick()
    compose.onNodeWithText("Coffee", useUnmergedTree = true).performClick()
    compose.onNodeWithText(string(R.string.expenses_category_delete)).performScrollTo().performClick()
    compose.onNodeWithText(string(R.string.expenses_delete)).performClick()
    compose.onNodeWithText(string(R.string.expenses_categories_title)).assertDoesNotExist()
    compose.onNodeWithText("Moved 1 expense to Other").assertIsDisplayed()
    compose.onNodeWithText(string(R.string.expenses_undo)).performClick()
    assertEquals(gone, restored)
}
```

Review them with the `kta-unit-test` skill (adjust only harness details such as imports). Run: `bash /c/dev/gradle-locked.sh :apps-expenses-ui:testDebugUnitTest --console=plain -q` → FAIL.

- [ ] **Step 2: `CategoriesSheet.kt`**

```kotlin
package com.superin.apps.expenses

/**
 * The categories sheet (spec §1.5, mockup editors.html ② ③): one sheet, two pages, cross-faded —
 * the list, and one category's edit page. Sheets never stack (the web sheet cannot nest), so
 * editing happens on the second page, not a second sheet. Delete asks first and then closes the
 * whole sheet: its Undo is the screen's snackbar, which a sheet's scrim would hide.
 *
 * @param error a failed save, shown on the edit page; [ExpensesScreen] passes it only once Save was tried.
 */
@Composable
internal fun CategoriesSheet(
    categories: List<CategoryOut>,
    canAdd: Boolean,
    error: UserMessage?,
    onCreate: (CategoryIn, () -> Unit) -> Unit,
    onUpdate: (String, CategoryIn, () -> Unit) -> Unit,
    onDelete: (CategoryOut) -> Unit,
    onDismiss: () -> Unit,
) {
    // null: the list; NEW_CATEGORY: the add page; else the key being edited. Saved across rotation.
    var page by rememberSaveable { mutableStateOf<String?>(null) }
    val editing = categories.firstOrNull { it.key == page }
    var name by rememberSaveable(page) { mutableStateOf(editing?.name.orEmpty()) }
    var emoji by rememberSaveable(page) { mutableStateOf(editing?.emoji.orEmpty()) }
    val dirty = page != null && (name != editing?.name.orEmpty() || emoji != editing?.emoji.orEmpty())
    var confirming by rememberSaveable { mutableStateOf(false) }

    SuperinEditorSheet(dirty = dirty, onDismiss = onDismiss) {
        AnimatedContent(page, transitionSpec = { fadeIn(Motion.fast()) togetherWith fadeOut(Motion.fast()) }, label = "categoriesPage") { shown ->
            if (shown == null) {
                CategoryList(categories, canAdd, onOpen = { page = it })
            } else {
                CategoryEditPage(
                    category = categories.firstOrNull { it.key == shown },
                    name = name, onName = { name = it },
                    emoji = emoji, onEmoji = { emoji = firstGrapheme(it) },
                    error = error,
                    onBack = { page = null },
                    onSave = {
                        val input = CategoryIn(name = name.trim().ifEmpty { null }, emoji = emoji.ifEmpty { null })
                        if (shown == NEW_CATEGORY) onCreate(input) { page = null } else onUpdate(shown, input) { page = null }
                    },
                    onRestoreName = { name = "" },
                    onDelete = { confirming = true },
                )
            }
        }
    }
    if (confirming && editing != null) {
        val otherName = categories.firstOrNull { it.key == OTHER_KEY }?.name ?: defaultLabel(OTHER_KEY)
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.expenses_category_delete_title, lookOf(editing.key, categories).label)) },
            text = { Text(stringResource(R.string.expenses_category_delete_body, otherName)) },
            confirmButton = {
                TextButton(
                    onClick = { confirming = false; onDelete(editing) },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(stringResource(R.string.expenses_delete)) }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.expenses_cancel)) } },
        )
    }
}

internal const val NEW_CATEGORY = ""

/** One emoji: what the system emoji keyboard typed last, cut to its first grapheme (BreakIterator, no dependency). */
internal fun firstGrapheme(text: String): String {
    if (text.isEmpty()) return text
    val it = java.text.BreakIterator.getCharacterInstance().apply { setText(text) }
    return text.substring(0, it.next())
}
```

`CategoryList`: a header row (title `expenses_categories_title`, trailing `TextButton("＋ " + expenses_category_add)` only when `canAdd`), then an `InsetGroup` of `SettingsRow`-shaped rows — glyph (`CategoryGlyph(lookOf(key, categories))`), label, supporting `expenses_category_custom` for `!isDefault`, `expenses_category_locked_hint` for Other, chevron — each `onOpen(key)`; `animateItem` on rows.

`CategoryEditPage`: back arrow + title (`expenses_category_new` / `expenses_category_edit`) + Save (`enabled` when the name is non-blank, or blank on a default); an `InsetGroup` with the emoji `TextField` (single line, width ~64 dp, placeholder = the default glyph's emoji-less state) and the name `TextField` (placeholder = `defaultLabel(key)` for a default, so a blank name visibly means "the default name"); for a default with a name, `TextButton(expenses_category_restore_name)` → `onRestoreName`; `SuperinInlineError(error)` in an `AnimatedRow`; for a stored non-Other category, a destructive `TextButton(expenses_category_delete)` at the bottom. Light/dark `@Preview`s for both pages.

- [ ] **Step 3: Inline add in the expense editor**

In `ExpenseEditorSheet`, after the category `FlowRow`'s chips, when `canAddCategory`: a `CapsuleChip(selected = false, label = "＋ " + stringResource(R.string.expenses_category_add))` toggling `adding` (rememberSaveable). `AnimatedRow(adding)` shows an `InsetGroup` row: emoji field (`firstGrapheme`), name field, and a `TextButton(expenses_category_add)` enabled on a non-blank name, calling `onAddCategory(CategoryIn(name.trim(), emoji.ifEmpty { null })) { created -> onDraft(draft.copy(category = created.key)); adding = false }`. The chips iterate `categories` with `lookOf`/`CategoryGlyph` as leading icon (emoji as `Text` in the icon slot).

- [ ] **Step 4: Screen wiring**

`ExpensesScreen`:
- New params `onCreateCategory: (CategoryIn, (CategoryOut) -> Unit) -> Unit`, `onUpdateCategory: (String, CategoryIn, () -> Unit) -> Unit`, `onDeleteCategory: (String, (CategoryDeleted) -> Unit) -> Unit`, `onRestoreCategory: (CategoryDeleted) -> Unit`.
- `var managing by rememberSaveable { mutableStateOf(false) }` and `var categoryAttempted` (as `actionAttempted`).
- `ExpensesList` ends with an `item(key = "manage")`: an `InsetGroup` holding `SettingsRow(stringResource(R.string.expenses_categories_manage), onClick = onManage, chevron = true)`, with `rowMotion()`, shown on empty months too (after the empty state).
- When `managing`: `CategoriesSheet(content.categories, content.customCategories, error = if (categoryAttempted) data?.error else null, onCreate = { input, done -> categoryAttempted = true; onCreateCategory(input) { done() } }, onUpdate = { key, input, done -> categoryAttempted = true; onUpdateCategory(key, input, done) }, onDelete = ::deleteCategory, onDismiss = { managing = false; if (categoryAttempted) onErrorShown() })`.
- `deleteCategory(category)`: `onDeleteCategory(category.key) { deleted -> managing = false; scope.launch { snackbar.currentSnackbarData?.dismiss(); val text = if (deleted.movedExpenseIds.isEmpty()) categoryDeletedText else pluralStringResource-equivalent…; if (snackbar.showSnackbar(text, undoLabel, duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) onRestoreCategory(deleted) } }`. Resolve the plural text before launching: read `LocalContext.current.resources` once in composition (`val resources = LocalContext.current.resources`) and call `resources.getQuantityString(R.plurals.expenses_category_moved, n, n, otherName)` inside the callback, where `otherName` is Other's current label read in composition.
- The expense editor gets `categories = data.value.categories`, `canAddCategory = data.value.customCategories`, `onAddCategory = onCreateCategory`.

`ExpensesRoute` passes `vm::createCategory`, `vm::updateCategory`, `vm::deleteCategory`, `vm::restoreCategory`.

Previews: the screen with a renamed + emoji category; the categories sheet's two pages, light and dark.

- [ ] **Step 5: Run the tests**

Run: `bash /c/dev/gradle-locked.sh :apps-expenses-ui:testDebugUnitTest ktlintCheck lintDebug --console=plain -q`
Expected: PASS.

- [ ] **Step 6: Commit** (after `kta-code-review`)

```bash
git add apps/expenses/ui/src
git diff --cached --stat
git commit -m "feat(expenses-ui): manage categories in one two-page sheet, add one inline, delete with Undo

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 6: Web — the same, line for line

**Files:**
- Modify: `web/src/apps/expenses/expensesApi.ts`, `expensesLogic.ts`, `ExpensesController.ts`, `ExpenseEditorSheet.tsx`, `ExpensesScreen.tsx`, `ExpensesChatCard.tsx`
- Create: `web/src/apps/expenses/CategoriesSheet.tsx`
- Test: `expensesLogic.test.ts`, `ExpensesController.test.ts`, `ExpenseCardController.test.ts` (only if a fixture breaks)

**Interfaces:**
- Consumes: `web/src/generated/api.d.ts` (Task 4), generated strings (Task 4 Step 2 flows through codegen).
- Produces:
  - `expensesApi.ts`: types `CategoryOut`, `CategoryIn`, `CategoryDeleted`; `createCategory(input)`, `updateCategory(key, input)`, `deleteCategory(key)`, `restoreCategory(deleted)`.
  - `expensesLogic.ts`: `OTHER_KEY`, `DEFAULT_KEYS` (the seven, in order), `defaultLabelKey(key)`, `defaultIcon(key)`, `type CategoryLook = { label: string; emoji: string | null; icon: IconName }`, `lookOf(key, categories, t)`, `firstGrapheme(text)` (via `Intl.Segmenter`), `ExpenseDraft.category: string`, `ExpenseCard.categoryKey/categoryName/categoryEmoji`, `expensesToolLabel` for the four new tools, `EXPENSES_MESSAGES` + five codes.
  - `ExpensesContent.categories`, `ExpensesContent.customCategories`; controller `createCategory`, `updateCategory`, `deleteCategory`, `restoreCategory` (same contracts as Kotlin).

- [ ] **Step 1: Failing tests**

`expensesLogic.test.ts`:

```ts
const cats: CategoryOut[] = [
  { key: "food", name: null, emoji: null, is_default: true },
  { key: "c1a2b3c4", name: "Coffee", emoji: "☕", is_default: false },
  { key: "other", name: "Misc", emoji: null, is_default: true },
];
const t = (key: string) => `t:${key}`;

test("lookOf: a default reads its label and glyph, a custom its name and emoji", () => {
  expect(lookOf("food", cats, t)).toEqual({ label: "t:expenses_category_food", emoji: null, icon: "expenses_ic_food" });
  expect(lookOf("c1a2b3c4", cats, t)).toEqual({ label: "Coffee", emoji: "☕", icon: "expenses_ic_other" });
});

test("lookOf: a key missing from the list reads as Other, as the user named it", () => {
  expect(lookOf("gone", cats, t)).toEqual({ label: "Misc", emoji: null, icon: "expenses_ic_other" });
});

test("firstGrapheme keeps one emoji, flags and skin tones whole", () => {
  expect(firstGrapheme("☕🍜")).toBe("☕");
  expect(firstGrapheme("👍🏽x")).toBe("👍🏽");
  expect(firstGrapheme("🇻🇳")).toBe("🇻🇳");
  expect(firstGrapheme("")).toBe("");
});

test("expenseCardOf reads the category's name and emoji, empty as null, and old cards without them", () => {
  const base = { expenseId: "e1", amount: "14", currency: "USD", category: "c1a2b3c4", spentOn: "2026-10-05", monthTotal: "14", event: "logged" };
  const card = { app_id: "expenses", title: "Latte", params: { ...base, categoryName: "Coffee", categoryEmoji: "☕" } };
  expect(expenseCardOf(card)).toMatchObject({ categoryKey: "c1a2b3c4", categoryName: "Coffee", categoryEmoji: "☕" });
  expect(expenseCardOf({ ...card, params: { ...base, categoryName: "", categoryEmoji: "" } }))
    .toMatchObject({ categoryName: null, categoryEmoji: null });
  expect(expenseCardOf({ ...card, params: base })).toMatchObject({ categoryName: null, categoryEmoji: null });
});

test("every tool in tools.py has a label", () => {
  for (const tool of ["expenses.categories", "expenses.category_create", "expenses.category_update", "expenses.category_delete"]) {
    expect(expensesToolLabel(tool)).not.toBeNull();
  }
});
```

`ExpensesController.test.ts`: `page()` and `month()` gain `categories: CATS, custom_categories: true`. The card fixtures in `expensesLogic.test.ts` and `ExpenseCardController.test.ts` switch `category` to `categoryKey`, with `categoryName: null` and `categoryEmoji: null`. Add:

```ts
const CATS: CategoryOut[] = [
  { key: "food", name: null, emoji: null, is_default: true },
  { key: "c1a2b3c4", name: "Coffee", emoji: "☕", is_default: false },
  { key: "other", name: null, emoji: null, is_default: true },
];
const DELETED: CategoryDeleted = {
  id: "a".repeat(24), position: 1, category: CATS[1], moved_expense_ids: ["b".repeat(24)], moved_limits: [],
};

test("the month carries the user's categories and the switch", async () => {
  const { http } = await fakeHttp(() => json(200, { ...page([]), custom_categories: false }));
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();
  expect(content(c).categories.map((x) => x.key)).toEqual(["food", "c1a2b3c4", "other"]);
  expect(content(c).customCategories).toBe(false);
});

test("deleting a category hands back DELETE's body, and restoring posts exactly it", async () => {
  const log: string[] = [];
  const { http } = await fakeHttp(async (req) => {
    log.push(`${req.method} ${new URL(req.url).pathname} ${await req.text()}`.trim());
    if (req.method === "GET") return json(200, page([]));
    return json(200, req.method === "DELETE" ? DELETED : CATS[1]);
  });
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();
  let got: CategoryDeleted | null = null;
  c.deleteCategory("c1a2b3c4", (d) => (got = d));
  await flush();
  expect(got).toEqual(DELETED);
  c.restoreCategory(got!);
  await flush();
  const restore = log.find((l) => l.startsWith("POST /v1/apps/expenses/categories/c1a2b3c4/restore"));
  expect(JSON.parse(restore!.slice(restore!.indexOf("{")))).toEqual(DELETED);
  expect(log.filter((l) => l.startsWith("GET"))).toHaveLength(3);
});

test("creating a category hands the row to onCreated; editing sends both fields, nulls included", async () => {
  const log: string[] = [];
  const { http } = await fakeHttp(async (req) => {
    log.push(`${req.method} ${new URL(req.url).pathname} ${await req.text()}`.trim());
    return req.method === "GET" ? json(200, page([])) : json(200, { key: "c9", name: "Pets", emoji: null, is_default: false });
  });
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();
  let made: CategoryOut | null = null;
  c.createCategory({ name: "Pets", emoji: null }, (row) => (made = row));
  await flush();
  expect(made!.key).toBe("c9");
  c.updateCategory("food", { name: null, emoji: null });
  await flush();
  expect(log).toContain('PUT /v1/apps/expenses/categories/food {"name":null,"emoji":null}');
});
```

Run: `cd web && npm test -- expenses` → FAIL.

- [ ] **Step 2: Logic and API**

`expensesLogic.ts` — replace the `Category`/`CATEGORIES`/`categoryOf`/`categoryLabelKey`/`categoryIcon` block with:

```ts
/** The category every expense of a deleted one moves to (apps/expenses/service/categories.py `OTHER`). */
export const OTHER_KEY = "other";
/** The seven seeded keys in their order (categories.py `DEFAULTS`, ExpenseCategory.kt DefaultCategory). */
export const DEFAULT_KEYS = ["food", "transport", "shopping", "bills", "entertainment", "health", "other"] as const;
const isDefault = (key: string): key is (typeof DEFAULT_KEYS)[number] => (DEFAULT_KEYS as readonly string[]).includes(key);

/** A default's own label key; any other key reads as Other's. */
export const defaultLabelKey = (key: string): string => `expenses_category_${isDefault(key) ? key : OTHER_KEY}`;
export const defaultIcon = (key: string): IconName => `expenses_ic_${isDefault(key) ? key : OTHER_KEY}`;

export type CategoryLook = { label: string; emoji: string | null; icon: IconName };

/** ExpenseCategory.kt lookOf: a key missing from the list reads as Other, where its expenses now are. */
export function lookOf(key: string, categories: readonly CategoryOut[], t: (key: string) => string): CategoryLook {
  const row = categories.find((c) => c.key === key) ?? categories.find((c) => c.key === OTHER_KEY);
  const shown = row?.key ?? key;
  return { label: row?.name ?? t(defaultLabelKey(shown)), emoji: row?.emoji ?? null, icon: defaultIcon(shown) };
}

const GRAPHEMES = new Intl.Segmenter(undefined, { granularity: "grapheme" });
/** One emoji (CategoriesSheet.kt firstGrapheme): the first grapheme of what was typed. */
export const firstGrapheme = (text: string): string => GRAPHEMES.segment(text)[Symbol.iterator]().next().value?.segment ?? "";
```

`ExpenseDraft.category: string`; `draftOf` uses `e.category`; `ExpenseCard` gets `categoryKey: string; categoryName: string | null; categoryEmoji: string | null` (parse: `categoryName: p.categoryName || null`, `categoryEmoji: p.categoryEmoji || null`); `expensesToolLabel` adds the four cases; `EXPENSES_MESSAGES` adds the five codes (`{ key: "<code>" }`).

`expensesApi.ts`:

```ts
export type CategoryOut = components["schemas"]["CategoryOut"];
export type CategoryIn = components["schemas"]["CategoryIn"];
export type CategoryDeleted = components["schemas"]["CategoryDeleted"];

  createCategory(input: CategoryIn): Promise<CategoryOut>;
  /** Both fields, always: null puts a default's name or emoji back. */
  updateCategory(key: string, input: CategoryIn): Promise<CategoryOut>;
  /** What came off, moved expense ids included: the only body `restoreCategory` may be given. */
  deleteCategory(key: string): Promise<CategoryDeleted>;
  restoreCategory(deleted: CategoryDeleted): Promise<CategoryOut>;

    createCategory: (input) => must(http.api.POST("/v1/apps/expenses/categories", { body: input })),
    updateCategory: (key, input) => must(http.api.PUT("/v1/apps/expenses/categories/{key}", { params: { path: { key } }, body: input })),
    deleteCategory: (key) => must(http.api.DELETE("/v1/apps/expenses/categories/{key}", { params: { path: { key } } })),
    restoreCategory: (d) => must(http.api.POST("/v1/apps/expenses/categories/{key}/restore", { params: { path: { key: d.category.key } }, body: d })),
```

`ExpensesController.ts`: `ExpensesContent` gains `categories: CategoryOut[]; customCategories: boolean` (from `page.categories`, `page.custom_categories` in `show`); methods mirror Kotlin:

```ts
  createCategory(input: CategoryIn, onCreated?: (row: CategoryOut) => void): void {
    this.mutate(async (signal) => {
      const row = await this.api.createCategory(input);
      if (!signal.aborted) onCreated?.(row);
    });
  }

  updateCategory(key: string, input: CategoryIn, onSuccess?: () => void): void {
    this.mutate(async () => void (await this.api.updateCategory(key, input)), onSuccess);
  }

  /** `onDeleted` gets what DELETE returned; Undo restores that. */
  deleteCategory(key: string, onDeleted?: (d: CategoryDeleted) => void): void {
    this.mutate(async (signal) => {
      const d = await this.api.deleteCategory(key);
      if (!signal.aborted) onDeleted?.(d);
    });
  }

  restoreCategory(d: CategoryDeleted): void {
    this.mutate(async () => void (await this.api.restoreCategory(d)));
  }
```

- [ ] **Step 3: UI**

- `CategoriesSheet.tsx`: `CategoriesSheet.kt` line for line on `EditorSheet` — `page` state (`null` | `""` new | key), the two pages cross-faded with `AnimatePresence mode="popLayout"` + `FadeSwap`, the list as an `InsetGroup` of buttons (glyph: emoji `span` or `<Icon name={look.icon}>`; label; "Custom"/"Can't be deleted" second line; chevron `superin_ic_chevron_right`), the edit page with `InsetTextField`s (emoji through `firstGrapheme`), Restore default name, inline error in `AnimatedRow`, Delete → `ConfirmDialog` (from `@/platform/ui/Dialog`, rendered inside the sheet's DOM as `EditorSheet` does) with `t("expenses_category_delete_title", label)` / `t("expenses_category_delete_body", otherName)`, `destructive`, `confirmLabel={t("expenses_delete")}`, `cancelLabel={t("expenses_cancel")}`.
- `ExpenseEditorSheet.tsx`: props `categories`, `canAddCategory`, `onAddCategory(input, onCreated)`; chips from `categories` with `lookOf`; the "＋ Add" chip and the inline `AnimatedRow` add row, as Task 5 Step 3.
- `ExpensesScreen.tsx`: `lookOf(e.category, content.categories, t)` in `CategoryCard` (key the motion rows by the category key) and `ExpenseRow`; a "Manage categories" `InsetGroup` row as the list's last item (also on empty months); `ExpensesRoute` holds `managing`/`categoryAttempted` state and the delete → close → snackbar → Undo flow, with the plural text through the translator's `plural(key, count, ...args)` (`@/platform/i18n`): `plural("expenses_category_moved", n, n, otherName)`, or `expenses_category_deleted` when nothing moved. New expense draft category = `content.categories[0]?.key ?? OTHER_KEY`.
- `ExpensesChatCard.tsx`: `const category = card.categoryName ?? t(defaultLabelKey(card.categoryKey))`.

- [ ] **Step 4: Run the web gates**

Run: `cd web && npm test && npm run typecheck && npm run lint`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add web/src/apps/expenses
git diff --cached --stat
git commit -m "feat(web): Expenses categories are the user's — manage sheet, inline add, delete with Undo

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 7: Full gates, on-device check, language-drift eval

**Files:** none new (fixes only, if a gate finds something).

- [ ] **Step 1: Full local gate** (emulator closed)

Run: `bash tools/local/gate.sh all`
Expected: backend (ruff, pytest, isolation, composable strings, UTC millis, codegen drift), android (ktlint, assemble, unit tests, lint, release APK service files) and web all green.

- [ ] **Step 2: On device**

Start the swiftshader emulator and the local server per memory `superin-on-device-app-testing` (`adb reverse tcp:8000 tcp:8000`, build with `-PserverBaseUrl=http://localhost:8000`). With `CUSTOM_CATEGORIES` temporarily `True` in a local, **uncommitted** edit:
1. Expenses → "Manage categories" → rename Food to "Ăn uống ngoài" with 🍜 → the bars, rows and editor chips show it.
2. Expense editor → "＋ Add" → "Cà phê" ☕ → the new chip is selected → Save → the row shows ☕ Cà phê.
3. Chat: "cà phê 60k" → card shows ☕ Cà phê.
4. Delete "Cà phê" → confirm names Other → sheet closes → snackbar "Moved 1 expense to Other" → Undo → the expense is back under Cà phê.
5. Restore Food's default name → reads "Food"/"Ăn uống" per the device language.
Save screenshots to `.superpowers/screens/budget/plan1-*.png` and list the paths for the owner (memory `share-device-screenshots`). Revert the `CUSTOM_CATEGORIES` edit (`git diff` must show nothing in `categories.py`).

- [ ] **Step 3: Language-drift eval** (tool descriptions changed)

Run: `uv run python -m tools.evals.language_drift --runs 5`
Expected: every case passes as before this plan. A regression → fix the description wording that pulls the model, rerun.

- [ ] **Step 4: Commit any gate fixes** with explicit paths, then hand back to the controller.

## Ship (controller, after every task is reviewed)

1. `superpowers:finishing-a-development-branch` → merge `--no-ff` to master, push (memory `finish-branch-default-merge-push`).
2. Deploy the server: `bash tools/local/deploy-server.sh` (Actions is blocked). Web deploys from master on Vercel.
3. `CUSTOM_CATEGORIES` stays **False** on prod. The owner flips it (one-line commit + deploy) only after an Android build with this plan is live on the Play track in use. No tag, no Play upload without the owner's word.
4. Update memory: a `project` note for Expenses Phase 1 status (plan 1 shipped, switch off, plan 2 next).
