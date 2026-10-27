from server.sdk import AppContext, ContextList

from .accounts import user_accounts
from .categories import spoken_name, user_categories
from .goals import user_goals
from .loans import order_loans, remaining, user_loans


async def expenses_context(ctx: AppContext) -> list[ContextList]:
    """Expenses' preloaded lists (tool contract v2 §5.2): the ids its tools take, in each list tool's order, with no
    balances or running totals, so an expense logged this turn leaves the block (and the prefix cache) as it was."""
    categories = await user_categories(ctx)
    accounts = await user_accounts(ctx)
    funds = await user_goals(ctx)
    loans = [r for r in order_loans(await user_loans(ctx)) if remaining(r) > 0]
    return [
        # A default the user renamed reads food: Xe, so the model never takes a key for a name.
        ContextList(
            "expenses categories",
            "key: name",
            tuple(f"{r.key}: {spoken_name(r)}" for r in categories),
            "expenses.categories",
        ),
        ContextList(
            "expenses accounts",
            "id: name, currency",
            tuple(f"{r.id}: {r.name} ({r.currency})" for r in accounts),
            "expenses.accounts",
        ),
        ContextList(
            "expenses funds",
            "id: name, currency",
            tuple(f"{r.id}: {r.name} ({r.currency})" for r in funds),
            "expenses.goals",
        ),
        ContextList(
            # The amount lent is fixed for life, unlike what remains: it tells two loans to one person apart
            # without a repayment changing the block.
            "expenses open loans",
            "id: person (direction, amount lent, currency)",
            tuple(f"{r.id}: {r.person} ({r.direction}, {r.amount:f}, {r.currency})" for r in loans),
            "expenses.loans",
        ),
    ]
