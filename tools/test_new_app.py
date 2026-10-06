import ast
import re
import tomllib
from pathlib import Path

import pytest

from tools import new_app
from tools.lint import check_composable_strings, check_isolation


def test_a_generated_app_passes_the_isolation_and_string_lints(tmp_path):
    # The template's only guard. A generated plugin that trips the repo's own lints
    # would hand every future plugin the same violation on its first commit.
    new_app.generate(apps_dir=tmp_path, app_id="notes", name="Notes", icon="📝")

    assert check_isolation.check_apps_dir(tmp_path) == []
    assert check_composable_strings.check_composable_strings(tmp_path) == []


def test_an_app_id_that_is_not_a_package_segment_is_refused(tmp_path):
    # The id becomes a Kotlin package segment, a resource prefix and a Mongo
    # collection prefix, so a hyphen, a capital or a Kotlin hard keyword is a build
    # break somewhere downstream rather than here. `package com.superin.apps.object`
    # is the worst of them: a compile error nowhere near the directory that caused it.
    for bad in ("My-Notes", "1notes", "notes-2", "", "object", "fun", "when"):
        with pytest.raises(ValueError):
            new_app.generate(apps_dir=tmp_path, app_id=bad, name="Notes", icon="📝")


def test_an_existing_app_is_never_overwritten(tmp_path):
    new_app.generate(apps_dir=tmp_path, app_id="notes", name="Notes", icon="📝")
    (tmp_path / "notes/app.toml").write_text("id = 'edited'\n", encoding="utf-8")

    with pytest.raises(FileExistsError):
        new_app.generate(apps_dir=tmp_path, app_id="notes", name="Notes", icon="📝")

    assert (tmp_path / "notes/app.toml").read_text(encoding="utf-8") == "id = 'edited'\n"


def test_a_name_that_needs_quoting_is_quoted_for_every_context(tmp_path):
    # The same name reaches TOML and XML, and what is legal in one is not legal in the
    # other. Before this was handled, `Notes "Pro"` produced an app.toml that
    # tomllib refused, so the plugin did not boot at all.
    new_app.generate(apps_dir=tmp_path, app_id="notes", name='Notes "Pro" & Co', icon="📝")

    assert tomllib.loads((tmp_path / "notes/app.toml").read_text(encoding="utf-8"))["name"] == 'Notes "Pro" & Co'
    strings = (tmp_path / "notes/ui/src/main/res/values/strings.xml").read_text(encoding="utf-8")
    assert 'Notes "Pro" &amp; Co' in strings
    # The tool description is a Python literal in a generated module, so a stray quote
    # there is a SyntaxError at import. It carries the id-derived class name for that
    # reason, not the raw name.
    ast.parse((tmp_path / "notes/service/tools.py").read_text(encoding="utf-8"))


def test_no_stamped_line_breaks_ktlints_column_limit(tmp_path):
    # The Kotlin template keeps two things multiline on purpose -- a two-property data
    # class signature and an expression body -- because ktlint collapses both when they
    # fit, and the app id is what decides whether the collapsed line still does. Nothing
    # in CI would notice a regression there, since CI never stamps a plugin. This asserts
    # the rendered proxy: no line the generator writes comes near the limit.
    #
    # It catches a signature someone collapsed by hand, and nothing else. Measured: delete
    # either `keeps ktlint from collapsing` comment and every rendered line stays short, so
    # this test stays green -- what breaks is real ktlint, which demands the collapsed form
    # the moment the comment stopping it is gone. The test below is that half.
    #
    # The id below is longer than any plausible plugin's. The template's own ceiling is a
    # class name of about twenty characters, set by <Id>AppEntry's one line that names
    # three of them.
    app_id = "a_long_plugin_id_here"
    new_app.generate(apps_dir=tmp_path, app_id=app_id, name="Long", icon="📝")

    # 120 is `max_line_length` in .editorconfig, which is what ktlintCheck enforces.
    longest = max(
        (len(line), f"{f.relative_to(tmp_path).as_posix()}:{n}")
        for f in (tmp_path / app_id).rglob("*")
        if f.suffix in {".kt", ".kts"}
        for n, line in enumerate(f.read_text(encoding="utf-8").splitlines(), 1)
    )
    assert longest[0] <= 120, longest


def _ktlint_config():
    """`max_line_length` and the two force-multiline thresholds, read from .editorconfig.

    Read rather than hard-coded: the class threshold is already tuned there (to 3, with
    the reason beside it), and a test carrying its own copy would go on asserting the old
    value the day someone retunes it.
    """
    text = (Path(__file__).resolve().parents[1] / ".editorconfig").read_text(encoding="utf-8")

    def knob(name, default):
        m = re.search(rf"^{re.escape(name)}\s*=\s*(\d+)", text, re.M)
        return int(m.group(1)) if m else default

    return (
        knob("max_line_length", 120),
        # Unset means the rule never forces multiline, so it collapses whenever it fits.
        knob("ktlint_class_signature_rule_force_multiline_when_parameter_count_greater_or_equal_than", 10**9),
        knob("ktlint_function_signature_rule_force_multiline_when_parameter_count_greater_or_equal_than", 10**9),
    )


def _wrapped_declarations(root):
    """Every generated Kotlin declaration whose parameter list is wrapped over lines.

    Yields `(path, line, kind, param_count, collapsed_length, has_comment)`. The generator
    writes one parameter per line, so counting lines counts parameters.
    """
    # A declaration whose own parameter list is still open: the line ends on `(` and holds
    # no `)` at all. The second half is what keeps an expression body from matching -- a
    # single-line `fun f(a: A): T = Builder(` ends on `(` too, and its parameters are
    # already collapsed.
    opening = re.compile(r"^\s*(?:private |internal |public )?(?:(fun)|(?:data |value )?(class))[^)]*\($")
    for f in sorted(root.rglob("*.kt")):
        lines = f.read_text(encoding="utf-8").splitlines()
        for n, line in enumerate(lines):
            m = opening.match(line)
            if not m:
                continue
            body, k = [], n + 1
            while k < len(lines) and not re.match(r"^\s*\)", lines[k]):
                body.append(lines[k])
                k += 1
            if k == len(lines):
                continue
            params = [p.strip() for p in body if not p.strip().startswith("//")]
            collapsed = line.rstrip() + " ".join(params).rstrip(",") + lines[k].strip()
            yield (
                f.relative_to(root).as_posix(),
                n + 1,
                "fun" if m.group(1) else "class",
                len(params),
                len(collapsed),
                len(params) != len(body),
            )


def test_no_wrapped_signature_relies_on_ktlint_declining_to_collapse_it(tmp_path):
    # The gap the column test above cannot see, and it has bitten once. ktlint's
    # `function-signature` and `class-signature` rules rewrite a wrapped parameter list
    # onto one line whenever the result fits `max_line_length` and the parameter count is
    # below that rule's force-multiline threshold. They decline only when a comment sits
    # inside the list -- which is why two of the template's declarations carry one.
    #
    # Deleting such a comment leaves every rendered line short, so the column test above
    # stays green and so does the rest of this file. Measured: with `__ID__Screen`'s
    # comment removed, `pytest tools/test_new_app.py` was 5 passed, while a stamped plugin
    # failed `ktlintCheck` with four findings demanding the collapsed form. CI never stamps
    # a plugin, so this is that check in the one form a test without Gradle can take.
    #
    # A one-character id is the demanding case: it makes every collapsed line as short as
    # it can be, so anything that *can* collapse does. The column test covers the long-id
    # end, where the danger is the opposite one.
    max_line, class_threshold, fun_threshold = _ktlint_config()
    new_app.generate(apps_dir=tmp_path, app_id="n", name="N", icon="📝")

    collapsible = [
        (path, line, kind, count, length)
        for path, line, kind, count, length, has_comment in _wrapped_declarations(tmp_path)
        if not has_comment and length <= max_line and count < (class_threshold if kind == "class" else fun_threshold)
    ]
    assert collapsible == [], collapsible


def test_a_generated_app_describes_itself(tmp_path):
    # AppEntryConformanceTest refuses a bundled app without abilities, prompts, a
    # data-use line and a label for each tool; a fresh scaffold must already pass it.
    new_app.generate(apps_dir=tmp_path, app_id="pantry", name="Pantry", icon="🥫")
    entry = (tmp_path / "pantry/ui/src/main/kotlin/PantryAppEntry.kt").read_text(encoding="utf-8")
    for member in (
        "override val accent",
        "override val abilities",
        "override val prompts",
        "override val dataUse",
        "override fun toolLabel",
    ):
        assert member in entry, member
    assert '"pantry.list" -> R.string.pantry_tool_list' in entry
    for locale in ("values", "values-vi"):
        strings = (tmp_path / f"pantry/ui/src/main/res/{locale}/strings.xml").read_text(encoding="utf-8")
        for name in (
            "pantry_ability_list",
            "pantry_ability_more",
            "pantry_prompt_list",
            "pantry_prompt_more",
            "pantry_data_items",
            "pantry_tool_list",
        ):
            assert f'name="{name}"' in strings, (locale, name)


def test_a_generated_app_reports_feedback_through_a_snackbar(tmp_path):
    # Spec section 9 Feedback: an action's outcome is a snackbar the ViewModel clears once shown.
    new_app.generate(apps_dir=tmp_path, app_id="pantry", name="Pantry", icon="🥫")
    kotlin = tmp_path / "pantry/ui/src/main/kotlin"
    assert "SuperinMessageSnackbar(" in (kotlin / "PantryScreen.kt").read_text(encoding="utf-8")
    assert "fun errorShown()" in (kotlin / "PantryViewModel.kt").read_text(encoding="utf-8")


def test_a_generated_screen_is_in_the_plugin_frame(tmp_path):
    # Spec §4 (F4): the plugin contract moves with the code. A stamped plugin starts under the
    # floating chrome -- the scaffold, the large title as the list's first item, its add action
    # in the bottom accessory -- not in the layout every shipped plugin left behind in F4.
    new_app.generate(apps_dir=tmp_path, app_id="pantry", name="Pantry", icon="🥫")
    ui = tmp_path / "pantry/ui/src"
    screen = (ui / "main/kotlin/PantryScreen.kt").read_text(encoding="utf-8")

    for piece in (
        "SuperinScaffold(",
        "SuperinRefreshBox(",
        "LargeTitle(stringResource(R.string.pantry_title))",
        "AccessoryButton(",
        "rowMotion()",
        "insetGroupItem(",
    ):
        assert piece in screen, piece
    # A FAB, a second snackbar host or the accessory padded by the keyboard twice are each what
    # F4 removed from the seven plugins; a stamp that brought one back would undo it per plugin.
    for gone in ("FloatingActionButton", "imePadding", "SnackbarHost("):
        assert gone not in screen, gone
    # The title is the list's first item: nothing in the LazyColumn is declared before it.
    assert screen.index("LazyColumn(") < screen.index('item(key = "title")') < screen.index('item(key = "empty")')
    test = (ui / "test/kotlin/PantryScreenTest.kt").read_text(encoding="utf-8")
    assert "the large title is the list's first item" in test
    for locale in ("values", "values-vi"):
        strings = (ui / f"main/res/{locale}/strings.xml").read_text(encoding="utf-8")
        assert 'name="pantry_add"' in strings, locale
    # F5: the title stands over the first load (carry 1), and the empty state is the mascot's, as in
    # every shipped plugin (carry 14).
    assert "title = stringResource(R.string.pantry_title)" in screen
    assert "IllustratedState(" in screen and "MascotPose.Rest" in screen
    assert "SuperinEmpty" not in screen
    for locale in ("values", "values-vi"):
        strings = (ui / f"main/res/{locale}/strings.xml").read_text(encoding="utf-8")
        assert 'name="pantry_empty_body"' in strings, locale
    vi = (ui / "main/res/values-vi/strings.xml").read_text(encoding="utf-8")
    before_title = vi.split('name="pantry_title"')[0].rsplit("<string", 1)[0]
    assert "Translate" in before_title, "the VI title says to translate it"


def test_a_generated_app_takes_the_first_hue_no_plugin_has(tmp_path):
    # AppEntryConformanceTest rejects two plugins sharing a hue, so the stamp picks a free one.
    # Both declaration forms count: the entry's own `override val accent`, and the
    # `<ID>_ACCENT` constant that the shipped plugins share with their chat cards.
    kotlin = tmp_path / "todo/ui/src/main/kotlin"
    kotlin.mkdir(parents=True)
    (kotlin / "TodoAppEntry.kt").write_text("internal val TODO_ACCENT = AppAccent.Iris\n", encoding="utf-8")

    new_app.generate(apps_dir=tmp_path, app_id="pantry", name="Pantry", icon="🥫")

    entry = (tmp_path / "pantry/ui/src/main/kotlin/PantryAppEntry.kt").read_text(encoding="utf-8")
    assert "override val accent = AppAccent.Teal" in entry
    # The stamped form is read back too, so the plugin after this one skips Teal as well.
    assert new_app._free_hue(tmp_path) == "Green"


def test_with_every_hue_taken_the_stamp_falls_back_to_iris(tmp_path):
    for hue in new_app._HUES:
        kotlin = tmp_path / hue.lower() / "ui/src/main/kotlin"
        kotlin.mkdir(parents=True)
        (kotlin / "Entry.kt").write_text(f"    override val accent = AppAccent.{hue}\n", encoding="utf-8")

    assert new_app._free_hue(tmp_path) == "Iris"


def test_the_hue_list_is_app_accents_own_order():
    # _HUES copies the Kotlin enum; this is what notices the enum gaining a hue.
    sdk = Path(__file__).resolve().parents[1] / "platform/android/sdk/src/main/kotlin/com/superin/platform/sdk"
    entries = re.search(r"enum class AppAccent \{([^}]*)\}", (sdk / "AppEntry.kt").read_text(encoding="utf-8"))
    assert tuple(e.strip() for e in entries.group(1).split(",")) == new_app._HUES
