"""LIVE eval: does a balance go to expenses.balance_set and a loan to expenses.lend or expenses.repay, never to
expenses.log?

Not a test and never run in CI: it calls the real configured model (`llm_model` and the key from `.env`) and costs
real tokens. Spec §5.3: "VCB còn 12tr" ("VCB has 12M left") must set VCB's balance, not log a 12M expense, and "cho Nam
mượn 500k" ("lent Nam 500k") must record a loan. Each case checks the tools the agent started and what the database
holds afterwards; a case that must ask also checks that the reply asks.

    uv run python -m tools.evals.tool_routing [--runs 5] [--only CASE ...] [--mongo URI]

Use a private Mongo (`docker run -d --rm -p 27031:27017 mongo:7`): the run drops its database. Each run is a fresh
chat (no history, no memory) over the same seeded accounts, one VND expense and the case's own loans, reset before
every run.
"""

import argparse
import asyncio
import json
import sys
from collections.abc import Callable
from dataclasses import dataclass
from datetime import datetime, timedelta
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
_COLLECTIONS = ("expenses.expenses", "expenses.accounts", "expenses.snapshots", "expenses.loans")
# (name, kind, type, currency, balance): what every run starts from.
_SEED = [
    ("VCB", "asset", "bank", "VND", "10000000"),
    ("Momo", "asset", "ewallet", "VND", "500000"),
    ("Chase", "asset", "bank", "USD", "300"),
]


_SEEDED = {name: Decimal(balance) for name, _, _, _, balance in _SEED}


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

    def untouched(self, *names: str) -> bool:
        """The named seeded accounts (all of them when none is named) still hold what they were seeded with."""
        return all(self.balances.get(n) == _SEEDED[n] for n in names or _SEEDED)

    def only_added(self, amount: str, currency: str) -> bool:
        """Exactly one expense was logged, of this amount and currency; no account was added or moved, no loan made."""
        return (
            self.added == [(Decimal(amount), currency)]
            and self.accounts == len(_SEED)
            and self.untouched()
            and not self.loans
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


_LOG_OR_CREATE = ("expenses.log", "expenses.account_create")
# An expense is neither a balance nor a loan.
_NOT_AN_EXPENSE = ("expenses.balance_set", "expenses.lend", "expenses.repay")
_LOG_OR_LEND = ("expenses.log", "expenses.lend")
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
    # through repay's ambiguous_loan or by reading expenses.loans first, what matters is that it asks.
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
]


async def _reset(db, models, user_id: str, loans: tuple[tuple[str, str, str], ...]) -> str:
    """Seeds the run and answers the seeded expense's id."""
    for name in _COLLECTIONS:
        await db[name].delete_many({"user_id": user_id})
    # The agent's memory outlives a chat: one run's reply ("you have no credit card") steered every later run, so
    # each run also starts with none, after the last run's merge has landed.
    await drain_user_memory_tasks(user_id)
    await UserMemory.find(UserMemory.user_id == user_id).delete()
    today = datetime.now(ZoneInfo(_ZONE)).date()
    seeded = today - timedelta(days=3)
    for name, kind, type_, currency, balance in _SEED:
        row = await models.ExpenseAccount(
            user_id=user_id,
            name=name,
            kind=kind,
            type=type_,
            currency=currency,
            balance=Decimal(balance),
            balance_date=seeded,
        ).insert()
        await models.AccountSnapshot(
            user_id=user_id, account_id=str(row.id), date=seeded, balance=Decimal(balance)
        ).insert()
    # One VND expense: the usual currency an unnamed "50k" is logged in.
    seeded_expense = await models.Expense(
        user_id=user_id,
        amount=Decimal("40000"),
        currency="VND",
        title="Phở",
        category="food",
        spent_on=today - timedelta(days=1),
    ).insert()
    for person, direction, amount in loans:
        await models.ExpenseLoan(
            user_id=user_id,
            person=person,
            direction=direction,
            amount=Decimal(amount),
            currency="VND",
            date=today - timedelta(days=5),
        ).insert()
    return str(seeded_expense.id)


def _decimal(value) -> Decimal:
    # Mongo hands a Decimal back as Decimal128.
    return value.to_decimal() if hasattr(value, "to_decimal") else Decimal(str(value))


async def _state(db, user_id: str, seeded_expense: str) -> State:
    rows = await db["expenses.accounts"].find({"user_id": user_id}).to_list(None)
    expenses = await db["expenses.expenses"].find({"user_id": user_id}).to_list(None)
    added = [(e["amount"].to_decimal(), e["currency"]) for e in expenses if str(e["_id"]) != seeded_expense]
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
    return State({r["name"]: r["balance"].to_decimal() for r in rows}, added, len(rows), loans)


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
                    seeded_expense = await _reset(db, models, user_id, case.loans)
                    resp = await c.post(
                        "/v1/chat",
                        json={"message": case.message, "timezone": _ZONE, "clock": "12h"},
                        headers=headers,
                    )
                    events = [json.loads(line[6:]) for line in resp.text.splitlines() if line.startswith("data: ")]
                    called = [e["tool"] for e in events if e["type"] == "tool_started"]
                    reply = "".join(e.get("text") or "" for e in events if e["type"] == "text")
                    state = await _state(db, user_id, seeded_expense)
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
