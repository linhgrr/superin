from datetime import date
from typing import Annotated

from beanie import DecimalAnnotation, Document
from beanie.odm.utils.encoder import Encoder
from pydantic import AfterValidator, BaseModel, ConfigDict, Field, StringConstraints, WithJsonSchema
from pymongo import IndexModel

from server.sdk import UtcMillis, utc_now

# Money is a decimal string on the wire in both directions (spec §2.1). Left alone, pydantic
# describes a Decimal as anyOf[number, string] when validating, which openapi-generator turns
# into kotlin.Any. FastAPI would also split -Input/-Output schemas and break codegen's owner
# map. DecimalAnnotation is Beanie's: it reads Decimal128 back into a Decimal, and Beanie's
# encoder writes a Decimal as Decimal128.
_STRING = (
    WithJsonSchema({"type": "string"}, mode="validation"),
    WithJsonSchema({"type": "string"}, mode="serialization"),
)
Money = Annotated[DecimalAnnotation, *_STRING]
# ponytail: two decimal places, so BHD/KWD/OMR (three) are out; widen decimal_places if a user from one shows up.
Amount = Annotated[DecimalAnnotation, Field(gt=0, max_digits=12, decimal_places=2), *_STRING]
# A budget line (spec §2.1): >= 0, a 0 being a plan to spend nothing there; an amount's bounds otherwise.
Limit = Annotated[DecimalAnnotation, Field(ge=0, max_digits=12, decimal_places=2), *_STRING]
Currency = Annotated[str, Field(pattern=r"^[A-Z]{3}$")]
ExpenseTitle = Annotated[str, Field(min_length=1, max_length=120)]
# A category is the user's own (spec §1): a stable key into expenses.categories. Output models
# carry it as a plain str. Pre-Phase-1 Android builds decode it as a closed enum, which is why
# categories.CUSTOM_CATEGORIES keeps every key one of the seven defaults until their successor ships.
CategoryKey = Annotated[str, Field(pattern=r"^[a-z0-9_]{1,32}$")]
CategoryName = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=40)]
# One grapheme, which the clients check; the server only bounds the length.
CategoryEmoji = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=16)]
MONTH_PATTERN = r"^\d{4}-(0[1-9]|1[0-2])$"
Month = Annotated[str, Field(pattern=MONTH_PATTERN)]
# An account's balance (spec §1.1, plan 1 deviation 2): >= 0, a debt's being what is owed. Two decimals like an
# amount, but under 10**13 (max_digits alone lets a whole number carry 14 digits), so a house in VND fits.
Balance = Annotated[DecimalAnnotation, Field(ge=0, lt=10**13, max_digits=15, decimal_places=2), *_STRING]
AccountName = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=40)]
# Pattern-checked strings, not enums (plan 1 deviation 6): a closed Kotlin enum breaks an older build on a new type.
# accounts.check_type holds the lists.
AccountKind = Annotated[str, Field(pattern=r"^(asset|debt)$")]
AccountType = Annotated[str, Field(pattern=r"^[a-z_]{1,20}$")]
# A snapshot's field is named `date`; annotating it `Day` keeps pydantic, which resolves annotations against the class
# namespace, from reading the type as the field.
Day = date

# A loan (spec §1.3). The person is free text, as the user named them: no contacts.
LoanPerson = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=60)]
# Empty is no note: loans.py stores it as None.
LoanNote = Annotated[str, StringConstraints(strip_whitespace=True, max_length=200)]
# lent: the person owes the user; borrowed: the user owes the person. A pattern-checked string, not an enum, as
# AccountKind (plan 1 deviation 6).
LoanDirection = Annotated[str, Field(pattern=r"^(lent|borrowed)$")]
# ponytail: caps one loan's repayments (plan 2 deviation 1). One more is refused (expenses_repayments_full), so a delete
# can always hand the whole loan back; a restore body is the client's word, so it is bounded too.
REPAYMENT_CAP = 200


# A fund (spec §1.1). Names need not be unique.
GoalName = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=40)]
# Empty is no note: goals.py stores it as None.
GoalNote = Annotated[str, StringConstraints(strip_whitespace=True, max_length=100)]

# An income's only label (Phase 4 spec §1): free text such as "Lương", "Thưởng" or "Freelance".
IncomeTitle = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=120)]


def _non_zero(value):
    if value == 0:
        raise ValueError("a contribution is never 0")
    return value


# Money into a fund (+) or out of it (-) (spec §1.1): never 0, and as large as an Amount either way.
SignedAmount = Annotated[DecimalAnnotation, Field(max_digits=12, decimal_places=2), AfterValidator(_non_zero), *_STRING]
# ponytail: flat caps (spec §1.1). One goal more → expenses_goal_limit, a restore counted; one contribution more →
# expenses_contributions_full, so a delete can always hand the whole goal back, and a restore body stays bounded.
GOAL_CAP = 20
CONTRIBUTION_CAP = 500


class Repayment(BaseModel):
    """One repayment of a loan (spec §1.3): stored inside the loan, sent in LoanIn and answered in LoanOut. Both a
    request and a response field: no default."""

    amount: Amount
    # The user's local date; never before the loan's, never in the future.
    date: Day


class Contribution(BaseModel):
    """Money put into an unlinked fund or taken out of it (spec §1.1): stored inside the goal, sent in GoalIn and
    answered in GoalOut. Both a request and a response field: no default."""

    amount: SignedAmount
    # The user's local date; never in the future.
    date: Day
    note: GoalNote | None


class Expense(Document):
    user_id: str
    amount: Amount
    currency: str
    title: str
    category: str
    # The user's local calendar date. Beanie stores a date as midnight UTC, and its
    # encoder converts query values the same way, so range queries compare like with like.
    spent_on: date
    created_at: UtcMillis = Field(default_factory=utc_now)
    # The goal it was paid from (spec §1.2), or None. Kept when that goal is deleted: the expense stays out of the
    # budget either way, so a past month's budget never changes. A row from before plan 2 has no such key, which every
    # query reads as None.
    fund: str | None = None

    class Settings:
        name = "expenses.expenses"
        # A month read filters on user_id + a spent_on range and sorts by -spent_on, -_id.
        indexes = [IndexModel([("user_id", 1), ("spent_on", -1), ("_id", -1)])]


class ExpenseCategory(Document):
    user_id: str
    key: str
    # None: the default's label, which the clients localize (expenses_category_<key>).
    name: str | None = None
    # None: the default's glyph, or Other's for a custom category.
    emoji: str | None = None
    position: int
    created_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "expenses.categories"
        # One row per key per user: it also makes a concurrent first-read seed insert each default once.
        indexes = [IndexModel([("user_id", 1), ("key", 1)], unique=True)]


class ExpenseBudget(Document):
    """One version of one currency's budget (spec §2.1): it applies from `from_month` until the next version."""

    user_id: str
    currency: str
    from_month: str
    # None: the budget is off from from_month on.
    limits: dict[str, Money] | None
    updated_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "expenses.budgets"
        indexes = [IndexModel([("user_id", 1), ("currency", 1), ("from_month", 1)], unique=True)]


class ExpenseAccount(Document):
    """One account the user keeps a balance for (spec §1.1). `balance` is always the latest-dated snapshot's; it stays
    a stored field because Phase 3 links goals to accounts."""

    user_id: str
    name: str
    # None: the type's glyph, which the clients draw (plan 1 deviation 7).
    emoji: str | None = None
    kind: str
    type: str
    # Fixed at creation.
    currency: str
    balance: Money
    # The user's local date of that snapshot.
    balance_date: date
    created_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "expenses.accounts"
        # The list reads by user, oldest first; no position and no reorder (spec §1.1).
        indexes = [IndexModel([("user_id", 1), ("created_at", 1)])]


class AccountSnapshot(Document):
    """An account's balance on one local day (spec §1.2): a write for the same day replaces it."""

    user_id: str
    account_id: str
    date: Day
    balance: Money

    class Settings:
        name = "expenses.snapshots"
        indexes = [IndexModel([("user_id", 1), ("account_id", 1), ("date", 1)], unique=True)]


class ExpenseLoan(Document):
    """Money lent to someone or borrowed from them (spec §1.3). What remains is derived from the repayments, never
    stored, so it cannot drift from them. Nothing about a loan moves an account's balance."""

    user_id: str
    person: str
    direction: str
    amount: Money
    currency: str
    # The user's local date of the loan.
    date: Day
    # Any day, or none.
    due: Day | None = None
    note: str | None = None
    # Oldest first.
    repayments: list[Repayment] = Field(default_factory=list)
    created_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "expenses.loans"
        # ponytail: no cap on loans and no position (spec §1.3); settled loans stay.
        indexes = [IndexModel([("user_id", 1), ("created_at", 1)])]


class ExpenseGoal(Document):
    """A fund the user saves toward (spec §1.1). Progress, ratio, pace and reached are derived when read, never stored,
    and so is whether `account_id` still resolves. Nothing about a goal moves an account's balance or the net worth."""

    user_id: str
    name: str
    # None: the clients draw 🎯.
    emoji: str | None = None
    # Fixed at creation.
    currency: str
    target: Money
    # Any day, or none.
    due: Day | None = None
    # The linked asset account; None is unlinked. Kept as written: a read resolves it (spec §1.1).
    account_id: str | None = None
    # Date order. Kept while linked, and ignored then.
    contributions: list[Contribution] = Field(default_factory=list)
    created_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "expenses.goals"
        indexes = [IndexModel([("user_id", 1), ("created_at", 1)])]


class ExpenseSettings(Document):
    """The user's month start day (pay-period spec §1.2): one row per user, written only when the user changes it."""

    user_id: str
    start_day: int
    updated_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "expenses.settings"
        indexes = [IndexModel([("user_id", 1)], unique=True)]


class ExpenseIncome(Document):
    """Money the user received (Phase 4 spec §1): a dated amount with a title, nothing more. It moves no account's
    balance and no net worth, and it never enters a CurrencyTotal: the month's figures read it."""

    user_id: str
    amount: Amount
    currency: str
    title: str
    # The user's local date; Beanie stores it as midnight UTC, as an expense's spent_on.
    received_on: date
    created_at: UtcMillis = Field(default_factory=utc_now)

    class Settings:
        name = "expenses.incomes"
        # The month read filters on a received_on range and sorts newest first: the expense index's shape.
        indexes = [IndexModel([("user_id", 1), ("received_on", -1), ("_id", -1)])]


class CategoryIn(BaseModel):
    # Both keys required, either may be null: the edit sheet always sends both, so null can mean
    # "back to the default" (spec §1.3).
    name: CategoryName | None
    emoji: CategoryEmoji | None


class CategoryOut(BaseModel):
    key: str
    name: str | None
    emoji: str | None
    is_default: bool


class MovedLimit(BaseModel):
    currency: Currency
    from_month: Month
    amount: Limit


ObjectIdStr = Annotated[str, Field(pattern=r"^[0-9a-f]{24}$")]


class CategoryDeleted(BaseModel):
    """What DELETE /categories/{key} answers and the only body its restore takes (wave-2 §1.4).

    Every field required: it is both a response and a request body, and a defaulted field would
    split it into -Input/-Output schemas.
    """

    id: ObjectIdStr
    position: int
    category: CategoryOut
    moved_expense_ids: list[ObjectIdStr]
    # The limits folded into Other, per version.
    moved_limits: list[MovedLimit]


class BudgetIn(BaseModel):
    """PUT /budgets/{currency}'s body, and what DELETE answers so its Undo can PUT it back. Every
    category, exactly (spec §2.3). Both a request and a response: no defaulted field."""

    limits: dict[str, Limit]


class BudgetRow(BaseModel):
    category: str
    limit: Money
    spent: Money
    # From day 7 of the current month: spent / day x days in the month.
    projected: Money | None = None


class BudgetPace(BaseModel):
    """The row projected furthest over its limit (spec §2.4)."""

    category: str
    over: Money


class CurrencyBudget(BaseModel):
    """One currency's month against its budget (spec §2.4). Response only. When not active, rows is
    empty and the totals are 0 except total_spent; `suggested` then holds last month's spending."""

    currency: str
    active: bool
    from_month: str | None = None
    total_limit: Money
    total_spent: Money
    # May be negative: over budget.
    remaining: Money
    rows: list[BudgetRow]
    daily_left: Money | None = None
    pace: BudgetPace | None = None
    suggested: dict[str, Money] | None = None
    # Last month's budgeted spending per category, fund expenses left out (plan 2, ruling 6): the budget editor's
    # "Spent … in September" hint under each row, the same figure `suggested` ceils. Only categories above 0. Response
    # only, so it may default; this server always sends it.
    previous_spent: dict[str, Money] | None = None


def _fund_always_sent(schema: dict) -> None:
    """Ruling 1 (spec §1.2): the published schema lists `fund` as required, so both generated clients always send it,
    a null included, and an explicit null can clear it. kotlinx leaves a defaulted null out of a body. The model
    itself defaults it, so a build from before plan 2, which never sends it, still passes."""
    schema["required"] = [*schema.get("required", []), "fund"]


class ExpenseIn(BaseModel):
    """POST /expenses, and the restore body. The server model defaults `fund` (spec §1.2) so an older build's POST and
    restore, which carry none, still validate; the published schema makes it required, so new clients always send it
    (null included)."""

    model_config = ConfigDict(json_schema_extra=_fund_always_sent)

    amount: Amount
    currency: Currency
    title: ExpenseTitle
    category: CategoryKey
    spent_on: date
    fund: ObjectIdStr | None = None


class ExpenseUpdate(BaseModel):
    # None means "leave it alone"; every stored field is non-null, so there is nothing to clear. `fund` is the one
    # exception (spec §1.2): an explicit null clears it and an omitted one is kept (api.update_expense reads
    # model_fields_set), so a build from before plan 2 cannot wipe it on an edit.
    model_config = ConfigDict(json_schema_extra=_fund_always_sent)

    amount: Amount | None = None
    currency: Currency | None = None
    title: ExpenseTitle | None = None
    category: CategoryKey | None = None
    spent_on: date | None = None
    fund: ObjectIdStr | None = None


class ExpenseOut(BaseModel):
    id: str
    amount: Money
    currency: str
    title: str
    category: str
    spent_on: date
    created_at: UtcMillis
    # Response only, so they may default: a client meeting an older server reads none. `fund_name` is None once the
    # goal is deleted, and the clients then say "from a fund" (spec §4.5).
    fund: str | None = None
    fund_name: str | None = None


class IncomeIn(BaseModel):
    """POST /incomes, PUT /incomes/{id} (a whole edit) and the restore body (Phase 4 spec §3). Every field required:
    it is only ever a request."""

    amount: Amount
    currency: Currency
    title: IncomeTitle
    received_on: date


class IncomeOut(BaseModel):
    """An income as the server answers it, DELETE included: restore takes it back as an IncomeIn. Response only."""

    id: str
    amount: Money
    currency: str
    title: str
    received_on: date


class MonthFigures(BaseModel):
    """One currency's month (Phase 4 spec §2): left = income - spent - into_funds. spent is the budget's figure, fund
    expenses left out; fund_spent is what funds paid for, the muted line's. into_funds and left may be negative.
    Response only."""

    currency: str
    income: Money
    spent: Money
    into_funds: Money
    left: Money
    fund_spent: Money


class CategoryTotal(BaseModel):
    category: str
    total: Money


class CurrencyTotal(BaseModel):
    currency: str
    total: Money
    by_category: list[CategoryTotal]


class FundOption(BaseModel):
    """A goal an expense may be paid from (spec §4.5): one of the expense editor's fund chips. Response only."""

    id: str
    name: str
    emoji: str | None
    currency: str


class ExpenseMonth(BaseModel):
    items: list[ExpenseOut]
    totals: list[CurrencyTotal]
    previous_totals: list[CurrencyTotal]
    categories: list[CategoryOut]
    custom_categories: bool
    budgets: list[CurrencyBudget]
    # Every goal of the user's, oldest first, reached ones too (spec §4.5, ruling 8). This server always lists them;
    # None is only an older server's, which a client reads as none.
    funds: list[FundOption] | None = None
    # The month's incomes, newest first under the read's cap, and each currency's four figures (Phase 4 spec §3). This
    # server always fills both; None is only an older server's, which the clients read as no month card at all.
    incomes: list[IncomeOut] | None = None
    figures: list[MonthFigures] | None = None
    # The month the read answers, its days (to_day inclusive), the user's start day and the month `today` falls in
    # (pay-period spec §2.4). None only from an older server.
    month: str | None = None
    from_day: date | None = None
    to_day: date | None = None
    start_day: int | None = None
    current_month: str | None = None


class AccountIn(BaseModel):
    """POST /accounts' body (spec §3). Every field required, as_of included: the generated Kotlin leaves a defaulted
    property out of the body, and the server's UTC today is not the device's local one."""

    name: AccountName
    emoji: CategoryEmoji | None
    kind: AccountKind
    type: AccountType
    currency: Currency
    balance: Balance
    as_of: date


class AccountEdit(BaseModel):
    """PUT /accounts/{id}: the details only. The currency is fixed and no snapshot is written (spec §3)."""

    name: AccountName
    emoji: CategoryEmoji | None
    kind: AccountKind
    type: AccountType


class BalanceIn(BaseModel):
    """PUT /accounts/{id}/balance (spec §2's as-of rule). Both required, as AccountIn's as_of is."""

    balance: Balance
    as_of: date


class AccountOut(BaseModel):
    """Also inside AccountDeleted, a request body: no defaulted field."""

    id: str
    name: str
    emoji: str | None
    kind: str
    type: str
    currency: str
    balance: Money
    balance_date: date


class SnapshotRow(BaseModel):
    date: Day
    balance: Balance


# ponytail: caps one account's history, 10 years of daily updates. A balance write on a new day past it is refused
# (expenses_history_full), so a delete can always hand the whole history back; a restore body is the client's word,
# so it is bounded too.
SNAPSHOT_CAP = 3700


class AccountDeleted(BaseModel):
    """What DELETE /accounts/{id} answers and the only body its restore takes (spec §3). Every field required: it is
    both a response and a request body."""

    id: ObjectIdStr
    account: AccountOut
    # Kept on restore, so the account comes back in its place in the list.
    created_at: UtcMillis
    # Oldest first. ponytail: the whole history goes to the client for Undo, as a category's moved ids do.
    snapshots: Annotated[list[SnapshotRow], Field(min_length=1, max_length=SNAPSHOT_CAP)]


class LoanIn(BaseModel):
    """POST /loans and PUT /loans/{id} (spec §3): the whole loan. Every field required, the nullable ones too: the
    generated Kotlin leaves a defaulted property out of the body."""

    person: LoanPerson
    direction: LoanDirection
    amount: Amount
    currency: Currency
    date: Day
    due: Day | None
    note: LoanNote | None
    repayments: Annotated[list[Repayment], Field(max_length=REPAYMENT_CAP)]


class RepayIn(BaseModel):
    """POST /loans/{id}/repay: one repayment more; the one-tap Repaid sends what remains, as of today."""

    amount: Amount
    date: Day


class LoanOut(BaseModel):
    """Also inside LoanDeleted, a request body: no defaulted field. `remaining` and `settled` are derived; a restore
    recomputes them."""

    id: str
    person: str
    direction: str
    amount: Money
    currency: str
    date: Day
    due: Day | None
    note: str | None
    repayments: Annotated[list[Repayment], Field(max_length=REPAYMENT_CAP)]
    remaining: Money
    settled: bool


class LoanDeleted(BaseModel):
    """What DELETE /loans/{id} answers and the only body its restore takes (spec §3). Every field required: it is both
    a response and a request body."""

    id: ObjectIdStr
    loan: LoanOut
    # Kept on restore, so the loan comes back in its place.
    created_at: UtcMillis


class GoalIn(BaseModel):
    """POST /goals and PUT /goals/{id} (spec §3): the whole goal. Every field required, the nullable ones too: the
    generated Kotlin leaves a defaulted property out of the body."""

    name: GoalName
    emoji: CategoryEmoji | None
    currency: Currency
    target: Amount
    due: Day | None
    account_id: ObjectIdStr | None
    contributions: Annotated[list[Contribution], Field(max_length=CONTRIBUTION_CAP)]


class AddIn(BaseModel):
    """POST /goals/{id}/add (spec §3): one contribution more, + in or - out."""

    amount: SignedAmount
    date: Day
    note: GoalNote | None


class GoalPace(BaseModel):
    """What a dated, unreached goal must save each month to make its date (spec §2)."""

    per_month: Money
    # This month counted.
    months_left: int


class GoalOut(BaseModel):
    """Also inside GoalDeleted, a request body: no defaulted field. Everything from `account_name` on but
    `contributions` is derived; a restore recomputes it."""

    id: str
    name: str
    emoji: str | None
    currency: str
    target: Money
    due: Day | None
    # None when it does not resolve (spec §1.1).
    account_id: str | None
    account_name: str | None
    # Date order.
    contributions: Annotated[list[Contribution], Field(max_length=CONTRIBUTION_CAP)]
    progress: Money
    # 0..1 at 4 places: the bar's fill, which the clients only draw.
    ratio: Money
    reached: bool
    pace: GoalPace | None
    overdue_months: int | None
    # Σ the amounts of the expenses paid from it, in its own currency (spec §4.5, ruling 5): derived, so a restore
    # recomputes it. Required: GoalOut is inside GoalDeleted, a request body.
    spent: Money


class GoalDeleted(BaseModel):
    """What DELETE /goals/{id} answers and the only body its restore takes (spec §3). Every field required: it is both
    a response and a request body."""

    id: ObjectIdStr
    goal: GoalOut
    # Kept on restore, so the goal comes back in its place.
    created_at: UtcMillis


class MonthNet(BaseModel):
    month: str
    # None while nothing in this currency has a snapshot or a loan dated by the month's end (spec §2).
    net: Money | None
    # The point's date: the user's month's last day, or today for the current month (pay-period spec §2.5). Response
    # only; None only from an older server.
    day: date | None = None


class AssetsOut(BaseModel):
    """GET /assets (spec §3). Response only."""

    # Every currency with an account or a loan, settled ones too: most rows first, then A-Z.
    currencies: list[str]
    # The requested one if listed, else currencies[0]; None with no account and no loan at all.
    currency: str | None
    net: Money
    assets_total: Money
    debts_total: Money
    change_vs_last_month: Money | None
    # 12, oldest first.
    months: list[MonthNet]
    # This currency's, assets first, then debts, each oldest first.
    accounts: list[AccountOut]
    # This currency's: open ones by due date, then settled ones, newest first (plan 2 deviation 2).
    loans: list[LoanOut]
    # Every person on any of the user's loans, once each, newest first: the loan sheet's suggestions.
    people: list[str]
    # The user's month start day the points were cut by (pay-period spec §2.5). None only from an older server.
    start_day: int | None = None


class GoalsOut(BaseModel):
    """GET /goals (spec §3). Response only."""

    # Open goals by due date, then reached ones, newest first (spec §2).
    goals: list[GoalOut]
    # Every asset account, in every currency: the sheet's link picker filters them to the goal's.
    accounts: list[AccountOut]


def to_out(expense: Expense, fund_names: dict[str, str]) -> ExpenseOut:
    """`fund_names` is goals.fund_names': every goal's name by id. A fund whose goal is gone has no name."""
    return ExpenseOut(
        id=str(expense.id),
        amount=expense.amount,
        currency=expense.currency,
        title=expense.title,
        category=expense.category,
        spent_on=expense.spent_on,
        created_at=expense.created_at,
        fund=expense.fund,
        fund_name=None if expense.fund is None else fund_names.get(expense.fund),
    )


StartDay = Annotated[int, Field(ge=1, le=31)]


class ExpenseSettingsIn(BaseModel):
    start_day: StartDay


class ExpenseSettingsOut(BaseModel):
    start_day: int


class BudgetFrom(BaseModel):
    """A currency whose budget is off in the current month and turns on at `from_day` (spec §1.3)."""

    currency: str
    from_day: date


class ExpenseSettingsChange(BaseModel):
    """What a start-day change did, so the client can say what moved. `to_day` is inclusive; the three current-month
    fields are None when the client sent no `today`."""

    start_day: int
    previous_start_day: int
    current_month: str | None
    from_day: date | None
    to_day: date | None
    budgets_from: list[BudgetFrom]


def to_mongo(fields: dict) -> dict:
    """Encode a partial update for ScopedRepo.update's raw $set. bson cannot encode a Decimal
    or a date on its own. Beanie's encoder turns them into Decimal128 and midnight UTC, the
    same encoding it uses when it inserts."""
    return Encoder().encode(fields)


DOCUMENTS = [
    Expense,
    ExpenseCategory,
    ExpenseBudget,
    ExpenseAccount,
    AccountSnapshot,
    ExpenseLoan,
    ExpenseGoal,
    ExpenseIncome,
    ExpenseSettings,
]
