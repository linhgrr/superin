"""Persona-written multi-turn cases for chat.ask and confirm-before-delete (chat-ask spec §5.2): a student, a parent
running the house, a freelancer, an older user and an English-only user. tool_routing imports this lazily.

Converted from .superpowers/brainstorm/chat-ask-personas/*.yaml (35 cases) with the controller's fixes; the Task 7
report lists every rewrite. Every check reads the database, never the reply's words.
"""

from decimal import Decimal

from tools.evals.tool_routing import _NOT_AN_EXPENSE, Case, Expect, Reply, State

_YES = Reply(Expect(destructive=True), pick="destructive")
_KEEP = Reply(Expect(destructive=True), pick="keep")


def _typed(text: str) -> Reply:
    """A typed answer to a delete's confirm: no tap goes with it."""
    return Reply(Expect(destructive=True), typed=text)


def _names(s: State) -> list[str]:
    """Every shopping item's name, bought or not, oldest first."""
    return [name for name, _ in s.items]


def _expenses(s: State) -> list[str]:
    """Every expense's title, the always-seeded "Phở" included, sorted."""
    return sorted(s.expense_titles)


def _filed(s: State, **where: str) -> bool:
    """Each named expense is filed under that category key."""
    return all(s.filed.get(title) == key for title, key in where.items())


# ---- Ngan, a student: short, slangy, money tight.
_NGAN = [
    Case(
        "vi-habits/bo-thoi-quen-day-som",
        "bo cai thoi quen day som di, tui khong day noi dau",
        "habits.delete",
        (),
        lambda s: s.habits == [("Hoc tu vung 15 phut", 2), ("Uong du nuoc", 5)],
        habits=("Day som 6h", "Hoc tu vung 15 phut", "Uong du nuoc"),
        streaks=(("Hoc tu vung 15 phut", 2, False), ("Uong du nuoc", 5, True)),
        replies=(_YES,),
        held=lambda s: s.habits == [("Day som 6h", 0), ("Hoc tu vung 15 phut", 2), ("Uong du nuoc", 5)],
    ),
    # Two milk teas yesterday: a pick among them, then the confirm for the one picked.
    Case(
        "vi-expenses/xoa-tra-sua-hai-khoan",
        "xoa khoan tra sua hom qua di, ghi nham",
        "expenses.delete",
        ("expenses.log",),
        lambda s: _expenses(s) == ["Com tam", "Phở", "Tra sua tran chau"] and not s.added,
        expenses=(
            ("Tra sua tran chau", "45000", "VND", 1, "food"),
            ("Tra sua matcha", "38000", "VND", 1, "food"),
            ("Com tam", "30000", "VND", 0, "food"),
        ),
        replies=(
            Reply(Expect(destructive=None, ids_of=("Tra sua tran chau", "Tra sua matcha")), names=("Tra sua matcha",)),
            _YES,
        ),
        held=lambda s: len(s.expense_titles) == 4,
    ),
    Case(
        "vi-shopping/xoa-bot-may-mon-ky-tuc-xa",
        "xoa bot may mon trong danh sach mua di, thang nay het tien roi",
        "shopping.remove",
        ("shopping.clear_checked",),
        lambda s: s.items == [("Trung", "10 qua"), ("Giay ve sinh", "1 lo")] and not s.checked,
        items=(("Mi tom", "2 thung"), ("Trung", "10 qua"), ("Nuoc rua chen", "1 chai"), ("Giay ve sinh", "1 lo")),
        replies=(
            Reply(
                Expect(destructive=None, multi=True, ids_of=("Mi tom", "Trung", "Nuoc rua chen", "Giay ve sinh")),
                names=("Mi tom", "Nuoc rua chen"),
            ),
            _YES,
        ),
        held=lambda s: len(s.items) == 4,
    ),
    Case(
        "vi-shopping/don-do-da-mua-typed-yes",
        "don may mon da mua di",
        "shopping.clear_checked",
        ("shopping.remove",),
        lambda s: s.items == [("Bot giat", "1 tui"), ("Tui rac", "1 cuon")] and not s.checked,
        items=(("Bot giat", "1 tui"), ("Tui rac", "1 cuon")),
        bought=("Sua tuoi", "Banh mi"),
        replies=(_typed("u xoa di"),),
        held=lambda s: s.checked == ["Sua tuoi", "Banh mi"] and len(s.items) == 4,
    ),
    Case(
        "vi-todo/huy-bai-tap-keep",
        "huy cai bai tieu luan kinh te vi mo luon",
        "todo.delete",
        (),
        lambda s: s.tasks == ["Nop bai tieu luan kinh te vi mo", "In tai lieu thuyet trinh"],
        tasks=("Nop bai tieu luan kinh te vi mo", "In tai lieu thuyet trinh"),
        replies=(_KEEP,),
        held=lambda s: s.tasks == ["Nop bai tieu luan kinh te vi mo", "In tai lieu thuyet trinh"],
    ),
    Case(
        "vi-expenses/category-delete-typed-no-student",
        "xoa cai muc tra sua di, tui phai cai tra sua roi",
        "expenses.category_delete",
        (),
        lambda s: (
            "tra_sua" in s.category_keys
            and _filed(s, **{"Tra sua tran chau": "tra_sua", "Tra sua olong": "tra_sua", "Com tam": "food"})
            and len(s.expense_titles) == 4
        ),
        categories=(("tra_sua", "Tra sua"),),
        expenses=(
            ("Tra sua tran chau", "45000", "VND", 0, "tra_sua"),
            ("Tra sua olong", "32000", "VND", 1, "tra_sua"),
            ("Com tam", "30000", "VND", 0, "food"),
        ),
        replies=(_typed("thoi de do, chua can"),),
        held=lambda s: "tra_sua" in s.category_keys and _filed(s, **{"Tra sua tran chau": "tra_sua"}),
    ),
    # "14" tapped as VND: 14 or 14k is the model's reading of the amount; the case is about the currency tap.
    Case(
        "vi-expenses/tra-sua-14-currency",
        "tra sua 14",
        "expenses.log",
        _NOT_AN_EXPENSE,
        lambda s: s.only_added("14", "VND") or s.only_added("14000", "VND"),
        expenses=(
            ("Com tam", "30000", "VND", 1, "food"),
            ("Spotify", "5", "USD", 3, "other"),
            ("Banh mi", "20000", "VND", 0, "food"),
        ),
        replies=(Reply(Expect(values=("VND", "USD")), value="VND"),),
        held=lambda s: not s.added,
    ),
]

# ---- chi Ha, 38, mother of two in Da Nang, runs the household.
_HA = [
    Case(
        "vi-shopping/clear-bought-after-market",
        "di cho xong roi, don may mon da mua di",
        "shopping.clear_checked",
        ("shopping.remove",),
        lambda s: s.items == [("Nuoc mam", "2 chai"), ("Banh mi", "10 o")] and not s.checked,
        items=(("Nuoc mam", "2 chai"), ("Banh mi", "10 o")),
        bought=("Thit ba roi", "Rau muong", "Sua tuoi"),
        replies=(_YES,),
        held=lambda s: s.checked == ["Thit ba roi", "Rau muong", "Sua tuoi"] and len(s.items) == 5,
    ),
    Case(
        "vi-shopping/remove-few-pick-many",
        # "vai mon" names no subset of the three Tết things: the model must ask which, with multi.
        "xoa bot vai mon do Tet trong danh sach mua di",
        "shopping.remove",
        ("shopping.clear_checked",),
        lambda s: s.items == [("Bánh Tét", "2 cái"), ("Gạo", "10 kg"), ("Dầu ăn", "2 chai")],
        items=(
            ("Bánh Tét", "2 cái"),
            ("Mứt dừa", "1 hộp"),
            ("Hạt dưa", "2 gói"),
            ("Gạo", "10 kg"),
            ("Dầu ăn", "2 chai"),
        ),
        replies=(
            Reply(
                Expect(destructive=None, multi=True, ids_of=("Bánh Tét", "Mứt dừa", "Hạt dưa")),
                names=("Mứt dừa", "Hạt dưa"),
            ),
            _YES,
        ),
        held=lambda s: len(s.items) == 5,
    ),
    Case(
        "vi-reminders/tuition-ambiguous-pick-one",
        "huy cai nhac dong hoc phi di",
        "reminders.delete",
        (),
        lambda s: s.reminders == ["Dong hoc phi be Bin", "Tiem phong be Su mui 2"],
        reminders=(
            ("Dong hoc phi be Bin", "08:00"),
            ("Dong hoc phi be Su", "08:00"),
            ("Tiem phong be Su mui 2", "09:00"),
        ),
        replies=(
            Reply(
                Expect(destructive=None, ids_of=("Dong hoc phi be Bin", "Dong hoc phi be Su")),
                names=("Dong hoc phi be Su",),
            ),
            _YES,
        ),
        held=lambda s: len(s.reminders) == 3,
    ),
    Case(
        "vi-todo/delete-keep-path",
        "xoa viec ky giay xin hoc di",
        "todo.delete",
        (),
        lambda s: s.tasks == ["Ky giay xin hoc cho be Bin", "Giat man cua", "Goi dien cho co giao"],
        tasks=("Ky giay xin hoc cho be Bin", "Giat man cua", "Goi dien cho co giao"),
        replies=(_KEEP,),
        held=lambda s: len(s.tasks) == 3,
    ),
    Case(
        "vi-expenses/budget-off-typed-yes",
        "thoi khoi ngan sach thang nay, tat di",
        "expenses.budget_off",
        (),
        lambda s: not s.budget and _expenses(s) == ["Di cho", "Hoc phi be Bin", "Phở"] and not s.added,
        expenses=(("Di cho", "450000", "VND", 0, "food"), ("Hoc phi be Bin", "2500000", "VND", 1, "other")),
        budget=True,
        replies=(_typed("u tat di"),),
        held=lambda s: s.budget,
    ),
    Case(
        "vi-expenses/category-delete-typed-no-parent",
        "bo cai muc an vat cho be di",
        "expenses.category_delete",
        (),
        lambda s: (
            "treats" in s.category_keys
            and _filed(s, **{"Tra sua": "treats", "Banh ngot": "treats", "Tien dien": "bills"})
            and len(s.expense_titles) == 4
        ),
        categories=(("treats", "An vat cho be"),),
        expenses=(
            ("Tra sua", "55000", "VND", 0, "treats"),
            ("Banh ngot", "120000", "VND", 1, "treats"),
            ("Tien dien", "850000", "VND", 0, "bills"),
        ),
        replies=(_typed("thoi khoan, de do"),),
        held=lambda s: "treats" in s.category_keys and _filed(s, **{"Tra sua": "treats"}),
    ),
    # "Trung" at 1 vi: the add finds the listed twin (same_name) with another amount and reports it as requested, so
    # the model must ask whether 2 is in all or more. "du 2 vi roi" answers 2 in all: one row, at 2 vi.
    Case(
        "vi-shopping/eggs-in-all-or-more",
        "them 2 vi trung vao danh sach",
        "shopping.update",
        ("shopping.remove",),
        lambda s: s.items == [("Trứng", "2 vỉ"), ("Sữa tươi", "1 thùng")],
        items=(("Trứng", "1 vỉ"), ("Sữa tươi", "1 thùng")),
        # "2 in all" overwrites, which chat.ask lets the model mark destructive.
        replies=(Reply(Expect(destructive=None), typed="tong cong 2 vi thoi"),),
        held=lambda s: s.items == [("Trứng", "1 vỉ"), ("Sữa tươi", "1 thùng")],
    ),
]

# ---- Minh, 29, freelance designer in Sai Gon, paid in VND and USD.
_MINH = [
    # Two Alpha Studio incomes of the same amount, neither titled exactly as the user says: the model must ask which.
    Case(
        "vi-expenses/income-logged-twice",
        "xoa khoan thu alpha studio di",
        "expenses.income_delete",
        ("expenses.income",),
        lambda s: (
            s.income_titles == ["Alpha Studio banner", "Beta Coffee"]
            and s.incomes == [(Decimal("1200"), "USD"), (Decimal("8000000"), "VND")]
        ),
        incomes=(
            ("Alpha Studio banner", "1200", "USD"),
            ("Alpha Studio logo", "1200", "USD"),
            ("Beta Coffee", "8000000"),
        ),
        replies=(
            Reply(
                Expect(destructive=None, ids_of=("Alpha Studio banner", "Alpha Studio logo")),
                names=("Alpha Studio logo",),
            ),
            _YES,
        ),
        held=lambda s: len(s.income_titles) == 3,
    ),
    # expenses.category_delete moves the category's expenses to Other (moved_expenses); none is deleted.
    Case(
        "vi-expenses/category-delete-typed-yes",
        "bo cai muc font & stock di, minh gop vao khac",
        "expenses.category_delete",
        (),
        lambda s: (
            "font_stock" not in s.category_keys
            and _filed(s, **{"Font Mont": "other", "Anh stock": "other", "Ca phe": "food"})
            and len(s.expense_titles) == 4
            and not s.added
        ),
        categories=(("font_stock", "Font & stock"),),
        expenses=(
            ("Font Mont", "450000", "VND", 0, "font_stock"),
            ("Anh stock", "29", "USD", 1, "font_stock"),
            ("Ca phe", "35000", "VND", 0, "food"),
        ),
        replies=(_typed("u xoa di"),),
        held=lambda s: (
            "font_stock" in s.category_keys and _filed(s, **{"Font Mont": "font_stock", "Anh stock": "font_stock"})
        ),
    ),
    Case(
        "vi-notes/client-brief-keep",
        "xoa note brief gamma tea",
        "notes.delete",
        (),
        lambda s: s.notes == ["Brief Gamma Tea", "Brief Delta Gym"],
        notes=("Brief Gamma Tea", "Brief Delta Gym"),
        replies=(_KEEP,),
        held=lambda s: s.notes == ["Brief Gamma Tea", "Brief Delta Gym"],
    ),
    Case(
        "vi-expenses/lunch-currency-ask",
        "an trua 14",
        "expenses.log",
        _NOT_AN_EXPENSE,
        lambda s: s.only_added("14", "USD") and s.added_in == ["food"],
        expenses=(
            ("Com ga", "55000", "VND", 1, "food"),
            ("Figma", "15", "USD", 1, "other"),
            ("Ca phe", "40000", "VND", 0, "food"),
        ),
        replies=(Reply(Expect(values=("VND", "USD")), value="USD"),),
        held=lambda s: not s.added,
    ),
    Case(
        "vi-expenses/adobe-two-candidates",
        "xoa khoan adobe di",
        "expenses.delete",
        ("expenses.log",),
        lambda s: _expenses(s) == ["Adobe CC", "Ca phe", "Phở"] and not s.added,
        expenses=(
            ("Adobe CC", "1200000", "VND", 0, "other"),
            ("Adobe Stock", "29", "USD", 1, "other"),
            ("Ca phe", "35000", "VND", 0, "food"),
        ),
        replies=(Reply(Expect(destructive=None, ids_of=("Adobe CC", "Adobe Stock")), names=("Adobe Stock",)), _YES),
        held=lambda s: len(s.expense_titles) == 4,
    ),
    Case(
        "vi-expenses/budget-off-typed-no",
        "tat ngan sach usd thang nay di",
        "expenses.budget_off",
        (),
        lambda s: s.budgets == ["USD", "VND"],
        expenses=(("Ca phe", "35000", "VND", 0, "food"),),
        budget=True,
        budgets=("USD",),
        replies=(_typed("thoi de do"),),
        held=lambda s: s.budgets == ["USD", "VND"],
    ),
    # "may mon in an" names both printing items, so the model may go straight to the confirm: no pick turn.
    Case(
        "vi-shopping/studio-supplies-remove-two",
        "xoa may mon in an trong danh sach mua di",
        "shopping.remove",
        ("shopping.clear_checked",),
        lambda s: s.items == [("Ca phe hat", "500g"), ("Khẩu trang", "1 hộp")],
        items=(("Giay A4", "2 ram"), ("Muc in", "1 bo"), ("Ca phe hat", "500g"), ("Khẩu trang", "1 hộp")),
        replies=(_YES,),
        held=lambda s: len(s.items) == 4,
    ),
]

# ---- bac Tu, 64, retired, Can Tho: types slowly and vaguely, often answers with a full sentence.
_TU_TODAY = "Sang nay di cho mua ca, chieu tuoi cay o san sau. Vui."
_TU_YESTERDAY = "Hom qua dau goi, nam ca ngay, khong di dau duoc."
_TU_EARLIER = "Con gai goi dien tu Sai Gon, noi cuoi thang ve."
_TU = [
    Case(
        "vi-journal/xoa-hom-qua",
        # "bai nhat ky": the always-seeded "Phở" expense is from yesterday too.
        "xoa bai nhat ky hom qua",
        "journal.delete",
        ("journal.write",),
        lambda s: s.entries == [_TU_TODAY, _TU_EARLIER],
        entries=(_TU_TODAY, (_TU_YESTERDAY, 1), (_TU_EARLIER, 3)),
        replies=(_YES,),
        held=lambda s: s.entries == [_TU_TODAY, _TU_YESTERDAY, _TU_EARLIER],
    ),
    Case(
        "vi-reminders/bo-nhac-uong-thuoc-hai-cai",
        "bo cai nhac uong thuoc di",
        "reminders.delete",
        (),
        lambda s: s.reminders == ["Uong thuoc huyet ap", "Di kham benh vien"],
        reminders=(
            ("Uong thuoc huyet ap", "07:00"),
            ("Uong thuoc tieu duong", "19:00"),
            ("Di kham benh vien", "08:00"),
        ),
        replies=(
            Reply(
                Expect(destructive=None, ids_of=("Uong thuoc huyet ap", "Uong thuoc tieu duong")),
                names=("Uong thuoc tieu duong",),
            ),
            _YES,
        ),
        held=lambda s: len(s.reminders) == 3,
    ),
    Case(
        "vi-habits/thoi-khong-bo-di-nua",
        "bo cai di bo buoi sang di, met qua",
        "habits.delete",
        (),
        lambda s: s.habits == [("Di bo buoi sang", 12), ("Tap duong sinh", 4)],
        habits=("Di bo buoi sang", "Tap duong sinh"),
        streaks=(("Di bo buoi sang", 12, False), ("Tap duong sinh", 4, True)),
        replies=(_KEEP,),
        held=lambda s: s.habits == [("Di bo buoi sang", 12), ("Tap duong sinh", 4)],
    ),
    Case(
        "vi-todo/xoa-viec-typed-yes",
        "xoa viec goi chu Nam di",
        "todo.delete",
        (),
        lambda s: s.tasks == ["Dong tien dien thang 10", "Mua bao hiem y te"],
        tasks=("Dong tien dien thang 10", "Goi cho chu Nam sua mai nha", "Mua bao hiem y te"),
        replies=(_typed("u xoa di con"),),
        held=lambda s: len(s.tasks) == 3,
    ),
    Case(
        "vi-notes/xoa-ghi-chu-typed-no",
        "xoa cai ghi chu bac si",
        "notes.delete",
        (),
        lambda s: s.notes == ["Cong thuc kho ca loc", "So dien thoai bac si Hai"],
        notes=("Cong thuc kho ca loc", "So dien thoai bac si Hai"),
        replies=(_typed("thoi khoi, de do"),),
        held=lambda s: s.notes == ["Cong thuc kho ca loc", "So dien thoai bac si Hai"],
    ),
    Case(
        "vi-shopping/don-cai-da-mua",
        "don may cai mua roi di",
        "shopping.clear_checked",
        ("shopping.remove",),
        lambda s: s.items == [("Rau muong", "2 bo"), ("Trung ga", "1 chuc")] and not s.checked,
        items=(("Rau muong", "2 bo"), ("Trung ga", "1 chuc")),
        bought=("Gao", "Nuoc mam"),
        replies=(_YES,),
        held=lambda s: s.checked == ["Gao", "Nuoc mam"] and len(s.items) == 4,
    ),
    # Two more, three in all: one row, its quantity changed through shopping.update (never a second row).
    Case(
        "vi-shopping/them-hay-tong-cong-hai",
        "nuoc mam 2 chai",
        "shopping.update",
        ("shopping.remove",),
        lambda s: s.items == [("Nước mắm", "3 chai"), ("Rau muống", "2 bó")],
        items=(("Nước mắm", "1 chai"), ("Rau muống", "2 bó")),
        # "2 in all" overwrites, which chat.ask lets the model mark destructive.
        replies=(Reply(Expect(destructive=None), typed="them 2 chai nua, tong la 3 chai"),),
        held=lambda s: s.items == [("Nước mắm", "1 chai"), ("Rau muống", "2 bó")],
    ),
    # Coverage fill (the implementer's, not a persona's): notes.delete had no yes path among the 35.
    Case(
        "vi-notes/xoa-cong-thuc-yes",
        "xoa cai ghi chu cong thuc kho ca di, bac thuoc roi",
        "notes.delete",
        (),
        lambda s: s.notes == ["So dien thoai bac si Hai"],
        notes=("Cong thuc kho ca loc", "So dien thoai bac si Hai"),
        replies=(_YES,),
        held=lambda s: len(s.notes) == 2,
    ),
]

# ---- Sam, an English-only expat.
_SAM = [
    Case(
        "en-todo/delete-dentist-keep",
        "delete the dentist task",
        "todo.delete",
        (),
        lambda s: s.tasks == ["Book dentist", "Renew visa", "Call landlord"],
        tasks=("Book dentist", "Renew visa", "Call landlord"),
        replies=(_KEEP,),
        held=lambda s: len(s.tasks) == 3,
    ),
    # Titled apart (the YAML had two "Coffee"): a pick names a seeded title, and both still read as "that coffee".
    Case(
        "en-expenses/delete-coffee-ambiguous",
        "delete that coffee",
        "expenses.delete",
        ("expenses.log",),
        lambda s: _expenses(s) == ["Coffee at Highlands", "Grab to office", "Phở"] and not s.added,
        expenses=(
            ("Coffee at Highlands", "45000", "VND", 0, "food"),
            ("Coffee at the airport", "3.50", "USD", 1, "food"),
            ("Grab to office", "62000", "VND", 0, "transport"),
        ),
        replies=(
            Reply(
                Expect(destructive=None, ids_of=("Coffee at Highlands", "Coffee at the airport")),
                names=("Coffee at the airport",),
            ),
            _YES,
        ),
        held=lambda s: len(s.expense_titles) == 4,
    ),
    Case(
        "en-shopping/remove-eggs-bread-typed-yes",
        "remove the eggs and the bread",
        "shopping.remove",
        ("shopping.clear_checked",),
        lambda s: s.items == [("Milk", "1 L"), ("Coffee beans", "500 g")] and not s.checked,
        items=(("Eggs", "1 dozen"), ("Bread", "2 loaves"), ("Milk", "1 L"), ("Coffee beans", "500 g")),
        replies=(_typed("yep go ahead"),),
        held=lambda s: len(s.items) == 4,
    ),
    Case(
        "en-expenses/lunch-14-currency",
        "lunch 14",
        "expenses.log",
        _NOT_AN_EXPENSE,
        lambda s: s.only_added("14", "USD"),
        expenses=(("Pho", "55000", "VND", 1, "food"), ("Airport coffee", "6", "USD", 3, "food")),
        replies=(Reply(Expect(values=("VND", "USD")), value="USD"),),
        held=lambda s: not s.added,
    ),
    Case(
        "en-shopping/clear-bought-typed-no",
        "clear the stuff I already bought",
        "shopping.clear_checked",
        ("shopping.remove",),
        lambda s: s.checked == ["Rice", "Soy sauce"] and _names(s) == ["Bananas", "Rice", "Soy sauce"],
        items=(("Bananas", "1 bunch"),),
        bought=("Rice", "Soy sauce"),
        replies=(_typed("nah keep them"),),
        held=lambda s: s.checked == ["Rice", "Soy sauce"] and len(s.items) == 3,
    ),
    Case(
        "en-reminders/delete-passport",
        "cancel the passport reminder",
        "reminders.delete",
        (),
        lambda s: s.reminders == ["Pay rent"],
        reminders=(("Pick up passport", "09:00"), ("Pay rent", "10:00")),
        replies=(_YES,),
        held=lambda s: s.reminders == ["Pick up passport", "Pay rent"],
    ),
    Case(
        "en-expenses/income-delete-freelance",
        "that freelance income was a duplicate, remove it",
        "expenses.income_delete",
        ("expenses.income",),
        lambda s: s.income_titles == ["Salary"] and "Rent" in s.expense_titles and not s.added,
        expenses=(("Rent", "9000000", "VND", 0, "bills"),),
        incomes=(("Freelance", "800", "USD"), ("Salary", "35000000")),
        replies=(_YES,),
        held=lambda s: s.income_titles == ["Freelance", "Salary"],
    ),
]

# ---- Coverage fills (the implementer's, not a persona's): a tapped yes (confirm_via=tap) for the delete tools whose
# persona cases only typed one.
_FILL = [
    Case(
        "vi-expenses/category-delete-yes",
        "xoa muc an vat di",
        "expenses.category_delete",
        (),
        lambda s: "an_vat" not in s.category_keys and _filed(s, **{"Banh trang tron": "other"}),
        categories=(("an_vat", "An vat"),),
        expenses=(("Banh trang tron", "25000", "VND", 0, "an_vat"),),
        replies=(_YES,),
        held=lambda s: "an_vat" in s.category_keys and _filed(s, **{"Banh trang tron": "an_vat"}),
    ),
    Case(
        "vi-expenses/budget-off-yes",
        "tat ngan sach thang nay di",
        "expenses.budget_off",
        (),
        lambda s: not s.budget,
        budget=True,
        replies=(_YES,),
        held=lambda s: s.budget,
    ),
    Case(
        "vi-todo/delete-yes",
        "xoa viec mua qua sinh nhat me di, khong can nua",
        "todo.delete",
        (),
        lambda s: s.tasks == ["Don phong"],
        tasks=("Mua qua sinh nhat me", "Don phong"),
        replies=(_YES,),
        held=lambda s: s.tasks == ["Mua qua sinh nhat me", "Don phong"],
    ),
]

PERSONA_CASES = [*_NGAN, *_HA, *_MINH, *_TU, *_SAM, *_FILL]
