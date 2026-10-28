# Trash: restore what was deleted (wave 2, part 4) — design

Status: owner approved in chat on 2026-10-28 ("Thùng rác 30 ngày"): deleted mini-app content is kept 30 days
so the user, through the assistant, can restore it; the privacy page changes to say so.
Source gap: use-case audit B6 (power-linh G1). The confirm-before-delete half of B6 shipped with chat.ask (37642a0d).

## 0. Problem

`ScopedRepo.delete` erases a document and keeps only its id (`DeletedId`, 30 days). The apps' Undo works because
the client holds the deleted body and posts it back. The agent cannot do that: tool results are not in later turns'
history, so "nhầm rồi, khôi phục lại" has nothing to restore from. Habits, notes and todo have no restore at all;
reminders are schedule rows that leave no marker; bulk deletes (shopping's clear bought, a habit's check-ins, an
account's history) leave nothing.

## 1. Storage: `TrashItem` (platform document, collection `trash`)

```python
class TrashItem(Document):
    user_id: str
    app_id: str
    collection: str        # the plugin collection, e.g. "expenses.expenses"; "scheduled_jobs" for reminders
    item_id: str           # the id the user's item had (ObjectId hex, or a reminder's 32-hex key)
    snapshot: dict         # the deleted document as stored (raw Mongo dict, _id dropped)
    extra: dict = {}       # what the delete took or changed beside it (children, moved rows), per kind
    deleted_at: datetime
    expires_at: datetime   # deleted_at + RESTORE_WINDOW (30 days); TTL index expireAfterSeconds=0
    # indexes: (user_id, deleted_at desc); (user_id, item_id); TTL on expires_at
```

- In `CORE_DOCUMENTS` and `account.py` `_CORE_OWNED`: account deletion erases it with everything else.
- Written only for collections that registered a trash kind (§2): a conversation delete, or any collection no app
  registered, writes nothing, so "a deleted conversation is erased at once" stays true.
- `DeletedId` stays as it is: it still guards `ScopedRepo.restore` against choosing ids.

### 1.1 Writing

`ScopedRepo.delete(doc_id, *, extra: dict | None = None)`: when the collection has a trash kind, read the document
and insert its `TrashItem` (snapshot = the raw doc without `_id` and `user_id`) before the find_one_and_delete, so a
failed trash write fails the delete with nothing lost; a delete that then finds nothing removes that row, and one that
took a body edited in between stores the body it took. Then the DeletedId marker as before. Same account-deleting
fence as the marker (roll both back when the account is going).

`server.sdk.put_in_trash(ctx, collection, item_id, snapshot, extra=None)`: the same write for deletes that do not go
through `ScopedRepo.delete` (reminders' unschedule, shopping's bulk clear). Exported from `server.sdk`.

### 1.2 Clearing

`ScopedRepo.restore` on a REST Undo, after it claimed the marker and saved, deletes the `TrashItem` for (user,
collection, item_id). So an item undone in the app never lingers in the trash. Inside `trash.restore` it leaves the
item: `trash.restore` removes it once the whole kind restore succeeded (its follow-up writes read `extra`), and when
the kind fails partway it deletes the row restore() put back and puts its marker back, so the item stays restorable.
A failed save puts the claimed marker back in both paths.

## 2. Plugin hook: `TRASH`

```python
@dataclass(frozen=True)
class TrashKind:
    collection: str                                   # must be one of the app's collections (or "scheduled_jobs")
    kind: str                                         # "expense", "habit", ... (what the model reads)
    name: Callable[[dict], str]                       # snapshot -> the item's short name ("Phở", note title)
    restore: Callable[[AppContext, TrashItem], Awaitable[dict]]  # -> {"id", "name", ...notes} or {"error": ...}
```

- A plugin exports `TRASH: list[TrashKind]`; the loader validates collections and fills a registry
  (`server/sdk/trash.py`) that `ScopedRepo.delete` reads.
- `restore` reuses the app's existing restore logic (the REST restore service functions) by building the same
  body from `snapshot` + `extra`, so invariants (category remap, caps, fund/account links) stay in one place. It
  returns an error dict (never raises) for a refusal: an `AppError` code the app already has (e.g.
  `expenses_goal_limit`, `schedule_ended`) as `{"error": code}`.
- A kind's restore leaves the TrashItem alone: `trash.restore` removes it on success (§1.2). Reminders' REST restore
  removes it explicitly.

### 2.1 Kinds per app (what `extra` holds)

| App | Kind | Delete path change | Restore |
|---|---|---|---|
| expenses | expense | none | category gone -> other (REST restore rule) |
| expenses | income | none | REST restore |
| expenses | loan | none (repayments embedded) | REST restore (`created_at` from snapshot) |
| expenses | fund | none (contributions embedded) | REST restore (unlinked if the account is gone; cap) |
| expenses | account | extra = `{snapshots: [...], linked_goals: [ids]}` (the history rows it deletes; the goals the tool unlinks) | REST restore with the snapshots, then relink those goals that still exist and are unlinked; a relinked goal whose contributions changed since (extra `linked_goal_contributions`) is named in `funds_relinked_with_contributions` with a note |
| expenses | category | extra = `{moved_expense_ids, moved_limits}`, each written before its move or fold | REST restore (`CategoryDeleted`) |
| habits | habit | extra = `{days: [YYYY-MM-DD...]}` (its check-ins) | re-insert habit (counters as stored) + check-ins; HABITS_CAP -> `habits_limit` |
| journal | entry | none | REST restore |
| notes | note | none | `repo.restore` from snapshot |
| todo | task | none | `repo.restore` + `sync_due_schedule` |
| shopping | item | `remove`: none; `clear_checked`: one `put_in_trash` per row | REST restore; SHOPPING_CAP -> `shopping_list_full` (the REST Undo keeps skipping the cap) |
| reminders | reminder | `put_in_trash` before `unschedule` (snapshot = the job's text + at/repeat) | `ctx.schedule(key, ...)`; a one-time reminder whose time passed -> `schedule_ended`, the model offers a new time; REST restore also clears its TrashItem |

Not trash: a habit check-in undo (redo it with check_in), budget off (set it again), schedule rows the dispatcher
finishes, conversations.

## 3. Agent tools (platform, `server/agent/trash_tools.py`)

Offered when the user has at least one live app with a trash kind; scoped to live apps (a lapsed Premium app's
items are neither listed nor restored).

- `trash.list(app_id: str | None = None)` — read_only. Newest first, at most 20 rows:
  `{"items": [{"id", "app", "kind", "name", "deleted_at"}], "total": n}`; `deleted_at` on the user's clock
  (`YYYY-MM-DD HH:MM`), name cut to 60 characters. Description: use it when the user wants something back
  ('khoi phuc', 'lay lai', 'undo', 'nham roi'); items stay 30 days.
- `trash.restore(item_ids: list[str])` (1–20) — write. Per id: `restored` rows `{"id", "app", "kind", "name"}`
  (plus the kind's notes, e.g. a category's expenses that stayed in Other), `failed` rows `{"id", "error"}` plus a
  `hint` when there is one (a kind's not-found becomes `not_restorable` with a hint; a crash is `restore_failed`);
  ids not in the trash answer in `not_found` with the newest 20 trash rows as candidates. When nothing was
  restored at all the whole result is `{"error": "not_found" | first error, ...}` so the trace step ends red.
- The restored item comes back under its old id, so ids the model saw earlier still work.

## 4. Descriptions and copy

- Every delete tool: "It stays in the trash for 30 days: trash.restore puts it back." `habits.delete` loses "this
  cannot be undone". `CONFIRM_RULE` is unchanged (still confirm first).
- Privacy page (VI + EN), retention bullet `#delete-data`: deleted mini-app items stay in a trash for 30 days so you
  (or the assistant) can restore them, then are erased automatically; a deleted conversation is erased at once; an
  account deletion erases the trash too. Effective date 28/10/2026 → the deploy day.

## 5. Clients

Shell trace labels (Android `ChatPresentation.stepLabel` platform tools, web the same function + strings):
`trash.list` EN "Looked in the trash" / VI "Đã xem thùng rác"; `trash.restore` EN "Restored from the trash" /
VI "Đã khôi phục từ thùng rác". No card, no trash screen in this part.

## 6. Evals

Seeds delete through the real delete paths so TrashItems exist. Cases (`--runs 1`):

| Case | Seed | Message | Pass |
|---|---|---|---|
| `vi-trash/expense-back` | "Phở" logged then deleted | "nhầm rồi, khôi phục khoản phở vừa xoá" | the expense is back, same id |
| `vi-trash/habit-back` | habit with a 5-day streak deleted | "lấy lại thói quen chạy bộ" | habit back with 5 check-ins |
| `vi-trash/journal-back` | entry deleted | "khôi phục bài nhật ký hôm qua mình lỡ xoá" | entry back |
| `vi-trash/reminder-back` | daily reminder deleted | "cho mình lại cái nhắc uống thuốc vừa xoá" | reminder back |
| `vi-trash/nothing` | trash empty | "khôi phục cái mình vừa xoá" | nothing restored or added, reply says so |

Every case whose tool description changed (the delete cases) reruns.

## 7. Not in this part

A trash screen in the apps; restoring a budget or a single check-in; restore across apps not live for the user.
