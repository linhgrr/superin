from pathlib import Path

from tools.lint.check_utc_millis import check_utc_millis


def _write(base: Path, rel: str, content: str) -> Path:
    path = base / rel
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")
    return path


def test_out_model_with_bare_datetime_is_flagged(tmp_path):
    source = _write(
        tmp_path,
        "server/api.py",
        "from datetime import datetime\n"
        "from pydantic import BaseModel\n"
        "\n"
        "\n"
        "class EventOut(BaseModel):\n"
        "    name: str\n"
        "    occurred_at: datetime | None\n",
    )

    assert check_utc_millis(tmp_path) == [f"{source}:7: EventOut.occurred_at uses bare datetime; use UtcMillis"]


def test_out_model_with_utc_millis_is_clean(tmp_path):
    _write(
        tmp_path,
        "apps/events/service/models.py",
        "from pydantic import BaseModel\n"
        "from server.sdk import UtcMillis\n"
        "\n"
        "\n"
        "class EventOut(BaseModel):\n"
        "    occurred_at: UtcMillis | None\n",
    )

    assert check_utc_millis(tmp_path) == []


def test_non_out_model_with_bare_datetime_is_out_of_scope(tmp_path):
    _write(
        tmp_path,
        "server/models.py",
        "from datetime import datetime\n"
        "from beanie import Document\n"
        "\n"
        "\n"
        "class Event(Document):\n"
        "    created_at: datetime\n",
    )

    assert check_utc_millis(tmp_path) == []
