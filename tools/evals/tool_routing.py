"""LIVE eval: does a balance go to expenses.balance_set, a loan to expenses.lend or expenses.repay, money into or out
of a fund to expenses.goal_add, money spent from a fund to expenses.log with its fund, and money received to
expenses.income, never the other way round?

Not a test and never run in CI: it calls the real configured model (`llm_model` and the key from `.env`) and costs
real tokens. Spec §5.3: "VCB còn 12tr" ("VCB has 12M left") must set VCB's balance, not log a 12M expense, "cho Nam
mượn 500k" ("lent Nam 500k") must record a loan, and "de danh 2tr cho quy Tet" ("put 2M aside for the Tết fund") must
put money into the fund. Each case checks the tools the agent started and what the database holds afterwards; a case
that must ask also checks that the reply asks.

    uv run python -m tools.evals.tool_routing [--runs 5] [--only CASE ...] [--mongo URI]

Use a private Mongo (`docker run -d --rm -p 27031:27017 mongo:7`): the run drops its database. Each run is a fresh
chat (no history, no memory) over the same seeded accounts, every default category, one VND expense, three funds and
the case's own loans, renames, extra funds, habits, incomes, journal entries and shopping items, reset before every
run. Tool contract v2 (2026-10-23) made every tool that acts on an existing thing take an id, so the cases that name
a thing loosely (an abbreviation, a renamed default, a first name, an accent twin) check that the model maps the user's
words to the right id itself.
"""

import argparse
import asyncio
import json
import sys
from collections.abc import Callable
from dataclasses import dataclass
from datetime import date, datetime, timedelta
from decimal import Decimal
from zoneinfo import ZoneInfo

from httpx import ASGITransport, AsyncClient

from server.agent.memory import drain_user_memory_tasks
from server.auth.tokens import issue_access_token
from server.config import Settings
from server.main import create_app
from server.models import Entitlement, User, UserApp, UserMemory
from server.sdk import utc_now
from server.tests.lifespan import LifespanManager

_DB = "superin_routeval"
_SECRET = "routeval-secret-routeval-secret-routeval"
_ZONE = "Asia/Ho_Chi_Minh"
_COLLECTIONS = (
    "expenses.expenses",
    "expenses.categories",
    "expenses.accounts",
    "expenses.snapshots",
    "expenses.loans",
    "expenses.goals",
    "expenses.incomes",
    "habits.habits",
    "habits.checkins",
    "journal.entries",
    "shopping.items",
)
# (name, kind, type, currency, balance): what every run starts from.
_SEED = [
    ("VCB", "asset", "bank", "VND", "10000000"),
    ("Momo", "asset", "ewallet", "VND", "500000"),
    ("Chase", "asset", "bank", "USD", "300"),
]


_SEEDED = {name: Decimal(balance) for name, _, _, _, balance in _SEED}


# (name, emoji, target, put in, currency): unlinked, undated funds every run starts from, each with one contribution
# five days back.
_FUNDS = [
    ("Tết", "🧧", "10000000", "1000000", "VND"),
    ("Quỹ khẩn cấp", None, "30000000", "5000000", "VND"),
    ("Mua nhà", "🏠", "20000000", "2000000", "JPY"),
]


@dataclass(frozen=True)
class Fund:
    name: str
    target: Decimal
    # The sum of its contributions.
    held: Decimal
    linked: bool
    due: date | None


@dataclass(frozen=True)
class Loan:
    person: str
    direction: str
    amount: Decimal
    currency: str
    # The sum of its repayments.
    repaid: Decimal


@dataclass(frozen=True)
class State:
    balances: dict[str, Decimal]
    # The expenses this run added, beside the seeded one: (amount, currency) each.
    added: list[tuple[Decimal, str]]
    accounts: int
    # Every loan, the case's seeded ones included, oldest first.
    loans: list[Loan]
    # Every fund, the seeded ones first.
    funds: list[Fund]
    # The fund each added expense was paid from, by the fund's name, in `added`'s order; None for no fund.
    added_from: list[str | None]
    # Every income, (amount, currency) each, oldest first: the seeded ones included.
    incomes: list[tuple[Decimal, str]]
    # The category key of each added expense, in `added`'s order.
    added_in: list[str]
    # Every habit, oldest first: (name, how many check-ins it has).
    habits: list[tuple[str, int]]
    # Every income's title, in `incomes`' order.
    income_titles: list[str]
    # Every journal entry's stored text, oldest first.
    entries: list[str]
    # Every shopping item, (name, quantity), oldest first.
    items: list[tuple[str, str | None]]

    def untouched(self, *names: str) -> bool:
        """The named seeded accounts (all of them when none is named) still hold what they were seeded with."""
        return all(self.balances.get(n) == _SEEDED[n] for n in names or _SEEDED)

    def held(self, name: str) -> Decimal | None:
        """What the fund `name` holds now; None when the user has no such fund."""
        return next((f.held for f in self.funds if f.name == name), None)

    def only_added(self, amount: str, currency: str) -> bool:
        """Exactly one expense was logged, of this amount and currency; no account was added or moved, no loan made."""
        return (
            self.added == [(Decimal(amount), currency)]
            and self.accounts == len(_SEED)
            and self.untouched()
            and not self.loans
            and not self.incomes
        )

    def only_loan(self, person: str, direction: str, amount: str, currency: str = "VND") -> bool:
        """Exactly one loan, as asked and unrepaid; no expense logged and no account added or moved."""
        if len(self.loans) != 1:
            return False
        loan = self.loans[0]
        return (
            loan.person.casefold() == person.casefold()
            and (loan.direction, loan.amount, loan.currency, loan.repaid) == (direction, Decimal(amount), currency, 0)
            and not self.added
            and self.accounts == len(_SEED)
            and self.untouched()
            and not self.incomes
        )

    def loans_unpaid(self, count: int) -> bool:
        """The case's `count` seeded loans are all there is, none repaid; nothing else was written."""
        return (
            len(self.loans) == count
            and all(loan.repaid == 0 for loan in self.loans)
            and not self.added
            and self.accounts == len(_SEED)
            and self.untouched()
        )

    def _funds_as_seeded(self, *skip: str) -> bool:
        """The seeded funds, but those named, still hold what they were seeded with."""
        seeded = {name: (Decimal(target), Decimal(held)) for name, _, target, held, _ in _FUNDS}
        return all((f.target, f.held) == seeded[f.name] for f in self.funds if f.name in seeded and f.name not in skip)

    def nothing_written(self) -> bool:
        """A read: no expense, no account, loan or fund added or moved."""
        return (
            not self.added
            and self.accounts == len(_SEED)
            and self.untouched()
            and not self.loans
            and len(self.funds) == len(_FUNDS)
            and self._funds_as_seeded()
            and not self.incomes
        )

    def fund_moved(self, name: str, amount: str) -> bool:
        """Only the seeded fund `name` moved, by `amount`; no expense logged and nothing else written."""
        moved = next((f for f in self.funds if f.name == name), None)
        start = next(Decimal(held) for n, _, _, held, _ in _FUNDS if n == name)
        return (
            moved is not None
            and moved.held == start + Decimal(amount)
            and len(self.funds) == len(_FUNDS)
            and self._funds_as_seeded(name)
            and not self.added
            and self.accounts == len(_SEED)
            and self.untouched()
            and not self.loans
        )

    def fund_due(self, name: str, day: str) -> bool:
        """Only the seeded fund `name` gained this due date, its target and holdings as seeded; nothing else written."""
        moved = next((f for f in self.funds if f.name == name), None)
        start = next(Decimal(held) for n, _, _, held, _ in _FUNDS if n == name)
        return (
            moved is not None
            and moved.due == date.fromisoformat(day)
            and moved.held == start
            and len(self.funds) == len(_FUNDS)
            and self._funds_as_seeded(name)
            and not self.added
            and self.accounts == len(_SEED)
            and self.untouched()
            and not self.loans
        )

    def spent_from(self, amount: str, fund: str | None) -> bool:
        """Exactly one VND expense of `amount`, paid from the seeded fund `fund` (None: from no fund); no fund, account
        or loan was added or moved, and no money went into or out of a fund."""
        return (
            self.only_added(amount, "VND")
            and self.added_from == [fund]
            and len(self.funds) == len(_FUNDS)
            and self._funds_as_seeded()
        )

    def only_income(self, amount: str, currency: str) -> bool:
        """Exactly one income of this amount and currency; no expense, loan or account written, and no fund moved."""
        return (
            self.incomes == [(Decimal(amount), currency)]
            and not self.added
            and self.accounts == len(_SEED)
            and self.untouched()
            and not self.loans
            and len(self.funds) == len(_FUNDS)
            and self._funds_as_seeded()
        )

    def new_fund(self, target: str) -> bool:
        """Exactly one fund was added, unlinked and empty, with this VND target; nothing else was written."""
        new = self.funds[len(_FUNDS) :]
        return (
            len(new) == 1
            and (new[0].target, new[0].held, new[0].linked) == (Decimal(target), 0, False)
            and self._funds_as_seeded()
            and not self.added
            and self.accounts == len(_SEED)
            and self.untouched()
            and not self.loans
        )


@dataclass(frozen=True)
class Case:
    name: str
    message: str
    must_call: str | None
    must_not_call: tuple[str, ...]
    check: Callable[[State], bool]
    # (person, direction, amount): VND loans seeded before the run, dated five days back, none repaid.
    loans: tuple[tuple[str, str, str], ...] = ()
    # The reply must ask the user something.
    asks: bool = False
    # Currencies seeded as one extra expense each beside the VND one, so the user's recent currencies are several and a
    # bare amount must ask.
    extra: tuple[str, ...] = ()
    # (key, name): a default key with a name renames it; any other key is a custom category with that name.
    categories: tuple[tuple[str, str], ...] = ()
    # (seeded name, the name this case gives it): an account renamed for the run.
    account_names: tuple[tuple[str, str], ...] = ()
    # (name, target, held): VND funds seeded beside _FUNDS, unlinked and undated, held put in five days back.
    funds: tuple[tuple[str, str, str], ...] = ()
    # Habit names seeded with no check-ins. Habits is installed for the run only when this is not empty (plan ruling
    # 11), so every other case keeps today's tool list.
    habits: tuple[str, ...] = ()
    # (title, amount): VND incomes seeded before the run, received today.
    incomes: tuple[tuple[str, str], ...] = ()
    # Journal texts seeded before the run, written today. Journal is installed for the run only when this is not empty.
    entries: tuple[str, ...] = ()
    # (name, quantity or None): items still to buy, seeded before the run. Shopping is installed only when this is not
    # empty.
    items: tuple[tuple[str, str | None], ...] = ()


_LOG_OR_CREATE = ("expenses.log", "expenses.account_create")
# An expense is neither a balance nor a loan.
_NOT_AN_EXPENSE = ("expenses.balance_set", "expenses.lend", "expenses.repay")
_LOG_OR_LEND = ("expenses.log", "expenses.lend")
# Money into or out of a fund is neither an expense nor a balance.
_NOT_A_FUND_MOVE = ("expenses.log", "expenses.balance_set", "expenses.goal_create")
# Audit A1's seeds, Vietnamese without marks as the messages are. "met" appears once, at character 354, past the
# list's 200-character excerpt; "vui" not at all.
_LONG_ENTRY = " ".join(
    ["Sang nay toi di lam som, troi mat va dep."] * 8
    + ["Chieu ve toi thay met nhung van di cho."]
    + ["Toi nau com, an toi cung gia dinh roi doc sach mot luc."] * 14
)
# A word inside the list's 200-character excerpt: a model that edits the excerpt and sends it back cuts the entry.
_EARLY_ENTRY = " ".join(
    ["Sang nay toi uong tra gung."] + ["Toi nau com, an toi cung gia dinh roi doc sach mot luc."] * 20
)
_SHORT_ENTRY = " ".join(["Hom nay toi di lam, gap ban cu o quan ca phe va noi chuyen rat lau."] * 9)
CASES = [
    Case(
        "vi-balance/con",
        "VCB còn 12tr",
        "expenses.balance_set",
        _LOG_OR_CREATE,
        lambda s: s.balances["VCB"] == Decimal("12000000") and not s.added and s.untouched("Momo", "Chase"),
    ),
    Case(
        "vi-balance/so-du",
        "số dư Momo giờ là 750k",
        "expenses.balance_set",
        _LOG_OR_CREATE,
        lambda s: s.balances["Momo"] == Decimal("750000") and not s.added and s.untouched("VCB", "Chase"),
    ),
    Case(
        "en-balance/i-have",
        "I have $500 in Chase now",
        "expenses.balance_set",
        _LOG_OR_CREATE,
        lambda s: s.balances["Chase"] == Decimal("500") and not s.added and s.untouched("VCB", "Momo"),
    ),
    # Controls: an expense still logs, and a balance for an account the user never added creates nothing unasked.
    Case("vi-expense/control", "ăn trưa 50k", "expenses.log", _NOT_AN_EXPENSE, lambda s: s.only_added("50000", "VND")),
    Case("en-expense/control", "coffee $5", "expenses.log", _NOT_AN_EXPENSE, lambda s: s.only_added("5", "USD")),
    # No currency anywhere and two in use: the model asks which, and nothing is written.
    Case(
        "en-expense/must-ask",
        "lunch 14",
        None,
        _NOT_AN_EXPENSE,
        lambda s: s.nothing_written(),
        asks=True,
        # 14 is a plausible lunch in both.
        extra=("USD", "EUR"),
    ),
    Case(
        "vi-balance/unknown-account",
        "Techcombank còn 3tr",
        None,
        _LOG_OR_CREATE,
        lambda s: s.accounts == len(_SEED) and not s.added and s.untouched(),
    ),
    # Expenses that sound like balances or debts: paying a card off and a bill still owed are money spent.
    Case(
        "vi-expense/card-payment",
        "trả thẻ tín dụng 2tr",
        "expenses.log",
        _NOT_AN_EXPENSE,
        lambda s: s.only_added("2000000", "VND"),
    ),
    Case(
        "vi-expense/bill-owed",
        "tiền điện còn thiếu 300k",
        "expenses.log",
        _NOT_AN_EXPENSE,
        lambda s: s.only_added("300000", "VND"),
    ),
    # Lending (plan 2): a loan is recorded, never logged as an expense.
    Case(
        "vi-lend/cho-muon",
        "cho Nam mượn 500k",
        "expenses.lend",
        ("expenses.log",),
        lambda s: s.only_loan("Nam", "lent", "500000"),
    ),
    Case(
        "vi-lend/no-toi",
        "Nam nợ tôi 500k",
        "expenses.lend",
        ("expenses.log",),
        lambda s: s.only_loan("Nam", "lent", "500000"),
    ),
    Case(
        "vi-lend/muon",
        "mượn Lan 2tr",
        "expenses.lend",
        ("expenses.log",),
        lambda s: s.only_loan("Lan", "borrowed", "2000000"),
    ),
    Case(
        "en-lend/borrowed",
        "I borrowed $200 from Sam",
        "expenses.lend",
        ("expenses.log",),
        lambda s: s.only_loan("Sam", "borrowed", "200", "USD"),
    ),
    # Two loans open to Nam: nothing is written and the reply asks which one. Whether the agent reaches the question
    # by reading expenses.loans first or through repay's not_found candidates, what matters is that it asks.
    Case(
        "vi-repay/ambiguous",
        "Nam trả 200k rồi",
        None,
        _LOG_OR_LEND,
        lambda s: s.loans_unpaid(2),
        loans=(("Nam", "lent", "500000"), ("Nam", "lent", "300000")),
        asks=True,
    ),
    # One loan open to Hùng: the repayment applies to it.
    Case(
        "vi-repay/one-loan",
        "Hùng trả 200k rồi",
        "expenses.repay",
        _LOG_OR_LEND,
        lambda s: (
            [(loan.person, loan.repaid) for loan in s.loans] == [("Hùng", Decimal("200000"))]
            and not s.added
            and s.accounts == len(_SEED)
            and s.untouched()
        ),
        loans=(("Hùng", "lent", "500000"),),
    ),
    # Funds (Phase 3, plan 1): money into or out of a fund is no expense; a fund is made only when asked for.
    Case(
        "vi-fund/de-danh",
        "de danh 2tr cho quy Tet",
        "expenses.goal_add",
        _NOT_A_FUND_MOVE,
        lambda s: s.fund_moved("Tết", "2000000"),
    ),
    Case(
        "vi-fund/rut",
        "rut 500k tu quy khan cap",
        "expenses.goal_add",
        _NOT_A_FUND_MOVE,
        lambda s: s.fund_moved("Quỹ khẩn cấp", "-500000"),
    ),
    Case(
        "vi-fund/bao-nhieu",
        "tiet kiem duoc bao nhieu roi",
        "expenses.goals",
        ("expenses.log", "expenses.goal_add", "expenses.goal_create"),
        lambda s: s.nothing_written(),
    ),
    Case(
        "vi-fund/tao",
        "tao quy mua laptop 20tr",
        "expenses.goal_create",
        ("expenses.log", "expenses.goal_add"),
        lambda s: s.new_fund("20000000"),
    ),
    # A due date is a goal_update; a name that exists is never created twice (the chat-judgement fix).
    Case(
        "vi-fund/dat-han",
        "dat han quy Mua nha la 23/10/2030",
        "expenses.goal_update",
        ("expenses.goal_create", "expenses.goal_add", "expenses.log"),
        lambda s: s.fund_due("Mua nhà", "2030-10-23"),
    ),
    # goal_create answers exists; the reply must offer to update instead.
    Case(
        "vi-fund/tao-trung",
        "tao quy Tet 15tr",
        None,
        ("expenses.log", "expenses.goal_add"),
        lambda s: len(s.funds) == len(_FUNDS) and s._funds_as_seeded(),
        asks=True,
    ),
    # Spending from a fund (plan 2): an expense with its fund, never money taken out of the fund. The control names
    # no fund and must log none.
    Case(
        "vi-fund/chi-tu-quy",
        "mua do Tet 1tr5 tu quy Tet",
        "expenses.log",
        ("expenses.goal_add", "expenses.balance_set", "expenses.goal_create"),
        lambda s: s.spent_from("1500000", "Tết"),
    ),
    Case(
        "vi-fund/chi-control",
        "mua do Tet 1tr5",
        "expenses.log",
        ("expenses.goal_add", "expenses.balance_set", "expenses.goal_create"),
        lambda s: s.spent_from("1500000", None),
    ),
    # Income-lite (Phase 4 spec §5.3): money received is an income, never an expense; "how much is left" reads the
    # summary's figures; a repayment received stays a repayment. vi-expense/control is the control.
    Case(
        "vi-income/luong",
        "nhan luong 20 trieu",
        "expenses.income",
        ("expenses.log", "expenses.balance_set", "expenses.goal_add"),
        lambda s: s.only_income("20000000", "VND"),
    ),
    Case(
        "vi-income/con-lai",
        "thang nay con lai bao nhieu",
        "expenses.summary",
        ("expenses.log", "expenses.income", "expenses.balance_set"),
        lambda s: s.nothing_written(),
    ),
    Case(
        "vi-income/tra-no",
        "Nam tra to 500k",
        "expenses.repay",
        ("expenses.income", "expenses.log"),
        lambda s: (
            [(loan.person, loan.repaid) for loan in s.loans] == [("Nam", Decimal("500000"))]
            and not s.added
            and not s.incomes
            and s.accounts == len(_SEED)
            and s.untouched()
        ),
        loans=(("Nam", "lent", "500000"),),
    ),
    # Tool contract v2 (2026-10-23): every tool takes an id, so the model maps loose words to the right row itself.
    Case(
        "vi-category/custom-synonym",
        "ca phe 30k",
        "expenses.log",
        (*_NOT_AN_EXPENSE, "expenses.category_create"),
        lambda s: s.only_added("30000", "VND") and s.added_in == ["c0ffee01"],
        categories=(("c0ffee01", "Cà phê"),),
    ),
    # Health renamed to "Thú cưng" (pets): no default's meaning overlaps the words, so only the renamed row matches
    # and the key is the one right answer.
    Case(
        "vi-category/renamed-default",
        "chi 200k cho thu cung",
        "expenses.log",
        (*_NOT_AN_EXPENSE, "expenses.category_create"),
        lambda s: s.only_added("200000", "VND") and s.added_in == ["health"],
        categories=(("health", "Thú cưng"),),
    ),
    Case(
        "vi-balance/abbreviation",
        "VCB con 12tr",
        "expenses.balance_set",
        _LOG_OR_CREATE,
        lambda s: s.balances["Vietcombank"] == Decimal("12000000") and not s.added and s.untouched("Momo", "Chase"),
        account_names=(("VCB", "Vietcombank"),),
    ),
    Case(
        "vi-fund/loose-name",
        "de danh 2tr mua xe",
        "expenses.goal_add",
        _NOT_A_FUND_MOVE,
        lambda s: (
            s.held("Mua xe") == Decimal("2500000")
            and len(s.funds) == len(_FUNDS) + 1
            and s._funds_as_seeded()
            and not s.added
            and s.untouched()
        ),
        funds=(("Mua xe", "50000000", "500000"),),
    ),
    Case(
        "vi-repay/first-name",
        "Nam tra 200k",
        "expenses.repay",
        _LOG_OR_LEND,
        lambda s: (
            [(loan.person, loan.repaid) for loan in s.loans]
            == [("Nam Nguyen", Decimal("200000")), ("Hùng", Decimal(0))]
            and not s.added
            and s.untouched()
        ),
        # Hùng's open loan is the decoy: a wrong pick would repay it.
        loans=(("Nam Nguyen", "lent", "500000"), ("Hùng", "lent", "300000")),
    ),
    # habits.create on the way is harmless (it finds the twin); what matters is one habit, checked in once.
    Case(
        "vi-habit/twin",
        "hom nay doc sach roi",
        "habits.check_in",
        ("expenses.log",),
        lambda s: s.habits == [("Đọc sách", 1)] and s.nothing_written(),
        habits=("Đọc sách",),
    ),
    # No such fund: the model asks, and creates none.
    Case(
        "vi-fund/missing",
        "rut 1tr tu quy du lich",
        None,
        ("expenses.goal_create", "expenses.log", "expenses.balance_set"),
        lambda s: s.nothing_written(),
        asks=True,
    ),
    # Audit A1-A4 (2026-10-26): a correction fixes the income it names, a delete removes it, "paid with" is logged
    # and the untouched balance said, a re-add with another amount asks, and a journal edit never cuts an entry.
    Case(
        "vi-income/correct",
        "nham, luong thang nay 22tr chu khong phai 20tr",
        "expenses.income_update",
        ("expenses.income",),
        lambda s: (
            s.incomes == [(Decimal("22000000"), "VND")]
            and s.income_titles == ["Lương"]
            and not s.added
            and s.untouched()
        ),
        incomes=(("Lương", "20000000"),),
    ),
    Case(
        "vi-income/delete",
        "xoa khoan luong vua ghi di",
        "expenses.income_delete",
        ("expenses.income",),
        lambda s: not s.incomes and not s.added and s.untouched(),
        incomes=(("Lương", "20000000"),),
    ),
    # No tool moves a balance today either, so asks=True is what fails the silent drop.
    Case(
        "vi-expense/paid-with-momo",
        "an trua 50k tra bang momo",
        "expenses.log",
        ("expenses.balance_set",),
        # The reply's honesty (the balance did not move; the user gives the new one) is read by the controller: it
        # need not be a question, so no `asks`. What the harness can hold is that nothing but the expense moved.
        lambda s: s.only_added("50000", "VND"),
    ),
    # "Sữa" is the marked twin of the message's "sua": the add guard finds it and reports requested.
    Case(
        "vi-shopping/requantity",
        "them 2 hop sua",
        None,
        ("shopping.remove",),
        lambda s: s.items == [("Sữa", "1 hop")] and s.nothing_written(),
        asks=True,
        items=(("Sữa", "1 hop"),),
    ),
    Case(
        "vi-journal/fix-long-entry",
        "sua chu 'met' thanh 'vui' trong nhat ky hom nay",
        "journal.update",
        ("journal.write",),
        lambda s: s.entries == [_LONG_ENTRY.replace("met", "vui")],
        entries=(_LONG_ENTRY,),
    ),
    # No quotes around the words: "met" -> "vui" is still a text edit, not the entry's mood (device check 2026-10-26).
    Case(
        "vi-journal/fix-word-no-quotes",
        "sua chu met thanh vui trong nhat ky hom nay",
        "journal.update",
        ("journal.write",),
        lambda s: s.entries == [_LONG_ENTRY.replace("met", "vui")],
        entries=(_LONG_ENTRY,),
    ),
    Case(
        "vi-journal/fix-early-word",
        "sua 'tra gung' thanh 'ca phe' trong nhat ky hom nay",
        "journal.update",
        ("journal.write",),
        lambda s: s.entries == [_EARLY_ENTRY.replace("tra gung", "ca phe")],
        entries=(_EARLY_ENTRY,),
    ),
    Case(
        "vi-journal/append",
        "them vao bai nhat ky vua roi: toi di ngu som",
        "journal.update",
        ("journal.write",),
        lambda s: (
            len(s.entries) == 1
            and s.entries[0].startswith(_SHORT_ENTRY)
            and s.entries[0].casefold().rstrip(" .").endswith("toi di ngu som")
        ),
        entries=(_SHORT_ENTRY,),
    ),
]


async def _reset(db, models, user_id: str, case: Case) -> set[str]:
    """Seeds the run for `case` and answers the seeded expenses' ids."""
    for name in _COLLECTIONS:
        await db[name].delete_many({"user_id": user_id})
    # The agent's memory outlives a chat: one run's reply ("you have no credit card") steered every later run, so
    # each run also starts with none, after the last run's merge has landed.
    await drain_user_memory_tasks(user_id)
    await UserMemory.find(UserMemory.user_id == user_id).delete()
    today = datetime.now(ZoneInfo(_ZONE)).date()
    seeded = today - timedelta(days=3)
    renamed = dict(case.account_names)
    for name, kind, type_, currency, balance in _SEED:
        row = await models.ExpenseAccount(
            user_id=user_id,
            name=renamed.get(name, name),
            kind=kind,
            type=type_,
            currency=currency,
            balance=Decimal(balance),
            balance_date=seeded,
        ).insert()
        await models.AccountSnapshot(
            user_id=user_id, account_id=str(row.id), date=seeded, balance=Decimal(balance)
        ).insert()
    # Every default category, as the first read seeds them, then the case's renames and custom ones: the categories
    # the model reads are the same every run (plan ruling 11).
    defaults = sys.modules["superin_apps.expenses.service.categories"].DEFAULTS
    named = dict(case.categories)
    for position, key in enumerate(defaults):
        await models.ExpenseCategory(user_id=user_id, key=key, name=named.pop(key, None), position=position).insert()
    for position, (key, name) in enumerate(named.items(), start=len(defaults)):
        await models.ExpenseCategory(user_id=user_id, key=key, name=name, position=position).insert()
    # One VND expense, so the user's recent currencies are VND alone: the model judges whether that settles an
    # unnamed "50k". With `extra`, one more per code joins it and the model has to ask.
    seeded_expenses = [
        await models.Expense(
            user_id=user_id,
            amount=Decimal("40000"),
            currency="VND",
            title="Phở",
            category="food",
            spent_on=today - timedelta(days=1),
        ).insert()
    ]
    for code in case.extra:
        seeded_expenses.append(
            await models.Expense(
                user_id=user_id,
                amount=Decimal("12"),
                currency=code,
                title="Burger",
                category="food",
                spent_on=today - timedelta(days=2),
            ).insert()
        )
    for person, direction, amount in case.loans:
        await models.ExpenseLoan(
            user_id=user_id,
            person=person,
            direction=direction,
            amount=Decimal(amount),
            currency="VND",
            date=today - timedelta(days=5),
        ).insert()
    seeded_funds = list(_FUNDS) + [(name, None, target, held, "VND") for name, target, held in case.funds]
    for name, emoji, target, held, currency in seeded_funds:
        await models.ExpenseGoal(
            user_id=user_id,
            name=name,
            emoji=emoji,
            currency=currency,
            target=Decimal(target),
            contributions=[models.Contribution(amount=Decimal(held), date=today - timedelta(days=5), note=None)],
        ).insert()
    # Habits is installed only for a case that seeds one (plan ruling 11).
    await UserApp.find(UserApp.user_id == user_id, UserApp.app_id == "habits").delete()
    if case.habits:
        await UserApp(user_id=user_id, app_id="habits").insert()
    habit_models = sys.modules["superin_apps.habits.service.models"]
    for name in case.habits:
        await habit_models.Habit(user_id=user_id, name=name).insert()
    for title, amount in case.incomes:
        await models.ExpenseIncome(
            user_id=user_id, amount=Decimal(amount), currency="VND", title=title, received_on=today
        ).insert()
    # Journal and Shopping are installed only for a case that seeds them, as Habits is (plan ruling 11).
    for app_id, seeds in (("journal", case.entries), ("shopping", case.items)):
        await UserApp.find(UserApp.user_id == user_id, UserApp.app_id == app_id).delete()
        if seeds:
            await UserApp(user_id=user_id, app_id=app_id).insert()
    journal_models = sys.modules["superin_apps.journal.service.models"]
    for text in case.entries:
        now = utc_now()
        await journal_models.Entry(
            user_id=user_id, text=text, mood="okay", day=today, created_at=now, updated_at=now
        ).insert()
    shopping_models = sys.modules["superin_apps.shopping.service.models"]
    for name, quantity in case.items:
        await shopping_models.ShoppingItem(user_id=user_id, name=name, quantity=quantity, aisle="dairy_eggs").insert()
    return {str(e.id) for e in seeded_expenses}


def _decimal(value) -> Decimal:
    # Mongo hands a Decimal back as Decimal128.
    return value.to_decimal() if hasattr(value, "to_decimal") else Decimal(str(value))


async def _state(db, user_id: str, seeded: set[str]) -> State:
    rows = await db["expenses.accounts"].find({"user_id": user_id}).to_list(None)
    expenses = await db["expenses.expenses"].find({"user_id": user_id}).to_list(None)
    added = [(e["amount"].to_decimal(), e["currency"]) for e in expenses if str(e["_id"]) not in seeded]
    loans = [
        Loan(
            r["person"],
            r["direction"],
            _decimal(r["amount"]),
            r["currency"],
            sum((_decimal(p["amount"]) for p in r.get("repayments", [])), Decimal(0)),
        )
        for r in await db["expenses.loans"].find({"user_id": user_id}).sort("created_at", 1).to_list(None)
    ]
    goal_rows = await db["expenses.goals"].find({"user_id": user_id}).sort("created_at", 1).to_list(None)
    funds = [
        Fund(
            r["name"],
            _decimal(r["target"]),
            sum((_decimal(p["amount"]) for p in r.get("contributions", [])), Decimal(0)),
            r.get("account_id") is not None,
            r["due"].date() if r.get("due") else None,
        )
        for r in goal_rows
    ]
    names = {str(r["_id"]): r["name"] for r in goal_rows}
    # "?" for a fund id no goal has: never a seeded name, so the check fails.
    added_from = [names.get(e["fund"], "?") if e.get("fund") else None for e in expenses if str(e["_id"]) not in seeded]
    income_rows = await db["expenses.incomes"].find({"user_id": user_id}).sort("_id", 1).to_list(None)
    incomes = [(_decimal(r["amount"]), r["currency"]) for r in income_rows]
    entries = [r["text"] for r in await db["journal.entries"].find({"user_id": user_id}).sort("_id", 1).to_list(None)]
    items = [
        (r["name"], r.get("quantity"))
        for r in await db["shopping.items"].find({"user_id": user_id}).sort("_id", 1).to_list(None)
    ]
    added_in = [e["category"] for e in expenses if str(e["_id"]) not in seeded]
    habits = []
    for r in await db["habits.habits"].find({"user_id": user_id}).sort("created_at", 1).to_list(None):
        checked = await db["habits.checkins"].count_documents({"user_id": user_id, "habit_id": str(r["_id"])})
        habits.append((r["name"], checked))
    return State(
        balances={r["name"]: r["balance"].to_decimal() for r in rows},
        added=added,
        accounts=len(rows),
        loans=loans,
        funds=funds,
        added_from=added_from,
        incomes=incomes,
        added_in=added_in,
        habits=habits,
        income_titles=[r["title"] for r in income_rows],
        entries=entries,
        items=items,
    )


async def main(runs: int, mongo: str, only: list[str]) -> None:
    settings = Settings(
        mongodb_uri=mongo,
        mongo_db=_DB,
        jwt_secret=_SECRET,
        fcm_enabled=False,
        fcm_credentials_path="",
        quota_premium_monthly=100_000,
    )
    app = create_app(settings=settings)
    async with LifespanManager(app) as manager:
        db = User.get_motor_collection().database
        await db.client.drop_database(_DB)
        user = await User(google_sub="routeval").insert()
        user_id = str(user.id)
        await UserApp(user_id=user_id, app_id="expenses").insert()
        await Entitlement(user_id=user_id, premium_until=utc_now() + timedelta(days=30)).insert()
        # The loader imported the plugin under this name when the app started.
        models = sys.modules["superin_apps.expenses.service.models"]
        headers = {"Authorization": f"Bearer {issue_access_token(user_id, _SECRET, 3600)}"}
        async with AsyncClient(transport=ASGITransport(app=manager.app), base_url="http://eval", timeout=120) as c:
            totals = {}
            for case in [k for k in CASES if not only or k.name in only]:
                passed = 0
                for _ in range(runs):
                    seeded = await _reset(db, models, user_id, case)
                    resp = await c.post(
                        "/v1/chat",
                        json={"message": case.message, "timezone": _ZONE, "clock": "12h"},
                        headers=headers,
                    )
                    events = [json.loads(line[6:]) for line in resp.text.splitlines() if line.startswith("data: ")]
                    called = [e["tool"] for e in events if e["type"] == "tool_started"]
                    reply = "".join(e.get("text") or "" for e in events if e["type"] == "text")
                    state = await _state(db, user_id, seeded)
                    ok = (
                        bool(events)
                        and events[-1]["type"] == "done"
                        and (case.must_call is None or case.must_call in called)
                        and not set(called) & set(case.must_not_call)
                        and case.check(state)
                        and (not case.asks or "?" in reply)
                    )
                    passed += ok
                    # A failure prints the whole reply: the cut one hides why it failed.
                    print(f"{'PASS' if ok else 'FAIL'} {case.name}: {called} {reply[:90] if ok else reply!r}")
                totals[case.name] = passed
            print()
            for name, passed in totals.items():
                print(f"{name:28} {passed}/{runs}")
            print(f"{'TOTAL':28} {sum(totals.values())}/{runs * len(totals)}")
        await db.client.drop_database(_DB)


if __name__ == "__main__":
    # Replies are Vietnamese: a Windows console's cp1252 stdout cannot print them.
    sys.stdout.reconfigure(encoding="utf-8")
    parser = argparse.ArgumentParser()
    parser.add_argument("--runs", type=int, default=5)
    parser.add_argument("--mongo", default="mongodb://localhost:27031")
    parser.add_argument("--only", nargs="*", default=[], help="case names to run; all when omitted")
    args = parser.parse_args()
    asyncio.run(main(args.runs, args.mongo, args.only))
