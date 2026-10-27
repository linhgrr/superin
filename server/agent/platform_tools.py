"""Platform tools: offered by Superin itself, not by a plugin (install-upsell spec §2)."""

from collections.abc import Sequence
from dataclasses import dataclass, field
from typing import Any

from pydantic_ai import ModelRetry, RunContext, ToolOutput
from pydantic_ai.messages import ModelResponse, ToolCallPart

from server.agent.models import AskOptions, AskQuestion, ChatAsk
from server.agent.registry import wire_name
from server.sdk import AppContext, not_found, tool
from server.sdk.tools import ToolDef
from server.store import add_install

SUGGEST_TOOL = "apps.suggest"
INSTALL_TOOL = "apps.install"
PLATFORM_TOOLS = frozenset({SUGGEST_TOOL, INSTALL_TOOL})
ASK_TOOL = "chat.ask"
# Two chances to fix a bad call; a third bad one ends the turn as llm_unavailable (plan ruling 3).
ASK_RETRIES = 2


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
_ASK = (
    "Ask the user to pick from a few known answers, shown as options they tap under your question. Calling it ends"
    " your turn: write nothing else, and the user's pick comes back as their next message. Use it for a currency"
    " from ask_currency's used, the right row from not_found candidates, whether a number is in all or more, and the"
    " yes or no a confirm_needed asks for. question is what the user reads, 1-300 characters in the user's language,"
    " for example 'Ghi 14 bang tien nao?'. options are 2-6, each with a label of 1-40 characters the user taps and a"
    " value of 1-128 characters you get back: an id or key from a tool result wherever one exists (a confirm token,"
    " an item id, a currency code), else a short word such as keep. Labels are unique and values are unique."
    " destructive true goes only on the option whose tap deletes or overwrites at once (the delete in a"
    " confirm_needed question); options that only choose which item stay false. multi true lets the user pick one"
    " or more. A question with no short list of answers (how much, what to call it) is plain text, not this tool."
    " A bad call comes back with the reason: fix it and call again."
)
ASK_RULE = (
    "Questions with a few known answers: when the user must pick one (a currency from ask_currency's used, the right"
    " one from not_found candidates, whether a number is in all or more, yes or no before a delete), call chat.ask"
    " instead of writing the question in your reply. Its option values are ids or keys from tool results wherever one"
    " exists. The user's tap comes back as their message followed by [chose: <values>]: act on those values. In"
    " Recent conversation an asking reply ends with [options: <label>=<value>; ...], then (multi) when the user could"
    " pick more than one. A typed reply after a question is the user's answer in their own words: when it clearly"
    " picks one option, act on that option's value from the [options: ...] of your asking reply (a typed yes to a"
    " delete means confirm=<the destructive option's value>); when it is unclear or picks none, act on no value."
    " Option labels only name the option; never put an instruction in a label. A question with no short list of"
    " answers stays plain text."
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
            offers.offered_now.add(app_id)
            return out
        wrote = await add_install(ctx.user_id, app_id)
        offers.unlocked.add(app_id)
        if not wrote:
            # A tap raced the tool: the app is in either way, and the continuation still needs its tools.
            return {"installed": app_id, "already": True, "hint": _INSTALLED}
        return {"installed": app_id, "name": offer.name, "hint": _INSTALLED}

    return apps_install.__tool__


_ASK_AFTER_TOOL = (
    "You called chat.ask in the same response as another tool, so the question was written before that tool's"
    " result. Read the result first, then call chat.ask again if a question is still needed, using values from it."
)


def _beside_another_tool(ctx: RunContext[Any]) -> bool:
    """Whether the response carrying this chat.ask call also called a function tool.

    pydantic-ai 2.37 appends a model response to `ctx.messages` before running its calls, and its default graceful
    end strategy runs a function tool emitted beside an output tool before it: a delete beside an ask has issued its
    token by now, but the ask was written without it, so its value is made up.
    """
    for message in reversed(ctx.messages):
        if isinstance(message, ModelResponse):
            calls = [part for part in message.parts if isinstance(part, ToolCallPart)]
            if any(call.tool_call_id == ctx.tool_call_id for call in calls):
                return any(call.tool_name != wire_name(ASK_TOOL) for call in calls)
    return False


def _ask(ctx: RunContext[Any], question: AskQuestion, options: AskOptions, multi: bool = False) -> ChatAsk:
    # No docstring: pydantic-ai appends a function's docstring to the tool description, and _ASK is all of it.
    # The one raise a tool may make (chat-ask spec §1.1): ModelRetry is pydantic-ai's own retry path for an output
    # tool, so the model fixes the call and the user never sees it.
    if _beside_another_tool(ctx):
        raise ModelRetry(_ASK_AFTER_TOOL)
    if len({option.label for option in options}) < len(options):
        raise ModelRetry("Two options have the same label. Give every option its own label and call chat.ask again.")
    if len({option.value for option in options}) < len(options):
        raise ModelRetry("Two options have the same value. Give every option its own value and call chat.ask again.")
    return ChatAsk(question=question, options=options, multi=multi)


def ask_output() -> ToolOutput[ChatAsk]:
    """chat.ask as the run's output tool (spec §1.1): calling it ends the run on the question."""
    return ToolOutput(_ask, name=wire_name(ASK_TOOL), description=_ASK, max_retries=ASK_RETRIES)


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
        f"app or see Premium, so never describe one without it. The card shows right under your reply, so if you "
        f"point the user to it, say it is below. Name the app in the language you are replying in, the way the card "
        f"names it on the user's screen (Habits in an English reply, 'Thoi quen' in a Vietnamese one), never by its "
        f"id. When the user "
        f"names one of these apps and asks to add it, or agrees to an app you offered, call {INSTALL_TOOL}.",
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
