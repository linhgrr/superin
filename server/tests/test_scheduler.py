from types import SimpleNamespace

from pydantic_ai.messages import ModelResponse, TextPart, ToolCallPart
from pydantic_ai.models.function import FunctionModel

from server.main import create_app
from server.models import Device, NotifiedEvent, UserApp
from server.notifications import already_notified
from server.scheduler import _scan_user, start_scheduler
from server.sdk import TriggerEvent
from server.tests.conftest import FIXTURE_APPS, make_settings
from server.tests.lifespan import LifespanManager


def test_scheduler_is_disabled_when_fcm_is_off():
    app = create_app(settings=make_settings(fcm_enabled=False))

    assert start_scheduler(app) is None
    assert app.state.scheduler_task is None


async def test_lifespan_starts_and_stops_enabled_scheduler(clean_db):
    app = create_app(
        settings=make_settings(fcm_enabled=True),
        apps_dir=FIXTURE_APPS,
    )

    async with LifespanManager(app):
        task = app.state.scheduler_task
        assert task is not None
        assert task.done() is False

    assert task.done() is True


class _FakePush:
    def __init__(self):
        self.sent: list[tuple[str, dict]] = []

    async def send_data_to_user(self, user_id, data, *, high_priority=False):
        self.sent.append((user_id, data))


def _compose_event():
    return TriggerEvent(key="k1", type="todo_due", params={"title": "Buy milk"}, compose=True)


def _loaded_app(app_id, event):
    async def trigger(ctx):
        return [event]

    return SimpleNamespace(
        manifest=SimpleNamespace(id=app_id, name=app_id, premium=False),
        tools=[],
        triggers=[trigger],
    )


def _app(model, push, loaded):
    return SimpleNamespace(
        state=SimpleNamespace(
            settings=make_settings(notify_compose_timeout_seconds=5),
            model=model,
            push=push,
            registry=SimpleNamespace(apps={loaded.manifest.id: loaded}),
        )
    )


def _model_final(title, body):
    return FunctionModel(
        lambda m, i: ModelResponse(parts=[ToolCallPart(tool_name="final_result", args={"title": title, "body": body})])
    )


async def test_a_compose_event_sends_one_agent_message(core_db):
    await UserApp(user_id="u1", app_id="todo").insert()
    await Device(user_id="u1", fcm_token="t", locale="en", timezone="UTC").insert()
    push = _FakePush()
    loaded = _loaded_app("todo", _compose_event())
    app = _app(_model_final("Reminder", "Buy milk is due"), push, loaded)

    await _scan_user(app, "u1", {"todo": loaded})

    assert len(push.sent) == 1
    _, data = push.sent[0]
    assert data == {"type": "agent_message", "title": "Reminder", "body": "Buy milk is due"}


async def test_no_model_falls_back_to_templated(core_db, monkeypatch):
    async def fail_if_composed(*args, **kwargs):
        raise AssertionError("composer must not run without a model")

    monkeypatch.setattr("server.scheduler.compose_notification", fail_if_composed)
    await UserApp(user_id="u1", app_id="todo").insert()
    push = _FakePush()
    loaded = _loaded_app("todo", _compose_event())
    app = _app(None, push, loaded)

    await _scan_user(app, "u1", {"todo": loaded})

    _, data = push.sent[0]
    assert data["type"] == "todo_due" and data["title"] == "Buy milk" and data["app_id"] == "todo"


async def test_same_event_key_from_two_plugins_is_namespaced(core_db):
    await UserApp(user_id="u1", app_id="todo").insert()
    await UserApp(user_id="u1", app_id="notes").insert()
    push = _FakePush()
    todo = _loaded_app("todo", TriggerEvent(key="same", type="todo_due", params={"title": "Task"}))
    notes = _loaded_app("notes", TriggerEvent(key="same", type="note_due", params={"title": "Note"}))
    app = _app(None, push, todo)
    app.state.registry.apps = {"todo": todo, "notes": notes}

    await _scan_user(app, "u1", app.state.registry.apps)

    assert [data["app_id"] for _user, data in push.sent] == ["todo", "notes"]


async def test_composer_failure_falls_back_to_templated(core_db):
    await UserApp(user_id="u1", app_id="todo").insert()
    push = _FakePush()
    loaded = _loaded_app("todo", _compose_event())
    # A model that returns text (not final_result) → output validation fails → None.
    bad = FunctionModel(lambda m, i: ModelResponse(parts=[TextPart("nope")]))
    app = _app(bad, push, loaded)

    await _scan_user(app, "u1", {"todo": loaded})

    _, data = push.sent[0]
    assert data["type"] == "todo_due"


async def test_a_legacy_unscoped_notified_row_still_suppresses_its_event(core_db):
    """The upgrade case, from seeded old data rather than a fresh schema.

    `todo-due:7` was the whole key once; it is `todo:todo-due:7` now. Read only the new
    spelling and the first scan after the upgrade announces every overdue task the user
    has already been told about, all at once.
    """
    await UserApp(user_id="u1", app_id="todo").insert()
    await NotifiedEvent(user_id="u1", event_key="todo-due:7").insert()
    push = _FakePush()
    loaded = _loaded_app("todo", TriggerEvent(key="todo-due:7", type="todo_due", params={"title": "Task"}))
    app = _app(None, push, loaded)

    await _scan_user(app, "u1", {"todo": loaded})

    assert push.sent == []
    # Nothing re-claims it under the new spelling either, so the row count is unchanged
    # and the TTL that eventually retires the legacy key is the only thing that moves.
    assert await NotifiedEvent.find(NotifiedEvent.user_id == "u1").count() == 1


async def test_the_composed_path_reads_the_legacy_key_too(core_db):
    # `_compose_and_send` does its own dedup pass before spending a quota unit on the
    # model, so the compatibility has to hold on both sides of that branch.
    await UserApp(user_id="u1", app_id="todo").insert()
    await Device(user_id="u1", fcm_token="t", locale="en", timezone="UTC").insert()
    await NotifiedEvent(user_id="u1", event_key="k1").insert()
    push = _FakePush()
    loaded = _loaded_app("todo", _compose_event())
    app = _app(_model_final("Reminder", "Buy milk is due"), push, loaded)

    await _scan_user(app, "u1", {"todo": loaded})

    assert push.sent == []


async def test_a_new_event_is_still_delivered_alongside_a_legacy_row(core_db):
    # The guard against the test above passing vacuously: the same scan, one key the
    # legacy row covers and one it does not.
    await UserApp(user_id="u1", app_id="todo").insert()
    await NotifiedEvent(user_id="u1", event_key="todo-due:7").insert()
    push = _FakePush()
    loaded = _loaded_app("todo", TriggerEvent(key="todo-due:8", type="todo_due", params={"title": "Task"}))
    app = _app(None, push, loaded)

    await _scan_user(app, "u1", {"todo": loaded})

    assert [data["type"] for _user, data in push.sent] == ["todo_due"]
    assert await already_notified("u1", "todo:todo-due:8") is True
