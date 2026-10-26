"""The id contract's SDK half (tool contract v2 spec §1.1, §7 Platform)."""

import pytest

from server.sdk import HINTS, NEWEST_CANDIDATES, exists, fold, not_found, same_name

ENTITIES = {
    "category",
    "account",
    "fund",
    "loan",
    "habit",
    "expense",
    "income",
    "item",
    "task",
    "entry",
    "note",
    "reminder",
    "app",
}


def test_fold_folds_vietnamese_marks_the_d_stroke_case_and_spacing_and_only_those():
    assert fold("  Đọc   SÁCH ") == "doc sach"
    assert fold("Cà Phê") == fold("ca phe") == "ca phe"
    assert fold("Quỹ\tkhẩn  cấp\n") == "quy khan cap"
    # Nothing else: digits, punctuation and the words themselves stay, so an abbreviation is not its name.
    assert fold("Tết 2026!") == "tet 2026!"
    assert fold("VCB") != fold("Vietcombank")


def test_not_found_lists_every_candidate_for_a_small_entity():
    rows = [{"id": f"{n:024x}", "name": f"Fund {n}", "currency": "VND"} for n in range(25)]
    expected = {"error": "not_found", "entity": "fund", "candidates": rows, "hint": HINTS["fund"]}
    assert not_found("fund", rows) == expected


def test_not_found_gives_a_large_entity_its_newest_rows_and_a_total_only_when_more_exist():
    rows = [{"id": f"{n:024x}", "name": f"Expense {n}"} for n in range(NEWEST_CANDIDATES)]
    assert NEWEST_CANDIDATES == 20
    out = not_found("expense", rows, total=57)
    assert list(out) == ["error", "entity", "candidates", "hint", "total"] and out["total"] == 57
    assert "total" not in not_found("expense", rows, total=20)
    assert "total" not in not_found("expense", rows)


def test_every_entity_has_one_fixed_ascii_hint_and_a_call_may_override_it():
    assert set(HINTS) == ENTITIES
    assert all(hint.isascii() for hint in HINTS.values())
    assert "call again with its key" in HINTS["category"] and "expenses.category_create" in HINTS["category"]
    assert HINTS["fund"].startswith("No fund has that id.") and "habits.create" in HINTS["habit"]
    assert not_found("task", [], hint="Nothing matches q.")["hint"] == "Nothing matches q."
    assert HINTS["income"].startswith("No income has that id.")
    with pytest.raises(ValueError, match="invoice"):
        not_found("invoice", [])


def test_exists_carries_the_rows_id_and_its_extras():
    row = {"id": "a" * 24, "name": "Tết", "currency": "VND", "target": "10000000"}
    out = exists("fund", row)
    assert list(out) == ["error", "entity", "id", "name", "currency", "target", "hint"]
    assert (out["error"], out["entity"], out["id"], out["target"]) == ("exists", "fund", "a" * 24, "10000000")
    assert out["hint"].isascii()
    assert exists("fund", row, hint="Ask first.")["hint"] == "Ask first."


def test_same_name_never_merges_two_marked_words_and_finds_a_bare_name_s_marked_twin():
    # Marks tell Vietnamese words apart: Bò (beef) is not Bơ (butter).
    assert not same_name("Bò", "Bơ") and not same_name("Cá", "Cà") and not same_name("Dưa", "Dừa")
    # A name typed with no marks at all still finds its marked twin.
    assert same_name("dau phu", "Đậu phụ") and same_name("ca", "Cá")
    assert same_name("Đậu Phụ ", "đậu phụ") and same_name("Đậu  phụ", "đậu phụ")
    # The d-stroke is a mark: "Đường" is not "Dương", but the bare "duong" finds either.
    assert not same_name("Đường", "Dương") and same_name("duong", "Dương")


def test_an_app_miss_has_its_own_hint():
    out = not_found("app", [{"id": "habits", "name": "Habits", "premium": False}])
    assert out["entity"] == "app"
    assert out["hint"].startswith("No app has that id.")
    assert out["hint"].isascii()
