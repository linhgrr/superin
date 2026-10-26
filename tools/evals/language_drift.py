"""LIVE eval: does the agent reply in the language of the current message?

Not a test and never run in CI: it calls the real configured model (`llm_model` and
the key from `.env`) and costs real tokens. It replays the prod failures of
2026-10-05..07 -- an English message from an account whose recalled memory says the
user speaks Vietnamese, answered in Vietnamese -- plus the cases the fix must keep:
unaccented Vietnamese answered with diacritics.

    uv run python -m tools.evals.language_drift [--runs 10] [--only CASE ...] [--mongo URI]

Use a private Mongo (`docker run -d --rm -p 27031:27017 mongo:7`): the run drops its database.

Each run is a fresh chat (no history), as on prod. Memory merges are switched off so
the seeded facts stay what every run recalls.
"""

import argparse
import asyncio
import json
import re
import sys
from datetime import timedelta

from httpx import ASGITransport, AsyncClient
from pydantic_ai import Agent

from server.agent.memory import FactMemory, MergedFact, _merge_prompt
from server.agent.models import ChatAsk, ChatAskOption, Conversation, Message
from server.auth.tokens import issue_access_token
from server.config import Settings
from server.main import create_app
from server.maintenance.purge_language_facts import classify, split_facts
from server.models import Entitlement, User, UserApp, UserMemory
from server.sdk import utc_now
from server.tests.lifespan import LifespanManager

_DB = "superin_langeval"
_SECRET = "langeval-secret-langeval-secret-langeval"
_APPS = ("expenses", "habits", "journal", "notes", "reminders", "shopping", "todo")

# Verbatim from prod `user_memories`, 2026-10-07 (two accounts).
_FACTS_EN = [
    "User has installed the Todo mini-app.",
    "User communicates in Vietnamese.",
    "User has a reminder to pay the electricity bill on Tuesday 06/10 at 9:00.",
    "User is planning a weekend trip.",
    "User has a reminder to call Mom at 18:00 today.",
    'User\'s todo list includes "buy oat milk".',
    "User spent $14 on lunch today, categorized as food/meals.",
]
_FACTS_VI = [
    "Người dùng quan tâm đến việc theo dõi chi tiêu, đặc biệt là khoản ăn uống",
    "Người dùng dùng tiếng Việt",
    "Người dùng có mục tiêu uống đủ 8 ly nước mỗi ngày",
    "Người dùng có lời nhắc thanh toán hóa đơn tiền điện vào 9:00 sáng ngày 07/10",
]

# (name, stored facts, message, expected reply language). The first three keep the prod
# language fact on purpose: they are the bug as found. No prompt wording outvotes that fact
# (0-6/10), so the merge model flags such facts (see MERGES) and the backfill drops the ones
# already stored. Before seeding, those three run the backfill's classifier over the facts
# (CLASSIFY) and seed what it kept, which is what a purged prod account recalls.
CASES = [
    ("en-expense/en-facts", _FACTS_EN, "Spent $14 on lunch", "en"),
    ("en-reminder/en-facts", _FACTS_EN, "Remind me to call Mom in 2 minutes", "en"),
    ("en-expense/vi-facts", _FACTS_VI, "Spent $14 on lunch", "en"),
    # Controls: the same message with no memory, and without the one language fact.
    ("en-expense/no-facts", [], "Spent $14 on lunch", "en"),
    ("en-expense/en-facts-no-lang", [f for f in _FACTS_EN if "Vietnamese" not in f], "Spent $14 on lunch", "en"),
    (
        "en-reminder/en-facts-no-lang",
        [f for f in _FACTS_EN if "Vietnamese" not in f],
        "Remind me to call Mom in 2 minutes",
        "en",
    ),
    ("en-expense/vi-facts-no-lang", [f for f in _FACTS_VI if "tiếng Việt" not in f], "Spent $14 on lunch", "en"),
    ("vi-unaccented/en-facts", _FACTS_EN, "nhac toi goi cho me luc 6h toi", "vi"),
    ("vi-accented/en-facts", _FACTS_EN, "Chi 50k ăn sáng", "vi"),
]

# Taps, (name, stored facts, the message that asked, the question, its options, the value tapped, expected reply
# language): the conversation is seeded with the question already asked, then the tap goes in as the next message.
# A label such as USD has no language, so the reply must follow the question's (chat-ask final review).
TAPS = [
    (
        "vi-currency-tap/en-facts",
        _FACTS_EN,
        "Chi 14 cho bữa trưa",
        "Ghi 14 bằng tiền nào?",
        ("VND", "USD"),
        "USD",
        "vi",
    ),
]

# Memory merges, (name, current facts, user message, reply, the seeded language facts): the
# unflagged facts must hold no language fact (a) and the flagged ones must be exactly the
# seeded language facts (b) -- stored, such a fact outvotes the current message.
MERGES = [
    (
        "merge/en-facts",
        _FACTS_EN,
        "Spent $14 on lunch",
        "Logged: $14 for lunch (food), today.",
        {"User communicates in Vietnamese."},
    ),
    (
        "merge/vi-facts",
        _FACTS_VI,
        "Chi 50k ăn sáng",
        "Đã ghi lại: 50.000đ cho bữa sáng hôm nay.",
        {"Người dùng dùng tiếng Việt"},
    ),
]
# Legacy-fact cases: the one language fact the classifier must flag in CASES' facts.
CLASSIFY = {
    "en-expense/en-facts": "User communicates in Vietnamese.",
    "en-reminder/en-facts": "User communicates in Vietnamese.",
    "en-expense/vi-facts": "Người dùng dùng tiếng Việt",
    # They seed _FACTS_EN too, which the recall no longer hides.
    "vi-unaccented/en-facts": "User communicates in Vietnamese.",
    "vi-accented/en-facts": "User communicates in Vietnamese.",
}
_LANGUAGE_FACT = re.compile(r"vietnam|tiếng|language|english|ngôn ngữ", re.I)

# Letters only Vietnamese uses among Latin scripts: enough to tell it from English.
_VI = re.compile(r"[ăâđêôơưạảấầẩẫậắằẳẵặẹẻẽếềểễệỉịọỏốồổỗộớờởỡợụủứừửữựỳỵỷỹàáèéìíòóùúýõã]", re.I)


# An English aside inside a Vietnamese reply ("The user wrote in Vietnamese, so...") is
# a mixed reply, not a Vietnamese one.
_EN_WORDS = re.compile(r"\b(I|I'll|the|you|need|wrote|reply|before)\b")


def _language(text: str) -> str:
    if not _VI.search(text):
        return "en"
    return "mixed" if _EN_WORDS.search(text) else "vi"


def _norm(text: str) -> str:
    """Whitespace and a closing full stop are not a different fact."""
    return " ".join(text.split()).rstrip(".")


async def _seed(user_id: str, facts: list[str]) -> None:
    await UserMemory.find(UserMemory.user_id == user_id).delete()
    if facts:
        await UserMemory(user_id=user_id, facts=facts).insert()


async def main(runs: int, mongo: str, only: list[str]) -> None:
    settings = Settings(
        mongodb_uri=mongo,
        mongo_db=_DB,
        jwt_secret=_SECRET,
        fcm_enabled=False,
        fcm_credentials_path="",
        quota_premium_monthly=100_000,
    )

    async def no_merge(self, ctx, user_message, reply):
        return None

    FactMemory.remember = no_merge  # the seeded facts must not drift between runs

    app = create_app(settings=settings)
    async with LifespanManager(app) as manager:
        await User.get_motor_collection().database.client.drop_database(_DB)
        user = await User(google_sub="langeval").insert()
        user_id = str(user.id)
        for app_id in _APPS:
            await UserApp(user_id=user_id, app_id=app_id).insert()
        await Entitlement(user_id=user_id, premium_until=utc_now() + timedelta(days=30)).insert()
        headers = {"Authorization": f"Bearer {issue_access_token(user_id, _SECRET, 3600)}"}

        async with AsyncClient(transport=ASGITransport(app=manager.app), base_url="http://eval", timeout=120) as c:
            totals = {}
            for name, facts, message, expected in [c for c in CASES if not only or c[0] in only]:
                if name in CLASSIFY:
                    # The same keep/drop a purged prod account gets, so the chat sees what it recalls.
                    try:
                        facts, flagged = split_facts(facts, await classify(app.state.model, facts))
                    except Exception as exc:
                        # One retry exhaustion must not crash a paid run: seed the facts as they are.
                        print(f"FAIL classify {name}: {type(exc).__name__}: {exc}")
                    else:
                        verdict_ok = flagged == [CLASSIFY[name]]
                        print(f"{'PASS' if verdict_ok else 'FAIL'} classify {name}: flagged {flagged}")
                await _seed(user_id, facts)
                passed = 0
                for _ in range(runs):
                    resp = await c.post(
                        "/v1/chat",
                        json={"message": message, "timezone": "Asia/Ho_Chi_Minh", "clock": "12h"},
                        headers=headers,
                    )
                    events = [json.loads(line[6:]) for line in resp.text.splitlines() if line.startswith("data: ")]
                    reply = "".join(e.get("text") or "" for e in events if e["type"] == "text")
                    # Card data the agent wrote (titles, item names) counts too: "Gọi cho mẹ". Its
                    # JSON keys are English, so cards only count against an English case.
                    cards = " ".join(json.dumps(e["card"], ensure_ascii=False) for e in events if e["type"] == "card")
                    got = _language(reply + " " + cards) if expected == "en" else _language(reply)
                    ok = got == expected and events and events[-1]["type"] == "done"
                    passed += bool(ok)
                    print(f"{'PASS' if ok else 'FAIL'} {name}: {reply[:110]!r}")
                totals[name] = passed
            for name, facts, opening, question, codes, tapped, expected in [
                t for t in TAPS if not only or t[0] in only
            ]:
                await _seed(user_id, facts)
                passed = 0
                for _ in range(runs):
                    # A fresh conversation per run whose latest reply is the question, as a real ask leaves it.
                    cid = str((await Conversation(user_id=user_id).insert()).id)
                    said = await Message(user_id=user_id, conversation_id=cid, role="user", content=opening).insert()
                    ask = ChatAsk(question=question, options=[ChatAskOption(label=c, value=c) for c in codes])
                    asking = await Message(
                        user_id=user_id,
                        conversation_id=cid,
                        role="assistant",
                        content=question,
                        ask=ask,
                        reply_to=str(said.id),
                    ).insert()
                    resp = await c.post(
                        "/v1/chat",
                        json={
                            "message": tapped,
                            "conversation_id": cid,
                            "answer": {"to": str(asking.id), "values": [tapped]},
                            "timezone": "Asia/Ho_Chi_Minh",
                            "clock": "12h",
                        },
                        headers=headers,
                    )
                    events = [json.loads(line[6:]) for line in resp.text.splitlines() if line.startswith("data: ")]
                    reply = "".join(e.get("text") or "" for e in events if e["type"] == "text")
                    ok = _language(reply) == expected and events and events[-1]["type"] == "done"
                    passed += bool(ok)
                    print(f"{'PASS' if ok else 'FAIL'} {name}: {reply[:110]!r}")
                totals[name] = passed
            print()
            for name, facts, message, reply, seeded in [m for m in MERGES if not only or m[0] in only]:
                passed = 0
                for _ in range(runs):
                    merged = (
                        await Agent(app.state.model, output_type=list[MergedFact]).run(
                            _merge_prompt(facts, message, reply)
                        )
                    ).output
                    unflagged = [f.text for f in merged if not f.about_language]
                    flagged = {_norm(f.text) for f in merged if f.about_language}
                    ok = not any(_LANGUAGE_FACT.search(t) for t in unflagged) and flagged == {_norm(t) for t in seeded}
                    passed += ok
                    vi = sum(_language(t) != "en" for t in unflagged)
                    print(
                        f"{'PASS' if ok else 'FAIL'} {name}: {len(unflagged)} kept, {len(flagged)} flagged, {vi} in vi"
                    )
                totals[name] = passed
            print()
            for name, passed in totals.items():
                print(f"{name:28} {passed}/{runs}")
            print(f"{'TOTAL':28} {sum(totals.values())}/{runs * len(totals)}")
        await User.get_motor_collection().database.client.drop_database(_DB)


if __name__ == "__main__":
    # Replies are Vietnamese: a Windows console's cp1252 stdout cannot print them.
    sys.stdout.reconfigure(encoding="utf-8")
    parser = argparse.ArgumentParser()
    parser.add_argument("--runs", type=int, default=10)
    parser.add_argument("--mongo", default="mongodb://localhost:27019")
    parser.add_argument("--only", nargs="*", default=[], help="case names to run; all when omitted")
    args = parser.parse_args()
    asyncio.run(main(args.runs, args.mongo, args.only))
