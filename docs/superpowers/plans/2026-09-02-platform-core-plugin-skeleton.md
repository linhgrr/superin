# Superin Sub-project 1: Platform Core + Plugin Skeleton + Todo — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Monorepo với backend FastAPI + app Android Compose, cơ chế plugin tự quét hai phía, codegen Kotlin DTO từ Pydantic, và app con Todo chạy end-to-end: install từ store → mở UI → CRUD.

**Architecture:** Backend quét `apps/*/app.toml` lúc khởi tạo, import `service/` của từng plugin (router REST + tool registry + Beanie documents). Android quét `apps/*/ui` lúc build qua `settings.gradle.kts`, plugin đăng ký màn hình qua `AppEntry` + ServiceLoader. Contract giữ khớp bằng codegen OpenAPI→Kotlin với CI drift gate. Identity tạm bằng header `X-Device-Id` (sub-project 3 thay bằng JWT).

**Tech Stack:** Python 3.12, uv, FastAPI, Beanie/Motor (MongoDB), pytest + pytest-asyncio + httpx + asgi-lifespan; Kotlin 2.1, Jetpack Compose (BOM), Ktor Client 3, kotlinx.serialization, Navigation Compose; GitHub Actions.

**Spec:** `docs/superpowers/specs/2026-09-02-superin-platform-design.md`

## Global Constraints

- Python ≥ 3.12; quản lý deps bằng `uv`; test chạy `uv run pytest` từ repo root.
- MongoDB standalone là đủ cho sub-project 1 (chưa dùng transaction); local qua `docker compose up -d mongo`.
- Mọi API prefix `/v1`, trừ `/health` (liveness/readiness ở gốc domain, xem Task 1 — không phải một phần của API được version).
- Kotlin 2.1.0, AGP 8.7.3, JDK 17, minSdk 26, compileSdk 35, package gốc `com.superin`.
- Code trong thư mục `generated/` **cấm sửa tay** — chỉ sinh bằng `uv run python tools/codegen/generate.py`.
- Codegen dùng **openapi-generator-cli 7.10.0** (jar pin đúng version, script tự tải từ Maven Central về `build/cache/`); cần JDK 17 trên PATH (dev Android có sẵn; CI backend thêm setup-java).
- Luật cô lập: `apps/*/service` chỉ được import stdlib, third-party, `server.sdk`, và chính nó; `apps/*/ui` chỉ được depend `:platform-sdk`; app con không import app con khác.
- Commit theo conventional commits (`feat:`, `test:`, `chore:`, `ci:`).
- Backend không kết nối DB lúc import/`create_app()` — chỉ trong lifespan (codegen cần `app.openapi()` chạy không cần Mongo).

## File Structure (toàn sub-project)

```
superin/
├── pyproject.toml                      # deps Python toàn repo (server + apps)
├── docker-compose.yml                  # mongo:7
├── Dockerfile                          # image server
├── .gitignore
├── README.md
├── .github/workflows/ci.yml
├── server/
│   ├── __init__.py
│   ├── main.py                         # create_app() factory
│   ├── config.py                       # Settings (pydantic-settings)
│   ├── db.py                           # lifespan: Motor + init_beanie
│   ├── models.py                       # User, UserApp (+ indexes)
│   ├── store.py                        # /v1/store/apps + install/uninstall
│   ├── debug.py                        # /v1/debug/tools
│   ├── loader.py                       # scan apps/, import service, AppRegistry
│   ├── sdk/
│   │   ├── __init__.py                 # public API cho plugin
│   │   ├── manifest.py                 # AppManifest (app.toml)
│   │   ├── context.py                  # AppContext, get_app_context, installed_context
│   │   └── tools.py                    # @tool, ToolDef
│   └── tests/
│       ├── conftest.py
│       ├── fixtures/apps/demo/         # plugin giả để test loader
│       ├── test_health.py
│       ├── test_loader.py
│       ├── test_store.py
│       └── test_todo.py
├── tools/
│   ├── codegen/
│   │   ├── generate.py                 # pipeline: dump OpenAPI → openapi-generator jar → postprocess
│   │   ├── postprocess.py              # chia model theo plugin, rewrite package/imports
│   │   └── test_postprocess.py
│   └── lint/
│       ├── check_isolation.py
│       └── test_check_isolation.py
├── settings.gradle.kts                 # auto-include apps/*/ui
├── build.gradle.kts
├── gradle/libs.versions.toml
├── gradle.properties
├── app/                                # shell Android
│   ├── build.gradle.kts
│   └── src/main/kotlin/com/superin/app/
│       ├── SuperinApp.kt               # Application: DI thủ công
│       ├── MainActivity.kt             # tabs + NavHost + đăng ký plugin
│       ├── PlatformApiImpl.kt          # StoreApi impl trên PlatformHttp
│       ├── StoreViewModel.kt
│       └── ui/ (StoreScreen.kt, AppsScreen.kt, ChatPlaceholderScreen.kt)
├── platform/android/sdk/               # Gradle module :platform-sdk
│   ├── build.gradle.kts
│   └── src/main/kotlin/com/superin/platform/sdk/
│       ├── AppEntry.kt                 # interface + PlatformContext
│       ├── AppRegistry.kt              # ServiceLoader
│       ├── PlatformHttp.kt             # Ktor client + X-Device-Id
│       ├── DeviceIdStore.kt
│       └── generated/PlatformModels.kt # CODEGEN
└── apps/todo/
    ├── app.toml
    ├── service/
    │   ├── __init__.py                 # expose router, TOOLS, DOCUMENTS
    │   ├── models.py                   # TodoTask + DTOs (source of truth)
    │   ├── api.py
    │   └── tools.py
    └── ui/
        ├── build.gradle.kts
        └── src/main/
            ├── resources/META-INF/services/com.superin.platform.sdk.AppEntry
            └── kotlin/com/superin/apps/todo/
                ├── TodoAppEntry.kt
                ├── TodoApi.kt          # interface + impl
                ├── TodoViewModel.kt
                ├── TodoScreen.kt
                └── generated/TodoModels.kt  # CODEGEN
```

---

### Task 1: Backend scaffold — FastAPI factory + health + pytest

**Files:**
- Create: `pyproject.toml`, `.gitignore`, `docker-compose.yml`, `server/__init__.py`, `server/main.py`, `server/tests/conftest.py`, `server/tests/test_health.py`

**Interfaces:**
- Produces: `create_app(settings=None, apps_dir=None) -> FastAPI` (mở rộng ở Task 2-4); fixture pytest `client` (httpx AsyncClient).

- [ ] **Step 1: Viết pyproject.toml**

```toml
[project]
name = "superin"
version = "0.1.0"
requires-python = ">=3.12"
dependencies = [
    "fastapi>=0.115",
    "uvicorn[standard]>=0.32",
    "beanie>=1.27,<2",
    "pydantic-settings>=2.6",
]

[dependency-groups]
dev = [
    "pytest>=8.3",
    "pytest-asyncio>=0.24",
    "httpx>=0.27",
    "asgi-lifespan>=2.1",
]

[tool.pytest.ini_options]
asyncio_mode = "auto"
testpaths = ["server/tests", "tools"]

[tool.uv]
package = false
```

- [ ] **Step 2: Viết .gitignore**

```gitignore
__pycache__/
.venv/
*.pyc
.idea/
.gradle/
build/
local.properties
*.iml
.DS_Store
```

- [ ] **Step 3: Viết docker-compose.yml**

```yaml
services:
  mongo:
    image: mongo:7
    ports: ["27017:27017"]
    volumes: [mongo-data:/data/db]
volumes:
  mongo-data:
```

- [ ] **Step 4: Viết test fail cho /health**

`server/__init__.py` và `server/tests/__init__.py`: file rỗng.

`server/tests/conftest.py`:
```python
import pytest
from asgi_lifespan import LifespanManager
from httpx import ASGITransport, AsyncClient

from server.main import create_app


@pytest.fixture
async def client():
    app = create_app()
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            yield c
```

`server/tests/test_health.py`:
```python
async def test_health(client):
    resp = await client.get("/health")
    assert resp.status_code == 200
    assert resp.json() == {"status": "ok"}
```

- [ ] **Step 5: Chạy test, xác nhận fail**

Run: `uv run pytest server/tests/test_health.py -v`
Expected: FAIL — `ModuleNotFoundError: No module named 'server.main'`

- [ ] **Step 6: Viết server/main.py**

```python
from fastapi import FastAPI


def create_app(settings=None, apps_dir=None) -> FastAPI:
    app = FastAPI(title="Superin", version="0.1.0")

    @app.get("/health")
    async def health() -> dict:
        return {"status": "ok"}

    return app
```

- [ ] **Step 7: Chạy test, xác nhận pass**

Run: `uv sync && uv run pytest server/tests/test_health.py -v`
Expected: PASS (1 passed)

- [ ] **Step 8: Commit**

```bash
git add pyproject.toml uv.lock .gitignore docker-compose.yml server/
git commit -m "feat: backend scaffold with FastAPI factory and health endpoint"
```

---

### Task 2: Settings + Mongo/Beanie lifespan + core models

**Files:**
- Create: `server/config.py`, `server/db.py`, `server/models.py`
- Modify: `server/main.py`, `server/tests/conftest.py`
- Test: `server/tests/test_db.py`

**Interfaces:**
- Consumes: `create_app` (Task 1).
- Produces: `Settings(mongodb_uri: str, mongo_db: str)` env-prefix `SUPERIN_`; documents `User(device_id: str)` (collection `users`), `UserApp(user_id: str, app_id: str)` (collection `user_apps`, unique index `(user_id, app_id)`); `app.state.mongo_client`; hàm `db_lifespan(app)`; `create_app(settings=...)` nhận Settings. Beanie init nhận thêm models từ `app.state.registry` (Task 3 gắn registry; Task 2 để danh sách core).

**Điều kiện:** Mongo đang chạy (`docker compose up -d mongo`).

- [ ] **Step 1: Viết test fail**

`server/tests/test_db.py`:
```python
from server.models import User


async def test_user_roundtrip(client):
    user = User(device_id="dev-123")
    await user.insert()
    found = await User.find_one(User.device_id == "dev-123")
    assert found is not None
    assert found.device_id == "dev-123"
```

Sửa `server/tests/conftest.py` thành:
```python
import pytest
from asgi_lifespan import LifespanManager
from httpx import ASGITransport, AsyncClient
from motor.motor_asyncio import AsyncIOMotorClient

from server.config import Settings
from server.main import create_app

TEST_DB = "superin_test"


def test_settings() -> Settings:
    return Settings(mongo_db=TEST_DB)


@pytest.fixture
async def clean_db():
    settings = test_settings()
    mc = AsyncIOMotorClient(settings.mongodb_uri)
    await mc.drop_database(TEST_DB)
    mc.close()


@pytest.fixture
async def client(clean_db):
    app = create_app(settings=test_settings())
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            yield c
```

Run: `uv run pytest server/tests/test_db.py -v`
Expected: FAIL — `ModuleNotFoundError: No module named 'server.config'`

- [ ] **Step 2: Viết config.py, models.py, db.py**

`server/config.py`:
```python
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_prefix="SUPERIN_")

    mongodb_uri: str = "mongodb://localhost:27017"
    mongo_db: str = "superin"
```

`server/models.py`:
```python
from beanie import Document
from pymongo import IndexModel


class User(Document):
    device_id: str

    class Settings:
        name = "users"
        indexes = [IndexModel([("device_id", 1)], unique=True)]


class UserApp(Document):
    user_id: str
    app_id: str

    class Settings:
        name = "user_apps"
        indexes = [IndexModel([("user_id", 1), ("app_id", 1)], unique=True)]


CORE_DOCUMENTS = [User, UserApp]
```

`server/db.py`:
```python
from contextlib import asynccontextmanager

from beanie import init_beanie
from fastapi import FastAPI
from motor.motor_asyncio import AsyncIOMotorClient

from server.config import Settings
from server.models import CORE_DOCUMENTS


@asynccontextmanager
async def db_lifespan(app: FastAPI):
    settings: Settings = app.state.settings
    client = AsyncIOMotorClient(settings.mongodb_uri)
    app.state.mongo_client = client
    plugin_documents = getattr(app.state, "plugin_documents", [])
    await init_beanie(
        database=client[settings.mongo_db],
        document_models=CORE_DOCUMENTS + plugin_documents,
    )
    yield
    client.close()
```

Sửa `server/main.py`:
```python
from fastapi import FastAPI

from server.config import Settings
from server.db import db_lifespan


def create_app(settings: Settings | None = None, apps_dir=None) -> FastAPI:
    app = FastAPI(title="Superin", version="0.1.0", lifespan=db_lifespan)
    app.state.settings = settings or Settings()
    app.state.plugin_documents = []

    @app.get("/health")
    async def health() -> dict:
        return {"status": "ok"}

    return app
```

- [ ] **Step 3: Chạy toàn bộ test, xác nhận pass**

Run: `docker compose up -d mongo && uv run pytest server/tests -v`
Expected: PASS (test_health + test_user_roundtrip)

- [ ] **Step 4: Commit**

```bash
git add server/ pyproject.toml uv.lock
git commit -m "feat: settings, mongo lifespan, core User/UserApp models"
```

---

### Task 3: Plugin SDK + loader + tool registry + /v1/debug/tools

**Files:**
- Create: `server/sdk/__init__.py`, `server/sdk/manifest.py`, `server/sdk/context.py`, `server/sdk/tools.py`, `server/loader.py`, `server/debug.py`, fixture plugin `server/tests/fixtures/apps/demo/{app.toml, service/__init__.py, service/models.py, service/api.py, service/tools.py}`
- Modify: `server/main.py`
- Test: `server/tests/test_loader.py`

**Interfaces:**
- Consumes: `Settings`, `User`, `UserApp`, `db_lifespan` (Task 2).
- Produces:
  - `server.sdk.AppManifest(id, name, description, icon, premium)`.
  - `server.sdk.AppContext(user_id: str)`.
  - `server.sdk.get_app_context` — FastAPI dependency: đọc header `X-Device-Id` (thiếu → 401), find-or-create `User`, trả `AppContext`.
  - `server.sdk.installed_context(app_id: str)` — dependency factory: như trên + check `UserApp` tồn tại, không thì 403 `{"code": "app_not_installed"}`.
  - `server.sdk.tool(name, description)` — decorator gắn `fn.__tool__: ToolDef(name, description, fn, params_schema: dict)`.
  - `server.loader.discover_apps(apps_dir: Path) -> AppRegistry`; `AppRegistry.apps: dict[str, LoadedApp]`; `LoadedApp(manifest, router, tools, documents)`; `AppRegistry.all_tools() -> list[ToolDef]`; `AppRegistry.all_documents() -> list`.
  - `create_app(settings, apps_dir)`: chạy discover, mount router plugin tại `/v1/apps/{id}`, gắn `app.state.registry`, `app.state.plugin_documents`.
  - `GET /v1/debug/tools` → `[{name, description, parameters}]`.
  - Contract plugin: `service/__init__.py` expose `router` (APIRouter | None), `TOOLS` (list các fn đã decorate), `DOCUMENTS` (list Beanie Document).

- [ ] **Step 1: Viết fixture plugin demo**

`server/tests/fixtures/apps/demo/app.toml`:
```toml
id = "demo"
name = "Demo"
description = "Fixture app for loader tests"
icon = "🧪"
premium = false
```

`server/tests/fixtures/apps/demo/service/models.py`:
```python
from pydantic import BaseModel


class DemoEchoOut(BaseModel):
    message: str
```

`server/tests/fixtures/apps/demo/service/api.py`:
```python
from fastapi import APIRouter, Depends

from server.sdk import AppContext, installed_context
from .models import DemoEchoOut

router = APIRouter()


@router.get("/echo", response_model=DemoEchoOut)
async def echo(ctx: AppContext = Depends(installed_context("demo"))) -> DemoEchoOut:
    return DemoEchoOut(message=f"hello {ctx.user_id}")
```

`server/tests/fixtures/apps/demo/service/tools.py`:
```python
from server.sdk import AppContext, tool


@tool("demo.echo", "Echo lại một chuỗi")
async def demo_echo(ctx: AppContext, text: str) -> dict:
    return {"echo": text}


TOOLS = [demo_echo]
```

`server/tests/fixtures/apps/demo/service/__init__.py`:
```python
from .api import router
from .tools import TOOLS

DOCUMENTS: list = []
```

- [ ] **Step 2: Viết test fail**

`server/tests/test_loader.py`:
```python
from pathlib import Path

import pytest
from asgi_lifespan import LifespanManager
from httpx import ASGITransport, AsyncClient

from server.main import create_app
from server.tests.conftest import test_settings

FIXTURE_APPS = Path(__file__).parent / "fixtures" / "apps"


@pytest.fixture
async def demo_client(clean_db):
    app = create_app(settings=test_settings(), apps_dir=FIXTURE_APPS)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(
            transport=transport,
            base_url="http://test",
            headers={"X-Device-Id": "dev-loader"},
        ) as c:
            yield c


async def test_discovers_demo_app(demo_client):
    resp = await demo_client.get("/v1/debug/tools")
    assert resp.status_code == 200
    tools = resp.json()
    assert any(t["name"] == "demo.echo" for t in tools)
    echo = next(t for t in tools if t["name"] == "demo.echo")
    assert echo["parameters"]["properties"]["text"]["type"] == "string"


async def test_plugin_route_requires_install(demo_client):
    resp = await demo_client.get("/v1/apps/demo/echo")
    assert resp.status_code == 403
    assert resp.json()["detail"]["code"] == "app_not_installed"


async def test_missing_device_id_is_401(demo_client):
    resp = await demo_client.get("/v1/apps/demo/echo", headers={"X-Device-Id": ""})
    assert resp.status_code == 401
```

Run: `uv run pytest server/tests/test_loader.py -v`
Expected: FAIL — `ImportError` (server.sdk chưa tồn tại)

- [ ] **Step 3: Viết SDK**

`server/sdk/manifest.py`:
```python
import tomllib
from pathlib import Path

from pydantic import BaseModel


class AppManifest(BaseModel):
    id: str
    name: str
    description: str
    icon: str = "📦"
    premium: bool = False


def load_manifest(app_dir: Path) -> AppManifest:
    raw = (app_dir / "app.toml").read_bytes()
    return AppManifest.model_validate(tomllib.loads(raw.decode("utf-8")))
```

`server/sdk/context.py`:
```python
from dataclasses import dataclass

from fastapi import Depends, Header, HTTPException

from server.models import User, UserApp


@dataclass
class AppContext:
    user_id: str


async def get_app_context(x_device_id: str = Header(default="")) -> AppContext:
    if not x_device_id:
        raise HTTPException(status_code=401, detail={"code": "missing_device_id"})
    user = await User.find_one(User.device_id == x_device_id)
    if user is None:
        user = User(device_id=x_device_id)
        await user.insert()
    return AppContext(user_id=str(user.id))


def installed_context(app_id: str):
    async def dep(ctx: AppContext = Depends(get_app_context)) -> AppContext:
        installed = await UserApp.find_one(
            UserApp.user_id == ctx.user_id, UserApp.app_id == app_id
        )
        if installed is None:
            raise HTTPException(
                status_code=403,
                detail={"code": "app_not_installed", "app_id": app_id},
            )
        return ctx

    return dep
```

`server/sdk/tools.py`:
```python
import inspect
from dataclasses import dataclass
from typing import Any, Callable

from pydantic import create_model


@dataclass
class ToolDef:
    name: str
    description: str
    fn: Callable
    params_schema: dict[str, Any]


def _params_schema(fn: Callable) -> dict[str, Any]:
    sig = inspect.signature(fn)
    fields: dict[str, Any] = {}
    for pname, param in list(sig.parameters.items())[1:]:  # bỏ tham số ctx
        annotation = param.annotation if param.annotation is not inspect.Parameter.empty else str
        default = param.default if param.default is not inspect.Parameter.empty else ...
        fields[pname] = (annotation, default)
    model = create_model(f"{fn.__name__}_params", **fields)
    return model.model_json_schema()


def tool(name: str, description: str):
    def deco(fn: Callable) -> Callable:
        fn.__tool__ = ToolDef(
            name=name, description=description, fn=fn, params_schema=_params_schema(fn)
        )
        return fn

    return deco
```

`server/sdk/__init__.py`:
```python
from server.sdk.context import AppContext, get_app_context, installed_context
from server.sdk.manifest import AppManifest, load_manifest
from server.sdk.tools import ToolDef, tool

__all__ = [
    "AppContext",
    "AppManifest",
    "ToolDef",
    "get_app_context",
    "installed_context",
    "load_manifest",
    "tool",
]
```

- [ ] **Step 4: Viết loader + debug router + wire vào main**

`server/loader.py`:
```python
import importlib.util
import sys
from dataclasses import dataclass, field
from pathlib import Path

from fastapi import APIRouter

from server.sdk import AppManifest, ToolDef, load_manifest


@dataclass
class LoadedApp:
    manifest: AppManifest
    router: APIRouter | None
    tools: list[ToolDef]
    documents: list


@dataclass
class AppRegistry:
    apps: dict[str, LoadedApp] = field(default_factory=dict)

    def all_tools(self) -> list[ToolDef]:
        return [t for a in self.apps.values() for t in a.tools]

    def all_documents(self) -> list:
        return [d for a in self.apps.values() for d in a.documents]


def _import_service(app_id: str, service_dir: Path):
    module_name = f"superin_apps.{app_id}.service"
    spec = importlib.util.spec_from_file_location(
        module_name,
        service_dir / "__init__.py",
        submodule_search_locations=[str(service_dir)],
    )
    module = importlib.util.module_from_spec(spec)
    sys.modules[module_name] = module
    spec.loader.exec_module(module)
    return module


def discover_apps(apps_dir: Path) -> AppRegistry:
    registry = AppRegistry()
    if not apps_dir.is_dir():
        return registry
    for app_dir in sorted(apps_dir.iterdir()):
        if not (app_dir / "app.toml").is_file():
            continue
        manifest = load_manifest(app_dir)
        module = _import_service(manifest.id, app_dir / "service")
        tools = [
            fn.__tool__ for fn in getattr(module, "TOOLS", []) if hasattr(fn, "__tool__")
        ]
        registry.apps[manifest.id] = LoadedApp(
            manifest=manifest,
            router=getattr(module, "router", None),
            tools=tools,
            documents=list(getattr(module, "DOCUMENTS", [])),
        )
    return registry
```

`server/debug.py`:
```python
from fastapi import APIRouter, Request

router = APIRouter()


@router.get("/v1/debug/tools")
async def list_tools(request: Request) -> list[dict]:
    registry = request.app.state.registry
    return [
        {"name": t.name, "description": t.description, "parameters": t.params_schema}
        for t in registry.all_tools()
    ]
```

Sửa `server/main.py`:
```python
from pathlib import Path

from fastapi import FastAPI

from server import debug
from server.config import Settings
from server.db import db_lifespan
from server.loader import discover_apps

REPO_APPS_DIR = Path(__file__).resolve().parent.parent / "apps"


def create_app(settings: Settings | None = None, apps_dir: Path | None = None) -> FastAPI:
    app = FastAPI(title="Superin", version="0.1.0", lifespan=db_lifespan)
    app.state.settings = settings or Settings()

    registry = discover_apps(apps_dir or REPO_APPS_DIR)
    app.state.registry = registry
    app.state.plugin_documents = registry.all_documents()

    @app.get("/health")
    async def health() -> dict:
        return {"status": "ok"}

    app.include_router(debug.router)
    for loaded in registry.apps.values():
        if loaded.router is not None:
            app.include_router(
                loaded.router, prefix=f"/v1/apps/{loaded.manifest.id}"
            )

    return app
```

- [ ] **Step 5: Chạy test, xác nhận pass**

Run: `uv run pytest server/tests -v`
Expected: PASS toàn bộ (health, db, 3 test loader)

- [ ] **Step 6: Commit**

```bash
git add server/
git commit -m "feat: plugin sdk, app loader, tool registry, debug tools endpoint"
```

---

### Task 4: Store endpoints — catalog + install/uninstall

**Files:**
- Create: `server/store.py`
- Modify: `server/main.py` (include store router)
- Test: `server/tests/test_store.py`

**Interfaces:**
- Consumes: `get_app_context`, `AppRegistry`, `UserApp` (Task 2-3).
- Produces:
  - `StoreAppOut(id, name, description, icon, premium, installed)` — Pydantic model (source of truth cho codegen platform).
  - `GET /v1/store/apps` → `list[StoreAppOut]`.
  - `POST /v1/store/apps/{app_id}/install` → 204 (idempotent; app lạ → 404).
  - `DELETE /v1/store/apps/{app_id}/install` → 204 (idempotent).

- [ ] **Step 1: Viết test fail**

`server/tests/test_store.py` (dùng fixture `demo_client` — chuyển nó từ test_loader.py sang conftest.py, cùng `FIXTURE_APPS`, để cả hai file test dùng chung):
```python
async def test_catalog_lists_demo(demo_client):
    resp = await demo_client.get("/v1/store/apps")
    assert resp.status_code == 200
    apps = resp.json()
    demo = next(a for a in apps if a["id"] == "demo")
    assert demo == {
        "id": "demo",
        "name": "Demo",
        "description": "Fixture app for loader tests",
        "icon": "🧪",
        "premium": False,
        "installed": False,
    }


async def test_install_flow(demo_client):
    resp = await demo_client.post("/v1/store/apps/demo/install")
    assert resp.status_code == 204

    apps = (await demo_client.get("/v1/store/apps")).json()
    assert next(a for a in apps if a["id"] == "demo")["installed"] is True

    # giờ route plugin mở khóa
    resp = await demo_client.get("/v1/apps/demo/echo")
    assert resp.status_code == 200

    # install lần 2 idempotent
    assert (await demo_client.post("/v1/store/apps/demo/install")).status_code == 204

    # uninstall
    assert (await demo_client.delete("/v1/store/apps/demo/install")).status_code == 204
    resp = await demo_client.get("/v1/apps/demo/echo")
    assert resp.status_code == 403


async def test_install_unknown_app_is_404(demo_client):
    resp = await demo_client.post("/v1/store/apps/nope/install")
    assert resp.status_code == 404


async def test_install_scoped_per_user(demo_client):
    await demo_client.post("/v1/store/apps/demo/install")
    other = await demo_client.get(
        "/v1/store/apps", headers={"X-Device-Id": "dev-other"}
    )
    assert next(a for a in other.json() if a["id"] == "demo")["installed"] is False
```

Run: `uv run pytest server/tests/test_store.py -v`
Expected: FAIL — 404 (route chưa tồn tại)

- [ ] **Step 2: Viết store.py và include router**

`server/store.py`:
```python
from fastapi import APIRouter, Depends, HTTPException, Request, Response
from pydantic import BaseModel
from pymongo.errors import DuplicateKeyError

from server.models import UserApp
from server.sdk import AppContext, get_app_context

router = APIRouter(prefix="/v1/store")


class StoreAppOut(BaseModel):
    id: str
    name: str
    description: str
    icon: str
    premium: bool
    installed: bool


def _registry(request: Request):
    return request.app.state.registry


@router.get("/apps", response_model=list[StoreAppOut])
async def catalog(
    request: Request, ctx: AppContext = Depends(get_app_context)
) -> list[StoreAppOut]:
    registry = _registry(request)
    installed = {
        ua.app_id
        for ua in await UserApp.find(UserApp.user_id == ctx.user_id).to_list()
    }
    return [
        StoreAppOut(
            id=a.manifest.id,
            name=a.manifest.name,
            description=a.manifest.description,
            icon=a.manifest.icon,
            premium=a.manifest.premium,
            installed=a.manifest.id in installed,
        )
        for a in registry.apps.values()
    ]


@router.post("/apps/{app_id}/install", status_code=204)
async def install(
    app_id: str, request: Request, ctx: AppContext = Depends(get_app_context)
) -> Response:
    if app_id not in _registry(request).apps:
        raise HTTPException(status_code=404, detail={"code": "unknown_app"})
    try:
        await UserApp(user_id=ctx.user_id, app_id=app_id).insert()
    except DuplicateKeyError:
        pass
    return Response(status_code=204)


@router.delete("/apps/{app_id}/install", status_code=204)
async def uninstall(
    app_id: str, ctx: AppContext = Depends(get_app_context)
) -> Response:
    await UserApp.find(
        UserApp.user_id == ctx.user_id, UserApp.app_id == app_id
    ).delete()
    return Response(status_code=204)
```

Trong `server/main.py` thêm `from server import store` và `app.include_router(store.router)` (đặt cạnh `app.include_router(debug.router)`).

- [ ] **Step 3: Chạy toàn bộ test, xác nhận pass**

Run: `uv run pytest server/tests -v`
Expected: PASS toàn bộ

- [ ] **Step 4: Commit**

```bash
git add server/
git commit -m "feat: store catalog and install/uninstall endpoints"
```

---

### Task 5: Todo plugin — service (models, api, tools)

**Files:**
- Create: `apps/todo/app.toml`, `apps/todo/service/__init__.py`, `apps/todo/service/models.py`, `apps/todo/service/api.py`, `apps/todo/service/tools.py`
- Test: `server/tests/test_todo.py`

**Interfaces:**
- Consumes: `server.sdk` (tool, installed_context, AppContext), loader contract (Task 3).
- Produces: plugin thật đầu tiên; REST `/v1/apps/todo/tasks` CRUD; tools `todo.add`, `todo.list`, `todo.complete`; DTOs `TodoTaskOut/TodoTaskCreate/TodoTaskUpdate` (source of truth codegen nhóm "Todo").

- [ ] **Step 1: Viết test fail**

`server/tests/test_todo.py` — chú ý: dùng apps dir THẬT (repo `apps/`), thêm fixture vào conftest.py:
```python
# thêm vào conftest.py
REPO_APPS = Path(__file__).resolve().parents[2] / "apps"


@pytest.fixture
async def todo_client(clean_db):
    app = create_app(settings=test_settings(), apps_dir=REPO_APPS)
    async with LifespanManager(app) as manager:
        transport = ASGITransport(app=manager.app)
        async with AsyncClient(
            transport=transport,
            base_url="http://test",
            headers={"X-Device-Id": "dev-todo"},
        ) as c:
            await c.post("/v1/store/apps/todo/install")
            yield c
```

`server/tests/test_todo.py`:
```python
async def test_todo_crud(todo_client):
    created = await todo_client.post("/v1/apps/todo/tasks", json={"title": "Mua sữa"})
    assert created.status_code == 201
    task = created.json()
    assert task["title"] == "Mua sữa"
    assert task["done"] is False
    task_id = task["id"]

    listed = (await todo_client.get("/v1/apps/todo/tasks")).json()
    assert [t["id"] for t in listed] == [task_id]

    updated = await todo_client.patch(
        f"/v1/apps/todo/tasks/{task_id}", json={"done": True}
    )
    assert updated.json()["done"] is True

    assert (
        await todo_client.delete(f"/v1/apps/todo/tasks/{task_id}")
    ).status_code == 204
    assert (await todo_client.get("/v1/apps/todo/tasks")).json() == []


async def test_todo_scoped_per_user(todo_client):
    await todo_client.post("/v1/apps/todo/tasks", json={"title": "của dev-todo"})
    headers = {"X-Device-Id": "dev-second"}
    await todo_client.post("/v1/store/apps/todo/install", headers=headers)
    other = await todo_client.get("/v1/apps/todo/tasks", headers=headers)
    assert other.json() == []


async def test_todo_requires_install(todo_client):
    headers = {"X-Device-Id": "dev-not-installed"}
    resp = await todo_client.get("/v1/apps/todo/tasks", headers=headers)
    assert resp.status_code == 403


async def test_todo_tools_registered(todo_client):
    tools = (await todo_client.get("/v1/debug/tools")).json()
    names = {t["name"] for t in tools}
    assert {"todo.add", "todo.list", "todo.complete"} <= names


async def test_patch_unknown_task_404(todo_client):
    resp = await todo_client.patch(
        "/v1/apps/todo/tasks/000000000000000000000000", json={"done": True}
    )
    assert resp.status_code == 404
```

Run: `uv run pytest server/tests/test_todo.py -v`
Expected: FAIL — 403/404 (plugin todo chưa tồn tại nên catalog không có)

- [ ] **Step 2: Viết plugin todo**

`apps/todo/app.toml`:
```toml
id = "todo"
name = "Todo"
description = "Quản lý công việc: thêm, hoàn thành, xóa task"
icon = "✅"
premium = false
```

`apps/todo/service/models.py`:
```python
from datetime import datetime, timezone

from beanie import Document
from pydantic import BaseModel, Field


class TodoTask(Document):
    user_id: str
    title: str
    done: bool = False
    created_at: datetime = Field(default_factory=lambda: datetime.now(timezone.utc))

    class Settings:
        name = "todo.tasks"


class TodoTaskOut(BaseModel):
    id: str
    title: str
    done: bool
    created_at: datetime


class TodoTaskCreate(BaseModel):
    title: str = Field(min_length=1, max_length=500)


class TodoTaskUpdate(BaseModel):
    title: str | None = Field(default=None, min_length=1, max_length=500)
    done: bool | None = None


def to_out(task: TodoTask) -> TodoTaskOut:
    return TodoTaskOut(
        id=str(task.id), title=task.title, done=task.done, created_at=task.created_at
    )


DOCUMENTS = [TodoTask]
```

`apps/todo/service/api.py`:
```python
from beanie import PydanticObjectId
from fastapi import APIRouter, Depends, HTTPException, Response

from server.sdk import AppContext, installed_context

from .models import TodoTask, TodoTaskCreate, TodoTaskOut, TodoTaskUpdate, to_out

router = APIRouter()
Ctx = Depends(installed_context("todo"))


async def _get_owned(task_id: str, ctx: AppContext) -> TodoTask:
    try:
        oid = PydanticObjectId(task_id)
    except Exception:
        raise HTTPException(status_code=404, detail={"code": "task_not_found"})
    task = await TodoTask.get(oid)
    if task is None or task.user_id != ctx.user_id:
        raise HTTPException(status_code=404, detail={"code": "task_not_found"})
    return task


@router.get("/tasks", response_model=list[TodoTaskOut])
async def list_tasks(ctx: AppContext = Ctx) -> list[TodoTaskOut]:
    tasks = await TodoTask.find(TodoTask.user_id == ctx.user_id).sort("-created_at").to_list()
    return [to_out(t) for t in tasks]


@router.post("/tasks", response_model=TodoTaskOut, status_code=201)
async def create_task(body: TodoTaskCreate, ctx: AppContext = Ctx) -> TodoTaskOut:
    task = TodoTask(user_id=ctx.user_id, title=body.title)
    await task.insert()
    return to_out(task)


@router.patch("/tasks/{task_id}", response_model=TodoTaskOut)
async def update_task(
    task_id: str, body: TodoTaskUpdate, ctx: AppContext = Ctx
) -> TodoTaskOut:
    task = await _get_owned(task_id, ctx)
    if body.title is not None:
        task.title = body.title
    if body.done is not None:
        task.done = body.done
    await task.save()
    return to_out(task)


@router.delete("/tasks/{task_id}", status_code=204)
async def delete_task(task_id: str, ctx: AppContext = Ctx) -> Response:
    task = await _get_owned(task_id, ctx)
    await task.delete()
    return Response(status_code=204)
```

`apps/todo/service/tools.py`:
```python
from server.sdk import AppContext, tool

from .models import TodoTask, to_out


@tool("todo.add", "Thêm một task mới vào danh sách việc cần làm")
async def todo_add(ctx: AppContext, title: str) -> dict:
    task = TodoTask(user_id=ctx.user_id, title=title)
    await task.insert()
    return to_out(task).model_dump(mode="json")


@tool("todo.list", "Liệt kê các task; mặc định chỉ task chưa xong")
async def todo_list(ctx: AppContext, include_done: bool = False) -> list[dict]:
    query = TodoTask.find(TodoTask.user_id == ctx.user_id)
    if not include_done:
        query = query.find(TodoTask.done == False)  # noqa: E712
    tasks = await query.sort("-created_at").to_list()
    return [to_out(t).model_dump(mode="json") for t in tasks]


@tool("todo.complete", "Đánh dấu một task là đã hoàn thành theo id")
async def todo_complete(ctx: AppContext, task_id: str) -> dict:
    from beanie import PydanticObjectId

    task = await TodoTask.get(PydanticObjectId(task_id))
    if task is None or task.user_id != ctx.user_id:
        return {"error": "task_not_found", "task_id": task_id}
    task.done = True
    await task.save()
    return to_out(task).model_dump(mode="json")


TOOLS = [todo_add, todo_list, todo_complete]
```

`apps/todo/service/__init__.py`:
```python
from .api import router
from .models import DOCUMENTS
from .tools import TOOLS
```

- [ ] **Step 3: Chạy toàn bộ test, xác nhận pass**

Run: `uv run pytest server/tests -v`
Expected: PASS toàn bộ (bao gồm 5 test todo)

- [ ] **Step 4: Commit**

```bash
git add apps/todo/ server/tests/
git commit -m "feat: todo plugin service with CRUD api and ai tools"
```

---

### Task 6: Codegen — wrapper quanh openapi-generator + drift check

**Files:**
- Create: `tools/__init__.py` (rỗng), `tools/codegen/__init__.py` (rỗng), `tools/codegen/postprocess.py`, `tools/codegen/generate.py`, `tools/codegen/test_postprocess.py`
- Generate: `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/generated/*.kt`, `apps/todo/ui/src/main/kotlin/com/superin/apps/todo/generated/*.kt` (một file Kotlin mỗi model, theo style openapi-generator)

**Interfaces:**
- Consumes: `create_app` (openapi spec), `AppRegistry` (danh sách app id).
- Produces: lệnh `uv run python tools/codegen/generate.py` (cần JDK 17). Pipeline: (1) dump OpenAPI ra `build/codegen/openapi.json`; (2) chạy openapi-generator-cli **7.10.0** (jar tự tải + cache) generator `kotlin`, models-only, `serializationLibrary=kotlinx_serialization`, `dateLibrary=string`; (3) `postprocess.distribute(models_dir, repo, app_ids)` chia model theo prefix CamelCase(app_id) về `apps/<id>/ui/.../generated/`, còn lại về platform-sdk generated; rewrite `package`, strip import nội bộ generator, tự thêm import chéo nhóm; header DO NOT EDIT; xóa sạch file generated cũ trước khi ghi (stale cleanup). Skip `HTTPValidationError`, `ValidationError`.

- [ ] **Step 1: Viết test fail cho postprocess**

`tools/codegen/test_postprocess.py`:
```python
from tools.codegen.postprocess import owner_of, rewrite_file, target_package

GEN_PKG = "com.superin.codegen.models"


def test_owner_resolution():
    assert owner_of("TodoTaskOut", ["todo"]) == "todo"
    assert owner_of("StoreAppOut", ["todo"]) == "__platform__"
    assert target_package("todo") == "com.superin.apps.todo.generated"
    assert target_package("__platform__") == "com.superin.platform.sdk.generated"


def test_rewrite_package_and_header():
    src = (
        f"package {GEN_PKG}\n\n"
        "import kotlinx.serialization.Serializable\n\n"
        "@Serializable\n"
        "data class TodoTaskOut(val id: String)\n"
    )
    out = rewrite_file(src, "TodoTaskOut", GEN_PKG, {"TodoTaskOut": "todo"})
    assert out.startswith("// GENERATED by tools/codegen/generate.py — DO NOT EDIT.")
    assert "package com.superin.apps.todo.generated" in out
    assert GEN_PKG not in out


def test_cross_group_reference_gets_import():
    src = (
        f"package {GEN_PKG}\n\n"
        "@Serializable\n"
        "data class TodoBundle(val store: StoreAppOut)\n"
    )
    owners = {"TodoBundle": "todo", "StoreAppOut": "__platform__"}
    out = rewrite_file(src, "TodoBundle", GEN_PKG, owners)
    assert "import com.superin.platform.sdk.generated.StoreAppOut" in out


def test_same_group_reference_gets_no_import():
    src = (
        f"package {GEN_PKG}\n\n"
        "@Serializable\n"
        "data class TodoBundle(val task: TodoTaskOut)\n"
    )
    owners = {"TodoBundle": "todo", "TodoTaskOut": "todo"}
    out = rewrite_file(src, "TodoBundle", GEN_PKG, owners)
    assert "import com.superin.apps.todo.generated.TodoTaskOut" not in out
```

Run: `uv run pytest tools/codegen -v`
Expected: FAIL — module chưa tồn tại

- [ ] **Step 2: Viết postprocess.py**

```python
"""Chia model Kotlin do openapi-generator sinh ra về đúng plugin folder."""
import re
import shutil
from pathlib import Path

HEADER = "// GENERATED by tools/codegen/generate.py — DO NOT EDIT.\n"
SKIP_CLASSES = {"HTTPValidationError", "ValidationError"}
PLATFORM = "__platform__"


def owner_of(class_name: str, app_ids: list[str]) -> str:
    for aid in sorted(app_ids, key=len, reverse=True):
        if class_name.startswith(aid.capitalize()):
            return aid
    return PLATFORM


def target_package(owner: str) -> str:
    if owner == PLATFORM:
        return "com.superin.platform.sdk.generated"
    return f"com.superin.apps.{owner}.generated"


def _target_dir(repo: Path, owner: str) -> Path:
    if owner == PLATFORM:
        return repo / "platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/generated"
    return repo / f"apps/{owner}/ui/src/main/kotlin/com/superin/apps/{owner}/generated"


def rewrite_file(
    source: str, class_name: str, gen_pkg: str, owner_by_class: dict[str, str]
) -> str:
    own_pkg = target_package(owner_by_class[class_name])
    lines: list[str] = []
    for line in source.splitlines():
        if line.startswith("package "):
            lines.append(f"package {own_pkg}")
            continue
        if re.match(rf"import {re.escape(gen_pkg)}\.", line):
            continue  # strip; import chéo nhóm được thêm lại bên dưới
        lines.append(line)
    body = "\n".join(lines)

    extra_imports = []
    for other, owner in sorted(owner_by_class.items()):
        if other == class_name:
            continue
        other_pkg = target_package(owner)
        if other_pkg != own_pkg and re.search(rf"\b{other}\b", body):
            extra_imports.append(f"import {other_pkg}.{other}")
    if extra_imports:
        pkg_line = f"package {own_pkg}"
        body = body.replace(pkg_line, pkg_line + "\n\n" + "\n".join(extra_imports), 1)
    return HEADER + body.strip("\n") + "\n"


def distribute(models_dir: Path, repo: Path, app_ids: list[str]) -> list[Path]:
    files = {
        p.stem: p.read_text(encoding="utf-8")
        for p in sorted(models_dir.glob("*.kt"))
        if p.stem not in SKIP_CLASSES
    }
    owner_by_class = {name: owner_of(name, app_ids) for name in files}

    # stale cleanup: xóa toàn bộ generated dir của platform + từng app trước khi ghi
    for owner in {PLATFORM, *app_ids}:
        d = _target_dir(repo, owner)
        if d.exists():
            shutil.rmtree(d)

    written: list[Path] = []
    for name, source in files.items():
        out = rewrite_file(source, name, "com.superin.codegen.models", owner_by_class)
        d = _target_dir(repo, owner_by_class[name])
        d.mkdir(parents=True, exist_ok=True)
        path = d / f"{name}.kt"
        path.write_text(out, encoding="utf-8", newline="\n")
        written.append(path)
    return written
```

- [ ] **Step 3: Chạy test postprocess, xác nhận pass**

Run: `uv run pytest tools/codegen -v`
Expected: PASS (4 tests)

- [ ] **Step 4: Viết generate.py**

```python
"""Sinh Kotlin DTO từ OpenAPI qua openapi-generator (pinned). Cần JDK 17.
Chạy: uv run python tools/codegen/generate.py"""
import json
import shutil
import subprocess
import urllib.request
from pathlib import Path

from server.main import create_app
from tools.codegen.postprocess import distribute

GEN_VERSION = "7.10.0"
JAR_URL = (
    "https://repo1.maven.org/maven2/org/openapitools/openapi-generator-cli/"
    f"{GEN_VERSION}/openapi-generator-cli-{GEN_VERSION}.jar"
)
REPO = Path(__file__).resolve().parents[2]
BUILD = REPO / "build" / "codegen"


def ensure_jar() -> Path:
    jar = REPO / "build" / "cache" / f"openapi-generator-cli-{GEN_VERSION}.jar"
    if not jar.is_file():
        jar.parent.mkdir(parents=True, exist_ok=True)
        print(f"downloading {JAR_URL}")
        urllib.request.urlretrieve(JAR_URL, jar)
    return jar


def main() -> None:
    app = create_app()
    spec = app.openapi()
    BUILD.mkdir(parents=True, exist_ok=True)
    spec_file = BUILD / "openapi.json"
    spec_file.write_text(json.dumps(spec), encoding="utf-8")

    out_dir = BUILD / "out"
    if out_dir.exists():
        shutil.rmtree(out_dir)
    subprocess.run(
        [
            "java", "-jar", str(ensure_jar()), "generate",
            "-g", "kotlin",
            "-i", str(spec_file),
            "-o", str(out_dir),
            "--global-property", "models,modelDocs=false,modelTests=false",
            "--additional-properties",
            "packageName=com.superin.codegen,"
            "serializationLibrary=kotlinx_serialization,dateLibrary=string",
        ],
        check=True,
    )
    models_dir = out_dir / "src" / "main" / "kotlin" / "com" / "superin" / "codegen" / "models"
    written = distribute(models_dir, REPO, list(app.state.registry.apps))
    for p in written:
        print(f"wrote {p.relative_to(REPO)}")


if __name__ == "__main__":
    main()
```

- [ ] **Step 5: Chạy generate và kiểm tra output**

Run: `uv run python tools/codegen/generate.py`
Expected: tải jar lần đầu, rồi in các dòng `wrote ...` — trong đó có `apps/todo/ui/.../generated/TodoTaskOut.kt`, `TodoTaskCreate.kt`, `TodoTaskUpdate.kt` và `platform/android/sdk/.../generated/StoreAppOut.kt`. Mở `TodoTaskOut.kt` xác nhận: header DO NOT EDIT, `package com.superin.apps.todo.generated`, `@Serializable`, field `created_at` có `@SerialName`. Nếu generator sinh field khác kỳ vọng (vd kiểu date), chỉnh `--additional-properties` — KHÔNG sửa file output.

- [ ] **Step 6: Xác nhận idempotent + drift check hoạt động**

Run: `uv run python tools/codegen/generate.py && git status --porcelain "**/generated/**"`
Expected: chạy lần 2 không tạo diff mới.

- [ ] **Step 7: Commit**

```bash
git add tools/ platform/ apps/todo/ui/
git commit -m "feat: kotlin dto codegen wrapping pinned openapi-generator"
```

---

### Task 7: Isolation lint

**Files:**
- Create: `tools/lint/__init__.py` (rỗng), `tools/lint/check_isolation.py`, `tools/lint/test_check_isolation.py`

**Interfaces:**
- Produces: lệnh `uv run python tools/lint/check_isolation.py [--apps-dir PATH]` — exit 0 nếu sạch, exit 1 + in vi phạm nếu bẩn. Luật: (P1) Python trong `apps/*/service` không import `server.*` ngoài `server.sdk`; (P2) không import `superin_apps.*`/`apps.*` của app khác; (K1) Kotlin trong `apps/*/ui` không import `com.superin.apps.<khác>`; (K2) `apps/*/ui/build.gradle.kts` không chứa `project(":apps-`.

- [ ] **Step 1: Viết test fail**

`tools/lint/test_check_isolation.py`:
```python
from pathlib import Path

from tools.lint.check_isolation import check_apps_dir


def _write(base: Path, rel: str, content: str) -> None:
    p = base / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(content, encoding="utf-8")


def test_clean_app_passes(tmp_path):
    _write(tmp_path, "good/service/__init__.py", "from server.sdk import tool\n")
    _write(
        tmp_path,
        "good/ui/src/main/kotlin/A.kt",
        "import com.superin.platform.sdk.AppEntry\n",
    )
    _write(tmp_path, "good/ui/build.gradle.kts", 'implementation(project(":platform-sdk"))\n')
    assert check_apps_dir(tmp_path) == []


def test_python_forbidden_imports(tmp_path):
    _write(tmp_path, "bad/service/__init__.py", "from server.store import router\n")
    _write(tmp_path, "bad2/service/__init__.py", "import superin_apps.other.service\n")
    violations = check_apps_dir(tmp_path)
    assert len(violations) == 2


def test_kotlin_cross_app_import(tmp_path):
    _write(
        tmp_path,
        "bad/ui/src/main/kotlin/A.kt",
        "import com.superin.apps.other.Thing\n",
    )
    violations = check_apps_dir(tmp_path)
    assert len(violations) == 1


def test_gradle_cross_app_dependency(tmp_path):
    _write(tmp_path, "bad/ui/build.gradle.kts", 'implementation(project(":apps-other-ui"))\n')
    assert len(check_apps_dir(tmp_path)) == 1
```

Run: `uv run pytest tools/lint -v`
Expected: FAIL — module chưa tồn tại

- [ ] **Step 2: Viết check_isolation.py**

```python
"""Lint luật cô lập plugin. Exit 1 nếu có vi phạm."""
import argparse
import ast
import re
import sys
from pathlib import Path

ALLOWED_SERVER_PREFIX = "server.sdk"


def _py_violations(app_id: str, service_dir: Path) -> list[str]:
    out: list[str] = []
    for py in service_dir.rglob("*.py"):
        tree = ast.parse(py.read_text(encoding="utf-8"))
        for node in ast.walk(tree):
            names: list[str] = []
            if isinstance(node, ast.Import):
                names = [a.name for a in node.names]
            elif isinstance(node, ast.ImportFrom) and node.level == 0 and node.module:
                names = [node.module]
            for name in names:
                if name.startswith("server") and not (
                    name == ALLOWED_SERVER_PREFIX
                    or name.startswith(ALLOWED_SERVER_PREFIX + ".")
                ):
                    out.append(f"{py}: import '{name}' (chỉ được server.sdk)")
                own = f"superin_apps.{app_id}"
                for prefix in ("superin_apps", "apps"):
                    if name == prefix or (
                        name.startswith(prefix + ".")
                        and not name.startswith(own)
                    ):
                        out.append(f"{py}: import chéo app '{name}'")
    return out


def _kt_violations(app_id: str, ui_dir: Path) -> list[str]:
    out: list[str] = []
    pattern = re.compile(r"^import\s+com\.superin\.apps\.([a-z0-9]+)", re.M)
    for kt in ui_dir.rglob("*.kt"):
        for m in pattern.finditer(kt.read_text(encoding="utf-8")):
            if m.group(1) != app_id:
                out.append(f"{kt}: import chéo app 'com.superin.apps.{m.group(1)}'")
    gradle = ui_dir / "build.gradle.kts"
    if gradle.is_file() and 'project(":apps-' in gradle.read_text(encoding="utf-8"):
        out.append(f"{gradle}: depend chéo module app con")
    return out


def check_apps_dir(apps_dir: Path) -> list[str]:
    violations: list[str] = []
    for app_dir in sorted(p for p in apps_dir.iterdir() if p.is_dir()):
        if (app_dir / "service").is_dir():
            violations += _py_violations(app_dir.name, app_dir / "service")
        if (app_dir / "ui").is_dir():
            violations += _kt_violations(app_dir.name, app_dir / "ui")
    return violations


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--apps-dir", default="apps")
    args = parser.parse_args()
    violations = check_apps_dir(Path(args.apps_dir))
    for v in violations:
        print(f"ISOLATION VIOLATION: {v}")
    sys.exit(1 if violations else 0)


if __name__ == "__main__":
    main()
```

- [ ] **Step 3: Chạy test + chạy trên repo thật**

Run: `uv run pytest tools/lint -v && uv run python tools/lint/check_isolation.py`
Expected: test PASS; lệnh trên repo thật exit 0 không in gì

- [ ] **Step 4: Commit**

```bash
git add tools/lint/
git commit -m "feat: plugin isolation lint for python and kotlin sides"
```

---

### Task 8: Dockerfile + CI workflow

**Files:**
- Create: `Dockerfile`, `.github/workflows/ci.yml`

**Interfaces:**
- Consumes: toàn bộ backend + codegen + lint (Task 1-7); Android build (Task 9+ — job android sẽ fail cho tới khi Task 9 xong, chấp nhận được nếu thứ tự thực thi tuần tự; nếu chạy CI trước Task 9, thêm `if: false` tạm vào job android rồi gỡ ở Task 9).
- Produces: image server chạy `uvicorn`; CI 2 job: `backend` (pytest + codegen drift + isolation lint), `android` (assembleDebug + unit test).

- [ ] **Step 1: Viết Dockerfile**

```dockerfile
FROM python:3.12-slim
WORKDIR /srv
RUN pip install --no-cache-dir uv
COPY pyproject.toml uv.lock ./
RUN uv sync --frozen --no-dev
COPY server/ server/
COPY apps/ apps/
EXPOSE 8000
CMD ["uv", "run", "--no-sync", "uvicorn", "server.main:create_app", "--factory", "--host", "0.0.0.0", "--port", "8000"]
```

- [ ] **Step 2: Build thử image**

Run: `docker build -t superin-server .`
Expected: build thành công. (Ktra nhanh: `docker run --rm -p 8000:8000 -e SUPERIN_MONGODB_URI=mongodb://host.docker.internal:27017 superin-server` rồi `curl http://localhost:8000/health` → `{"status":"ok"}`.)

- [ ] **Step 3: Viết .github/workflows/ci.yml**

```yaml
name: ci
on:
  push: {branches: [master, main]}
  pull_request:

jobs:
  backend:
    runs-on: ubuntu-latest
    services:
      mongo:
        image: mongo:7
        ports: ["27017:27017"]
    steps:
      - uses: actions/checkout@v4
      - uses: astral-sh/setup-uv@v5
      - uses: actions/setup-java@v4  # cho openapi-generator jar (codegen drift check)
        with: {distribution: temurin, java-version: "17"}
      - run: uv sync
      - name: Tests
        run: uv run pytest -v
      - name: Isolation lint
        run: uv run python tools/lint/check_isolation.py
      - name: Codegen drift check
        run: |
          uv run python tools/codegen/generate.py
          git diff --exit-code -- '**/generated/**'

  android:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with: {distribution: temurin, java-version: "17"}
      - uses: gradle/actions/setup-gradle@v4
      - run: ./gradlew :app:assembleDebug testDebugUnitTest
```

Nếu Task 9 chưa chạy: thêm `if: ${{ false }}  # bật ở Task 9` dưới `android:` và gỡ ở Task 9 Step cuối.

- [ ] **Step 4: Commit**

```bash
git add Dockerfile .github/
git commit -m "ci: backend tests, codegen drift gate, isolation lint, android build"
```

---

### Task 9: Android scaffold — Gradle + settings auto-scan + :platform-sdk rỗng + :app hello

**Files:**
- Create: `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`, gradle wrapper, `platform/android/sdk/build.gradle.kts` + `src/main/AndroidManifest.xml`, `app/build.gradle.kts` + manifest + `MainActivity.kt` tối thiểu

**Interfaces:**
- Produces: build xanh `./gradlew :app:assembleDebug`; auto-include module `apps/*/ui` (chưa có module ui nào ngoài generated file — thư mục `apps/todo/ui` đã có build.gradle.kts từ Task 12; ở Task 9 auto-scan chỉ cần logic đúng).

**Lưu ý:** `apps/todo/ui/` lúc này đã chứa các file `generated/*.kt` (Task 6) nhưng chưa có `build.gradle.kts` → auto-scan bỏ qua (điều kiện là file build.gradle.kts tồn tại). Đúng thiết kế.

- [ ] **Step 1: Sinh gradle wrapper**

Run (cần Gradle cài sẵn, hoặc dùng Android Studio): `gradle wrapper --gradle-version 8.11.1`
Expected: có `gradlew`, `gradlew.bat`, `gradle/wrapper/*`.

- [ ] **Step 2: Viết libs.versions.toml**

`gradle/libs.versions.toml`:
```toml
[versions]
agp = "8.7.3"
kotlin = "2.1.0"
composeBom = "2024.12.01"
ktor = "3.0.3"
navigation = "2.8.5"
lifecycle = "2.8.7"
serializationJson = "1.7.3"
coroutines = "1.9.0"
junit = "4.13.2"

[libraries]
compose-bom = { module = "androidx.compose:compose-bom", version.ref = "composeBom" }
compose-material3 = { module = "androidx.compose.material3:material3" }
compose-ui = { module = "androidx.compose.ui:ui" }
compose-ui-tooling = { module = "androidx.compose.ui:ui-tooling-preview" }
activity-compose = { module = "androidx.activity:activity-compose", version = "1.9.3" }
navigation-compose = { module = "androidx.navigation:navigation-compose", version.ref = "navigation" }
lifecycle-viewmodel-compose = { module = "androidx.lifecycle:lifecycle-viewmodel-compose", version.ref = "lifecycle" }
ktor-client-core = { module = "io.ktor:ktor-client-core", version.ref = "ktor" }
ktor-client-okhttp = { module = "io.ktor:ktor-client-okhttp", version.ref = "ktor" }
ktor-client-content-negotiation = { module = "io.ktor:ktor-client-content-negotiation", version.ref = "ktor" }
ktor-serialization-json = { module = "io.ktor:ktor-serialization-kotlinx-json", version.ref = "ktor" }
kotlinx-serialization-json = { module = "org.jetbrains.kotlinx:kotlinx-serialization-json", version.ref = "serializationJson" }
kotlinx-coroutines-test = { module = "org.jetbrains.kotlinx:kotlinx-coroutines-test", version.ref = "coroutines" }
junit = { module = "junit:junit", version.ref = "junit" }

[plugins]
android-application = { id = "com.android.application", version.ref = "agp" }
android-library = { id = "com.android.library", version.ref = "agp" }
kotlin-android = { id = "org.jetbrains.kotlin.android", version.ref = "kotlin" }
kotlin-compose = { id = "org.jetbrains.kotlin.plugin.compose", version.ref = "kotlin" }
kotlin-serialization = { id = "org.jetbrains.kotlin.plugin.serialization", version.ref = "kotlin" }
```

- [ ] **Step 3: Viết settings.gradle.kts với auto-scan**

```kotlin
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "superin"

include(":app")
include(":platform-sdk")
project(":platform-sdk").projectDir = file("platform/android/sdk")

// Auto-include mọi plugin ui: apps/<id>/ui có build.gradle.kts → module :apps-<id>-ui
file("apps").listFiles()?.sortedBy { it.name }?.forEach { dir ->
    val uiBuild = File(dir, "ui/build.gradle.kts")
    if (uiBuild.exists()) {
        val name = ":apps-${dir.name}-ui"
        include(name)
        project(name).projectDir = File(dir, "ui")
    }
}
```

`gradle.properties`:
```properties
org.gradle.jvmargs=-Xmx4g
android.useAndroidX=true
kotlin.code.style=official
```

Root `build.gradle.kts`:
```kotlin
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}
```

- [ ] **Step 4: Viết :platform-sdk rỗng**

`platform/android/sdk/build.gradle.kts`:
```kotlin
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.superin.platform.sdk"
    compileSdk = 35
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    api(platform(libs.compose.bom))
    api(libs.compose.ui)
    api(libs.compose.material3)
    api(libs.navigation.compose)
    api(libs.kotlinx.serialization.json)
    api(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.serialization.json)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
```

`platform/android/sdk/src/main/AndroidManifest.xml`:
```xml
<manifest />
```

(Generated `PlatformModels.kt` từ Task 6 giờ được compile trong module này.)

- [ ] **Step 5: Viết :app tối thiểu**

`app/build.gradle.kts`:
```kotlin
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.superin.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.superin.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        buildConfigField("String", "SERVER_BASE_URL", "\"http://10.0.2.2:8000\"")
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(project(":platform-sdk"))
    // Auto-depend mọi plugin ui module
    rootDir.resolve("apps").listFiles()?.sortedBy { it.name }?.forEach { dir ->
        if (dir.resolve("ui/build.gradle.kts").exists()) {
            add("implementation", project(":apps-${dir.name}-ui"))
        }
    }
    implementation(platform(libs.compose.bom))
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
```

`app/src/main/AndroidManifest.xml`:
```xml
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <uses-permission android:name="android.permission.INTERNET" />
    <application
        android:name=".SuperinApp"
        android:label="Superin"
        android:usesCleartextTraffic="true"
        android:theme="@android:style/Theme.Material.Light.NoActionBar">
        <activity android:name=".MainActivity" android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
    </application>
</manifest>
```

(`usesCleartextTraffic` chỉ cho dev localhost — gỡ khi có server HTTPS thật.)

`app/src/main/kotlin/com/superin/app/SuperinApp.kt` (tạm tối thiểu, Task 11 mở rộng):
```kotlin
package com.superin.app

import android.app.Application

class SuperinApp : Application()
```

`app/src/main/kotlin/com/superin/app/MainActivity.kt` (tạm, Task 11 thay):
```kotlin
package com.superin.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Text

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { Text("Superin") }
    }
}
```

- [ ] **Step 6: Build xác nhận xanh**

Run: `./gradlew :app:assembleDebug`
Expected: BUILD SUCCESSFUL

- [ ] **Step 7: Gỡ `if: false` khỏi job android trong ci.yml (nếu có) và commit**

```bash
git add settings.gradle.kts build.gradle.kts gradle.properties gradle/ gradlew gradlew.bat app/ platform/android/ .github/
git commit -m "feat: android scaffold with plugin auto-include and platform-sdk module"
```

---

### Task 10: :platform-sdk — AppEntry, AppRegistry, PlatformHttp, DeviceIdStore

**Files:**
- Create trong `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/`: `AppEntry.kt`, `AppRegistry.kt`, `PlatformHttp.kt`, `DeviceIdStore.kt`
- Test: `platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/PlatformModelsTest.kt`

**Interfaces:**
- Produces:
  - `interface AppEntry { val appId: String; val rootRoute: String; fun register(builder: NavGraphBuilder, platform: PlatformContext) }`
  - `class PlatformContext(val http: PlatformHttp)`
  - `object AppRegistry { fun load(): List<AppEntry> }` (ServiceLoader)
  - `class PlatformHttp(baseUrl: String, deviceId: String)` — thuộc tính `client: HttpClient` (Ktor OkHttp, JSON `ignoreUnknownKeys`, defaultRequest gắn baseUrl + header `X-Device-Id` + `ContentType.Application.Json`).
  - `interface DeviceIdStore { fun getOrCreate(): String }` + `class PrefsDeviceIdStore(context: Context)` (SharedPreferences `superin_device`, key `device_id`, UUID).

- [ ] **Step 1: Viết test fail (serialization DTO generated)**

`platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/PlatformModelsTest.kt`:
```kotlin
package com.superin.platform.sdk

import com.superin.platform.sdk.generated.StoreAppOut
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class PlatformModelsTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `decode StoreAppOut from server payload`() {
        val payload = """
            {"id":"todo","name":"Todo","description":"d","icon":"✅",
             "premium":false,"installed":true,"extra_future_field":1}
        """.trimIndent()
        val app = json.decodeFromString<StoreAppOut>(payload)
        assertEquals("todo", app.id)
        assertEquals(true, app.installed)
    }
}
```

Run: `./gradlew :platform-sdk:testDebugUnitTest`
Expected: PASS ngay nếu generated đúng — nếu FAIL vì thiếu import/field, đó là bug ở tầng codegen: chỉnh `--additional-properties` của openapi-generator hoặc `postprocess.py`, chạy lại generate, rồi mới tiếp tục. Không sửa file generated.

- [ ] **Step 2: Viết AppEntry.kt + AppRegistry.kt**

`AppEntry.kt`:
```kotlin
package com.superin.platform.sdk

import androidx.navigation.NavGraphBuilder

class PlatformContext(val http: PlatformHttp)

interface AppEntry {
    val appId: String
    val rootRoute: String
    fun register(builder: NavGraphBuilder, platform: PlatformContext)
}
```

`AppRegistry.kt`:
```kotlin
package com.superin.platform.sdk

import java.util.ServiceLoader

object AppRegistry {
    fun load(): List<AppEntry> =
        ServiceLoader.load(AppEntry::class.java, AppEntry::class.java.classLoader)
            .sortedBy { it.appId }
}
```

- [ ] **Step 3: Viết PlatformHttp.kt + DeviceIdStore.kt**

`PlatformHttp.kt`:
```kotlin
package com.superin.platform.sdk

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json

class PlatformHttp(baseUrl: String, deviceId: String) {
    val client: HttpClient = HttpClient(OkHttp) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true })
        }
        defaultRequest {
            url(baseUrl)
            headers.append("X-Device-Id", deviceId)
            contentType(ContentType.Application.Json)
        }
    }
}
```

`DeviceIdStore.kt`:
```kotlin
package com.superin.platform.sdk

import android.content.Context
import java.util.UUID

interface DeviceIdStore {
    fun getOrCreate(): String
}

class PrefsDeviceIdStore(context: Context) : DeviceIdStore {
    private val prefs = context.getSharedPreferences("superin_device", Context.MODE_PRIVATE)

    override fun getOrCreate(): String {
        prefs.getString("device_id", null)?.let { return it }
        val id = UUID.randomUUID().toString()
        prefs.edit().putString("device_id", id).apply()
        return id
    }
}
```

- [ ] **Step 4: Build + test**

Run: `./gradlew :platform-sdk:assembleDebug :platform-sdk:testDebugUnitTest`
Expected: BUILD SUCCESSFUL, test pass

- [ ] **Step 5: Commit**

```bash
git add platform/android/
git commit -m "feat: platform-sdk with AppEntry, ServiceLoader registry, ktor http client"
```

---

### Task 11: Shell UI — tabs, Store, Apps, Chat placeholder

**Files:**
- Create: `app/src/main/kotlin/com/superin/app/PlatformApiImpl.kt`, `StoreViewModel.kt`, `ui/StoreScreen.kt`, `ui/AppsScreen.kt`, `ui/ChatPlaceholderScreen.kt`
- Modify: `SuperinApp.kt`, `MainActivity.kt`
- Test: `app/src/test/kotlin/com/superin/app/StoreViewModelTest.kt`

**Interfaces:**
- Consumes: `PlatformHttp`, `PrefsDeviceIdStore`, `AppRegistry`, `PlatformContext`, `StoreAppOut` (Task 10 + generated).
- Produces:
  - `interface StoreApi { suspend fun listApps(): List<StoreAppOut>; suspend fun install(appId: String); suspend fun uninstall(appId: String) }` + `class StoreApiImpl(http: PlatformHttp)`.
  - `class StoreViewModel(api: StoreApi)` — `val state: StateFlow<StoreState>`; `fun refresh()`, `fun install(appId)`, `fun uninstall(appId)`. `sealed interface StoreState { Loading; data class Data(val apps: List<StoreAppOut>); data class Error(val message: String) }`.
  - `SuperinApp` giữ `platformContext: PlatformContext` + `storeApi: StoreApi`.
  - MainActivity: bottom bar 3 tab (Chat/Store/Apps), NavHost đăng ký route plugin qua `AppRegistry.load()`.

- [ ] **Step 1: Viết test fail cho StoreViewModel**

`app/src/test/kotlin/com/superin/app/StoreViewModelTest.kt`:
```kotlin
package com.superin.app

import com.superin.platform.sdk.generated.StoreAppOut
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private fun storeApp(id: String, installed: Boolean) =
    StoreAppOut(id = id, name = id, description = "", icon = "x", premium = false, installed = installed)

private class FakeStoreApi : StoreApi {
    val installed = mutableSetOf<String>()
    override suspend fun listApps() = listOf(storeApp("todo", "todo" in installed))
    override suspend fun install(appId: String) { installed += appId }
    override suspend fun uninstall(appId: String) { installed -= appId }
}

class StoreViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `refresh loads catalog`() = runTest(dispatcher) {
        val vm = StoreViewModel(FakeStoreApi())
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        val state = vm.state.value
        assertTrue(state is StoreState.Data)
        assertEquals(false, (state as StoreState.Data).apps.single().installed)
    }

    @Test
    fun `install then state shows installed`() = runTest(dispatcher) {
        val vm = StoreViewModel(FakeStoreApi())
        vm.install("todo")
        dispatcher.scheduler.advanceUntilIdle()
        val state = vm.state.value as StoreState.Data
        assertEquals(true, state.apps.single().installed)
    }
}
```

Run: `./gradlew :app:testDebugUnitTest`
Expected: FAIL — StoreApi/StoreViewModel chưa tồn tại

- [ ] **Step 2: Viết StoreApi + StoreViewModel**

`app/src/main/kotlin/com/superin/app/PlatformApiImpl.kt`:
```kotlin
package com.superin.app

import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.generated.StoreAppOut
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post

interface StoreApi {
    suspend fun listApps(): List<StoreAppOut>
    suspend fun install(appId: String)
    suspend fun uninstall(appId: String)
}

class StoreApiImpl(private val http: PlatformHttp) : StoreApi {
    override suspend fun listApps(): List<StoreAppOut> =
        http.client.get("/v1/store/apps").body()

    override suspend fun install(appId: String) {
        http.client.post("/v1/store/apps/$appId/install")
    }

    override suspend fun uninstall(appId: String) {
        http.client.delete("/v1/store/apps/$appId/install")
    }
}
```

`app/src/main/kotlin/com/superin/app/StoreViewModel.kt`:
```kotlin
package com.superin.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.platform.sdk.generated.StoreAppOut
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

sealed interface StoreState {
    data object Loading : StoreState
    data class Data(val apps: List<StoreAppOut>) : StoreState
    data class Error(val message: String) : StoreState
}

class StoreViewModel(private val api: StoreApi) : ViewModel() {
    private val _state = MutableStateFlow<StoreState>(StoreState.Loading)
    val state: StateFlow<StoreState> = _state

    fun refresh() {
        viewModelScope.launch {
            _state.value = try {
                StoreState.Data(api.listApps())
            } catch (e: Exception) {
                StoreState.Error(e.message ?: "network error")
            }
        }
    }

    fun install(appId: String) {
        viewModelScope.launch {
            try {
                api.install(appId)
                _state.value = StoreState.Data(api.listApps())
            } catch (e: Exception) {
                _state.value = StoreState.Error(e.message ?: "install failed")
            }
        }
    }

    fun uninstall(appId: String) {
        viewModelScope.launch {
            try {
                api.uninstall(appId)
                _state.value = StoreState.Data(api.listApps())
            } catch (e: Exception) {
                _state.value = StoreState.Error(e.message ?: "uninstall failed")
            }
        }
    }
}
```

- [ ] **Step 3: Chạy test, xác nhận pass**

Run: `./gradlew :app:testDebugUnitTest`
Expected: PASS

- [ ] **Step 4: Viết screens + Application + MainActivity**

`SuperinApp.kt`:
```kotlin
package com.superin.app

import android.app.Application
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.PrefsDeviceIdStore

class SuperinApp : Application() {
    lateinit var platformContext: PlatformContext
        private set
    lateinit var storeApi: StoreApi
        private set

    override fun onCreate() {
        super.onCreate()
        val deviceId = PrefsDeviceIdStore(this).getOrCreate()
        val http = PlatformHttp(BuildConfig.SERVER_BASE_URL, deviceId)
        platformContext = PlatformContext(http)
        storeApi = StoreApiImpl(http)
    }
}
```

`ui/ChatPlaceholderScreen.kt`:
```kotlin
package com.superin.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier

@Composable
fun ChatPlaceholderScreen() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text("💬 Chat AI sẽ có ở sub-project 2")
    }
}
```

`ui/StoreScreen.kt`:
```kotlin
package com.superin.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.superin.app.StoreState
import com.superin.app.StoreViewModel

@Composable
fun StoreScreen(vm: StoreViewModel) {
    LaunchedEffect(Unit) { vm.refresh() }
    when (val state = vm.state.collectAsState().value) {
        is StoreState.Loading -> Box(Modifier.fillMaxSize(), Alignment.Center) {
            CircularProgressIndicator()
        }
        is StoreState.Error -> Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Lỗi: ${state.message}")
            Button(onClick = { vm.refresh() }) { Text("Thử lại") }
        }
        is StoreState.Data -> LazyColumn(contentPadding = PaddingValues(16.dp)) {
            items(state.apps, key = { it.id }) { app ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Row(
                        Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(app.icon, style = MaterialTheme.typography.headlineMedium)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(app.name, style = MaterialTheme.typography.titleMedium)
                            Text(app.description, style = MaterialTheme.typography.bodySmall)
                        }
                        if (app.installed) {
                            OutlinedButton(onClick = { vm.uninstall(app.id) }) { Text("Gỡ") }
                        } else {
                            Button(onClick = { vm.install(app.id) }) { Text("Install") }
                        }
                    }
                }
            }
        }
    }
}
```

`ui/AppsScreen.kt`:
```kotlin
package com.superin.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.superin.app.StoreState
import com.superin.app.StoreViewModel

@Composable
fun AppsScreen(vm: StoreViewModel, onOpenApp: (appId: String) -> Unit) {
    LaunchedEffect(Unit) { vm.refresh() }
    val state = vm.state.collectAsState().value
    val installed = (state as? StoreState.Data)?.apps?.filter { it.installed }.orEmpty()
    if (installed.isEmpty()) {
        Box(Modifier.fillMaxSize(), Alignment.Center) {
            Text("Chưa có app nào — vào Store để install")
        }
        return
    }
    LazyColumn(contentPadding = PaddingValues(16.dp)) {
        items(installed, key = { it.id }) { app ->
            ListItem(
                headlineContent = { Text(app.name) },
                leadingContent = { Text(app.icon) },
                modifier = Modifier.clickable { onOpenApp(app.id) }.padding(vertical = 4.dp),
            )
        }
    }
}
```

`MainActivity.kt` (thay bản tạm):
```kotlin
package com.superin.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.superin.app.ui.AppsScreen
import com.superin.app.ui.ChatPlaceholderScreen
import com.superin.app.ui.StoreScreen
import com.superin.platform.sdk.AppRegistry

private data class Tab(val route: String, val label: String, val icon: String)

private val TABS = listOf(
    Tab("chat", "Chat", "💬"),
    Tab("store", "Store", "🛍️"),
    Tab("apps", "Apps", "📱"),
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as SuperinApp
        setContent { MaterialTheme { Shell(app) } }
    }
}

@Composable
private fun Shell(app: SuperinApp) {
    val navController = rememberNavController()
    val entries = remember { AppRegistry.load() }
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route

    Scaffold(bottomBar = {
        NavigationBar {
            TABS.forEach { tab ->
                NavigationBarItem(
                    selected = currentRoute == tab.route,
                    onClick = {
                        navController.navigate(tab.route) {
                            popUpTo("chat"); launchSingleTop = true
                        }
                    },
                    icon = { Text(tab.icon) },
                    label = { Text(tab.label) },
                )
            }
        }
    }) { padding ->
        androidx.compose.foundation.layout.Box(
            androidx.compose.ui.Modifier.padding(padding)
        ) {
            NavHost(navController, startDestination = "chat") {
                composable("chat") { ChatPlaceholderScreen() }
                composable("store") {
                    StoreScreen(viewModel { StoreViewModel(app.storeApi) })
                }
                composable("apps") {
                    AppsScreen(viewModel { StoreViewModel(app.storeApi) }) { appId ->
                        entries.firstOrNull { it.appId == appId }
                            ?.let { navController.navigate(it.rootRoute) }
                    }
                }
                entries.forEach { entry ->
                    entry.register(this, app.platformContext)
                }
            }
        }
    }
}
```

- [ ] **Step 5: Build + test toàn bộ Android**

Run: `./gradlew :app:assembleDebug :app:testDebugUnitTest`
Expected: BUILD SUCCESSFUL, tests pass

- [ ] **Step 6: Commit**

```bash
git add app/
git commit -m "feat: shell ui with chat/store/apps tabs and plugin navigation"
```

---

### Task 12: Todo plugin — ui module

**Files:**
- Create: `apps/todo/ui/build.gradle.kts`, `apps/todo/ui/src/main/AndroidManifest.xml`, `apps/todo/ui/src/main/resources/META-INF/services/com.superin.platform.sdk.AppEntry`, và trong `apps/todo/ui/src/main/kotlin/com/superin/apps/todo/`: `TodoAppEntry.kt`, `TodoApi.kt`, `TodoViewModel.kt`, `TodoScreen.kt`
- Test: `apps/todo/ui/src/test/kotlin/com/superin/apps/todo/TodoViewModelTest.kt`, `TodoEntryDiscoveryTest.kt`

**Interfaces:**
- Consumes: `AppEntry`, `PlatformContext`, `PlatformHttp` (Task 10); generated `TodoTaskOut/TodoTaskCreate/TodoTaskUpdate` (Task 6).
- Produces: module `:apps-todo-ui` được auto-include; `TodoAppEntry(appId="todo", rootRoute="todo")` discoverable qua ServiceLoader.

- [ ] **Step 1: Viết build.gradle.kts + manifest + services file**

`apps/todo/ui/build.gradle.kts`:
```kotlin
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.superin.apps.todo"
    compileSdk = 35
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(project(":platform-sdk"))
    implementation(libs.lifecycle.viewmodel.compose)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
```

`apps/todo/ui/src/main/AndroidManifest.xml`:
```xml
<manifest />
```

`apps/todo/ui/src/main/resources/META-INF/services/com.superin.platform.sdk.AppEntry`:
```
com.superin.apps.todo.TodoAppEntry
```

- [ ] **Step 2: Viết test fail**

`apps/todo/ui/src/test/kotlin/com/superin/apps/todo/TodoEntryDiscoveryTest.kt`:
```kotlin
package com.superin.apps.todo

import com.superin.platform.sdk.AppRegistry
import org.junit.Assert.assertTrue
import org.junit.Test

class TodoEntryDiscoveryTest {
    @Test
    fun `service loader discovers todo entry`() {
        val entries = AppRegistry.load()
        assertTrue(entries.any { it.appId == "todo" && it.rootRoute == "todo" })
    }
}
```

`apps/todo/ui/src/test/kotlin/com/superin/apps/todo/TodoViewModelTest.kt`:
```kotlin
package com.superin.apps.todo

import com.superin.apps.todo.generated.TodoTaskOut
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

private class FakeTodoApi : TodoApi {
    private val tasks = mutableListOf<TodoTaskOut>()
    private var nextId = 1

    override suspend fun list(): List<TodoTaskOut> = tasks.toList()

    override suspend fun create(title: String): TodoTaskOut {
        val t = TodoTaskOut(id = "${nextId++}", title = title, done = false, createdAt = "now")
        tasks += t
        return t
    }

    override suspend fun setDone(id: String, done: Boolean): TodoTaskOut {
        val i = tasks.indexOfFirst { it.id == id }
        tasks[i] = tasks[i].copy(done = done)
        return tasks[i]
    }

    override suspend fun delete(id: String) {
        tasks.removeAll { it.id == id }
    }
}

class TodoViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `add toggle delete flow`() = runTest(dispatcher) {
        val vm = TodoViewModel(FakeTodoApi())
        vm.add("Mua sữa")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(1, vm.tasks.value.size)

        vm.toggle(vm.tasks.value.single())
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(true, vm.tasks.value.single().done)

        vm.remove(vm.tasks.value.single())
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(0, vm.tasks.value.size)
    }
}
```

Run: `./gradlew :apps-todo-ui:testDebugUnitTest`
Expected: FAIL — TodoApi/TodoViewModel/TodoAppEntry chưa tồn tại

- [ ] **Step 3: Viết TodoApi, TodoViewModel, TodoScreen, TodoAppEntry**

`TodoApi.kt`:
```kotlin
package com.superin.apps.todo

import com.superin.apps.todo.generated.TodoTaskCreate
import com.superin.apps.todo.generated.TodoTaskOut
import com.superin.apps.todo.generated.TodoTaskUpdate
import com.superin.platform.sdk.PlatformHttp
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody

interface TodoApi {
    suspend fun list(): List<TodoTaskOut>
    suspend fun create(title: String): TodoTaskOut
    suspend fun setDone(id: String, done: Boolean): TodoTaskOut
    suspend fun delete(id: String)
}

class TodoApiImpl(private val http: PlatformHttp) : TodoApi {
    override suspend fun list(): List<TodoTaskOut> =
        http.client.get("/v1/apps/todo/tasks").body()

    override suspend fun create(title: String): TodoTaskOut =
        http.client.post("/v1/apps/todo/tasks") {
            setBody(TodoTaskCreate(title = title))
        }.body()

    override suspend fun setDone(id: String, done: Boolean): TodoTaskOut =
        http.client.patch("/v1/apps/todo/tasks/$id") {
            setBody(TodoTaskUpdate(done = done))
        }.body()

    override suspend fun delete(id: String) {
        http.client.delete("/v1/apps/todo/tasks/$id")
    }
}
```

`TodoViewModel.kt`:
```kotlin
package com.superin.apps.todo

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.apps.todo.generated.TodoTaskOut
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class TodoViewModel(private val api: TodoApi) : ViewModel() {
    private val _tasks = MutableStateFlow<List<TodoTaskOut>>(emptyList())
    val tasks: StateFlow<List<TodoTaskOut>> = _tasks

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private inline fun run(crossinline block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
                _tasks.value = api.list()
                _error.value = null
            } catch (e: Exception) {
                _error.value = e.message ?: "network error"
            }
        }
    }

    fun refresh() = run {}
    fun add(title: String) = run { api.create(title) }
    fun toggle(task: TodoTaskOut) = run { api.setDone(task.id, !task.done) }
    fun remove(task: TodoTaskOut) = run { api.delete(task.id) }
}
```

`TodoScreen.kt`:
```kotlin
package com.superin.apps.todo

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun TodoScreen(vm: TodoViewModel) {
    LaunchedEffect(Unit) { vm.refresh() }
    val tasks by vm.tasks.collectAsState()
    val error by vm.error.collectAsState()
    var input by remember { mutableStateOf("") }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("✅ Todo", style = MaterialTheme.typography.headlineSmall)
        error?.let { Text("Lỗi: $it", color = MaterialTheme.colorScheme.error) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Việc cần làm...") },
            )
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = {
                    if (input.isNotBlank()) {
                        vm.add(input.trim()); input = ""
                    }
                },
            ) { Text("Thêm") }
        }
        LazyColumn(Modifier.padding(top = 8.dp)) {
            items(tasks, key = { it.id }) { task ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = task.done, onCheckedChange = { vm.toggle(task) })
                    Text(task.title, Modifier.weight(1f))
                    TextButton(onClick = { vm.remove(task) }) { Text("Xóa") }
                }
            }
        }
    }
}
```

`TodoAppEntry.kt`:
```kotlin
package com.superin.apps.todo

import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.PlatformContext

class TodoAppEntry : AppEntry {
    override val appId = "todo"
    override val rootRoute = "todo"

    override fun register(builder: NavGraphBuilder, platform: PlatformContext) {
        builder.composable(rootRoute) {
            TodoScreen(viewModel { TodoViewModel(TodoApiImpl(platform.http)) })
        }
    }
}
```

- [ ] **Step 4: Chạy test + full build**

Run: `./gradlew :apps-todo-ui:testDebugUnitTest :app:assembleDebug`
Expected: cả 2 test pass (discovery qua ServiceLoader + VM), build xanh. Lint isolation vẫn sạch: `uv run python tools/lint/check_isolation.py` → exit 0.

- [ ] **Step 5: Commit**

```bash
git add apps/todo/ui/
git commit -m "feat: todo plugin ui with AppEntry registration and crud screen"
```

---

### Task 13: E2E verification + README

**Files:**
- Create: `README.md`
- Modify: không

- [ ] **Step 1: Viết README.md**

```markdown
# Superin

Superapp Android: chat AI làm màn hình chính, app con phân phối qua store in-app.
Spec: `docs/superpowers/specs/2026-09-02-superin-platform-design.md`.

## Dev setup

Backend:
    docker compose up -d mongo
    uv sync
    uv run uvicorn server.main:create_app --factory --reload

Android: mở repo bằng Android Studio, chạy cấu hình `app` trên emulator
(server mặc định `http://10.0.2.2:8000` = localhost của máy host).

Test:
    uv run pytest                                  # backend + codegen + lint tests
    uv run python tools/lint/check_isolation.py    # luật cô lập plugin
    ./gradlew testDebugUnitTest                    # android

Codegen (sau khi đổi Pydantic models; cần JDK 17 — openapi-generator jar tự tải):
    uv run python tools/codegen/generate.py

## Thêm app con mới

1. Tạo `apps/<id>/app.toml` + `service/` (router, TOOLS, DOCUMENTS) + `ui/` (AppEntry).
2. Chạy codegen.
3. Không import gì ngoài `server.sdk` (Python) và `:platform-sdk` (Kotlin).
Backend và app tự quét — không phải sửa platform.
```

- [ ] **Step 2: Smoke test backend bằng curl**

Run:
```bash
docker compose up -d mongo
uv run uvicorn server.main:create_app --factory --port 8000 &
sleep 2
curl -s -H "X-Device-Id: smoke-1" http://localhost:8000/v1/store/apps
curl -s -X POST -H "X-Device-Id: smoke-1" http://localhost:8000/v1/store/apps/todo/install -w "%{http_code}\n"
curl -s -X POST -H "X-Device-Id: smoke-1" -H "Content-Type: application/json" -d '{"title":"smoke task"}' http://localhost:8000/v1/apps/todo/tasks
curl -s -H "X-Device-Id: smoke-1" http://localhost:8000/v1/apps/todo/tasks
```
Expected: catalog có todo (installed:false → sau install trả 204), tạo task 201, list trả về task vừa tạo.

- [ ] **Step 3: E2E trên emulator (manual checklist)**

Chạy backend như trên, mở app trên emulator, xác nhận từng mục:
1. Tab Store hiện app "Todo ✅" với nút Install.
2. Ấn Install → nút đổi thành "Gỡ".
3. Tab Apps hiện "Todo" → tap mở màn hình Todo.
4. Thêm task "Mua sữa" → hiện trong list; tick checkbox → done; Xóa → biến mất.
5. Kill app, mở lại → task còn nguyên (data server-side, device id ổn định).
6. Tab Store → "Gỡ" → tab Apps trống, mở lại Store → Install lại → tab Apps có Todo, data cũ còn.

- [ ] **Step 4: Chạy toàn bộ verification trước khi kết thúc**

Run: `uv run pytest -v && uv run python tools/lint/check_isolation.py && uv run python tools/codegen/generate.py && git diff --exit-code -- '**/generated/**' && ./gradlew testDebugUnitTest :app:assembleDebug`
Expected: tất cả xanh, không diff generated.

- [ ] **Step 5: Commit**

```bash
git add README.md
git commit -m "docs: dev setup guide and e2e verification"
```

---

## Definition of Done (sub-project 1)

- [ ] `uv run pytest` xanh (health, db, loader, store, todo — gồm test cô lập user và 403 chưa install).
- [ ] Codegen idempotent, CI drift gate hoạt động.
- [ ] Isolation lint xanh và có test.
- [ ] `./gradlew :app:assembleDebug testDebugUnitTest` xanh.
- [ ] E2E checklist Task 13 pass trên emulator.
- [ ] Kiến trúc chứng minh được: xóa folder `apps/todo` → backend + app vẫn build/chạy (store trống) — thử nhanh bằng cách move folder ra ngoài rồi move lại.
