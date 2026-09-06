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
ERROR_MESSAGES_KT = (
    REPO / "platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ErrorMessages.kt"
)
CHAT_VIEW_MODEL_KT = REPO / "app/src/main/kotlin/com/superin/app/ChatViewModel.kt"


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
    return set(re.findall(r'"([a-z0-9_]+)"', match.group(1)))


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
    # glob, not iterdir: server/tests must stay green with apps/ deleted entirely
    # (spec §3), and iterdir raises FileNotFoundError there rather than yielding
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


def test_chat_stream_error_codes_agree_across_the_wire():
    # The SSE stream has its own flat `error_code` (server/agent/protocol.py),
    # rendered by ChatViewModel rather than the SDK: same drift, second surface.
    loop = (SERVER / "agent/loop.py").read_text(encoding="utf-8")
    emitted = _server_calls("ChatEvent.error", 0) | set(re.findall(r'error_code = "([a-z0-9_]+)"', loop))
    mapped = _kotlin_when_codes(CHAT_VIEW_MODEL_KT.read_text(encoding="utf-8"), "code")
    assert mapped == emitted, (
        f"client maps stream codes the loop never emits: {sorted(mapped - emitted)}; "
        f"stream codes the client shows generically: {sorted(emitted - mapped)}"
    )
