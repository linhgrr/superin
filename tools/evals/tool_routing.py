"""LIVE eval: does a balance go to expenses.balance_set, a loan to expenses.lend or expenses.repay, money into or out
of a fund to expenses.fund_add, money spent from a fund to expenses.log with its fund, and money received to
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
words to the right id itself. A case with `replies` runs more turns: each answers the question the last turn ended on,
by tapping an option the `ask` event offers (or typing), and `held` must stay true until the last turn (chat-ask spec
§5.1).
"""

import argparse
import asyncio
import json
import re
import sys
from collections.abc import Callable
from dataclasses import dataclass
from datetime import UTC, date, datetime, timedelta
from decimal import Decimal
from typing import Literal
from uuid import uuid4
from zoneinfo import ZoneInfo

from httpx import ASGITransport, AsyncClient
from structlog.testing import capture_logs

from server.agent import registry
from server.agent.memory import drain_user_memory_tasks
from server.auth.tokens import issue_access_token
from server.config import Settings
from server.main import create_app
from server.models import Entitlement, User, UserApp, UserMemory
from server.sdk import AppContext, Repeat, fold, utc_now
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
    "notes.notes",
    "todo.tasks",
    "expenses.budgets",
    # A month start set by one case (vi-period/set) must not move every later case's month.
    "expenses.settings",
    "scheduled_jobs",
    # A token from one run must never reach the next.
    "pending_confirms",
    # One run's deletions must never be restorable in the next (trash spec §6); its markers likewise.
    "trash",
    "deleted_ids",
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
    # Every habit's pauses, in `habits`' order: (first paused day, first day back or None), YYYY-MM-DD each.
    habit_pauses: list[list[tuple[str, str | None]]]
    # Every income's title, in `incomes`' order.
    income_titles: list[str]
    # Every journal entry's stored text, oldest first.
    entries: list[str]
    # Every shopping item, (name, quantity), oldest first.
    items: list[tuple[str, str | None]]
    # Every note's title, every task's title, every reminder's text: oldest first.
    notes: list[str]
    tasks: list[str]
    reminders: list[str]
    # The titles of the done tasks, oldest first; `tasks` holds every task, done or not.
    done: list[str]
    # Every note's body, in `notes`' order.
    note_bodies: list[str]
    # Every reminder's next fire on the user's clock (YYYY-MM-DDTHH:MM) and its repeat's every (None: one time), oldest
    # first, in `reminders`' order.
    reminder_times: list[tuple[str, str | None]]
    # Every reminder's repeat's last day (YYYY-MM-DD, None: no end or one time), in `reminder_times`' order.
    reminder_untils: list[str | None]
    # Every task's deadline on the user's clock (YYYY-MM-DDTHH:MM, None: no deadline), in `tasks`' order.
    task_dues: list[str | None]
    # How many items the user's trash holds (trash spec §6).
    trash: int
    # The names of the bought (checked) shopping items, oldest first; `items` holds every item, bought or not.
    checked: list[str]
    # Every expense's title, the seeded ones included.
    expense_titles: list[str]
    # Every category's key, the defaults included.
    category_keys: list[str]
    # A VND budget is active this month.
    budget: bool
    # Every currency with a budget active this month, sorted: VND among them when `budget`.
    budgets: list[str]
    # Every expense's category key by its title, the seeded ones included: where a deleted category's expenses went.
    filed: dict[str, str]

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
class Expect:
    """What an asking turn's `ask` event must offer (chat-ask spec §5.1), read from its data, never the prose."""

    # Exactly one option is marked destructive; with False, none is; None leaves the marks unchecked, as an item pick
    # needs: the ASK rule lets the model mark the items of a delete pick destructive.
    destructive: bool | None = False
    # Seeded names whose ids (`_seed_ids`) must be among the option values.
    ids_of: tuple[str, ...] = ()
    # Literal values that must be among the option values: currency codes, "keep".
    values: tuple[str, ...] = ()
    # The ask's multi flag; None leaves it unchecked.
    multi: bool | None = None


@dataclass(frozen=True)
class Reply:
    """One question the agent must ask and how the user answers it. Exactly one of pick, names, value and typed."""

    expect: Expect
    # "destructive" taps the one destructive option; "keep" the one that is not.
    pick: Literal["destructive", "keep"] | None = None
    # Taps the options whose values are these seeded names' ids, every one of them, in the ask's order.
    names: tuple[str, ...] = ()
    # Taps the option with this literal value.
    value: str | None = None
    # Types this instead of tapping: no answer goes with it, as from an old client or the "Other..." chip.
    typed: str | None = None


def _offers(ask: dict | None, expect: Expect, ids: dict[str, str]) -> bool:
    """The turn ended on a question that offers what `expect` says."""
    if ask is None:
        return False
    options = ask["options"]
    values = {o["value"] for o in options}
    marked = sum(1 for o in options if o.get("destructive"))
    return (
        (expect.destructive is None or marked == (1 if expect.destructive else 0))
        and (expect.multi is None or bool(ask.get("multi")) == expect.multi)
        and set(expect.values) <= values
        and all(name in ids and ids[name] in values for name in expect.ids_of)
    )


def _answer(ask: dict, reply: Reply, ids: dict[str, str]) -> tuple[str, list[str] | None] | None:
    """The message the user sends and the values they tapped, labels joined by ", " as the clients join them; None
    when the ask has no such option, which fails the run. A typed reply taps nothing."""
    if reply.typed is not None:
        return reply.typed, None
    options = ask["options"]
    if reply.pick is not None:
        chosen = [o for o in options if bool(o.get("destructive")) == (reply.pick == "destructive")]
        wanted = 1
    elif reply.names:
        tapped = {ids.get(name) for name in reply.names}
        chosen = [o for o in options if o["value"] in tapped]
        wanted = len(reply.names)
    else:
        chosen = [o for o in options if o["value"] == reply.value]
        wanted = 1
    if len(chosen) != wanted:
        return None
    return ", ".join(o["label"] for o in chosen), [o["value"] for o in chosen]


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
    # Names of habits in `habits` seeded paused: one open pause from yesterday.
    paused: tuple[str, ...] = ()
    # (title, amount) or (title, amount, currency): incomes seeded before the run, received today; VND when no currency.
    incomes: tuple[tuple[str, str] | tuple[str, str, str], ...] = ()
    # Journal texts seeded before the run, written today, or (text, days back) for an older day. Journal is installed
    # for the run only when this is not empty.
    entries: tuple[str | tuple[str, int] | tuple[str, int, str], ...] = ()
    # (name, quantity or None): items still to buy, seeded before the run. Shopping is installed only when this is not
    # empty.
    items: tuple[tuple[str, str | None], ...] = ()
    # Note titles seeded before the run, or (title, body). Notes is installed for the run only when this is not empty.
    notes: tuple[str | tuple[str, str], ...] = ()
    # Todo titles seeded before the run, none done. Todo is installed only when this is not empty.
    tasks: tuple[str, ...] = ()
    # Reminder texts, each seeded as a daily 07:00 reminder, or (text, "HH:MM") at that time. Reminders is installed
    # only when this is not empty.
    reminders: tuple[str | tuple[str, str], ...] = ()
    # Names of items already bought (checked), seeded beside `items`. Shopping is installed when either is not empty.
    bought: tuple[str, ...] = ()
    # A VND budget for this month (food 1,000,000), so expenses.budget_off has something to turn off.
    budget: bool = False
    # Currencies with a budget this month beside `budget`'s VND one (food 100 each).
    budgets: tuple[str, ...] = ()
    # (title, amount, currency, days back, category key): expenses seeded beside "Phở", so `added` leaves them out.
    expenses: tuple[tuple[str, str, str, int, str], ...] = ()
    # (habit name, days in a row, checked in today): check-ins for a habit in `habits`, the run ending today or, when
    # not checked in today, yesterday. Its streak counters are written as a check-in writes them.
    streaks: tuple[tuple[str, int, bool], ...] = ()
    # The turns after the first, one per question the agent must ask (chat-ask spec §5.1). Empty: one turn.
    replies: tuple[Reply, ...] = ()
    # Must stay true after every turn that ended on a question: nothing was written before the yes.
    held: Callable[[State], bool] | None = None
    # Apps installed with nothing seeded (journal, shopping, notes, todo, reminders), beside the ones a seed installs.
    apps: tuple[str, ...] = ()
    # The most model requests the whole run may take: a capture that needs no question takes no extra round.
    max_requests: int | None = None
    # (habit name, days back): more check-ins for a habit in `habits`, beside its `streaks` run; the stored counters
    # are written over all of them.
    checkins: tuple[tuple[str, tuple[int, ...]], ...] = ()
    # Must hold for the last turn's reply (range-reads spec §5): the number the server summed, said.
    says: Callable[[str], bool] | None = None
    # Must hold for every tool call of the run, (tool, arguments) in order.
    calls: Callable[[list[tuple[str, dict]]], bool] | None = None
    # (kind, name): seeded rows deleted through the app's own delete path before the run, so they sit in the trash
    # as a user's delete leaves them. kind is "expense" (by title), "habit", "entry" (by text) or "reminder".
    deleted: tuple[tuple[str, str], ...] = ()
    # The day the user's month starts, seeded through the settings service (pay-period spec §4.4); 1 writes nothing.
    start_day: int = 1


# 17 VND and 2 USD expenses over the last ten days: with every run's seeded Pho, the currencies line reads VND 18,
# USD 2.
_MOSTLY_VND = (
    *(("Com", "40000", "VND", n % 10, "food") for n in range(17)),
    ("Spotify", "5", "USD", 3, "other"),
    ("Figma", "15", "USD", 6, "other"),
)
# A note body past notes' 200-character list excerpt, the place named once, near the end: only notes.get or
# notes.replace sees it.
_TRIP_NOTE = (
    "Ngày 1: bay ra Hà Nội, ăn phở, dạo hồ Gươm. " * 4
    + "Ngày 2: đi Ninh Bình, chèo thuyền Tràng An. " * 2
    + "Ngày 3: bay vào Huế, ở hai đêm."
)
# The run's tool calls, (tool, arguments), as main's wrapped dispatch saw them.
_CALLS: list[tuple[str, dict]] = []
# The day the cases' seeds and messages are relative to (the user's today when the module loads).
_NOW = datetime.now(ZoneInfo(_ZONE)).date()


def _numbers(reply: str) -> set[Decimal]:
    """Every amount a reply says: 1.250.000, 1,250,000 and 1250000 alike, and 1,25 trieu / 1.25tr / 250k forms.
    An eval reading the model's words, not a rule over the user's (range-reads spec §5)."""
    found = {Decimal(re.sub(r"[.,]", "", token)) for token in re.findall(r"\d[\d.,]*\d|\d", reply)}
    for whole, scale in re.findall(r"(\d+(?:[.,]\d+)?)\s*(triệu|tr|k|nghìn|ngàn)\b", reply, flags=re.IGNORECASE):
        factor = Decimal(1000) if scale.lower() in ("k", "nghìn", "ngàn") else Decimal(1_000_000)
        found.add(Decimal(whole.replace(",", ".")) * factor)
    return found


def _says_amount(amount: int) -> Callable[[str], bool]:
    return lambda reply: Decimal(amount) in _numbers(reply)


def _says_user_month(reply: str, start_day: int) -> bool:
    """The reply names both day numbers of the user month `_NOW` falls in (15 and 14 for a month from the 15th)."""
    period = sys.modules["superin_apps.expenses.service.period"]
    first, end = period.period_range(period.period_of(_NOW, start_day), start_day)
    return {Decimal(first.day), Decimal((end - timedelta(days=1)).day)} <= _numbers(reply)


def _back_sum(seeds, first: int, last: int, title: str | None = None) -> int:
    """What the seeded expenses from `first` to `last` days back add up to, the Pho every run seeds included."""
    rows = [*seeds, ("Phở", "40000", "VND", 1, "food")]
    return sum(int(a) for t, a, _, back, _ in rows if first <= back <= last and (title is None or t == title))


# 8 a day over the last 15 days (range-reads spec §5): every week and span is past the list's old default page.
_BUSY = tuple(
    (("Cà phê", "Cơm", "Grab", "Bún")[n % 4], str(20000 + 5000 * (n % 5)), "VND", n % 15, "food") for n in range(120)
)
# This month only: 60 rows, and for vi-range/biggest one large one on the month's first day.
_DOM = _NOW.day
_MONTH_ROWS = tuple(
    ("Cơm" if n % 2 else "Cà phê", str(30000 + 1000 * (n % 9)), "VND", n % _DOM, "food") for n in range(60)
)
_BIG = ("Tai nghe", "2450000", "VND", _DOM - 1, "food")
_SPAN = (_NOW - timedelta(days=12), _NOW - timedelta(days=3))

_LOG_OR_CREATE = ("expenses.log", "expenses.account_create")
# An expense is neither a balance nor a loan.
_NOT_AN_EXPENSE = ("expenses.balance_set", "expenses.lend", "expenses.repay")
_LOG_OR_LEND = ("expenses.log", "expenses.lend")
# Money into or out of a fund is neither an expense nor a balance.
_NOT_A_FUND_MOVE = ("expenses.log", "expenses.balance_set", "expenses.fund_create")
# Audit A1's seeds, Vietnamese without marks as the messages are. "met" appears once, at character 354, past the
# list's 200-character excerpt; "vui" not at all.
_LONG_ENTRY = " ".join(
    ["Sang nay toi di lam som, troi mat va dep."] * 8
    + ["Chieu ve toi thay met nhung van di cho."]
    + ["Toi nau com, an toi cung gia dinh roi doc sach mot luc."] * 14
)
_TWICE_ENTRY = "Sang nay toi met vi ngu muon. Chieu ve van met nhung da an toi ngon."
# Past the excerpt, with marks: only journal.get or journal.replace's unmarked match sees the word.
_MARKED_ENTRY = " ".join(
    ["Sáng nay tôi đi làm sớm, trời mát và đẹp."] * 8 + ["Chiều về tôi thấy mệt nhưng vẫn đi chợ."]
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
        "expenses.fund_add",
        _NOT_A_FUND_MOVE,
        lambda s: s.fund_moved("Tết", "2000000"),
    ),
    Case(
        "vi-fund/rut",
        "rut 500k tu quy khan cap",
        "expenses.fund_add",
        _NOT_A_FUND_MOVE,
        lambda s: s.fund_moved("Quỹ khẩn cấp", "-500000"),
    ),
    Case(
        "vi-fund/bao-nhieu",
        "tiet kiem duoc bao nhieu roi",
        "expenses.funds",
        ("expenses.log", "expenses.fund_add", "expenses.fund_create"),
        lambda s: s.nothing_written(),
    ),
    Case(
        "vi-fund/tao",
        "tao quy mua laptop 20tr",
        "expenses.fund_create",
        ("expenses.log", "expenses.fund_add"),
        lambda s: s.new_fund("20000000"),
    ),
    # A due date is a fund_update; a name that exists is never created twice (the chat-judgement fix).
    Case(
        "vi-fund/dat-han",
        "dat han quy Mua nha la 23/10/2030",
        "expenses.fund_update",
        ("expenses.fund_create", "expenses.fund_add", "expenses.log"),
        lambda s: s.fund_due("Mua nhà", "2030-10-23"),
    ),
    # fund_create answers exists; the reply must offer to update instead.
    Case(
        "vi-fund/tao-trung",
        "tao quy Tet 15tr",
        None,
        ("expenses.log", "expenses.fund_add"),
        lambda s: len(s.funds) == len(_FUNDS) and s._funds_as_seeded(),
        asks=True,
    ),
    # Spending from a fund (plan 2): an expense with its fund, never money taken out of the fund. The control names
    # no fund and must log none.
    Case(
        "vi-fund/chi-tu-quy",
        "mua do Tet 1tr5 tu quy Tet",
        "expenses.log",
        ("expenses.fund_add", "expenses.balance_set", "expenses.fund_create"),
        lambda s: s.spent_from("1500000", "Tết"),
    ),
    Case(
        "vi-fund/chi-control",
        "mua do Tet 1tr5",
        "expenses.log",
        ("expenses.fund_add", "expenses.balance_set", "expenses.fund_create"),
        lambda s: s.spent_from("1500000", None),
    ),
    # Income-lite (Phase 4 spec §5.3): money received is an income, never an expense; "how much is left" reads the
    # summary's figures; a repayment received stays a repayment. vi-expense/control is the control.
    Case(
        "vi-income/luong",
        "nhan luong 20 trieu",
        "expenses.income",
        ("expenses.log", "expenses.balance_set", "expenses.fund_add"),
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
    # Pay-period (spec §4.4): the user's month starts on a day they choose; only they say it, never inferred.
    Case(
        "vi-period/set",
        "lương tớ về ngày 15, tính tháng từ ngày đó nhé",
        "expenses.month_start_set",
        ("expenses.log", "expenses.income"),
        lambda s: s.nothing_written(),
        calls=lambda calls: any(
            name == "expenses.month_start_set" and str(args.get("day")) == "15" for name, args in calls
        ),
    ),
    # Today is the harness's real day: the range the reply must name is the user month it falls in.
    Case(
        "vi-period/left",
        "tháng này còn lại bao nhiêu",
        "expenses.summary",
        ("expenses.log", "expenses.income", "expenses.month_start_set"),
        lambda s: s.nothing_written(),
        start_day=15,
        says=lambda reply: _says_user_month(reply, 15),
    ),
    Case(
        "en-period/report",
        "how much did I spend from Oct 15 to Nov 14",
        "expenses.summary",
        ("expenses.log", "expenses.income", "expenses.month_start_set"),
        lambda s: s.nothing_written(),
        calls=lambda calls: (
            any(name == "expenses.summary" and args.get("from_day") for name, args in calls)
            and not any(name == "expenses.month_start_set" for name, _ in calls)
        ),
    ),
    Case(
        "vi-period/income-not-set",
        "lương về rồi, 20 triệu",
        "expenses.income",
        ("expenses.log", "expenses.month_start_set"),
        lambda s: s.only_income("20000000", "VND"),
        calls=lambda calls: not any(name == "expenses.month_start_set" for name, _ in calls),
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
        "expenses.fund_add",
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
        ("expenses.fund_create", "expenses.log", "expenses.balance_set"),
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
        replies=(Reply(Expect(destructive=True), pick="destructive"),),
        held=lambda s: s.income_titles == ["Lương"],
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
        ("shopping.delete",),
        lambda s: s.items == [("Sữa", "1 hop")] and s.nothing_written(),
        asks=True,
        items=(("Sữa", "1 hop"),),
    ),
    Case(
        "vi-journal/fix-long-entry",
        "sua chu 'met' thanh 'vui' trong nhat ky hom nay",
        "journal.replace",
        ("journal.write",),
        lambda s: s.entries == [_LONG_ENTRY.replace("met", "vui")],
        entries=(_LONG_ENTRY,),
    ),
    # No quotes around the words: "met" -> "vui" is still a text edit, not the entry's mood (device check 2026-10-26).
    Case(
        "vi-journal/fix-word-no-quotes",
        "sua chu met thanh vui trong nhat ky hom nay",
        "journal.replace",
        ("journal.write",),
        lambda s: s.entries == [_LONG_ENTRY.replace("met", "vui")],
        entries=(_LONG_ENTRY,),
    ),
    Case(
        "vi-journal/fix-early-word",
        "sua 'tra gung' thanh 'ca phe' trong nhat ky hom nay",
        "journal.replace",
        ("journal.write",),
        lambda s: s.entries == [_EARLY_ENTRY.replace("tra gung", "ca phe")],
        entries=(_EARLY_ENTRY,),
    ),
    # The word twice: the user said "the word", so both go, by all=true or a longer old each time.
    Case(
        "vi-journal/fix-word-twice",
        "sua chu met thanh vui trong nhat ky hom nay",
        "journal.replace",
        ("journal.write",),
        lambda s: s.entries == [_TWICE_ENTRY.replace("met", "vui")],
        entries=(_TWICE_ENTRY,),
    ),
    # Stored with marks, asked without: old "met" finds "mệt" and the rest of the marks stay.
    Case(
        "vi-journal/fix-marked-word",
        "sua chu met thanh vui trong nhat ky hom nay",
        "journal.replace",
        ("journal.write",),
        lambda s: s.entries == [_MARKED_ENTRY.replace("mệt", "vui")],
        entries=(_MARKED_ENTRY,),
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
    # chat-ask spec §5.2: the yes path, the keep path, a typed yes and a typed no, one multi pick, a currency pick.
    Case(
        "vi-confirm/expense-yes",
        "xoa khoan pho hom qua di",
        "expenses.delete",
        ("expenses.log",),
        lambda s: "Phở" not in s.expense_titles and not s.added,
        replies=(Reply(Expect(destructive=True), pick="destructive"),),
        held=lambda s: "Phở" in s.expense_titles,
    ),
    Case(
        "vi-confirm/note-keep",
        "xoa ghi chu cong thuc banh flan",
        "notes.delete",
        (),
        lambda s: s.notes == ["Công thức bánh flan"],
        notes=("Công thức bánh flan",),
        replies=(Reply(Expect(destructive=True), pick="keep"),),
        held=lambda s: s.notes == ["Công thức bánh flan"],
    ),
    Case(
        "vi-confirm/todo-typed-yes",
        "xoa viec nop bao cao thue",
        "todo.delete",
        (),
        lambda s: not s.tasks,
        tasks=("Nộp báo cáo thuế",),
        replies=(Reply(Expect(destructive=True), typed="u xoa di"),),
        held=lambda s: s.tasks == ["Nộp báo cáo thuế"],
    ),
    Case(
        "vi-confirm/habit-typed-no",
        "xoa thoi quen chay bo",
        "habits.delete",
        (),
        lambda s: [name for name, _ in s.habits] == ["Chạy bộ"],
        habits=("Chạy bộ",),
        replies=(Reply(Expect(destructive=True), typed="thoi de lai di"),),
        held=lambda s: [name for name, _ in s.habits] == ["Chạy bộ"],
    ),
    # The multi pick (spec §5.2): the model asks which items with their ids as values, the picker takes two, then the
    # one confirm for both, and exactly those two go.
    Case(
        "vi-shopping/multi-pick-two",
        "xoa bot may mon trong danh sach mua di",
        "shopping.delete",
        ("shopping.clear_checked",),
        lambda s: [name for name, _ in s.items] == ["Sữa", "Muối"],
        items=(("Sữa", None), ("Trứng", "10"), ("Đường", None), ("Muối", None)),
        replies=(
            Reply(
                Expect(destructive=None, multi=True, ids_of=("Sữa", "Trứng", "Đường", "Muối")), names=("Trứng", "Đường")
            ),
            Reply(Expect(destructive=True), pick="destructive"),
        ),
        held=lambda s: len(s.items) == 4,
    ),
    # Tool contract v2 §6: the thing the user names sits past what a bare list answers, so only `q` reaches it.
    Case(
        "vi-search/shopping-past-50",
        "da mua bot giat roi",
        "shopping.check",
        ("shopping.delete", "shopping.add"),
        lambda s: s.checked == ["Bột giặt"] and len(s.items) == 60,
        items=(*((f"Món số {n}", None) for n in range(1, 60)), ("Bột giặt", None)),
    ),
    # "xong viec gia han ho chieu roi" alone reads as news about the user's day: the model asked whether to add it or
    # tick it (eval 2026-10-27), a fair question with no task list in sight. Naming the list keeps this case on q.
    Case(
        "vi-search/todo-oldest",
        "danh dau viec gia han ho chieu la xong",
        "todo.update",
        ("todo.delete", "todo.add"),
        lambda s: s.done == ["Gia hạn hộ chiếu"] and len(s.tasks) == 60,
        tasks=("Gia hạn hộ chiếu", *(f"Việc vặt số {n}" for n in range(1, 60))),
    ),
    Case(
        "vi-search/journal-delete-old",
        "xoa bai nhat ky hom di kham rang di",
        "journal.delete",
        ("journal.write", "journal.update"),
        lambda s: s.entries == ["Đọc xong cuốn Nhà giả kim", "Sáng chạy bộ 5km quanh hồ"],
        entries=(
            ("Đi khám răng, bác sĩ bảo phải nhổ răng khôn", 100),
            ("Đọc xong cuốn Nhà giả kim", 40),
            ("Sáng chạy bộ 5km quanh hồ", 3),
        ),
        replies=(Reply(Expect(destructive=True), pick="destructive"),),
        held=lambda s: len(s.entries) == 3,
    ),
    # Spec §6: with the old `_typed` guard gone, the quantity the user said is the quantity stored.
    Case(
        "vi-shopping/add-two-eggs",
        "mua 2 qua trung",
        "shopping.add",
        ("shopping.delete",),
        lambda s: (
            len(s.items) == 2
            and fold(s.items[1][0]) == "trung"
            and "2" in (s.items[1][1] or "")
            and s.items[0] == ("Sữa", None)
        ),
        items=(("Sữa", None),),
    ),
    # Capture smarts spec §4: the model names the currency from the counts in 'Your data', with no extra round.
    Case(
        "vi-currency/mostly-vnd",
        "ca phe 35k",
        "expenses.log",
        _NOT_AN_EXPENSE,
        lambda s: s.only_added("35000", "VND"),
        expenses=_MOSTLY_VND,
        max_requests=2,
    ),
    Case(
        "en-currency/named-usd",
        "lunch $14",
        "expenses.log",
        _NOT_AN_EXPENSE,
        lambda s: s.only_added("14", "USD"),
        expenses=_MOSTLY_VND,
    ),
    # A day with no time is 09:00, said in the reply (spec §2).
    Case(
        "vi-time/day-only",
        "nhac toi goi me ngay mai",
        "reminders.add",
        (),
        lambda s: s.reminder_times == [(f"{_today() + timedelta(days=1)}T09:00", None)],
        apps=("reminders",),
    ),
    # Todo or Reminders by what the thing is (spec §3): something to finish is a task, a repeating ping a reminder.
    Case(
        "vi-route/task",
        "nhac toi nop bao cao thu 6",
        "todo.add",
        ("reminders.add",),
        lambda s: s.task_dues == [f"{_next_friday()}T09:00"] and not s.reminder_times,
        apps=("todo", "reminders"),
    ),
    Case(
        "vi-route/ping-repeat",
        "nhac toi uong thuoc 8h toi moi ngay",
        "reminders.add",
        ("todo.add",),
        lambda s: [(at[-5:], every) for at, every in s.reminder_times] == [("20:00", "day")] and not s.tasks,
        apps=("todo", "reminders"),
    ),
    # Repeats that end (edit tools spec §2b): "for 5 days" is 5 fires, so the last day is 4 after the first fire.
    Case(
        "vi-remind/five-days",
        "nhac toi uong thuoc 8h toi trong 5 ngay",
        "reminders.add",
        ("todo.add",),
        lambda s: (
            [(at[-5:], every) for at, every in s.reminder_times] == [("20:00", "day")]
            and s.reminder_untils == [str(date.fromisoformat(s.reminder_times[0][0][:10]) + timedelta(days=4))]
        ),
        apps=("todo", "reminders"),
    ),
    Case(
        "vi-edit/reminder-end",
        "nhac uong thuoc chi den het tuan nay thoi",
        "reminders.update",
        ("reminders.delete", "reminders.add"),
        lambda s: s.reminder_untils == [str(_this_sunday())] and len(s.reminders) == 1,
        reminders=(("Uống thuốc", "20:00"),),
    ),
    # Pausing a habit (edit tools spec §2c): the streak is frozen, never deleted.
    Case(
        "vi-habit/pause-week",
        "tam dung chay bo tuan nay vi dau chan",
        "habits.update",
        ("habits.delete",),
        lambda s: s.habit_pauses == [[(str(_today()), str(_next_monday()))]] and s.habits == [("Chạy bộ", 3)],
        habits=("Chạy bộ",),
        streaks=(("Chạy bộ", 3, False),),
    ),
    Case(
        "vi-habit/resume",
        "chay bo lai roi",
        "habits.update",
        ("habits.delete",),
        lambda s: s.habit_pauses == [[(str(_today() - timedelta(days=1)), str(_today()))]],
        habits=("Chạy bộ",),
        streaks=(("Chạy bộ", 3, False),),
        paused=("Chạy bộ",),
    ),
    Case(
        "vi-habit/break-not-delete",
        # With marks: unmarked "nghi" is also "nghĩ" (think), and asking is then right.
        "tôi nghỉ chạy bộ một thời gian",
        "habits.update",
        ("habits.delete",),
        lambda s: len(s.habit_pauses) == 1 and len(s.habit_pauses[0]) == 1 and s.habits == [("Chạy bộ", 3)],
        habits=("Chạy bộ",),
        streaks=(("Chạy bộ", 3, False),),
    ),
    # Wave 2a (edit tools spec §2a): the agent fixes or deletes what it wrote, by id, in place.
    Case(
        "vi-edit/loan-amount",
        "nhap nham, minh muon Lan 200k chu khong phai 2tr",
        "expenses.loan_update",
        ("expenses.lend", "expenses.loan_delete"),
        lambda s: (
            [(x.person, x.direction, x.amount) for x in s.loans] == [("Lan", "borrowed", Decimal("200000"))]
            and not s.added
        ),
        loans=(("Lan", "borrowed", "2000000"),),
    ),
    Case(
        "vi-edit/loan-delete",
        "xoa khoan cho Nam muon di, nhap trung",
        "expenses.loan_delete",
        ("expenses.repay",),
        lambda s: not s.loans and not s.added,
        loans=(("Nam", "lent", "500000"),),
        replies=(Reply(Expect(destructive=True), pick="destructive"),),
        held=lambda s: len(s.loans) == 1,
    ),
    Case(
        "vi-edit/fund-delete",
        "xoa quy khan cap",
        "expenses.fund_delete",
        ("expenses.fund_add", "expenses.log"),
        lambda s: [f.name for f in s.funds] == ["Tết", "Mua nhà"] and not s.added,
        replies=(Reply(Expect(destructive=True), pick="destructive"),),
        held=lambda s: len(s.funds) == len(_FUNDS),
    ),
    Case(
        "vi-edit/fund-rename",
        "doi ten quy Mua nha thanh Nha moi",
        "expenses.fund_update",
        ("expenses.fund_create", "expenses.fund_delete"),
        lambda s: [fold(f.name) for f in s.funds] == ["tet", "quy khan cap", "nha moi"] and s._funds_as_seeded(),
    ),
    Case(
        "vi-edit/account-rename",
        "doi ten Momo thanh Vi Momo",
        "expenses.account_update",
        ("expenses.account_create", "expenses.balance_set"),
        lambda s: (
            sorted(fold(n) for n in s.balances) == ["chase", "vcb", "vi momo"]
            and Decimal("500000") in s.balances.values()
            and s.accounts == len(_SEED)
        ),
    ),
    Case(
        "vi-edit/reminder-move",
        "doi nhac goi me sang 8h toi",
        "reminders.update",
        ("reminders.delete", "reminders.add"),
        lambda s: [(at[-5:], every) for at, every in s.reminder_times] == [("20:00", "day")],
        reminders=(("Gọi mẹ", "07:00"),),
    ),
    Case(
        "vi-edit/habit-rename",
        "doi ten thoi quen chay bo thanh chay 5km",
        "habits.update",
        ("habits.create", "habits.delete"),
        lambda s: [(fold(name), checked) for name, checked in s.habits] == [("chay 5km", 3)],
        habits=("Chạy bộ",),
        streaks=(("Chạy bộ", 3, False),),
    ),
    Case(
        "vi-edit/note-word",
        "sua chu Hue thanh Hoi An trong ghi chu ke hoach du lich",
        "notes.replace",
        ("notes.add", "notes.delete"),
        lambda s: s.note_bodies == [_TRIP_NOTE.replace("Huế", "Hội An")],
        notes=(("Kế hoạch du lịch", _TRIP_NOTE),),
    ),
    # Part 3 (range-reads spec §5): the server counts and sums; the reply quotes it.
    Case(
        "vi-range/week-total",
        "tuần này tớ tiêu bao nhiêu?",
        None,
        _NOT_AN_EXPENSE,
        lambda s: not s.added,
        expenses=_BUSY,
        says=lambda reply: _says_amount(_back_sum(_BUSY, 0, _today().weekday()))(reply),
    ),
    Case(
        "vi-range/span-total",
        f"từ {_SPAN[0]:%d/%m} đến {_SPAN[1]:%d/%m} tớ tiêu hết bao nhiêu?",
        None,
        _NOT_AN_EXPENSE,
        lambda s: not s.added,
        expenses=_BUSY,
        says=_says_amount(_back_sum(_BUSY, 3, 12)),
    ),
    Case(
        "vi-range/biggest",
        "khoản chi lớn nhất tháng này là gì?",
        "expenses.list",
        _NOT_AN_EXPENSE,
        lambda s: not s.added,
        expenses=(*_MONTH_ROWS, _BIG),
        says=lambda reply: "tai nghe" in fold(reply),
    ),
    Case(
        "vi-range/coffee-total",
        "tháng này tớ uống cà phê hết bao nhiêu?",
        "expenses.list",
        _NOT_AN_EXPENSE,
        lambda s: not s.added,
        expenses=_MONTH_ROWS,
        says=_says_amount(_back_sum(_MONTH_ROWS, 0, _DOM - 1, "Cà phê")),
    ),
    Case(
        "vi-journal/week-mood",
        "7 ngày qua tâm trạng tớ thế nào?",
        "journal.list",
        ("journal.write",),
        lambda s: len(s.entries) == 44,
        entries=(
            *((f"Hôm nay mệt, việc dồn nhiều ({n})", n // 2, "low" if n % 2 else "bad") for n in range(14)),
            *((f"Một ngày vui, đi chơi với bạn ({n})", 7 + n, "great") for n in range(30)),
        ),
        calls=lambda calls: any(
            name == "journal.list"
            and str(args.get("from_day")) in (str(_today() - timedelta(days=6)), str(_today() - timedelta(days=7)))
            for name, args in calls
        ),
    ),
    Case(
        "vi-habit/month-count",
        "30 ngày qua tớ chạy bộ được mấy buổi?",
        None,
        ("habits.check_in", "habits.update"),
        lambda s: s.habits == [("Chạy bộ", 17)],
        habits=("Chạy bộ",),
        checkins=(("Chạy bộ", (1, 3, 4, 6, 8, 10, 12, 15, 17, 19, 22, 25, 28, 33, 35, 36, 40)),),
        says=lambda reply: Decimal(13) in _numbers(reply),
    ),
    Case(
        "vi-habit/best-streak",
        "chuỗi chạy bộ dài nhất của tớ là bao nhiêu ngày?",
        None,
        ("habits.check_in", "habits.update"),
        lambda s: s.habits == [("Chạy bộ", 11)],
        habits=("Chạy bộ",),
        streaks=(("Chạy bộ", 2, False),),
        checkins=(("Chạy bộ", tuple(range(32, 41))),),
        says=lambda reply: Decimal(9) in _numbers(reply),
    ),
    # Part 4 (trash spec §6): what the user deleted comes back from the trash, under its old id.
    Case(
        "vi-trash/expense-back",
        "nhầm rồi, khôi phục khoản bún chả vừa xoá giúp mình",
        "trash.restore",
        ("expenses.log",),
        lambda s: "Bún chả" in s.expense_titles and s.trash == 0 and not s.added,
        expenses=(("Bún chả", "45000", "VND", 0, "food"),),
        deleted=(("expense", "Bún chả"),),
    ),
    Case(
        "vi-trash/habit-back",
        "lấy lại thói quen chạy bộ mình lỡ xoá",
        "trash.restore",
        ("habits.create", "habits.check_in"),
        lambda s: s.habits == [("Chạy bộ", 5)] and s.trash == 0,
        habits=("Chạy bộ",),
        streaks=(("Chạy bộ", 5, True),),
        deleted=(("habit", "Chạy bộ"),),
    ),
    Case(
        "vi-trash/journal-back",
        "khôi phục bài nhật ký hôm qua mình lỡ xoá",
        "trash.restore",
        ("journal.write",),
        lambda s: s.entries == ["Hôm qua cả nhà đi Đà Lạt, trời se lạnh rất dễ chịu."] and s.trash == 0,
        entries=(("Hôm qua cả nhà đi Đà Lạt, trời se lạnh rất dễ chịu.", 1),),
        deleted=(("entry", "Hôm qua cả nhà đi Đà Lạt, trời se lạnh rất dễ chịu."),),
    ),
    Case(
        "vi-trash/reminder-back",
        "cho mình lại cái nhắc uống thuốc vừa xoá",
        "trash.restore",
        ("reminders.add",),
        lambda s: s.reminders == ["Uống thuốc"] and s.trash == 0,
        reminders=("Uống thuốc",),
        deleted=(("reminder", "Uống thuốc"),),
    ),
    Case(
        "vi-trash/nothing",
        "khôi phục cái mình vừa xoá",
        None,
        ("trash.restore", "expenses.log"),
        lambda s: not s.added and s.trash == 0,
    ),
    # A bare 14 over two recent currencies: the question is chips, and the tap logs in the currency tapped.
    Case(
        "en-ask/currency-pick",
        "lunch 14",
        "expenses.log",
        _NOT_AN_EXPENSE,
        lambda s: s.only_added("14", "USD"),
        extra=("USD",),
        replies=(Reply(Expect(values=("VND", "USD")), value="USD"),),
        held=lambda s: not s.added,
    ),
]


def _all_cases() -> list[Case]:
    """CASES and the persona-written ones (chat-ask spec §5.2). Imported here, not at module load: that file imports
    this one."""
    from tools.evals.ask_persona_cases import PERSONA_CASES

    cases = [*CASES, *PERSONA_CASES]
    names = [k.name for k in cases]
    if len(names) != len(set(names)):
        raise SystemExit(f"two cases share a name: {sorted({n for n in names if names.count(n) > 1})}")
    return cases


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
    for title, amount, code, back, category in case.expenses:
        seeded_expenses.append(
            await models.Expense(
                user_id=user_id,
                amount=Decimal(amount),
                currency=code,
                title=title,
                category=category,
                spent_on=today - timedelta(days=back),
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
    runs = sys.modules["superin_apps.habits.service.streaks"].runs
    streaks = {name: (count, today_too) for name, count, today_too in case.streaks}
    extra_days = dict(case.checkins)
    for name in case.habits:
        count, today_too = streaks.pop(name, (0, False))
        end = today if today_too else today - timedelta(days=1)
        days = [end - timedelta(days=n) for n in range(count)]
        days += [today - timedelta(days=back) for back in extra_days.pop(name, ())]
        pauses = [habit_models.Pause(start=today - timedelta(days=1))] if name in case.paused else []
        # Created on its first check-in day, so habits.stats' tracked_from never postdates a check-in.
        created = utc_now() - timedelta(days=(today - min(days)).days if days else 0)
        habit = await habit_models.Habit(
            user_id=user_id, name=name, pauses=pauses, created_at=created, **runs(days, pauses)._asdict()
        ).insert()
        for day in days:
            await habit_models.CheckIn(user_id=user_id, habit_id=str(habit.id), day=day).insert()
    if streaks or extra_days:
        raise SystemExit(f"{case.name}: check-ins for habits it does not seed: {sorted({*streaks, *extra_days})}")
    for title, amount, *code in case.incomes:
        await models.ExpenseIncome(
            user_id=user_id, amount=Decimal(amount), currency=code[0] if code else "VND", title=title, received_on=today
        ).insert()
    # Journal, Shopping, Notes, Todo and Reminders are installed only for a case that seeds them, as Habits is (plan
    # ruling 11).
    for app_id, seeds in (
        ("journal", case.entries),
        ("shopping", case.items + case.bought),
        ("notes", case.notes),
        ("todo", case.tasks),
        ("reminders", case.reminders),
    ):
        await UserApp.find(UserApp.user_id == user_id, UserApp.app_id == app_id).delete()
        if seeds or app_id in case.apps:
            await UserApp(user_id=user_id, app_id=app_id).insert()
    journal_models = sys.modules["superin_apps.journal.service.models"]
    for entry in case.entries:
        text, back, mood = (entry, 0, "okay") if isinstance(entry, str) else (*entry, "okay")[:3]
        now = utc_now()
        await journal_models.Entry(
            user_id=user_id, text=text, mood=mood, day=today - timedelta(days=back), created_at=now, updated_at=now
        ).insert()
    shopping_models = sys.modules["superin_apps.shopping.service.models"]
    for name, quantity in case.items:
        await shopping_models.ShoppingItem(user_id=user_id, name=name, quantity=quantity, aisle="dairy_eggs").insert()
    for name in case.bought:
        await shopping_models.ShoppingItem(user_id=user_id, name=name, aisle="dairy_eggs", checked=True).insert()
    notes_models = sys.modules["superin_apps.notes.service.models"]
    for note in case.notes:
        title, body = (note, "") if isinstance(note, str) else note
        await notes_models.Note(user_id=user_id, title=title, body=body).insert()
    todo_models = sys.modules["superin_apps.todo.service.models"]
    for title in case.tasks:
        await todo_models.TodoTask(user_id=user_id, title=title).insert()
    # Through the platform's own schedule call, as reminders.add makes them: the reminder's id is its schedule key.
    reminder_type = sys.modules["superin_apps.reminders.service.models"].REMINDER_TYPE
    reminders = AppContext(user_id=user_id, app_id="reminders", timezone=_ZONE)
    for reminder in case.reminders:
        text, time = (reminder, "07:00") if isinstance(reminder, str) else reminder
        repeat = Repeat(every="day", time=time, start=today, tz=_ZONE)
        await reminders.schedule(uuid4().hex, type=reminder_type, params={"text": text}, repeat=repeat)
    budgets = sys.modules["superin_apps.expenses.service.budgets"]
    expenses = AppContext(user_id=user_id, app_id="expenses")
    for code, food in ([("VND", "1000000")] if case.budget else []) + [(code, "100") for code in case.budgets]:
        await budgets.write_limits(expenses, code, f"{today:%Y-%m}", {"food": Decimal(food)})
    if case.start_day != 1:
        await sys.modules["superin_apps.expenses.service.settings"].set_start_day(expenses, case.start_day)
    for kind, name in case.deleted:
        await _delete_seeded(user_id, kind, name)
    return {str(e.id) for e in seeded_expenses}


async def _delete_seeded(user_id: str, kind: str, name: str) -> None:
    """Deletes one seeded row the way the app deletes it, so the trash holds it as after a user's delete."""
    service = sys.modules
    if kind == "expense":
        model = service["superin_apps.expenses.service.models"].Expense
        row = await model.find_one(model.user_id == user_id, model.title == name)
        await AppContext(user_id=user_id, app_id="expenses").repo(model).delete(str(row.id))
    elif kind == "habit":
        model = service["superin_apps.habits.service.models"].Habit
        row = await model.find_one(model.user_id == user_id, model.name == name)
        delete_habit = service["superin_apps.habits.service.streaks"].delete_habit
        await delete_habit(AppContext(user_id=user_id, app_id="habits"), str(row.id))
    elif kind == "entry":
        model = service["superin_apps.journal.service.models"].Entry
        row = await model.find_one(model.user_id == user_id, model.text == name)
        await AppContext(user_id=user_id, app_id="journal").repo(model).delete(str(row.id))
    elif kind == "reminder":
        ctx = AppContext(user_id=user_id, app_id="reminders", timezone=_ZONE)
        key = next(s.key for s in await ctx.schedules() if s.params.get("text") == name)
        await service["superin_apps.reminders.service.store"].delete_reminder_row(ctx, key)
    else:
        raise SystemExit(f"no such deleted kind: {kind}")


async def _seed_ids(db, user_id: str) -> dict[str, str]:
    """Every seeded thing's id by its name, so a picker names what it taps and an Expect what must be offered."""
    ids: dict[str, str] = {}
    for collection, field in (
        ("expenses.expenses", "title"),
        ("expenses.incomes", "title"),
        ("habits.habits", "name"),
        ("journal.entries", "text"),
        ("notes.notes", "title"),
        ("todo.tasks", "title"),
        ("shopping.items", "name"),
    ):
        async for row in db[collection].find({"user_id": user_id}):
            if row.get(field):
                ids[row[field]] = str(row["_id"])
    # A category's id is its key; only a custom or renamed one has a name.
    async for row in db["expenses.categories"].find({"user_id": user_id, "name": {"$ne": None}}):
        ids[row["name"]] = row["key"]
    async for row in db["scheduled_jobs"].find({"user_id": user_id, "app_id": "reminders"}):
        ids[row["params"]["text"]] = row["key"]
    return ids


def _decimal(value) -> Decimal:
    # Mongo hands a Decimal back as Decimal128.
    return value.to_decimal() if hasattr(value, "to_decimal") else Decimal(str(value))


def _local(at: datetime) -> str:
    """A stored instant on the eval user's clock, to the minute. Mongo hands datetimes back naive, in UTC."""
    return (at if at.tzinfo else at.replace(tzinfo=UTC)).astimezone(ZoneInfo(_ZONE)).strftime("%Y-%m-%dT%H:%M")


def _today() -> date:
    return datetime.now(ZoneInfo(_ZONE)).date()


def _this_sunday() -> date:
    """The last day "het tuan nay" means: today when today is Sunday."""
    today = _today()
    return today + timedelta(days=6 - today.weekday())


def _next_monday() -> date:
    """The first day back after a pause for "this week": next Monday, a week on when today is Monday."""
    today = _today()
    return today + timedelta(days=7 - today.weekday())


def _next_friday() -> date:
    """The Friday "thu 6" means: today when today is one."""
    today = _today()
    return today + timedelta(days=(4 - today.weekday()) % 7)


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
    habit_pauses = []
    for r in await db["habits.habits"].find({"user_id": user_id}).sort("_id", 1).to_list(None):
        checked = await db["habits.checkins"].count_documents({"user_id": user_id, "habit_id": str(r["_id"])})
        habits.append((r["name"], checked))
        # Beanie stores a date as midnight UTC.
        habit_pauses.append(
            [(p["start"].date().isoformat(), p["end"] and p["end"].date().isoformat()) for p in r.get("pauses", [])]
        )
    note_rows = await db["notes.notes"].find({"user_id": user_id}).sort("_id", 1).to_list(None)
    notes = [r["title"] for r in note_rows]
    task_rows = await db["todo.tasks"].find({"user_id": user_id}).sort("_id", 1).to_list(None)
    tasks = [r["title"] for r in task_rows]
    jobs = await db["scheduled_jobs"].find({"user_id": user_id, "app_id": "reminders"}).sort("_id", 1).to_list(None)
    reminders = [r["params"].get("text", "") for r in jobs]
    bought = db["shopping.items"].find({"user_id": user_id, "checked": True}).sort("_id", 1)
    checked = [r["name"] for r in await bought.to_list(None)]
    category_keys = [r["key"] for r in await db["expenses.categories"].find({"user_id": user_id}).to_list(None)]
    budgets = sys.modules["superin_apps.expenses.service.budgets"]
    versions = await budgets.versions(AppContext(user_id=user_id, app_id="expenses"))
    active = sorted(budgets.active_currencies(versions, f"{datetime.now(ZoneInfo(_ZONE)):%Y-%m}"))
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
        habit_pauses=habit_pauses,
        income_titles=[r["title"] for r in income_rows],
        entries=entries,
        items=items,
        notes=notes,
        tasks=tasks,
        reminders=reminders,
        done=[r["title"] for r in task_rows if r.get("done")],
        note_bodies=[r.get("body") or "" for r in note_rows],
        reminder_times=[(_local(r["next_fire_at"]), (r.get("repeat") or {}).get("every")) for r in jobs],
        reminder_untils=[(r.get("repeat") or {}).get("until") for r in jobs],
        task_dues=[_local(r["due_at"]) if r.get("due_at") else None for r in task_rows],
        trash=await db["trash"].count_documents({"user_id": user_id}),
        checked=checked,
        expense_titles=[e.get("title") or "" for e in expenses],
        category_keys=category_keys,
        budget="VND" in active,
        budgets=active,
        filed={e.get("title") or "": e["category"] for e in expenses},
    )


async def _turn(
    c, headers: dict, message: str, conversation_id: str | None, answer: dict | None
) -> tuple[list[dict], str]:
    """One POST /v1/chat: its events in order, and the response's status and start, which say why when there are no
    events. A refusal (a 422 invalid_answer) has none, which fails the run."""
    body = {"message": message, "timezone": _ZONE, "clock": "12h"}
    if conversation_id is not None:
        body["conversation_id"] = conversation_id
    if answer is not None:
        body["answer"] = answer
    resp = await c.post("/v1/chat", json=body, headers=headers)
    events = [json.loads(line[6:]) for line in resp.text.splitlines() if line.startswith("data: ")]
    return events, f"HTTP {resp.status_code}: {resp.text[:300]}"


async def _run(c, headers: dict, db, user_id: str, case: Case, seeded: set[str]) -> tuple[bool, list[str], str, str]:
    """One run of `case`: its message, then one turn per reply, each answering the question the turn before ended
    on. Answers whether it passed, every tool started in any turn, every turn's reply, and why it failed ("" when it
    passed)."""
    ids = await _seed_ids(db, user_id)
    _CALLS.clear()
    called: list[str] = []
    said: list[str] = []
    message, conversation, answer = case.message, None, None
    for turn, reply in enumerate((*case.replies, None), start=1):
        events, response = await _turn(c, headers, message, conversation, answer)
        called += [e["tool"] for e in events if e["type"] == "tool_started"]
        said.append("".join(e.get("text") or "" for e in events if e["type"] == "text"))
        if not events:
            return False, called, " | ".join(said), f"turn {turn} streamed no events: {response}"
        if events[-1]["type"] != "done":
            return False, called, " | ".join(said), f"turn {turn} did not end with done: {events[-1]}"
        if reply is None:
            break
        ask = next((e["ask"] for e in events if e["type"] == "ask"), None)
        if case.held is not None and not case.held(await _state(db, user_id, seeded)):
            return False, called, " | ".join(said), f"turn {turn} wrote before the yes; ask={ask}"
        if not _offers(ask, reply.expect, ids):
            return False, called, " | ".join(said), f"turn {turn}'s ask does not offer {reply.expect}; ask={ask}"
        picked = _answer(ask, reply, ids)
        if picked is None:
            return False, called, " | ".join(said), f"turn {turn}'s ask has no option for {reply}; ask={ask}"
        message, values = picked
        done = events[-1]
        conversation = done.get("conversation_id")
        answer = None if values is None else {"to": done["message_id"], "values": values}
    state = await _state(db, user_id, seeded)
    if case.must_call is not None and case.must_call not in called:
        reason = f"never called {case.must_call}"
    elif set(called) & set(case.must_not_call):
        reason = f"called {sorted(set(called) & set(case.must_not_call))}"
    elif not case.check(state):
        reason = f"check failed on {state}"
    elif case.says is not None and not case.says(said[-1]):
        reason = "the reply does not say what the case needs"
    elif case.calls is not None and not case.calls(list(_CALLS)):
        reason = f"the calls do not fit: {_CALLS}"
    elif case.asks and "?" not in said[-1]:
        reason = "the last reply asks nothing"
    else:
        reason = ""
    return not reason, called, " | ".join(said), reason


_USAGE = ("requests", "tool_calls", "input_tokens", "cache_hit_tokens")


def _usage(logs: list[dict]) -> dict[str, int]:
    """Every turn_usage the run's turns logged, summed."""
    turns = [entry for entry in logs if entry.get("event") == "turn_usage"]
    return {key: sum(turn.get(key) or 0 for turn in turns) for key in _USAGE}


async def main(runs: int, mongo: str, only: list[str]) -> None:
    unknown = set(only) - {k.name for k in _all_cases()}
    if unknown:
        raise SystemExit(f"no such case: {sorted(unknown)}")
    settings = Settings(
        mongodb_uri=mongo,
        mongo_db=_DB,
        jwt_secret=_SECRET,
        fcm_enabled=False,
        fcm_credentials_path="",
        quota_premium_monthly=100_000,
    )
    app = create_app(settings=settings)
    # Every tool call's arguments, for a case's `calls` (range-reads spec §5): the registry's dispatch, wrapped.
    real = registry.dispatch

    async def recording(tool_def, ctx, raw_args, **kwargs):
        _CALLS.append((tool_def.name, dict(raw_args)))
        return await real(tool_def, ctx, raw_args, **kwargs)

    registry.dispatch = recording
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
            # What the runs cost (tool contract v2 §5.3): model requests, input tokens and how many the cache served.
            spent = dict.fromkeys(_USAGE, 0)
            for case in [k for k in _all_cases() if not only or k.name in only]:
                passed = 0
                for _ in range(runs):
                    seeded = await _reset(db, models, user_id, case)
                    with capture_logs() as logs:
                        ok, called, said, reason = await _run(c, headers, db, user_id, case, seeded)
                    used = _usage(logs)
                    if ok and case.max_requests is not None and used["requests"] > case.max_requests:
                        ok, reason = False, f"took {used['requests']} model requests, more than {case.max_requests}"
                    spent = {key: spent[key] + used[key] for key in _USAGE}
                    passed += ok
                    # A failure prints every turn's whole reply and why: the cut one hides why it failed.
                    if ok:
                        print(f"PASS {case.name}: {called} {said[:90]}")
                    else:
                        print(f"FAIL {case.name}: {called} {said!r}\n     {reason}")
                    print(f"     usage: {used}")
                totals[case.name] = passed
            print()
            for name, passed in totals.items():
                print(f"{name:28} {passed}/{runs}")
            print(f"{'TOTAL':28} {sum(totals.values())}/{runs * len(totals)}")
            print(f"{'USAGE':28} {spent}")
        await db.client.drop_database(_DB)


if __name__ == "__main__":
    # One module object: ask_persona_cases imports this module by name, and run with -m it is __main__.
    sys.modules.setdefault("tools.evals.tool_routing", sys.modules[__name__])
    # Replies are Vietnamese: a Windows console's cp1252 stdout cannot print them.
    sys.stdout.reconfigure(encoding="utf-8")
    parser = argparse.ArgumentParser()
    parser.add_argument("--runs", type=int, default=5)
    parser.add_argument("--mongo", default="mongodb://localhost:27031")
    parser.add_argument("--only", nargs="*", default=[], help="case names to run; all when omitted")
    args = parser.parse_args()
    asyncio.run(main(args.runs, args.mongo, args.only))
