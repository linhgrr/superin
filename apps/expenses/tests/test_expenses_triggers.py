import sys
from datetime import UTC, datetime
from decimal import Decimal
from types import SimpleNamespace

import pytest

from server.models import Device
from server.scheduler import _scan_user
from server.sdk import AppContext
from server.tests.conftest import make_settings

ZONE = "Asia/Ho_Chi_Minh"  # UTC+7


def triggers():
    return sys.modules["superin_apps.expenses.service.triggers"]


def budgets():
    return sys.modules["superin_apps.expenses.service.budgets"]


@pytest.fixture(autouse=True)
def shipped_gate(expenses_client, monkeypatch) -> frozenset:
    """Every test here runs with every push type live; the gate's own tests narrow it. Answers the gate as shipped.
    expenses_client loads the plugin, so its module exists to patch."""
    t = triggers()
    shipped = t.LIVE_PUSH_TYPES
    monkeypatch.setattr(t, "LIVE_PUSH_TYPES", t.BUDGET_TYPES | {t.LOAN_DUE})
    return shipped


def ctx(user_id: str, timezone: str | None = ZONE) -> AppContext:
    return AppContext(user_id=user_id, app_id="expenses", timezone=timezone)


def at(monkeypatch, local: datetime) -> None:
    """Freeze triggers' clock at a local wall time in ZONE."""
    from zoneinfo import ZoneInfo

    instant = local.replace(tzinfo=ZoneInfo(ZONE)).astimezone(UTC)

    class Frozen(datetime):
        @classmethod
        def now(cls, tz=None):
            return instant.astimezone(tz)

    monkeypatch.setattr(triggers(), "datetime", Frozen)


async def spend(client, amount: str, category: str, day: str, currency: str = "VND") -> None:
    body = {"amount": amount, "currency": currency, "title": "x", "category": category, "spent_on": day}
    assert (await client.post("/v1/apps/expenses/expenses", json=body)).status_code < 300


async def limit(user, month: str, currency: str = "VND", **limits: str) -> None:
    await budgets().write_limits(ctx(user), currency, month, {k: Decimal(v) for k, v in limits.items()})


def by_key(events) -> dict:
    return {e.key: e for e in events}


async def test_no_push_type_is_live_as_shipped(shipped_gate):
    assert shipped_gate == frozenset()


async def test_budget_pushes_stay_off_until_their_types_are_live(expenses_client, expenses_user, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 20, 12))
    await limit(expenses_user, "2026-10", food="100")
    await spend(expenses_client, "150", "food", "2026-10-05")
    assert await triggers().budget_events(ctx(expenses_user))  # live: the full warning
    monkeypatch.setattr(triggers(), "LIVE_PUSH_TYPES", frozenset({"expenses_budget_80"}))
    assert await triggers().budget_events(ctx(expenses_user)) == []  # the full one is not live
    monkeypatch.setattr(triggers(), "LIVE_PUSH_TYPES", frozenset())
    assert await triggers().budget_events(ctx(expenses_user)) == []


async def test_no_timezone_sends_nothing(expenses_client, expenses_user, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 20, 12))
    await limit(expenses_user, "2026-10", food="100")
    await spend(expenses_client, "100", "food", "2026-10-05")
    assert await triggers().budget_events(ctx(expenses_user, timezone=None)) == []


async def test_nothing_goes_out_before_eight_or_from_nine_local(expenses_client, expenses_user, monkeypatch):
    await limit(expenses_user, "2026-10", food="100")
    await spend(expenses_client, "100", "food", "2026-10-05")
    for hour, minute, sends in [(7, 59, False), (8, 0, True), (20, 59, True), (21, 0, False)]:
        at(monkeypatch, datetime(2026, 10, 20, hour, minute))
        assert bool(await triggers().budget_events(ctx(expenses_user))) is sends, (hour, minute)


async def test_full_eighty_and_pace_with_their_keys_and_params(expenses_client, expenses_user, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 10, 12))  # day 10 of 31: 22 days left, today included
    await limit(expenses_user, "2026-10", food="100", transport="100", shopping="1000", bills="100")
    await spend(expenses_client, "100", "food", "2026-10-02")  # at the limit: full
    await spend(expenses_client, "85", "transport", "2026-10-03")  # 85%: early (80)
    await spend(expenses_client, "400", "shopping", "2026-10-04")  # 40%, projected 1240 > 1000: early (pace)
    await spend(expenses_client, "10", "bills", "2026-10-04")  # projected 31: nothing
    events = await triggers().budget_events(ctx(expenses_user))
    assert [e.key for e in events] == [
        "budget:2026-10:VND:food:full",  # full ones go first
        "budget:2026-10:VND:transport:early",
        "budget:2026-10:VND:shopping:early",
    ]
    full, eighty, pace = events
    assert (full.type, eighty.type, pace.type) == ("expenses_budget_full", "expenses_budget_80", "expenses_budget_pace")
    assert pace.params == {
        "currency": "VND",
        "category": "shopping",
        "categoryName": "",
        "categoryEmoji": "",
        "spent": "400",
        "limit": "1000",
        "projectedOver": "240",
        "dailyLeft": "27",  # (1000 - 400) / 22, floored to the dong
    }
    assert eighty.params["projectedOver"] == "" and eighty.params["dailyLeft"] == "0"  # 15 / 22 floors to 0
    assert full.params["dailyLeft"] == "0"
    assert not any(e.compose for e in events)


async def test_a_usd_warning_spreads_what_is_left_to_the_cent(expenses_client, expenses_user, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 10, 12))  # 22 days left, today included
    await limit(expenses_user, "2026-10", currency="USD", food="100")
    await spend(expenses_client, "85", "food", "2026-10-02", currency="USD")
    [event] = await triggers().budget_events(ctx(expenses_user))
    assert event.key == "budget:2026-10:USD:food:early"
    assert event.params["dailyLeft"] == "0.68"  # 15 / 22 = 0.6818..., floored to the cent


async def test_two_budgets_in_two_currencies_each_give_their_events(expenses_client, expenses_user, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 10, 12))
    await limit(expenses_user, "2026-10", food="100")
    await limit(expenses_user, "2026-10", currency="USD", transport="100")
    await spend(expenses_client, "100", "food", "2026-10-02")
    await spend(expenses_client, "85", "transport", "2026-10-03", currency="USD")
    events = await triggers().budget_events(ctx(expenses_user))
    assert [e.key for e in events] == ["budget:2026-10:VND:food:full", "budget:2026-10:USD:transport:early"]
    assert [e.params["currency"] for e in events] == ["VND", "USD"]


async def start_on(user, day: int) -> None:
    await sys.modules["superin_apps.expenses.service.settings"].set_start_day(ctx(user), day)


async def test_a_start_day_other_than_one_suffixes_the_key_and_spreads_over_the_users_month(
    expenses_client, expenses_user, monkeypatch
):
    await start_on(expenses_user, 15)
    at(monkeypatch, datetime(2026, 11, 16, 12))  # the month 2026-11 runs 15/11..14/12: 29 days left, today included
    await limit(expenses_user, "2026-11", food="100", transport="1000")
    await spend(expenses_client, "100", "food", "2026-11-15")
    await spend(expenses_client, "850", "transport", "2026-11-15")
    await spend(expenses_client, "999", "food", "2026-11-14")  # the month before: not this budget's
    full, eighty = await triggers().budget_events(ctx(expenses_user))
    # The suffix keeps a month cut anew from sharing a key a calendar month already claimed (spec §1.3).
    assert full.key == "budget:2026-11@15:VND:food:full"
    assert full.params["spent"] == "100"
    assert eighty.key == "budget:2026-11@15:VND:transport:early"
    assert eighty.params["dailyLeft"] == "5"  # 150 / 29, floored; a calendar month would say 150 / 15 = 10


async def test_a_start_day_of_one_keeps_the_key_it_always_had(expenses_client, expenses_user, monkeypatch):
    await start_on(expenses_user, 15)
    await start_on(expenses_user, 1)  # set back: day-1 keys are exactly what they were
    at(monkeypatch, datetime(2026, 11, 16, 12))
    await limit(expenses_user, "2026-11", food="100")
    await spend(expenses_client, "100", "food", "2026-11-02")
    [event] = await triggers().budget_events(ctx(expenses_user))
    assert event.key == "budget:2026-11:VND:food:full"


async def test_on_the_last_day_what_is_left_is_all_for_today(expenses_client, expenses_user, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 31, 12))  # one day left: today
    await limit(expenses_user, "2026-10", food="1000")
    await spend(expenses_client, "850", "food", "2026-10-05")
    [event] = await triggers().budget_events(ctx(expenses_user))
    assert event.type == "expenses_budget_80" and event.params["dailyLeft"] == "150"


async def test_pace_and_eighty_share_one_early_key(expenses_client, expenses_user, monkeypatch):
    await limit(expenses_user, "2026-10", food="1000")
    await spend(expenses_client, "400", "food", "2026-10-02")
    at(monkeypatch, datetime(2026, 10, 10, 12))
    [pace] = await triggers().budget_events(ctx(expenses_user))
    await spend(expenses_client, "450", "food", "2026-10-11")
    at(monkeypatch, datetime(2026, 10, 12, 12))
    [eighty] = await triggers().budget_events(ctx(expenses_user))
    assert pace.type == "expenses_budget_pace" and eighty.type == "expenses_budget_80"
    assert pace.key == eighty.key  # the platform's dedup sends only the first


async def test_pace_waits_for_day_seven(expenses_client, expenses_user, monkeypatch):
    await limit(expenses_user, "2026-10", food="100")
    await spend(expenses_client, "30", "food", "2026-10-02")  # projected well over by any day 2-6 rate
    at(monkeypatch, datetime(2026, 10, 6, 12))
    assert await triggers().budget_events(ctx(expenses_user)) == []


async def test_a_zero_limit_and_no_budget_send_nothing(expenses_client, expenses_user, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 20, 12))
    await spend(expenses_client, "50", "transport", "2026-10-05")
    assert await triggers().budget_events(ctx(expenses_user)) == []  # no budget
    await limit(expenses_user, "2026-10", food="100")  # transport reads 0
    assert await triggers().budget_events(ctx(expenses_user)) == []


async def test_a_user_without_a_budget_is_not_read_outside_the_recap(expenses_client, expenses_user, monkeypatch):
    category = sys.modules["superin_apps.expenses.service.models"].ExpenseCategory
    at(monkeypatch, datetime(2026, 10, 20, 12))  # a Tuesday
    assert await triggers().budget_events(ctx(expenses_user)) == []
    # user_categories seeds the defaults on first read: none here means it was never called.
    assert await ctx(expenses_user).repo(category).find().count() == 0


async def test_a_named_category_carries_its_name_and_emoji(expenses_client, expenses_user, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 20, 12))
    await expenses_client.put("/v1/apps/expenses/categories/food", json={"name": "Ăn uống", "emoji": "🍜"})
    await limit(expenses_user, "2026-10", food="100")
    await spend(expenses_client, "100", "food", "2026-10-05")
    [event] = await triggers().budget_events(ctx(expenses_user))
    assert event.params["categoryName"] == "Ăn uống" and event.params["categoryEmoji"] == "🍜"


async def test_the_recap_comes_only_on_sunday_evening(expenses_client, expenses_user, monkeypatch):
    await spend(expenses_client, "50", "food", "2026-10-13")
    for local, sends in [
        (datetime(2026, 10, 18, 18, 59), False),  # Sunday, before 19:00
        (datetime(2026, 10, 18, 19, 0), True),
        (datetime(2026, 10, 18, 20, 59), True),
        (datetime(2026, 10, 17, 19, 30), False),  # Saturday
    ]:
        at(monkeypatch, local)
        recaps = [e for e in await triggers().budget_events(ctx(expenses_user)) if e.type == "expenses_weekly_recap"]
        assert bool(recaps) is sends, local


async def test_the_recap_needs_an_expense_in_the_last_fourteen_days(expenses_client, expenses_user, monkeypatch):
    await spend(expenses_client, "50", "food", "2026-10-04")  # 14 days before Sunday 18th: day 15, today counted
    at(monkeypatch, datetime(2026, 10, 18, 19, 30))
    assert await triggers().budget_events(ctx(expenses_user)) == []
    await spend(expenses_client, "50", "food", "2026-10-05")  # 13 days before: day 14, today counted
    [recap] = await triggers().budget_events(ctx(expenses_user))
    assert recap.key == "recap:2026-W42" and recap.compose is False  # templated: no report path for AI pushes


async def test_the_recap_sums_the_weeks_and_names_the_nearest_category(expenses_client, expenses_user, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 18, 19, 30))  # Sunday of ISO week 42 (Mon 12th)
    await limit(expenses_user, "2026-10", food="1000", transport="1000")
    await spend(expenses_client, "700", "food", "2026-10-06")  # last week
    await spend(expenses_client, "150", "food", "2026-10-14")  # this week; food now 850 = 85%
    await spend(expenses_client, "10", "transport", "2026-10-18")
    await spend(expenses_client, "9", "food", "2026-10-15", currency="USD")  # no USD budget: VND wins
    events = by_key(await triggers().budget_events(ctx(expenses_user)))
    recap = events["recap:2026-W42"]
    assert recap.type == "expenses_weekly_recap"
    assert recap.params == {
        "currency": "VND",
        "weekSpent": "160",
        "previousWeekSpent": "700",
        "dailyLeft": "81",  # (2000 - 860) / 14, floored
        "nearCategory": "food",
        "nearCategoryName": "",
        "nearPercent": "85",
    }
    assert "budget:2026-10:VND:food:early" in events  # the 80% warning rides along, before the recap


async def test_the_recap_without_a_budget_uses_the_weeks_main_currency(expenses_client, expenses_user, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 18, 19, 30))
    await spend(expenses_client, "9", "food", "2026-10-14", currency="USD")
    await spend(expenses_client, "50000", "food", "2026-10-15")
    await spend(expenses_client, "60000", "food", "2026-10-16")
    [recap] = await triggers().budget_events(ctx(expenses_user))
    # The most spent this week, by count of expenses: amounts in two currencies don't compare.
    assert recap.params["currency"] == "VND" and recap.params["dailyLeft"] == "" and recap.params["nearCategory"] == ""


async def test_budget_warnings_leave_fund_expenses_out(expenses_client, expenses_user, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 20, 12))
    await limit(expenses_user, "2026-10", shopping="1000000")
    goal = {
        "name": "Tết",
        "emoji": None,
        "currency": "VND",
        "target": "10000000",
        "due": None,
        "account_id": None,
        "contributions": [],
    }
    tet = (await expenses_client.post("/v1/apps/expenses/goals", json=goal)).json()
    body = {
        "amount": "5000000",
        "currency": "VND",
        "title": "Đồ Tết",
        "category": "shopping",
        "spent_on": "2026-10-10",
        "fund": tet["id"],
    }
    assert (await expenses_client.post("/v1/apps/expenses/expenses", json=body)).status_code == 201
    # Five times the limit, all from the fund: no full, 80% or pace warning (spec §4.5).
    assert await triggers().budget_events(ctx(expenses_user)) == []
    await spend(expenses_client, "850000", "shopping", "2026-10-11")
    early = by_key(await triggers().budget_events(ctx(expenses_user)))["budget:2026-10:VND:shopping:early"]
    assert (early.type, early.params["spent"]) == ("expenses_budget_80", "850000")


async def test_the_recap_week_sums_keep_fund_expenses(expenses_client, expenses_user, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 18, 19, 30))  # Sunday of ISO week 42
    goal = {
        "name": "Tết",
        "emoji": None,
        "currency": "VND",
        "target": "10000000",
        "due": None,
        "account_id": None,
        "contributions": [],
    }
    tet = (await expenses_client.post("/v1/apps/expenses/goals", json=goal)).json()
    body = {
        "amount": "500",
        "currency": "VND",
        "title": "x",
        "category": "food",
        "spent_on": "2026-10-14",
        "fund": tet["id"],
    }
    assert (await expenses_client.post("/v1/apps/expenses/expenses", json=body)).status_code == 201
    await spend(expenses_client, "100", "food", "2026-10-15")
    recap = by_key(await triggers().budget_events(ctx(expenses_user)))["recap:2026-W42"]
    # The week's spending is a total: the fund's 500 is in it (ruling 6).
    assert recap.params["weekSpent"] == "600"


class NoReads:
    """A context whose every read fails the test: a trigger whose types are all off must not touch the database, the
    start day's settings row included."""

    user_id = "nobody"
    app_id = "expenses"
    timezone = ZONE

    def repo(self, model):
        raise AssertionError(f"read {model.__name__}")


async def test_a_trigger_whose_types_are_all_off_reads_nothing(expenses_client, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 18, 19, 30))  # a Sunday evening: the recap's window
    t = triggers()
    monkeypatch.setattr(t, "LIVE_PUSH_TYPES", frozenset())
    for trigger in t.TRIGGERS:
        assert await trigger(NoReads()) == []
    monkeypatch.setattr(t, "LIVE_PUSH_TYPES", frozenset({"expenses_loan_due"}))
    assert await t.budget_events(NoReads()) == []
    monkeypatch.setattr(t, "LIVE_PUSH_TYPES", t.BUDGET_TYPES)
    assert await t.loan_due_events(NoReads()) == []


class CountingRepo:
    def __init__(self, ctx, reads: list):
        self._ctx, self._reads = ctx, reads

    def repo(self, model):
        self._reads.append(model.__name__)
        return self._ctx.repo(model)

    def __getattr__(self, name):
        return getattr(self._ctx, name)


async def test_the_recap_with_no_live_type_runs_no_query(expenses_client, expenses_user, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 18, 19, 30))  # Sunday evening, an expense this week: the recap's window
    await spend(expenses_client, "50", "food", "2026-10-14")
    t = triggers()
    monkeypatch.setattr(t, "LIVE_PUSH_TYPES", frozenset())
    reads: list = []
    assert await t.budget_events(CountingRepo(ctx(expenses_user), reads)) == []
    assert reads == []


async def test_with_only_the_loan_type_live_the_budget_recap_does_not_fire(expenses_client, expenses_user, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 18, 19, 30))
    await spend(expenses_client, "50", "food", "2026-10-14")
    t = triggers()
    monkeypatch.setattr(t, "LIVE_PUSH_TYPES", frozenset({t.LOAN_DUE}))
    reads: list = []
    assert await t.budget_events(CountingRepo(ctx(expenses_user), reads)) == []
    assert reads == []


async def test_due_loans_are_scanned_before_budgets(expenses_client):
    t = triggers()
    assert [t.loan_due_events, t.budget_events] == t.TRIGGERS


async def owe(
    client,
    due: str | None,
    *,
    person: str = "Nam",
    direction: str = "lent",
    amount: str = "500000",
    day: str = "2026-10-01",
    repaid: str | None = None,
) -> dict:
    body = {
        "person": person,
        "direction": direction,
        "amount": amount,
        "currency": "VND",
        "date": day,
        "due": due,
        "note": None,
        "repayments": [] if repaid is None else [{"amount": repaid, "date": day}],
    }
    r = await client.post("/v1/apps/expenses/loans", json=body)
    assert r.status_code == 201, r.text
    return r.json()


async def test_a_loan_due_today_sends_one_event_with_its_params(expenses_client, expenses_user, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 20, 12))
    lent = await owe(expenses_client, "2026-10-20", repaid="200000")
    [event] = await triggers().loan_due_events(ctx(expenses_user))
    assert (event.key, event.type, event.compose) == (f"loan:{lent['id']}:2026-10-20", "expenses_loan_due", False)
    assert event.params == {
        "loanId": lent["id"],
        "person": "Nam",
        "direction": "lent",
        "remaining": "300000",
        "currency": "VND",
        "due": "2026-10-20",
    }


async def test_nothing_comes_before_the_due_day_once_settled_or_without_a_due_date(
    expenses_client, expenses_user, monkeypatch
):
    at(monkeypatch, datetime(2026, 10, 20, 12))
    await owe(expenses_client, "2026-10-21")  # tomorrow: no day-before push
    await owe(expenses_client, "2026-10-20", repaid="500000")
    await owe(expenses_client, None)
    assert await triggers().loan_due_events(ctx(expenses_user)) == []


async def test_a_loan_logged_past_its_due_date_gets_one_event_and_a_new_due_date_re_arms_it(
    expenses_client, expenses_user, monkeypatch
):
    at(monkeypatch, datetime(2026, 10, 20, 12))
    owed = await owe(expenses_client, "2026-10-17", person="Lan", direction="borrowed")
    [first] = await triggers().loan_due_events(ctx(expenses_user))
    at(monkeypatch, datetime(2026, 10, 21, 9))
    [again] = await triggers().loan_due_events(ctx(expenses_user))
    # One key a due date: the platform's dedup sends only the first.
    assert first.key == again.key == f"loan:{owed['id']}:2026-10-17"
    edit = {k: owed[k] for k in ("person", "direction", "amount", "currency", "date", "note", "repayments")}
    r = await expenses_client.put(f"/v1/apps/expenses/loans/{owed['id']}", json=edit | {"due": "2026-10-25"})
    assert r.status_code == 200, r.text
    assert await triggers().loan_due_events(ctx(expenses_user)) == []
    at(monkeypatch, datetime(2026, 10, 25, 9))
    [rearmed] = await triggers().loan_due_events(ctx(expenses_user))
    assert rearmed.key == f"loan:{owed['id']}:2026-10-25"
    assert (rearmed.params["direction"], rearmed.params["due"]) == ("borrowed", "2026-10-25")


async def test_loan_pushes_wait_for_the_users_day(expenses_client, expenses_user, monkeypatch):
    await owe(expenses_client, "2026-10-20")
    for hour, minute, sends in [(7, 59, False), (8, 0, True), (20, 59, True), (21, 0, False)]:
        at(monkeypatch, datetime(2026, 10, 20, hour, minute))
        assert bool(await triggers().loan_due_events(ctx(expenses_user))) is sends, (hour, minute)
    at(monkeypatch, datetime(2026, 10, 20, 12))
    assert await triggers().loan_due_events(ctx(expenses_user, timezone=None)) == []


async def test_a_loan_overdue_past_the_horizon_sends_nothing(expenses_client, expenses_user, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 20, 12))
    await owe(expenses_client, "2025-10-21", person="A", day="2025-10-01")  # 364 days overdue: sent
    await owe(expenses_client, "2025-10-20", person="B", day="2025-10-01")  # 365: the dedup row may be gone
    assert [e.params["person"] for e in await triggers().loan_due_events(ctx(expenses_user))] == ["A"]


async def test_only_live_types_go_out(expenses_client, expenses_user, monkeypatch):
    at(monkeypatch, datetime(2026, 10, 20, 12))
    await owe(expenses_client, "2026-10-20")
    await limit(expenses_user, "2026-10", food="100")
    await spend(expenses_client, "150", "food", "2026-10-05")
    t = triggers()
    monkeypatch.setattr(t, "LIVE_PUSH_TYPES", frozenset({"expenses_loan_due"}))
    assert [e.type for e in await t.loan_due_events(ctx(expenses_user))] == ["expenses_loan_due"]
    assert await t.budget_events(ctx(expenses_user)) == []
    monkeypatch.setattr(t, "LIVE_PUSH_TYPES", frozenset({"expenses_budget_full"}))
    assert await t.loan_due_events(ctx(expenses_user)) == []
    assert [e.type for e in await t.budget_events(ctx(expenses_user))] == ["expenses_budget_full"]


class FakePush:
    def __init__(self):
        self.sent: list[tuple[str, dict]] = []

    async def send_data_to_user(self, user_id, data, *, high_priority=False):
        self.sent.append((user_id, data))


async def test_the_scan_sends_due_loans_before_budget_warnings_and_only_once(
    expenses_client, expenses_user, monkeypatch
):
    """The live check of the trigger logic (spec §6): the platform's real scan over Expenses' real TRIGGERS, the gate
    opened by the fixture, and a fake push sender in FCM's place."""
    at(monkeypatch, datetime(2026, 10, 20, 12))
    lent = await owe(expenses_client, "2026-10-20")
    await limit(expenses_user, "2026-10", food="100")
    await spend(expenses_client, "150", "food", "2026-10-05")
    await Device(user_id=expenses_user, fcm_token="t", locale="vi", timezone=ZONE).insert()
    push = FakePush()
    loaded = SimpleNamespace(
        manifest=SimpleNamespace(id="expenses", name="Expenses", premium=False),
        tools=[],
        triggers=triggers().TRIGGERS,
    )
    app = SimpleNamespace(
        state=SimpleNamespace(
            settings=make_settings(),
            model=None,
            push=push,
            registry=SimpleNamespace(apps={"expenses": loaded}),
        )
    )

    await _scan_user(app, expenses_user, {"expenses": loaded})

    assert [data["type"] for _, data in push.sent] == ["expenses_loan_due", "expenses_budget_full"]
    assert push.sent[0] == (
        expenses_user,
        {
            "loanId": lent["id"],
            "person": "Nam",
            "direction": "lent",
            "remaining": "500000",
            "currency": "VND",
            "due": "2026-10-20",
            "type": "expenses_loan_due",
            "app_id": "expenses",
        },
    )
    await _scan_user(app, expenses_user, {"expenses": loaded})
    assert len(push.sent) == 2  # nothing repeats
