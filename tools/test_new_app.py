import ast
import tomllib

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
    # the rendered proxy: no line the generator writes comes near the limit. It cannot
    # see the two `keeps ktlint from collapsing` comments go missing on its own -- what it
    # catches is the long line that such a deletion, or any other rewrite, leaves behind.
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
