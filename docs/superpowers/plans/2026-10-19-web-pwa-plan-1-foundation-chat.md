# Web PWA — Plan 1: Foundation + Chat Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** a React/Next.js PWA in `web/`, deployed on Vercel, where the owner signs in with Google on their iPhone and chats with Superin against the production server. This is the spec's phases 1 and 2.

**Architecture:**
- **Build:** a static Next.js export (`output: "export"`). No server code runs on Vercel.
- **Contract:** the server's OpenAPI schema and the Android `strings.xml` files are the single sources of truth. Python codegen copies them into `web/`, and `openapi-typescript` turns the schema into TS types.
- **Logic is a port, not a reinvention:** session binding, refresh, the SSE contract and the chat turn rules are ported from the Kotlin files named in each task, along with their test cases.
- **UI screens** are ported from the named Compose files onto Tailwind v4 tokens taken from `platform-sdk`'s theme.

**Tech Stack:**
- Next.js (App Router, static export), React 19, TypeScript, Tailwind CSS v4.
- `openapi-typescript` + `openapi-fetch` for the API layer.
- `idb-keyval` for storage, `react-markdown` for chat text, `motion` and `vaul` for animation and sheets.
- Vitest for tests, Vercel for hosting.

**Spec:** `docs/superpowers/specs/2026-10-19-web-pwa-design.md`

**Later plans** (written when this one is done, so they can use what it teaches):
- Plan 2: Store, My apps, Profile, Activity, Billing status, FirstApps, plus the `check_isolation.py` web rule.
- Plan 3: the 7 plugins.
- Plan 4: push and the server `webpush` headers.
- Plan 5: offline read-only and polish.

## Global Constraints

- **Code location:** everything web lives in `web/`. Vercel's Root Directory is `web/`, and the package manager is **npm** (no pnpm on this machine).
- **Static export only:** `next.config.ts` sets `output: "export"` and `images.unoptimized: true`. No route handlers, server actions, middleware or `next/image` optimisation.
- **API base URL:** `https://superin-api.rinkuzu.app` in prod, read from `NEXT_PUBLIC_API_BASE_URL`. Google Web client ID is `497645582952-2aes0ula9j1450h1g3nj71ouofu98ja2.apps.googleusercontent.com`, read from `NEXT_PUBLIC_GOOGLE_CLIENT_ID`.
- **Generated files** (`web/openapi.json`, `web/src/generated/**`) are written only by `uv run python tools/codegen/generate.py` (Python side) and `npm run gen:api` (TS side). They are committed and never hand-edited.
- **Strings:**
  - Every user-visible string comes from `src/generated/strings/{en,vi}.json` through `t()` or `plural()`. No literal user-facing text in components; same rule as AGENTS.md's "no literal in `Text(`".
  - The backend never emits prose. Error codes map to strings on the client.
- **Theme:** colours come only from the theme tokens in `src/app/globals.css`. Gaps use only Tailwind steps 1, 2, 3, 4, 5, 6, 8 (4, 8, 12, 16, 20, 24, 32 px, which is `Spacing.kt`). No raw hex in components.
- **Motion:** every UI state change animates (owner rule 2026-10-06), and `prefers-reduced-motion` disables it.
- **iOS:** inputs use a font size of at least 16px, the layout respects `env(safe-area-inset-*)`, and the manifest sets `display: standalone`.
- **Commits:** conventional commits, each ending with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- **Gates before every commit that touches `web/`:** run `npm run typecheck && npm run lint && npm test` from `web/`. Add `npm run build` from Task 1 on. Python changes also run `uv run pytest tools -v`.
- **Two deliberate deviations from the spec, both narrower:**
  - Routing uses the URL **hash** (`#/chat`, `#/apps/todo?params=…`) instead of a catch-all path route. A static export then needs no rewrites, and `next dev` and Vercel behave identically.
  - Sign-in uses Google's OpenID **redirect** (implicit `id_token`) flow, not the GIS popup. Popups are unreliable in an iOS standalone PWA, and a static site cannot receive GIS's redirect-mode POST.

---

## File structure (this plan)

```
tools/codegen/web.py                 strings.xml -> JSON tables; Android vector XML -> icon table; copies font, mascot, openapi
tools/codegen/test_web.py            tests for the above
tools/codegen/generate.py            (modify) calls web.write_web(REPO, spec)
.github/workflows/ci.yml             (modify) adds the `web` job

web/package.json, next.config.ts, tsconfig.json, eslint.config.mjs, vitest.config.ts, vercel.json, .env.example
web/openapi.json                     generated (Python)
web/public/manifest.webmanifest, apple-touch-icon.png, icon-192.png, icon-512.png
web/public/fonts/Inter.ttf           generated copy (Python)
web/public/mascot/*.webp             generated copy (Python)
web/src/generated/api.d.ts           generated (openapi-typescript)
web/src/generated/strings/en.json, vi.json   generated (Python)
web/src/generated/icons.ts           generated (Python)
web/src/app/layout.tsx, page.tsx, globals.css

web/src/platform/                    the :platform-sdk counterpart
  i18n.ts            format(), makeTranslator(), pickLocale(), I18nProvider/useT()
  userMessage.ts     UserMessage type + resolve
  routes.ts          encodeParams/decodeParams/routeOf/appIdOfRoute (AppRegistry.kt)
  session.ts         TokenStore with session ids (TokenStore.kt)
  http.ts            createHttp(): authed fetch + openapi-fetch client (PlatformHttp.kt)
  errors.ts          ApiError + toUserMessage (ApiError.kt, ErrorMessages.kt)
  screenState.ts     ScreenState + failing() (ScreenState.kt)
  serverTime.ts      serverTimeMillis (ServerTime.kt)
  AppEntry.ts        plugin interface + bundled registry (empty in this plan)
  ui/Icon.tsx, Mascot.tsx, ScreenContent.tsx, Sheet.tsx, motion.ts

web/src/shell/                       the :app counterpart
  router.ts          hash router: useRoute(), navigate(), back()
  Shell.tsx          gates (intro / sign-in) + tabs + route switch
  CapsuleTabBar.tsx
  services.ts        builds TokenStore, Http, AuthService, ChatController once
  auth/google.ts     redirect URL, consume redirect, claims
  auth/authService.ts
  auth/identity.ts   UserIdentity in localStorage
  auth/IntroScreen.tsx, SignInScreen.tsx
  profile/ProfileScreen.tsx   minimal in this plan: identity + sign out
  chat/sse.ts, chatApi.ts, chatLogic.ts, ChatController.ts, presentation.ts
  chat/ChatScreen.tsx, ChatBubble.tsx, ChatMarkdown.tsx, ChatToolTrace.tsx, ChatEmptyState.tsx,
  chat/ChatHistorySheet.tsx, ChatReportSheet.tsx, ChatCardView.tsx
```

Tests sit next to their source as `*.test.ts`. That mirrors Android's "tests mirror the source".

---

### Task 1: Scaffold `web/` with gates

**Files:**
- Create: `web/` via create-next-app, then `web/next.config.ts`, `web/vitest.config.ts`, `web/.env.example`
- Modify: `web/package.json` (scripts), `web/.gitignore`
- Test: `web/src/smoke.test.ts` (deleted in Task 3 once real tests exist)

**Interfaces:**
- Produces: the npm scripts `dev`, `build`, `typecheck`, `lint`, `test` and `gen:api`. Every later task runs these.

- [ ] **Step 1: Generate the app**

Run from the repo root:
```bash
npx create-next-app@latest web --ts --eslint --tailwind --app --src-dir --use-npm --import-alias "@/*" --turbopack --yes
```
Expected: `web/` exists with `src/app/page.tsx` and `package.json`, and contains no `.git`.

- [ ] **Step 2: Add dependencies**

```bash
cd web && npm i openapi-fetch idb-keyval react-markdown motion vaul && npm i -D openapi-typescript vitest
```

- [ ] **Step 3: Static export config.** Replace `web/next.config.ts`:

```ts
import type { NextConfig } from "next";

// Static export: Vercel serves files only; the browser talks to the API directly (spec §1).
const nextConfig: NextConfig = {
  output: "export",
  images: { unoptimized: true },
  reactStrictMode: true,
};

export default nextConfig;
```

- [ ] **Step 4: Scripts.** In `web/package.json`, set `"scripts"` to:

```json
{
  "dev": "next dev",
  "build": "next build",
  "typecheck": "tsc --noEmit",
  "lint": "eslint .",
  "test": "vitest run",
  "gen:api": "openapi-typescript openapi.json -o src/generated/api.d.ts"
}
```

- [ ] **Step 5: Vitest config.** Create `web/vitest.config.ts`:

```ts
import { defineConfig } from "vitest/config";

export default defineConfig({
  test: { environment: "node", include: ["src/**/*.test.ts"] },
});
```

- [ ] **Step 6: Env example.** Create `web/.env.example`:

```
NEXT_PUBLIC_API_BASE_URL=https://superin-api.rinkuzu.app
NEXT_PUBLIC_GOOGLE_CLIENT_ID=497645582952-2aes0ula9j1450h1g3nj71ouofu98ja2.apps.googleusercontent.com
```
Copy it to `web/.env.local`. The root `.gitignore` already ignores `.env.local`, and create-next-app's `web/.gitignore` ignores `.env*`. Add `!.env.example` to `web/.gitignore` so the example is committed.

- [ ] **Step 7: A smoke test so the gate runs.** Create `web/src/smoke.test.ts`:

```ts
import { expect, test } from "vitest";

test("vitest runs", () => expect(1 + 1).toBe(2));
```

- [ ] **Step 8: Run every gate**

```bash
cd web && npm run typecheck && npm run lint && npm test && npm run build
```
Expected: all pass, and `web/out/index.html` exists.

- [ ] **Step 9: Commit**

```bash
git add web
git commit -m "feat(web): scaffold the Next.js static-export PWA client"
```

---

### Task 2: Codegen — strings, icons, font, mascot and openapi into `web/`

**Files:**
- Create: `tools/codegen/web.py`, `tools/codegen/test_web.py`
- Modify: `tools/codegen/generate.py` (call `write_web` right after `spec_file.write_text(...)`)
- Generated: `web/openapi.json`, `web/src/generated/strings/{en,vi}.json`, `web/src/generated/icons.ts`, `web/public/fonts/Inter.ttf`, `web/public/mascot/*.webp`, and `web/src/generated/api.d.ts` (via `npm run gen:api`)

**Interfaces:**
- Produces, as JSON per locale:
  ```
  {"strings": {name: text}, "plurals": {name: {"one"?: text, "other": text, ...}}}
  ```
  - Keys are the Android resource names, unchanged.
  - Values keep Android format specifiers (`%1$s`, `%d`).
- Produces `icons.ts`: `export const ICONS: Record<IconName, { d: string; mirror: boolean }>`, where `IconName` is the Android drawable name (for example `superin_ic_chat` or `todo_ic_app`).
- Produces `api.d.ts`: `paths` and `components` per openapi-typescript.

- [ ] **Step 1: Write the failing tests.** Create `tools/codegen/test_web.py`:

```python
from pathlib import Path

import pytest

from tools.codegen.web import android_text, build_tables, icon_table, read_strings


def test_android_text_collapses_whitespace_and_unescapes():
    assert android_text("  Hello\n   world  ") == "Hello world"
    assert android_text("It\\'s \\\"fine\\\"") == "It's \"fine\""
    assert android_text("a\\nb") == "a\nb"


def test_android_text_keeps_quoted_whitespace():
    assert android_text('"  two  spaces "') == "  two  spaces "


def _res(tmp: Path, rel: str, body: str) -> None:
    p = tmp / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(f'<?xml version="1.0" encoding="utf-8"?>\n<resources>{body}</resources>', encoding="utf-8")


def test_read_strings_reads_strings_and_plurals(tmp_path):
    _res(
        tmp_path,
        "values/strings.xml",
        '<string name="a">Tom &amp; Jerry</string>'
        '<plurals name="n"><item quantity="one">%d app</item><item quantity="other">%d apps</item></plurals>',
    )
    strings, plurals = read_strings(tmp_path / "values/strings.xml")
    assert strings == {"a": "Tom & Jerry"}
    assert plurals == {"n": {"one": "%d app", "other": "%d apps"}}


def test_build_tables_merges_modules_and_rejects_duplicates(tmp_path):
    _res(tmp_path, "platform/android/sdk/src/main/res/values/strings.xml", '<string name="superin_x">X</string>')
    _res(tmp_path, "platform/android/sdk/src/main/res/values-vi/strings.xml", '<string name="superin_x">Ích</string>')
    _res(tmp_path, "app/src/main/res/values/strings.xml", '<string name="chat_y">Y</string>')
    _res(tmp_path, "apps/todo/ui/src/main/res/values/strings.xml", '<string name="todo_z">Z</string>')
    tables = build_tables(tmp_path)
    assert tables["en"]["strings"] == {"superin_x": "X", "chat_y": "Y", "todo_z": "Z"}
    assert tables["vi"]["strings"] == {"superin_x": "Ích"}

    _res(tmp_path, "apps/notes/ui/src/main/res/values/strings.xml", '<string name="chat_y">again</string>')
    with pytest.raises(ValueError, match="chat_y"):
        build_tables(tmp_path)


def test_icon_table_reads_path_and_mirror(tmp_path):
    xml = tmp_path / "platform/android/sdk/src/main/res/drawable/superin_ic_send.xml"
    xml.parent.mkdir(parents=True)
    xml.write_text(
        '<vector xmlns:android="http://schemas.android.com/apk/res/android" android:autoMirrored="true">'
        '<group android:translateY="960"><path android:pathData="M1 2Z"/></group></vector>',
        encoding="utf-8",
    )
    assert icon_table(tmp_path) == {"superin_ic_send": {"d": "M1 2Z", "mirror": True}}


def test_real_repo_tables_build():
    repo = Path(__file__).resolve().parents[2]
    tables = build_tables(repo)
    assert "superin_error_network" in tables["en"]["strings"]
    assert "superin_error_network" in tables["vi"]["strings"]
```

- [ ] **Step 2: Run them to see them fail**

Run: `uv run pytest tools/codegen/test_web.py -v`
Expected: FAIL with `ModuleNotFoundError: No module named 'tools.codegen.web'`.

- [ ] **Step 3: Implement.** Create `tools/codegen/web.py`:

```python
"""Copies what the web client shares with Android into web/: strings, icons, font, mascot, schema.

The Android resources stay the single source of truth; the web client never keeps its own copy of
a translation, an icon path or a colour of the mascot. Run through tools/codegen/generate.py.
"""

import json
import re
import shutil
import xml.etree.ElementTree as ET
from pathlib import Path

ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
_ESCAPES = {"n": "\n", "t": "\t", "'": "'", '"': '"', "\\": "\\", "@": "@", "?": "?"}

# Same order the Android build merges in: SDK, shell, then each plugin.
_STRING_ROOTS = ["platform/android/sdk/src/main/res", "app/src/main/res"]


def android_text(raw: str) -> str:
    """Android's resource-string rules: unquoted whitespace collapses, quotes preserve it, \\ escapes."""
    quoted = len(raw) >= 2 and raw.strip().startswith('"') and raw.strip().endswith('"')
    text = raw.strip()[1:-1] if quoted else re.sub(r"\s+", " ", raw).strip()
    return re.sub(r"\\(.)", lambda m: _ESCAPES.get(m.group(1), m.group(1)), text)


def read_strings(path: Path) -> tuple[dict[str, str], dict[str, dict[str, str]]]:
    root = ET.parse(path).getroot()
    strings = {el.get("name"): android_text("".join(el.itertext())) for el in root.findall("string")}
    plurals = {
        el.get("name"): {item.get("quantity"): android_text("".join(item.itertext())) for item in el.findall("item")}
        for el in root.findall("plurals")
    }
    return strings, plurals


def _res_dirs(repo: Path) -> list[Path]:
    plugin_roots = sorted(p / "ui/src/main/res" for p in (repo / "apps").glob("*") if p.is_dir())
    return [repo / r for r in _STRING_ROOTS] + plugin_roots


def build_tables(repo: Path) -> dict[str, dict]:
    tables: dict[str, dict] = {}
    for locale, folder in (("en", "values"), ("vi", "values-vi")):
        strings: dict[str, str] = {}
        plurals: dict[str, dict[str, str]] = {}
        for res in _res_dirs(repo):
            xml = res / folder / "strings.xml"
            if not xml.is_file():
                continue
            s, p = read_strings(xml)
            for name in (s.keys() & strings.keys()) | (p.keys() & plurals.keys()):
                raise ValueError(f"duplicate string resource {name!r} in {xml}")
            strings |= s
            plurals |= p
        tables[locale] = {"strings": strings, "plurals": plurals}
    return tables


def icon_table(repo: Path) -> dict[str, dict]:
    files = sorted((repo / "platform/android/sdk/src/main/res/drawable").glob("superin_ic_*.xml"))
    files += sorted((repo / "apps").glob("*/ui/src/main/res/drawable/*_ic_*.xml"))
    table = {}
    for xml in files:
        root = ET.parse(xml).getroot()
        path = root.find(".//path")
        table[xml.stem] = {
            "d": path.get(f"{ANDROID_NS}pathData"),
            "mirror": root.get(f"{ANDROID_NS}autoMirrored") == "true",
        }
    return table


def write_web(repo: Path, spec: dict) -> list[Path]:
    web = repo / "web"
    written: list[Path] = []

    def text(path: Path, content: str) -> None:
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content, encoding="utf-8", newline="\n")
        written.append(path)

    text(web / "openapi.json", json.dumps(spec, indent=1, ensure_ascii=False) + "\n")
    for locale, table in build_tables(repo).items():
        text(web / f"src/generated/strings/{locale}.json", json.dumps(table, indent=1, ensure_ascii=False) + "\n")
    icons = json.dumps(icon_table(repo), indent=1)
    text(
        web / "src/generated/icons.ts",
        "// GENERATED by tools/codegen/generate.py — DO NOT EDIT.\n"
        f"export const ICONS = {icons} as const;\n"
        "export type IconName = keyof typeof ICONS;\n",
    )
    sdk_res = repo / "platform/android/sdk/src/main/res"
    copies = {sdk_res / "font/superin_inter_variable.ttf": web / "public/fonts/Inter.ttf"}
    for webp in sorted((sdk_res / "drawable-nodpi").glob("superin_mascot_*.webp")):
        copies[webp] = web / "public/mascot" / webp.name.removeprefix("superin_mascot_")
    for src, dst in copies.items():
        dst.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(src, dst)
        written.append(dst)
    return written
```

- [ ] **Step 4: Run the tests**

Run: `uv run pytest tools/codegen/test_web.py -v`
Expected: PASS (6 tests).

- [ ] **Step 5: Wire it into `generate.py`.** In `tools/codegen/generate.py`:
  - Add `from tools.codegen.web import write_web` beside the other `tools.codegen` import.
  - Right after `spec_file.write_text(json.dumps(spec), encoding="utf-8")`, add:

```python
    # The web client reads the same schema and the same Android resources (spec 2026-10-19 §1).
    for p in write_web(REPO, spec):
        print(f"wrote {p.relative_to(REPO)}")
```

- [ ] **Step 6: Generate, then build the TS types**

```bash
uv run python tools/codegen/generate.py
cd web && npm run gen:api && npm run typecheck
```
Expected:
- The Kotlin `generated/` folders are unchanged (`git status` shows only `web/` and `tools/` changes).
- `web/src/generated/api.d.ts` exists, and typecheck passes.

- [ ] **Step 7: Run the Python gates**

```bash
uv run ruff check tools && uv run ruff format --check tools && uv run pytest tools -v
```
Expected: all pass.

- [ ] **Step 8: Commit**

```bash
git add tools/codegen web
git commit -m "feat(codegen): copy strings, icons, font, mascot and schema into web/"
```

---

### Task 3: i18n — `format`, translator, locale

**Files:**
- Create: `web/src/platform/i18n.ts`, `web/src/platform/userMessage.ts`
- Test: `web/src/platform/i18n.test.ts`
- Delete: `web/src/smoke.test.ts`

**Interfaces:**
- Produces:
  - `type Locale = "en" | "vi"`
  - `format(template: string, args: readonly (string | number)[]): string`
  - `pickLocale(langs: readonly string[]): Locale`
  - `makeTranslator(locale: Locale): Translator`, where `Translator = { locale: Locale; t(key: string, ...args): string; plural(key: string, count: number, ...args): string }`
  - `I18nProvider` and `useT(): Translator`
  - `type UserMessage = { key: string; args?: readonly (string | number)[] }`
  - `resolve(t: Translator, m: UserMessage): string`

- [ ] **Step 1: Write the failing tests.** Create `web/src/platform/i18n.test.ts`:

```ts
import { describe, expect, test } from "vitest";
import { format, makeTranslator, pickLocale } from "./i18n";

describe("format", () => {
  test("positional and sequential specifiers", () => {
    expect(format("%1$s has %2$d tasks", ["Linh", 3])).toBe("Linh has 3 tasks");
    expect(format("%2$s before %1$s", ["a", "b"])).toBe("b before a");
    expect(format("%s and %d", ["x", 5])).toBe("x and 5");
    expect(format("100%% sure", [])).toBe("100% sure");
  });
  test("a missing argument leaves the specifier visible rather than 'undefined'", () => {
    expect(format("%1$s", [])).toBe("%1$s");
  });
});

describe("pickLocale", () => {
  test("Vietnamese only when the first preference is Vietnamese", () => {
    expect(pickLocale(["vi-VN", "en"])).toBe("vi");
    expect(pickLocale(["en-US", "vi"])).toBe("en");
    expect(pickLocale([])).toBe("en");
  });
});

describe("translator", () => {
  test("vi falls back to en for a key it lacks, and an unknown key shows itself", () => {
    const vi = makeTranslator("vi");
    expect(vi.t("superin_error_network")).not.toBe("superin_error_network");
    expect(vi.t("no_such_key_xyz")).toBe("no_such_key_xyz");
  });
  test("plural picks the CLDR category and formats", () => {
    const en = makeTranslator("en");
    expect(en.plural("store_search_results", 1, 1)).toMatch(/1/);
    expect(en.plural("store_search_results", 2, 2)).toMatch(/2/);
  });
});
```

- [ ] **Step 2: Run them to see them fail**

Run: `cd web && npx vitest run src/platform/i18n.test.ts`
Expected: FAIL, `Cannot find module './i18n'`.

- [ ] **Step 3: Implement.** Create `web/src/platform/i18n.ts`:

```ts
"use client";
import { createContext, createElement, useContext, type ReactNode } from "react";
import en from "@/generated/strings/en.json";
import vi from "@/generated/strings/vi.json";

export type Locale = "en" | "vi";
type Table = { strings: Record<string, string>; plurals: Record<string, Record<string, string>> };
const TABLES: Record<Locale, Table> = { en, vi } as Record<Locale, Table>;

/** Android's `%1$s` / `%2$d` / `%s` / `%d` / `%%`, as getString() formats them. */
export function format(template: string, args: readonly (string | number)[]): string {
  let next = 0;
  return template.replace(/%(?:(\d+)\$)?([sdf%])/g, (whole, pos: string | undefined, kind: string) => {
    if (kind === "%") return "%";
    const i = pos ? Number(pos) - 1 : next++;
    return i < args.length ? String(args[i]) : whole;
  });
}

/** values/ is English and values-vi/ Vietnamese (AGENTS.md); anything else reads English. */
export function pickLocale(langs: readonly string[]): Locale {
  return langs[0]?.toLowerCase().startsWith("vi") ? "vi" : "en";
}

export type Translator = {
  locale: Locale;
  t(key: string, ...args: (string | number)[]): string;
  plural(key: string, count: number, ...args: (string | number)[]): string;
};

export function makeTranslator(locale: Locale): Translator {
  const own = TABLES[locale];
  const rules = new Intl.PluralRules(locale);
  const lookup = (key: string) => own.strings[key] ?? TABLES.en.strings[key];
  return {
    locale,
    t: (key, ...args) => {
      const template = lookup(key);
      return template === undefined ? key : format(template, args);
    },
    plural: (key, count, ...args) => {
      const forms = own.plurals[key] ?? TABLES.en.plurals[key];
      if (!forms) return key;
      const template = forms[rules.select(count)] ?? forms.other;
      return format(template, args);
    },
  };
}

const I18nContext = createContext<Translator>(makeTranslator("en"));

export function I18nProvider({ value, children }: { value: Translator; children: ReactNode }) {
  return createElement(I18nContext.Provider, { value }, children);
}

export const useT = (): Translator => useContext(I18nContext);
```

Create `web/src/platform/userMessage.ts`:

```ts
import type { Translator } from "./i18n";

/** A string resource and its arguments: what a ViewModel hands a screen (UserMessage.kt). */
export type UserMessage = { key: string; args?: readonly (string | number)[] };

export const resolve = (t: Translator, m: UserMessage): string => t.t(m.key, ...(m.args ?? []));
```

Confirm `web/tsconfig.json` has `"resolveJsonModule": true` and `"paths": { "@/*": ["./src/*"] }`. create-next-app sets both with `--import-alias "@/*"`; add whichever is missing.

- [ ] **Step 4: Run the tests**

Run: `cd web && rm src/smoke.test.ts && npx vitest run src/platform/i18n.test.ts`
Expected: PASS.

- [ ] **Step 5: Gates and commit**

```bash
cd web && npm run typecheck && npm run lint && npm test
git add web && git commit -m "feat(web): i18n from the generated Android string tables"
```

---

### Task 4: Routes and params codec (`AppRegistry.kt` port)

**Files:**
- Create: `web/src/platform/routes.ts`
- Test: `web/src/platform/routes.test.ts`

**Interfaces:**
- Produces:
  - `PARAMS_ARG = "params"`
  - `routeOf(appId: string, params?: Record<string, string>): string`
  - `appIdOfRoute(route: string): string | null`
  - `encodeParams(params: Record<string, string>): string`
  - `decodeParams(raw: string | null | undefined): Record<string, string>`
- The token is base64url without padding over the form-urlencoded map. Android's `decodeParams` reads every token this produces, and this decodes every token Android produces.

- [ ] **Step 1: Write the failing tests.** Create `web/src/platform/routes.test.ts`:

```ts
import { expect, test } from "vitest";
import { appIdOfRoute, decodeParams, encodeParams, routeOf } from "./routes";

test("a token Kotlin produced decodes (AppRegistry.encodeParams of {task_id=abc})", () => {
  expect(decodeParams("dGFza19pZD1hYmM")).toEqual({ task_id: "abc" });
});

test("round trip keeps & = space and Vietnamese inside values", () => {
  const params = { q: "a&b=c d", title: "Mua sữa" };
  expect(decodeParams(encodeParams(params))).toEqual(params);
});

test("the token is base64url without padding", () => {
  expect(encodeParams({ a: "b?" })).toMatch(/^[A-Za-z0-9_-]+$/);
});

test("unreadable input is an empty map, never a throw", () => {
  expect(decodeParams(null)).toEqual({});
  expect(decodeParams("")).toEqual({});
  expect(decodeParams("%%%")).toEqual({});
  expect(decodeParams("bm90")).toEqual({ not: "" });
});

test("routes", () => {
  expect(routeOf("todo")).toBe("apps/todo");
  expect(routeOf("todo", {})).toBe("apps/todo");
  expect(routeOf("todo", { task_id: "abc" })).toBe("apps/todo?params=dGFza19pZD1hYmM");
  expect(appIdOfRoute("apps/todo?params=x")).toBe("todo");
  expect(appIdOfRoute("chat")).toBeNull();
});
```

- [ ] **Step 2: Run them to see them fail**

Run: `cd web && npx vitest run src/platform/routes.test.ts`
Expected: FAIL, module not found.

- [ ] **Step 3: Implement.** Create `web/src/platform/routes.ts`:

```ts
/** Route strings, exactly Android's (AppRegistry.kt): one vocabulary for both clients. */
export const PARAMS_ARG = "params";

const toBase64Url = (bytes: Uint8Array) =>
  btoa(String.fromCharCode(...bytes)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");

const fromBase64Url = (raw: string): Uint8Array => {
  const b64 = raw.replace(/-/g, "+").replace(/_/g, "/");
  return Uint8Array.from(atob(b64), (c) => c.charCodeAt(0));
};

/** Form-urlencoded, then base64url without padding: survives any number of URL decodes. */
export function encodeParams(params: Record<string, string>): string {
  return toBase64Url(new TextEncoder().encode(new URLSearchParams(params).toString()));
}

/** Reverses encodeParams. A null, blank or unreadable token is an empty map. */
export function decodeParams(raw: string | null | undefined): Record<string, string> {
  if (!raw?.trim()) return {};
  try {
    const form = new TextDecoder("utf-8", { fatal: true }).decode(fromBase64Url(raw));
    return Object.fromEntries(new URLSearchParams(form));
  } catch {
    return {};
  }
}

export function routeOf(appId: string, params: Record<string, string> = {}): string {
  const base = `apps/${appId}`;
  return Object.keys(params).length === 0 ? base : `${base}?${PARAMS_ARG}=${encodeParams(params)}`;
}

export function appIdOfRoute(route: string): string | null {
  const m = /^apps\/([^?/]+)/.exec(route);
  return m ? m[1] : null;
}
```

- [ ] **Step 4: Run the tests**

Run: `cd web && npx vitest run src/platform/routes.test.ts`
Expected: PASS.

- [ ] **Step 5: Gates and commit**

```bash
cd web && npm run typecheck && npm run lint && npm test
git add web && git commit -m "feat(web): route strings and params codec matching AppRegistry"
```

---

### Task 5: Errors, ScreenState and server time

**Files:**
- Create: `web/src/platform/errors.ts`, `web/src/platform/screenState.ts`, `web/src/platform/serverTime.ts`
- Test: `web/src/platform/errors.test.ts`

**Interfaces:**
- Produces:
  - `class ApiError extends Error { code: string; status: number; params: Record<string, unknown>; requestId?: string; paramString(name): string | null }`
  - `UNKNOWN_ERROR_CODE = "unknown_error"`
  - `class ChatStreamTruncatedError extends Error`, defined here so `toUserMessage` can see it
  - `toUserMessage(e: unknown, pluginMessages?: Record<string, UserMessage>): UserMessage`
  - `type ScreenState<T> = { kind: "loading" } | { kind: "data"; value: T; error?: UserMessage; refreshing?: boolean; reloadFailed?: boolean } | { kind: "error"; message: UserMessage }`, with `failing(s, message, reload = false)`
  - `serverTimeMillis(iso: string): number`, which throws `RangeError` on an unparseable value

- [ ] **Step 1: Write the failing tests.** Create `web/src/platform/errors.test.ts`:

```ts
import { readFileSync } from "node:fs";
import { expect, test } from "vitest";
import { ApiError, toUserMessage } from "./errors";
import { failing } from "./screenState";
import { serverTimeMillis } from "./serverTime";

test("platform codes map like ErrorMessages.kt", () => {
  expect(toUserMessage(new ApiError("invalid_token", 401)).key).toBe("superin_error_session_expired");
  expect(toUserMessage(new ApiError("premium_required", 403)).key).toBe("superin_error_premium_required");
  expect(toUserMessage(new ApiError("http_error", 418))).toEqual({ key: "superin_error_server", args: [418] });
  expect(toUserMessage(new TypeError("Failed to fetch")).key).toBe("superin_error_network");
  expect(toUserMessage(new SyntaxError("bad json")).key).toBe("superin_error_parse");
});

test("a plugin code uses the plugin's own message, else the generic server one", () => {
  const plugin = { todo_title_required: { key: "todo_title_required" } };
  expect(toUserMessage(new ApiError("todo_title_required", 422), plugin).key).toBe("todo_title_required");
  expect(toUserMessage(new ApiError("todo_title_required", 422)).key).toBe("superin_error_server");
});

test("every PLATFORM_ERROR_CODES entry has a mapping (pinned against server/errors.py)", () => {
  const src = readFileSync(new URL("../../../server/errors.py", import.meta.url), "utf8");
  const block = /PLATFORM_ERROR_CODES[^=]*=\s*(?:frozenset\(\s*)?\{([^}]*)\}/s.exec(src)?.[1] ?? "";
  const codes = [...block.matchAll(/"([a-z_]+)"/g)].map((m) => m[1]);
  expect(codes.length).toBeGreaterThan(10);
  // These two say "server error (status)" on Android too: the generic message is their mapping.
  const generic = new Set(["method_not_allowed", "http_error"]);
  for (const code of codes.filter((c) => !generic.has(c))) {
    expect(toUserMessage(new ApiError(code, 400)).key, code).not.toBe("superin_error_server");
  }
});

test("failing keeps standing data and errors an empty screen", () => {
  const msg = { key: "x" };
  expect(failing({ kind: "data", value: [1] }, msg)).toEqual({ kind: "data", value: [1], error: msg, refreshing: false, reloadFailed: false });
  expect(failing({ kind: "loading" }, msg)).toEqual({ kind: "error", message: msg });
});

test("server time parses ISO with offset and refuses garbage", () => {
  expect(serverTimeMillis("2026-10-19T10:00:00+00:00")).toBe(Date.UTC(2026, 9, 19, 10));
  expect(() => serverTimeMillis("yesterday")).toThrow(RangeError);
});
```

`server/errors.py` writes the set as `PLATFORM_ERROR_CODES: frozenset[str] = frozenset(\n    {...}\n)`, which the regex above matches; it was checked on 2026-10-19.

- [ ] **Step 2: Run them to see them fail**

Run: `cd web && npx vitest run src/platform/errors.test.ts`
Expected: FAIL, module not found.

- [ ] **Step 3: Implement.** Create `web/src/platform/errors.ts`:

```ts
import type { UserMessage } from "./userMessage";

export const UNKNOWN_ERROR_CODE = "unknown_error";

/** The server's error envelope `{"error": {code, params, request_id}}`, thrown (ApiError.kt). */
export class ApiError extends Error {
  constructor(
    readonly code: string,
    readonly status: number,
    readonly params: Record<string, unknown> = {},
    readonly requestId?: string,
  ) {
    super(`${code} (HTTP ${status})`);
  }
  paramString(name: string): string | null {
    const v = this.params[name];
    return v === null || v === undefined || typeof v === "object" ? null : String(v);
  }
}

/** A /v1/chat stream that ended without `done` or `error`: the connection dropped mid-turn. */
export class ChatStreamTruncatedError extends Error {
  constructor() {
    super("Chat stream ended before a done/error event");
  }
}

const SERVER = "superin_error_server";

export function toUserMessage(e: unknown, pluginMessages: Record<string, UserMessage> = {}): UserMessage {
  if (e instanceof ApiError) {
    switch (e.code) {
      case "missing_token": case "invalid_token": case "token_reuse_detected": case "unauthorized":
        return { key: "superin_error_session_expired" };
      case "invalid_google_token": return { key: "superin_error_google_sign_in" };
      case "app_not_installed": return { key: "superin_error_app_not_installed" };
      case "premium_required": return { key: "superin_error_premium_required" };
      case "forbidden": return { key: "superin_error_forbidden" };
      case "unknown_app": return { key: "superin_error_unknown_app" };
      case "not_found": case "conversation_not_found": return { key: "superin_error_not_found" };
      case "rate_limited": return { key: "superin_error_rate_limited" };
      case "quota_exceeded": return { key: "superin_error_quota_exceeded" };
      case "invalid_cursor": return { key: "superin_error_invalid_cursor" };
      case "validation_error": case "bad_request": return { key: "superin_error_invalid_input" };
      case "conflict": return { key: "superin_error_conflict" };
      case "schedule_limit_reached": return { key: "superin_error_schedule_limit" };
      case "billing_disabled": return { key: "superin_error_billing_unavailable" };
      case "purchase_already_claimed": return { key: "superin_error_purchase_claimed" };
      case "purchase_verification_failed": return { key: "superin_error_purchase_verification_failed" };
      case "purchase_account_mismatch": return { key: "superin_error_purchase_account_mismatch" };
      case "internal_error": case "not_ready": case "service_unavailable":
        return { key: "superin_error_server_down" };
      case "method_not_allowed": case "http_error": return { key: SERVER, args: [e.status] };
      default: return pluginMessages[e.code] ?? { key: SERVER, args: [e.status] };
    }
  }
  if (e instanceof SyntaxError) return { key: "superin_error_parse" };
  return { key: "superin_error_network" };
}
```

Create `web/src/platform/screenState.ts`:

```ts
import type { UserMessage } from "./userMessage";

export type ScreenState<T> =
  | { kind: "loading" }
  | { kind: "data"; value: T; error?: UserMessage; refreshing?: boolean; reloadFailed?: boolean }
  | { kind: "error"; message: UserMessage };

/** An error over standing content keeps the content; over nothing it is the screen (ScreenState.kt). */
export function failing<T>(s: ScreenState<T>, message: UserMessage, reload = false): ScreenState<T> {
  return s.kind === "data"
    ? { ...s, error: message, refreshing: false, reloadFailed: reload }
    : { kind: "error", message };
}
```

Create `web/src/platform/serverTime.ts`:

```ts
/** The server's ISO-8601 stamp as epoch millis; never the client's clock (ServerTime.kt). */
export function serverTimeMillis(iso: string): number {
  const ms = Date.parse(iso);
  if (Number.isNaN(ms)) throw new RangeError(`unparseable server time: ${iso}`);
  return ms;
}
```

- [ ] **Step 4: Run the tests**

Run: `cd web && npx vitest run src/platform/errors.test.ts`
Expected: PASS.

- [ ] **Step 5: Gates and commit**

```bash
cd web && npm run typecheck && npm run lint && npm test
git add web && git commit -m "feat(web): ApiError, toUserMessage, ScreenState, server time"
```

---

### Task 6: TokenStore with session ids (`TokenStore.kt` port)

**Files:**
- Create: `web/src/platform/session.ts`
- Test: `web/src/platform/session.test.ts`

**Interfaces:**
- Consumes: `components["schemas"]["TokenPair"]` from `@/generated/api`. Its fields are `access_token`, `refresh_token`, `user_id`; confirm the names in `api.d.ts`.
- Produces:
  - `type TokenPair`
  - `type TokenSnapshot = { readonly tokens: TokenPair; readonly sessionId: number }`
  - `interface Kv { get(k: string): Promise<unknown>; set(k: string, v: unknown): Promise<void>; del(k: string): Promise<void> }`
  - `class TokenStore`:
    - `static async open(kv: Kv): Promise<TokenStore>`
    - `load(): TokenPair | null`, `snapshot(): TokenSnapshot | null`, `isSignedIn(): boolean`
    - `subscribe(fn: () => void): () => void`
    - `save(t: TokenPair): void`, `clear(): void`
    - `compareAndSet(expected: TokenSnapshot, update: TokenPair | null): boolean`
    - `clearSession(expected: TokenSnapshot): boolean`
    - `flushed(): Promise<void>` (tests)
  - `idbKv: Kv`, the `idb-keyval` adapter.

- [ ] **Step 1: Write the failing tests.** Create `web/src/platform/session.test.ts`:

```ts
import { expect, test } from "vitest";
import { TokenStore, type Kv, type TokenPair } from "./session";

const pair = (n: number): TokenPair => ({ access_token: `a${n}`, refresh_token: `r${n}`, user_id: "u" }) as TokenPair;
const memKv = (): Kv & { map: Map<string, unknown> } => {
  const map = new Map<string, unknown>();
  return { map, get: async (k) => map.get(k), set: async (k, v) => void map.set(k, v), del: async (k) => void map.delete(k) };
};

test("a saved pair survives reopening", async () => {
  const kv = memKv();
  const a = await TokenStore.open(kv);
  a.save(pair(1));
  await a.flushed();
  const b = await TokenStore.open(kv);
  expect(b.load()).toEqual(pair(1));
  expect(b.isSignedIn()).toBe(true);
});

test("save starts a new session; a refresh (compareAndSet) keeps it", async () => {
  const s = await TokenStore.open(memKv());
  s.save(pair(1));
  const first = s.snapshot()!;
  expect(s.compareAndSet(first, pair(2))).toBe(true);
  expect(s.snapshot()!.sessionId).toBe(first.sessionId);
  s.clear();
  s.save(pair(3));
  expect(s.snapshot()!.sessionId).not.toBe(first.sessionId);
});

test("compareAndSet refuses a stale snapshot", async () => {
  const s = await TokenStore.open(memKv());
  s.save(pair(1));
  const old = s.snapshot()!;
  s.save(pair(9));
  expect(s.compareAndSet(old, pair(2))).toBe(false);
  expect(s.load()).toEqual(pair(9));
});

test("clearSession only clears the session it was given", async () => {
  const s = await TokenStore.open(memKv());
  s.save(pair(1));
  const old = s.snapshot()!;
  s.save(pair(2));
  expect(s.clearSession(old)).toBe(false);
  expect(s.clearSession(s.snapshot()!)).toBe(true);
  expect(s.isSignedIn()).toBe(false);
});

test("subscribers hear sign-in and sign-out", async () => {
  const s = await TokenStore.open(memKv());
  let calls = 0;
  s.subscribe(() => calls++);
  s.save(pair(1));
  s.clear();
  expect(calls).toBe(2);
});
```

- [ ] **Step 2: Run them to see them fail**

Run: `cd web && npx vitest run src/platform/session.test.ts`
Expected: FAIL, module not found.

- [ ] **Step 3: Implement.** Create `web/src/platform/session.ts`:

```ts
import { del, get, set } from "idb-keyval";
import type { components } from "@/generated/api";

export type TokenPair = components["schemas"]["TokenPair"];
export type TokenSnapshot = { readonly tokens: TokenPair; readonly sessionId: number };
export interface Kv {
  get(k: string): Promise<unknown>;
  set(k: string, v: unknown): Promise<void>;
  del(k: string): Promise<void>;
}

export const idbKv: Kv = { get: (k) => get(k), set: (k, v) => set(k, v), del: (k) => del(k) };

const KEY = "superin.tokens";

/**
 * The session authority (TokenStore.kt). Reads are synchronous from memory; writes go to IndexedDB
 * in order. `sessionId` grows on every sign-in and sign-out, never on a refresh, so a request can
 * tell whether the account that sent it is still the one signed in.
 */
export class TokenStore {
  private sessionId: number;
  private listeners = new Set<() => void>();
  private writes: Promise<void> = Promise.resolve();

  private constructor(private tokens: TokenPair | null, private kv: Kv) {
    this.sessionId = tokens ? 1 : 0;
  }

  static async open(kv: Kv): Promise<TokenStore> {
    const stored = (await kv.get(KEY)) as TokenPair | undefined;
    return new TokenStore(stored ?? null, kv);
  }

  load = (): TokenPair | null => this.tokens;
  isSignedIn = (): boolean => this.tokens !== null;
  snapshot = (): TokenSnapshot | null => (this.tokens ? { tokens: this.tokens, sessionId: this.sessionId } : null);

  subscribe(fn: () => void): () => void {
    this.listeners.add(fn);
    return () => this.listeners.delete(fn);
  }

  save(t: TokenPair): void {
    this.replace(t, true);
  }

  clear(): void {
    this.replace(null, true);
  }

  compareAndSet(expected: TokenSnapshot, update: TokenPair | null): boolean {
    if (this.sessionId !== expected.sessionId || this.tokens !== expected.tokens) return false;
    this.replace(update, update === null);
    return true;
  }

  clearSession(expected: TokenSnapshot): boolean {
    if (this.sessionId !== expected.sessionId || this.tokens === null) return false;
    this.replace(null, true);
    return true;
  }

  flushed = (): Promise<void> => this.writes;

  private replace(tokens: TokenPair | null, startsNewSession: boolean): void {
    if (startsNewSession) this.sessionId++;
    this.tokens = tokens;
    this.writes = this.writes.then(() => (tokens ? this.kv.set(KEY, tokens) : this.kv.del(KEY))).catch(() => {});
    this.listeners.forEach((fn) => fn());
  }
}
```

- [ ] **Step 4: Run the tests**

Run: `cd web && npx vitest run src/platform/session.test.ts`
Expected: PASS.

- [ ] **Step 5: Gates and commit**

```bash
cd web && npm run typecheck && npm run lint && npm test
git add web && git commit -m "feat(web): TokenStore with session ids, persisted in IndexedDB"
```

---

### Task 7: Authenticated HTTP (`PlatformHttp.kt` port)

**Files:**
- Create: `web/src/platform/http.ts`
- Test: `web/src/platform/http.test.ts`

**Interfaces:**
- Consumes: `TokenStore` (Task 6), `ApiError` and `UNKNOWN_ERROR_CODE` (Task 5), and `paths` from `@/generated/api`.
- Produces:
  - `createHttp({ baseUrl, store, fetchImpl? }): Http`.
  - `Http = { api: Client<paths>; fetch(path: string, init?: RequestInit): Promise<Response>; onEntitlementRejected(fn: () => void): () => void }`.
  - Both `api` (openapi-fetch) and `fetch` (raw, used for SSE) **throw `ApiError` on a non-2xx response**. So `const { data } = await http.api.GET(...)` has `data` defined whenever it returns.
  - `must<T>(p: Promise<{ data?: T }>): Promise<T>` unwraps that.

**Behaviour**, ported verbatim from `PlatformHttp.kt`:
1. Every request is stamped with the session that sent it.
2. The bearer token is attached up front.
3. On a 401 (except from `/v1/auth/refresh` itself), refresh once:
   - Concurrent 401s share one refresh.
   - The refresh is skipped if the request's session is no longer current.
   - A successful refresh writes the new pair with `compareAndSet`.
   - Only a 401 *from refresh* clears the session; any other refresh failure leaves the tokens alone.
4. A retry whose session is no longer current throws `ApiError("invalid_token", 401)` without sending.
5. A non-2xx response decodes the envelope; a body that is not the envelope becomes `UNKNOWN_ERROR_CODE`.
6. `app_not_installed` or `premium_required` **from a `/v1/apps/` path only** notifies the `onEntitlementRejected` listeners.

- [ ] **Step 1: Write the failing tests.** Create `web/src/platform/http.test.ts`:

```ts
import { expect, test } from "vitest";
import { ApiError } from "./errors";
import { createHttp } from "./http";
import { TokenStore, type Kv, type TokenPair } from "./session";

const pair = (n: number) => ({ access_token: `a${n}`, refresh_token: `r${n}`, user_id: "u" }) as TokenPair;
const memKv = (): Kv => {
  const m = new Map<string, unknown>();
  return { get: async (k) => m.get(k), set: async (k, v) => void m.set(k, v), del: async (k) => void m.delete(k) };
};
const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json" } });
const envelope = (code: string) => ({ error: { code, params: {}, request_id: "r" } });

async function setup(handler: (req: Request) => Response | Promise<Response>) {
  const store = await TokenStore.open(memKv());
  store.save(pair(1));
  const seen: Request[] = [];
  const http = createHttp({
    baseUrl: "https://api.test",
    store,
    fetchImpl: async (req: Request) => {
      seen.push(req.clone());
      return handler(req);
    },
  });
  return { store, http, seen };
}

test("attaches the bearer up front", async () => {
  const { http, seen } = await setup(() => json(200, {}));
  await http.fetch("/v1/store/apps");
  expect(seen[0].headers.get("authorization")).toBe("Bearer a1");
});

test("a 401 refreshes once, stores the new pair, and retries with it", async () => {
  const { http, store, seen } = await setup((req) => {
    if (req.url.endsWith("/v1/auth/refresh")) return json(200, pair(2));
    return req.headers.get("authorization") === "Bearer a2" ? json(200, { ok: true }) : json(401, envelope("invalid_token"));
  });
  const res = await http.fetch("/v1/store/apps");
  expect(res.status).toBe(200);
  expect(store.load()).toEqual(pair(2));
  expect(seen.filter((r) => r.url.endsWith("/v1/auth/refresh"))).toHaveLength(1);
});

test("two concurrent 401s share one refresh", async () => {
  const { http, seen } = await setup((req) => {
    if (req.url.endsWith("/v1/auth/refresh")) return json(200, pair(2));
    return req.headers.get("authorization") === "Bearer a2" ? json(200, {}) : json(401, envelope("invalid_token"));
  });
  await Promise.all([http.fetch("/v1/a"), http.fetch("/v1/b")]);
  expect(seen.filter((r) => r.url.endsWith("/v1/auth/refresh"))).toHaveLength(1);
});

test("only a 401 from refresh signs out; a 503 keeps the session", async () => {
  const down = await setup((req) => (req.url.endsWith("/refresh") ? json(503, envelope("service_unavailable")) : json(401, envelope("invalid_token"))));
  await expect(down.http.fetch("/v1/x")).rejects.toBeInstanceOf(ApiError);
  expect(down.store.isSignedIn()).toBe(true);

  const dead = await setup((req) => (req.url.endsWith("/refresh") ? json(401, envelope("token_reuse_detected")) : json(401, envelope("invalid_token"))));
  await expect(dead.http.fetch("/v1/x")).rejects.toBeInstanceOf(ApiError);
  expect(dead.store.isSignedIn()).toBe(false);
});

test("a retry for an account that signed out meanwhile is refused, and the new session is untouched", async () => {
  let release!: () => void;
  const gate = new Promise<void>((r) => (release = r));
  const { http, store } = await setup(async (req) => {
    if (req.url.endsWith("/refresh")) return json(200, pair(2));
    if (req.headers.get("authorization") === "Bearer a1") {
      await gate;
      return json(401, envelope("invalid_token"));
    }
    return json(200, {});
  });
  const pending = http.fetch("/v1/apps/todo/tasks", { method: "POST", body: "{}" });
  store.save(pair(7)); // another account signs in while the request is in flight
  release();
  await expect(pending).rejects.toMatchObject({ code: "invalid_token", status: 401 });
  expect(store.load()).toEqual(pair(7));
});

test("errors decode the envelope; garbage becomes unknown_error", async () => {
  const a = await setup(() => json(409, envelope("conflict")));
  await expect(a.http.fetch("/v1/x")).rejects.toMatchObject({ code: "conflict", status: 409 });
  const b = await setup(() => new Response("<html>", { status: 502 }));
  await expect(b.http.fetch("/v1/x")).rejects.toMatchObject({ code: "unknown_error", status: 502 });
});

test("entitlement refusals signal only for plugin routes", async () => {
  const { http } = await setup(() => json(403, envelope("premium_required")));
  let signals = 0;
  http.onEntitlementRejected(() => signals++);
  await expect(http.fetch("/v1/store/apps/x/install", { method: "POST" })).rejects.toBeInstanceOf(ApiError);
  expect(signals).toBe(0);
  await expect(http.fetch("/v1/apps/todo/tasks")).rejects.toBeInstanceOf(ApiError);
  expect(signals).toBe(1);
});
```

- [ ] **Step 2: Run them to see them fail**

Run: `cd web && npx vitest run src/platform/http.test.ts`
Expected: FAIL, module not found.

- [ ] **Step 3: Implement.** Create `web/src/platform/http.ts`:

```ts
import createClient, { type Client } from "openapi-fetch";
import type { paths } from "@/generated/api";
import { ApiError, UNKNOWN_ERROR_CODE } from "./errors";
import type { TokenPair, TokenSnapshot, TokenStore } from "./session";

const ENTITLEMENT_CODES = new Set(["app_not_installed", "premium_required"]);
const PLUGIN_ROUTE_PREFIX = "/v1/apps/";
const REFRESH_PATH = "/v1/auth/refresh";
const NO_SESSION = -1;

export type Http = {
  api: Client<paths>;
  fetch(path: string, init?: RequestInit): Promise<Response>;
  onEntitlementRejected(fn: () => void): () => void;
};

export async function must<T>(p: Promise<{ data?: T }>): Promise<T> {
  return (await p).data as T;
}

async function toApiError(res: Response): Promise<ApiError> {
  try {
    const { error } = (await res.json()) as { error: { code: string; params?: Record<string, unknown>; request_id?: string } };
    if (typeof error?.code !== "string") throw new Error("not an envelope");
    return new ApiError(error.code, res.status, error.params ?? {}, error.request_id);
  } catch {
    return new ApiError(UNKNOWN_ERROR_CODE, res.status);
  }
}

export function createHttp(opts: {
  baseUrl: string;
  store: TokenStore;
  fetchImpl?: (req: Request) => Promise<Response>;
}): Http {
  const { baseUrl, store } = opts;
  const send = opts.fetchImpl ?? ((req: Request) => globalThis.fetch(req));
  const listeners = new Set<() => void>();
  // One refresh at a time, keyed by the pair it refreshes: a second 401 reuses its result.
  // Compared by session and pair identity, not by snapshot object: snapshot() builds a new one per call.
  let inflight: { from: TokenSnapshot; result: Promise<TokenPair | null> } | null = null;

  const currentSession = () => store.snapshot()?.sessionId ?? NO_SESSION;
  const samePair = (a: TokenSnapshot, b: TokenSnapshot) => a.sessionId === b.sessionId && a.tokens === b.tokens;

  function refresh(snapshot: TokenSnapshot): Promise<TokenPair | null> {
    if (inflight && samePair(inflight.from, snapshot)) return inflight.result;
    const result = (async () => {
      const res = await send(
        new Request(baseUrl + REFRESH_PATH, {
          method: "POST",
          headers: { "content-type": "application/json" },
          body: JSON.stringify({ refresh_token: snapshot.tokens.refresh_token }),
        }),
      );
      if (res.ok) {
        const next = (await res.json()) as TokenPair;
        return store.compareAndSet(snapshot, next) ? next : null;
      }
      // Only an authoritative 401 may end the session; a backend hiccup must not sign the user out.
      if (res.status === 401) store.compareAndSet(snapshot, null);
      return null;
    })().finally(() => {
      if (inflight?.from === snapshot) inflight = null;
    });
    inflight = { from: snapshot, result };
    return result;
  }

  async function authed(request: Request): Promise<Response> {
    const boundSession = currentSession();
    const retryCopy = request.clone();
    const withBearer = (req: Request, token: string | undefined) => {
      if (token) req.headers.set("authorization", `Bearer ${token}`);
      return req;
    };

    const sentToken = store.load()?.access_token;
    let res = await send(withBearer(request, sentToken));
    if (res.status === 401 && !new URL(request.url).pathname.endsWith(REFRESH_PATH)) {
      const snapshot = store.snapshot();
      // The failing request belongs to an account no longer signed in: never spend the new one's refresh token.
      if (snapshot && snapshot.sessionId === boundSession) {
        // Another request already refreshed this session while this one was in flight: just use its token.
        const next = snapshot.tokens.access_token !== sentToken ? snapshot.tokens : await refresh(snapshot);
        if (next) {
          if (currentSession() !== boundSession) throw new ApiError("invalid_token", 401);
          res = await send(withBearer(retryCopy, next.access_token));
        }
      } else if (currentSession() !== boundSession) {
        throw new ApiError("invalid_token", 401);
      }
    }
    if (!res.ok) {
      const error = await toApiError(res);
      if (new URL(request.url).pathname.startsWith(PLUGIN_ROUTE_PREFIX) && ENTITLEMENT_CODES.has(error.code)) {
        listeners.forEach((fn) => fn());
      }
      throw error;
    }
    return res;
  }

  return {
    api: createClient<paths>({ baseUrl, fetch: authed }),
    fetch: (path, init) =>
      authed(new Request(baseUrl + path, { ...init, headers: { "content-type": "application/json", ...init?.headers } })),
    onEntitlementRejected(fn) {
      listeners.add(fn);
      return () => listeners.delete(fn);
    },
  };
}
```

- [ ] **Step 4: Run the tests**

Run: `cd web && npx vitest run src/platform/http.test.ts`
Expected: PASS (7 tests). If "a retry for an account that signed out" fails, check the order of operations: the session is read *at the time of the 401*, compared with `boundSession`, and `refresh` is never called for a stale request.

- [ ] **Step 5: Gates and commit**

```bash
cd web && npm run typecheck && npm run lint && npm test
git add web && git commit -m "feat(web): authenticated fetch with session binding and single-flight refresh"
```

---

### Task 8: Theme tokens, Icon, Mascot, ScreenContent, Sheet

**Files:**
- Modify: `web/src/app/globals.css`, `web/src/app/layout.tsx`
- Create: `web/src/platform/ui/Icon.tsx`, `Mascot.tsx`, `ScreenContent.tsx`, `Sheet.tsx`, `motion.ts`, and `web/src/platform/theme.ts` (appearance: system, light or dark)
- Test: `web/src/platform/theme.test.ts`

**Interfaces:**
- Produces:
  - Tailwind colour utilities: `bg-grouped`, `bg-card`, `bg-sheet`, `bg-elevated`, `text-label`, `text-label2`, `text-outline`, `border-hairline`, `bg-tint`/`text-tint`, `bg-tint-soft`, `bg-gray-fill`, `bg-segment-thumb`, `bg-sent`, `bg-received`, `text-red`, `bg-red-soft`, `bg-frosted`, `bg-active-dot`, and `accent-{iris,teal,green,violet,sky,orange,pink,indigo}`.
  - Type utilities: `text-display-large`, `text-display-medium`, `text-display-small`, `text-headline-large`, `text-headline-medium`, `text-headline-small`, `text-title-large`, `text-title-medium`, `text-title-small`, `text-body-large`, `text-body-medium`, `text-body-small`, `text-label-large`, `text-label-medium`, `text-label-small`.
  - Radius utilities: `rounded-xs` (8), `rounded-md` (16), `rounded-lg` (24), `rounded-xl` (28), `rounded-full`.
  - `<Icon name: IconName; size?: number; className?; label?: string>`: an inline SVG in `currentColor`, mirrored when RTL and `mirror` are both set; `label` is null means decorative.
  - `<Mascot pose: "idle" | "listen" | "think" | "happy" | "present" | "rest" | "oops" | "avatar" | "avatar_think"; size: number; label?: string>`.
  - `<ScreenContent state: ScreenState<T>; onRetry; children(value: T)>`: a skeleton while loading, the mascot "oops" with the message and a retry button on error, and an inline error banner over data.
  - `<Sheet open; onOpenChange; title; children>`: a vaul drawer.
  - `motion.ts`: `fast = { duration: 0.2, ease: [0.4, 0, 0.2, 1] }`, `medium = { type: "spring", stiffness: 400, damping: 40 }`, and `rowMotion` props (initial, animate, exit, layout) for list items.
  - `type Appearance = "system" | "light" | "dark"`, `resolveTheme(appearance, prefersDark): "light" | "dark"`, and `useAppearance()`, which persists the choice in localStorage `superin.appearance` and sets `document.documentElement.dataset.theme`.

**Source of truth:**
- `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/theme/{Color,Type,Shape,Spacing,Motion}.kt`
- `.../ui/{Mascot,ScreenContent,ScreenState,Components,EditorSheet}.kt`

- [ ] **Step 1: Write the failing test.** Create `web/src/platform/theme.test.ts`:

```ts
import { expect, test } from "vitest";
import { resolveTheme } from "./theme";

test("appearance resolves like AppearanceStore", () => {
  expect(resolveTheme("system", true)).toBe("dark");
  expect(resolveTheme("system", false)).toBe("light");
  expect(resolveTheme("light", true)).toBe("light");
  expect(resolveTheme("dark", false)).toBe("dark");
});
```

- [ ] **Step 2: Run it to see it fail**

Run: `cd web && npx vitest run src/platform/theme.test.ts`
Expected: FAIL, module not found.

- [ ] **Step 3: Implement `theme.ts`**

```ts
"use client";
import { useEffect, useState } from "react";

export type Appearance = "system" | "light" | "dark";
const KEY = "superin.appearance";

export const resolveTheme = (a: Appearance, prefersDark: boolean): "light" | "dark" =>
  a === "system" ? (prefersDark ? "dark" : "light") : a;

function readAppearance(): Appearance {
  try {
    const v = localStorage.getItem(KEY);
    return v === "light" || v === "dark" ? v : "system";
  } catch {
    return "system";
  }
}

/** The Profile override over the system setting; applied as <html data-theme>. */
export function useAppearance(): [Appearance, (a: Appearance) => void] {
  const [appearance, setAppearance] = useState<Appearance>("system");
  useEffect(() => setAppearance(readAppearance()), []);
  useEffect(() => {
    const mq = matchMedia("(prefers-color-scheme: dark)");
    const apply = () => (document.documentElement.dataset.theme = resolveTheme(appearance, mq.matches));
    apply();
    mq.addEventListener("change", apply);
    return () => mq.removeEventListener("change", apply);
  }, [appearance]);
  return [
    appearance,
    (a) => {
      try {
        localStorage.setItem(KEY, a);
      } catch {}
      setAppearance(a);
    },
  ];
}
```

- [ ] **Step 4: Tokens.** Replace `web/src/app/globals.css`. Kotlin `0xAARRGGBB` becomes CSS `#RRGGBBAA`; the values below are already converted.

```css
@import "tailwindcss";

@font-face {
  font-family: "Inter";
  src: url("/fonts/Inter.ttf") format("truetype");
  font-weight: 100 900;
  font-display: swap;
}

:root {
  --c-grouped: #f4f5fa; --c-card: #ffffff; --c-sheet: #f4f5fa; --c-elevated: #ffffff;
  --c-label: #0a0a0f; --c-label2: #636368; --c-outline: #8a8a8f; --c-hairline: #00000014;
  --c-tint: #3150f5; --c-tint-soft: #3150f51a; --c-gray-fill: #7676801f; --c-segment-thumb: #ffffff;
  --c-sent: #3150f5; --c-received: #e9e9ef; --c-red: #bf1f17; --c-red-soft: #bf1f171a;
  --c-frosted: #fafafdf0; --c-active-dot: #16a34a;
  color-scheme: light;
}
:root[data-theme="dark"] {
  --c-grouped: #000000; --c-card: #1c1c1f; --c-sheet: #1c1c1f; --c-elevated: #2a2a2f;
  --c-label: #ffffff; --c-label2: #9c9ca4; --c-outline: #7a7a80; --c-hairline: #ffffff1f;
  --c-tint: #98a5ff; --c-tint-soft: #7c8dff29; --c-gray-fill: #7676803d; --c-segment-thumb: #5a5a60;
  --c-sent: #3d5afe; --c-received: #2a2a2f; --c-red: #ff7a73; --c-red-soft: #ff7a731f;
  --c-frosted: #1e1e22f0; --c-active-dot: #16a34a;
  color-scheme: dark;
}

@theme inline {
  --font-sans: "Inter", system-ui, sans-serif;
  --color-grouped: var(--c-grouped); --color-card: var(--c-card); --color-sheet: var(--c-sheet);
  --color-elevated: var(--c-elevated); --color-label: var(--c-label); --color-label2: var(--c-label2);
  --color-outline: var(--c-outline); --color-hairline: var(--c-hairline); --color-tint: var(--c-tint);
  --color-tint-soft: var(--c-tint-soft); --color-gray-fill: var(--c-gray-fill);
  --color-segment-thumb: var(--c-segment-thumb); --color-sent: var(--c-sent);
  --color-received: var(--c-received); --color-red: var(--c-red); --color-red-soft: var(--c-red-soft);
  --color-frosted: var(--c-frosted); --color-active-dot: var(--c-active-dot);
}

@theme {
  --color-accent-iris: #3150f5; --color-accent-teal: #0d9488; --color-accent-green: #16a34a;
  --color-accent-violet: #8b5cf6; --color-accent-sky: #0284c7; --color-accent-orange: #ea580c;
  --color-accent-pink: #ec4899; --color-accent-indigo: #6366f1;

  --radius-xs: 8px; --radius-md: 16px; --radius-lg: 24px; --radius-xl: 28px;

  /* Type.kt tiers: size / line height / tracking / weight. */
  --text-display-large: 57px; --text-display-large--line-height: 64px; --text-display-large--letter-spacing: -0.035em; --text-display-large--font-weight: 700;
  --text-display-medium: 45px; --text-display-medium--line-height: 52px; --text-display-medium--letter-spacing: -0.035em; --text-display-medium--font-weight: 700;
  --text-display-small: 34px; --text-display-small--line-height: 41px; --text-display-small--letter-spacing: -0.035em; --text-display-small--font-weight: 700;
  --text-headline-large: 28px; --text-headline-large--line-height: 34px; --text-headline-large--letter-spacing: -0.03em; --text-headline-large--font-weight: 700;
  --text-headline-medium: 22px; --text-headline-medium--line-height: 28px; --text-headline-medium--letter-spacing: -0.03em; --text-headline-medium--font-weight: 700;
  --text-headline-small: 20px; --text-headline-small--line-height: 25px; --text-headline-small--letter-spacing: -0.03em; --text-headline-small--font-weight: 600;
  --text-title-large: 20px; --text-title-large--line-height: 25px; --text-title-large--letter-spacing: -0.03em; --text-title-large--font-weight: 600;
  --text-title-medium: 17px; --text-title-medium--line-height: 22px; --text-title-medium--letter-spacing: -0.025em; --text-title-medium--font-weight: 600;
  --text-title-small: 15px; --text-title-small--line-height: 20px; --text-title-small--letter-spacing: -0.02em; --text-title-small--font-weight: 600;
  --text-body-large: 17px; --text-body-large--line-height: 22px; --text-body-large--letter-spacing: -0.025em; --text-body-large--font-weight: 400;
  --text-body-medium: 15px; --text-body-medium--line-height: 20px; --text-body-medium--letter-spacing: -0.02em; --text-body-medium--font-weight: 400;
  --text-body-small: 13px; --text-body-small--line-height: 18px; --text-body-small--letter-spacing: -0.01em; --text-body-small--font-weight: 400;
  --text-label-large: 15px; --text-label-large--line-height: 20px; --text-label-large--letter-spacing: -0.02em; --text-label-large--font-weight: 600;
  --text-label-medium: 13px; --text-label-medium--line-height: 18px; --text-label-medium--letter-spacing: -0.01em; --text-label-medium--font-weight: 500;
  --text-label-small: 11px; --text-label-small--line-height: 13px; --text-label-small--letter-spacing: 0em; --text-label-small--font-weight: 600;
}

html, body { height: 100%; }
body {
  background: var(--c-grouped);
  color: var(--c-label);
  font-family: var(--font-sans);
  font-optical-sizing: auto;
  -webkit-tap-highlight-color: transparent;
  overscroll-behavior: none;
}
/* iOS zooms into any input under 16px. */
input, textarea, select { font-size: max(16px, 1em); }
@media (prefers-reduced-motion: reduce) {
  *, *::before, *::after { animation-duration: 0.01ms !important; transition-duration: 0.01ms !important; }
}
```

- [ ] **Step 5: UI primitives.** Each file must implement the interface given in this task's **Interfaces** block. `Icon.tsx` reads `ICONS` from `@/generated/icons` and renders the path. It flips the y axis because the Android vector groups `translateY=960`:

```tsx
import { ICONS, type IconName } from "@/generated/icons";

export function Icon({ name, size = 24, className, label }: { name: IconName; size?: number; className?: string; label?: string }) {
  const { d, mirror } = ICONS[name];
  return (
    <svg
      viewBox="0 -960 960 960"
      width={size}
      height={size}
      className={`${mirror ? "rtl:-scale-x-100" : ""} ${className ?? ""}`}
      fill="currentColor"
      role={label ? "img" : undefined}
      aria-label={label}
      aria-hidden={label ? undefined : true}
    >
      <path d={d} />
    </svg>
  );
}
```

Port the rest from the Kotlin sources named above:
- `Mascot.tsx`: `<img src={`/mascot/${pose}.webp`}>`, sized, with `alt={label ?? ""}`.
- `ScreenContent.tsx`: animate the swap between states with `AnimatePresence`, using the `fast` transition.
- `Sheet.tsx`: a `vaul` `Drawer.Root`, with `Drawer.Content` on `bg-sheet` and top corners of `rounded-t-xl`, plus a drag handle. It respects `env(safe-area-inset-bottom)`.
- `motion.ts`: the constants listed in **Interfaces**.

- [ ] **Step 6: Layout.** Replace `web/src/app/layout.tsx`. The `viewport` export sets `viewportFit: "cover"`, and the metadata links the manifest and Apple web app tags (the manifest itself comes in Task 11):

```tsx
import type { Metadata, Viewport } from "next";
import "./globals.css";

export const metadata: Metadata = {
  title: "Superin",
  manifest: "/manifest.webmanifest",
  appleWebApp: { capable: true, statusBarStyle: "black-translucent", title: "Superin" },
  icons: { apple: "/apple-touch-icon.png" },
};

export const viewport: Viewport = {
  width: "device-width",
  initialScale: 1,
  viewportFit: "cover",
  themeColor: [
    { media: "(prefers-color-scheme: light)", color: "#f4f5fa" },
    { media: "(prefers-color-scheme: dark)", color: "#000000" },
  ],
};

export default function RootLayout({ children }: { children: React.ReactNode }) {
  return (
    <html suppressHydrationWarning>
      <body>{children}</body>
    </html>
  );
}
```

- [ ] **Step 7: Run tests, gates and build**

```bash
cd web && npm run typecheck && npm run lint && npm test && npm run build
```
Expected: all pass.

- [ ] **Step 8: Commit**

```bash
git add web && git commit -m "feat(web): flat-frosted theme tokens, icons, mascot, screen and sheet primitives"
```

---

### Task 9: Google sign-in (redirect flow) and AuthService

**Files:**
- Create: `web/src/shell/auth/google.ts`, `web/src/shell/auth/authService.ts`, `web/src/shell/auth/identity.ts`
- Test: `web/src/shell/auth/google.test.ts`, `web/src/shell/auth/authService.test.ts`

**Interfaces:**
- Consumes: `Http` (Task 7), `TokenStore` (Task 6).
- Produces:
  - `googleAuthUrl({ clientId, redirectUri, state, nonce }): string`
  - `startGoogleSignIn(clientId: string, storage?: Storage): void`, which stores `{state, nonce}` under localStorage `superin.oauth` and calls `location.assign`
  - `consumeGoogleRedirect(hash: string, storage?: Storage): { idToken: string; claims: IdClaims } | { error: "cancelled" | "failed" } | null`. It returns null when the hash is not a Google redirect. It verifies `state` and the token's `nonce`, and removes `superin.oauth`.
  - `decodeClaims(idToken: string): IdClaims`, where `IdClaims = { name?: string; email?: string; given_name?: string; nonce?: string }`
  - `class AuthService { constructor(http: Http, store: TokenStore, hooks: { beforeLogout(): Promise<void> }); signInWithGoogle(idToken: string): Promise<void>; logout(): Promise<void>; deleteAccount(): Promise<void> }`
  - `type UserIdentity = { displayName?: string; email?: string; givenName?: string }`, with `saveIdentity(i)`, `loadIdentity(): UserIdentity | null` and `clearIdentity()` (localStorage `superin.identity`)

**Source of truth:** `app/src/main/kotlin/com/superin/app/auth/{AuthService,AuthViewModel,UserIdentityStore}.kt`.

- [ ] **Step 1: Write the failing tests.** Create `web/src/shell/auth/google.test.ts`:

```ts
import { expect, test } from "vitest";
import { consumeGoogleRedirect, decodeClaims, googleAuthUrl } from "./google";

const memStorage = (): Storage => {
  const m = new Map<string, string>();
  return {
    get length() { return m.size; },
    clear: () => m.clear(),
    getItem: (k) => m.get(k) ?? null,
    key: (i) => [...m.keys()][i] ?? null,
    removeItem: (k) => void m.delete(k),
    setItem: (k, v) => void m.set(k, v),
  };
};
const b64url = (o: object) => Buffer.from(JSON.stringify(o)).toString("base64url");
const token = (claims: object) => `${b64url({ alg: "RS256" })}.${b64url(claims)}.sig`;

test("the auth URL asks for an id_token with state and nonce", () => {
  const url = new URL(googleAuthUrl({ clientId: "cid", redirectUri: "https://x.test/", state: "s", nonce: "n" }));
  expect(url.origin + url.pathname).toBe("https://accounts.google.com/o/oauth2/v2/auth");
  expect(url.searchParams.get("response_type")).toBe("id_token");
  expect(url.searchParams.get("scope")).toBe("openid email profile");
  expect(url.searchParams.get("nonce")).toBe("n");
});

test("a matching redirect yields the token and its claims, once", () => {
  const s = memStorage();
  s.setItem("superin.oauth", JSON.stringify({ state: "s", nonce: "n" }));
  const idToken = token({ nonce: "n", email: "a@b.c", name: "A B", given_name: "A" });
  const got = consumeGoogleRedirect(`#state=s&id_token=${idToken}`, s);
  expect(got).toEqual({ idToken, claims: expect.objectContaining({ email: "a@b.c", given_name: "A" }) });
  expect(s.getItem("superin.oauth")).toBeNull();
});

test("wrong state or nonce fails; a cancelled consent is not an error", () => {
  const s = memStorage();
  s.setItem("superin.oauth", JSON.stringify({ state: "s", nonce: "n" }));
  expect(consumeGoogleRedirect(`#state=evil&id_token=${token({ nonce: "n" })}`, s)).toEqual({ error: "failed" });
  s.setItem("superin.oauth", JSON.stringify({ state: "s", nonce: "n" }));
  expect(consumeGoogleRedirect(`#state=s&id_token=${token({ nonce: "x" })}`, s)).toEqual({ error: "failed" });
  s.setItem("superin.oauth", JSON.stringify({ state: "s", nonce: "n" }));
  expect(consumeGoogleRedirect("#state=s&error=access_denied", s)).toEqual({ error: "cancelled" });
});

test("an ordinary route hash is not a redirect", () => {
  expect(consumeGoogleRedirect("#/chat", memStorage())).toBeNull();
});

test("claims decode UTF-8 names", () => {
  expect(decodeClaims(token({ name: "Nguyễn Linh" })).name).toBe("Nguyễn Linh");
});
```

Create `web/src/shell/auth/authService.test.ts`:

```ts
import { expect, test } from "vitest";
import { createHttp } from "@/platform/http";
import { TokenStore, type Kv, type TokenPair } from "@/platform/session";
import { AuthService } from "./authService";

const memKv = (): Kv => {
  const m = new Map<string, unknown>();
  return { get: async (k) => m.get(k), set: async (k, v) => void m.set(k, v), del: async (k) => void m.delete(k) };
};
const pair = { access_token: "a", refresh_token: "r", user_id: "u" } as TokenPair;

async function setup(handler: (req: Request) => Response) {
  const store = await TokenStore.open(memKv());
  const calls: string[] = [];
  const http = createHttp({
    baseUrl: "https://api.test",
    store,
    fetchImpl: async (req) => {
      calls.push(`${req.method} ${new URL(req.url).pathname}`);
      return handler(req);
    },
  });
  const order: string[] = [];
  const auth = new AuthService(http, store, { beforeLogout: async () => void order.push("beforeLogout") });
  return { store, calls, auth, order };
}

test("sign-in posts the id token and stores the pair", async () => {
  const { auth, store, calls } = await setup(() => Response.json(pair));
  await auth.signInWithGoogle("idt");
  expect(calls).toEqual(["POST /v1/auth/google"]);
  expect(store.load()).toEqual(pair);
});

test("logout runs beforeLogout, revokes the refresh token, and clears even when the server fails", async () => {
  const { auth, store, calls, order } = await setup((req) =>
    req.url.endsWith("/google") ? Response.json(pair) : new Response("", { status: 503 }),
  );
  await auth.signInWithGoogle("idt");
  await auth.logout();
  expect(order).toEqual(["beforeLogout"]);
  expect(calls).toContain("POST /v1/auth/logout");
  expect(store.isSignedIn()).toBe(false);
});
```

- [ ] **Step 2: Run them to see them fail**

Run: `cd web && npx vitest run src/shell/auth`
Expected: FAIL, modules not found.

- [ ] **Step 3: Implement.** Create `web/src/shell/auth/google.ts`:

```ts
const AUTH = "https://accounts.google.com/o/oauth2/v2/auth";
const KEY = "superin.oauth";

export type IdClaims = { name?: string; email?: string; given_name?: string; nonce?: string };

export function googleAuthUrl(o: { clientId: string; redirectUri: string; state: string; nonce: string }): string {
  const q = new URLSearchParams({
    client_id: o.clientId,
    redirect_uri: o.redirectUri,
    response_type: "id_token",
    scope: "openid email profile",
    state: o.state,
    nonce: o.nonce,
    prompt: "select_account",
  });
  return `${AUTH}?${q}`;
}

/**
 * Same-window redirect, not the GIS popup: an iOS home-screen app loses popups' postMessage, and a
 * static site cannot receive GIS's redirect-mode POST. Google returns the id_token in the fragment.
 */
export function startGoogleSignIn(clientId: string, storage: Storage = localStorage): void {
  const state = crypto.randomUUID();
  const nonce = crypto.randomUUID();
  storage.setItem(KEY, JSON.stringify({ state, nonce }));
  location.assign(googleAuthUrl({ clientId, redirectUri: `${location.origin}/`, state, nonce }));
}

export function decodeClaims(idToken: string): IdClaims {
  const part = idToken.split(".")[1] ?? "";
  const bytes = Uint8Array.from(atob(part.replace(/-/g, "+").replace(/_/g, "/")), (c) => c.charCodeAt(0));
  return JSON.parse(new TextDecoder().decode(bytes)) as IdClaims;
}

export function consumeGoogleRedirect(
  hash: string,
  storage: Storage = localStorage,
): { idToken: string; claims: IdClaims } | { error: "cancelled" | "failed" } | null {
  const q = new URLSearchParams(hash.replace(/^#/, ""));
  if (!q.has("id_token") && !q.has("error")) return null;
  const saved = storage.getItem(KEY);
  storage.removeItem(KEY);
  const expected = saved ? (JSON.parse(saved) as { state: string; nonce: string }) : null;
  if (q.get("error") === "access_denied") return { error: "cancelled" };
  const idToken = q.get("id_token");
  if (!expected || !idToken || q.get("state") !== expected.state) return { error: "failed" };
  try {
    const claims = decodeClaims(idToken);
    return claims.nonce === expected.nonce ? { idToken, claims } : { error: "failed" };
  } catch {
    return { error: "failed" };
  }
}
```

Create `web/src/shell/auth/authService.ts`:

```ts
import type { Http } from "@/platform/http";
import type { TokenPair, TokenStore } from "@/platform/session";

/** AuthService.kt: sign-in stores the pair; logout always ends the local session, server or not. */
export class AuthService {
  constructor(
    private http: Http,
    private store: TokenStore,
    private hooks: { beforeLogout(): Promise<void> },
  ) {}

  async signInWithGoogle(idToken: string): Promise<void> {
    const res = await this.http.fetch("/v1/auth/google", { method: "POST", body: JSON.stringify({ id_token: idToken }) });
    this.store.save((await res.json()) as TokenPair);
  }

  async logout(): Promise<void> {
    const session = this.store.snapshot();
    try {
      await this.hooks.beforeLogout();
    } catch {}
    try {
      if (session) {
        await this.http.fetch("/v1/auth/logout", {
          method: "POST",
          body: JSON.stringify({ refresh_token: session.tokens.refresh_token }),
        });
      }
    } catch {
    } finally {
      if (session) this.store.clearSession(session);
    }
  }

  async deleteAccount(): Promise<void> {
    const session = this.store.snapshot();
    await this.http.fetch("/v1/account", { method: "DELETE" });
    if (session) this.store.clearSession(session);
  }
}
```

Create `web/src/shell/auth/identity.ts`:

```ts
export type UserIdentity = { displayName?: string; email?: string; givenName?: string };
const KEY = "superin.identity";

export function saveIdentity(i: UserIdentity): void {
  try { localStorage.setItem(KEY, JSON.stringify(i)); } catch {}
}
export function loadIdentity(): UserIdentity | null {
  try { return JSON.parse(localStorage.getItem(KEY) ?? "null") as UserIdentity | null; } catch { return null; }
}
export function clearIdentity(): void {
  try { localStorage.removeItem(KEY); } catch {}
}
```

- [ ] **Step 4: Run the tests**

Run: `cd web && npx vitest run src/shell/auth`
Expected: PASS.

- [ ] **Step 5: Gates and commit**

```bash
cd web && npm run typecheck && npm run lint && npm test
git add web && git commit -m "feat(web): Google redirect sign-in and AuthService"
```

---

### Task 10: Shell — hash router, services, gates, tab bar, Intro, SignIn, minimal Profile

**Files:**
- Create: `web/src/shell/router.ts`, `web/src/shell/router.test.ts`, `web/src/shell/services.ts`, `web/src/shell/Shell.tsx`, `web/src/shell/CapsuleTabBar.tsx`, `web/src/shell/auth/IntroScreen.tsx`, `web/src/shell/auth/SignInScreen.tsx`, `web/src/shell/profile/ProfileScreen.tsx`, `web/src/platform/AppEntry.ts`
- Modify: `web/src/app/page.tsx`

**Interfaces:**
- Produces:
  - `parseRoute(hash: string): string`, which strips `#/` and defaults to `"chat"`
  - `navigate(route: string, opts?: { replace?: boolean }): void`, `back(): void`, `useRoute(): string`
  - `getServices(): Promise<Services>`, a memoised singleton, where `Services = { store: TokenStore; http: Http; auth: AuthService; chat: ChatController }`. `chat` is added in Task 13; until then `Services` has no `chat`.
  - `type TabRoute = "chat" | "store" | "apps" | "profile"`, and `TABS: { route: TabRoute; labelKey: string; icon: IconName; iconSelected: IconName }[]`. This plan ships **chat and profile only**; plan 2 adds store and apps to the array.
  - `AppEntry.ts`:
    - `interface AppEntry { appId: string; titleKey: string; icon: IconName; accent: Accent; toolLabel?(tool: string): string | null; notification?(data: Record<string, string>): { titleKey: string; bodyKey: string; bodyArgs: string[]; route: string } | null; ChatCard?: ComponentType<ChatCardProps>; Content: ComponentType<{ params: Record<string, string> }> }`
    - `export const BUNDLED: readonly AppEntry[] = []`, empty in this plan
    - `type Accent = "iris" | "teal" | "green" | "violet" | "sky" | "orange" | "pink" | "indigo"`

**Source of truth:**
- `app/src/main/kotlin/com/superin/app/{MainActivity.kt (gates, lines 130–280), CapsuleTabBar.kt}`
- `app/src/main/kotlin/com/superin/app/auth/{IntroScreen.kt, SignInScreen.kt, IntroStore.kt}`
- `app/src/main/kotlin/com/superin/app/ProfileScreen.kt`: only its header (identity) and the Sign out row in this plan
- Strings: reuse the Android keys; read the names in those files.

- [ ] **Step 1: Write the failing router test.** Create `web/src/shell/router.test.ts`:

```ts
import { expect, test } from "vitest";
import { parseRoute } from "./router";

test("hash routes", () => {
  expect(parseRoute("")).toBe("chat");
  expect(parseRoute("#/")).toBe("chat");
  expect(parseRoute("#/profile")).toBe("profile");
  expect(parseRoute("#/apps/todo?params=abc")).toBe("apps/todo?params=abc");
});
```

- [ ] **Step 2: Run it to see it fail**, then implement `web/src/shell/router.ts`:

```ts
"use client";
import { useSyncExternalStore } from "react";

export const parseRoute = (hash: string): string => hash.replace(/^#\/?/, "") || "chat";

const subscribe = (fn: () => void) => {
  addEventListener("hashchange", fn);
  return () => removeEventListener("hashchange", fn);
};

export const useRoute = (): string => useSyncExternalStore(subscribe, () => parseRoute(location.hash), () => "chat");

/** Tabs replace (back leaves the app, as on Android); details push. */
export function navigate(route: string, opts: { replace?: boolean } = {}): void {
  const url = `#/${route}`;
  if (opts.replace) {
    history.replaceState(null, "", url);
    dispatchEvent(new HashChangeEvent("hashchange"));
  } else {
    location.hash = url;
  }
}

export const back = (): void => history.back();
```

Run: `cd web && npx vitest run src/shell/router.test.ts`
Expected: PASS.

- [ ] **Step 3: Services singleton.** Create `web/src/shell/services.ts`:

```ts
import { createHttp, type Http } from "@/platform/http";
import { TokenStore, idbKv } from "@/platform/session";
import { AuthService } from "./auth/authService";

export type Services = { store: TokenStore; http: Http; auth: AuthService };

let services: Promise<Services> | null = null;

export function getServices(): Promise<Services> {
  services ??= (async () => {
    const store = await TokenStore.open(idbKv);
    const http = createHttp({ baseUrl: process.env.NEXT_PUBLIC_API_BASE_URL!, store });
    const auth = new AuthService(http, store, { beforeLogout: async () => {} });
    return { store, http, auth };
  })();
  return services;
}
```

- [ ] **Step 4: Shell and screens.** Implement `Shell.tsx`.

  Boot sequence:
  1. Run `consumeGoogleRedirect(location.hash)` before the first render.
     - On `{idToken, claims}`: call `auth.signInWithGoogle(idToken)` and `saveIdentity({ displayName: claims.name, email: claims.email, givenName: claims.given_name })`, then `navigate("chat", { replace: true })`. On a thrown error, show `toUserMessage(e)` on the SignIn screen.
     - On `{error: "failed"}`: show `sign_in_google_failed`. On `"cancelled"`: show nothing.
  2. Wrap everything in `I18nProvider` with `makeTranslator(pickLocale(navigator.languages))`.
  3. Signed out:
     - `IntroScreen` while `localStorage["superin.introSeen"]` is unset; its finish button sets the key.
     - Then `SignInScreen`; its button calls `startGoogleSignIn(process.env.NEXT_PUBLIC_GOOGLE_CLIENT_ID!)`.
  4. Signed in: the current tab's screen inside a full-height column. `CapsuleTabBar` floats at the bottom over a `bg-frosted` capsule with a `border-hairline` edge, and `padding-bottom: env(safe-area-inset-bottom)`.

  Rules:
  - Signed-in state comes from `useSyncExternalStore(store.subscribe, store.isSignedIn)`.
  - Tab taps use `navigate(route, { replace: true })`.
  - An unknown route renders the Chat tab.
  - Every swap between gate and shell, and between tabs, uses `AnimatePresence` with `fast`.

  `ProfileScreen` in this plan shows:
  - The identity (name and email from `loadIdentity()`) in the large-title style.
  - The appearance selector (System, Light, Dark) bound to `useAppearance()`.
  - A Sign out row that calls `auth.logout()`, then `clearIdentity()`.

  Chat's tab content is a `ScreenContent` showing `{kind: "loading"}` until Task 15 replaces it. That is the only interim UI, and it disappears within this plan.

  Replace `web/src/app/page.tsx`:

```tsx
"use client";
import dynamic from "next/dynamic";

// The shell reads location, IndexedDB and matchMedia: client-only, never prerendered with data.
const Shell = dynamic(() => import("@/shell/Shell"), { ssr: false });

export default function Page() {
  return <Shell />;
}
```

- [ ] **Step 5: Look at it in the browser pane.** Run `cd web && npm run dev`, open `http://localhost:3000` in the Browser pane, and resize to the mobile preset (375×812). Check that:
  - The Intro shows, and its button leads to SignIn.
  - Light and dark both render; switch via `resize_window colorScheme`.
  - Nothing overflows horizontally.

  The Google button needs `http://localhost:3000/` registered as a redirect URI first (Task 11, Step 2). Without it, Google shows `redirect_uri_mismatch`; that is expected at this step.

- [ ] **Step 6: Gates and commit**

```bash
cd web && npm run typecheck && npm run lint && npm test && npm run build
git add web && git commit -m "feat(web): shell with hash routing, intro and sign-in gates, tab bar, minimal profile"
```

---

### Task 11: PWA manifest, CSP, Vercel deploy, iPhone sign-in check

**Files:**
- Create: `web/public/manifest.webmanifest`, `web/public/icon-192.png`, `web/public/icon-512.png`, `web/public/apple-touch-icon.png`, `web/vercel.json`

**Interfaces:**
- Produces: a live HTTPS origin, which this plan calls `$WEB_ORIGIN` (for example `https://superin-web.vercel.app`). Later plans need it.

- [ ] **Step 1: Icons and manifest.** Generate the PNG icons from the Android launcher icon:
  - Use `app/src/main/res/mipmap-xxxhdpi/` as the source; take the largest foreground and background layers there.
  - Composite onto the solid background. iOS ignores transparency and adds its own rounding.
  - Write 192, 512 and 180 (apple-touch) sizes with Pillow:
    `uv run python -c "from PIL import Image; ..."`.
    Pillow is already a dev dependency if `design/mascot/process.py` imports it; otherwise `uv run --with pillow python ...`.

  Create `web/public/manifest.webmanifest`:

```json
{
  "name": "Superin",
  "short_name": "Superin",
  "start_url": "/#/chat",
  "scope": "/",
  "display": "standalone",
  "background_color": "#f4f5fa",
  "theme_color": "#f4f5fa",
  "icons": [
    { "src": "/icon-192.png", "sizes": "192x192", "type": "image/png" },
    { "src": "/icon-512.png", "sizes": "512x512", "type": "image/png", "purpose": "any maskable" }
  ]
}
```

  Create `web/vercel.json`:

```json
{
  "headers": [
    {
      "source": "/(.*)",
      "headers": [
        {
          "key": "Content-Security-Policy",
          "value": "default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; font-src 'self'; connect-src 'self' https://superin-api.rinkuzu.app; frame-ancestors 'none'; base-uri 'self'; form-action 'self' https://accounts.google.com"
        },
        { "key": "Referrer-Policy", "value": "no-referrer" },
        { "key": "X-Content-Type-Options", "value": "nosniff" }
      ]
    }
  ]
}
```

  `'unsafe-inline'` on scripts is required: the static export inlines its bootstrap scripts. That trade is recorded in the spec §4.

- [ ] **Step 2: Owner's one-time setup.** STOP and ask the owner to do the following, then wait for their confirmation:
  1. Create a Vercel project from the GitHub repo:
     - Root Directory `web`, framework Next.js.
     - Env vars `NEXT_PUBLIC_API_BASE_URL` and `NEXT_PUBLIC_GOOGLE_CLIENT_ID`, with the values from `web/.env.example`.
     - Report the production domain (`$WEB_ORIGIN`).
  2. In GCP project `superin-507610` → Credentials → the Web client `497645582952-2aes…`:
     - Add `$WEB_ORIGIN` and `http://localhost:3000` to **Authorized JavaScript origins**.
     - Add `$WEB_ORIGIN/` and `http://localhost:3000/` to **Authorized redirect URIs**.
  3. Add `SUPERIN_CORS_ORIGINS=["$WEB_ORIGIN","http://localhost:3000"]` to the prod server env, then restart the API. The owner may ask Claude to do this over SSH, following the deploy recipe in memory; that is a separate approval.

- [ ] **Step 3: Gates, commit, push.** Pushing master deploys both the server workflows (unaffected, since there are no server paths) and Vercel.

```bash
cd web && npm run typecheck && npm run lint && npm test && npm run build
git add web && git commit -m "feat(web): PWA manifest, icons and CSP for Vercel"
git push origin master
```

- [ ] **Step 4: Verify the deploy from here**

```bash
curl -sI "$WEB_ORIGIN/" | grep -i -E "^HTTP|content-security-policy"
curl -s -o /dev/null -w "%{http_code}\n" -H "Origin: $WEB_ORIGIN" -X OPTIONS https://superin-api.rinkuzu.app/v1/store/apps -H "Access-Control-Request-Method: GET" -H "Access-Control-Request-Headers: authorization"
```
Expected: `HTTP/2 200` with the CSP header, and `200` on the CORS preflight.

- [ ] **Step 5: iPhone checkpoint (owner).** Ask the owner to do the following on their iPhone:
  1. Open `$WEB_ORIGIN` in Safari, then Share → Add to Home Screen.
  2. Open it from the home screen and sign in with Google.
  3. Land on the shell, check Profile, and sign out.

  Ask for screenshots if anything looks off. **Do not start Task 12 until the owner confirms sign-in works in the installed PWA.** If the redirect flow fails in standalone mode, stop and bring it back to the owner with what was observed. That is a design change.

---

### Task 12: Chat SSE reader and ChatApi (`ChatApi.kt` port)

**Files:**
- Create: `web/src/shell/chat/sse.ts`, `web/src/shell/chat/chatApi.ts`
- Test: `web/src/shell/chat/sse.test.ts`

**Interfaces:**
- Consumes: `Http` (Task 7), `ChatStreamTruncatedError` (Task 5), and `components["schemas"]` `ChatEvent`, `ChatRequest`, `ConversationPage`, `MessagePage`, `ReportRequest`.
- Produces:
  - `chatEvents(body: ReadableStream<Uint8Array>): AsyncGenerator<ChatEvent>`. It yields every known event, reads past a terminal event to EOF, skips unknown types and unparseable lines, and throws `ChatStreamTruncatedError` at EOF if no `done` or `error` was seen.
  - `interface ChatApi { send(message: string, conversationId: string | null, clientMessageId: string): AsyncIterable<ChatEvent>; conversations(cursor?: string | null, limit?: number): Promise<ConversationPage>; messages(conversationId: string, cursor?: string | null, limit?: number): Promise<MessagePage>; deleteConversation(id: string): Promise<void>; report(messageId: string, reason: ReportRequest["reason"], note: string | null): Promise<void> }`
  - `createChatApi(http: Http): ChatApi`. Each request carries `timezone` from `Intl.DateTimeFormat().resolvedOptions().timeZone`, and `clock` is `"24h"` unless `resolvedOptions().hourCycle` is `h11` or `h12`.

- [ ] **Step 1: Write the failing tests.** Create `web/src/shell/chat/sse.test.ts`:

```ts
import { expect, test } from "vitest";
import { ChatStreamTruncatedError } from "@/platform/errors";
import { chatEvents } from "./sse";

const stream = (...chunks: string[]) =>
  new ReadableStream<Uint8Array>({
    start(c) {
      chunks.forEach((s) => c.enqueue(new TextEncoder().encode(s)));
      c.close();
    },
  });
const collect = async (s: ReadableStream<Uint8Array>) => {
  const out = [];
  for await (const e of chatEvents(s)) out.push(e);
  return out;
};

test("data lines become events, split across chunks, pings ignored", async () => {
  const events = await collect(
    stream(': ping\n\ndata: {"type":"te', 'xt","text":"Hi"}\n\n', 'data: {"type":"done","conversation_id":"c1"}\n\n'),
  );
  expect(events.map((e) => e.type)).toEqual(["text", "done"]);
  expect(events[0].text).toBe("Hi");
});

test("unknown types and bad JSON are skipped, not fatal", async () => {
  const events = await collect(stream('data: {"type":"hologram"}\n', "data: {not json\n", 'data: {"type":"done"}\n'));
  expect(events.map((e) => e.type)).toEqual(["done"]);
});

test("EOF without done or error is a truncated stream", async () => {
  await expect(collect(stream('data: {"type":"text","text":"x"}\n'))).rejects.toBeInstanceOf(ChatStreamTruncatedError);
});

test("an error event is terminal too", async () => {
  const events = await collect(stream('data: {"type":"error","error_code":"llm_unavailable"}\n'));
  expect(events[0]).toMatchObject({ type: "error", error_code: "llm_unavailable" });
});

test("CRLF line endings work", async () => {
  const events = await collect(stream('data: {"type":"done"}\r\n\r\n'));
  expect(events).toHaveLength(1);
});
```

- [ ] **Step 2: Run them to see them fail**

Run: `cd web && npx vitest run src/shell/chat/sse.test.ts`
Expected: FAIL, module not found.

- [ ] **Step 3: Implement.** Create `web/src/shell/chat/sse.ts`:

```ts
import type { components } from "@/generated/api";
import { ChatStreamTruncatedError } from "@/platform/errors";

export type ChatEvent = components["schemas"]["ChatEvent"];

// A Record over the generated union: a new event type in the schema fails typecheck here, on purpose.
const KNOWN: Record<ChatEvent["type"], true> = {
  text: true, tool_started: true, tool_finished: true, card: true, app_suggestion: true, done: true, error: true,
};

/**
 * One `data:` line per event, no multi-line events, no ids, no reconnection (server/agent/protocol.py).
 * Reads to EOF past the terminal event; the contract only obliges noticing EOF without one.
 */
export async function* chatEvents(body: ReadableStream<Uint8Array>): AsyncGenerator<ChatEvent> {
  const reader = body.pipeThrough(new TextDecoderStream()).getReader();
  let buffer = "";
  let terminal = false;
  const parse = (line: string): ChatEvent | null => {
    if (!line.startsWith("data:")) return null;
    try {
      const event = JSON.parse(line.slice(5).trim()) as ChatEvent;
      return event && Object.hasOwn(KNOWN, event.type) ? event : null;
    } catch {
      return null;
    }
  };
  for (;;) {
    const { value, done } = await reader.read();
    if (value) buffer += value;
    const lines = buffer.split(/\r?\n/);
    buffer = done ? "" : lines.pop()!;
    for (const line of lines) {
      const event = parse(line);
      if (!event) continue;
      if (event.type === "done" || event.type === "error") terminal = true;
      yield event;
    }
    if (done) break;
  }
  if (!terminal) throw new ChatStreamTruncatedError();
}
```

Create `web/src/shell/chat/chatApi.ts`:

```ts
import type { components } from "@/generated/api";
import { must, type Http } from "@/platform/http";
import { chatEvents, type ChatEvent } from "./sse";

type S = components["schemas"];
export type ConversationPage = S["ConversationPage"];
export type MessagePage = S["MessagePage"];
export type ReportReason = S["ReportRequest"]["reason"];

export interface ChatApi {
  send(message: string, conversationId: string | null, clientMessageId: string): AsyncIterable<ChatEvent>;
  conversations(cursor?: string | null, limit?: number): Promise<ConversationPage>;
  messages(conversationId: string, cursor?: string | null, limit?: number): Promise<MessagePage>;
  deleteConversation(id: string): Promise<void>;
  report(messageId: string, reason: ReportReason, note: string | null): Promise<void>;
}

const clock = (): "12h" | "24h" => {
  const hc = new Intl.DateTimeFormat(undefined, { hour: "numeric" }).resolvedOptions().hourCycle;
  return hc === "h11" || hc === "h12" ? "12h" : "24h";
};

export function createChatApi(http: Http): ChatApi {
  return {
    async *send(message, conversationId, clientMessageId) {
      const res = await http.fetch("/v1/chat", {
        method: "POST",
        headers: { accept: "text/event-stream" },
        body: JSON.stringify({
          message,
          conversation_id: conversationId,
          timezone: Intl.DateTimeFormat().resolvedOptions().timeZone,
          clock: clock(),
          client_message_id: clientMessageId,
        }),
      });
      yield* chatEvents(res.body!);
    },
    conversations: (cursor, limit) =>
      must(http.api.GET("/v1/conversations", { params: { query: { cursor: cursor ?? undefined, limit } } })),
    messages: (id, cursor, limit) =>
      must(
        http.api.GET("/v1/conversations/{conversation_id}/messages", {
          params: { path: { conversation_id: id }, query: { cursor: cursor ?? undefined, limit } },
        }),
      ),
    deleteConversation: async (id) => {
      await http.api.DELETE("/v1/conversations/{conversation_id}", { params: { path: { conversation_id: id } } });
    },
    report: async (messageId, reason, note) => {
      await http.api.POST("/v1/chat/messages/{message_id}/report", {
        params: { path: { message_id: messageId } },
        body: { reason, note },
      });
    },
  };
}
```

Check the path-parameter names (`conversation_id`, `message_id`) against `web/src/generated/api.d.ts`; typecheck fails if they differ, so fix them to the generated names.

- [ ] **Step 4: Run tests and typecheck**

Run: `cd web && npx vitest run src/shell/chat/sse.test.ts && npm run typecheck`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
cd web && npm run lint && npm test
git add web && git commit -m "feat(web): chat SSE reader and ChatApi"
```

---

### Task 13: ChatController (`ChatViewModel.kt` port)

**Files:**
- Create: `web/src/shell/chat/chatLogic.ts`, `web/src/shell/chat/ChatController.ts`
- Test: `web/src/shell/chat/chatLogic.test.ts`, `web/src/shell/chat/ChatController.test.ts`
- Modify: `web/src/shell/services.ts` (add `chat: new ChatController(createChatApi(http))`, and set `beforeLogout` to also call `chat.signOut()`)

**Interfaces:**
- Consumes: `ChatApi` (Task 12), `ApiError` and `toUserMessage` (Task 5), `ScreenState` and `failing` (Task 5), `serverTimeMillis` (Task 5).
- Produces, in `chatLogic.ts`:
  - `type ToolStep = { tool: string; ok: boolean | null }`
  - `resolveStep(steps, tool, ok): ToolStep[]`, `failUnresolvedSteps(steps): ToolStep[]`, `joinReplyChunk(existing, chunk): string`
  - `chatErrorMessage(code: string | null | undefined): UserMessage`
  - `type ChatMessage = { text: string; fromUser: boolean; id: string | null; displayKey: string; cards: ChatCard[]; steps: ToolStep[]; suggestedApps: string[]; at: number }`
  - `toChatMessage(m: MessageOut): ChatMessage`
  - `type ConversationRow = { id: string; title: string | null; updatedAtMillis: number }`
  - `type ChatHistoryContent = { items: ConversationRow[]; nextCursor: string | null }`
  - `type ChatUiState`, with the same fields as Kotlin's `ChatUiState` and the same defaults, exported as `INITIAL_CHAT_STATE`
- Produces, in `ChatController.ts`:
  - `class ChatController { constructor(api: ChatApi, opts?: { now?: () => number; delay?: (ms: number) => Promise<void>; uuid?: () => string }) }`
  - Methods: `getState(): ChatUiState`, `subscribe(fn): () => void`, `send(text)`, `retry()`, `openHistory()`, `closeHistory()`, `loadMoreHistory()`, `deleteConversation(id)`, `loadConversation(id)`, `loadOlderMessages()`, `newConversation()`, `dismissSuggestion(appId)`, `clearError()`, `report(messageId, reason, note)`, `clearNotice()`, `requestComposerFocus()`, `requestPrompt(text, sendNow)`, `consumePrefill()`, `composerFocusHandled()`, `clearQuota()`, `signOut()`
  - `useChatState(c: ChatController): ChatUiState`, through `useSyncExternalStore`

**Source of truth:** `app/src/main/kotlin/com/superin/app/chat/ChatViewModel.kt`. Port it **line for line**; every rule in its KDoc applies. In particular:
- One turn at a time.
- `send` clears `error`, `retryable` and the quota flags in the same update that adds the user bubble.
- A `quota_exceeded` refusal sets `quotaExhausted` and `quotaResetsAt`; an unparseable `resets_at` gives null.
- A dropped stream (any non-`ApiError`) is re-attached **once**, quietly: drop the half-drawn reply, wait 1000 ms, then send the same key to the turn's own conversation. A second failure sets `retryable` and `failedTurn`.
- A refusal (`ApiError`) is never re-attached and offers no retry.
- `conversationGeneration` guards every write from a turn or load that outlived its conversation.
- `finally` always clears `streaming` and fails unresolved steps in the turn's own bubble.
- `signOut` aborts the turn in flight. On the web this is an `AbortController` per turn, whose signal is checked before every state write, plus a generation bump. It then resets to `INITIAL_CHAT_STATE`.

The Kotlin `viewModelScope` becomes plain async functions. Cancellation becomes the generation check plus a `cancelled` flag per turn; nothing can be cancelled mid-`await` on the web, so every write after an `await` checks the guard first.

- [ ] **Step 1: Write the failing logic tests.** Create `web/src/shell/chat/chatLogic.test.ts`:

```ts
import { expect, test } from "vitest";
import { chatErrorMessage, failUnresolvedSteps, joinReplyChunk, resolveStep, toChatMessage } from "./chatLogic";

test("joinReplyChunk puts a paragraph break between rounds", () => {
  expect(joinReplyChunk("", "a")).toBe("a");
  expect(joinReplyChunk("a", "")).toBe("a");
  expect(joinReplyChunk("a.", "b")).toBe("a.\n\nb");
});

test("the same tool called twice resolves in order; unknown tools change nothing", () => {
  const steps = [{ tool: "todo.add", ok: null }, { tool: "todo.add", ok: null }];
  const once = resolveStep(steps, "todo.add", true);
  expect(once).toEqual([{ tool: "todo.add", ok: true }, { tool: "todo.add", ok: null }]);
  expect(resolveStep(once, "nope", true)).toBe(once);
});

test("unresolved steps fail when a turn ends", () => {
  expect(failUnresolvedSteps([{ tool: "a", ok: null }, { tool: "b", ok: true }])).toEqual([
    { tool: "a", ok: false },
    { tool: "b", ok: true },
  ]);
});

test("stream error codes map to their own messages; internal_error and unknown fall back", () => {
  expect(chatErrorMessage("llm_unavailable").key).toBe("chat_error_llm_unavailable");
  expect(chatErrorMessage("conversation_not_found").key).toBe("chat_error_conversation_gone");
  expect(chatErrorMessage("turn_limit_exceeded").key).toBe("chat_error_too_many_steps");
  expect(chatErrorMessage("turn_persist_failed").key).toBe("chat_error_not_saved");
  expect(chatErrorMessage("turn_lost").key).toBe("chat_error_lost");
  expect(chatErrorMessage("internal_error").key).toBe("superin_error_server_down");
  expect(chatErrorMessage("whatever").key).toBe("superin_error_server_down");
});

test("a stored message takes its role, stamp, cards and steps from the server", () => {
  const m = toChatMessage({
    id: "m1", role: "assistant", content: "hi", created_at: "2026-10-19T10:00:00+00:00",
    tool_calls: [{ tool: "todo.add", ok: true }], cards: [], suggested_apps: ["notes"],
  } as never);
  expect(m).toMatchObject({ id: "m1", fromUser: false, at: Date.UTC(2026, 9, 19, 10), steps: [{ tool: "todo.add", ok: true }], suggestedApps: ["notes"] });
});
```

- [ ] **Step 2: Run them to see them fail, then implement `chatLogic.ts`**

Run: `cd web && npx vitest run src/shell/chat/chatLogic.test.ts` → FAIL. Then create `web/src/shell/chat/chatLogic.ts`:

```ts
import type { components } from "@/generated/api";
import type { ScreenState } from "@/platform/screenState";
import { serverTimeMillis } from "@/platform/serverTime";
import type { UserMessage } from "@/platform/userMessage";

type S = components["schemas"];
export type ChatCard = S["ChatCard"];
export type ToolStep = { tool: string; ok: boolean | null };

export function resolveStep(steps: ToolStep[], tool: string, ok: boolean): ToolStep[] {
  const i = steps.findIndex((s) => s.tool === tool && s.ok === null);
  return i < 0 ? steps : steps.map((s, j) => (j === i ? { ...s, ok } : s));
}

export const failUnresolvedSteps = (steps: ToolStep[]): ToolStep[] =>
  steps.map((s) => (s.ok === null ? { ...s, ok: false } : s));

/** The backend emits one whole response per round, so rounds join as paragraphs. */
export const joinReplyChunk = (existing: string, chunk: string): string =>
  existing === "" ? chunk : chunk === "" ? existing : `${existing}\n\n${chunk}`;

export function chatErrorMessage(code: string | null | undefined): UserMessage {
  switch (code) {
    case "llm_unavailable": return { key: "chat_error_llm_unavailable" };
    case "conversation_not_found": return { key: "chat_error_conversation_gone" };
    case "turn_limit_exceeded": return { key: "chat_error_too_many_steps" };
    case "turn_persist_failed": return { key: "chat_error_not_saved" };
    case "turn_lost": return { key: "chat_error_lost" };
    default: return { key: "superin_error_server_down" };
  }
}

export type ChatMessage = {
  text: string;
  fromUser: boolean;
  id: string | null;
  displayKey: string;
  cards: ChatCard[];
  steps: ToolStep[];
  suggestedApps: string[];
  at: number;
};

export const toChatMessage = (m: S["MessageOut"]): ChatMessage => ({
  text: m.content,
  fromUser: m.role === "user",
  id: m.id,
  displayKey: m.id,
  at: serverTimeMillis(m.created_at),
  cards: m.cards ?? [],
  steps: (m.tool_calls ?? []).map((c) => ({ tool: c.tool, ok: c.ok })),
  suggestedApps: m.suggested_apps ?? [],
});

export type ConversationRow = { id: string; title: string | null; updatedAtMillis: number };
export type ChatHistoryContent = { items: ConversationRow[]; nextCursor: string | null };

export const toRows = (page: S["ConversationPage"]): ConversationRow[] =>
  page.items.map((c) => ({ id: c.id, title: c.title ?? null, updatedAtMillis: serverTimeMillis(c.updated_at) }));

export type ChatUiState = {
  messages: ChatMessage[];
  streaming: boolean;
  error: UserMessage | null;
  retryable: boolean;
  quotaExhausted: boolean;
  quotaResetsAt: number | null;
  history: ScreenState<ChatHistoryContent> | null;
  messageCursor: string | null;
  loadingOlderMessages: boolean;
  focusComposer: boolean;
  prefill: string | null;
  dismissedSuggestions: string[];
  notice: UserMessage | null;
};

export const INITIAL_CHAT_STATE: ChatUiState = {
  messages: [], streaming: false, error: null, retryable: false, quotaExhausted: false, quotaResetsAt: null,
  history: null, messageCursor: null, loadingOlderMessages: false, focusComposer: false, prefill: null,
  dismissedSuggestions: [], notice: null,
};
```

Generated field names (`content`, `created_at`, `tool_calls`, `suggested_apps`, `updated_at`, `next_cursor`) must match `api.d.ts`. Fix them to the generated names if typecheck disagrees.

Run: `cd web && npx vitest run src/shell/chat/chatLogic.test.ts` → PASS.

- [ ] **Step 3: Write the failing controller tests.** Create `web/src/shell/chat/ChatController.test.ts` with a fake API. These cases are each the Kotlin test of the same name in `app/src/test/kotlin/com/superin/app/chat/ChatViewModelTest.kt`, ported:

```ts
import { expect, test } from "vitest";
import { ApiError, ChatStreamTruncatedError } from "@/platform/errors";
import type { ChatApi } from "./chatApi";
import { ChatController } from "./ChatController";
import type { ChatEvent } from "./sse";

type Script = (message: string, conversationId: string | null, key: string) => AsyncIterable<ChatEvent>;

function fakeApi(script: Script, extra: Partial<ChatApi> = {}): ChatApi & { sends: [string, string | null, string][] } {
  const sends: [string, string | null, string][] = [];
  return {
    sends,
    send: (m, c, k) => (sends.push([m, c, k]), script(m, c, k)),
    conversations: async () => ({ items: [], next_cursor: null }) as never,
    messages: async () => ({ items: [], next_cursor: null }) as never,
    deleteConversation: async () => {},
    report: async () => {},
    ...extra,
  };
}
async function* events(...list: ChatEvent[]) {
  for (const e of list) yield e;
}
const flush = () => new Promise((r) => setTimeout(r, 0));
const make = (api: ChatApi) => {
  let n = 0;
  return new ChatController(api, { now: () => 1000, delay: async () => {}, uuid: () => `k${++n}` });
};

test("the user message appears immediately and the reply accumulates", async () => {
  const c = make(fakeApi(() => events({ type: "text", text: "a" } as ChatEvent, { type: "text", text: "b" } as ChatEvent, { type: "done" } as ChatEvent)));
  c.send("  hi ");
  expect(c.getState().messages[0]).toMatchObject({ text: "hi", fromUser: true, at: 1000 });
  expect(c.getState().streaming).toBe(true);
  await flush();
  expect(c.getState().messages[1].text).toBe("a\n\nb");
  expect(c.getState().streaming).toBe(false);
});

test("a second send while streaming is ignored", async () => {
  const api = fakeApi(() => events({ type: "done" } as ChatEvent));
  const c = make(api);
  c.send("one");
  c.send("two");
  await flush();
  expect(api.sends).toHaveLength(1);
});

test("the conversation id from done is reused on the next turn", async () => {
  const api = fakeApi(() => events({ type: "done", conversation_id: "c1", message_id: "m1" } as ChatEvent));
  const c = make(api);
  c.send("one");
  await flush();
  expect(c.getState().messages[1].id).toBe("m1");
  c.send("two");
  await flush();
  expect(api.sends[1][1]).toBe("c1");
});

test("an exhausted quota sets the paywall flag rather than a generic error", async () => {
  const c = make(fakeApi(() => { throw new ApiError("quota_exceeded", 429, { resets_at: "2026-10-20T00:00:00+00:00" }); }));
  c.send("x");
  await flush();
  expect(c.getState()).toMatchObject({ quotaExhausted: true, quotaResetsAt: Date.UTC(2026, 9, 20), error: null });
});

test("a reset time that does not parse drops the date, not the paywall", async () => {
  const c = make(fakeApi(() => { throw new ApiError("quota_exceeded", 429, { resets_at: "soon" }); }));
  c.send("x");
  await flush();
  expect(c.getState()).toMatchObject({ quotaExhausted: true, quotaResetsAt: null });
});

test("a dropped stream asks again once under the same key and shows the answer", async () => {
  let attempt = 0;
  const api = fakeApi(async function* () {
    attempt++;
    yield { type: "text", text: attempt === 1 ? "half" : "whole" } as ChatEvent;
    if (attempt === 1) throw new ChatStreamTruncatedError();
    yield { type: "done" } as ChatEvent;
  });
  const c = make(api);
  c.send("x");
  await flush();
  await flush();
  expect(api.sends.map((s) => s[2])).toEqual(["k1", "k1"]);
  expect(c.getState().messages.map((m) => m.text)).toEqual(["x", "whole"]);
  expect(c.getState().error).toBeNull();
});

test("when asking again fails too, retry sends the same key and keeps one user bubble", async () => {
  let attempt = 0;
  const api = fakeApi(async function* () {
    attempt++;
    if (attempt <= 2) throw new ChatStreamTruncatedError();
    yield { type: "done" } as ChatEvent;
  });
  const c = make(api);
  c.send("x");
  await flush();
  await flush();
  expect(c.getState()).toMatchObject({ retryable: true });
  c.retry();
  await flush();
  expect(api.sends.map((s) => s[2])).toEqual(["k1", "k1", "k1"]);
  expect(c.getState().messages.filter((m) => m.fromUser)).toHaveLength(1);
});

test("a refusal is not asked again and offers no retry", async () => {
  const api = fakeApi(() => { throw new ApiError("rate_limited", 429); });
  const c = make(api);
  c.send("x");
  await flush();
  expect(api.sends).toHaveLength(1);
  expect(c.getState()).toMatchObject({ retryable: false, error: { key: "superin_error_rate_limited" } });
});

test("a stream that ends mid-tool does not leave a step spinning forever", async () => {
  const c = make(fakeApi(async function* () {
    yield { type: "tool_started", tool: "todo.add" } as ChatEvent;
    yield { type: "error", error_code: "llm_unavailable" } as ChatEvent;
  }));
  c.send("x");
  await flush();
  expect(c.getState().messages[1].steps).toEqual([{ tool: "todo.add", ok: false }]);
  expect(c.getState().error?.key).toBe("chat_error_llm_unavailable");
});

test("an app suggestion lands on the reply once, however often it repeats", async () => {
  const c = make(fakeApi(() => events(
    { type: "app_suggestion", app_id: "notes" } as ChatEvent,
    { type: "app_suggestion", app_id: "notes" } as ChatEvent,
    { type: "done" } as ChatEvent,
  )));
  c.send("x");
  await flush();
  expect(c.getState().messages[1].suggestedApps).toEqual(["notes"]);
});

test("a turn in flight when the account signs out cannot land in the next one", async () => {
  let release!: () => void;
  const gate = new Promise<void>((r) => (release = r));
  const c = make(fakeApi(async function* () {
    await gate;
    yield { type: "text", text: "old account" } as ChatEvent;
    yield { type: "done" } as ChatEvent;
  }));
  c.send("x");
  c.signOut();
  release();
  await flush();
  expect(c.getState().messages).toEqual([]);
  expect(c.getState().streaming).toBe(false);
});

test("a stale turn's reply does not land in the conversation switched to", async () => {
  let release!: () => void;
  const gate = new Promise<void>((r) => (release = r));
  const c = make(fakeApi(async function* () {
    await gate;
    yield { type: "text", text: "late" } as ChatEvent;
    yield { type: "done" } as ChatEvent;
  }));
  c.send("x");
  c.newConversation();
  release();
  await flush();
  expect(c.getState().messages.map((m) => m.text)).not.toContain("late");
  expect(c.getState().streaming).toBe(false);
});

test("history pages by cursor and a double tap does not duplicate a page", async () => {
  const row = (id: string) => ({ id, title: id, updated_at: "2026-10-19T10:00:00+00:00" });
  const c = make(fakeApi(() => events(), {
    conversations: async (cursor) =>
      (cursor ? { items: [row("b")], next_cursor: null } : { items: [row("a")], next_cursor: "p2" }) as never,
  }));
  c.openHistory();
  await flush();
  c.loadMoreHistory();
  c.loadMoreHistory();
  await flush();
  const h = c.getState().history;
  expect(h?.kind === "data" && h.value.items.map((r) => r.id)).toEqual(["a", "b"]);
});

test("a report sends a trimmed note and thanks the user; a blank note is sent as none", async () => {
  const notes: (string | null)[] = [];
  const c = make(fakeApi(() => events(), { report: async (_id, _r, note) => void notes.push(note) }));
  c.report("m1", "other", "  why  ");
  c.report("m1", "other", "   ");
  await flush();
  expect(notes).toEqual(["why", null]);
  expect(c.getState().notice?.key).toBe("chat_report_sent");
});
```

`ReportReason` is `"offensive" | "misleading" | "other"` (server/agent/models.py).

- [ ] **Step 4: Run them to see them fail**

Run: `cd web && npx vitest run src/shell/chat/ChatController.test.ts`
Expected: FAIL, module not found.

- [ ] **Step 5: Implement `ChatController.ts`.** Port `ChatViewModel.kt` lines 279–824 method by method. The skeleton below fixes the structure; each method body follows the Kotlin one of the same name.

```ts
"use client";
import { useSyncExternalStore } from "react";
import { ApiError, toUserMessage } from "@/platform/errors";
import { failing } from "@/platform/screenState";
import { serverTimeMillis } from "@/platform/serverTime";
import type { UserMessage } from "@/platform/userMessage";
import type { ChatApi, ReportReason } from "./chatApi";
import {
  INITIAL_CHAT_STATE, failUnresolvedSteps, chatErrorMessage, joinReplyChunk, resolveStep, toChatMessage, toRows,
  type ChatHistoryContent, type ChatMessage, type ChatUiState,
} from "./chatLogic";

const REATTACH_DELAY_MS = 1000;

type Turn = { text: string; key: string; conversationId: string | null; replyKey: string | null; aborted: boolean };

export class ChatController {
  private state: ChatUiState = INITIAL_CHAT_STATE;
  private listeners = new Set<() => void>();
  private conversationId: string | null = null;
  private generation = 0;
  private failedTurn: Turn | null = null;
  private live = new Set<Turn>();
  private readonly now: () => number;
  private readonly delay: (ms: number) => Promise<void>;
  private readonly uuid: () => string;

  constructor(private api: ChatApi, opts: { now?: () => number; delay?: (ms: number) => Promise<void>; uuid?: () => string } = {}) {
    this.now = opts.now ?? Date.now;
    this.delay = opts.delay ?? ((ms) => new Promise((r) => setTimeout(r, ms)));
    this.uuid = opts.uuid ?? (() => crypto.randomUUID());
  }

  getState = (): ChatUiState => this.state;
  subscribe = (fn: () => void): (() => void) => {
    this.listeners.add(fn);
    return () => this.listeners.delete(fn);
  };
  private update(fn: (s: ChatUiState) => ChatUiState): void {
    this.state = fn(this.state);
    this.listeners.forEach((l) => l());
  }

  send(text: string): void {
    if (this.state.streaming || text.trim() === "") return;
    const trimmed = text.trim();
    // The turn's key first: tests pin it as the first uuid a send draws.
    const key = this.uuid();
    this.update((s) => ({
      ...s,
      messages: [...s.messages, this.bubble(trimmed, true)],
      streaming: true, error: null, retryable: false, quotaExhausted: false, quotaResetsAt: null,
    }));
    this.failedTurn = null;
    void this.runTurn({ text: trimmed, key, conversationId: this.conversationId, replyKey: null, aborted: false });
  }

  retry(): void {
    const turn = this.failedTurn;
    if (!turn || this.state.streaming) return;
    this.failedTurn = null;
    this.update((s) => ({ ...s, messages: s.messages.filter((m) => m.displayKey !== turn.replyKey), streaming: true, error: null, retryable: false }));
    void this.runTurn({ ...turn, replyKey: null, aborted: false });
  }

  private async runTurn(turn: Turn): Promise<void> {
    const generation = this.generation;
    this.live.add(turn);
    try {
      try {
        await this.stream(turn, generation);
      } catch (e) {
        if (turn.aborted || e instanceof ApiError || this.generation !== generation) throw e;
        this.dropReply(turn);
        await this.delay(REATTACH_DELAY_MS);
        if (turn.aborted) return;
        await this.stream(turn, generation);
      }
    } catch (e) {
      if (turn.aborted || this.generation !== generation) {
        // stale turn: its failure belongs to a conversation or account the user left
      } else if (e instanceof ApiError && e.code === "quota_exceeded") {
        const raw = e.paramString("resets_at");
        let resetsAt: number | null = null;
        try { resetsAt = raw ? serverTimeMillis(raw) : null; } catch { resetsAt = null; }
        this.update((s) => ({ ...s, quotaExhausted: true, quotaResetsAt: resetsAt }));
      } else {
        const lost = !(e instanceof ApiError);
        if (lost) this.failedTurn = turn;
        this.update((s) => ({ ...s, error: toUserMessage(e), retryable: lost }));
      }
    } finally {
      this.live.delete(turn);
      if (!turn.aborted) {
        const key = turn.replyKey;
        this.update((s) => ({
          ...s,
          streaming: false,
          messages: key === null ? s.messages : s.messages.map((m) => (m.displayKey === key ? { ...m, steps: failUnresolvedSteps(m.steps) } : m)),
        }));
      }
    }
  }

  private async stream(turn: Turn, generation: number): Promise<void> {
    for await (const event of this.api.send(turn.text, turn.conversationId, turn.key)) {
      if (turn.aborted || this.generation !== generation) continue;
      switch (event.type) {
        case "text": this.updateReply(this.replyBubble(turn), (m) => ({ ...m, text: joinReplyChunk(m.text, event.text ?? "") })); break;
        case "card": if (event.card) { const card = event.card; this.updateReply(this.replyBubble(turn), (m) => ({ ...m, cards: [...m.cards, card] })); } break;
        case "app_suggestion": if (event.app_id) { const id = event.app_id; this.updateReply(this.replyBubble(turn), (m) => (m.suggestedApps.includes(id) ? m : { ...m, suggestedApps: [...m.suggestedApps, id] })); } break;
        case "done": {
          this.conversationId = event.conversation_id ?? this.conversationId;
          const id = event.message_id;
          if (id && turn.replyKey) this.updateReply(turn.replyKey, (m) => ({ ...m, id }));
          break;
        }
        case "error": this.update((s) => ({ ...s, error: chatErrorMessage(event.error_code) })); break;
        case "tool_started": if (event.tool) { const tool = event.tool; this.updateReply(this.replyBubble(turn), (m) => ({ ...m, steps: [...m.steps, { tool, ok: null }] })); } break;
        case "tool_finished": if (event.tool && turn.replyKey) { const tool = event.tool; this.updateReply(turn.replyKey, (m) => ({ ...m, steps: resolveStep(m.steps, tool, event.ok ?? false) })); } break;
      }
    }
  }

  private bubble(text: string, fromUser: boolean): ChatMessage {
    return { text, fromUser, id: null, displayKey: this.uuid(), cards: [], steps: [], suggestedApps: [], at: this.now() };
  }

  private replyBubble(turn: Turn): string {
    if (turn.replyKey) return turn.replyKey;
    const b = this.bubble("", false);
    this.update((s) => ({ ...s, messages: [...s.messages, b] }));
    turn.replyKey = b.displayKey;
    return b.displayKey;
  }

  private updateReply(key: string, fn: (m: ChatMessage) => ChatMessage): void {
    this.update((s) => ({ ...s, messages: s.messages.map((m) => (m.displayKey === key ? fn(m) : m)) }));
  }

  private dropReply(turn: Turn): void {
    const key = turn.replyKey;
    if (!key) return;
    turn.replyKey = null;
    this.update((s) => ({ ...s, messages: s.messages.filter((m) => m.displayKey !== key) }));
  }

  // Port each of these from the Kotlin method of the same name, keeping its guards and its KDoc rules.
  openHistory(): void { /* ChatViewModel.openHistory: Loading, then Data(toRows, next_cursor) or Error(toUserMessage) */ }
  closeHistory(): void { this.update((s) => ({ ...s, history: null })); }
  loadMoreHistory(): void { /* by cursor; dedupe by id inside update; failure -> showHistoryError */ }
  deleteConversation(id: string): void { /* conversation_not_found counts as done; drop the row; newConversation() if it was on screen */ }
  loadConversation(id: string): void { /* ++generation; close sheet now, keep rows for failure; adopt id on success */ }
  loadOlderMessages(): void { /* prepend, dedupe by id; guard on conversationId and generation */ }
  newConversation(): void { /* no-op when nothing to clear; ++generation; reset transcript fields */ }
  dismissSuggestion(appId: string): void { this.update((s) => ({ ...s, dismissedSuggestions: [...s.dismissedSuggestions, appId] })); }
  clearError(): void { this.update((s) => ({ ...s, error: null, retryable: false })); }
  report(messageId: string, reason: ReportReason, note: string): void { /* trim, blank -> null; notice chat_report_sent or toUserMessage */ }
  clearNotice(): void { this.update((s) => ({ ...s, notice: null })); }
  requestComposerFocus(): void { this.update((s) => ({ ...s, focusComposer: true })); }
  requestPrompt(text: string, sendNow: boolean): void { if (sendNow && !this.state.streaming) this.send(text); else this.update((s) => ({ ...s, prefill: text })); }
  consumePrefill(): void { this.update((s) => ({ ...s, prefill: null })); }
  composerFocusHandled(): void { this.update((s) => ({ ...s, focusComposer: false })); }
  clearQuota(): void { this.update((s) => ({ ...s, quotaExhausted: false, quotaResetsAt: null })); }

  signOut(): void {
    this.live.forEach((t) => (t.aborted = true));
    this.live.clear();
    this.generation++;
    this.conversationId = null;
    this.failedTurn = null;
    this.state = INITIAL_CHAT_STATE;
    this.listeners.forEach((l) => l());
  }

  private showHistoryError(e: unknown, fallback?: ChatHistoryContent | null, loadingId?: string): void {
    /* ChatViewModel.showHistoryError, with ScreenState.failing from @/platform/screenState */
  }
}

export const useChatState = (c: ChatController): ChatUiState => useSyncExternalStore(c.subscribe, c.getState, c.getState);
```

The `/* … */` bodies in this skeleton are **not** placeholders to leave in. Each names the Kotlin method to port, and the commit must contain the ported body. The implementer ports them now, with the rules listed in this task.

- [ ] **Step 6: Run the tests**

Run: `cd web && npx vitest run src/shell/chat`
Expected: PASS. Then port the remaining cases listed in `ChatViewModelTest.kt` that touch history, `loadConversation`, `loadOlderMessages`, `deleteConversation`, `newConversation` and prefill. Each Kotlin test name becomes a vitest `test(...)` of the same name, with the same arrange/act/assert.

- [ ] **Step 7: Wire into services.** In `web/src/shell/services.ts`:
  - Construct `const chat = new ChatController(createChatApi(http))` before `auth`.
  - Pass `beforeLogout: async () => chat.signOut()`.
  - Add `chat` to `Services`.

- [ ] **Step 8: Gates and commit**

```bash
cd web && npm run typecheck && npm run lint && npm test
git add web && git commit -m "feat(web): ChatController ported from ChatViewModel"
```

---

### Task 14: Chat presentation helpers (`ChatPresentation.kt` port)

**Files:**
- Create: `web/src/shell/chat/presentation.ts`
- Test: `web/src/shell/chat/presentation.test.ts`

**Interfaces:**
- Consumes: `ChatUiState`, `ToolStep` (Task 13), `AppEntry` (Task 10).
- Produces, each the Kotlin function of the same name:
  - `partOfDay(hour)`
  - `chatStatus(state): { kind: "idle" } | { kind: "thinking" } | { kind: "using"; tool: string }`. Mirror the Kotlin `ChatStatus` variants exactly.
  - `appIdOfTool(tool, appIds)`, `readableToolName(tool)`
  - `stepLabel(tool, bundled: Record<string, AppEntry>, catalogueIds): { kind: "known"; key: string } | { kind: "usedApp"; appId: string } | { kind: "raw"; tool: string }`
  - `appsUsed(steps, appIds)`
  - `historyBucket(updatedAtMillis, now, timeZone): "today" | "yesterday" | "previous7Days" | "older"`
  - `groupHistory(rows, now, timeZone)`

**Source of truth:**
- `app/src/main/kotlin/com/superin/app/chat/ChatPresentation.kt`
- Its tests in `app/src/test/kotlin/com/superin/app/chat/ChatPresentationTest.kt`

`suggestions`, `installedEntries` and `installableEntries` depend on the store catalogue and move to plan 2.

- [ ] **Step 1: Write the failing tests.** Port every test in `ChatPresentationTest.kt` for the functions listed above into `web/src/shell/chat/presentation.test.ts`, one `test()` per Kotlin test, same names. For time zones, use `"Asia/Ho_Chi_Minh"` where Kotlin uses a `ZoneId`. This test from that file must be among them:

```ts
import { expect, test } from "vitest";
import { historyBucket, readableToolName } from "./presentation";

test("wire tool names read with a dot", () => {
  expect(readableToolName("todo__add")).toBe("todo.add");
  expect(readableToolName("todo.add")).toBe("todo.add");
});

test("history buckets follow the user's calendar day, not UTC", () => {
  const tz = "Asia/Ho_Chi_Minh";
  const now = Date.UTC(2026, 9, 19, 1); // 08:00 local on the 19th
  expect(historyBucket(Date.UTC(2026, 9, 18, 18), now, tz)).toBe("today"); // 01:00 local on the 19th
  expect(historyBucket(Date.UTC(2026, 9, 18, 10), now, tz)).toBe("yesterday");
  expect(historyBucket(Date.UTC(2026, 9, 14, 10), now, tz)).toBe("previous7Days");
  expect(historyBucket(Date.UTC(2026, 8, 1), now, tz)).toBe("older");
});
```

- [ ] **Step 2: Run them to see them fail; implement `presentation.ts`.** Port the Kotlin functions. For calendar days in a zone, use `Intl.DateTimeFormat("en-CA", { timeZone, year: "numeric", month: "2-digit", day: "2-digit" }).format(ms)`, which yields `YYYY-MM-DD`, and compare day numbers via `Date.UTC(y, m - 1, d) / 86_400_000`.

- [ ] **Step 3: Run the tests**

Run: `cd web && npx vitest run src/shell/chat/presentation.test.ts`
Expected: PASS.

- [ ] **Step 4: Gates and commit**

```bash
cd web && npm run typecheck && npm run lint && npm test
git add web && git commit -m "feat(web): chat presentation helpers"
```

---

### Task 15: Chat screen

**Files:**
- Create: `web/src/shell/chat/ChatScreen.tsx`, `ChatBubble.tsx`, `ChatMarkdown.tsx`, `ChatToolTrace.tsx`, `ChatEmptyState.tsx`, `ChatCardView.tsx`
- Modify: `web/src/shell/Shell.tsx` (the chat tab renders `ChatScreen`)

**Interfaces:**
- Consumes: `ChatController`, `useChatState` (Task 13), the presentation helpers (Task 14), `BUNDLED` (Task 10), and the UI primitives (Task 8).
- Produces: `ChatRoute({ controller })`, which subscribes and wires callbacks, and `ChatScreen(props: { state: ChatUiState; onSend(text); onRetry(); onOpenHistory(); onNewConversation(); onReport(messageId); onDismissSuggestion(appId); onCopy(text); onOpenCard(route: string); onConsumePrefill(); onFocusHandled(); onClearNotice() })`.
  - `ChatScreen` is a pure function of its props: the Route/Screen split from AGENTS.md. Never pass the controller into it.

**Source of truth:** these files in `app/src/main/kotlin/com/superin/app/chat/` and the strings they use:
- `ChatScreen.kt`: layout, composer, scroll-to-bottom, older-page loading at the top, error row with retry, quota row.
- `ChatBubble.kt`: sent and received bubbles, timestamps, Copy and report buttons on assistant bubbles that have an `id`.
- `ChatMarkdown.kt`: the elements rendered and their styles. Map them onto `react-markdown` component overrides; links open in a new tab with `rel="noopener noreferrer"`.
- `ChatToolTrace.kt`: step rows with spinner, check or error icon and the `stepLabel` text.
- `ChatEmptyState.kt`: mascot plus greeting by `partOfDay`. The suggestion cards need the catalogue and move to plan 2.
- `ChatChrome.kt`: top bar with History and New conversation; both disabled while `streaming`.

Behaviour that must hold:
- The composer is a `<textarea>` with a font size of at least 16px. It grows to 6 lines. Enter inserts a newline on iOS, and the send button sends. It is disabled while `streaming` or when the text is blank, and not while `!navigator.onLine` (that is plan 5).
- A new reply scrolls into view only if the user was already at the bottom. Older pages load when the top sentinel intersects (`IntersectionObserver`), keeping the scroll position.
- Every list item enters and exits through `rowMotion`, and the streaming status animates. The tool trace expands and collapses with `layout`.
- Cards render through `BUNDLED[appId].ChatCard ?? ChatCardView`, the default card showing the title and subtitle. A card is tappable only when `routeForCard` returns a route. Port `routeForCard` and `routeForApp` from `CardRouting.kt` into `web/src/shell/cardRouting.ts`, with a test file porting `ChatCardRoutingTest`. Here `entitledAppIds` is `null`, because the catalogue comes in plan 2, and `BUNDLED` is empty, so every card renders non-tappable. That is correct behaviour per `CardRouting.kt` rule 1.
- `ChatScreen` keeps the composer above the iOS keyboard with `interactive-widget=resizes-content` on the viewport (`viewport` export in `layout.tsx`, `interactiveWidget: "resizes-content"`) and `100dvh` heights.

- [ ] **Step 1: Port `CardRouting.kt` with tests.** Create `web/src/shell/cardRouting.ts` and `cardRouting.test.ts`. Port each test in `app/src/test/kotlin/com/superin/app/ChatCardRoutingTest.kt`; find it with `rg -l "routeForCard" app/src/test`. Run them and see them fail, implement, then see them pass.

- [ ] **Step 2: Build the components** from the sources above. Render an empty state, a streaming turn with a tool step, an error with retry, and a quota row. To see these states in the Browser pane without a server, temporarily mount `ChatScreen` with literal `ChatUiState` values on a scratch route, check light and dark at 375×812, then **delete the scratch route** before committing.

- [ ] **Step 3: Exercise against prod locally.** With `npm run dev` and the owner signed in via the redirect flow on `localhost:3000`:
  - Send "add a task buy milk".
  - Expect a tool trace step that resolves, a reply in markdown, and a todo card that is non-tappable.
  - Copy the reply text.
  - Check `read_console_messages` for errors.

  Save screenshots to `.superpowers/screens/web-pwa/` and list their paths for the owner.

- [ ] **Step 4: Gates and commit**

```bash
cd web && npm run typecheck && npm run lint && npm test && npm run build
git add web && git commit -m "feat(web): chat screen with streaming replies, tool trace and cards"
```

---

### Task 16: History and report sheets

**Files:**
- Create: `web/src/shell/chat/ChatHistorySheet.tsx`, `web/src/shell/chat/ChatReportSheet.tsx`
- Modify: `web/src/shell/chat/ChatScreen.tsx` (opens them)

**Interfaces:**
- Consumes: `ChatUiState.history` and the controller's history methods (Task 13), `groupHistory` (Task 14), and `Sheet` (Task 8).
- Produces:
  - `ChatHistorySheet({ history: ScreenState<ChatHistoryContent>; onClose; onOpen(id); onDelete(id); onLoadMore; onRetry })`
  - `ChatReportSheet({ open; onClose; onSubmit(reason, note) })`

**Source of truth:** `ChatHistorySheet.kt` (bucket headers, row title or placeholder, swipe or long-press delete, load-more at the end, error over rows) and `ChatReportSheet.kt` (the reason options from the generated `ReportRequest.reason` enum, an optional note, submit). The report outcome shows as a toast from `state.notice`, cleared by `onClearNotice` after it is shown.

- [ ] **Step 1: Build both sheets**, then wire them into `ChatScreen`:
  - The History button calls `openHistory()`, and the sheet shows while `state.history !== null`.
  - The report button on a bubble opens the report sheet for that `messageId`.
  - Delete uses an inline confirm row, as Android does in `ChatHistorySheet.kt`.

- [ ] **Step 2: Browser pane check against prod.** Open history, open an older conversation, page back with load-more, delete a throwaway conversation, and report a reply with reason "other" and a note. Check that the toast shows. Save screenshots to `.superpowers/screens/web-pwa/`.

- [ ] **Step 3: Gates and commit**

```bash
cd web && npm run typecheck && npm run lint && npm test && npm run build
git add web && git commit -m "feat(web): chat history and report sheets"
```

---

### Task 17: CI job, deploy, iPhone chat check

**Files:**
- Modify: `.github/workflows/ci.yml` (add the `web` job)

- [ ] **Step 1: Add the `web` job** to `.github/workflows/ci.yml`, under `jobs:`:

```yaml
  web:
    runs-on: ubuntu-latest
    timeout-minutes: 15
    defaults:
      run: {working-directory: web}
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-node@v4
        with: {node-version: "22", cache: npm, cache-dependency-path: web/package-lock.json}
      - run: npm ci
      - name: Generated API types match openapi.json
        run: npm run gen:api && git diff --exit-code src/generated
      - run: npm run typecheck
      - run: npm run lint
      - run: npm test
      - run: npm run build
```

  `web/openapi.json` and the strings and icons drift are already covered by the backend job's existing "Codegen drift check". Its `git add -A && git diff --cached --exit-code` sees `web/` too.

- [ ] **Step 2: Run the full local gate** (AGENTS.md's four, plus web):

```bash
uv run pytest -v && uv run python tools/lint/check_isolation.py && uv run python tools/lint/check_composable_strings.py
cd web && npm ci && npm run typecheck && npm run lint && npm test && npm run build
```
  Gradle is untouched by this plan; skip it unless a Kotlin file changed.

- [ ] **Step 3: Commit and push** (the owner's standing rule: a finished, gates-green branch is merged and pushed)

```bash
git add .github/workflows/ci.yml
git commit -m "ci: web job (typecheck, lint, test, build, generated-types drift)"
git push origin master
```

- [ ] **Step 4: Verify CI and the deploy.** Watch the run with `gh run list --branch master --limit 1` and `gh run view <id>` (account `linhgrr` per memory). Expected: the `backend`, `android` and `web` jobs are all green, and Vercel shows the new deployment as Ready.

- [ ] **Step 5: iPhone checkpoint (owner).** In the installed PWA:
  - Send a chat that uses a tool.
  - Watch the reply stream in.
  - Type Vietnamese with Telex into the composer and check it works.
  - Open history, then report a reply.

  Plan 1 is done when the owner confirms. Then write plan 2 from the spec (Store, My apps, Profile, Activity, Billing status, FirstApps, chat suggestions and apps sheet, and the `check_isolation.py` web rule).
