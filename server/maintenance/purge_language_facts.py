"""One-off backfill: drop stored memory facts about the user's language.

The merge model flags such facts from now on (server/agent/memory.py `MergedFact`); this
cleans the ones stored before it did. Dry-run by default: it prints user ids and the facts
it would drop. `--apply` writes.

    docker compose exec api uv run --no-sync python -m server.maintenance.purge_language_facts \
        --mongo mongodb://mongo:27017 --db <prod db> [--apply]

The model and key come from the container's Settings, as the server builds them.
"""

import argparse
import asyncio
import json
import sys
from collections.abc import Callable

from beanie import init_beanie
from motor.motor_asyncio import AsyncIOMotorClient
from pydantic_ai import Agent, ModelRetry
from pydantic_ai.models import Model

from server.agent.memory import MergedFact
from server.agent.model import build_model
from server.config import Settings
from server.models import UserMemory
from server.sdk import utc_now


def _classify_prompt(facts: list[str]) -> str:
    return (
        "Classify each stored fact about a user. Return every fact unchanged, in order, with "
        "about_language set: true when it says which language the user communicates in or wants "
        "replies in (speaks, writes, prefers); false for a language they study or teach, or a country "
        "or currency. Do not reword, merge, add or drop facts.\n\n"
        f"Facts:\n{json.dumps(facts, ensure_ascii=False)}"
    )


def _squash(text: str) -> str:
    return " ".join(text.split())


async def classify(model: Model, facts: list[str]) -> list[MergedFact]:
    """The model's verdict on each fact, in order; the eval imports this to measure it."""
    agent = Agent(model, output_type=list[MergedFact], retries={"output": 1})

    @agent.output_validator
    def echoes_every_fact_in_order(output: list[MergedFact]) -> list[MergedFact]:
        # `split_facts` pairs by position, so an echo that drifted must fail, never guess.
        if len(output) != len(facts) or any(_squash(o.text) != _squash(f) for o, f in zip(output, facts, strict=True)):
            raise ModelRetry(f"Return exactly the {len(facts)} given facts, unchanged and in the same order.")
        return output

    return (await agent.run(_classify_prompt(facts))).output


def split_facts(facts: list[str], verdict: list[MergedFact]) -> tuple[list[str], list[str]]:
    """(kept, dropped) stored facts, paired with the verdict by position."""
    kept: list[str] = []
    dropped: list[str] = []
    for fact, judged in zip(facts, verdict, strict=True):
        (dropped if judged.about_language else kept).append(fact)
    return kept, dropped


async def purge(
    model: Model, apply: bool, echo: Callable[[str], None] = print
) -> tuple[dict[str, list[str]], dict[str, str]]:
    """(dropped facts, skip reasons) per user; stored only when `apply`. Beanie must be initialised.

    One failed model call (the prod VPS drops outbound network now and then) skips that user
    and the run goes on.
    """
    dropped: dict[str, list[str]] = {}
    skipped: dict[str, str] = {}
    async for memory in UserMemory.find_all():
        if not memory.facts:
            continue
        try:
            _, gone = split_facts(memory.facts, await classify(model, memory.facts))
            if gone and apply:
                # $pull, not a $set of the kept list: a fact a live merge wrote since the read survives.
                await UserMemory.find_one(UserMemory.id == memory.id).update(
                    {"$pull": {"facts": {"$in": gone}}, "$set": {"updated_at": utc_now()}}
                )
        except Exception as exc:
            skipped[memory.user_id] = f"{type(exc).__name__}: {exc}"
            echo(f"{memory.user_id} skipped ({skipped[memory.user_id]})")
            continue
        if gone:
            dropped[memory.user_id] = gone
        echo(f"{memory.user_id} {json.dumps(gone, ensure_ascii=False) if gone else 'nothing'}")
    return dropped, skipped


async def main(mongo: str, db: str, apply: bool) -> None:
    client = AsyncIOMotorClient(mongo)
    try:
        await init_beanie(database=client[db], document_models=[UserMemory])
        dropped, skipped = await purge(build_model(Settings()), apply)
        verb = "dropped" if apply else "would drop"
        print(f"{verb} {sum(map(len, dropped.values()))} fact(s) for {len(dropped)} user(s); {len(skipped)} skipped")
    finally:
        client.close()


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    parser = argparse.ArgumentParser()
    parser.add_argument("--mongo", required=True)
    parser.add_argument("--db", required=True)
    parser.add_argument("--apply", action="store_true", help="write the changes; dry-run otherwise")
    args = parser.parse_args()
    asyncio.run(main(args.mongo, args.db, args.apply))
