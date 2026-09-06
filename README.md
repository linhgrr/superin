# Superin

Superapp Android: chat AI làm màn hình chính, app con phân phối qua store in-app.
Sub-project 1 (platform core + plugin skeleton) đã xong: backend tự quét plugin, Android
shell + platform SDK, và một plugin thật (Todo) chứng minh thêm app con không cần sửa
platform.

Spec đầy đủ: `docs/superpowers/specs/2026-09-02-superin-platform-design.md`

Luật project (version pin, isolation, `ctx.repo`, string resource, envelope lỗi, kta-*
skills, conventional commits, gate commands): `AGENTS.md` (`CLAUDE.md` trỏ sang cùng file).

## Yêu cầu

- [uv](https://docs.astral.sh/uv/) — quản lý Python env/deps (project dùng Python 3.12+)
- JDK 21 (AGP 9.4 yêu cầu tối thiểu JDK 17; project compile ở jvmTarget 17, CI dùng 21)
- Android SDK (qua Android Studio hoặc cmdline-tools) — compileSdk/targetSdk 37, Build Tools 36
- Đường dẫn checkout **không được chứa dấu cách** — xem `AGENTS.md`; Robolectric fail toàn bộ nếu có
- MongoDB, chạy sẵn trên `localhost:27017` (docker hoặc cài local đều được)

## Chạy backend

```
docker compose up -d mongo      # hoặc dùng MongoDB có sẵn trên máy — bỏ qua bước này
uv sync
cp .env.example .env            # tuỳ chọn — chỉnh nếu cần khác giá trị mặc định
uv run uvicorn server.main:create_app --factory --reload
```

`server/config.py` (`Settings`, qua `pydantic-settings`) đọc `.env` ở thư mục gốc repo tự
động nếu file đó tồn tại — xem `.env.example` để biết các biến hỗ trợ và giá trị mặc định.
**Không commit `.env` thật** — nó đã nằm trong `.gitignore`, nhưng đừng dựa vào đó nếu file
chứa URI Mongo có credential thật.

Cấu hình qua biến môi trường (prefix `SUPERIN_`, xem `server/config.py`):
- `SUPERIN_MONGODB_URI` — mặc định `mongodb://localhost:27017`
- `SUPERIN_MONGO_DB` — mặc định `superin`
- `SUPERIN_DEBUG_ENDPOINTS` — mặc định `false`; bật để có `GET /v1/debug/tools`
- `SUPERIN_LLM_MODEL` — mặc định `deepseek:deepseek-chat`. Có prefix provider để đổi
  provider chỉ bằng một biến. **Một model rẻ cho mọi user** — bản premium mua thêm
  lượt, không mua model tốt hơn (spec mục 5).
- `SUPERIN_LLM_API_KEY` — key cho provider mà `SUPERIN_LLM_MODEL` trỏ tới. Nhận cả
  dạng không prefix (`LLM_API_KEY`). Không có key thì `/v1/chat` trả `llm_unavailable`.
- `SUPERIN_AGENT_MAX_ROUNDS` — mặc định `10`. Chặn vòng lặp model gọi tool vô hạn;
  vượt cap thì stream kết thúc bằng `error` code `turn_limit_exceeded`.
- `SUPERIN_TOOL_MAX_RESULT_CHARS` — mặc định `8000`. Kết quả tool bị cắt trước khi vào
  context: một `list` không giới hạn vừa tốn tiền vừa có thể làm nổ context window.

Nếu MongoDB của bạn là một replica set một node quảng bá `127.0.0.1:27017` (một
số cách chạy Mongo qua container làm vậy), client cần `?directConnection=true`:

```
SUPERIN_MONGODB_URI="mongodb://localhost:27017/?directConnection=true" \
  uv run uvicorn server.main:create_app --factory --reload
```

Kiểm tra nhanh: `curl http://localhost:8000/health` → `{"status":"ok"}`.

## Migrations

Đổi shape dữ liệu đã lưu (không phải index — index tự tạo qua `Settings.indexes` của
từng Document khi `init_beanie` chạy) thì thêm migration mới vào `server/migrations/`,
dùng `beanie` CLI để sinh khung sẵn:

```
uv run python -m beanie.executors.migrate new-migration -n <tên-migration> -p server/migrations
```

File sinh ra có tên `YYYYMMDDHHMMSS_<tên-migration>.py` với hai class `Forward` và
`Backward` — `beanie` áp dụng migration theo thứ tự tên file, nên giữ đúng prefix
14 số. `20260902000000_baseline.py` là migration đầu tiên, thân rỗng — nó chỉ đánh dấu
điểm bắt đầu lịch sử migration (schema sub-project 1) trong collection
`migrations_log` mà `beanie` tự quản lý, không tạo hay ghi gì thêm.

Chạy migration:

```
uv run python -m beanie.executors.migrate migrate -uri "$SUPERIN_MONGODB_URI" -db superin -p server/migrations
```

Dùng `python -m beanie.executors.migrate` chứ không phải console-script `beanie` trực
tiếp: một migration có thể `import server.*` (ví dụ `20260903000000_chat_indexes.py`
import `server.agent.models`), và chỉ dạng `python -m` mới đặt repo root vào `sys.path`
— chạy `beanie migrate` thẳng sẽ `ModuleNotFoundError: No module named 'server'`.

Cũng cần session Mongo (nên cũng cần replica set) như phần trên — local thì thêm
`?directConnection=true` vào URI.

## Vận hành (health, lỗi, log, CORS)

- **Health**: `GET /health` (liveness) chỉ trả `{"status":"ok"}`, không chạm Mongo — dùng
  để orchestrator biết process còn sống, không nên kill khi DB chập chờn. `GET
  /health/ready` (readiness) ping Mongo thật, trả 503 (`not_ready`) nếu không tới được —
  dùng để load balancer ngưng route traffic vào instance đó.
- **Envelope lỗi**: mọi lỗi (kể cả 404 do Starlette tự raise) đều có dạng
  `{"error": {"code", "params", "request_id"}}`, ví dụ gọi route của app con chưa cài:
  `{"error": {"code": "app_not_installed", "params": {"app_id": "demo"}, "request_id":
  "..."}}`. Client luôn branch theo `code`, không parse message tiếng Anh.
- **Mongo chết giữa request**: trả 503 `service_unavailable` kèm `Retry-After`, không
  phải 500 `internal_error` — client và load balancer xử lý hai cái này khác nhau. Chỉ
  áp cho nhóm lỗi *khả dụng* (`ConnectionFailure` và họ hàng, `ExecutionTimeout`,
  `WTimeoutError`); `DuplicateKeyError`/`ConfigurationError` vẫn là 500 vì chúng là bug,
  retry bao nhiêu lần cũng hỏng y hệt.
- **`X-Request-Id`**: client có thể tự gửi header này (chấp nhận nếu hợp lệ, không thì
  server tự sinh); giá trị cuối cùng được echo lại ở response header và ở `request_id`
  của mọi dòng log — kể cả các request khác nhau đến cùng lúc — nên dùng để nối log với
  response khi debug.
- **Log**: `SUPERIN_LOG_LEVEL` (mặc định `INFO`) và `SUPERIN_LOG_JSON` (mặc định `true`,
  log JSON một dòng/log — hợp cho log aggregator). Set `SUPERIN_LOG_JSON=false` khi chạy
  local để có output console dễ đọc hơn.
- **CORS**: `SUPERIN_CORS_ORIGINS` mặc định rỗng — nghĩa là deny mặc định, middleware CORS
  không được cài vào app luôn. Chỉ set khi thật sự có origin browser cần gọi thẳng API.
- **Migration**: xem mục `## Migrations` ở trên (`uv run python -m beanie.executors.migrate migrate ...`).

## Chạy Android app

Mở repo bằng Android Studio, chạy cấu hình `app` (hoặc `./gradlew :app:installDebug`
sau khi có emulator/device kết nối qua adb).

`SERVER_BASE_URL` là một `buildConfigField` trong `app/build.gradle.kts`, mặc định
`http://10.0.2.2:8000`. `10.0.2.2` là địa chỉ đặc biệt của Android **emulator** trỏ về
`localhost` của máy host chạy nó — nó **không** hoạt động trên thiết bị thật, và không
hoạt động nếu backend chỉ lắng nghe `127.0.0.1` thay vì `0.0.0.0`/mọi interface. Để chạy
trên thiết bị thật (hoặc emulator không dùng NAT chuẩn), đổi giá trị này thành địa chỉ
LAN của máy chạy backend (ví dụ `http://192.168.1.23:8000`) rồi rebuild.

## Auth

Google-only cho MVP (xem spec, mục 5). Ba endpoint:

- `POST /v1/auth/google` — body `{"id_token"}` (ID token Google thật, verify qua
  `google-auth`), trả về cặp `{access_token, refresh_token}`.
- `POST /v1/auth/refresh` — body `{"refresh_token"}`, trả cặp token mới; refresh token
  cũ bị revoke (rotation). Refresh token dùng lại một cái đã revoke (reuse) sẽ revoke
  luôn cả family và trả 401 (`token_reuse_detected`).
- `POST /v1/auth/logout` — body `{"refresh_token"}`, revoke family đó, luôn 204.

Danh tính mọi request khác là **Bearer access token**: header `Authorization: Bearer
<access_token>`, xác thực qua `get_app_context` (JWT ký bằng `SUPERIN_JWT_SECRET`, claim
`sub` là user id — không còn đường nào khác để trở thành user khác). Access token sống
ngắn (`SUPERIN_JWT_ACCESS_TTL_SECONDS`, mặc định 15 phút) và **không** cache entitlement
bên trong — mọi request được gate vẫn đọc entitlement thật từ DB, nên hết hạn gói/subscription
có hiệu lực ngay cả khi access token còn hạn. Hết hạn hoặc thiếu → 401; client tự gọi
`/v1/auth/refresh` khi gặp 401 rồi retry, không cần người dùng đăng nhập lại mỗi 15 phút.

Bắt buộc phải set (server từ chối khởi động nếu thiếu):
- `SUPERIN_JWT_SECRET` — key ký JWT access token. Rỗng → `create_app` raise `ValueError`
  ngay khi khởi động, không có chuyện chạy với key rỗng.
- `SUPERIN_GOOGLE_CLIENT_ID` — audience để verify ID token Google gửi lên.

`SUPERIN_BILLING_STUB_ENABLED=true` (mặc định `false`) mở `POST /v1/billing/verify` ở
chế độ giả lập — cấp entitlement premium mà không gọi Google Play Developer API thật.
**Chỉ dùng khi dev/test, không bao giờ bật ở deployment thật** — mặc định `false` chính
là để không ai vô tình cấp premium miễn phí.

Android sign-in client đã có (sub-project 3b): `CredentialManagerGoogleIdTokenProvider`
lấy Google ID token, `EncryptedTokenStore` giữ cặp token trong
`EncryptedSharedPreferences`, và plugin `Auth` của Ktor trong `PlatformHttp` tự
refresh khi gặp 401 rồi retry request gốc.

`EncryptedTokenStore` nằm ở `:app`, **không** ở `:platform-sdk`, và đó là chủ ý: mọi
thứ public trong SDK đều nằm trên compile classpath của plugin (convention plugin
`superin.plugin-ui` thêm `implementation(project(":platform-sdk"))`), nên nếu để ở đó
thì một plugin chỉ cần một `Context` là đọc được JWT thật. Đã kiểm chứng bằng probe:
nó compile được. Plugin là first-party và chung process nên đây là vệ sinh, không phải
sandbox — nhưng là vệ sinh do compiler ép, không phải do reviewer nhớ.

**Lưu ý nợ kỹ thuật:** `androidx.security:security-crypto` (`EncryptedSharedPreferences`,
`MasterKey`) đã bị Google deprecate. Build hiện chỉ warning; cần một quyết định thay
thế riêng vì đây là chỗ giữ token.

## Chat AI (`POST /v1/chat`)

Màn hình chính của app là chat. Endpoint trả **SSE**, mỗi dòng một `data:` chứa một
`ChatEvent` đã `exclude_none` (xem `server/agent/protocol.py`):

| `type` | Kèm theo | Ý nghĩa |
|---|---|---|
| `text` | `text` | Một lượt trả lời của model. **Một event mỗi ROUND, không phải mỗi token** — client nối các chunk bằng một dòng trắng (xem `joinReplyChunk`). |
| `tool_started` | `tool` | Bắt đầu gọi tool. Tín hiệu tiến trình, client hiện tại chưa render. |
| `tool_finished` | `tool`, `ok` | Tool xong. |
| `card` | `card` (`app_id`, `title`, `subtitle?`) | Một kết quả bấm được, deep-link vào plugin. |
| `done` | `message_id`, `conversation_id` | Kết thúc thành công. |
| `error` | `error_code` | Kết thúc lỗi. |

**Hợp đồng wire (pin từ Task 7, trước khi có client):** mọi stream kết thúc bằng **đúng
một** event terminal — `done` hoặc `error` — và không có gì theo sau. Stream tới EOF mà
thiếu terminal event *tự nó* là lỗi: client phải tự sinh một failure cục bộ, không được
coi lượt đó là hoàn tất. Client **phải bỏ qua `type` nó không biết**, để thêm event type
mới không làm hỏng client cũ.

`error_code` ở đây là vocabulary riêng của `server/agent`, cố tình phẳng (không có
`params`/`request_id` như envelope lỗi HTTP) — `request_id` đã đi kèm header
`X-Request-Id`. Các code: `llm_unavailable`, `conversation_not_found`,
`turn_limit_exceeded`, `turn_persist_failed`, `quota_exceeded`.

### Thêm một tool cho plugin

Không cần khai báo gì thêm ngoài hai thứ: decorate hàm, và export nó trong `TOOLS`.

```python
from server.sdk import tool


@tool("todo.add", "Add a new task to the user's to-do list.")
async def todo_add(ctx: AppContext, task: TodoTaskCreate) -> dict:
    out = to_out(await create_task(ctx, task))
    # `display` bị platform bóc ra trước khi model thấy kết quả, và biến thành một
    # `card` event. Model không tự sinh card được -- nó không biết route của client.
    # title/subtitle là DATA (text của user, ngày, số) — không bao giờ là một câu
    # backend viết, vì backend không biết locale của user.
    # `params` là key của riêng plugin: platform chuyển nguyên xi vào
    # `AppEntry.Content(platform, params)` nên card mở đúng thứ user vừa nói tới,
    # không phải trang chủ của plugin.
    out["display"] = {
        "app_id": "todo",
        "title": task.title,
        "params": {"taskId": str(task.id)},
    }
    return out


TOOLS = [todo_add]
```

- **Tên tool không được chứa dấu chấm trên wire.** `@tool("todo.add", ...)` là tên
  người đọc; platform chuyển thành `todo__add` (`wire_name`) vì provider từ chối dấu
  chấm. Hai tool khác nhau mà cùng wire name sẽ bị loader reject ngay khi khởi động.
- **Chỉ tool của app user đã cài mới được đưa cho model.** Đây là ranh giới quyền, không
  phải tiện lợi — xem `test_only_installed_apps_tools_are_offered`.
- Schema tham số sinh từ type hint, nên tool và REST dùng chung model Pydantic thì dùng
  chung luôn ràng buộc (`test_todo_add_tool_schema_shares_rest_title_constraint`).
- Kết quả bị cắt ở `SUPERIN_TOOL_MAX_RESULT_CHARS`.
- **Card mở được đúng một item.** `params` của `display` đi qua route dưới dạng một
  token Base64url duy nhất (`AppRegistry.encodeParams`) và tới `Content` đã decode
  thành `Map<String, String>`. Platform không đọc key nào trong đó. Base64url chứ
  không phải percent-encoding vì Navigation Compose tự decode một lớp — bản đầu dùng
  `encodeURLParameter` round-trip đúng trong unit test nhưng làm `&` trong value bị
  đọc thành cấu trúc query khi chạy qua NavHost thật.
- **Tên và mô tả tool viết bằng tiếng Anh.** Chúng đi vào tool schema đưa cho model, cạnh
  JSON Schema sinh từ type hint — cùng một đối tượng đọc, cùng một ngôn ngữ. Ngược lại, mọi
  chuỗi *user* đọc phải là string resource phía client: backend không bao giờ trả prose
  (spec §4b rule 1), kể cả trong `display` — `title`/`subtitle` của card chứa **dữ liệu**
  (chữ của chính user, một ngày, một con số), không phải câu do backend viết.
- **Test của tool nằm trong `apps/<id>/tests/`**, không phải `server/tests` — cùng chỗ với
  code của plugin. Ví dụ đầy đủ (install → tool tới model → ghi DB → đọc lại qua REST):
  `apps/todo/tests/test_todo_chat.py`. Đừng thêm `__init__.py` dưới `apps/`.

## Test / gates

```
uv run pytest                                        # backend: health, db, loader, store, todo, tools, chat, agent, codegen
uv run python tools/lint/check_isolation.py          # luật cô lập plugin (exit 0 = sạch)
uv run python tools/lint/check_composable_strings.py # chuỗi cứng trong Text() (exit 0 = sạch)
./gradlew ktlintCheck                                # format Kotlin; ./gradlew ktlintFormat để tự sửa
./gradlew :app:assembleDebug testDebugUnitTest lintDebug :app:assembleRelease
```

**Test suite không bao giờ gọi provider thật.** Mọi test chat dùng `FunctionModel`, và
`conftest.make_settings()` pin `llm_model` sang một tên provider không thể resolve — có
một test canary cho chính việc đó (`test_conftest_llm_model_can_never_resolve_a_real_provider`).
Chỉ set `SUPERIN_LLM_API_KEY` khi chạy app, không cần để chạy test.

Compose UI test chạy trên JVM qua Robolectric nên nằm trong `testDebugUnitTest` cùng mọi
test khác — không có source set `androidTest`, không cần emulator.

`.github/workflows/ci.yml` chạy đúng các lệnh trên: job `backend` (service Mongo, cộng
thêm codegen drift gate — chạy `generate.py` rồi `git diff --cached --exit-code`), job
`android` (ktlint + assemble + unit test + lint + release, cộng thêm một check rằng APK
release vẫn giữ file `META-INF/services/…AppEntry` sau R8). Cả hai job chạy trên
`ubuntu-latest` với JDK 21.

Một cảnh báo còn giá trị: CI chạy dưới đường dẫn không dấu cách, còn máy dev thì có thể
không. Test Robolectric xanh trên CI mà đỏ ở local đúng là triệu chứng của việc đó — xem
mục yêu cầu.

## Codegen (Kotlin DTO từ Pydantic models)

Sau khi đổi shape của một response model Pydantic (vd `StoreAppOut`, `TodoTaskOut`),
chạy:

```
uv run python tools/codegen/generate.py
```

Script dump OpenAPI spec từ `create_app()`, tải và chạy (jar cache tại `build/cache/`)
`openapi-generator-cli` bản 7.10.0 để sinh Kotlin data class cho từng model, rồi phân
phối file sinh ra vào đúng module sở hữu: type dùng chung bởi platform (vd
`StoreAppOut`) vào `platform/android/sdk/.../generated/`, type riêng của một plugin (vd
`TodoTask*`) vào `apps/<id>/ui/.../generated/`.

**Không sửa tay bất kỳ file nào trong một thư mục `generated/`** — lần chạy codegen kế
tiếp sẽ ghi đè nó, và CI có gate riêng để phát hiện lệch (chạy codegen rồi diff, fail
nếu khác bản đã commit).

Yêu cầu JDK (đã liệt kê ở phần yêu cầu) vì openapi-generator là một jar Java.

## Thêm một app con (plugin) mới

1. Tạo `apps/<id>/app.toml` với `id`, `name`, `icon`, `premium`. `id` phải khớp tên
   thư mục. **Không có `description`:** mô tả là một câu, câu có ngôn ngữ, và backend
   không biết locale của người gọi — nó là string resource của plugin (bước 3). `name`
   thì ở lại: tên sản phẩm không phải prose.
2. Tạo `apps/<id>/service/` — một package Python mà `__init__.py` export (tuỳ chọn,
   lấy bằng `getattr` nên bỏ qua cũng không sao):
   - `router` — một `fastapi.APIRouter`, được mount tự động tại `/v1/apps/<id>`. Platform
     gate **mọi** route của router này theo install + entitlement ngay ở tầng mount
     (`server/main.py`), nên route chỉ cần `Depends(get_app_context)` để lấy `user_id` —
     không tự check được, và cũng không bỏ qua được.
   - `TOOLS` — list các hàm đã decorate thành tool (có thuộc tính `__tool__`), tự động
     lộ cho chat AI khi user đã cài app — xem "Thêm một tool cho plugin" ở trên.
   - `DOCUMENTS` — list các Beanie `Document` model, được đăng ký cùng Beanie ở
     lifespan của app. Mỗi model **phải** có field `user_id` (ScopedRepo filter và
     insert theo nó) và `Settings.name = "<id>.<collection>"`.
   Loader fail ngay lúc boot nếu: một entry trong `TOOLS` không có `@tool`, một
   `Document` thiếu `user_id` hoặc collection không mang prefix `<id>.`, hoặc `app.toml`
   có key lạ (kể cả `description` cũ) — cùng lớp gate với `unknown_dotenv_keys`.
   Bên trong `service/`, chỉ được `import server.sdk` — không import gì khác từ
   `server`, và không import package của app con khác.
   Mã lỗi plugin raise (`AppError("<id>_...")`) phải bắt đầu bằng `<id>_` và có một
   `<string name="<id>_...">` cùng tên trong `ui/src/main/res/values/strings.xml`:
   SDK chỉ map mã của platform, plugin tự render mã của nó qua
   `toUserMessage(pluginMessages)` trong ViewModel. `check_isolation.py` gate cả hai.
   Test backend của app con nằm ở `apps/<id>/tests/` (không có `__init__.py`: loader
   import `service/` bằng file-location spec dưới tên `superin_apps.<id>.service`, nên
   một package `apps.<id>.service` song song sẽ thành module thứ hai của cùng một file —
   `@tool` đăng ký hai lần). Test **được** import platform để dựng app thật; luật
   không-tham-chiếu-chéo vẫn bị lint. Fixture chung (`clean_db`, ...) tới từ conftest
   ở root, re-export từ `server/tests/conftest.py`.
3. Tạo `apps/<id>/ui/` — một module Gradle Android library dùng convention plugin
   `superin.plugin-ui` (định nghĩa ở `build-logic/`, xem mục cấu trúc bên dưới), thay vì
   tự khai báo `com.android.library` + các plugin Kotlin + dependency chung tay. Toàn bộ
   `build.gradle.kts` chỉ cần:
   ```kotlin
   plugins {
       id("superin.plugin-ui")
   }

   android {
       namespace = "com.superin.apps.<id>"
   }
   ```
   `superin.plugin-ui` đã bao gồm `:platform-sdk` (dependency chung duy nhất một plugin
   được phép có) cùng Compose, serialization, và test deps chuẩn. Đây không phải tuỳ
   chọn: luật cô lập (`tools/lint/check_isolation.py`) fail bất kỳ `ui/build.gradle.kts`
   nào tự khai `project(":...")`, đúng vì lý do dependency chung phải nằm trong convention
   plugin chứ không rải trong từng plugin.

   Source Kotlin của `ui/` để **phẳng** — `src/main/kotlin/*.kt` (một thư mục `generated/`
   con cho DTO codegen), không mirror theo package — dù `package com.superin.apps.<id>`
   vẫn khai báo bình thường ở đầu mỗi file. Giữ theo layout này để nhất quán với plugin
   Todo hiện có.

   Chuỗi user đọc để trong `src/main/res/values/strings.xml` (English) và
   `values-vi/strings.xml`, tên bắt đầu bằng `<id>_` — `resourcePrefix` của convention
   plugin bắt buộc thế, và Android lint fail build nếu thiếu bản dịch. Trong đó phải có
   `<id>_store_description`: một câu cho row ở Store.

   Implement `AppEntry` (từ `:platform-sdk`) — `appId`, `descriptionRes`
   (`R.string.<id>_store_description`), và `@Composable Content` — rồi đăng ký nó qua
   `ServiceLoader`: tạo file
   `src/main/resources/META-INF/services/com.superin.platform.sdk.AppEntry` chứa tên
   đầy đủ (fully-qualified) của class implement đó, ví dụ:
   ```
   com.superin.apps.<id>.<Id>AppEntry
   ```
   Module `ui/` chỉ được phụ thuộc `:platform-sdk`, không phụ thuộc module `ui` của
   app con khác.
4. Chạy `uv run python tools/codegen/generate.py` nếu có model mới cần DTO Kotlin phía
   Android.
5. Xong. Backend tự quét `apps/*/app.toml` khi khởi động — không cần sửa gì trong
   `server/`. `settings.gradle.kts` tự `include()` module `ui` mới thành
   `:apps-<id>-ui`, và `app/build.gradle.kts` tự thêm dependency `implementation` vào
   nó — không cần sửa gì trong `app/` hay `platform/`.

Kiểm tra không phá luật cô lập: `uv run python tools/lint/check_isolation.py`.

## Cấu trúc thư mục (tóm tắt)

```
server/                  FastAPI app: main.py (create_app), loader (quét apps/*), store,
                          sdk/ (context, manifest, tools — API công khai cho plugin dùng)
apps/<id>/                từng plugin: app.toml + service/ (Python) + ui/ (Android module)
platform/android/sdk/    Kotlin platform SDK: AppEntry, AppRegistry, PlatformHttp,
                          DeviceIdStore, ErrorMessages
app/                      Android shell: tab Chat/Store/Apps, điều hướng vào từng plugin
build-logic/              included build: convention plugin `superin.plugin-ui` dùng chung
                          bởi mọi module `apps/<id>/ui` (xem mục "Thêm một app con" ở trên)
tools/codegen/            sinh Kotlin DTO từ OpenAPI spec
tools/lint/               luật cô lập plugin (Python + Kotlin)
docs/superpowers/specs/   spec gốc của toàn bộ superapp
```
