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
import os
import sys

from beanie import init_beanie
from motor.motor_asyncio import AsyncIOMotorClient
from pydantic_ai import Agent
from pydantic_ai.models import Model, infer_model

from server.agent.memory import MergedFact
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


async def classify(model: Model, facts: list[str]) -> list[MergedFact]:
    """The model's verdict on each fact; the eval imports this to measure it."""
    return (await Agent(model, output_type=list[MergedFact]).run(_classify_prompt(facts))).output


def build_model(settings: Settings) -> Model:
    """The server's own model resolution (server/main.py): one LLM_API_KEY for any provider."""
    provider = settings.llm_model.partition(":")[0]
    if settings.llm_api_key and provider:
        os.environ.setdefault(f"{provider.upper()}_API_KEY", settings.llm_api_key)
    return infer_model(settings.llm_model)


async def purge(model: Model, apply: bool) -> dict[str, list[str]]:
    """Flagged facts per user; stored only when `apply`. Beanie must be initialised."""
    dropped: dict[str, list[str]] = {}
    async for memory in UserMemory.find_all():
        if not memory.facts:
            continue
        verdict = await classify(model, memory.facts)
        # Judge a stored fact by the model's flag on its exact text; anything it did not return stays.
        flagged = {f.text for f in verdict if f.about_language}
        gone = [fact for fact in memory.facts if fact in flagged]
        if not gone:
            continue
        dropped[memory.user_id] = gone
        if apply:
            kept = [fact for fact in memory.facts if fact not in flagged]
            await UserMemory.find_one(UserMemory.id == memory.id).update(
                {"$set": {"facts": kept, "updated_at": utc_now()}}
            )
    return dropped


async def main(mongo: str, db: str, apply: bool) -> None:
    client = AsyncIOMotorClient(mongo)
    await init_beanie(database=client[db], document_models=[UserMemory])
    dropped = await purge(build_model(Settings()), apply)
    for user_id, facts in dropped.items():
        print(user_id, json.dumps(facts, ensure_ascii=False))
    verb = "dropped" if apply else "would drop"
    print(f"{verb} {sum(map(len, dropped.values()))} fact(s) for {len(dropped)} user(s)")
    client.close()


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    parser = argparse.ArgumentParser()
    parser.add_argument("--mongo", required=True)
    parser.add_argument("--db", required=True)
    parser.add_argument("--apply", action="store_true", help="write the changes; dry-run otherwise")
    args = parser.parse_args()
    asyncio.run(main(args.mongo, args.db, args.apply))
