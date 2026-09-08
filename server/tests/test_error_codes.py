"""The error-code vocabulary is one list, and both ends of the wire agree on it.

Found by hand once: the server raised `premium_required`, `invalid_token` and
five other codes the Kotlin SDK had never heard of (a paywall rendered as
"Server error (403)"), while the SDK still mapped `missing_device_id`, which
nothing raised, and `task_not_found`, which is Todo's and not the platform's.
Each of those is a one-line drift no reviewer sees. These tests read the code
on both sides so it cannot happen quietly again.
"""

import ast
import re
from pathlib import Path

from server.errors import _STATUS_CODES, PLATFORM_ERROR_CODES

REPO = Path(__file__).resolve().parents[2]
SERVER = REPO / "server"
ERROR_MESSAGES_KT = REPO / "platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ErrorMessages.kt"
PLATFORM_HTTP_KT = REPO / "platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/PlatformHttp.kt"
CHAT_VIEW_MODEL_KT = REPO / "app/src/main/kotlin/com/superin/app/chat/ChatViewModel.kt"


def _string_arg(call: ast.Call, index: int) -> str | None:
    if len(call.args) > index and isinstance(call.args[index], ast.Constant):
        value = call.args[index].value
        return value if isinstance(value, str) else None
    return None


def _call_name(call: ast.Call) -> str:
    """`AppError`, `ChatEvent.error`, `_STATUS_CODES.get` -- one dotted level, so a
    bare `.error(...)` on a logger is not mistaken for a ChatEvent."""
    func = call.func
    if isinstance(func, ast.Name):
        return func.id
    if isinstance(func, ast.Attribute) and isinstance(func.value, ast.Name):
        return f"{func.value.id}.{func.attr}"
    return ""


def _server_calls(name: str, arg_index: int) -> set[str]:
    """String literal at `arg_index` of every `name(...)` call under server/, tests excluded."""
    found: set[str] = set()
    for py in SERVER.rglob("*.py"):
        if "tests" in py.parts:
            continue
        for node in ast.walk(ast.parse(py.read_text(encoding="utf-8"))):
            if isinstance(node, ast.Call) and _call_name(node) == name:
                code = _string_arg(node, arg_index)
                if code is not None:
                    found.add(code)
    return found


def _kotlin_when_codes(source: str, subject: str) -> set[str]:
    """Every string literal inside the `when (<subject>) { ... else ->` block."""
    match = re.search(rf"when \({re.escape(subject)}\) \{{(.*?)\n\s*else ->", source, re.S)
    assert match, f"no `when ({subject})` block with an else arm"
    # Comments stripped first: these blocks are heavily commented, and a comment
    # quoting one lowercase word ("installed") would otherwise register as a code
    # the client maps -- failing this test with a message blaming the wrong file.
    body = re.sub(r"//[^\n]*", "", match.group(1))
    return set(re.findall(r'"([a-z0-9_]+)"', body))


def _stream_codes_emitted() -> set[str]:
    """Every `error_code` a chat stream can carry (server/agent/loop.py)."""
    loop = (SERVER / "agent/loop.py").read_text(encoding="utf-8")
    return _server_calls("ChatEvent.error", 0) | set(re.findall(r'error_code = "([a-z0-9_]+)"', loop))


# Stream codes the client renders through chatErrorMessage's fallback on purpose,
# because there is nothing more specific worth saying. Listed here rather than as a
# `when` arm identical to `else`, which would be dead code in the client; what the
# test still guarantees is that a NEW code cannot join them silently.
GENERICALLY_RENDERED_STREAM_CODES = frozenset({"internal_error"})


def test_platform_vocabulary_is_exactly_what_the_server_can_emit():
    # AppError's first argument, plus the codes register_exception_handlers
    # passes to _response for failures that never went through AppError, plus
    # the framework-status table and its default.
    emitted = (
        _server_calls("AppError", 0)
        | _server_calls("_response", 2)
        | _server_calls("_STATUS_CODES.get", 1)
        | set(_STATUS_CODES.values())
    )
    assert emitted == PLATFORM_ERROR_CODES, (
        f"raised but not listed: {sorted(emitted - PLATFORM_ERROR_CODES)}; "
        f"listed but nothing raises it: {sorted(PLATFORM_ERROR_CODES - emitted)}"
    )


def test_platform_codes_carry_no_plugin_prefix():
    # A plugin's codes start with its id; the platform's must not look like one.
    # glob, not iterdir: server/tests must stay green with apps/ deleted
    # entirely, and iterdir raises FileNotFoundError there rather than yielding
    # nothing. With no plugins the assertion is vacuously true, which is the
    # right answer -- there is no plugin prefix to collide with.
    app_ids = {p.parent.name for p in REPO.glob("apps/*/app.toml")}
    leaked = {c for c in PLATFORM_ERROR_CODES if any(c.startswith(f"{a}_") for a in app_ids)}
    assert not leaked, f"plugin codes in the platform vocabulary: {sorted(leaked)}"


def test_kotlin_sdk_maps_the_platform_vocabulary_and_nothing_else():
    mapped = _kotlin_when_codes(ERROR_MESSAGES_KT.read_text(encoding="utf-8"), "error.code")
    assert mapped == PLATFORM_ERROR_CODES, (
        f"SDK maps codes the platform never emits: {sorted(mapped - PLATFORM_ERROR_CODES)}; "
        f"platform codes the SDK shows as a bare status: {sorted(PLATFORM_ERROR_CODES - mapped)}"
    )


def test_the_sdk_reconciles_on_codes_the_platform_actually_emits():
    # PlatformHttp turns these two into a reload of the host's catalogue, so a rename here
    # does not show up as a wrong message -- it shows up as reconciliation that silently
    # stops happening. The `when` in ErrorMessages.kt cannot share the set (it maps each
    # code to a different message), which leaves this the only copy, and this the only pin.
    source = PLATFORM_HTTP_KT.read_text(encoding="utf-8")
    match = re.search(r"ENTITLEMENT_CODES\s*=\s*setOf\(([^)]*)\)", source)
    assert match, "ENTITLEMENT_CODES not found in PlatformHttp.kt"
    codes = set(re.findall(r'"([^"]+)"', match.group(1)))
    assert codes, "ENTITLEMENT_CODES parsed as empty"
    unknown = codes - PLATFORM_ERROR_CODES
    assert not unknown, f"SDK reconciles on codes the platform never emits: {sorted(unknown)}"
    # Both entitlement refusals in server/entitlements.py, and nothing else: a third code
    # added there without a decision here would leave the client showing a message and not
    # re-reading the entitlement the server just contradicted.
    entitlement = {"app_not_installed", "premium_required"}
    assert codes == entitlement, f"expected {sorted(entitlement)}, got {sorted(codes)}"


def test_chat_stream_error_codes_agree_across_the_wire():
    # The SSE stream has its own flat `error_code` (server/agent/protocol.py),
    # rendered by ChatViewModel rather than the SDK: same drift, second surface.
    emitted = _stream_codes_emitted()
    mapped = _kotlin_when_codes(CHAT_VIEW_MODEL_KT.read_text(encoding="utf-8"), "code")
    expected = emitted - GENERICALLY_RENDERED_STREAM_CODES
    assert mapped == expected, (
        f"client maps stream codes the loop never emits: {sorted(mapped - emitted)}; "
        f"stream codes the client shows generically: {sorted(expected - mapped)}"
    )


def test_generically_rendered_stream_codes_are_all_really_emitted():
    # An allow-list that outlives the code it excuses is how a gate rots: it would
    # quietly stop covering a code the loop no longer emits under that name.
    emitted = _stream_codes_emitted()
    assert GENERICALLY_RENDERED_STREAM_CODES.issubset(emitted), (
        f"excused but never emitted: {sorted(GENERICALLY_RENDERED_STREAM_CODES - emitted)}"
    )
