"""Money lent and borrowed (spec §1.3, §2): a loan keeps its repayments, and what remains is derived from them, never
edited. Nothing here moves an account's balance: a loan is its own row in the net worth."""

from datetime import date
from decimal import Decimal

from pydantic import ValidationError

from server.sdk import AppContext, AppError

from .accounts import check_day
from .budgets import plain_amount
from .categories import plain
from .models import REPAYMENT_CAP, ExpenseLoan, LoanDeleted, LoanIn, LoanOut, Repayment, to_mongo

LENT = "lent"


def _not_found() -> AppError:
    return AppError("expenses_not_found", status_code=404)


def remaining(loan) -> Decimal:
    """What is still owed (spec §1.3): the amount less every repayment. 0 is settled."""
    return plain_amount(loan.amount - sum((r.amount for r in loan.repayments), Decimal(0)))


def to_loan_out(row: ExpenseLoan) -> LoanOut:
    left = remaining(row)
    return LoanOut(
        id=str(row.id),
        person=row.person,
        direction=row.direction,
        amount=row.amount,
        currency=row.currency,
        date=row.date,
        due=row.due,
        note=row.note,
        repayments=row.repayments,
        remaining=left,
        settled=left <= 0,
    )


def check_loan(body: LoanIn) -> None:
    """Spec §1.3, §2: no date in the future or before 2000, no repayment before the loan (plan 2 deviation 1), and
    never more repaid than lent."""
    check_day(body.date)
    for r in body.repayments:
        check_day(r.date)
        if r.date < body.date:
            raise AppError("expenses_repay_before_loan", status_code=422)
    if sum((r.amount for r in body.repayments), Decimal(0)) > body.amount:
        raise AppError("expenses_repay_over", status_code=422)


def _repayments(rows) -> list[dict]:
    # Oldest first, each amount plain: the stored list is what LoanOut answers.
    return [{"amount": plain_amount(r.amount), "date": r.date} for r in sorted(rows, key=lambda r: r.date)]


def _fields(body: LoanIn) -> dict:
    return {
        "person": body.person,
        "direction": body.direction,
        "amount": plain_amount(body.amount),
        "currency": body.currency,
        "date": body.date,
        "due": body.due,
        # An empty note is no note.
        "note": body.note or None,
        "repayments": _repayments(body.repayments),
    }


async def user_loans(ctx: AppContext) -> list[ExpenseLoan]:
    """Every loan of the user's, oldest first.

    ponytail: unbounded and read whole, as spec §1.3 allows; read only this currency's, or page the settled ones, if
    someone's list grows heavy.
    """
    return await ctx.repo(ExpenseLoan).find().sort("created_at", "_id").to_list()


def order_loans(rows: list) -> list:
    """As the view lists them (plan 2 deviation 2): open ones by due date, soonest first and undated last, ties oldest
    first; then the settled ones, newest first."""
    open_ = sorted(
        (r for r in rows if remaining(r) > 0),
        key=lambda r: (r.due is None, r.due or date.max, r.created_at, str(r.id)),
    )
    done = sorted((r for r in rows if remaining(r) <= 0), key=lambda r: (r.created_at, str(r.id)), reverse=True)
    return open_ + done


def people_of(rows: list) -> list[str]:
    """Every person named on a loan, once per name ignoring case, accents and spacing, newest loan first, in that loan's
    spelling (plan 2 deviation 2)."""
    seen: set[str] = set()
    out: list[str] = []
    for r in sorted(rows, key=lambda r: (r.created_at, str(r.id)), reverse=True):
        key = plain(r.person)
        if key not in seen:
            seen.add(key)
            out.append(r.person)
    return out


async def find_loan(ctx: AppContext, loan_id: str) -> ExpenseLoan:
    row = await ctx.repo(ExpenseLoan).get(loan_id)
    if row is None:
        raise _not_found()
    return row


def find_loans(rows: list, text: str) -> list:
    """A loan by its id, settled or not; else every open loan of the person named, matched ignoring case, accents and
    spacing, as an account's name is (spec §5.1). Names are not unique, so this may be several."""
    by_id = [r for r in rows if str(r.id) == text]
    if by_id:
        return by_id
    wanted = plain(text)
    return [r for r in rows if plain(r.person) == wanted and remaining(r) > 0]


async def create_loan(ctx: AppContext, body: LoanIn) -> ExpenseLoan:
    check_loan(body)
    return await ctx.repo(ExpenseLoan).insert(**_fields(body))


async def edit_loan(ctx: AppContext, loan_id: str, body: LoanIn) -> ExpenseLoan:
    """PUT: the whole loan, repayments included (spec §4.4). The currency may change: a loan is no account."""
    check_loan(body)
    row = await ctx.repo(ExpenseLoan).update(loan_id, to_mongo(_fields(body)))
    if row is None:
        raise _not_found()
    return row


async def repay(ctx: AppContext, row: ExpenseLoan, amount: Decimal, day: date) -> ExpenseLoan:
    """One repayment more (spec §3): the one-tap Repaid, and expenses.repay.

    ponytail: read, then write the whole list; two repayments of one loan landing at the same moment could pass the
    check together. Each client sends one write at a time.
    """
    check_day(day)
    if day < row.date:
        raise AppError("expenses_repay_before_loan", status_code=422)
    if amount > remaining(row):
        raise AppError("expenses_repay_over", status_code=422)
    if len(row.repayments) >= REPAYMENT_CAP:
        raise AppError("expenses_repayments_full", status_code=409)
    listed = [*row.repayments, Repayment(amount=amount, date=day)]
    updated = await ctx.repo(ExpenseLoan).update(str(row.id), to_mongo({"repayments": _repayments(listed)}))
    if updated is None:
        raise _not_found()
    return updated


async def delete_loan(ctx: AppContext, loan_id: str) -> LoanDeleted:
    # The answer is built before anything is deleted: should it fail, the loan stays.
    row = await find_loan(ctx, loan_id)
    out = LoanDeleted(id=str(row.id), loan=to_loan_out(row), created_at=row.created_at)
    if await ctx.repo(ExpenseLoan).delete(loan_id) is None:
        raise _not_found()  # deleted meanwhile
    return out


async def restore_loan(ctx: AppContext, loan_id: str, body: LoanDeleted) -> ExpenseLoan:
    if body.id != loan_id or body.loan.id != loan_id:
        raise _not_found()
    a = body.loan
    # The body is the client's word: check all of it before restore() claims the one-time marker, so a rejected body
    # leaves the Undo usable.
    try:
        fields = LoanIn(
            person=a.person,
            direction=a.direction,
            amount=a.amount,
            currency=a.currency,
            date=a.date,
            due=a.due,
            note=a.note,
            repayments=a.repayments,
        )
    except ValidationError:
        raise _not_found() from None
    check_loan(fields)
    # ScopedRepo.restore brings back only a loan this user deleted, once (wave-2 §1.4).
    row = await ctx.repo(ExpenseLoan).restore(loan_id, **_fields(fields), created_at=body.created_at)
    if row is None:
        raise _not_found()
    return row
