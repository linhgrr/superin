# chat.ask and confirm-before-delete: design

Date: 2026-10-26. Branch `feat/chat-ask` from master 7b094347. The owner approved every decision below in chat
(2026-10-26). Source idea: `.superpowers/brainstorm/usecase-audit/SUMMARY.md` §D.

Today a question from Superin is prose, and the trace shows the step that led to it as a red "Couldn't finish" row.
Nothing stops the model from deleting the wrong thing on one reading of the user's words. This change gives the agent
a structured question with option chips, and puts every chat delete behind the user's yes.

## 0. Rules every change keeps

- A tool returns a dict and never raises; a top-level `error` means failure. Descriptions are ASCII, and Vietnamese
  examples are written unaccented.
- Every touched description says when to use the tool, where ids come from, the formats it takes and its outcomes.
- No regex or word list over the user's text. The model judges intent; the server checks only structured data.
- Every UI state change animates. User-visible text is a string resource in EN (`values/`) and VI (`values-vi/`), and
  the web strings are regenerated from those, never hand-edited.

## 1. `chat.ask`: the question tool

### 1.1 Contract
- **Parameters:**
  - `question`: 1..300 characters. It is the reply text the user reads.
  - `options`: 2..6 items. Each is `{label: 1..40 chars, value: 1..128 chars, destructive: bool = false}`. Labels are
    unique and values are unique, within one question.
  - `multi`: bool, default false. When true, the user may pick one or more options.
- **It is a pydantic-ai output tool** (`ToolOutput`): calling it ends the agent run, so nothing can happen after the
  question in the same turn. The agent's `output_type` is `[str, ToolOutput(Ask, ...)]`. A plain text reply still ends
  a turn as it does today.
- **A bad call is retried:** invalid arguments raise pydantic-ai's `ModelRetry` with the reason, so the model fixes
  the call itself. After 2 retries the turn ends as `llm_unavailable` and the user's chat quota unit for that turn is
  given back (owner, 2026-10-26: the model's mistake never costs the user a turn). This is the one place a raise is right: an output tool's validation is pydantic-ai's own retry path,
  and the user never sees it.
- **The wire name** follows the registry's naming for dotted tools. Clients and events call it `chat.ask`.

### 1.2 When the model uses it (system prompt and description)
- **Use `chat.ask`:** when the user must pick between a few known answers:
  - a currency from `ask_currency.used`;
  - the right item from `not_found` candidates;
  - "2 in all or 2 more";
  - a yes/no before a delete (§3).
- **Values are ids or keys from tool results** wherever one exists, so the next turn acts on an id, not a label.
- **Write a question, not prose:** for example "Ghi 14 bang tien nao?" with chips VND / USD.
- **Open questions stay prose:** "how much?", "what should I call it?". So does anything with no short list of
  answers.
- **`destructive: true`** marks the option that deletes or overwrites.

### 1.3 Events and storage
- When the run ends on `chat.ask`, the loop emits two events, in this order:
  1. A `text` event with the question. An old client shows it as an ordinary reply.
  2. A new `ask` event: `{type: "ask", ask: {question, options: [{label, value, destructive}], multi}}`. Clients
     ignore event types they do not know, so old builds keep working.
- The assistant `Message` stores `ask` (same shape). The question is also its `content`.
- The `ask` field is carried through everywhere a stored message travels:
  - `MessageOut` and `to_message_out`;
  - `_replay` (a retried turn re-emits the `text` and `ask` events);
  - both clients' `toChatMessage`.
- `chat.ask` is a platform tool. It has no trace step, the same as `apps.suggest`.

### 1.4 Answering
- `ChatRequest` gains `answer: {to: <assistant message id>, values: [str]}`, optional.
- `message` stays required and carries what the user sees: the tapped label, or the tapped labels joined by ", ".
  Old servers and old clients are unaffected.
- **The server checks an answer**, and an invalid one is a 422 `invalid_answer`:
  - `to` is the latest assistant message of this conversation, and that message has an `ask`;
  - every value is one of that ask's option values;
  - exactly one value when `multi` is false, one or more when it is true;
  - no repeated value.
- The user `Message` stores `answer`. A typed message (no `answer`) after an ask is an ordinary message; the model
  reads it as the reply, which is what the "Khac..." chip leads to.

### 1.5 What the model sees next turn
`_history` renders the structured parts after the text:
- an asking turn: `assistant: <question> [options: <label>=<value>; ...]`, with `(multi)` added when multi;
- a tapped answer: `user: <labels> [chose: <value>, ...]`.

The model therefore acts on the chosen id or key. The history character budget counts these suffixes.

## 2. Trace: a question is "waiting", never a failure
- When a turn ends with an `ask`, its unresolved steps become **waiting**, not failed:
  - the step that led to the question: a miss, `ask_currency`, `confirm_needed`;
  - any other step still unresolved at the end.

  Both clients' `failUnresolvedSteps` and `stepsOf` take the message's `ask` into account.
- A waiting row is neutral: no error colour, an hourglass/clock glyph, and the label
  `chat_step_waiting` = "Waiting for you · %1$s" / "Đang chờ bạn · %1$s".
- A turn that ends without an ask keeps today's rule: unresolved means "Couldn't finish".

## 3. Confirm before delete (server-enforced)

### 3.1 Which tools
These 11 chat tools delete, or switch something off:
- expenses: `expenses.delete`, `expenses.income_delete`, `expenses.category_delete`, `expenses.budget_off`;
- other apps: `habits.delete`, `journal.delete`, `notes.delete`, `reminders.delete`, `shopping.remove`,
  `shopping.clear_checked`, `todo.delete`.

Each one gains `confirm: str | None = None`. REST deletes from the app screens are unchanged; they keep their Undo.

### 3.2 The flow
1. **A call without `confirm`, or with an invalid one,** resolves the target first, so a miss is still `not_found`
   with candidates. Then it writes nothing and returns
   `{"error": "confirm_needed", "confirm": "<token>", "target": {...}, "hint": "..."}`.
   - `target` is what would be deleted, as the tool's own rows show it: id and name, plus the amount and day for
     money.
   - The hint says: ask with `chat.ask`, the destructive option's value is the token, then call again with
     `confirm=<token>` after the user agrees.
2. **The model asks:** `chat.ask("Xoa Luong 20.000.000 d ngay 26/10?", [{label: "Xoa", value: <token>,
   destructive: true}, {label: "Thoi", value: "keep"}])`. The turn ends.
3. **Next turn, the model calls the tool again with `confirm=<token>`.** The server deletes only if every check in
   §3.3 holds; the token is then used up.

### 3.3 The token
- It is a platform document, `PendingConfirm`:
  - `token`: 22 url-safe characters from `secrets.token_urlsafe(16)`;
  - the user, the conversation, the tool name and a `key`;
  - `issued_turn`: the id of the user message whose turn issued it;
  - `expires_at`: 10 minutes after issue;
  - `used_at`.
  - A TTL index removes it after it expires.
- **`key` pins the exact target.** It is the canonical JSON of the tool's identifying arguments:
  - the id for single deletes;
  - the sorted id list for `shopping.remove`;
  - the sorted ids of the checked items at issue time for `shopping.clear_checked`, which on confirm deletes only
    those ids;
  - the budget's currency and month for `budget_off` (a budget has no single category).
- **A token is valid only if all of these hold:**
  - same user, same conversation, same tool, same key;
  - not expired, not used;
  - issued in the turn right before this one: `issued_turn` is the conversation's previous user message, so exactly one
    user message sits in between (owner, 2026-10-26: a token is good for the next message only);
  - not declined: when this turn's `answer` replies to the ask that offered the token and does not contain it (the user
    tapped "Thoi" or another option), the token is void.
- **Any other token is invalid:** the call answers `confirm_needed` again with a fresh token and changes nothing.
- **How the yes arrived is logged** (`confirm_via`):
  - `tap` when this turn's `answer.values` contains the token, which proves a tap;
  - `typed` otherwise, where the model judged a typed reply such as "u xoa di" to be a yes.
- **The SDK provides this to plugins** as one call, so the 11 tools do not each re-implement it: given the target,
  the key and the confirm argument, it returns either the `confirm_needed` dict or "go ahead". The tool context
  gains the conversation id and the turn id it needs.

### 3.4 Descriptions
Each delete tool's description gains one sentence, the same in all of them:

> Deleting needs the user's yes: call it first without confirm; confirm_needed returns the target and a token; ask
> with chat.ask (the delete option's value is the token, marked destructive) and call again with confirm=<token>
> only after the user agrees.

Each description also names its outcomes: `confirm_needed`, the deleted result, `not_found`.

## 4. Clients (Android and web)

### 4.1 The chips
- **Placement:** a chip group under the assistant bubble that carries an `ask`.
  - On Android it is a `FlowRow`; on web, a flex-wrap row.
  - The group has an accessibility label (the question), and each chip is a button with a selected state.
- **A destructive option** is a chip with an error-tinted outline and label. It is never filled, to avoid
  accidental emphasis.
- **"Other…" / "Khác…"** is always the last chip. It focuses the composer and opens the keyboard. It sends nothing.
- **Single choice:** a tap sends at once, with `message` = the label and `answer` = `{to, values: [value]}`.
- **Multi choice:** taps toggle chips, then a "Send" / "Gửi" button sends the picked labels joined by ", ".
  - The button is enabled once something is picked.
  - The picked values go in `answer`.
- **States:**
  - **open:** the ask is the conversation's latest message.
  - **answered:** the next user message carries an `answer` to this ask. Its chosen chips show selected and every
    chip is disabled.
  - **closed:** any later user message without an answer, or a newer assistant message. Every chip is disabled and
    none is selected.

  The state comes from the transcript, so it survives a reload and needs no stored UI state.
- **Motion:**
  - chips enter with the bubble's existing item motion and a short staggered fade/scale;
  - selection and disabling cross-fade (`animate*AsState` on Android, `motion` on web);
  - the Send button animates in when multi has a pick;
  - every animation respects reduced motion.

### 4.2 Strings (EN / VI)
| Key | EN | VI |
|---|---|---|
| `chat_ask_other` | Other… | Khác… |
| `chat_ask_send` | Send | Gửi |
| `chat_step_waiting` | Waiting for you · %1$s | Đang chờ bạn · %1$s |

### 4.3 Old clients
An installed Android build without this change:
- shows the question as text and ignores the `ask` event;
- sends a typed reply with no `answer`.

Deletes still work through a typed yes (`confirm_via = typed`). The web ships with the push.

## 5. Evals

### 5.1 Harness
- The routing eval gains multi-turn cases. A case is:
  - the seed;
  - turn 1, a user message;
  - for each expected question, a picker that chooses options from the `ask` event by its data:
    - the destructive option;
    - the option whose value is a seeded id;
    - "keep";
    - a typed reply instead of a tap;
  - the checks.
- **Per-turn checks:**
  - turn 1 ended in an `ask` with the expected kind of options;
  - nothing was written before the yes;
  - the final state after the answer.
- **Pickers read the structured `ask` event,** never the model's prose.

### 5.2 Cases written by personas
Four or five persona subagents (a student, a parent running the house, a freelancer, an older user, an English-only
user) each write life-like cases. Together they cover:
- each of the 11 delete tools at least once, through the yes path;
- the "Thoi" (keep) path, which must leave the data intact;
- a typed yes ("u xoa di") and a typed no;
- `ask_currency` with two recent currencies;
- a `not_found` with two close candidates;
- shopping "in all or more";
- one multi-select. Four items are on the shopping list and the user says "xoa bot may mon trong danh sach mua di".
  The model asks with `multi: true` and the item ids as values. The picker chooses two. The model then asks the
  delete confirm for those two (`shopping.remove`, one token), and the picker taps the destructive option. Exactly
  those two are removed.

The controller reviews the cases, then runs them live once (`--runs 1`, `--only` the new and touched cases; the owner
pays DeepSeek).

## 6. Release
- Merge `--no-ff` into master, deploy the server, then push. No tag and no Play upload without the owner's word.
- The web ships with the push. Android ships with the next store build.

## 7. Out of scope
- Images or rich text in options.
- An ask with no options, or more than 6.
- Asking from a scheduled or proactive push.
- An Undo for chat deletes; the confirm replaces it here.
