# Superin — Thiết kế nền tảng superapp

**Ngày:** 2026-09-02
**Trạng thái:** Đã duyệt qua brainstorming, chờ implementation plan cho sub-project 1

## 1. Tổng quan

Superin là mobile superapp: màn hình chính là **chat với AI agent**. Các **app con** (mini-app) được phân phối qua **store in-app**; khi user ấn Install, app con xuất hiện trong danh sách "Apps đã tải" (dùng qua UI trực tiếp) và **tools** của nó được nạp vào AI agent (dùng qua chat).

### Quyết định nền tảng

| Hạng mục | Quyết định |
|---|---|
| Client | Android native, Kotlin + Jetpack Compose |
| Backend | Python + FastAPI; agent loop và tool execution chạy ở backend |
| Agent framework | Pydantic AI (đa provider; một agent chính, có đường nâng cấp subagent) |
| LLM | **Một model giá rẻ duy nhất cho mọi user** — không có chọn model |
| Contract | Pydantic models là source of truth → codegen Kotlin DTO, CI gate chống lệch |
| Database | MongoDB (ODM: Beanie — document model là Pydantic model) |
| Repo | Monorepo: `app/` (Android) + `server/` (FastAPI) + `apps/*` (plugin) |
| App con | Chỉ team tự phát triển; plugin cô lập 1 folder/app, platform tự quét |
| Install | Bật/tắt entitlement per-user — toàn bộ code app con đã có sẵn trong APK/server |
| Auth | Google Sign-In (Credential Manager) → JWT access + refresh token |
| Subscription | Google Play Billing; **premium = quota chat cao hơn + app con premium**, không có gì khác |
| App con v1 | Todo, Notes, Expense |

### Luồng chính

User gõ "trưa nay ăn phở 50k":

```
App Android                    Backend FastAPI                  LLM Provider
    │  POST /chat (message) ──────►│                                │
    │                              │ gom tools từ các app con       │
    │                              │ user đã install ──────────────►│
    │                              │◄── tool_use: expense.log ──────│
    │                              │ chạy tool trong apps/expense/  │
    │                              │ ghi DB, trả kết quả ──────────►│
    │◄──── stream text + card ─────│◄── "Đã ghi 50k ăn uống 🍜" ────│
```

## 2. Monorepo & deploy

```
superin/
├── app/            # Module Android shell → build APK/AAB
├── server/         # FastAPI core → build 1 Docker image duy nhất
├── platform/       # SDK chung: plugin API, chat protocol, client HTTP
├── tools/codegen/  # Script sinh Kotlin DTO từ OpenAPI
├── docs/
└── apps/           # ← PLUGIN: mỗi app con một folder
    ├── todo/
    ├── notes/
    └── expense/
```

- Monorepo ≠ mono-deploy: build ra **hai artifact độc lập** — `server` gom toàn bộ `apps/*/service` thành một Docker image; `app` gom toàn bộ `apps/*/ui` thành một AAB.
- Thêm app con = thêm folder → redeploy backend + phát hành bản app mới. CI build cả hai từ cùng một commit.
- Một service backend duy nhất; chỉ tách khi có nhu cầu thực tế (YAGNI).

## 3. Kiến trúc plugin — anatomy một app con

```
apps/todo/
├── app.toml                  # manifest: id, tên, icon, cờ premium (KHÔNG có mô tả —
│                             #  mô tả là prose, nằm ở string resource của ui/)
├── service/                  # Python package (backend quét lúc startup)
│   ├── __init__.py           # export `router`, `TOOLS`, `DOCUMENTS` — cả ba tuỳ chọn,
│   │                         #  và là TOÀN BỘ bề mặt backend loader đọc (getattr)
│   ├── models.py             # Pydantic/Beanie models — SOURCE OF TRUTH
│   ├── tools.py              # tools cho AI: typed function + docstring
│   └── api.py                # FastAPI router cho UI trực tiếp
├── tests/                    # test backend của app con — KHÔNG nằm ở server/tests
│                             # (không có __init__.py: loader import service/ bằng
│                             #  file-location spec dưới tên superin_apps.<id>.service)
└── ui/                       # Gradle module Kotlin (app quét lúc build)
    ├── build.gradle.kts
    └── src/.../TodoAppEntry.kt # entry point đăng ký màn hình Compose (ServiceLoader)
    └── src/.../TodoScreen.kt # `<Id>Route` (tích hợp) + `<Id>Screen` thuần (§5) + preview
    └── src/.../generated/    # Kotlin DTO sinh tự động — CẤM SỬA TAY
    └── src/main/res/values*/ # string resources của plugin, prefix `<id>_`
                              #  (gồm `<id>_store_description` cho row ở Store)
```

### Phía backend (quét lúc startup)

- Server scan `apps/*/app.toml`, import `service/` từng app; thu về: tool list (schema sinh từ type hints), REST router (mount tại `/apps/{app_id}/...`). Check "đã install + còn entitlement" gắn vào router **lúc mount** (`include_router(dependencies=...)`), không phải từng route: route quên khai dependency vẫn bị gate, và `server.sdk` không export gate đó nên plugin không có gì để dùng sai.
- Tool và API nhận `AppContext` do platform bơm qua FastAPI dependency (`server/sdk/context.py`) — hiện tại chỉ chứa `user_id` (từ `X-Device-Id`, xem nợ bảo mật ở mục 5). App con không tự mở kết nối, không đọc config toàn cục, nhưng **tự chịu trách nhiệm filter theo `user_id` ở từng query** — platform chưa bơm một DB handle đã pre-scope. Xem mục 6 và "Carried into sub-project 2" bên dưới: đây là một khoảng hở thật, không phải chi tiết cài đặt.
- Mỗi app con dùng collection MongoDB prefix theo app id (`todo.tasks`, `expense.entries`), luôn có `user_id`. **Gate ở loader, không phải convention:** `Document` thiếu `user_id` hay `Settings.name` không mang prefix `<id>.`, entry `TOOLS` không có `@tool`, hay `app.toml` có key lạ (`extra="forbid"`) → server từ chối boot.
- Test backend của app con nằm trong `apps/<id>/tests/`, cùng chỗ với code của nó. Ngược lại, `server/tests` không được phụ thuộc app con nào: nó chạy hoàn toàn trên `server/tests/fixtures/apps` và phải xanh khi xoá sạch `apps/` (đã kiểm: 254 pass với `apps/` rỗng). Test của app con **được** import platform (nó dựng app thật để test), nhưng luật không-tham-chiếu-chéo vẫn áp dụng — `check_isolation.py` quét `apps/*/tests` với `service=False`.

### Phía Android (quét lúc build)

- `settings.gradle.kts` tự include mọi `apps/*/ui`.
- Mỗi module ui expose `AppEntry` (`appId`, `@StringRes descriptionRes`, và `@Composable Content(platform, params)`; không nhận `NavGraphBuilder`) qua ServiceLoader; shell tự namespace route thành `apps/<appId>` và đăng ký composable đó — plugin không có cách nào tự khai route nên không thể đụng route của shell. `AppRegistry.load()` throw khi có `appId` trùng hoặc rỗng.
- UI app con gọi REST qua client platform cấp (đã gắn auth token).

### Codegen

`models.py` → OpenAPI → script sinh Kotlin data class (`kotlinx.serialization`) vào `ui/.../generated/`. CI chạy lại codegen + `git diff --exit-code` — lệch là fail PR. Mọi API path của app con và platform đều prefix `/v1` (`/v1/...`) — ngoại lệ duy nhất là `/health`, endpoint liveness/readiness ở gốc domain theo đúng quy ước (không phải một phần của "API" được version), như plan Task 1 đã cài đặt.

### Luật cô lập (enforce bằng lint/CI)

1. App con không import app con khác.
2. App con chỉ import SDK public của `platform/`, không import nội bộ platform.
3. Xóa folder một app con → toàn hệ thống vẫn build và chạy bình thường.

## 4. Chat agent

### Agent loop (backend)

1. App gửi `POST /v1/chat` (message + conversation_id), nhận stream qua **SSE**.
2. Backend nạp: lịch sử hội thoại + system prompt + **tools của riêng các app con user đã install**.
3. Gọi LLM qua Pydantic AI. Text → stream xuống app; `tool_use` → dispatch đến hàm Python của app con, append kết quả, gọi tiếp. Tối đa ~10 vòng/lượt.
4. Lưu toàn bộ lượt (message, tool calls, kết quả) vào DB — lịch sử là server-side.

### Kiến trúc agent

- **Một agent chính load hết tool** (v1: 3 app × 4-6 tool ≈ 12-18 tool — trong ngưỡng thoải mái của model, và use case xuyên app "ghi 50k, nhắc mua sữa" chạy trong một lượt).
- Tool namespace theo app (`todo.add`, `expense.log`), registry gom theo app.
- **Đã va phải khi build 2c: tên tool không được chứa dấu chấm trên wire.** Provider giới hạn
  tên function (OpenAI: `^[a-zA-Z0-9_-]{1,64}$`), nên `todo.add` trở thành `todo__add`
  (`server/agent/registry.py`'s `wire_name`) và một dict map ngược lại — không split string,
  vì cả app id lẫn tên tool đều có thể chứa `_` nên split là nhập nhằng. `wire_name` **không
  injective** (một tool đặt tên đúng là `todo__add` va với `todo.add`), nên `build_toolset`
  raise ngay lúc khởi động thay vì để `by_wire` âm thầm che một trong hai. Namespace dùng dấu
  chấm vẫn giữ nguyên vì nó là tên người đọc — chỉ wire là khác.
- **Cũng đã va phải: kết quả tool phải bị cap.** Một tool `list` không giới hạn vừa tốn tiền
  vừa có thể làm nổ context window — và plugin author là người quyết định trả bao nhiêu, nên
  đây phải là luật của platform chứ không phải kỷ luật của plugin. `SUPERIN_TOOL_MAX_RESULT_CHARS`
  (mặc định 8000) cắt trong `dispatch`, và kết quả bị cắt được đánh dấu để model biết nó chưa
  thấy hết.
- **Ngưỡng nâng cấp lên subagent-per-app**: khi vượt ~50 tool, hoặc app con cần system prompt/model riêng, hoặc chất lượng chọn tool giảm đo được. Khi đó agent chính thấy mỗi app là một tool (`use_todo(...)`) và delegate — Pydantic AI hỗ trợ native, không sửa app con.
- Provider cấu hình qua config server; đổi provider không đụng code app con.

### Card trong chat

Tool trả về, ngoài data cho LLM, một `display` tùy chọn — card do platform định nghĩa (`app_id`, `title`, `subtitle`, `params`). App render card trong luồng chat; bấm card → mở UI app con tương ứng. `params` là key của riêng plugin, platform chuyển nguyên xi vào `AppEntry.Content(platform, params)` (một token Base64url trên route, xem `AppRegistry.encodeParams`), nên card mở đúng item — Notes mở đúng note, Expense mở đúng khoản chi — chứ không chỉ mở app.

### Lỗi & quota

- Tool ném exception → platform bắt, trả LLM thông báo lỗi có cấu trúc để nó tự xử lý — không sập lượt chat.
- Middleware check quota trước khi vào agent loop; hết quota → lỗi có cấu trúc để app hiện paywall.
- Mất mạng giữa chừng → app hiện retry; backend không ghi lượt dở dang.

## 4b. i18n (build ở sub-project 2b)

**Trạng thái hiện tại, nói thẳng:** backend đã i18n-ready một cách tình cờ nhờ thiết kế tốt — lỗi trả về **machine code chứ không phải prose**. Nhưng đó chỉ là một nửa: `toUserMessage()` phía Android **không hề đọc body lỗi**, nó branch thuần theo HTTP status, nên code backend trả ra bị ném đi hoàn toàn (`403` → "Ứng dụng chưa được cài đặt." và không gì khác). Android còn lại thì hardcode tiếng Việt trong Compose (`"Thêm"`, `"Xóa"`, `"Chưa có app nào — vào Store để install"`).

**Sub-project 2a làm phần cấu trúc, 2b làm phần ngôn ngữ.** 2a chuẩn hoá envelope thành `{"error": {"code", "params", "request_id"}}` cho *mọi* đường lỗi kể cả 404 route không khớp, chuyển hết chỗ raise sang `AppError`, và cho client parse `code` rồi branch theo nó. Sau 2a, `toUserMessage()` vẫn trả `String` tiếng Việt cứng nhưng đã có dạng `when (error.code)` — 2b chỉ còn việc thay chuỗi bằng resource. Tách vậy vì làm ngược lại (i18n trước) thì phải sửa mọi call site hai lần.

### Luật

1. **Backend không bao giờ trả prose cho user.** Envelope duy nhất, không ngoại lệ: `{"error": {"code": "quota_exceeded", "params": {"limit": 50}, "request_id": "…"}}`. `code` là token máy đọc, `params` là giá trị có cấu trúc, `request_id` để nối một báo lỗi của user với log. Client render ra chữ. Ngoại lệ duy nhất là nội dung không thể liệt kê trước, ví dụ chính văn bản LLM sinh ra.
   *Vi phạm đã tồn tại và đã sửa (2d):* `app.toml` từng có field `description`, `AppManifest` đọc nó và `StoreAppOut` trả nó về client, nên Store hiện mô tả tiếng Việt của Todo cho mọi user ở mọi locale. Luật này ra ở 2a còn `app.toml` ra ở sub-project 1, nên không có gate nào bắt được. Nay mô tả là `<app_id>_store_description` trong `res/values*` của chính plugin, đọc qua `AppEntry.descriptionRes`, và client join catalog của backend với `AppRegistry` theo `appId`. **`name` được miễn có chủ ý:** đó là tên sản phẩm ("Todo", "Notes"), không phải prose — app store không dịch tên. Đừng "làm cho trọn" bằng cách chuyển nó đi.
   Envelope được khai báo **một lần** bằng Pydantic model trong `server/errors.py` và có mặt trong OpenAPI. Phía Kotlin là ngoại lệ duy nhất của luật codegen: `params` là map JSON không đồng nhất, openapi-generator sinh ra `Map<String, kotlin.Any>` vốn không có serializer của kotlinx, nên `ApiError.kt` viết tay với `Map<String, JsonElement>` — và có một test pin tên field hai bên vào nhau để không lệch. Gate: một test khẳng định mọi `code` là token `[a-z0-9_]+`, không phải câu chữ. Từ vựng mã của platform là `PLATFORM_ERROR_CODES` (`server/errors.py`); `test_error_codes.py` pin nó bằng đúng tập arm trong `ErrorMessages.kt` phía Kotlin, nên thêm mã một bên mà quên bên kia là fail suite. Mã của plugin **không** nằm trong đó: nó bắt đầu bằng `<app_id>_` và plugin ship string cùng tên trong `values/` của nó — `check_isolation.py` gate cả hai, SDK không bao giờ biết mã plugin.
2. **`toUserMessage()` phải thôi trả `String`.** Nó đang trả tiếng Việt cứng từ trong SDK. Chuyển sang trả **string resource id** (`@StringRes Int`) hoặc một sealed `UserError` để UI tự resolve theo resources. Việc này **thay thế quyết định R47 của sub-project 1** — lúc đó đặt prose tiếng Việt vào SDK là đúng trong phạm vi một ngôn ngữ, nhưng sai khi có i18n. (2a đã đổi nó sang branch theo `error.code`; phần còn lại của rule này là việc của 2b.)
3. **`values/` mặc định là English, `values-vi/` cho tiếng Việt.** Lý do: Android fallback về `values/` cho mọi locale không khớp, nên bản mặc định phải là thứ dễ hiểu rộng nhất — một user Nhật nhận tiếng Việt thì tệ hơn nhận tiếng Anh. **Chốt 2026-09-06: target là thị trường nước ngoài, nên `values/` là English và không đảo.** (Bản trước của mục này ghi quyết định là *có thể đảo* nếu app chỉ nhắm thị trường Việt Nam — quyết định thị trường đã đóng nhánh đó.) Kèm theo: agent trả lời bằng đúng ngôn ngữ user gõ (`agent_system_prompt`), và text hướng tới model — tên/description của tool, system prompt — viết bằng English literal, vì nó đi cùng JSON schema tiếng Anh; text hướng tới user thì luôn là resource.
4. **Mỗi plugin tự ship string resources của nó** (`apps/*/ui/src/main/res/values*/strings.xml`).
   Rủi ro thật: **trùng tên resource giữa các plugin.** AGP merge resource của library module, và trùng tên thì một bên âm thầm thắng — cùng loại lỗi âm thầm với chuyện `META-INF/services`. Cơ chế có sẵn: **`resourcePrefix`** của AGP cho library module, set trong convention plugin `superin.plugin-ui` theo từng app id (`todo_`).
   *Không cần viết thêm gate:* `ResourcePrefixDetector` khai báo issue `ResourceName` ở severity **`FATAL`**, nên chỉ cần set `resourcePrefix` và chạy lint là vi phạm fail build. Bản trước của mục này yêu cầu thêm một rule vào `check_isolation.py` — **thừa**, đã bỏ. Tương tự, `TranslationDetector` (`MissingTranslation`) cũng đã `FATAL`, nên "thêm string vào `values/` mà quên `values-vi/`" cũng được gate miễn phí.
5. **Đổi ngôn ngữ dùng cơ chế của platform, không tự xây.** Android 13+ có **per-app language preferences** (`locales_config.xml` + `AppCompatDelegate.setApplicationLocales`); minSdk 26 nên cần backport qua AndroidX `appcompat`. Không viết locale store riêng.
6. **Locale phía backend** chỉ cần cho email (verify/reset ở sub-project 3) và push (sub-project 6): client gửi `Accept-Language`, backend lưu locale ưu tiên trên user document.
7. **Gate:** `tools/lint/check_composable_strings.py` — fail build khi một string literal được truyền thẳng vào `Text(`. Đây là **rule i18n duy nhất phải tự viết check**; rule 4 đã được AGP lint gate sẵn ở mức `FATAL`.
   *Sửa so với bản trước của mục này:* ban đầu tài liệu ghi "bật Android lint `HardcodedText` ở mức error". **Không dùng được:** `HardcodedValuesDetector` khai báo `HardcodedText` ở severity `WARNING` và nó chỉ soi `android:text` trong **layout XML**, mà app này không có layout nào — toàn bộ chuỗi là Kotlin literal trong `@Composable`, và không có linter Kotlin/Compose chuẩn nào có rule tương đương. Bật nó lên error sẽ cho một build xanh và không bảo vệ gì, tệ hơn là không có gate vì nó trông giống một gate; nên **không cấu hình `HardcodedText` nữa** — cấu hình một check không bao giờ chạy được chỉ là nhiễu.
   *Tiêu chí quyết định có viết gate hay không:* một gate cơ học đáng tồn tại khi vi phạm **vừa vô hình vừa đắt**. Chuỗi cứng thì đắt vừa phải và không hẳn vô hình (người đầu tiên đổi ngôn ngữ sẽ thấy) — lý do vẫn gate là `Text("Thêm")` là regression dễ xảy ra nhất trong một codebase Compose viết phần lớn bằng agent, còn rule trong tài liệu chỉ được tuân thủ theo xác suất. Đổi lại, check này cố ý chỉ là regex ~15 dòng, không dùng lexer như `check_isolation.py`: ở đó false negative là một vi phạm kiến trúc không ai biết, ở đây false negative là một chuỗi chưa dịch và false positive là phải sửa lại một comment.
8. **Rule nào không cần gate thì ghi vào `AGENTS.md`** ở gốc repo (`CLAUDE.md` trỏ sang cùng file). Repo hiện chưa có file rule nào được track — `.claude/` đang untracked — nên các luật thường trực (version pin, catalog, luật cô lập, `ctx.repo`, không sửa `generated/`, envelope lỗi, conventional commits) không có chỗ nào để một contributor hay một agent mới đọc.

## 5. Auth, subscription, store & entitlement

### Auth

> **Phạm vi MVP (sub-project 3) — quyết định 2026-09-03: chỉ Google Sign-In.**
> Username/password bị hoãn khỏi MVP. Hệ quả: **không cần email provider**
> (verify/reset/thông báo), và các edge case chỉ sinh ra từ việc có *hai*
> đường đăng nhập biến mất khỏi MVP — **Ca A, Ca B, Ca D, Ca G không áp dụng**
> (xem chú thích tại từng ca). Phần còn lại của SP3-MVP: verify Google ID
> token → cấp JWT (access ngắn + refresh rotate có reuse detection, **Ca E**)
> → thay `X-Device-Id` trong `get_app_context` bằng identity từ JWT → claim
> dữ liệu device lần đầu sign-in (**Ca F**) → xử lý Google đổi email (**Ca C**,
> đã đơn giản vì chỉ một provider) → entitlement + quota (mục dưới, dùng lại
> atomic quota của SP2) → subscription model với Play verification **stub sau
> một seam** (chưa gọi Google Play Developer API thật). Thiết kế
> username/password bên dưới giữ nguyên làm nguồn cho lần thêm sau MVP.

**Hai đường đăng nhập, chung một account model (mục tiêu sau MVP):** Google Sign-In và username/password. Cả hai phải hoạt động trên cùng một `users` document — đây là chỗ sinh ra toàn bộ edge case bên dưới, và là phần dễ làm sai nhất khi thêm đường password.

- Google Sign-In (Credential Manager) → `POST /v1/auth/google` với ID token → backend **verify signature với Google JWKS**, check `aud` (client id của mình), `iss`, `exp`, và claim `email_verified`. Dùng thư viện `google-auth`. **Không bao giờ tin email do client gửi lên.**
- Password → `POST /v1/auth/register` + `POST /v1/auth/login`. Hash bằng **argon2id** (`argon2-cffi`) theo khuyến nghị OWASP hiện hành.
- Cả hai đường cùng trả JWT access (ngắn, ~15 phút) + refresh token. App lưu trong EncryptedSharedPreferences; platform client tự gắn và tự refresh. **App con không đụng auth.**

#### Account model

`users`: `email_normalized` (unique), `email_original`, `email_verified: bool`, `password_hash: str | None`, `google_sub: str | None` (unique, sparse), timestamps.

Hai điểm quyết định mọi thứ:

1. **`google_sub` là identity Google có thẩm quyền, không phải email.** Email trên Google có thể đổi; `sub` thì không. Email chỉ dùng làm **khoá liên kết**, không dùng làm khoá đăng nhập.
2. **Chỉ một email đã verify mới được liên kết tự động.** Đây là luật gốc chống pre-account-takeover.

Chuẩn hoá email: lowercase. **Không** strip `+tag` — đó là hành vi riêng của Gmail, strip sẽ gộp sai hai account khác nhau ở provider khác. Lưu cả bản chuẩn hoá (unique index) và bản gốc (để hiển thị/gửi mail).

#### Edge case liên kết account — bắt buộc có test cho từng ca

**Ca A — [POST-MVP, không có đường password trong MVP] đã đăng ký password trước, sau đó sign-in Google cùng email.**
Đây là ca nguy hiểm nhất, gọi là *pre-account-takeover*: kẻ tấn công đăng ký `victim@gmail.com` bằng password (email chưa verify) rồi chờ; khi chủ thật sign-in Google, nếu auto-link thì kẻ tấn công vẫn biết password và vào được account của chủ thật.

- `email_verified == true` → liên kết an toàn: set `google_sub`, giữ nguyên `password_hash`. User giờ có hai đường vào.
- `email_verified == false` → **không được liên kết trơn**. Google đã chứng minh quyền sở hữu email; account password thì chưa chứng minh gì. Xử lý: liên kết, đánh dấu `email_verified = true`, **xoá `password_hash`**, gửi email thông báo kèm link đặt lại password. Chủ thật lấy lại đường password qua reset; password mà kẻ tấn công biết trở thành vô dụng.

**Ca B — [POST-MVP, không có đường password trong MVP] đã có account Google trước, sau đó đăng ký username/password cùng email.**
Hai cách xử lý sai đều phải tránh:
- Âm thầm gắn password vào account Google → ai biết email cũng đặt được password và chiếm account.
- Trả lỗi "email này đang dùng Google" → lộ sự tồn tại của account (**user enumeration**).

Xử lý: trả về response **không phân biệt được** với đăng ký thành công, không tạo account mới, không đặt password, và gửi email cho địa chỉ đó: "có người vừa thử đăng ký bằng email này; account của bạn đang dùng Google Sign-In — hãy đăng nhập bằng Google, hoặc đặt password tại link này". Muốn thêm password thì phải sign-in Google trước rồi đặt trong settings (tức là đã chứng minh quyền kiểm soát).

**Ca C — email trên Google đổi.**
Vì khoá là `google_sub`, đổi email không làm mất đăng nhập. Nếu email mới đã thuộc một account khác: **không bao giờ tự merge hai account đang tồn tại**. Giữ riêng, cập nhật email của account Google nếu không xung đột, và nếu xung đột thì giữ email cũ + báo user. Merge tường minh nằm ngoài phạm vi sub-project 3 — nhưng không được crash hay ghi đè.

**Ca D — [POST-MVP, MVP chỉ có Google nên không có credential thứ hai để unlink] unlink credential.**
**Không bao giờ cho xoá credential cuối cùng.** Chỉ có Google thì phải đặt password trước khi unlink Google; chỉ có password thì phải link Google trước khi xoá password. Thiếu luật này user tự khoá mình ra ngoài account.

**Ca E — refresh token.**
Rotate mỗi lần dùng, lưu **hash** server-side để revoke được. Có **reuse detection**: nếu một refresh token đã dùng lại lần nữa thì coi như bị đánh cắp và revoke cả family của nó.

**Ca F — migrate dữ liệu `X-Device-Id` của sub-project 1.**
Lần sign-in đầu tiên trên một device, claim dữ liệu hiện có của device đó về user vừa đăng nhập — **chỉ một lần, và chỉ khi device đó chưa bị claim**. Sau sub-project 3, `X-Device-Id` không còn được dùng để xác định identity trong bất kỳ đường nào.

**Ca G — [POST-MVP đối với login password; MVP vẫn rate-limit endpoint /auth/google và /auth/refresh theo IP] brute force.** Rate limit login theo email **và** theo IP, có backoff; dùng rate limiter Mongo làm ở sub-project 2.

#### Hệ quả hạ tầng mới — [POST-MVP: chỉ phát sinh khi thêm username/password]

Chọn username/password kéo theo **cần một email provider** (SMTP hoặc SendGrid/Resend) cho: verify email, reset password, và thông báo ở ca A/ca B. Đây là thành phần hạ tầng mới phải cấu hình và deploy — không tránh được nếu muốn hai đường đăng nhập đúng chuẩn, vì cả ca A và ca B đều dựa vào việc gửi được mail cho chủ thật.

### Subscription

- Play Billing → app gửi purchase token → backend verify với Google Play Developer API rồi mới ghi nhận. **Không tin client tự khai.**
- Gia hạn/hủy/refund qua RTDN (Pub/Sub) → backend tự cập nhật.
- Trạng thái sub quy đổi thành **entitlements** (`ai_quota_tier`, `premium_apps`) — mọi nơi khác chỉ hỏi entitlement.

### Entitlement — chuẩn production, chống vượt quyền

1. **Mọi check ở server.** Cờ premium phía client chỉ để vẽ UI; backend check lại ở mọi endpoint qua FastAPI dependency bắt buộc.
2. **Entitlement đọc từ DB tại thời điểm request** — không nhét vào JWT claims (tránh lỗ hổng: hủy sub nhưng token còn sống vẫn vượt quyền).
3. **Quota đếm atomic**: `find_one_and_update` với điều kiện `{used: {$lt: limit}}` trong một lệnh — chặn race song song lách quota.
4. **Test bắt buộc cho kịch bản vượt quyền**: sub hết hạn + token còn sống; gọi thẳng API app premium chưa install; spam request song song lúc chạm trần quota.

#### Security debt from sub-project 1

`server/sdk/context.py`'s `get_app_context` identifies the caller solely from the client-supplied `X-Device-Id` header — no proof of possession, so any caller can spoof any device id and act as that user. This is a deliberate placeholder for sub-project 1 (plugin skeleton), not authentication. Sub-project 3 (Auth, section above) **must** replace this with the real Google Sign-In + JWT flow before any deployment; `X-Device-Id` must not survive past that point as a way to establish identity.

### Store

- Catalog = danh sách plugin backend đã quét + metadata `app.toml` (`id`, `name`, `icon`, `premium` — **không có mô tả**, xem mục 4b rule 1: client tự resolve mô tả từ string resource của plugin theo `appId`). Thêm app con → deploy → tự lên store.
- Một app backend có mà **APK này không bundle** (backend deploy plugin trước khi user update) không install được: install sẽ cấp entitlement cho code user không có. Store hiện nó kèm "update app" thay vì ẩn, và tab Apps không cho tap — không bao giờ navigate tới route mà `MainActivity` chưa đăng ký (`routeForApp`).
- **Install** = thêm document `user_apps{user_id, app_id}` → app hiện trong "Apps đã tải", tool nạp vào agent từ lượt chat sau. Uninstall = xóa document (data user trong app con giữ lại).
- App premium: Install check entitlement; chưa đủ quyền → dẫn sang màn hình mua.

### Quota

- Free: N tin nhắn AI/tháng. Premium: nhiều hơn. **Cùng một model** — khác biệt duy nhất là số lượng (+ quyền install app premium).

## 6. Data layer

- **MongoDB**, ODM **Beanie** (async, trên Pydantic — document model đồng thời là nguồn codegen).
- Collections platform: `users`, `subscriptions`, `entitlements`, `user_apps`, `conversations`, `messages` (kèm tool calls), `usage_counters`.
- Collections app con: prefix theo app id, luôn scope theo `user_id`. Platform bơm `AppContext.repo(Model)` (`server/sdk/context.py`'s `ScopedRepo`) — một handle mà `find`/`find_one`/`get`/`insert`/`count` đều tự gắn `user_id == ctx.user_id`, nên app con không còn tự lặp lại điều kiện filter ở từng query. `tools/lint/check_isolation.py` bổ sung một luật AST: bất kỳ `<TênClassViếtHoa>.find()/.find_one()/.find_all()/.get()` gọi thẳng trong `apps/*/service` (thay vì qua `ctx.repo(...)`) đều fail CI — quên filter không còn là lỗi âm thầm mà là build đỏ. `apps/todo/service` đã migrate hoàn toàn sang `ctx.repo(TodoTask)`.
- Transaction đa document cần replica set → dùng Atlas (local: replica set 1 node trong docker-compose).
- Android v1 server-driven, không xây offline sync; Room cache để sau nếu UX đòi.

## 7. Testing

- **Backend (pytest):** agent loop với **fake LLM** (kịch bản tool_use dựng sẵn — không tốn tiền, không flaky); dispatch tool; isolation giữa app con; bộ test vượt quyền (mục 5).
- **CI gates:** codegen drift check; lint luật cô lập plugin.
- **Android:** unit test registry/plugin scan; Compose UI smoke test.

## 8. Móng cho agent memory (chưa build ở v1)

- Hội thoại + tool calls đã lưu có cấu trúc — nguyên liệu memory.
- Agent loop chừa interface `MemoryProvider` (v1: no-op).
- Sub-project 5 cắm mem0 hoặc MongoDB Atlas Vector Search vào interface này, không đụng agent loop.

## 9. Proactive agent & notifications (định hướng, build ở sub-project 6)

Agent không chỉ reactive — nó chủ động quét và ping user:

- **Trigger từ plugin:** contract plugin thêm export optional `TRIGGERS` — app con khai báo điều kiện đáng chú ý (vd `todo`: task đến hạn trong 24h; `expense`: chi tiêu tháng vượt ngưỡng). Trigger là hàm Python thuần trả về sự kiện, chạy trong context user như tool.
- **Scheduler backend:** job định kỳ quét trigger của các app user đã install; có sự kiện → cho agent compose thông báo ngắn (dùng chính agent loop + tool hiện có) → đẩy **FCM push**.
- **Push theo giờ (không theo điều kiện):** `AppContext.schedule` — plugin tự đặt `at`/`repeat`, dispatcher bắn thẳng data push đã templated, không qua agent compose (spec 2026-09-23).
- **Client:** app Android đăng ký FCM token qua `POST /v1/notifications/token`; tap noti → deep-link vào chat hoặc app con.
- User bật/tắt proactive per app con. Quota noti riêng, tách khỏi quota chat.
- Kiến trúc plugin không đổi — chỉ thêm export optional, app con cũ không khai `TRIGGERS` vẫn chạy nguyên.

## 10. Phân rã sub-project & thứ tự build

Mỗi sub-project có spec/plan + vòng implement riêng:

1. **Platform core + plugin skeleton + Todo** — ✅ **XONG.** Monorepo, FastAPI khung, Android shell khung, quét plugin 2 phía, codegen + CI gate, app Todo chạy xuyên suốt. *Chưa có AI, chưa có auth thật.* Đã chứng minh end-to-end: install Todo từ store, mở UI, CRUD hoạt động; xoá `apps/todo` khỏi đĩa thì backend vẫn boot với store rỗng. Quyết định & lý lẽ: `docs/superpowers/decisions/2026-09-02-sub-project-1-rulings.md`.
2. **Prod hardening + i18n + chat agent** — ✅ **XONG** (cả ba plan). Đã chứng minh end-to-end: một lượt chat thật gọi tool của Todo, ghi vào collection của Todo, và đọc lại được qua REST endpoint của Todo (`apps/todo/tests/test_todo_chat.py`) — không cần wiring nào ngoài `@tool`. Chạy làm **ba plan tuần tự**, mỗi plan ra software chạy được:
   - ✅ **2a. Prod hardening** — structlog + request-id, global exception handler + error envelope thống nhất, `/health` tách liveness/readiness (readiness ping Mongo), pagination cursor-based, CORS config qua env (default deny), rate limit + AI quota trên Mongo, timeout cho DB op, `beanie.migrations`.
   - ✅ **2b. i18n + hardening phía Android** (mục 4b) — chuyển toàn bộ chuỗi UI sang string resources, `toUserMessage` trả string resource thay vì prose, `resourcePrefix` cho plugin, locale switching; **cộng ba món structural từ mục 11**: route namespacing (thu hẹp contract `AppEntry` để plugin không giữ `NavGraphBuilder` nữa — platform sở hữu toàn bộ route string), tab state (`saveState`/`restoreState` + in-flight guard), và release build (cleartext/base URL tách theo build type, R8 keep rule cho ServiceLoader). Ba món này đi cùng i18n vì chúng sửa đúng những file mà i18n cũng phải sửa — làm chuỗi trước rồi đổi contract sau là tự sửa hai lần.
   - **2c. Chat agent** — ✅ màn hình chat, agent loop, Pydantic AI, tool calling vào Todo, SSE streaming, card; kèm **validate tool-argument** (mục 11, đã discharge) và `MemoryProvider` no-op (mục 8).
   - ✅ **2d. English-first cho thị trường nước ngoài** (mục 4b) — sửa lại code đã ship, không thêm capability: agent trả lời bằng ngôn ngữ user gõ, tool description và system prompt sang English (text hướng tới model), mô tả plugin rời `app.toml` sang string resource của plugin qua `AppEntry.descriptionRes`, và `routeForApp` chặn tap/install vào app mà APK này không bundle. Sinh ra vì quyết định thị trường ngày 2026-09-06: 2b xây đúng *máy móc* i18n nhưng ba chỗ vẫn hardcode tiếng Việt, một trong đó là màn hình chat.

   **Thứ tự này có lý do kỹ thuật, không phải tuỳ ý:** không debug được một vòng lặp tool-calling của LLM khi chưa có logging, nên 2a phải trước 2c; và xây UI chat trước khi có i18n là tự tạo việc retrofit, nên 2b trước 2c.
3. **Auth + subscription** — 🔶 **một phần đã xong, ngoài thứ tự.** Đã có: Google Sign-In (verify ID token thật qua `google-auth`), JWT access token + refresh rotation với reuse detection, `X-Device-Id` đã bị thay hoàn toàn bằng Bearer token và có migrate device→user (`test_device_claim.py`), entitlement + quota đọc thật từ DB mỗi request. **Chưa có:** username/password (7 edge case liên kết account), Play Billing thật (`server/billing.py` chỉ có `StubPlayVerifier` sau một `Protocol`, gated bằng `billing_stub_enabled`), email provider cho verify/reset. Phần còn lại vẫn là một sub-project riêng — chỗ đã làm được làm vì 2a/2c cần một danh tính thật để gate, không phải vì scope đã đóng.
4. **Notes + Expense** — viết bằng đúng quy trình plugin; đồng thời là bài test độ cô lập (thêm app mà phải sửa platform = kiến trúc fail). 🔶 **Notes xong (2026-09-09); Expense vẫn mở** — Expense để dành cho sub-project 6, nơi một ngưỡng chi tiêu là trigger tự nhiên đầu tiên. Một plugin thứ hai đã đủ trả lời câu hỏi cô lập.

   **Kết quả bài thi cô lập.** Tính từ `7a9536e`, Notes là **28 file trong `apps/notes/`** và **đúng một file production ngoài nó**: `server/tests/test_plugin_conformance.py` (finding (a) dưới đây). Ba file ngoài còn lại đều là docs, tức ngoại lệ plan cho phép ở cuối: plan của chính sub-project, `README.md`, và spec này. Không có file nào trong `server/` (ngoài test), `platform/`, `app/`, `build-logic/` hay `settings.gradle.kts` bị sửa, và `apps/notes/ui/build.gradle.kts` không cần thêm một dependency nào — mọi thứ màn hình cần đã có sẵn qua convention `superin.plugin-ui` và platform SDK.

   Gỡ vật lý từng plugin (`mv`, không phải `git rm --cached`) rồi chạy lại:

   | Gỡ | Backend boot | `GET /v1/store/apps` | Tool đăng ký | `:app:assembleDebug` | `uv run pytest` | `check_isolation` |
   |---|---|---|---|---|---|---|
   | `apps/notes` | ✅ | `['todo']` | 3 tool của todo | ✅ | 363 passed, 1 skipped | ✅ |
   | `apps/todo` | ✅ | `['notes']` | 2 tool của notes | ✅ | 378 passed, 1 skipped | ✅ |
   | (cả hai có) | ✅ | `['notes','todo']` | 5 tool | ✅ | 415 passed, 1 skipped | ✅ |

   **Ba finding, đáng hơn cái plugin:**

   a. **`server/tests/test_plugin_conformance.py` phải sửa** — và đây là finding *tốt*: Notes là plugin premium đầu tiên được ship, mà suite conformance viết trước khi có cái nào, nên `test_the_gate_opens_once_installed` install bằng user không entitlement rồi assert 204. Sửa bằng cách đọc `manifest.premium` từ registry, không hardcode tên plugin. Nói cách khác: kiến trúc không fail, *bộ test của platform* thiếu một chiều mà chính plugin mới phơi ra.

   b. **`:app:assembleDebugAndroidTest` vỡ khi gỡ `apps/todo`** — `app/src/androidTest/.../store/RefreshGestureTest.kt` import `com.superin.apps.todo.{TodoApi, TodoRoute, TodoViewModel}` và `todo.R`, nên shell có **dependency compile-time vào một plugin cụ thể**, theo chiều ngược với luật cô lập (luật chỉ chặn plugin với ra ngoài). `:app:assembleDebug` vẫn xanh nên bài thi như plan viết sẽ không thấy; CI thì compile source set đó. Bất đối xứng: gỡ `apps/notes` không vỡ gì. Chưa sửa — nó có trước sub-project 4 và nằm ngoài ranh giới của nó.

   c. **Plugin không tự khai được icon.** README bước 3 bảo thêm một dòng vào `PLUGIN_ICONS` ở `tools/assets/fetch_design_assets.py` — ngoài `apps/<id>/`. Nên bước đó không thể làm mà vẫn giữ luật, và Notes ship với đúng cái `tools/new_app.py` copy sẵn: `superin_ic_extension.xml` của SDK, tức glyph "extension" chung — mọi plugin mới đều mang cùng một icon cho tới khi ai đó sửa một file ngoài ranh giới. Cùng họ với nó: SDK không có helper thời gian nào (Notes phải copy gần-nguyên `serverTimeMillis`/`relativeTimeOf` từ `:app`), không có glyph dùng chung, không có động từ dùng chung (Save/Cancel/Delete), và plugin không với được TopAppBar của shell nên khi không có lỗi trên màn hình thì pull-to-refresh là đường reload duy nhất — một gesture theo đường, không có tương đương một-ngón (WCAG 2.5.1 Level A), và Todo/Store/chat history đều y hệt. Tất cả là *tiện lợi thiếu*, không phải *khả năng thiếu*: không cái nào ép Notes phải với ra ngoài ranh giới.
5. **Agent memory** — cắm MemoryProvider thật.
6. **Proactive agent + notifications** — scheduler, plugin TRIGGERS, FCM push (mục 9).

## 11. Carried into sub-project 2

Nợ kỹ thuật/khoảng hở phát hiện ở review cuối sub-project 1, chủ đích để lại chưa xử lý. Đây là phần **bổ sung** cho phạm vi 2a/2b/2c ở mục 10 — mỗi món dưới đây phải được xếp vào một trong ba plan đó chứ không tự biến mất.

**Trạng thái sau khi 2c xong:** món tool-argument đã discharge (chi tiết dưới). Món datetime UTC đã discharge một phần — `server/sdk`'s `UtcMillis` annotate đúng ranh giới serialization và mọi DTO của chat/todo đã dùng, nhưng nó vẫn là một kiểu phải chọn dùng chứ chưa được enforce bằng lint. Món device id **chưa** discharge và không thuộc sub-project 2: đã reassign sang sub-project 6, nơi process thứ hai xuất hiện lần đầu.

- **Một kiểu datetime UTC dùng chung, có annotate, ở ranh giới serialization.** Bất biến
  `created_at` (luôn UTC) hiện phụ thuộc hai kỷ luật không được enforce: mọi plugin gọi
  `utc_now()` khi ghi, và mọi read path đi qua một `to_out()` gọi `as_utc()`. Chưa làm ngay
  vì đổi serializer của một DTO có thể đổi OpenAPI schema và do đó đổi luôn Kotlin sinh ra —
  cần một vòng thay đổi có chủ đích, không lồng vào review nhỏ lẻ.
- ~~**Validate tool-argument theo schema.**~~ ✅ **Đã xử lý ở 2c.** `server/agent/dispatch.py`
  gọi `tool_def.params_model.model_validate(raw_args)` **trước** khi gọi hàm của plugin;
  `ValidationError` biến thành một tool result `{"error": "invalid_arguments", "fields": [...]}`
  để model tự sửa và gọi lại. Argument sai không bao giờ tới được hàm của plugin, và message
  của exception không được echo lại cho model (chỉ tên field) — kiểm bằng
  `test_tool_dispatch.py`.
- **Device id chỉ an toàn trong một process.** `PrefsDeviceIdStore` (platform-sdk) dùng cache +
  lock ở `companion object` để chống mint trùng `device_id` khi có nhiều instance trong cùng
  một process — nhưng cache và `synchronized` lock đều per-process, nên **không** chống được
  một process OS thứ hai (`android:process=":push"` hay tương tự). Sub-project 6 (proactive
  agent + FCM push, mục 10) là nơi process thứ hai đó thực sự xuất hiện lần đầu. Cách sửa thật
  nếu cần: file lock, truy cập qua `ContentProvider`, hoặc đơn giản là giữ việc resolve
  device id trong đúng một process.

## 12. Ngoài phạm vi (có chủ đích)

- Mở SDK cho bên thứ ba (kiến trúc cô lập đã chừa đường, nhưng không build sandbox/review process bây giờ).
- iOS / đa nền tảng.
- Chat người-với-người.
- Offline sync phía Android.
- Chọn model theo tier (đã quyết: một model duy nhất).
- Dynamic feature delivery (install = entitlement flag, không tải code động).
