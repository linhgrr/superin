from pathlib import Path

import pytest

from tools.codegen.web import _THEME, android_text, build_tables, icon_table, read_strings, theme_css


def test_android_text_collapses_whitespace_and_unescapes():
    assert android_text("  Hello\n   world  ") == "Hello world"
    assert android_text('It\\\'s \\"fine\\"') == 'It\'s "fine"'
    assert android_text("a\\nb") == "a\nb"


def test_android_text_keeps_quoted_whitespace():
    assert android_text('"  two  spaces "') == "  two  spaces "


def _res(tmp: Path, rel: str, body: str) -> None:
    p = tmp / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(f'<?xml version="1.0" encoding="utf-8"?>\n<resources>{body}</resources>', encoding="utf-8")


def test_read_strings_reads_strings_and_plurals(tmp_path):
    _res(
        tmp_path,
        "values/strings.xml",
        '<string name="a">Tom &amp; Jerry</string>'
        '<plurals name="n"><item quantity="one">%d app</item><item quantity="other">%d apps</item></plurals>',
    )
    strings, plurals = read_strings(tmp_path / "values/strings.xml")
    assert strings == {"a": "Tom & Jerry"}
    assert plurals == {"n": {"one": "%d app", "other": "%d apps"}}


def test_build_tables_merges_modules_and_rejects_duplicates(tmp_path):
    _res(tmp_path, "platform/android/sdk/src/main/res/values/strings.xml", '<string name="superin_x">X</string>')
    _res(tmp_path, "platform/android/sdk/src/main/res/values-vi/strings.xml", '<string name="superin_x">Ích</string>')
    _res(tmp_path, "app/src/main/res/values/strings.xml", '<string name="chat_y">Y</string>')
    _res(tmp_path, "apps/todo/ui/src/main/res/values/strings.xml", '<string name="todo_z">Z</string>')
    tables = build_tables(tmp_path)
    assert tables["en"]["strings"] == {"superin_x": "X", "chat_y": "Y", "todo_z": "Z"}
    assert tables["vi"]["strings"] == {"superin_x": "Ích"}

    _res(tmp_path, "apps/notes/ui/src/main/res/values/strings.xml", '<string name="chat_y">again</string>')
    with pytest.raises(ValueError, match="chat_y"):
        build_tables(tmp_path)


def test_icon_table_reads_path_and_mirror(tmp_path):
    xml = tmp_path / "platform/android/sdk/src/main/res/drawable/superin_ic_send.xml"
    xml.parent.mkdir(parents=True)
    xml.write_text(
        '<vector xmlns:android="http://schemas.android.com/apk/res/android" '
        'android:viewportWidth="960" android:viewportHeight="960" android:autoMirrored="true">'
        '<group android:translateY="960"><path android:pathData="M1 2Z"/></group></vector>',
        encoding="utf-8",
    )
    assert icon_table(tmp_path) == {"superin_ic_send": {"d": "M1 2Z", "mirror": True}}


def test_real_repo_tables_build():
    repo = Path(__file__).resolve().parents[2]
    tables = build_tables(repo)
    assert "superin_error_network" in tables["en"]["strings"]
    assert "superin_error_network" in tables["vi"]["strings"]


def _icon(tmp: Path, inner: str) -> None:
    xml = tmp / "platform/android/sdk/src/main/res/drawable/superin_ic_bad.xml"
    xml.parent.mkdir(parents=True, exist_ok=True)
    xml.write_text(
        '<vector xmlns:android="http://schemas.android.com/apk/res/android" '
        f'android:viewportWidth="960" android:viewportHeight="960">{inner}</vector>',
        encoding="utf-8",
    )


def test_icon_table_rejects_two_paths(tmp_path):
    _icon(
        tmp_path,
        '<group android:translateY="960"><path android:pathData="M1Z"/><path android:pathData="M2Z"/></group>',
    )
    with pytest.raises(ValueError, match="superin_ic_bad"):
        icon_table(tmp_path)


def test_icon_table_rejects_other_translate(tmp_path):
    _icon(tmp_path, '<group android:translateY="24"><path android:pathData="M1Z"/></group>')
    with pytest.raises(ValueError, match="superin_ic_bad"):
        icon_table(tmp_path)


def test_theme_css_reads_the_android_theme():
    css = theme_css(Path(__file__).resolve().parents[2])
    light, dark = css.split(':root[data-theme="dark"]')[0], css.split(':root[data-theme="dark"]')[1]
    assert "--c-tint-soft: #3150f51a;" in light and "--c-grouped: #f4f5fa;" in light
    assert "--c-tint-soft: #7c8dff29;" in dark and "--c-grouped: #000000;" in dark
    assert "--color-grouped: var(--c-grouped);" in css and "--color-accent-teal: #0d9488;" in css
    assert "--text-label-small--letter-spacing: 0em; --text-label-small--font-weight: 600;" in css


def test_theme_css_fails_on_a_field_it_cannot_read(tmp_path):
    repo = Path(__file__).resolve().parents[2]
    theme = tmp_path / _THEME
    theme.mkdir(parents=True)
    (theme / "Type.kt").write_text((repo / _THEME / "Type.kt").read_text(encoding="utf-8"), encoding="utf-8")
    color = (
        (repo / _THEME / "Color.kt")
        .read_text(encoding="utf-8")
        .replace("card = Color(0xFF1C1C1F),", "card = Color.Transparent,")
    )
    (theme / "Color.kt").write_text(color, encoding="utf-8")
    with pytest.raises(ValueError, match="DarkSuperinColors"):
        theme_css(tmp_path)
