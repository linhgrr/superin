# Retry affordance for a failed refresh — design

**Status:** approved in principle by the author; this document is the binding version.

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
which is a `Text` and nothing else (`ScreenChrome.kt:60`, whose only child is that `Text`). So on a failed refresh the user
reads "Lỗi: ..." above a stale list with no way to ask again short of leaving the screen and
coming back.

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
| Todo | a failed refresh (`reload`) | **nothing** |
| Chat history sheet | a failed load-more (`loadMoreHistory`) | `SuperinLoadMoreRow`, a `TextButton` |
| Chat history sheet | a failed conversation open (`selectConversation`) | the row, tappable |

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

The alternative — a separate `StateFlow<Boolean>` per ViewModel — is the shape the
readiness sub-project just collapsed (Todo had three loose flows and shipped a bug because
of it). Not repeating it.

`StoreViewModel.state`'s `combine` maps with `snapshot.copy(value = ...)`
(`StoreViewModel.kt:92`), so it carries the new field through with no edit. Verified, not
assumed.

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

### 3. A `refreshing()` transition, beside `failing()`

```kotlin
/** A reload starting over content that still stands. No-op on [Loading] -- a first load
 *  already draws a full-screen spinner, and a second indicator over it is noise -- and on
 *  [Error], which has no content to keep. */
fun <T> ScreenState<T>.refreshing(): ScreenState<T> =
    if (this is ScreenState.Data) copy(refreshing = true) else this
```

The condition, not the assignment, is the reason this exists: "only when content already
stands" is the part three call sites would each have to get right. Same argument as
`failing()`.

Naming: `refreshing()` the function sets `refreshing` the property. Kotlin keeps them in
separate namespaces and the call reads as a transition (`it.refreshing()`), matching
`it.failing(message)`.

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

**Both the message and the button sit inside the same `semantics { liveRegion = Polite }`
block.** The existing live region exists because nothing else on screen changes when the row
appears; if the button sat outside it, TalkBack would announce the failure and not the
recovery, which is the case where the affordance matters most.

`onRetry` sits before `modifier`, which departs from the Compose convention that `modifier`
is the first optional parameter. The house precedent decides it: `SuperinErrorRetry(message,
onRetry, modifier)` in the same file already orders them that way, and the two error
composables reading differently would be worse than either order.

**Six production call sites, and three of them pass `modifier` positionally**, so they stop
compiling the moment a parameter is inserted before it -- loudly, since `Modifier` is not a
function type. All six get visited in the commit that changes the signature, and the three
positional ones become named:

| Call site | State it reads | `onRetry` after this work |
|---|---|---|
| `StoreScreen.kt:90` | `Data.error` | `vm::refresh` |
| `AppsScreen.kt:98` | `Data.error` | `vm::refresh` |
| `TodoScreen.kt:107` | `Data.error` | `vm::refresh` |
| `ChatScreen.kt:401` | `Data.error`, history sheet | null -- decision 6 |
| `ChatScreen.kt:178` | `ChatUiState.error`, a failed chat turn | null |
| `ProfileScreen.kt:194` | `deleteError`, a failed account delete | null |

The last two are not `ScreenState` surfaces at all -- they read flat error fields that the
readiness migration deliberately left alone -- and both follow the same principle as the
sheet: the control that failed is still on screen (the composer, the Delete button), so
there is no affordance-less load to recover from. They change signature and nothing else.
`ScreenChromeTest.kt:50` and `tools/new_app.py:510` are the other two call sites.

### 5. Pull-to-refresh on Store, Apps and Todo — not in the chat history sheet

`PullToRefreshBox` from `androidx.compose.material3.pulltorefresh`. Verified against the
artifact the build actually resolves -- material3 **1.4.0** via the BOM -- rather than
assumed: the function is present with signature
`(isRefreshing: Boolean, onRefresh: () -> Unit, modifier: Modifier, state: PullToRefreshState,
contentAlignment: Alignment, indicator: @Composable BoxScope.() -> Unit,
content: @Composable BoxScope.() -> Unit)`, and it is **not** annotated
`@ExperimentalMaterial3Api`, so it needs no `@OptIn` -- do not add one.
No new dependency; nothing in the repo uses it yet.

**Its `content` is a `BoxScope`, which decides what goes inside it.** Wrap the list, not the
screen. On Store and Apps the pull region is the `LazyColumn` alone -- putting the whole
column inside would drag the `TopAppBar` and the inline error with it, and the indicator
would appear over the app bar. On Todo the box wraps *both* branches of the empty-or-list
check, because a user whose refresh failed onto an empty list is exactly who needs to pull.

One consequence that will otherwise be discovered by the compiler and worked around badly:
`Modifier.weight(1f)` is a `ColumnScope` extension, and `TodoScreen.kt:110` currently applies
it to `SuperinEmpty` inside the slot's column. Once that branch sits in a `BoxScope`, `weight`
no longer resolves there. The weight moves to the `PullToRefreshBox` itself and the empty state
inside takes `Modifier.fillMaxSize()`. Restructuring the column instead is not the fix.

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

**Why the button is not redundant with pull-to-refresh on the other three.** Pull-to-refresh
is a drag gesture and nothing on screen advertises it. A user who cannot perform a drag —
switch access, motor impairment, TalkBack's own navigation model — has no way to reach it, so
on those three surfaces the button is the only accessible recovery from a failed load. That
is the argument that decides it; symmetry with the sheet is not.

### 7. `StoreViewModel` must serialise its two loads before pull-to-refresh can be added

`refresh()` already carries the instruction, written when the risk was still latent
(`StoreViewModel.kt:127-140`):

> *"That leaves an install's reload able to interleave with a refresh, last write wins. Today
> that is unreachable: the only refresh trigger besides first composition is the retry
> button, which renders only in `ScreenState.Error` … Add a pull-to-refresh and this needs a
> shared job with the await kept."*

Pull-to-refresh is exactly the trigger that makes it reachable: a pull during an install's
post-write `loadCatalog()` can land a pre-install catalogue over the post-install one, and
the app the user just installed reads as not installed until something else refreshes.

The fix is the one that comment names — one job slot for both loads, and `mutate` still
awaits its own:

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
```

Two properties this relies on, both worth stating because a reader will ask:

- `loadJob` stays a plain `var` with no synchronisation because every writer runs on
  `viewModelScope`'s dispatcher, which is main-confined. Read-modify-write is not concurrent.
- If a later `refresh()` cancels the `reload` that `mutate` is joining, `join()` returns
  normally — it throws only when the *joining* coroutine is cancelled. So `mutate`'s
  `finally` still clears `inFlight`, and the newer refresh publishes the newer catalogue.
  That is the intended outcome, and it gets a test.

The `ponytail:` comment that predicted this is deleted in the same commit that closes it —
it describes a condition that no longer holds.

### 8. Only `refresh()` sets `refreshing`

Not `mutate`, whose row already shows its own pending state through `inFlight` → `pending`;
not `loadMoreHistory`, which has its own row. One indicator per action.

Nothing needs to clear the flag on success: both `loadCatalog()` and Todo's `reload()`
assign a brand-new `ScreenState.Data(...)`, and the parameter defaults to false.

## What does not change

- `ScreenContent`'s signature and its slot. The slot still receives `(T, UserMessage?)`;
  `refreshing` is read by the screen from its own state, not handed through the slot, because
  the `PullToRefreshBox` has to wrap the screen's own list — `ScreenContent` deliberately
  emits the slot in the caller's layout scope and owns no container.
- `SuperinLoadMoreRow`. Already a button.
- `SuperinErrorRetry` and the `Error` branch. Unaffected.
- No new string resources; no new dependency.
- `tools/new_app.py`'s template gains pull-to-refresh and the action, so a generated plugin
  starts with them — the generator's whole purpose is that a new plugin starts from the
  finished contract.

## Testing

One test per behaviour, each mutation-verified with a byte-exact restore, per `AGENTS.md`.

| Behaviour | Mutation that must kill it |
|---|---|
| `failing()` clears `refreshing` | drop `refreshing = false` from the `copy` |
| `refreshing()` sets the flag on `Data` | return `this` unchanged |
| `refreshing()` no-ops on `Loading` and `Error` | drop the `is Data` guard |
| `SuperinInlineError` draws no button when `onRetry` is null | draw it unconditionally |
| the button invokes `onRetry` | swap the lambda for `{}` |
| message and button are in one live region | move the button outside the `semantics` block |
| pulling on Store calls `refresh()` | ignore `PullToRefreshBox`'s `onRefresh` |
| a refresh landing during an install's reload wins | revert `mutate` to the untracked `loadCatalog()` |
| a failed refresh leaves no spinner running | the `failing()` mutation above, asserted on the screen |

The last two are the ones worth writing first: they are the two bugs this design is most
likely to introduce, and both are invisible in a screenshot.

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
   not a scroll-triggered fetch.
5. **The pull gesture may not be drivable under Robolectric.** Unverified -- no test in this
   repo has driven `performTouchInput { swipeDown() }` against a `PullToRefreshBox`, and the
   test table's "pulling on Store calls `refresh()`" row assumes it works. If it does not, the
   row splits into two assertions that are just as load-bearing and need no gesture: render a
   `Data(refreshing = true)` and assert the indicator is displayed, and assert at the ViewModel
   that `refresh()` sets the flag. What must not happen is the row being dropped, or replaced
   by a test that invokes the `onRefresh` lambda directly -- that asserts the test's own wiring
   and nothing about the screen. The plan finds out which shape applies before writing it.

## Follow-ups, not this work

- A visible load-more spinner, now that `refreshing` exists to drive one. `SuperinLoadMoreRow`
  is a plain button today and nobody has asked.
- `PagedListViewModel<T>`, still waiting on sub-project 4's two plugins to show its shape.
