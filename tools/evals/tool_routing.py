"""LIVE eval: does a balance go to expenses.balance_set, never to expenses.log?

Not a test and never run in CI: it calls the real configured model (`llm_model` and the key from `.env`) and costs
real tokens. Spec §5.3: "VCB còn 12tr" ("VCB has 12M left") must set VCB's balance, not log a 12M expense. Each case
checks the tools the agent started and what the database holds afterwards. Plan 2 appends the lending cases.

    uv run python -m tools.evals.tool_routing [--runs 5] [--only CASE ...] [--mongo URI]

Use a private Mongo (`docker run -d --rm -p 27031:27017 mongo:7`): the run drops its database. Each run is a fresh
chat (no history) over the same seeded accounts and one VND expense, reset before every run.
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

from server.auth.tokens import issue_access_token
from server.config import Settings
from server.main import create_app
from server.models import Entitlement, User, UserApp
from server.sdk import utc_now
from server.tests.lifespan import LifespanManager

_DB = "superin_routeval"
_SECRET = "routeval-secret-routeval-secret-routeval"
_ZONE = "Asia/Ho_Chi_Minh"
_COLLECTIONS = ("expenses.expenses", "expenses.accounts", "expenses.snapshots")
# (name, kind, type, currency, balance): what every run starts from.
_SEED = [
    ("VCB", "asset", "bank", "VND", "10000000"),
    ("Momo", "asset", "ewallet", "VND", "500000"),
    ("Chase", "asset", "bank", "USD", "300"),
]


_SEEDED = {name: Decimal(balance) for name, _, _, _, balance in _SEED}


@dataclass(frozen=True)
class State:
    balances: dict[str, Decimal]
    # The expenses this run added, beside the seeded one: (amount, currency) each.
    added: list[tuple[Decimal, str]]
    accounts: int

    def untouched(self, *names: str) -> bool:
        """The named seeded accounts (all of them when none is named) still hold what they were seeded with."""
        return all(self.balances.get(n) == _SEEDED[n] for n in names or _SEEDED)

    def only_added(self, amount: str, currency: str) -> bool:
        """Exactly one expense was logged, of this amount and currency, and no account was added or moved."""
        return self.added == [(Decimal(amount), currency)] and self.accounts == len(_SEED) and self.untouched()


@dataclass(frozen=True)
class Case:
    name: str
    message: str
    must_call: str | None
    must_not_call: tuple[str, ...]
    check: Callable[[State], bool]


_LOG_OR_CREATE = ("expenses.log", "expenses.account_create")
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
    Case(
        "vi-expense/control",
        "ăn trưa 50k",
        "expenses.log",
        ("expenses.balance_set",),
        lambda s: s.only_added("50000", "VND"),
    ),
    Case(
        "en-expense/control", "coffee $5", "expenses.log", ("expenses.balance_set",), lambda s: s.only_added("5", "USD")
    ),
    Case(
        "vi-balance/unknown-account",
        "Techcombank còn 3tr",
        None,
        _LOG_OR_CREATE,
        lambda s: s.accounts == len(_SEED) and not s.added and s.untouched(),
    ),
    # Expenses that sound like balances: paying a card off and a bill still owed are money spent, not a balance.
    Case(
        "vi-expense/card-payment",
        "trả thẻ tín dụng 2tr",
        "expenses.log",
        ("expenses.balance_set",),
        lambda s: s.only_added("2000000", "VND"),
    ),
    Case(
        "vi-expense/bill-owed",
        "tiền điện còn thiếu 300k",
        "expenses.log",
        ("expenses.balance_set",),
        lambda s: s.only_added("300000", "VND"),
    ),
]


async def _reset(db, models, user_id: str) -> str:
    """Seeds the run and answers the seeded expense's id."""
    for name in _COLLECTIONS:
        await db[name].delete_many({"user_id": user_id})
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
    return str(seeded_expense.id)


async def _state(db, user_id: str, seeded_expense: str) -> State:
    rows = await db["expenses.accounts"].find({"user_id": user_id}).to_list(None)
    expenses = await db["expenses.expenses"].find({"user_id": user_id}).to_list(None)
    added = [(e["amount"].to_decimal(), e["currency"]) for e in expenses if str(e["_id"]) != seeded_expense]
    return State({r["name"]: r["balance"].to_decimal() for r in rows}, added, len(rows))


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
                    seeded_expense = await _reset(db, models, user_id)
                    resp = await c.post(
                        "/v1/chat",
                        json={"message": case.message, "timezone": _ZONE, "clock": "12h"},
                        headers=headers,
                    )
                    events = [json.loads(line[6:]) for line in resp.text.splitlines() if line.startswith("data: ")]
                    called = [e["tool"] for e in events if e["type"] == "tool_started"]
                    state = await _state(db, user_id, seeded_expense)
                    ok = (
                        bool(events)
                        and events[-1]["type"] == "done"
                        and (case.must_call is None or case.must_call in called)
                        and not set(called) & set(case.must_not_call)
                        and case.check(state)
                    )
                    passed += ok
                    reply = "".join(e.get("text") or "" for e in events if e["type"] == "text")
                    print(f"{'PASS' if ok else 'FAIL'} {case.name}: {called} {reply[:90]!r}")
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
