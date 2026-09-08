# Retry affordance for a failed refresh — design

**Status:** binding. Revised after an adversarial review that found three defects in the first
version; each is marked **[rev2]** where it changed a decision, so a reader of the git history
can see what moved and why.

**Goal:** a user whose refresh fails while content is already on screen gets a way to try
again. Today they get a message and nothing else.

**Depends on:** `2026-09-07-plugin-platform-readiness-design.md`, which introduced
`ScreenState<T>` and explicitly parked the flag this work needs: *"A `refreshing` flag on
`Data`. Source-compatible to add later as a defaulted parameter. Defer until a
pull-to-refresh or a visible load-more spinner actually exists to drive it."* That condition
is now met, so this is the deferred half of that decision, not a new direction.

## The defect

`SuperinErrorRetry` — message plus a Try again button — renders only for
`ScreenState.Error`, which by contract means *a first load that produced nothing*. A failure
with content already loaded becomes `Data(value, error)` and draws `SuperinInlineError`,
whose only child is a `Text` (`ScreenChrome.kt:60`). So on a failed refresh the user reads
"Lỗi: ..." above a stale list with no way to ask again short of leaving the screen and coming
back.

## Which failures actually lack an affordance

The interesting part, because it is not all of them. Every writer of `Data.error` in the
repo, and what a user can already tap to retry it:

| Surface | What sets `Data.error` | Retry available today |
|---|---|---|
| Store | a failed install/uninstall (`StoreViewModel.mutate`) | the row's own Install button |
| Store | a failed refresh over a standing catalogue (`loadCatalog`) | **nothing** |
| Apps | a failed uninstall (same `mutate`) | the row's own button |
| Apps | a failed refresh (same `loadCatalog`) | **nothing** |
| Todo | a failed add/toggle/remove | the composer, the checkbox, the delete control |
| Todo | a failed load-more (`TodoViewModel.loadMore`, via `launchGuarded`) | `SuperinLoadMoreRow` — `failing()` keeps `hasMore`, so the row survives |
| Todo | a failed refresh (`reload`) | **nothing** |
| Chat history sheet | a failed load-more (`loadMoreHistory`) | `SuperinLoadMoreRow`, a `TextButton` |
| Chat history sheet | a failed conversation open (`selectConversation`) | the row, tappable |
| a generated plugin | `refresh` and `loadMore`, via the template's `launchGuarded` (`tools/new_app.py:414`) | same as Todo's, because it is Todo's shape |

**[rev2]** The Todo load-more and template rows were missing from the first version. The
conclusion is unchanged — both already have a control — but the argument below rests on this
table being complete, so it has to be.

So the gap is exactly one shape: **a failed load that no visible control repeats.** A failed
*action* already has its control on screen — the thing the user just pressed. That is why
this design adds an affordance to three surfaces and not four, and why it does not touch
`SuperinLoadMoreRow`, which is already a button.

## Binding decisions

### 1. `Data` gains `refreshing: Boolean = false`

```kotlin
data class Data<T>(
    val value: T,
    val error: UserMessage? = null,
    val refreshing: Boolean = false,
) : ScreenState<T>
```

Defaulted, so every existing construction compiles unchanged. It goes on `Data` and not into
`T` because it is not screen-specific — the rule that keeps `ScreenState` cheap to change is
that screen-specific data lives in the payload, and "a reload is in flight over content that
still stands" is true of every screen that loads anything.

Two alternatives, both rejected for reasons that were checked rather than assumed:

- **A fourth branch, `Refreshing<T>`.** It would break every `is Data` / `as? Data` site in
  the repo — `installedApps`, `StoreViewModel`'s `combine`, Todo's `update`, and
  `ChatViewModel:423/431/555` — because each would silently stop matching while a refresh was
  in flight.
- **A separate `StateFlow<Boolean>` per ViewModel.** The shape the readiness sub-project just
  collapsed; Todo had three loose flows and shipped a bug because of it.

`loadJob.isActive` is not a third option: a `Job`'s activity is not observable as state, so
Compose cannot recompose on it.

`StoreViewModel.state`'s `combine` maps with `snapshot.copy(value = ...)`
(`StoreViewModel.kt:92`), so it carries the new field through with no edit.

### 2. `failing()` must clear `refreshing`. This is the bug most likely to ship.

```kotlin
fun <T> ScreenState<T>.failing(message: UserMessage): ScreenState<T> =
    if (this is ScreenState.Data) copy(error = message, refreshing = false) else ScreenState.Error(message)
```

Without the second argument, `copy` preserves `refreshing = true` and a failed refresh
leaves the indicator spinning for the rest of the session — a worse bug than the one this
work fixes, because the screen then lies about being busy. It belongs in `failing()` rather
than in each `catch` for the same reason the two error positions do: three call sites that
each have to remember it is three chances to forget.

### 3. A `refreshing()` transition, beside `failing()`, that also clears the old error

```kotlin
/** A reload starting over content that still stands.
 *
 *  Clears [Data.error] in the same emission that sets the flag, matching what
 *  `StoreViewModel.mutate` and `ChatViewModel.send` already do for their own spinners: a
 *  stale failure sitting under a live indicator reads as though the retry had already
 *  failed again.
 *
 *  No-op on [Loading] -- a first load already draws a full-screen spinner, and a second
 *  indicator over it is noise -- and on [Error], which has no content to keep. */
fun <T> ScreenState<T>.refreshing(): ScreenState<T> =
    if (this is ScreenState.Data) copy(error = null, refreshing = true) else this
```

**[rev2]** The first version left `error` standing, which meant tapping Try again kept "Lỗi:
…" and the button visible under a live indicator for the whole request. `mutate` clears its
error "in the same emission that starts this one, so the screen never shows a stale failure
under a fresh spinner" (`StoreViewModel.kt:155-158`) — the same rule applies here, and the
first version simply had not been checked against it.

The `is Data` condition, not the assignment, is why this exists at all: "only when content
already stands" is the part three call sites would each have to get right. Same argument as
`failing()`.

Naming: `refreshing()` the function sets `refreshing` the property. They resolve
unambiguously — `Boolean` has no `invoke` — and the call reads as a transition
(`it.refreshing()`), matching `it.failing(message)`.

### 4. `SuperinInlineError` gains an optional action

```kotlin
fun SuperinInlineError(
    message: UserMessage,
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
)
```

When `onRetry` is non-null the composable draws a `TextButton` reusing the existing
`superin_action_retry` string — no new resource, no new copy to translate.

**The live region stays exactly where it is today: on the message `Text`.** **[rev2]** The
first version put the button inside the `semantics` block and justified it by claiming
TalkBack would otherwise announce the failure without the recovery. That claim is false: a
`TextButton` is clickable and therefore its own merging semantics node, so it does not fold
into a parent's announcement whether it sits inside the block or outside it. Moving it in
changes nothing a user perceives, and the first version's test row asserted a behaviour
nobody had observed. The button goes beside the `Text`, the region is untouched, and there is
no test row for it.

`onRetry` sits before `modifier`, which departs from the Compose convention that `modifier`
is the first optional parameter. The house precedent decides it: `SuperinErrorRetry(message,
onRetry, modifier)` in the same file already orders them that way, and the two error
composables reading differently would be worse than either order.

**Six production call sites, and three of them pass `modifier` positionally**, so they stop
compiling the moment a parameter is inserted before it — loudly, since `Modifier` is not a
function type. All six get visited in the commit that changes the signature, and the three
positional ones become named:

| Call site | State it reads | `onRetry` after this work |
|---|---|---|
| `StoreScreen.kt:90` | `Data.error` | `vm::refresh` |
| `AppsScreen.kt:98` | `Data.error` | `vm::refresh` |
| `TodoScreen.kt:107` | `Data.error` | `vm::refresh` |
| `ChatScreen.kt:401` | `Data.error`, history sheet | null — decision 6 |
| `ChatScreen.kt:178` | `ChatUiState.error`, a failed chat turn | null |
| `ProfileScreen.kt:194` | `deleteError`, a failed account delete | null |

The last two are not `ScreenState` surfaces at all — they read flat error fields that the
readiness migration deliberately left alone — and both follow the same principle as the
sheet: the control that failed is still on screen (the composer, the Delete button), so there
is no affordance-less load to recover from. They change signature and nothing else.
`ScreenChromeTest.kt:50` and `tools/new_app.py:510` are the other two call sites.

### 5. Pull-to-refresh on Store, Apps and Todo — not in the chat history sheet

`PullToRefreshBox` from `androidx.compose.material3.pulltorefresh`. Verified against the
artifact the build actually resolves — material3 **1.4.0** via the BOM — rather than assumed:
the function is present with signature `(isRefreshing: Boolean, onRefresh: () -> Unit,
modifier: Modifier, state: PullToRefreshState, contentAlignment: Alignment, indicator:
@Composable BoxScope.() -> Unit, content: @Composable BoxScope.() -> Unit)`, and nothing in
`PullToRefreshKt` carries `@ExperimentalMaterial3Api`, so it needs no `@OptIn` — do not add
one. No new dependency; nothing in the repo uses it yet.

**It receives the gesture only through nested scroll.** **[rev2]**
`PullToRefreshModifierNode` implements `onPostScroll`/`onPreFling` and has no pointer input of
its own — verified in the 1.4.0 bytecode. So **a non-scrollable child dispatches nothing and
the pull does nothing.** That falsifies the first version's claim that wrapping Todo's empty
branch would let a user whose refresh failed onto an empty list pull to retry. It also affects
Apps, whose empty branch is a plain `Column` (`AppsScreen.kt:100-115`), not a `LazyColumn`.

**Decision:** the empty branch on all three surfaces takes
`Modifier.fillMaxSize().verticalScroll(rememberScrollState())`, which is the standard Compose
idiom for exactly this and makes the gesture work where this document says it works. Not left
to the button alone, because the case is not only "empty after a failure" — a legitimately
empty Todo list is the one place where pulling to check for tasks added on another device is
the *only* thing a user can do, and a pull that silently does nothing is worse than no pull.

**What goes inside the box, per surface.** Wrap the list, not the screen.

- **Store and Apps:** the pull region is the `LazyColumn` (and, per the decision above, the
  empty branch made scrollable). Putting the whole column inside would drag the `TopAppBar`
  and the inline error with it, and the indicator would appear over the app bar.
- **Todo:** **[rev2]** the box takes `Modifier.weight(1f).fillMaxWidth()` and its content is
  `Column(Modifier.fillMaxSize()) { …the existing if/else, unchanged… }`.

  The first version got half of this and then forbade the fix. It correctly predicted that
  `SuperinEmpty(…, Modifier.weight(1f))` (`TodoScreen.kt:110`) stops resolving inside a
  `BoxScope` — `BoxScope` and `ColumnScope` both carry `@LayoutScopeMarker`, a `@DslMarker`,
  which hides the enclosing Column's receiver — but missed that the *other* branch has the
  same problem twice: `TodoListSection` is declared `ColumnScope.TodoListSection`
  (`TodoScreen.kt:143`) and is handed `listModifier = Modifier.weight(1f)`
  (`TodoScreen.kt:121`). Neither resolves in a box either, so "the empty state takes
  `fillMaxSize()`" left the list branch uncompilable, and "restructuring the column instead is
  not the fix" forbade the one change that works. Re-introducing a `Column` inside the box
  restores both receivers and leaves the existing if/else untouched.

  Consequence to accept knowingly: on Todo the pull region therefore includes the progress
  card and the filter chips, because they live inside `TodoListSection`. The inline error at
  `TodoScreen.kt:107` stays *above* the box, so Store's reasoning about not dragging the
  header still holds for the part that matters.

Not in the sheet: the history list lives inside a `ModalBottomSheet` (`ChatScreen.kt:387`),
whose own gesture is a vertical drag to dismiss. A pull-to-refresh in the same axis means the
user reaching for one gets the other. And per the table above the sheet has no
affordance-less failure to fix — both of its error sources already have a button.

### 6. The inline action goes on the same three surfaces, and not the sheet

Store, Apps and Todo, wired to the lambda each screen **already** passes to `ScreenContent`
as `onRetry` — `StoreScreen.kt:64`, `AppsScreen.kt:71` and `TodoScreen.kt:106`, all
`vm::refresh`. No new plumbing: the callback is already in scope at the call site, and the
same lambda serves the pull gesture.

Not the sheet. This is a change from the design as first presented to the author, and the
reason is the table above: the sheet's two failures are a failed load-more and a failed row
tap, and both controls are `TextButton`/tappable rows that TalkBack and switch access already
reach. Adding a third "Thử lại" there would be an ambiguous affordance — retry *which* of the
two — for a gap that does not exist.

**The button is not a nicety; on those three surfaces it is a conformance requirement.**
WCAG 2.5.1 Pointer Gestures is **Level A** — the lowest conformance tier — and requires that
any functionality operated by a path-based gesture also be operable with a single pointer,
unless the gesture itself is the purpose of the function. Pull-to-refresh is a path-based
drag, and refreshing a list is plainly not a case where the gesture *is* the function (the
standard's examples of that exemption are drawing, signing, gameplay). So adding
pull-to-refresh without a single-pointer equivalent would introduce a Level A failure, and the
retry button is that equivalent: it invokes the same `vm::refresh`.

Stated as a requirement rather than as taste because it forecloses a future reviewer
proposing that the pull alone is enough. The sheet is unaffected — no pull-to-refresh there
means no path-based gesture needing an alternative.

*(A search result claiming Material 3's own documentation asks for "an accessible alternative
to trigger refresh" did not survive checking: the primary page has no accessibility section.
The WCAG criterion is the real hook and the only one cited here.)*

### 7. `StoreViewModel` must serialise its two loads, and `pending` must outlive a cancelled reload

`refresh()` already carries the instruction, written when the risk was still latent
(`StoreViewModel.kt:127-140`):

> *"That leaves an install's reload able to interleave with a refresh, last write wins. Today
> that is unreachable: the only refresh trigger besides first composition is the retry
> button, which renders only in `ScreenState.Error` … Add a pull-to-refresh and this needs a
> shared job with the await kept."*

Pull-to-refresh is exactly the trigger that makes it reachable: a pull during an install's
post-write `loadCatalog()` can land a pre-install catalogue over the post-install one, and
the app the user just installed reads as not installed until something else refreshes.

```kotlin
// Renamed from `refreshJob`: it is no longer only a refresh's.
private var loadJob: Job? = null

fun refresh() {
    loadJob?.cancel()
    loadJob = viewModelScope.launch(work) { loadCatalog() }
}

// inside mutate's launch, replacing the bare `loadCatalog()`:
loadJob?.cancel()
val reload = viewModelScope.launch(work) { loadCatalog() }
loadJob = reload
reload.join()
// Not just our own reload: whatever cancelled it is the load that will actually land, and
// `pending` must not clear until a load that started AFTER this write is on screen. Without
// this, a pull during an install clears the row's spinner while the catalogue still says
// "Install", enabled -- and a second tap re-POSTs the install.
while (loadJob?.isActive == true) loadJob?.join()
```

**[rev2]** The trailing loop is new. The first version awaited only `mutate`'s own `reload`
and called the early clear "the intended outcome". It is the letter of the comment above —
shared job, await kept — but not the invariant the await exists to protect, which that comment
states as *"it has to be awaited before the in-flight id clears, or the button re-enables
before the new list lands."* Two mutations racing each other have the same shape: B's reload
cancels A's, A's `pending` clears, and A's row lies until B's reload lands.

Three properties this relies on, all confirmed rather than assumed:

- `loadJob` stays a plain `var` with no synchronisation because every writer runs on
  `viewModelScope`'s dispatcher, which is main-confined. Read-modify-write is not concurrent,
  and that is also why the loop cannot miss a replacement.
- **`join()` on a cancelled job returns normally.** It throws only when the *joining*
  coroutine is cancelled. `reload` is launched with `viewModelScope.launch(work)`, and the
  `work` element overrides the scope's `Job`, so `reload` is a *sibling* of `mutate`'s
  coroutine rather than its child — and a child completing with `CancellationException` never
  cancels its parent regardless, and `work` is a `SupervisorJob` besides. There is no path
  from `reload.cancel()` to `mutate`'s coroutine.
- The only cancellers of `mutate`'s own coroutine are `work.cancelChildren()` on sign-out and
  ViewModel teardown. In both, the joining coroutine is cancelled, so the loop exits by
  throwing, `finally` runs, and `inFlight` clears against an already-reset set. Sign-out also
  leaves `loadJob` holding a dead reference, which is harmless: the next `cancel()` is a
  no-op, `catalog` is back to `Loading`, and `refreshing()` no-ops on `Loading`, so the next
  sign-in draws the full-screen spinner rather than a pull indicator.

The `ponytail:` comment that predicted this is deleted in the same commit that closes it —
it describes a condition that no longer holds.

**[CLOSED 2026-09-08, and differently again — branch `refactor/store-state-one-holder`.]**
Neither this section's shared job nor Ruling R11's epoch guard survives, and the invariant
both existed for holds without either. `mutate` no longer reloads at all: install and
uninstall answer 204, so a mutation applies its own result to the standing catalogue — one
row's `installed` flipped in the same `update` that drops the id from `pending`. That deletes
the second loader, and with one loader `refreshJob?.cancel()` is the whole serialisation,
because a load suspended in `api.listApps()` resumes with `CancellationException` instead of
a value and nothing suspends between a value arriving and its write. So the epoch guard goes,
the trailing `while (loadJob?.isActive == true)` loop is never written, and the window R11
left open — a pull superseding an install's reload, clearing `pending` over a pre-install
catalogue — has no reload left to supersede. A pull that raced the POST is re-asked instead
(`if (refreshJob?.isActive == true) refresh()`), which cancels its stale answer before it can
land. What this section wanted for `pending` is delivered after all, by a smaller mechanism:
`loadCatalog` carries `pending` through the catalogue it replaces, pinned by
`a refresh landing while an install is in flight leaves it pending`. And what made all of it
available is the same change that made it worth doing — `catalog` and `inFlight` are now
one `MutableStateFlow` of a `Snapshot`, so the write adjacency this section could not afford
to spend, the reason `join()` was unavailable to it, is no longer a constraint at all.

### 8. Todo and the generated template need the same serialisation, for a different symptom

**[rev2]** Absent from the first version entirely. Pull-to-refresh makes `refresh()` and
`loadMore()` concurrent for the first time on Todo — today `refresh()` fires only from
`LaunchedEffect(Unit)` and from the `Error` retry, neither of which can coexist with a
load-more. The bad ordering loses a page:

pages 1-2 loaded, cursor at page 3 → tap Load more → pull → `reload()` lands first (list =
page 1, cursor at page 2) → `loadMore` lands with its page-3 response (list = page 1 + page
3, cursor at page 4). **Page 2 is gone for the session** and the next Load more skips it. The
existing dedupe makes this produce no duplicates, which is what
`tools/new_app.py:423-428`'s comment means by "harmless" — harmless as in no duplicate rows,
not as in no missing ones.

The fix is one line in `loadMore`, after the await:

```kotlin
// A refresh landed while this page was in flight and reset the cursor chain, so this
// response belongs to a pagination sequence that no longer exists. Drop it; the refreshed
// first page is what the user is looking at.
if (cursor != requestCursor) return@launchGuarded
```

`TodoViewModel.loadMore` already reads `requestCursor` before launching, so the comparison
costs nothing. The same line goes into the template, since the template is where every future
plugin inherits the shape. The chat history sheet needs nothing: it has no pull-to-refresh, so
`openHistory` and `loadMoreHistory` stay as unreachable-together as they are today.

### 9. Only `refresh()` sets `refreshing`

Not `mutate`, whose row already shows its own pending state through `inFlight` → `pending`;
not `loadMoreHistory`, which has its own row. One indicator per action.

Nothing needs to clear the flag on success: both `loadCatalog()` and Todo's `reload()`
assign a brand-new `ScreenState.Data(...)`, and the parameter defaults to false.

Two consequences to record so nobody files them as bugs:

- **[rev2]** A concurrent `loadMore` clears a refresh's flag early — a successful one assigns
  a fresh `Data`, a failed one calls `failing()`, and both drop `refreshing` while the refresh
  is still in flight. The indicator vanishes a moment early and the refresh then lands.
  Cosmetic, and not worth a second flag.
- **[rev2]** Store and Apps share one `StoreViewModel`, so a pull on one sets the flag the
  other reads. Only one tab is composed at a time, so there is no double indicator; switching
  tabs mid-refresh shows the other tab already spinning, which is accurate.

## What does not change

- `ScreenContent`'s signature and its slot. The slot still receives `(T, UserMessage?)`;
  `refreshing` is read by the screen from its own state, not handed through the slot, because
  the `PullToRefreshBox` has to wrap the screen's own list — `ScreenContent` deliberately
  emits the slot in the caller's layout scope and owns no container.
- `SuperinLoadMoreRow`. Already a button.
- `SuperinErrorRetry` and the `Error` branch. Unaffected.
- The live region on `SuperinInlineError`'s `Text`. See decision 4.
- No new string resources; no new dependency.
- `tools/new_app.py`'s template gains pull-to-refresh, the action, and decision 8's guard, so
  a generated plugin starts with them — the generator's whole purpose is that a new plugin
  starts from the finished contract.

## Testing

One test per behaviour, each mutation-verified with a byte-exact restore. That rule comes from
`docs/superpowers/plans/2026-09-07-plugin-platform-readiness.md:18`, not from `AGENTS.md`.

| Behaviour | Mutation that must kill it |
|---|---|
| `failing()` clears `refreshing` | drop `refreshing = false` from the `copy` |
| `refreshing()` sets the flag on `Data` | return `this` unchanged |
| `refreshing()` clears the standing `error` | drop `error = null` from the `copy` |
| `refreshing()` no-ops on `Loading` and `Error` | drop the `is Data` guard |
| `SuperinInlineError` draws no button when `onRetry` is null | draw it unconditionally |
| the button invokes `onRetry` | swap the lambda for `{}` |
| a `Data(refreshing = true)` shows the indicator | pass `false` to `PullToRefreshBox` |
| Todo's empty branch is scrollable, so the pull can reach it | drop `verticalScroll` |
| `pending` clears only once a load that started after the write has landed | drop decision 7's trailing `while` loop |
| a refresh landing during an install's reload wins | revert `mutate` to the untracked `loadCatalog()` |
| a load-more response from a superseded cursor chain is dropped | drop decision 8's `if (cursor != requestCursor)` |
| a failed refresh leaves no spinner running | the `failing()` mutation above, asserted on the screen |

The last four are the ones worth writing first: each is a bug this design introduces if it is
implemented carelessly, and none of them is visible in a screenshot.

## Risks

1. **The spinner-hang.** Mitigated by decision 2 putting the clear inside `failing()` and by
   a test that asserts it at the screen level, not only on the transition function.
2. **`Data` gains a third field, and `ScreenState` is public SDK API.** Mitigated by the
   field being defaulted and by decision 1's rule — this is the last field the readiness spec
   anticipated, and anything screen-specific still belongs in `T`.
3. **The Store race is subtle and its test is timing-shaped.** Mitigated by driving it on a
   `StandardTestDispatcher` where the interleaving is chosen by the test rather than raced,
   which is how every other coroutine test in the repo works.
4. **Pull-to-refresh in a `LazyColumn` that also has a load-more row.** Two load gestures on
   one list. Accepted: they act on opposite ends and `SuperinLoadMoreRow` is an explicit tap,
   not a scroll-triggered fetch. Decision 8 covers the data hazard, which is separate.
5. **The pull gesture may not be drivable under Robolectric.** Unverified — no test in this
   repo has driven `performTouchInput { swipeDown() }` against a `PullToRefreshBox`. The test
   table above deliberately avoids depending on it: the indicator row renders a
   `Data(refreshing = true)` and asserts what is displayed, and the wiring is asserted at the
   ViewModel. If the gesture *is* drivable, a swipe test is worth adding on top. What must not
   happen is a test that invokes the `onRefresh` lambda directly — that asserts the test's own
   wiring and nothing about the screen.
6. **[rev2] `pending` now stays set longer.** Decision 7's loop keeps a row's spinner up until
   a load that started after the write lands, so a user who pulls repeatedly during an install
   keeps that row disabled for longer. Deliberate: the alternative is a re-enabled button over
   stale state, which re-POSTs.

## Follow-ups, not this work

- A visible load-more spinner. **[rev2]** It must **not** be driven by `Data.refreshing`, or
  the pull indicator spins for a load-more too, which decision 9 forbids. By this design's own
  rule that is paging state and belongs in `T` beside `hasMore`.
- `PagedListViewModel<T>`, still waiting on sub-project 4's two plugins to show its shape.
