"""Platform tools: offered by Superin itself, not by a plugin (install-upsell spec §2)."""

from collections.abc import Sequence
from dataclasses import dataclass, field

from server.sdk import AppContext, not_found, tool
from server.sdk.tools import ToolDef
from server.store import add_install

SUGGEST_TOOL = "apps.suggest"
INSTALL_TOOL = "apps.install"
PLATFORM_TOOLS = frozenset({SUGGEST_TOOL, INSTALL_TOOL})


def first_sentence(text: str) -> str:
    head, dot, _ = text.partition(". ")
    return head + "." if dot else text


@dataclass(frozen=True)
class Offer:
    """An app this user could add: not installed, or installed with its Premium lapsed."""

    app_id: str
    name: str
    premium: bool
    # Installed, but premium with the plan lapsed: adding it back means upgrading, not installing.
    lapsed: bool
    # The first sentence of each of its tools' descriptions: what the app does, in the model's own words.
    does: Sequence[str]


@dataclass
class AppOffers:
    """What one chat turn may offer or add, shared by both tools, the prompt and the loop (spec §2.1).

    Built per request in `api.chat`. `unlockable` holds the tools of the apps apps.install can add and the user can
    use at once; the loop hides them until `unlocked` names their app (§2.6). `offered_before` is this conversation's
    earlier offers, filled by `run_turn` once the conversation is known; `offered_now` is this turn's.
    """

    offers: dict[str, Offer]
    premium_active: bool
    live: frozenset[str] = frozenset()
    unlockable: dict[str, list[ToolDef]] = field(default_factory=dict)
    unlocked: set[str] = field(default_factory=set)
    offered_before: set[str] = field(default_factory=set)
    offered_now: set[str] = field(default_factory=set)

    def candidates(self) -> list[dict]:
        return [{"id": o.app_id, "name": o.name, "premium": o.premium} for o in self.offers.values()]

    def needs_premium(self, offer: Offer) -> bool:
        return offer.premium and not self.premium_active


_SUGGEST = (
    "Offer the user an app from 'Apps the user can add' that would do what they asked, when they have not asked to "
    "add it. app_id is an id from that list. The user sees a card and decides. Returns suggested, with needs_premium "
    "true when the card offers Premium instead of an install, or already_offered when this conversation offered it "
    "before (then do not offer it again). An app already installed, or added earlier in this turn, answers "
    "already_installed: use its tools. A wrong id answers not_found with candidates."
)
_INSTALL = (
    "Add an app from 'Apps the user can add' to the user's apps. Only when the user named this app and asked to add "
    "it, or agreed to your offer of it; otherwise call apps.suggest. app_id is an id from that list. Returns "
    "installed; its tools are yours from the next step, so carry on with what the user asked. A Premium app while "
    "the user is on the free plan answers needs_premium and adds nothing; the user then sees an upgrade card. An "
    "app that is already installed answers installed with already true: use its tools. A wrong id answers "
    "not_found with candidates."
)
_ALREADY_OFFERED = (
    "You already offered this app in this conversation and its card is above. Do not offer it again; answer what "
    "the user asked."
)
_UPGRADE_CARD = (
    "The card offers Premium. In one or two sentences say what this app would do for the request, using only its "
    "line in 'Apps the user can add'; never state a price."
)
_INSTALLED = "Added. Its tools are available from your next step; carry on with what the user asked."
_NEEDS_PREMIUM = (
    "Nothing was added: this app needs Premium and the user is on the free plan. An upgrade card is shown. In one or "
    "two sentences say what Premium would do for this request; never state a price."
)
_LIVE = "It is installed and its tools are yours; use them."
_HONESTY = (
    "Premium, honestly: say in one or two sentences that the app is part of Premium and what it would do for this "
    "request, using only what its line above says. The card lets the user see Premium. Never state or guess a "
    "price, a discount, a trial or a deadline; never call Premium free or present it as a deal, "
    "an offer or a promotion; never press. If a free app or a plain answer "
    "does the job, do that instead of mentioning Premium. Offer an app once per conversation: if the user declines "
    "or moves on, do not bring it up again unless they ask."
)


def suggest_tool(offers: AppOffers) -> ToolDef:
    """`apps.suggest`: the gentle default. The loop turns a fresh offer into an `app_suggestion` event."""

    @tool(SUGGEST_TOOL, _SUGGEST, read_only=True)
    async def apps_suggest(ctx: AppContext, app_id: str) -> dict:
        offer = offers.offers.get(app_id)
        if offer is None or app_id in offers.unlocked:
            # `unlocked`: installed earlier in this turn, so its tools are the model's already.
            if app_id in offers.live or app_id in offers.unlocked:
                return {"error": "already_installed", "app_id": app_id, "hint": _LIVE}
            return not_found("app", offers.candidates())
        if app_id in offers.offered_before or app_id in offers.offered_now:
            # Ok, not an error: "how do I upgrade?" after an offer is fine. Only a second card would nag.
            return {"suggested": app_id, "already_offered": True, "hint": _ALREADY_OFFERED}
        offers.offered_now.add(app_id)
        needs_premium = offers.needs_premium(offer)
        out = {"suggested": app_id, "name": offer.name, "premium": offer.premium, "needs_premium": needs_premium}
        if needs_premium:
            out["hint"] = _UPGRADE_CARD
        return out

    return apps_suggest.__tool__


def install_tool(offers: AppOffers) -> ToolDef:
    """`apps.install`: consent is the model's judgement, which an install can afford because it is a reversible row
    insert (spec §1). The loop turns a fresh install into an `app_installed` event, a `needs_premium` into a card."""

    @tool(INSTALL_TOOL, _INSTALL)
    async def apps_install(ctx: AppContext, app_id: str) -> dict:
        offer = offers.offers.get(app_id)
        if offer is None:
            if app_id in offers.live:
                return {"installed": app_id, "already": True, "hint": _INSTALLED}
            return not_found("app", offers.candidates())
        if offers.needs_premium(offer):
            out = {
                "error": "needs_premium",
                "app_id": app_id,
                "name": offer.name,
                "upgrade": "premium",
                "hint": _NEEDS_PREMIUM,
            }
            if app_id in offers.offered_now:
                # The loop draws no second card for an app already carded this turn.
                out["already_carded"] = True
            offers.offered_now.add(app_id)
            return out
        wrote = await add_install(ctx.user_id, app_id)
        offers.unlocked.add(app_id)
        if not wrote:
            # A tap raced the tool: the app is in either way, and the continuation still needs its tools.
            return {"installed": app_id, "already": True, "hint": _INSTALLED}
        return {"installed": app_id, "name": offer.name, "hint": _INSTALLED}

    return apps_install.__tool__


def offers_prompt(offers: AppOffers) -> str | None:
    """The prompt block (spec §2.2); None with nothing to offer."""
    if not offers.offers:
        return None
    plan = (
        "The user has Premium."
        if offers.premium_active
        else "The user is on the free plan; an app marked (Premium) needs the paid Premium plan."
    )
    lines = []
    for o in offers.offers.values():
        mark = " (Premium, already installed; Premium lapsed)" if o.lapsed else " (Premium)" if o.premium else ""
        lines.append(f"- {o.app_id}{mark}: {' '.join(o.does)}")
    parts = [
        f"Apps the user can add (not usable yet). {plan} When the user asks for something one of these does, call "
        f"{SUGGEST_TOOL} with its id instead of saying you cannot. Whenever your reply brings up one of these apps or "
        f"Premium, call {SUGGEST_TOOL} for that app in the same turn: its card is the only way the user can add the "
        f"app or see Premium, so never describe one without it. When the user names one of these apps and asks to "
        f"add it, or agrees to an app you offered, call {INSTALL_TOOL}.",
        "\n".join(lines),
    ]
    again = [a for a in offers.offers if a in offers.offered_before]
    if again:
        parts.append(
            f"Already offered in this conversation: {', '.join(again)}. Do not offer these again unless the user asks "
            f"about them; if the user agrees to one of them, call {INSTALL_TOOL} with its id."
        )
    if not offers.premium_active and any(o.premium for o in offers.offers.values()):
        parts.append(_HONESTY)
    return "\n".join(parts)
