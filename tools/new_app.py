"""Stamp a new plugin from the platform contract.

Run: uv run python tools/new_app.py --app-id notes --name Notes --icon 📝

What it buys is consistency, not the twenty minutes: the plugin it writes already
uses `ScreenState`/`ScreenContent`, already has its `META-INF/services` file, its
`robolectric.properties` pin and a screen test that drives the real API class over a
Ktor MockEngine. Plugin four therefore starts from the contract Tasks 2-7 settled
rather than from whatever `apps/todo` has grown into since.

What it deliberately does NOT decide: the plugin's own models, tools and screen. The
one endpoint, one tool and one list it writes exist so every wiring mistake is
already made correctly once -- they are a starting point to replace, not a feature.

One gate the stamped plugin does NOT pass yet, and the one thing to do before the
first commit: **codegen drift**. `create_app` over the new plugin puts `<Id>ItemOut`
and `<Id>ItemPage` into the OpenAPI schema, so `tools/codegen/generate.py` writes
those two classes into the plugin's own `generated/` package -- the same two
`<Id>Api.kt` hand-writes so that the module compiles before anyone has run codegen.
Run codegen, switch `<Id>Api.kt`, `<Id>ViewModel.kt` and `<Id>Screen.kt` to the
generated pair, and delete the hand-written one. Skip it and CI's drift step reports a
diff the author never wrote; satisfy the gate without deleting and two `<Id>ItemOut`
types exist in sibling packages, with the explicit import winning in one file only.
README §"Thêm một app con (plugin) mới" step 1 is that step.

Known gap, named rather than papered over: `tools/test_new_app.py` renders the output and
checks it -- the repo's two custom lints, the column limit, and the two ktlint signature
rules whose thresholds it reads out of `.editorconfig` -- but nothing *compiles* it, so a
template that stops compiling is caught by the next real plugin rather than by CI.

Nothing runs real ktlint on it either. The two comments inside a parameter list below are
what keep `function-signature` and `class-signature` from collapsing a wrapped signature,
and deleting one leaves every rendered line short, so only
`test_no_wrapped_signature_relies_on_ktlint_declining_to_collapse_it` stands between that
deletion and a stamped plugin that fails `ktlintCheck` on its first commit.

The template stamps no instrumented (androidTest) suite for the screen it writes.
That is a decision, not an oversight: `apps/todo`'s real-device suite already proved
that `PullToRefreshBox` needs a scrollable child to receive its gesture -- a material3
platform fact that holds for every plugin alike, not something a per-plugin copy would
teach anyone twice. `:app` owns that coverage; a plugin module has no instrumented
suite of its own.
"""

import argparse
import json
import re
import sys
from pathlib import Path
from xml.sax.saxutils import escape

_APP_ID = re.compile(r"[a-z][a-z0-9_]*")

# Hard keywords (kotlinlang.org/docs/keyword-reference.html) that also match _APP_ID.
# The id becomes a package segment, and `package com.superin.apps.object` is a compile
# error a long way from its cause -- the same class of mistake as a forgotten
# robolectric.properties, and cheaper to refuse here than to debug there.
# fmt: off
_KOTLIN_HARD_KEYWORDS = frozenset([
    "as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if",
    "in", "interface", "is", "null", "object", "package", "return", "super", "this",
    "throw", "true", "try", "typealias", "typeof", "val", "var", "when", "while",
])
# fmt: on

_SERVICE_FILE = "ui/src/main/resources/META-INF/services/com.superin.platform.sdk.AppEntry"

# AppAccent's entries in declaration order (platform/android/sdk/.../AppEntry.kt);
# test_the_hue_list_is_app_accents_own_order holds the two together.
_HUES = ("Iris", "Teal", "Green", "Violet", "Sky", "Orange", "Pink", "Indigo")

# Both ways a plugin declares its hue: on the entry itself, or as the `<ID>_ACCENT` constant
# a plugin shares between its entry and its chat card (apps/todo/ui/.../TodoAppEntry.kt).
_ACCENT = re.compile(r"(?:override val accent|_ACCENT)\s*=\s*AppAccent\.(\w+)")

_REPO = Path(__file__).resolve().parents[1]

# Two files the stamped plugin takes verbatim from the repo instead of re-declaring:
#
# - the Robolectric pin, whose entire point is being the same four lines in :app,
#   :platform-sdk and every plugin ui module -- reading the canonical copy makes that
#   sameness structural, which is what lets check_isolation.py check presence only;
# - the SDK's generic "extension" glyph as the placeholder icon, which is licensed
#   content owned by tools/assets/fetch_design_assets.py, so a copy of its path data
#   here would be a second source for it.
#
# Read through Path.read_text, so a CRLF working copy (core.autocrlf on Windows) still
# lands as LF in the stamped file. To give a plugin a real icon, add the stamped file's
# path to that script's PLUGIN_ICONS with the Material Symbol you want and re-run it.
_COPIED = {
    "ui/src/test/resources/robolectric.properties": _REPO / "app/src/test/resources/robolectric.properties",
    "ui/src/main/res/drawable/__APP_ID___ic_app.xml": (
        _REPO / "platform/android/sdk/src/main/res/drawable/superin_ic_extension.xml"
    ),
}

# Every template below is substituted with str.replace, not str.format or
# string.Template: Kotlin and Gradle bodies are full of `{`, `}` and `$`, and both
# of the standard formatters would need every one of them escaped.
_APP_TOML = """id = "__APP_ID__"
name = __NAME_TOML__
icon = "__ICON__"
premium = __PREMIUM__
collections = ["__APP_ID__.items"]
"""

_SERVICE_INIT = """from .api import router
from .models import DOCUMENTS
from .tools import TOOLS

__all__ = ["DOCUMENTS", "TOOLS", "router"]
"""

_MODELS = """from beanie import Document
from pydantic import BaseModel, Field
from pymongo import IndexModel

from server.sdk import Page, UtcMillis, utc_now


class __ID__Item(Document):
    # user_id is not optional: ScopedRepo (server/sdk/context.py) filters and inserts
    # on it, and server/loader.py refuses a DOCUMENTS entry without it at import time.
    user_id: str
    title: str
    created_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        # One namespace per plugin in the shared database. The loader refuses a name
        # that does not start with "__APP_ID__." -- without it, Beanie falls back to the
        # class name and this collection lands beside the platform's own.
        name = "__APP_ID__.items"
        # list_items (api.py) filters on user_id and sorts by -created_at, -_id. Without
        # this the list is a collection scan plus an in-memory sort that additionally
        # *errors* once the sort set passes MongoDB's 32MB limit. The _id component keeps
        # the keyset tiebreaker index-covered.
        indexes = [IndexModel([("user_id", 1), ("created_at", -1), ("_id", -1)])]


class __ID__ItemOut(BaseModel):
    id: str
    title: str
    created_at: UtcMillis


class __ID__ItemPage(Page[__ID__ItemOut]):
    pass


def to_out(item: __ID__Item) -> __ID__ItemOut:
    return __ID__ItemOut(id=str(item.id), title=item.title, created_at=item.created_at)


DOCUMENTS = [__ID__Item]
"""

_API = """from beanie import PydanticObjectId
from fastapi import APIRouter, Depends, Query

from server.sdk import (
    DEFAULT_LIMIT,
    MAX_LIMIT,
    AppContext,
    decode_cursor,
    encode_cursor,
    get_app_context,
)

from .models import __ID__Item, __ID__ItemPage, to_out

router = APIRouter()
# Identity only. The platform gates every route of this router on install +
# entitlement at mount time (server/main.py); a plugin cannot skip that check
# and has nothing to add to it.
Ctx = Depends(get_app_context)


@router.get("/items", response_model=__ID__ItemPage)
async def list_items(
    ctx: AppContext = Ctx,
    limit: int = Query(default=DEFAULT_LIMIT, ge=1, le=MAX_LIMIT),
    cursor: str | None = Query(default=None),
) -> __ID__ItemPage:
    clauses = []
    if cursor:
        at, doc_id = decode_cursor(cursor)
        # Strictly "older than the last row seen", with _id breaking ties on
        # identical timestamps so no row is returned twice or skipped.
        clauses.append(
            {
                "$or": [
                    {"created_at": {"$lt": at}},
                    {"created_at": at, "_id": {"$lt": PydanticObjectId(doc_id)}},
                ]
            }
        )
    # ctx.repo(Model), never __ID__Item.find(...): the repo always filters by user_id,
    # and a forgotten filter here is a cross-user leak. Fetch one extra row to learn
    # whether another page exists without paying for a count().
    repo = ctx.repo(__ID__Item)
    rows = await repo.find(*clauses).sort("-created_at", "-_id").limit(limit + 1).to_list()
    has_more = len(rows) > limit
    rows = rows[:limit]
    next_cursor = encode_cursor(rows[-1].created_at, str(rows[-1].id)) if has_more and rows else None
    return __ID__ItemPage(items=[to_out(r) for r in rows], next_cursor=next_cursor)
"""

_TOOLS = """from server.sdk import AppContext, tool

from .models import __ID__Item, to_out


# English, and a literal rather than a resource: the name and the description go to the
# model beside an English JSON schema. Anything a *user* reads is a string resource on
# the client instead. The name must start with "__APP_ID__." and be unique within this
# plugin -- server/loader.py raises at import time otherwise, not at the first chat turn.
@tool("__APP_ID__.list", "List the user's __ID__ items. limit is capped at 50.")
async def __APP_ID___list(ctx: AppContext, limit: int = 20) -> list[dict]:
    # Bounded on purpose: an unbounded list goes straight into the model's context
    # on every turn that calls this.
    capped = max(1, min(limit, 50))
    items = await ctx.repo(__ID__Item).find().sort("-created_at", "-_id").limit(capped).to_list()
    return [to_out(i).model_dump(mode="json") for i in items]


TOOLS = [__APP_ID___list]
"""

_PY_TEST = """import pytest
from httpx import ASGITransport, AsyncClient

from server.main import create_app
from server.tests.conftest import auth_headers, make_settings
from server.tests.lifespan import LifespanManager

# The plugin's own client, here rather than in server/tests: nothing under
# server/tests may load a shipping plugin, so the platform's suite stays green with
# every plugin deleted. The generic fixtures (clean_db) come from the repo-root
# conftest, which re-exports the platform's.


@pytest.fixture
async def __APP_ID___client(clean_db):
    # No apps_dir override: create_app already defaults to the repo's real apps/,
    # which is the directory these tests are about.
    app = create_app(settings=make_settings())
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(
            transport=transport,
            base_url="http://test",
            headers=auth_headers(user_id="dev-__APP_ID__"),
        ) as c:
            await c.post("/v1/store/apps/__APP_ID__/install")
            yield c


async def test___APP_ID___list_is_empty_for_a_new_user(__APP_ID___client):
    # Proves the router is mounted at /v1/apps/__APP_ID__ and that the page shape is the
    # one the Kotlin DTO deserializes.
    listed = await __APP_ID___client.get("/v1/apps/__APP_ID__/items")
    assert listed.json() == {"items": [], "next_cursor": None}


async def test___APP_ID___requires_install(__APP_ID___client):
    # The gate is the platform's, applied at mount time -- this asserts it is on,
    # not that the plugin re-implements it.
    headers = auth_headers(user_id="dev-not-installed")
    resp = await __APP_ID___client.get("/v1/apps/__APP_ID__/items", headers=headers)
    assert resp.status_code == 403


async def test___APP_ID___tools_are_registered(__APP_ID___client):
    tools = (await __APP_ID___client.get("/v1/debug/tools")).json()
    assert "__APP_ID__.list" in {t["name"] for t in tools}
"""

# Exactly Todo's build file with the namespace changed. Everything else a plugin ui
# module needs -- Compose, serialization, resourcePrefix, the Robolectric wiring, the
# ktor-client-mock test classpath -- is in superin.plugin-ui.
_BUILD_GRADLE = """plugins {
    id("superin.plugin-ui")
}

android {
    namespace = "com.superin.apps.__APP_ID__"
}
"""

_MANIFEST = """<manifest />
"""

_APP_ENTRY = """package com.superin.apps.__APP_ID__

import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppPrompt
import com.superin.platform.sdk.PlatformContext

class __ID__AppEntry : AppEntry {
    override val appId = "__APP_ID__"

    override val titleRes = R.string.__APP_ID___title

    override val iconRes = R.drawable.__APP_ID___ic_app

    override val descriptionRes = R.string.__APP_ID___store_description

    // The first hue no plugin in apps/ had when this was stamped (tools/new_app.py _free_hue):
    // AppEntryConformanceTest rejects two plugins sharing one, so re-pick if one landed since.
    override val accent = AppAccent.__HUE__

    override val abilities = listOf(
        R.string.__APP_ID___ability_list,
        R.string.__APP_ID___ability_more,
    )

    override val prompts = listOf(
        AppPrompt(R.string.__APP_ID___prompt_list, sendNow = true),
        AppPrompt(R.string.__APP_ID___prompt_more),
    )

    override val dataUse = listOf(R.string.__APP_ID___data_items)

    // One label per tool in service/tools.py; AppEntryConformanceTest checks the pair.
    override fun toolLabel(tool: String): Int? = when (tool) {
        "__APP_ID__.list" -> R.string.__APP_ID___tool_list
        else -> null
    }

    @Composable
    override fun Content(platform: PlatformContext, params: Map<String, String>) {
        // `params` are this plugin's own keys, carried uninterpreted from whatever
        // ChatCard the user tapped. Unused until this plugin emits a card that points
        // at something; read them in a LaunchedEffect(params), never on every
        // recomposition.
        // The Route, not the Screen: the Screen is a pure function of state (see
        // __ID__Screen.kt), so it is the Route that owns the ViewModel. `viewModel { }`
        // scopes it to this plugin's NavBackStackEntry, which is right for a plugin --
        // the shell's own ViewModels are Activity-scoped for a navigation reason of
        // their own, see MainActivity.openTab.
        __ID__Route(viewModel { __ID__ViewModel(__ID__Api(platform.http)) })
    }
}
"""

_API_KT = """package com.superin.apps.__APP_ID__

import com.superin.platform.sdk.PlatformHttp
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Hand-written so a freshly stamped plugin compiles before anyone has run codegen --
 * and the one thing to replace **before the first commit**.
 *
 * `tools/codegen/generate.py` writes these same two shapes into
 * `com.superin.apps.__APP_ID__.generated` from the OpenAPI schema, so leaving these here
 * means CI's codegen-drift step reports two files the author never wrote, and keeping
 * both means two `__ID__ItemOut` types in sibling packages with the explicit import
 * winning in one file only. Run codegen, import the generated pair here and in
 * `__ID__ViewModel.kt` and `__ID__Screen.kt`, then delete these two and the
 * `kotlinx.serialization` imports above that only they used: the wire format gets
 * exactly one source. README §"Thêm một app con (plugin) mới" step 1.
 */
@Serializable
data class __ID__ItemOut(
    val id: String,
    val title: String,
    @SerialName("created_at") val createdAt: String,
)

@Serializable
data class __ID__ItemPage(
    val items: List<__ID__ItemOut>,
    // Null on the last page. The comment is also what keeps ktlint from collapsing a
    // two-property signature onto one line, which for a long app id would then be the
    // line that breaks max_line_length.
    @SerialName("next_cursor") val nextCursor: String? = null,
)

// A constant rather than a literal at the one call site: ktlint puts the first line of
// an expression body beside the signature, and that line grows with the app id until it
// breaks max_line_length. Every path this plugin adds belongs here for the same reason.
private const val ITEMS_PATH = "/v1/apps/__APP_ID__/items"

// Always constructed from the PlatformHttp handed down by AppEntry.Content()'s
// PlatformContext -- never a new one. That instance owns the single per-process
// HttpClient and sets the base URL, the device id and the auth refresh;
// check_isolation.py fails a plugin that builds its own.
class __ID__Api(http: PlatformHttp) {
    private val client: HttpClient = http.client

    // No `limit`: the endpoint's own default (server/pagination.py's DEFAULT_LIMIT)
    // decides the page size, so the client has one fewer knob to disagree with it on.
    //
    // No status-code handling either: PlatformHttp's response validator turns any
    // non-2xx into an ApiException carrying the backend's parsed error code before
    // .body() would run. Let it propagate to the ViewModel, which maps the code
    // through toUserMessage().
    suspend fun list(cursor: String?): __ID__ItemPage = client.get(ITEMS_PATH) {
        url { cursor?.let { parameters.append("cursor", it) } }
    }.body()
}
"""

_VIEW_MODEL = """package com.superin.apps.__APP_ID__

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.platform.sdk.toUserMessage
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.errorShown
import com.superin.platform.sdk.ui.failing
import com.superin.platform.sdk.ui.refreshing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Everything this screen needs alongside its list travels in here, not on
 * [ScreenState]'s branches -- that is what keeps the platform's state type cheap to
 * change. Must be effectively immutable: [ScreenState.Data] is only structurally
 * compared, so a mutated-and-re-emitted list recomposes nothing.
 *
 * @param hasMore true while the server has more items than [items] holds. The cursor
 *   itself stays private to [__ID__ViewModel] -- a fetch parameter, not something the
 *   screen needs -- so this Boolean is the one bit of paging state the payload carries.
 */
data class __ID__Content(val items: List<__ID__ItemOut>, val hasMore: Boolean = false)

class __ID__ViewModel(private val api: __ID__Api) : ViewModel() {
    private val _state = MutableStateFlow<ScreenState<__ID__Content>>(ScreenState.Loading)
    val state: StateFlow<ScreenState<__ID__Content>> = _state

    // The server-issued cursor for the next page. Deliberately not part of
    // __ID__Content: refresh() and loadMore() carry it forward without a state write
    // of their own, and only the Boolean it implies goes out in the payload.
    private var cursor: String? = null

    // Named launchGuarded rather than `run` so it does not shadow Kotlin's stdlib `run`
    // scope function inside this class. Every coroutine this ViewModel starts goes
    // through it, so the two error positions below are decided in exactly one place.
    private inline fun launchGuarded(reload: Boolean = false, crossinline block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                // Rethrow before the Exception catch below: CancellationException IS an
                // Exception, and Kotlin takes the first matching clause, so reversing
                // this order would silently swallow cancellation and break structured
                // concurrency.
                throw e
            } catch (e: Exception) {
                // failing(), not a bare ScreenState.Error: a failure over a standing
                // list -- a failed mutation, or a refresh that finds nothing wrong with
                // what is already on screen -- must not blank it. Only a failure with
                // nothing loaded yet becomes Error, which is the transition failing()
                // encodes. Once this plugin raises an AppError("__APP_ID___..."), pass
                // its code -> UserMessage map to toUserMessage(): the SDK maps only the
                // platform's own vocabulary and never learns a plugin's codes.
                // `reload` marks a failed refresh, which the screen's snackbar answers with
                // Retry; a failed action keeps its own control and gets none.
                _state.update { it.failing(e.toUserMessage(), reload) }
            }
        }
    }

    /** The snackbar that showed [ScreenState.Data.error] has left; forget it. */
    fun errorShown() {
        _state.update { it.errorShown() }
    }

    /** Replaces the list with the first page. */
    fun refresh() = launchGuarded(reload = true) {
        // Only refresh, not the mutations: each of those applies a result it already has
        // and shows no indicator of its own.
        _state.update { it.refreshing() }
        val page = api.list(cursor = null)
        cursor = page.nextCursor
        _state.value = ScreenState.Data(__ID__Content(page.items, page.nextCursor != null))
    }

    /**
     * Loads the list only if there is nothing loaded yet.
     *
     * For a caller whose effect re-runs while this ViewModel does not. `__ID__AppEntry`
     * builds it with `viewModel { }`, scoping it to the `NavBackStackEntry`, which survives
     * a configuration change -- rotation, fold, split-screen resize, dark-mode toggle --
     * while the composition around it is rebuilt. Unguarded, each of those costs a request
     * and, since [refresh] sets the refreshing flag, paints a pull indicator over a list
     * nobody asked to reload.
     *
     * Here rather than as an `if` in the screen: *when* a load is needed is a fact about
     * this ViewModel's state, not a rendering decision. [ScreenState.Data] -- a list
     * standing on screen -- is the only state a reload would disturb, so it is the whole
     * predicate; see the comment in the body.
     */
    fun refreshIfUnloaded() {
        // Not `is ScreenState.Loading`: [ScreenState.Error] is "a first load that produced
        // nothing to keep" by its own KDoc, which is equally unloaded -- so treating it as
        // loaded would leave a launch that failed offline stuck on the error screen with no
        // retry beyond the user's own tap. [ScreenState.Data] is the only state a reload
        // would disturb, so it is the whole predicate.
        if (state.value !is ScreenState.Data) refresh()
    }

    fun loadMore() {
        val requestCursor = cursor ?: return
        launchGuarded {
            val page = api.list(cursor = requestCursor)
            // A refresh landed while this page was in flight and reset the cursor chain,
            // so this response belongs to a pagination sequence that no longer exists.
            // Dropping it is not a lost page: the refreshed first page is what the user
            // is looking at, and appending page three to it would leave page two missing
            // for the session.
            if (cursor != requestCursor) return@launchGuarded
            // Read fresh, after the await, not captured before launchGuarded started: a
            // mutation racing this load-more must not be clobbered by a stale snapshot.
            val current = (_state.value as? ScreenState.Data)?.value?.items.orEmpty()
            // Append rather than replace, and guard against a double-tap appending the
            // same page twice.
            val known = current.mapTo(mutableSetOf()) { it.id }
            val merged = current + page.items.filterNot { it.id in known }
            cursor = page.nextCursor
            _state.value = ScreenState.Data(__ID__Content(merged, page.nextCursor != null))
        }
    }

    // No mutation is stamped above on purpose -- this generator only knows a read path --
    // but four rules govern whichever one you add here, because getting them wrong is
    // invisible until a row silently disappears. apps/todo/ui is the worked example.
    //
    // 1. A mutation applies what its own response already told it, locally. It does not
    //    reload.
    // 2. Reloading page one is not merely costly, it is wrong: a row on a later page is
    //    absent from page one, so a merge that keeps the ids it already has keeps a
    //    deleted row forever and shows a stale value for one that changed since. Only a
    //    create prepended to the front is safe that way, and only because the server
    //    sorts newest first.
    // 3. Any affordance that starts a mutation must be gated on `state is
    //    ScreenState.Data`: a helper that applies a mutation's result has nothing to
    //    apply it to otherwise, and typically no error to surface when it silently
    //    no-ops.
    // 4. The new method reaches the UI as one more callback parameter on __ID__Screen,
    //    filled in by __ID__Route with a `vm::` reference. Never by handing the Screen --
    //    or any composable under it -- this ViewModel: the moment one does, every preview
    //    and every state-literal test of that screen needs a live ViewModel, an API and a
    //    transport to exist at all, which is what the __ID__Screen previews demonstrate
    //    is otherwise free. If the method needs a continuation (a "clear the draft after
    //    the create landed"), give it an `onSuccess: () -> Unit = {}` parameter and let
    //    the callback carry both, rather than moving the screen's own state up here.
}
"""

_SCREEN = """package com.superin.apps.__APP_ID__

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.platform.sdk.ui.AccessoryButton
import com.superin.platform.sdk.ui.IllustratedState
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.LargeTitle
import com.superin.platform.sdk.ui.MascotPose
import com.superin.platform.sdk.ui.ScreenContent
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.SuperinLoadMoreRow
import com.superin.platform.sdk.ui.SuperinMessageSnackbar
import com.superin.platform.sdk.ui.SuperinRefreshBox
import com.superin.platform.sdk.ui.SuperinScaffold
import com.superin.platform.sdk.ui.insetGroupItem
import com.superin.platform.sdk.ui.isRefreshing
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.rowMotion

/**
 * This screen's integration half: the ViewModel's state collected here, its methods
 * handed on as callbacks, so [__ID__Screen] stays a pure function of that state. Splitting
 * the two is the platform's hard rule -- never pass a ViewModel into a Screen, nor into
 * any composable under one. What it buys is at the bottom of this file: previews of the
 * real screen, from a state literal, with no API and no transport.
 */
@Composable
fun __ID__Route(vm: __ID__ViewModel) {
    // Here and not in the Screen: asking for a load is integration, and a Screen that
    // fired it could not be previewed or driven from a state literal. Keyed on Unit, so
    // it runs once per entry into this destination -- see __ID__ViewModel.refreshIfUnloaded
    // for why that still re-runs against a ViewModel which survives the composition.
    LaunchedEffect(Unit) { vm.refreshIfUnloaded() }
    __ID__Screen(
        state = vm.state.collectAsStateWithLifecycle().value,
        onRefresh = vm::refresh,
        // A placeholder, like the store description: this generator stamps a read path only.
        // Add a POST to service/api.py and a create to __ID__ViewModel (its four rules), then
        // point this at it -- or open the editor sheet that collects the new item first.
        onAdd = {},
        onLoadMore = vm::loadMore,
        onErrorShown = vm::errorShown,
    )
}

@Composable
fun __ID__Screen(
    // The whole ScreenState, not its unwrapped payload: ScreenContent below is what
    // matches on it, in one place, so no Route ever has to. The comment is also what
    // keeps ktlint's function-signature rule from collapsing these parameters onto
    // one line, which for a long app id would then break max_line_length.
    state: ScreenState<__ID__Content>,
    onRefresh: () -> Unit,
    onAdd: () -> Unit,
    onLoadMore: () -> Unit,
    onErrorShown: () -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    val data = state as? ScreenState.Data
    // The plugin frame (spec section 4): under the shell's floating chrome, the add action in the
    // bottom accessory above the tab bar. No keyboard padding here: the accessory rides the
    // keyboard by the scaffold's union rule, and a second one would float it a bar too high.
    SuperinScaffold(
        snackbarHostState = snackbar,
        accessory = {
            // Enabled once the first load lands: a create applies its result to the loaded
            // list (rule 3 in __ID__ViewModel), and until then there is none.
            AccessoryButton(
                com.superin.platform.sdk.R.drawable.superin_ic_add_circle,
                label = stringResource(R.string.__APP_ID___add),
                onClick = onAdd,
                enabled = state is ScreenState.Data,
            )
        },
    ) { padding ->
        // ScreenContent draws Loading and Error itself, inside `modifier`, and runs the slot
        // below for Data alone -- so this screen cannot render its list, or its "nothing here
        // yet" line, while the first request is still in flight. Data pads by contentPadding.
        ScreenContent(
            state,
            onRetry = onRefresh,
            modifier = Modifier.fillMaxSize().padding(padding),
            // The title stands over the first load too, so it does not pop in with the data.
            title = stringResource(R.string.__APP_ID___title),
        ) { content, _ ->
            SuperinRefreshBox(
                isRefreshing = state.isRefreshing,
                onRefresh = onRefresh,
                topInset = padding.calculateTopPadding(),
                modifier = Modifier.fillMaxSize(),
            ) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
                    // The large title is the list's first item, so it scrolls away under the
                    // chrome (spec section 2). Every row below moves with rowMotion().
                    item(key = "title") { LargeTitle(stringResource(R.string.__APP_ID___title)) }
                    if (content.items.isEmpty()) {
                        // An item, not a sibling of the list: the pull still reaches it through
                        // the list's nested scroll, and it fades into the first row when one lands.
                        item(key = "empty") {
                            Column(rowMotion().fillParentMaxHeight(), verticalArrangement = Arrangement.Center) {
                                // The mascot's empty state, as every shipped plugin's (spec section 4).
                                IllustratedState(
                                    MascotPose.Rest,
                                    title = stringResource(R.string.__APP_ID___empty),
                                    body = stringResource(R.string.__APP_ID___empty_body),
                                )
                            }
                        }
                    } else {
                        itemsIndexed(content.items, key = { _, item -> item.id }) { index, item ->
                            // One inset group: corners on its ends, a hairline above every row but the first.
                            Column(rowMotion().insetGroupItem(index, content.items.size)) {
                                if (index > 0) InsetSeparator()
                                __ID__ItemRow(item)
                            }
                        }
                        // The client half of the endpoint's cursor paging. Without it the
                        // screen would show only the first page, for good and in silence.
                        if (content.hasMore) {
                            item(key = "more") { SuperinLoadMoreRow(onLoadMore, rowMotion()) }
                        }
                    }
                }
            }
        }
    }
    // Spec section 9 Feedback: an action's outcome, or a reload that failed over standing
    // content, is a snackbar -- hosted by the scaffold above the accessory, so it never covers
    // it. Retry only for the reload: a failed action keeps its own control. A failure inside a
    // sheet, dialog or editor stays inline, with SuperinInlineError.
    SuperinMessageSnackbar(
        data?.error,
        snackbar,
        onShown = onErrorShown,
        onRetry = onRefresh.takeIf { data?.reloadFailed == true },
    )
}

@Composable
private fun __ID__ItemRow(item: __ID__ItemOut) {
    Text(
        item.title,
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.base, vertical = Spacing.md),
    )
}

// Both themes, because the palette is defined for both and a screen that only looks
// right in one is a bug nobody sees until a user switches. The whole screen rather than
// one row, which is what the Route/Screen split above buys: __ID__Screen is a pure
// function, so a state literal is the entire fixture -- no ViewModel, no API, no
// MockEngine. Add an error-over-content and an empty preview the same way, by passing a
// different literal: ScreenState.Data(__ID__Content(emptyList())), or an `error =`.
@Preview(name = "__ID__, light", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun __ID__ScreenPreviewLight() = __ID__ScreenPreview(darkTheme = false)

@Preview(name = "__ID__, dark", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun __ID__ScreenPreviewDark() = __ID__ScreenPreview(darkTheme = true)

@Composable
private fun __ID__ScreenPreview(darkTheme: Boolean) {
    val items = listOf(
        __ID__ItemOut(id = "1", title = "First item", createdAt = "2026-01-01T00:00:00Z"),
        __ID__ItemOut(id = "2", title = "Second item", createdAt = "2026-01-01T00:00:00Z"),
    )
    SuperinTheme(darkTheme = darkTheme) {
        __ID__Screen(
            state = ScreenState.Data(__ID__Content(items)),
            onRefresh = {},
            onAdd = {},
            onLoadMore = {},
            onErrorShown = {},
        )
    }
}
"""

# values/ is English and values-vi/ is Vietnamese -- settled by the overseas target
# market, not a preference. The title is the product name in both, the way an app
# store does not translate one; the description is a sentence, so it is a resource
# rather than anything the backend serves.
_STRINGS_EN = """<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="__APP_ID___title">__NAME_XML__</string>
    <string name="__APP_ID___empty">Nothing here yet</string>
    <string name="__APP_ID___empty_body">Add one below, or just tell Superin.</string>
    <!-- The bottom accessory's label: the screen's one add action. -->
    <string name="__APP_ID___add">Add item</string>
    <!-- Placeholder: this is the sentence the Store row shows. Replace it, here and
         in values-vi/, before anyone can install this plugin. -->
    <string name="__APP_ID___store_description">One line about what __NAME_XML__ does.</string>
    <!-- Placeholders, like the description above: what this app lets Superin do, two
         example requests, what it stores, and the label for each tool. -->
    <string name="__APP_ID___ability_list">Show your __NAME_XML__ items</string>
    <string name="__APP_ID___ability_more">One more thing __NAME_XML__ lets Superin do</string>
    <string name="__APP_ID___prompt_list">What is in my __NAME_XML__?</string>
    <string name="__APP_ID___prompt_more">An example request for __NAME_XML__</string>
    <string name="__APP_ID___data_items">Your __NAME_XML__ items, stored in your Superin account</string>
    <string name="__APP_ID___tool_list">Checked your __NAME_XML__</string>
</resources>
"""

_STRINGS_VI = """<?xml version="1.0" encoding="utf-8"?>
<resources>
    <!-- Translate: a plugin's name follows the app language everywhere it shows (spec R7-5); keep the
         English only for a true brand name. -->
    <string name="__APP_ID___title">__NAME_XML__</string>
    <string name="__APP_ID___empty">Chưa có gì ở đây</string>
    <string name="__APP_ID___empty_body">Thêm ở ô bên dưới, hoặc cứ nói với Superin.</string>
    <string name="__APP_ID___add">Thêm mục</string>
    <!-- Placeholder: xem values/strings.xml. -->
    <string name="__APP_ID___store_description">Một dòng mô tả __NAME_XML__.</string>
    <!-- Placeholder: xem values/strings.xml. -->
    <string name="__APP_ID___ability_list">Hiện các mục __NAME_XML__ của bạn</string>
    <string name="__APP_ID___ability_more">Một việc nữa __NAME_XML__ giúp Superin làm</string>
    <string name="__APP_ID___prompt_list">Trong __NAME_XML__ của mình có gì?</string>
    <string name="__APP_ID___prompt_more">Một câu ví dụ cho __NAME_XML__</string>
    <string name="__APP_ID___data_items">Các mục __NAME_XML__ của bạn, lưu trong tài khoản Superin</string>
    <string name="__APP_ID___tool_list">Đã xem __NAME_XML__</string>
</resources>
"""

_SERVICE_ENTRY = """com.superin.apps.__APP_ID__.__ID__AppEntry
"""

_TEST_HTTP = """package com.superin.apps.__APP_ID__

import com.superin.platform.sdk.InMemoryTokenStore
import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.generated.TokenPair
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineDispatcher

internal val JSON_HEADERS = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())

/**
 * A real [PlatformHttp] over a fake transport, shared by every test in this module.
 *
 * The seam is the transport, not the API: tests drive the real [__ID__Api] and the real
 * serialization over a Ktor MockEngine rather than an interface plus a hand-rolled fake,
 * so they cover the wire format too. `superin.plugin-ui` puts ktor-client-mock on every
 * plugin's test classpath for exactly this.
 *
 * MockEngine dispatches request handling on its own dispatcher by default (a real,
 * non-virtual one). Pinning it to the TestDispatcher the test drives keeps the whole
 * round trip on virtual time, so advanceUntilIdle() and the Compose test clock are
 * deterministic instead of racing a background thread.
 */
internal fun platformHttp(dispatcher: CoroutineDispatcher, handler: MockRequestHandler): PlatformHttp = PlatformHttp(
    baseUrl = "http://localhost",
    tokenStore = InMemoryTokenStore(TokenPair("test-access", "test-refresh")),
    engine = MockEngine(
        MockEngineConfig().apply {
            addHandler(handler)
            this.dispatcher = dispatcher
        },
    ),
)
"""

_SCREEN_TEST = """package com.superin.apps.__APP_ID__

import androidx.annotation.StringRes
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.theme.SuperinTheme
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

private const val EMPTY_PAGE = "{\\"items\\":[],\\"next_cursor\\":null}"

/**
 * The one row of the platform's behaviour table that a plugin cannot get right by
 * accident: a first load still in flight must read as a spinner, never as an empty
 * list. A screen that starts from an empty payload and asks `if (items.isEmpty())`
 * tells a user with data that they have none for as long as the request takes, and
 * for good if it fails -- which is why the platform draws Loading and Error itself
 * and runs this screen's slot only for Data.
 *
 * Plugin discovery is deliberately not tested here: :app's AppEntryConformanceTest
 * covers every bundled plugin at once, and a per-plugin copy is the duplication it
 * replaced.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
// Plain Application: this test needs Resources and nothing the real app builds in
// onCreate(), so a failure there would otherwise surface as a broken screen test.
@Config(application = android.app.Application::class)
class __ID__ScreenTest {

    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val compose = createComposeRule(dispatcher)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    // Resolved rather than hard-coded: values-vi/ translates these, and the label a
    // hermetic test asserts on must not depend on the JVM's default locale.
    private fun string(@StringRes id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    @Test
    fun `a first load in flight is a spinner, not an empty list`() {
        val hang = CompletableDeferred<Unit>()
        val http = platformHttp(dispatcher) {
            // Never answers while the assertions below run.
            hang.await()
            respond(EMPTY_PAGE, HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = __ID__ViewModel(__ID__Api(http))
        // The Route: this test is about the wiring from a real ViewModel to the screen,
        // which is exactly what the Route owns. __ID__Screen itself needs no ViewModel,
        // and is covered from state literals by its previews.
        compose.setContent { SuperinTheme { __ID__Route(vm) } }

        // Asserts the spinner rendered, not merely that the empty line did not: a
        // blank screen would pass the second assertion on its own.
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertExists()
        compose.onNodeWithText(string(R.string.__APP_ID___empty)).assertDoesNotExist()
    }

    @Test
    fun `the large title is the list's first item`() {
        // The plugin frame (spec section 4): the shell draws no title bar, so the screen names itself.
        compose.setContent {
            SuperinTheme {
                __ID__Screen(
                    state = ScreenState.Data(__ID__Content(emptyList())),
                    onRefresh = {},
                    onAdd = {},
                    onLoadMore = {},
                    onErrorShown = {},
                )
            }
        }

        compose.onNode(hasScrollToIndexAction()).onChildren().onFirst()
            .assert(hasText(string(R.string.__APP_ID___title)) and isHeading())
    }
}
"""

_TEMPLATE = {
    "app.toml": _APP_TOML,
    "service/__init__.py": _SERVICE_INIT,
    "service/models.py": _MODELS,
    "service/api.py": _API,
    "service/tools.py": _TOOLS,
    "tests/test___APP_ID__.py": _PY_TEST,
    "ui/build.gradle.kts": _BUILD_GRADLE,
    "ui/src/main/AndroidManifest.xml": _MANIFEST,
    "ui/src/main/kotlin/__ID__AppEntry.kt": _APP_ENTRY,
    "ui/src/main/kotlin/__ID__Api.kt": _API_KT,
    "ui/src/main/kotlin/__ID__ViewModel.kt": _VIEW_MODEL,
    "ui/src/main/kotlin/__ID__Screen.kt": _SCREEN,
    "ui/src/main/res/values/strings.xml": _STRINGS_EN,
    "ui/src/main/res/values-vi/strings.xml": _STRINGS_VI,
    _SERVICE_FILE: _SERVICE_ENTRY,
    "ui/src/test/kotlin/TestPlatformHttp.kt": _TEST_HTTP,
    "ui/src/test/kotlin/__ID__ScreenTest.kt": _SCREEN_TEST,
}


def _write(path: Path, text: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    # newline="\n": .gitattributes normalises *.kt/*.kts to LF, so a CRLF working tree
    # would read as dirty the moment it is checked out again.
    path.write_text(text, encoding="utf-8", newline="\n")


def _class_name(app_id: str) -> str:
    # `capitalize()` per segment, not `title()`: title() also uppercases after a
    # digit, so "my2thing" would become "My2Thing".
    return "".join(part.capitalize() for part in app_id.split("_"))


def _free_hue(apps_dir: Path) -> str:
    """The first AppAccent that no plugin under `apps_dir` declares yet."""
    taken = {
        hue
        for f in Path(apps_dir).glob("*/ui/src/main/kotlin/*.kt")
        for hue in _ACCENT.findall(f.read_text(encoding="utf-8"))
    }
    # ponytail: eight hues for eight plugins. The ninth shares Iris and AppEntryConformanceTest
    # fails it until AppAccent grows a hue -- add one there (and to _HUES) when that day comes.
    return next((hue for hue in _HUES if hue not in taken), "Iris")


def generate(apps_dir: Path, app_id: str, name: str, icon: str, premium: bool = False) -> None:
    """Write `apps_dir/app_id`, a plugin that passes every gate but codegen drift.

    That one exception is the module docstring's subject and README step 1's: switch to
    the generated DTOs before the first commit.

    Refuses an id that is not `[a-z][a-z0-9_]*`, or that is a Kotlin hard keyword: it
    becomes a Kotlin package segment, a resource prefix and a Mongo collection prefix,
    so a capital, a hyphen or `object` breaks the build a long way from here. Refuses an
    existing directory outright rather than merging into it -- a half-overwritten plugin
    is worse than no plugin.
    """
    if not _APP_ID.fullmatch(app_id):
        raise ValueError(f"app_id {app_id!r} must match [a-z][a-z0-9_]* — it becomes a package segment")
    if app_id in _KOTLIN_HARD_KEYWORDS:
        raise ValueError(f"app_id {app_id!r} is a Kotlin hard keyword — it becomes a package segment")
    app_dir = Path(apps_dir) / app_id
    if app_dir.exists():
        raise FileExistsError(f"{app_dir} already exists")

    subs = {
        "__APP_ID__": app_id,
        "__ID__": _class_name(app_id),
        # The name reaches two quoting contexts and is never interpolated raw. A name
        # legal in one is not legal in the other: `Notes & Tasks` breaks XML, and
        # `Notes "Pro"` breaks a TOML basic string. json.dumps emits the quotes as well
        # as the escapes, and TOML's basic-string escapes are JSON's, so the template
        # holds `name = __NAME_TOML__` with no quotes of its own.
        "__NAME_TOML__": json.dumps(name, ensure_ascii=False),
        "__NAME_XML__": escape(name),
        "__ICON__": icon,
        "__PREMIUM__": str(premium).lower(),
        # Read before this plugin's directory exists, so it never counts its own hue.
        "__HUE__": _free_hue(apps_dir),
    }

    def render(text: str) -> str:
        for token, value in subs.items():
            text = text.replace(token, value)
        return text

    for rel, body in _TEMPLATE.items():
        _write(app_dir / render(rel), render(body))
    for rel, source in _COPIED.items():
        _write(app_dir / render(rel), source.read_text(encoding="utf-8"))


def main() -> None:
    # Windows consoles often default to a legacy codepage that cannot encode an emoji,
    # which is what --icon is. Same guard as the lint tools use for their Vietnamese.
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--app-id", required=True, help="directory name, [a-z][a-z0-9_]*")
    parser.add_argument("--name", required=True, help="product name, e.g. Notes")
    parser.add_argument("--icon", required=True, help="one emoji, for the Store row")
    parser.add_argument("--premium", action="store_true")
    parser.add_argument("--apps-dir", type=Path, default=Path(__file__).resolve().parents[1] / "apps")
    args = parser.parse_args()

    generate(
        apps_dir=args.apps_dir,
        app_id=args.app_id,
        name=args.name,
        icon=args.icon,
        premium=args.premium,
    )
    app_dir = args.apps_dir / args.app_id
    icon_rel = f"ui/src/main/res/drawable/{args.app_id}_ic_app.xml"
    print(f"stamped {app_dir}")
    print("next: replace the placeholder store description in ui/src/main/res/values{,-vi}/strings.xml")
    print(f"next: for a real icon, add {app_dir / icon_rel}")
    print("      to PLUGIN_ICONS in tools/assets/fetch_design_assets.py and re-run it")
    # Codegen first, and said first: as stamped this plugin passes every gate except
    # drift, because the DTOs it hand-writes are two of the files codegen owns.
    print("then: uv run python tools/codegen/generate.py, then switch <Id>Api.kt,")
    print("      <Id>ViewModel.kt and <Id>Screen.kt to the generated DTOs and delete")
    print("      the hand-written pair -- otherwise the drift gate reports them")
    print("gate: uv run pytest && uv run python tools/lint/check_isolation.py")
    print("      ./gradlew ktlintCheck :app:assembleDebug testDebugUnitTest lintDebug")


if __name__ == "__main__":
    main()
