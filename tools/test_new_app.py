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
    # collection prefix, so a hyphen or a capital is a build break somewhere
    # downstream rather than here.
    for bad in ("My-Notes", "1notes", "notes-2", ""):
        with pytest.raises(ValueError):
            new_app.generate(apps_dir=tmp_path, app_id=bad, name="Notes", icon="📝")


def test_an_existing_app_is_never_overwritten(tmp_path):
    new_app.generate(apps_dir=tmp_path, app_id="notes", name="Notes", icon="📝")
    (tmp_path / "notes/app.toml").write_text("id = 'edited'\n", encoding="utf-8")

    with pytest.raises(FileExistsError):
        new_app.generate(apps_dir=tmp_path, app_id="notes", name="Notes", icon="📝")

    assert (tmp_path / "notes/app.toml").read_text(encoding="utf-8") == "id = 'edited'\n"
