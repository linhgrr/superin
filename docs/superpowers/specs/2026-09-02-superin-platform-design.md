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
├── app.toml                  # manifest: id, tên, mô tả, icon, cờ premium
├── service/                  # Python package (backend quét lúc startup)
│   ├── models.py             # Pydantic/Beanie models — SOURCE OF TRUTH
│   ├── tools.py              # tools cho AI: typed function + docstring
│   └── api.py                # FastAPI router cho UI trực tiếp
└── ui/                       # Gradle module Kotlin (app quét lúc build)
    ├── build.gradle.kts
    └── src/.../TodoEntry.kt  # entry point đăng ký màn hình Compose
    └── src/.../generated/    # Kotlin DTO sinh tự động — CẤM SỬA TAY
```

### Phía backend (quét lúc startup)

- Server scan `apps/*/app.toml`, import `service/` từng app; thu về: tool list (schema sinh từ type hints), REST router (mount tại `/apps/{app_id}/...`).
- Tool và API nhận `Context` do platform bơm (user_id, DB handle đã scope) — app con không tự mở kết nối, không đọc config toàn cục.
- Mỗi app con dùng collection MongoDB prefix theo app id (`todo.tasks`, `expense.entries`), luôn có `user_id`.

### Phía Android (quét lúc build)

- `settings.gradle.kts` tự include mọi `apps/*/ui`.
- Mỗi module ui expose `AppEntry` (id + composable gốc + route) qua KSP/ServiceLoader; shell đọc registry để render "Apps đã tải" và điều hướng.
- UI app con gọi REST qua client platform cấp (đã gắn auth token).

### Codegen

`models.py` → OpenAPI → script sinh Kotlin data class (`kotlinx.serialization`) vào `ui/.../generated/`. CI chạy lại codegen + `git diff --exit-code` — lệch là fail PR. API có version từ v1 (`/v1/...`).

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
- **Ngưỡng nâng cấp lên subagent-per-app**: khi vượt ~50 tool, hoặc app con cần system prompt/model riêng, hoặc chất lượng chọn tool giảm đo được. Khi đó agent chính thấy mỗi app là một tool (`use_todo(...)`) và delegate — Pydantic AI hỗ trợ native, không sửa app con.
- Provider cấu hình qua config server; đổi provider không đụng code app con.

### Card trong chat

Tool trả về, ngoài data cho LLM, một `display` tùy chọn — card do platform định nghĩa (title, subtitle, deep-link). App render card trong luồng chat; bấm card → deep-link mở UI app con tương ứng.

### Lỗi & quota

- Tool ném exception → platform bắt, trả LLM thông báo lỗi có cấu trúc để nó tự xử lý — không sập lượt chat.
- Middleware check quota trước khi vào agent loop; hết quota → lỗi có cấu trúc để app hiện paywall.
- Mất mạng giữa chừng → app hiện retry; backend không ghi lượt dở dang.

## 5. Auth, subscription, store & entitlement

### Auth

- Google Sign-In (Credential Manager) → `POST /v1/auth/google` → backend verify với Google → JWT access (ngắn hạn) + refresh token.
- App lưu token trong EncryptedSharedPreferences; platform client tự gắn và tự refresh. App con không đụng auth.
- Email/password: để sau, thêm endpoint là xong.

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

- Catalog = danh sách plugin backend đã quét + metadata `app.toml`. Thêm app con → deploy → tự lên store.
- **Install** = thêm document `user_apps{user_id, app_id}` → app hiện trong "Apps đã tải", tool nạp vào agent từ lượt chat sau. Uninstall = xóa document (data user trong app con giữ lại).
- App premium: Install check entitlement; chưa đủ quyền → dẫn sang màn hình mua.

### Quota

- Free: N tin nhắn AI/tháng. Premium: nhiều hơn. **Cùng một model** — khác biệt duy nhất là số lượng (+ quyền install app premium).

## 6. Data layer

- **MongoDB**, ODM **Beanie** (async, trên Pydantic — document model đồng thời là nguồn codegen).
- Collections platform: `users`, `subscriptions`, `entitlements`, `user_apps`, `conversations`, `messages` (kèm tool calls), `usage_counters`.
- Collections app con: prefix theo app id, luôn scope theo `user_id`; platform bơm DB handle đã scope — app con không thể quên filter user.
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
- **Client:** app Android đăng ký FCM token qua `POST /v1/notifications/token`; tap noti → deep-link vào chat hoặc app con.
- User bật/tắt proactive per app con. Quota noti riêng, tách khỏi quota chat.
- Kiến trúc plugin không đổi — chỉ thêm export optional, app con cũ không khai `TRIGGERS` vẫn chạy nguyên.

## 10. Phân rã sub-project & thứ tự build

Mỗi sub-project có spec/plan + vòng implement riêng:

1. **Platform core + plugin skeleton + Todo** — monorepo, FastAPI khung, Android shell khung, quét plugin 2 phía, codegen + CI gate, app Todo chạy xuyên suốt. *Chưa có AI, chưa có auth thật* — chứng minh: install Todo từ store, mở UI, CRUD hoạt động.
2. **Chat agent** — màn hình chat, agent loop, Pydantic AI, tool calling vào Todo, SSE streaming, card.
3. **Auth + subscription** — Google Sign-In, Play Billing, entitlement + quota chuẩn prod.
4. **Notes + Expense** — viết bằng đúng quy trình plugin; đồng thời là bài test độ cô lập (thêm app mà phải sửa platform = kiến trúc fail).
5. **Agent memory** — cắm MemoryProvider thật.
6. **Proactive agent + notifications** — scheduler, plugin TRIGGERS, FCM push (mục 9).

## 11. Ngoài phạm vi (có chủ đích)

- Mở SDK cho bên thứ ba (kiến trúc cô lập đã chừa đường, nhưng không build sandbox/review process bây giờ).
- iOS / đa nền tảng.
- Chat người-với-người.
- Offline sync phía Android.
- Chọn model theo tier (đã quyết: một model duy nhất).
- Dynamic feature delivery (install = entitlement flag, không tải code động).
