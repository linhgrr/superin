"""The server's LLM model, resolved once from Settings (chat, memory, maintenance scripts)."""

import os

from pydantic_ai.models import Model, infer_model

from server.config import Settings


def build_model(settings: Settings) -> Model:
    # One `LLM_API_KEY` for whichever provider `llm_model` names, exported under the name that
    # provider reads. Every pydantic-ai provider follows the same convention -- DeepSeekProvider
    # reads DEEPSEEK_API_KEY, OpenAIProvider reads OPENAI_API_KEY -- so the model prefix is
    # enough to derive it. `setdefault`, so a real environment variable for that provider wins
    # over ours (same precedence as .env loading in server/config.py).
    provider = settings.llm_model.partition(":")[0]
    if settings.llm_api_key and provider:
        os.environ.setdefault(f"{provider.upper()}_API_KEY", settings.llm_api_key)
    return infer_model(settings.llm_model)
