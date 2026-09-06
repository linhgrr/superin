# Stitch "Modern Material Iris" UI Redesign — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make the Superin Android app render the Stitch design, driven by one
standardised token layer that the shell and every plugin UI share.

**Architecture:** The whole design system is expressed as Material 3's own
`ColorScheme` / `Typography` / `Shapes`, placed in `:platform-sdk` — the one
module both `:app` and every `apps/*/ui` already depend on. Plugin screens
therefore inherit the design through `MaterialTheme` with no dependency change
and no plugin-isolation violation. Only spacing, which M3 has no slot for, gets
an object of its own. Each screen owns its top bar; the shell owns the
navigation bar and edge-to-edge insets.

**Tech Stack:** Kotlin 2.4.10, Jetpack Compose (BOM 2026.08.00), Material 3,
Navigation Compose, JUnit 4 + Robolectric (JVM only), Gradle 9.7.1 / AGP 9.4.0.

**Spec:** `docs/superpowers/specs/2026-09-06-ui-redesign-stitch-design.md` — read
it alongside this plan. Section references below (§2.1, §4.3, …) point into it.

## Global Constraints

Copied from `AGENTS.md` and the spec. Every task inherits these.

- **Toolchain, fixed — do not bump:** Kotlin 2.4.10, AGP 9.4.0, Gradle 9.7.1,
  `minSdk 26`, `compileSdk`/`targetSdk 37`, `jvmTarget 17` on JDK 21. AGP 9 has
  Kotlin built in: no `org.jetbrains.kotlin.android` plugin, no `kotlinOptions`.
- **Version catalog only.** Every dependency and version in
  `gradle/libs.versions.toml`; never a version literal in a `build.gradle.kts`.
- **`@Composable` code goes through the `kta-compose-developer` agent**, Kotlin
  tests through `kta-unit-test`, and **every Kotlin diff** through
  `kta-code-review`. Steps below that produce composables say so explicitly and
  carry the brief to hand the agent; steps that produce plain Kotlin (ViewModel,
  pure functions, tests) carry the code itself.
- **No literal in `Text(`.** Every user-visible string is a resource: English in
  `values/`, Vietnamese in `values-vi/`. A plugin's names start with `todo_`;
  `:platform-sdk` names start with `superin_`.
  `tools/lint/check_composable_strings.py` gates the literal rule and AGP lint
  gates missing translations as **FATAL** — a string added to `values/` and not
  to `values-vi/` fails the build.
- **`apps/*/ui` may declare no `project(":")` dependency.** Only the
  `superin.plugin-ui` convention plugin adds dependencies for plugin modules.
  `tools/lint/check_isolation.py` gates it.
- **Never hand-edit `generated/`.** This plan adds no DTO and runs no codegen.
- **Formatting:** run `./gradlew ktlintFormat` before every commit. Conventional
  commit messages.
- **The four PR gates**, run before pushing:
  ```
  uv run pytest -v
  uv run python tools/lint/check_isolation.py
  uv run python tools/lint/check_composable_strings.py
  ./gradlew :app:assembleDebug :app:testDebugUnitTest :platform-sdk:testDebugUnitTest :apps-todo-ui:testDebugUnitTest
  ```

## File Structure

| File | Responsibility |
|---|---|
| `platform/android/sdk/.../ui/theme/Color.kt` | the two `ColorScheme`s, and nothing else |
| `platform/android/sdk/.../ui/theme/Type.kt` | the `Typography`, the font family |
| `platform/android/sdk/.../ui/theme/Shape.kt` | the `Shapes` |
| `platform/android/sdk/.../ui/theme/Spacing.kt` | the spacing scale (no M3 slot exists) |
| `platform/android/sdk/.../ui/theme/Theme.kt` | `SuperinTheme`, the one place the three are joined |
| `platform/android/sdk/src/main/res/font/` | three Be Vietnam Pro weights |
| `platform/android/sdk/src/main/res/drawable/` | 16 Material Symbols vector drawables |
| `platform/android/sdk/src/main/assets/licenses/` | the fonts' OFL text, as the licence requires |
| `tools/assets/fetch_design_assets.py` | how those assets were obtained, re-runnable |
| `app/.../MainActivity.kt` | edge-to-edge, navigation bar, route table |
| `app/.../CardRouting.kt` | routing decisions, incl. a plugin route's title |
| `app/.../ChatViewModel.kt` | chat state: transcript, tool trace, timestamps |
| `app/.../ui/*Screen.kt` | one screen each, presentation only |
| `apps/todo/ui/.../TodoScreen.kt` | the Todo mini-app's screen |

---

### Task 1: The design token layer

Everything else depends on this, so it lands first and alone.

**Files:**
- Create: `tools/assets/fetch_design_assets.py`
- Create: `platform/android/sdk/src/main/res/font/superin_bevietnampro_{regular,medium,semibold}.ttf`
- Create: `platform/android/sdk/src/main/assets/licenses/BeVietnamPro-OFL.txt`
- Create: `platform/android/sdk/src/main/res/drawable/superin_ic_*.xml` (16 files)
- Create: `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/theme/{Color,Type,Shape,Spacing,Theme}.kt`
- Create: `platform/android/sdk/src/main/res/values/strings.xml` — add `superin_cd_back`
- Create: `platform/android/sdk/src/main/res/values-vi/strings.xml` — same
- Delete: `app/src/main/kotlin/com/superin/app/ui/theme/Theme.kt`
- Modify: `app/src/main/kotlin/com/superin/app/MainActivity.kt` (import only)
- Modify: `app/src/test/kotlin/com/superin/app/ui/StoreScreenTest.kt` (import only)
- Modify: `app/src/main/kotlin/com/superin/app/ui/ChatMarkdown.kt` (import only)
- Modify: `build-logic/src/main/kotlin/superin.plugin-ui.gradle.kts`
- Modify: `AGENTS.md`
- Test: `platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/theme/ColorSchemeContrastTest.kt`

**Interfaces:**
- Produces:
  - `com.superin.platform.sdk.ui.theme.SuperinTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit)`
  - `com.superin.platform.sdk.ui.theme.Spacing` — `xs`, `sm`, `md`, `base`, `lg`, `xl`, `xxl`, `screenMargin`, all `Dp`
  - `com.superin.platform.sdk.ui.theme.PillShape: RoundedCornerShape` — the
    fully rounded shape every button, chip and composer uses
  - `internal val SuperinLightColors: ColorScheme`, `internal val SuperinDarkColors: ColorScheme`
  - drawables `R.drawable.superin_ic_<name>` for: `chat`, `storefront`, `apps`,
    `account_circle`, `arrow_back`, `more_vert`, `send`, `open_in_new`,
    `check_circle`, `progress_activity`, `add_task`, `extension`,
    `auto_awesome`, `delete`, `logout`, `error`
  - `R.string.superin_cd_back`

- [ ] **Step 1: Write the asset fetcher**

Create `tools/assets/fetch_design_assets.py`. Both source URLs were verified
reachable on 2026-09-06 and every one of the sixteen symbols converts cleanly.

```python
"""Fetch the design's licensed assets: Be Vietnam Pro, and the Material Symbols
the screens use, converted to Android VectorDrawables.

Kept in the repo rather than run once and forgotten: the fonts are OFL-licensed,
so where they came from is part of complying with the licence, and the icon set
changes whenever a screen starts using a new glyph.

Material Symbols SVGs use viewBox "0 -960 960 960" — a 960x960 canvas whose
origin sits at the *bottom* left. A VectorDrawable viewport has no negative
origin, so the path is wrapped in a group translated down by 960 instead.

Run:  uv run python tools/assets/fetch_design_assets.py
"""

import re
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SDK = ROOT / "platform/android/sdk/src/main"

FONT_URL = "https://raw.githubusercontent.com/google/fonts/main/ofl/bevietnampro/BeVietnamPro-{w}.ttf"
LICENSE_URL = "https://raw.githubusercontent.com/google/fonts/main/ofl/bevietnampro/OFL.txt"
SYMBOL_URL = "https://fonts.gstatic.com/s/i/short-term/release/materialsymbolsoutlined/{n}/default/24px.svg"

WEIGHTS = {"Regular": "regular", "Medium": "medium", "SemiBold": "semibold"}

ICONS = [
    "chat", "storefront", "apps", "account_circle", "arrow_back", "more_vert",
    "send", "open_in_new", "check_circle", "progress_activity", "add_task",
    "extension", "auto_awesome", "delete", "logout", "error",
]

# Icons whose meaning flips in a right-to-left layout. The app ships no RTL
# locale today; the flag costs nothing and is correct the day it does.
MIRRORED = {"arrow_back", "logout", "open_in_new", "send"}

# No android:tint here on purpose: these are drawn by Compose's Icon(), which
# applies LocalContentColor. A ?attr/ tint would need an AppCompat theme the
# library module does not have.
VECTOR = '''<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp"
    android:height="24dp"
    android:viewportWidth="960"
    android:viewportHeight="960"
    android:autoMirrored="{mirror}">
    <group android:translateY="960">
        <path
            android:fillColor="@android:color/white"
            android:pathData="{d}" />
    </group>
</vector>
'''


def get(url: str) -> bytes:
    with urllib.request.urlopen(url, timeout=30) as response:
        return response.read()


def fetch_fonts() -> None:
    out = SDK / "res/font"
    out.mkdir(parents=True, exist_ok=True)
    for upstream, local in WEIGHTS.items():
        (out / f"superin_bevietnampro_{local}.ttf").write_bytes(
            get(FONT_URL.format(w=upstream))
        )
        print(f"font  superin_bevietnampro_{local}.ttf")
    licences = SDK / "assets/licenses"
    licences.mkdir(parents=True, exist_ok=True)
    (licences / "BeVietnamPro-OFL.txt").write_bytes(get(LICENSE_URL))
    print("font  BeVietnamPro-OFL.txt")


def fetch_icons() -> None:
    out = SDK / "res/drawable"
    out.mkdir(parents=True, exist_ok=True)
    for name in ICONS:
        svg = get(SYMBOL_URL.format(n=name)).decode()
        box = re.search(r'viewBox="([^"]+)"', svg).group(1)
        if box != "0 -960 960 960":
            raise SystemExit(f"{name}: unexpected viewBox {box!r} — check the converter")
        paths = re.findall(r'<path[^>]*\sd="([^"]+)"', svg)
        if len(paths) != 1:
            raise SystemExit(f"{name}: expected one path, got {len(paths)}")
        (out / f"superin_ic_{name}.xml").write_text(
            VECTOR.format(d=paths[0], mirror=str(name in MIRRORED).lower()),
            encoding="utf-8",
            newline="\n",
        )
        print(f"icon  superin_ic_{name}.xml")


if __name__ == "__main__":
    fetch_fonts()
    fetch_icons()
```

- [ ] **Step 2: Run it and check what landed**

```bash
uv run python tools/assets/fetch_design_assets.py
ls platform/android/sdk/src/main/res/font/
ls platform/android/sdk/src/main/res/drawable/ | wc -l
```
Expected: three `.ttf` of roughly 133 KB, 136 KB and 137 KB; `16` drawables;
`platform/android/sdk/src/main/assets/licenses/BeVietnamPro-OFL.txt` present.

- [ ] **Step 3: Write the failing contrast test**

This is the test that matters for a palette: a mistyped hex still compiles and
still renders — it just becomes unreadable. Create
`platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/theme/ColorSchemeContrastTest.kt`:

```kotlin
package com.superin.platform.sdk.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Every text pair in both schemes clears WCAG AA (4.5:1).
 *
 * The design system claims AA, and a palette is the one kind of code where a
 * typo compiles, renders, and is only caught by someone who cannot read the
 * screen. The light scheme is copied from the design and passes as given; the
 * dark scheme has derived entries, and this is what proves a derivation did not
 * quietly break the promise.
 */
class ColorSchemeContrastTest {

    private fun channel(component: Float): Double {
        val c = component.toDouble()
        return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    private fun luminance(color: Color): Double =
        0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)

    private fun contrast(a: Color, b: Color): Double {
        val (hi, lo) = max(luminance(a), luminance(b)) to min(luminance(a), luminance(b))
        return (hi + 0.05) / (lo + 0.05)
    }

    private fun pairs(scheme: ColorScheme): List<Triple<String, Color, Color>> = listOf(
        Triple("onPrimary/primary", scheme.onPrimary, scheme.primary),
        Triple("onPrimaryContainer/primaryContainer", scheme.onPrimaryContainer, scheme.primaryContainer),
        Triple("onSecondary/secondary", scheme.onSecondary, scheme.secondary),
        Triple("onSecondaryContainer/secondaryContainer", scheme.onSecondaryContainer, scheme.secondaryContainer),
        Triple("onTertiary/tertiary", scheme.onTertiary, scheme.tertiary),
        Triple("onTertiaryContainer/tertiaryContainer", scheme.onTertiaryContainer, scheme.tertiaryContainer),
        Triple("onError/error", scheme.onError, scheme.error),
        Triple("onErrorContainer/errorContainer", scheme.onErrorContainer, scheme.errorContainer),
        Triple("onBackground/background", scheme.onBackground, scheme.background),
        Triple("onSurface/surface", scheme.onSurface, scheme.surface),
        Triple("onSurfaceVariant/surfaceVariant", scheme.onSurfaceVariant, scheme.surfaceVariant),
        Triple("onSurface/surfaceContainerLow", scheme.onSurface, scheme.surfaceContainerLow),
        Triple("onSurface/surfaceContainer", scheme.onSurface, scheme.surfaceContainer),
        Triple("onSurface/surfaceContainerHigh", scheme.onSurface, scheme.surfaceContainerHigh),
        Triple("onSurface/surfaceContainerHighest", scheme.onSurface, scheme.surfaceContainerHighest),
        Triple("onSurfaceVariant/surfaceContainerHigh", scheme.onSurfaceVariant, scheme.surfaceContainerHigh),
        Triple("onPrimaryFixed/primaryFixed", scheme.onPrimaryFixed, scheme.primaryFixed),
        Triple("onSecondaryFixed/secondaryFixed", scheme.onSecondaryFixed, scheme.secondaryFixed),
        Triple("onTertiaryFixed/tertiaryFixed", scheme.onTertiaryFixed, scheme.tertiaryFixed),
        // Accent text drawn straight on the canvas: the assistant badge, a card's
        // eyebrow line, an inline error.
        Triple("primary/surface", scheme.primary, scheme.surface),
        Triple("tertiary/surface", scheme.tertiary, scheme.surface),
        Triple("error/surface", scheme.error, scheme.surface),
    )

    private fun assertAllPass(name: String, scheme: ColorScheme) {
        val failures = pairs(scheme)
            .map { (label, fg, bg) -> label to contrast(fg, bg) }
            .filter { (_, ratio) -> ratio < 4.5 }
            .joinToString("\n") { (label, ratio) -> "  %s: %.2f:1".format(label, ratio) }
        assertTrue("$name scheme below WCAG AA (4.5:1):\n$failures", failures.isEmpty())
    }

    @Test fun `light scheme clears AA on every text pair`() = assertAllPass("light", SuperinLightColors)

    @Test fun `dark scheme clears AA on every text pair`() = assertAllPass("dark", SuperinDarkColors)
}
```

- [ ] **Step 4: Run it and watch it fail**

```bash
./gradlew :platform-sdk:testDebugUnitTest --tests '*ColorSchemeContrastTest*'
```
Expected: compilation failure — `Unresolved reference: SuperinLightColors`.

- [ ] **Step 5: Write `Color.kt`**

Light is §2.1 of the spec verbatim. Dark is §2.2, **with the one documented
departure** noted in the comment: the prose's `#536DFE` measures 4.41:1 as accent
text on the dark surface and 4.07:1 against its own `onPrimary`, so it cannot
carry text at AA. It is replaced by `#BBC3FF` — not invented, but this palette's
own `inversePrimary` / `primaryFixedDim`, i.e. the same iris at a light tone,
which measures 10.94:1 and 10.08:1. The design's saturated blue survives where it
is a fill rather than a text colour: `primaryContainer #2A337E` is untouched.

```kotlin
package com.superin.platform.sdk.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * The "Modern Material Iris" palette.
 *
 * Light is copied verbatim from the design system's machine token block — the
 * one Stitch renders the mockups from. Where that block and the document's prose
 * disagree (they do, on `primary`), the block wins, because it is what the
 * approved screens are drawn with.
 *
 * Note `primaryContainer` is more saturated than `primary`, inverting the usual
 * M3 relation. That is the design's intent: the saturated container is the chat
 * user bubble, the selected chip and the tonal button in every mockup.
 */
internal val SuperinLightColors = lightColorScheme(
    primary = Color(0xFF183CE6),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF3D5AFE),
    onPrimaryContainer = Color(0xFFF1F0FF),
    inversePrimary = Color(0xFFBBC3FF),
    secondary = Color(0xFF006B5E),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFF94F0DF),
    onSecondaryContainer = Color(0xFF006F62),
    tertiary = Color(0xFF006429),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFF0B7F38),
    onTertiaryContainer = Color(0xFFCAFFCC),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF93000A),
    background = Color(0xFFF9F9FC),
    onBackground = Color(0xFF1A1C1E),
    surface = Color(0xFFF9F9FC),
    onSurface = Color(0xFF1A1C1E),
    surfaceVariant = Color(0xFFE2E2E5),
    onSurfaceVariant = Color(0xFF444656),
    surfaceDim = Color(0xFFDADADC),
    surfaceBright = Color(0xFFF9F9FC),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF3F3F6),
    surfaceContainer = Color(0xFFEEEEF0),
    surfaceContainerHigh = Color(0xFFE8E8EA),
    surfaceContainerHighest = Color(0xFFE2E2E5),
    surfaceTint = Color(0xFF2848EE),
    outline = Color(0xFF757688),
    outlineVariant = Color(0xFFC5C5D9),
    inverseSurface = Color(0xFF2F3133),
    inverseOnSurface = Color(0xFFF0F0F3),
    primaryFixed = Color(0xFFDEE0FF),
    primaryFixedDim = Color(0xFFBBC3FF),
    onPrimaryFixed = Color(0xFF000F5D),
    onPrimaryFixedVariant = Color(0xFF002CCD),
    secondaryFixed = Color(0xFF97F3E2),
    secondaryFixedDim = Color(0xFF7AD7C6),
    onSecondaryFixed = Color(0xFF00201B),
    onSecondaryFixedVariant = Color(0xFF005047),
    tertiaryFixed = Color(0xFF93F9A2),
    tertiaryFixedDim = Color(0xFF77DC89),
    onTertiaryFixed = Color(0xFF002109),
    onTertiaryFixedVariant = Color(0xFF005321),
)

/**
 * Dark, from the one place the design document describes one: its prose.
 *
 * Roles the prose names are copied as written. Roles it omits take this
 * palette's own `*Fixed` values, which are that hue's light/dark text tones and
 * are already part of the design — nothing here is invented. The four `error`
 * roles and `scrim` keep the `darkColorScheme()` defaults, because the prose's
 * dark error IS the M3 baseline and restating it would only invite drift. The
 * six `*Fixed` roles are theme-independent by M3 definition, so they repeat the
 * light values.
 *
 * ONE DEPARTURE, measured: the prose's dark `primary #536DFE` fails the AA the
 * same document claims — 4.41:1 as text on `surface`, 4.07:1 against a dark
 * `onPrimary`, and 4.21:1 against white. No `onPrimary` rescues it; the tone is
 * a light-theme primary, not a dark-theme one. It is replaced by `#BBC3FF`,
 * which this palette already contains as `inversePrimary`/`primaryFixedDim`, and
 * which measures 10.94:1 and 10.08:1. The saturated blue is not lost: the
 * design uses it as a *fill*, and `primaryContainer #2A337E` is untouched.
 */
internal val SuperinDarkColors = darkColorScheme(
    primary = Color(0xFFBBC3FF),
    onPrimary = Color(0xFF000F5D),
    primaryContainer = Color(0xFF2A337E),
    onPrimaryContainer = Color(0xFFDDE1FF),
    inversePrimary = Color(0xFF183CE6),
    secondary = Color(0xFF4DB6AC),
    onSecondary = Color(0xFF00201B),
    secondaryContainer = Color(0xFF004D40),
    onSecondaryContainer = Color(0xFF97F3E2),
    tertiary = Color(0xFF4ADE80),
    onTertiary = Color(0xFF002109),
    tertiaryContainer = Color(0xFF005321),
    onTertiaryContainer = Color(0xFF93F9A2),
    background = Color(0xFF121316),
    onBackground = Color(0xFFE2E2E6),
    surface = Color(0xFF121316),
    onSurface = Color(0xFFE2E2E6),
    surfaceVariant = Color(0xFF44474E),
    onSurfaceVariant = Color(0xFFC4C6D0),
    surfaceDim = Color(0xFF121316),
    surfaceBright = Color(0xFF383C43),
    surfaceContainerLowest = Color(0xFF0D0E11),
    surfaceContainerLow = Color(0xFF1A1C20),
    surfaceContainer = Color(0xFF22252A),
    surfaceContainerHigh = Color(0xFF2D3137),
    surfaceContainerHighest = Color(0xFF383C43),
    surfaceTint = Color(0xFFBBC3FF),
    outline = Color(0xFF8E9099),
    outlineVariant = Color(0xFF44474E),
    inverseSurface = Color(0xFFE2E2E6),
    inverseOnSurface = Color(0xFF1A1C1E),
    primaryFixed = Color(0xFFDEE0FF),
    primaryFixedDim = Color(0xFFBBC3FF),
    onPrimaryFixed = Color(0xFF000F5D),
    onPrimaryFixedVariant = Color(0xFF002CCD),
    secondaryFixed = Color(0xFF97F3E2),
    secondaryFixedDim = Color(0xFF7AD7C6),
    onSecondaryFixed = Color(0xFF00201B),
    onSecondaryFixedVariant = Color(0xFF005047),
    tertiaryFixed = Color(0xFF93F9A2),
    tertiaryFixedDim = Color(0xFF77DC89),
    onTertiaryFixed = Color(0xFF002109),
    onTertiaryFixedVariant = Color(0xFF005321),
)
```

- [ ] **Step 6: Run the contrast test to verify it passes**

```bash
./gradlew :platform-sdk:testDebugUnitTest --tests '*ColorSchemeContrastTest*'
```
Expected: PASS, both tests. If a pair reports below 4.5, the failure message
names it and the ratio — fix the hex against the spec, do not lower the
threshold.

*(If `androidx.compose.ui.graphics.Color` cannot load in a plain JVM unit test,
the fallback is to compare against `0xFF183CE6`-style `Long`s and pull channels
with shifts. It is expected to load: `Color` is a Kotlin value class with its own
colour spaces and touches no `android.graphics` API.)*

- [ ] **Step 7: Write `Type.kt`, `Shape.kt`, `Spacing.kt`**

`Type.kt` — the 15 tiers of spec §2.3:

```kotlin
package com.superin.platform.sdk.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.sp
import com.superin.platform.sdk.R

private val BeVietnamPro = FontFamily(
    Font(R.font.superin_bevietnampro_regular, FontWeight.Normal),
    Font(R.font.superin_bevietnampro_medium, FontWeight.Medium),
    Font(R.font.superin_bevietnampro_semibold, FontWeight.SemiBold),
)

/**
 * Centre the extra leading instead of stacking it above the line.
 *
 * The design's line-heights are 1.4-1.6x the font size, and the stated reason is
 * Vietnamese tone marks: `ệ`, `ở`, `ứ` need room *above* the glyph, and the
 * default alignment would spend that room below it.
 */
private val Diacritics = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.None,
)

private fun tier(size: Int, lineHeight: Int, weight: FontWeight, tracking: Float) = TextStyle(
    fontFamily = BeVietnamPro,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = tracking.sp,
    lineHeightStyle = Diacritics,
)

internal val SuperinTypography = Typography(
    displayLarge = tier(57, 68, FontWeight.Normal, -0.25f),
    displayMedium = tier(45, 56, FontWeight.Normal, 0f),
    // No design tier for displaySmall; the M3 metric, in the design's font.
    displaySmall = tier(36, 44, FontWeight.Normal, 0f),
    headlineLarge = tier(32, 44, FontWeight.SemiBold, 0f),
    headlineMedium = tier(24, 34, FontWeight.SemiBold, 0f),
    headlineSmall = tier(20, 30, FontWeight.SemiBold, 0f),
    titleLarge = tier(22, 32, FontWeight.Medium, 0f),
    titleMedium = tier(16, 24, FontWeight.SemiBold, 0.15f),
    titleSmall = tier(14, 22, FontWeight.SemiBold, 0.1f),
    bodyLarge = tier(16, 26, FontWeight.Normal, 0.5f),
    bodyMedium = tier(14, 22, FontWeight.Normal, 0.25f),
    bodySmall = tier(12, 18, FontWeight.Normal, 0.4f),
    labelLarge = tier(14, 20, FontWeight.Medium, 0.1f),
    labelMedium = tier(12, 16, FontWeight.Medium, 0.5f),
    labelSmall = tier(11, 16, FontWeight.Medium, 0.5f),
)
```

`Shape.kt`:

```kotlin
package com.superin.platform.sdk.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

internal val SuperinShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/**
 * The design's pill: every button, chip and composer bar in it.
 *
 * Outside [SuperinShapes] because M3 has five shape slots and this is a sixth
 * thing — a fully rounded end cap, not a corner radius. Public and named here so
 * four screens do not each spell `RoundedCornerShape(percent = 50)`.
 */
val PillShape = RoundedCornerShape(percent = 50)
```

`Spacing.kt`:

```kotlin
package com.superin.platform.sdk.ui.theme

import androidx.compose.ui.unit.dp

/**
 * The design's 8dp grid, as the subset the screens actually use.
 *
 * A plain object, not a CompositionLocal: these do not vary by theme, so a
 * local would buy a lookup and nothing else. It lives here rather than in `:app`
 * because a plugin ui module cannot depend on `:app`, and a plugin laying out to
 * a different grid is exactly the inconsistency this exists to stop.
 */
object Spacing {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val base = 16.dp
    val lg = 20.dp
    val xl = 24.dp
    val xxl = 32.dp

    /** Horizontal page margin — `margin-compact` in the design. */
    val screenMargin = 16.dp
}
```

- [ ] **Step 8: Move `SuperinTheme` into the SDK**

Create `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/theme/Theme.kt`:

```kotlin
package com.superin.platform.sdk.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable

/**
 * The app's theme, and the one place the design system is assembled.
 *
 * It lives in `:platform-sdk`, not `:app`, because a plugin ui module may not
 * depend on `:app` — so this is the only module from which the shell and every
 * plugin can share one palette. At runtime a plugin screen would inherit the
 * theme anyway (the shell wraps the whole NavHost), but a plugin's `@Preview`
 * would not, and a preview that lies about the design is worse than none.
 *
 * Dynamic colour stays unwired: Android 12's wallpaper extraction would override
 * the palette this design specifies, which is the opposite of the point.
 */
@Composable
fun SuperinTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) SuperinDarkColors else SuperinLightColors,
        typography = SuperinTypography,
        shapes = SuperinShapes,
        content = content,
    )
}
```

Then delete the old one and repoint its three callers:

```bash
git rm app/src/main/kotlin/com/superin/app/ui/theme/Theme.kt
```

In `MainActivity.kt`, `ui/ChatMarkdown.kt` and `src/test/.../ui/StoreScreenTest.kt`,
replace `import com.superin.app.ui.theme.SuperinTheme` with
`import com.superin.platform.sdk.ui.theme.SuperinTheme`.

- [ ] **Step 9: Add the shared back-arrow description and the preview dependency**

`platform/android/sdk/src/main/res/values/strings.xml`:
```xml
<string name="superin_cd_back">Back</string>
```
`platform/android/sdk/src/main/res/values-vi/strings.xml`:
```xml
<string name="superin_cd_back">Quay lại</string>
```

In `build-logic/src/main/kotlin/superin.plugin-ui.gradle.kts`, inside
`dependencies { }`, so a plugin can write a `@Preview` against the real theme:

```kotlin
    add("implementation", libs.findLibrary("compose-ui-tooling-preview").get())
```

(`compose-ui-tooling-preview` already exists in `gradle/libs.versions.toml`; no
catalog change.)

- [ ] **Step 10: Record the rule in AGENTS.md**

Add one bullet, next to the existing UI rules:

```markdown
- Design tokens come from `:platform-sdk`'s `ui.theme`: colours from
  `MaterialTheme.colorScheme`, text from `MaterialTheme.typography`, corners from
  `MaterialTheme.shapes`, and gaps from `Spacing`. No raw `Color(0x…)` and no
  bare `dp` literal for a gap in a screen — the palette is checked for WCAG AA
  by `ColorSchemeContrastTest`, and a hard-coded colour escapes that check.
  Regenerate the fonts and icons with
  `uv run python tools/assets/fetch_design_assets.py`.
```

- [ ] **Step 11: Run the gates**

```bash
./gradlew ktlintFormat
uv run python tools/lint/check_isolation.py
uv run python tools/lint/check_composable_strings.py
./gradlew :app:assembleDebug :app:testDebugUnitTest :platform-sdk:testDebugUnitTest :apps-todo-ui:testDebugUnitTest
```
Expected: all green. The app now renders the design's palette and font with no
screen rewritten yet — a good moment to look at it on a device.

- [ ] **Step 12: Commit**

```bash
git add -A
git commit -m "feat(ui): the Modern Material Iris design tokens, shared from :platform-sdk

Palette, type scale, shapes and spacing from the Stitch design system, with
the fonts and Material Symbols the screens need. SuperinTheme moves out of
:app so plugin previews render the real design rather than the M3 baseline.

The dark primary the design's prose gives fails the AA that same document
claims; it is replaced by this palette's own light-tone iris, and
ColorSchemeContrastTest holds every text pair in both schemes to 4.5:1."
```

---

### Task 2: Shell — edge-to-edge, vector navigation, the Hồ sơ tab

**Files:**
- Modify: `app/src/main/kotlin/com/superin/app/MainActivity.kt`
- Modify: `app/src/main/kotlin/com/superin/app/CardRouting.kt`
- Modify: `app/src/main/res/values/strings.xml`, `app/src/main/res/values-vi/strings.xml`
- Test: `app/src/test/kotlin/com/superin/app/ChatCardRoutingTest.kt`

**Interfaces:**
- Consumes: `SuperinTheme`, `Spacing`, `R.drawable.superin_ic_*`, `R.string.superin_cd_back` (Task 1)
- Produces:
  - `fun appTitleForRoute(route: String?, state: StoreUiState): String?` in `CardRouting.kt`
  - route `"profile"` replacing `"settings"`; `ProfileScreen` is stubbed here and filled in Task 3

- [ ] **Step 1: Write the failing test for the plugin route's title**

A plugin route's top bar is the shell's, and the title comes from the catalogue
the Store already loaded. That lookup is pure, so it is tested rather than
eyeballed — the same reason `routeForCard` and `installedApps` live in this file.
Append to `app/src/test/kotlin/com/superin/app/ChatCardRoutingTest.kt`:

```kotlin
Add `org.junit.Assert.assertNull` to the imports, plus `StoreAppOut`,
`StoreUiState` and `appTitleForRoute`.

    private fun catalog(vararg apps: StoreAppOut) = StoreUiState.Data(apps.toList())

    private fun app(id: String, name: String) = StoreAppOut(
        id = id, name = name, description = "d", icon = "x", premium = false, installed = true,
    )

    @Test
    fun `a plugin route takes its title from the catalog`() {
        assertEquals(
            "Việc cần làm",
            appTitleForRoute("apps/todo", catalog(app("todo", "Việc cần làm"))),
        )
    }

    @Test
    fun `a shell route has no plugin title`() {
        assertNull(appTitleForRoute("chat", catalog(app("todo", "Việc cần làm"))))
    }

    @Test
    fun `an unloaded catalog yields no title rather than a wrong one`() {
        assertNull(appTitleForRoute("apps/todo", StoreUiState.Loading))
    }

    @Test
    fun `a route for an app not in the catalog yields no title`() {
        assertNull(appTitleForRoute("apps/notes", catalog(app("todo", "Việc cần làm"))))
    }
```

- [ ] **Step 2: Run it and watch it fail**

```bash
./gradlew :app:testDebugUnitTest --tests '*ChatCardRoutingTest*'
```
Expected: compilation failure — `Unresolved reference: appTitleForRoute`.

- [ ] **Step 3: Implement it in `CardRouting.kt`**

```kotlin
/**
 * The title the shell puts on a plugin route's top bar, or null when there is
 * none to show yet.
 *
 * Null rather than the app id: an id is a developer-facing string, and showing
 * one for the half-second before the catalogue lands is worse than showing
 * nothing. Same reason `installedApps` returns null rather than an empty list —
 * "not known yet" is not "nothing".
 *
 * `AppEntry` deliberately carries no display name (it is a plugin contract, not
 * a copy deck), so the catalogue the Store already fetched is the only source.
 */
fun appTitleForRoute(route: String?, state: StoreUiState): String? {
    if (route == null) return null
    return (state as? StoreUiState.Data)
        ?.apps
        ?.firstOrNull { AppRegistry.routeOf(it.id) == route }
        ?.name
}
```

Matched by asking `AppRegistry` for each app's route rather than by stripping a
prefix off the incoming one. `routeOf` is documented as the single place a
plugin's route is named; a second place that knows the route's *shape* is a
second place to forget when it changes.

- [ ] **Step 4: Run the test to verify it passes**

```bash
./gradlew :app:testDebugUnitTest --tests '*ChatCardRoutingTest*'
```
Expected: PASS.

- [ ] **Step 5: Add the shell's strings**

`app/src/main/res/values/strings.xml` — add, and change the four tab labels to
the design's wording:

```xml
    <string name="tab_chat">Chat</string>
    <string name="tab_store">Store</string>
    <string name="tab_apps">My apps</string>
    <string name="tab_profile">Profile</string>
```
`app/src/main/res/values-vi/strings.xml`:
```xml
    <string name="tab_chat">Trò chuyện</string>
    <string name="tab_store">Cửa hàng</string>
    <string name="tab_apps">App của tôi</string>
    <string name="tab_profile">Hồ sơ</string>
```
Remove `tab_settings` from both files once nothing references it.

- [ ] **Step 6: Rewrite the shell (kta-compose-developer)**

Per AGENTS.md this is `@Composable` work: dispatch `kta-compose-developer` with
the brief below. Everything outside the composables (the `TABS` list, imports)
may be edited directly.

> Rewrite `Shell` and `MainActivity.onCreate` in
> `app/src/main/kotlin/com/superin/app/MainActivity.kt`.
>
> - `onCreate` calls `androidx.activity.enableEdgeToEdge()` before `setContent`.
> - `Tab` changes `icon: String` to `@DrawableRes icon: Int`. `TABS` becomes
>   `chat`→`superin_ic_chat`, `store`→`superin_ic_storefront`,
>   `apps`→`superin_ic_apps`, `profile`→`superin_ic_account_circle`, with labels
>   `tab_chat`, `tab_store`, `tab_apps`, `tab_profile`. The `"settings"` route
>   becomes `"profile"` and calls `ProfileScreen`.
> - `NavigationBarItem`'s `icon` becomes
>   `Icon(painterResource(tab.icon), contentDescription = null)` — null because
>   the item's own `label` already names it, and TalkBack would otherwise say it
>   twice. Leave `NavigationBarItemDefaults` alone: the design's selected pill is
>   `secondaryContainer` on `onSecondaryContainer`, which is the M3 default.
> - `Scaffold` gains `contentWindowInsets = WindowInsets(0)`. Each screen draws
>   its own `TopAppBar` and consumes the status-bar inset itself; `NavigationBar`
>   consumes the navigation-bar inset by default. Keep the existing
>   `Box(Modifier.padding(padding))` around the `NavHost`.
> - `Shell` gains `val storeState by storeViewModel.state.collectAsStateWithLifecycle()`.
>   It sits beside the existing `entitledAppIds` collector, which stays — that is
>   a different flow answering an entitlement question in which null means "not
>   known yet", and `routeForCard` depends on the distinction. Task 7 reuses
>   `storeState`; do not let a second collector of the same flow appear later.
> - Every plugin route wraps `entry.Content(graph.platformContext)` in a
>   `Column` under a `TopAppBar` whose title is
>   `appTitleForRoute(currentRoute, storeState)` (render nothing when null) and
>   whose `navigationIcon` is an `IconButton` calling
>   `navController.popBackStack()`, showing `superin_ic_arrow_back` with
>   `contentDescription = stringResource(R.string.superin_cd_back)`.
> - The tab navigation block (`popUpTo` / `launchSingleTop` / `restoreState`) is
>   unchanged — it is what keeps each tab's back stack and ViewModel alive.
> - Nothing else about the graph, the ViewModels or `entitledAppIds` changes.

Add a temporary `ProfileScreen(onSignOut: () -> Unit)` that simply delegates to
the existing `SettingsScreen`, so this task compiles on its own; Task 3 replaces
it.

- [ ] **Step 7: Review the diff**

Run `kta-code-review` over the Kotlin diff, as AGENTS.md requires.

- [ ] **Step 8: Run the gates and commit**

```bash
./gradlew ktlintFormat
uv run python tools/lint/check_composable_strings.py
./gradlew :app:assembleDebug :app:testDebugUnitTest
git add -A
git commit -m "feat(ui): edge-to-edge shell with the design's navigation bar

Emoji tab icons become vector Material Symbols, the fourth tab becomes Hồ
sơ, and a plugin route gets a real top bar with a back arrow titled from the
catalog the Store already loaded."
```

---

### Task 3: The Hồ sơ screen

**Files:**
- Create: `app/src/main/kotlin/com/superin/app/ui/ProfileScreen.kt`
- Delete: `app/src/main/kotlin/com/superin/app/ui/SettingsScreen.kt`
- Modify: `app/src/main/res/values/strings.xml`, `values-vi/strings.xml`
- Test: `app/src/test/kotlin/com/superin/app/ui/ProfileScreenTest.kt`

**Interfaces:**
- Consumes: `SuperinTheme`, `Spacing`, `superin_ic_account_circle`, `superin_ic_logout`
- Produces: `ProfileScreen(onSignOut: () -> Unit)`

- [ ] **Step 1: Add the strings**

`values/strings.xml`:
```xml
    <string name="profile_title">Profile</string>
    <string name="profile_signed_in">Signed in</string>
    <string name="profile_section_settings">Settings</string>
```
`values-vi/strings.xml`:
```xml
    <string name="profile_title">Hồ sơ</string>
    <string name="profile_signed_in">Đã đăng nhập</string>
    <string name="profile_section_settings">Cài đặt</string>
```
`settings_language*` and `settings_sign_out` keep their names in both files.

- [ ] **Step 2: Write the failing test**

The rewrite's one real risk is dropping the sign-out wiring, which nothing else
would notice until a user tried to sign out. Create
`app/src/test/kotlin/com/superin/app/ui/ProfileScreenTest.kt`:

```kotlin
package com.superin.app.ui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.superin.app.R
import com.superin.platform.sdk.ui.theme.SuperinTheme
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
// Same reason as StoreScreenTest: the real Application builds AppGraph, which
// needs an AndroidKeyStore Robolectric does not shadow.
@Config(application = android.app.Application::class)
class ProfileScreenTest {

    // The dispatcher-taking overload, matching StoreScreenTest. This screen has
    // no ViewModel, so Dispatchers.setMain is unnecessary; using the same rule
    // signature keeps one idiom in the module.
    @get:Rule val compose = createComposeRule(StandardTestDispatcher())

    @Test
    fun `sign out button reports the tap`() {
        var signedOut = false
        compose.setContent { SuperinTheme { ProfileScreen(onSignOut = { signedOut = true }) } }

        compose
            .onNodeWithText(RuntimeEnvironment.getApplication().getString(R.string.settings_sign_out))
            .performClick()

        assertTrue(signedOut)
    }
}
```

- [ ] **Step 3: Run it and watch it fail**

```bash
./gradlew :app:testDebugUnitTest --tests '*ProfileScreenTest*'
```
Expected: FAIL — the stub `ProfileScreen` from Task 2 delegates to
`SettingsScreen`, which is being replaced; once `SettingsScreen.kt` is deleted in
the next step this is an unresolved reference. Either way, red before green.

- [ ] **Step 4: Write the screen (kta-compose-developer)**

> Create `app/src/main/kotlin/com/superin/app/ui/ProfileScreen.kt` with
> `@Composable fun ProfileScreen(onSignOut: () -> Unit = {})`, then delete
> `SettingsScreen.kt` and the temporary stub in `MainActivity.kt`.
>
> Layout, top to bottom, in a `Column` that fills the screen, scrollable:
> - `TopAppBar` titled `R.string.profile_title`.
> - Account card: `Card` with `colors = surfaceContainerLow`,
>   `shape = MaterialTheme.shapes.medium`, padding `Spacing.base`, containing a
>   `Row`: a 56dp `superin_ic_account_circle` tinted `primary`, then
>   `R.string.profile_signed_in` as `titleMedium`. No name and no e-mail — the
>   client holds neither (see spec §7); do not invent a placeholder.
> - `R.string.profile_section_settings` as `titleSmall`, `Spacing.lg` above it.
> - The three language rows, carried over from `SettingsScreen` **unchanged in
>   behaviour**: the same `LanguageOption`/`LANGUAGES` list, the same
>   `AppCompatDelegate.getApplicationLocales()` read on entry and
>   `setApplicationLocales` on select, including the comment explaining why the
>   value is read once. Each row is at least 48dp tall and keeps
>   `Modifier.selectable(..., role = Role.RadioButton)`.
> - A `TextButton` at the end with `superin_ic_logout` and
>   `R.string.settings_sign_out`, `contentColor = MaterialTheme.colorScheme.error`,
>   calling `onSignOut`.
>
> Horizontal padding `Spacing.screenMargin` throughout; vertical gaps from
> `Spacing`.

- [ ] **Step 5: Run the test to verify it passes**

```bash
./gradlew :app:testDebugUnitTest --tests '*ProfileScreenTest*'
```
Expected: PASS.

- [ ] **Step 6: Review, gate, commit**

```bash
./gradlew ktlintFormat
uv run python tools/lint/check_composable_strings.py
./gradlew :app:assembleDebug :app:testDebugUnitTest
git add -A
git commit -m "feat(ui): Hồ sơ replaces the Settings screen

Account block, the language settings unchanged in behaviour, and sign-out in
the error tone. No name or e-mail: the client holds only tokens and the
access token's claims are sub/typ/iat/exp."
```

---

### Task 4: The Store screen

**Files:**
- Modify: `app/src/main/kotlin/com/superin/app/ui/StoreScreen.kt`
- Modify: `app/src/main/res/values/strings.xml`, `values-vi/strings.xml`
- Test: `app/src/test/kotlin/com/superin/app/ui/StoreScreenTest.kt`

**Interfaces:**
- Consumes: `SuperinTheme`, `Spacing`, `superin_ic_{extension,add_task,open_in_new}`
- Produces: `StoreScreen(vm: StoreViewModel, onOpenApp: (appId: String) -> Unit)` —
  note the **new second parameter**; the shell passes
  `{ appId -> navController.navigate(AppRegistry.routeOf(appId)) }`, the same
  lambda it already passes to `AppsScreen`.

- [ ] **Step 1: Add the strings**

`values/strings.xml`:
```xml
    <string name="store_title">Mini-app store</string>
    <string name="store_intro_title">Extension library</string>
    <string name="store_intro_body">Extend what the assistant can do with mini-apps. They install instantly and use no storage on your phone.</string>
    <string name="store_filter_all">All (%1$d)</string>
    <string name="store_filter_installed">Installed (%1$d)</string>
    <string name="store_badge_premium">Premium</string>
    <string name="action_open">Open</string>
```
`values-vi/strings.xml`:
```xml
    <string name="store_title">Cửa hàng Mini-app</string>
    <string name="store_intro_title">Kho ứng dụng mở rộng</string>
    <string name="store_intro_body">Mở rộng năng lực của trợ lý bằng các app con. Cài đặt ngay lập tức, không tốn dung lượng máy.</string>
    <string name="store_filter_all">Tất cả (%1$d)</string>
    <string name="store_filter_installed">Đã cài (%1$d)</string>
    <string name="store_badge_premium">Nâng cao</string>
    <string name="action_open">Mở</string>
```

- [ ] **Step 2: Write the failing test**

`StoreScreenTest`'s two existing tests must keep passing untouched — they are the
regression check that per-app `enabled` wiring survived the rewrite. Add one
test for the behaviour the redesign introduces: an installed app offers *Open*,
not *Install*.

```kotlin
    private fun mixedViewModel(): StoreViewModel {
        // One installed, one not: the redesign gives them different buttons, and
        // conflating the two states is the mistake this catches.
        val apps = """
            [{"id":"todo","name":"Todo","description":"d","icon":"x","premium":false,"installed":true},
             {"id":"notes","name":"Notes","description":"d","icon":"y","premium":false,"installed":false}]
        """.trimIndent()
        val http = platformHttp(dispatcher) { respond(apps, HttpStatusCode.OK, JSON_HEADERS) }
        return StoreViewModel(StoreApi(http))
    }

    private val openLabel: String
        get() = RuntimeEnvironment.getApplication().getString(R.string.action_open)

    @Test
    fun `an installed app offers open and an uninstalled one offers install`() {
        val vm = mixedViewModel()
        var opened: String? = null
        compose.setContent { SuperinTheme { StoreScreen(vm) { appId -> opened = appId } } }
        vm.refresh()
        compose.waitForIdle()

        compose.onAllNodesWithText(openLabel).assertCountEquals(1)
        compose.onAllNodesWithText(installLabel).assertCountEquals(1)

        compose.onNodeWithText(openLabel).performClick()
        assertEquals("todo", opened)
    }
```

Add the imports it needs: `androidx.compose.ui.test.assertCountEquals`,
`androidx.compose.ui.test.onNodeWithText`,
`androidx.compose.ui.test.performClick`, `org.junit.Assert.assertEquals`. The two
existing tests get the new trailing lambda too — pass `{}`.

- [ ] **Step 3: Run it and watch it fail**

```bash
./gradlew :app:testDebugUnitTest --tests '*StoreScreenTest*'
```
Expected: compilation failure — `StoreScreen` takes one argument.

- [ ] **Step 4: Rewrite the screen (kta-compose-developer)**

> Rewrite `app/src/main/kotlin/com/superin/app/ui/StoreScreen.kt`.
> Signature becomes
> `StoreScreen(vm: StoreViewModel, onOpenApp: (appId: String) -> Unit)`.
>
> `Loading` and `Error` branches keep their current structure and strings,
> restyled with `Spacing` and the theme. `Data` renders, in a `Column`:
> - `TopAppBar` titled `R.string.store_title`.
> - The existing inline install error, unchanged in placement and behaviour:
>   above the list, `error` colour, list still rendered beneath it.
> - Intro block: a `Row` with `superin_ic_extension` tinted `primary` and
>   `R.string.store_intro_title` as `headlineSmall`, then
>   `R.string.store_intro_body` as `bodyMedium` in `onSurfaceVariant`.
> - A `Row` of two `FilterChip`s, `Spacing.sm` apart, holding a local
>   `var showInstalledOnly by remember { mutableStateOf(false) }`. Labels are
>   `store_filter_all` with `state.apps.size` and `store_filter_installed` with
>   the count of `state.apps.filter { it.installed }`. Give each
>   `Modifier.minimumInteractiveComponentSize()` — a 32dp chip is below the 48dp
>   touch target.
> - A `LazyColumn`, `contentPadding` `Spacing.screenMargin`, items spaced
>   `Spacing.md`, over the filtered list, keyed by `it.id`. Each item is a `Card`
>   with `containerColor = surfaceContainer`, `shape = shapes.medium`, padding
>   `Spacing.base`:
>   - A 52dp `Box` with `shapes.large`, `primaryFixed` background, centring
>     `Text(app.icon)` (the server's emoji) at `headlineSmall`.
>   - A `Column` taking the remaining width: `app.name` as `titleMedium`; when
>     `app.premium`, a pill next to it — `tertiaryFixed` background,
>     `onTertiaryFixed` text, `labelSmall`, `R.string.store_badge_premium`;
>     `app.description` as `bodySmall` in `onSurfaceVariant`.
>   - The action, 48dp tall and pill-shaped
>     (`PillShape`), disabled while
>     `app.id in state.pending`:
>     installed → `FilledTonalButton` with `superin_ic_open_in_new` and
>     `R.string.action_open`, calling `onOpenApp(app.id)`;
>     not installed → `Button` with `superin_ic_add_task` and
>     `R.string.action_install`, calling `vm.install(app.id)`.
>     Icon `contentDescription = null` — the button's own text names the action.
>
> There is no uninstall button here any more; it moves to App của tôi (Task 5).

- [ ] **Step 5: Wire the new parameter in the shell**

In `MainActivity.kt`:
```kotlin
                composable("store") {
                    StoreScreen(storeViewModel) { appId ->
                        navController.navigate(AppRegistry.routeOf(appId))
                    }
                }
```

- [ ] **Step 6: Run the tests to verify they pass**

```bash
./gradlew :app:testDebugUnitTest --tests '*StoreScreenTest*'
```
Expected: PASS, all three — including the two pre-existing ones, unchanged in
intent.

- [ ] **Step 7: Review, gate, commit**

```bash
./gradlew ktlintFormat
uv run python tools/lint/check_composable_strings.py
./gradlew :app:assembleDebug :app:testDebugUnitTest
git add -A
git commit -m "feat(ui): the Store screen on the new design

Tonal app cards with the premium badge, All/Installed filter chips over the
loaded catalog, and an installed app now opening rather than uninstalling —
uninstall moves to App của tôi, where the design puts it."
```

---

### Task 5: The App của tôi screen

**Files:**
- Modify: `app/src/main/kotlin/com/superin/app/ui/AppsScreen.kt`
- Modify: `app/src/main/res/values/strings.xml`, `values-vi/strings.xml`
- Test: `app/src/test/kotlin/com/superin/app/ui/AppsScreenTest.kt`

**Interfaces:**
- Consumes: `SuperinTheme`, `Spacing`, `superin_ic_{more_vert,open_in_new,delete,extension}`
- Produces: `AppsScreen(vm: StoreViewModel, onOpenApp: (appId: String) -> Unit, onBrowseStore: () -> Unit)`
  — the third parameter is **new**: the empty state needs a way into the Store.

- [ ] **Step 1: Add the strings**

`values/strings.xml`:
```xml
    <string name="apps_title">My apps</string>
    <string name="apps_section_active">Active</string>
    <string name="apps_action_open">Open app</string>
    <string name="apps_action_browse_store">Browse the Store</string>
    <string name="cd_app_options">Options for %1$s</string>
```
`values-vi/strings.xml`:
```xml
    <string name="apps_title">App của tôi</string>
    <string name="apps_section_active">Đã kích hoạt</string>
    <string name="apps_action_open">Mở ứng dụng</string>
    <string name="apps_action_browse_store">Vào Cửa hàng</string>
    <string name="cd_app_options">Tùy chọn cho %1$s</string>
```
Change `action_uninstall` in `values-vi` from `Gỡ` to `Gỡ bỏ`, matching the
design's menu wording. `apps_empty` keeps its text in both files.

- [ ] **Step 2: Write the failing test**

Uninstall is arriving on this screen from another one, buried one tap deeper in
an overflow menu. If the menu item is wired to nothing the app silently loses the
ability to uninstall, and no other test would see it. Create
`app/src/test/kotlin/com/superin/app/ui/AppsScreenTest.kt`:

```kotlin
package com.superin.app.ui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.superin.app.JSON_HEADERS
import com.superin.app.R
import com.superin.app.StoreApi
import com.superin.app.StoreViewModel
import com.superin.app.platformHttp
import com.superin.platform.sdk.ui.theme.SuperinTheme
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class AppsScreenTest {

    private val dispatcher = StandardTestDispatcher()

    @get:Rule val compose = createComposeRule(dispatcher)

    private var deleted: String? = null

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun string(id: Int, vararg args: Any) =
        RuntimeEnvironment.getApplication().getString(id, *args)

    private fun viewModel(): StoreViewModel {
        val apps = """[{"id":"todo","name":"Todo","description":"d","icon":"x","premium":false,"installed":true}]"""
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Delete) deleted = request.url.encodedPath
            respond(apps, HttpStatusCode.OK, JSON_HEADERS)
        }
        return StoreViewModel(StoreApi(http))
    }

    @Test
    fun `the overflow menu uninstalls the app it belongs to`() {
        val vm = viewModel()
        compose.setContent { SuperinTheme { AppsScreen(vm, onOpenApp = {}, onBrowseStore = {}) } }
        vm.refresh()
        compose.waitForIdle()

        compose.onNodeWithContentDescription(string(R.string.cd_app_options, "Todo")).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(string(R.string.action_uninstall)).performClick()
        compose.waitForIdle()

        assertEquals("/v1/store/apps/todo/install", deleted)
    }
}
```

The path was checked against `StoreApi.uninstall`, which issues
`DELETE /v1/store/apps/$appId/install` — an entitlement is deleted, not the app.
The point of the test is that the menu reaches the ViewModel; if the API ever
moves, update the constant rather than dropping the assertion.

- [ ] **Step 3: Run it and watch it fail**

```bash
./gradlew :app:testDebugUnitTest --tests '*AppsScreenTest*'
```
Expected: FAIL — no node with that content description; the current screen is a
plain `ListItem` with no menu.

- [ ] **Step 4: Rewrite the screen (kta-compose-developer)**

> Rewrite `app/src/main/kotlin/com/superin/app/ui/AppsScreen.kt`. The signature
> and the `StoreUiState` branching are unchanged.
>
> `Data` renders a `Column`:
> - `TopAppBar` titled `R.string.apps_title`.
> - When `installedApps(state)` is empty: a centred `Column` with
>   `superin_ic_extension` tinted `onSurfaceVariant`, `R.string.apps_empty` as
>   `bodyLarge`, and a `Button` with `R.string.apps_action_browse_store` calling
>   a new `onBrowseStore: () -> Unit` parameter — the shell passes a lambda that
>   navigates to the `"store"` route using the same `popUpTo`/`launchSingleTop`/
>   `restoreState` block the navigation bar uses.
> - Otherwise a section header `Row`: `R.string.apps_section_active` as
>   `titleSmall`, then a count pill — `primaryFixed` background,
>   `onPrimaryFixed` text, `labelSmall`, the installed count.
> - A `LazyColumn`, `contentPadding` `Spacing.screenMargin`, items `Spacing.md`
>   apart, keyed by `it.id`. Each item is a `Card` with
>   `containerColor = surfaceContainerLow`, `shape = shapes.medium`, padding
>   `Spacing.base`:
>   - Header `Row`: a 48dp `Box` with `shapes.large` and `primaryContainer`
>     holding `Text(app.icon)`; `app.name` as `titleMedium` taking the remaining
>     width; an `IconButton` with `superin_ic_more_vert` whose
>     `contentDescription` is `stringResource(R.string.cd_app_options, app.name)`.
>   - That button toggles a per-row `var menuOpen by remember { mutableStateOf(false) }`
>     driving a `DropdownMenu` with exactly one `DropdownMenuItem`:
>     `superin_ic_delete` and `R.string.action_uninstall`, both in
>     `MaterialTheme.colorScheme.error`, calling `vm.uninstall(app.id)` and
>     closing the menu.
>   - A full-width `FilledTonalButton`, 48dp tall, pill-shaped, with
>     `superin_ic_open_in_new` and `R.string.apps_action_open`, calling
>     `onOpenApp(app.id)`, disabled while `app.id in state.pending`.

- [ ] **Step 5: Pass the new lambda from the shell**

```kotlin
                composable("apps") {
                    AppsScreen(
                        storeViewModel,
                        onOpenApp = { appId -> navController.navigate(AppRegistry.routeOf(appId)) },
                        onBrowseStore = {
                            navController.navigate("store") {
                                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                    )
                }
```

- [ ] **Step 6: Run the test to verify it passes**

```bash
./gradlew :app:testDebugUnitTest --tests '*AppsScreenTest*'
```
Expected: PASS.

- [ ] **Step 7: Review, gate, commit**

```bash
./gradlew ktlintFormat
uv run python tools/lint/check_composable_strings.py
./gradlew :app:assembleDebug :app:testDebugUnitTest
git add -A
git commit -m "feat(ui): App của tôi on the new design, and it owns uninstall

Per-app cards with an overflow menu carrying Gỡ bỏ, which the Store no
longer offers, plus a real empty state that routes to the Store."
```

---

### Task 6: Chat state — the tool trace and message timestamps

Plain Kotlin, no composables: written directly, tested with `kta-unit-test`.

**Files:**
- Modify: `app/src/main/kotlin/com/superin/app/ChatViewModel.kt`
- Test: `app/src/test/kotlin/com/superin/app/ChatViewModelTest.kt`

**Interfaces:**
- Produces:
  - `data class ToolStep(val tool: String, val ok: Boolean? = null, val elapsedMs: Long? = null)`
  - `ChatMessage(text, fromUser, cards, steps: List<ToolStep> = emptyList(), at: Long = System.currentTimeMillis())`
  - `fun resolveStep(steps: List<ToolStep>, tool: String, ok: Boolean, elapsedMs: Long?): List<ToolStep>`
  - `fun failUnresolvedSteps(steps: List<ToolStep>): List<ToolStep>`
  - `ChatViewModel(api: ChatApi, now: () -> Long = System::currentTimeMillis)`

- [ ] **Step 1: Write the failing tests**

Append to `app/src/test/kotlin/com/superin/app/ChatViewModelTest.kt`. The fake
clock returns a new value on each call so an elapsed time is deterministic.

```kotlin
    @Test
    fun `a started tool becomes an unresolved step on the reply`() = runTest(dispatcher) {
        val api = FakeChatApi(
            listOf(
                ChatEvent(ChatEvent.Type.tool_started, tool = "todo_add"),
                ChatEvent(ChatEvent.Type.text, text = "Đã thêm."),
                ChatEvent(ChatEvent.Type.done),
            ),
        )
        val vm = ChatViewModel(api)

        vm.send("thêm việc")
        advanceUntilIdle()

        val steps = vm.state.value.messages.last().steps
        assertEquals(listOf("todo_add"), steps.map { it.tool })
        assertNull(steps.single().ok)
    }

    @Test
    fun `a finished tool resolves its step and records the elapsed time`() = runTest(dispatcher) {
        val api = FakeChatApi(
            listOf(
                ChatEvent(ChatEvent.Type.tool_started, tool = "todo_add"),
                ChatEvent(ChatEvent.Type.tool_finished, tool = "todo_add", ok = true),
                ChatEvent(ChatEvent.Type.text, text = "Đã thêm."),
                ChatEvent(ChatEvent.Type.done),
            ),
        )
        // 1000, 1120, 1240, ... — one tick per call, so the gap is knowable.
        var tick = 1000L
        val vm = ChatViewModel(api) { tick.also { tick += 120 } }

        vm.send("thêm việc")
        advanceUntilIdle()

        val step = vm.state.value.messages.last().steps.single()
        assertEquals(true, step.ok)
        assertEquals(120L, step.elapsedMs)
    }

    @Test
    fun `a stream that ends mid-tool does not leave a step spinning forever`() = runTest(dispatcher) {
        val api = FakeChatApi(
            listOf(
                ChatEvent(ChatEvent.Type.tool_started, tool = "todo_add"),
                ChatEvent(ChatEvent.Type.error, errorCode = "llm_unavailable"),
            ),
        )
        val vm = ChatViewModel(api)

        vm.send("thêm việc")
        advanceUntilIdle()

        // false, not null: the turn is over, so "still running" is no longer true.
        assertEquals(false, vm.state.value.messages.last().steps.single().ok)
    }

    @Test
    fun `the same tool called twice resolves the calls in order`() {
        val steps = listOf(ToolStep("todo_add"), ToolStep("todo_add"))

        val first = resolveStep(steps, "todo_add", ok = true, elapsedMs = 10)

        assertEquals(listOf(true, null), first.map { it.ok })
        assertEquals(listOf(true, false), resolveStep(first, "todo_add", ok = false, elapsedMs = 20).map { it.ok })
    }

    @Test
    fun `resolving an unknown tool changes nothing`() {
        val steps = listOf(ToolStep("todo_add", ok = true, elapsedMs = 10))

        assertEquals(steps, resolveStep(steps, "notes_add", ok = true, elapsedMs = 5))
    }

    @Test
    fun `a message is stamped with the clock the view model was given`() = runTest(dispatcher) {
        val vm = ChatViewModel(FakeChatApi(listOf(ChatEvent(ChatEvent.Type.done))), now = { 4242L })

        vm.send("chào")
        advanceUntilIdle()

        assertEquals(4242L, vm.state.value.messages.first().at)
    }
```

Match `FakeChatApi` and the `runTest`/`advanceUntilIdle` idiom to whatever the
file already uses — do not introduce a second style. Add
`org.junit.Assert.assertNull` to the imports.

- [ ] **Step 2: Run them and watch them fail**

```bash
./gradlew :app:testDebugUnitTest --tests '*ChatViewModelTest*'
```
Expected: compilation failure — `Unresolved reference: ToolStep`, `steps`, `at`.

- [ ] **Step 3: Add the model and the two pure functions**

In `ChatViewModel.kt`, above `ChatMessage`:

```kotlin
/**
 * One tool call inside a turn, as the transcript shows it.
 *
 * `ok == null` means the call is still running: the stream sends `tool_started`
 * and `tool_finished` as a pair, and everything between them is time the user is
 * watching. [elapsedMs] is the client's own measurement of that gap — the server
 * sends no timing, so nothing here claims to be a server-side duration.
 *
 * [tool] is the raw tool name (`todo_add`). The stream sends an identifier and
 * this app has no catalogue of prose names for tools, so the screen frames the
 * identifier rather than inventing a sentence for it.
 */
@Immutable
data class ToolStep(
    val tool: String,
    val ok: Boolean? = null,
    val elapsedMs: Long? = null,
)

/**
 * Resolves the oldest still-running call of [tool], leaving every other step alone.
 *
 * Matched by name and by "still running" rather than just taking the last step,
 * so a turn that interleaves two different tools cannot resolve the wrong one.
 * Pure and top-level for the same reason as [joinReplyChunk]: it is the kind of
 * rule that is easy to get subtly wrong and impossible to see going wrong.
 */
fun resolveStep(steps: List<ToolStep>, tool: String, ok: Boolean, elapsedMs: Long?): List<ToolStep> {
    val index = steps.indexOfFirst { it.tool == tool && it.ok == null }
    if (index < 0) return steps
    return steps.mapIndexed { i, step ->
        if (i == index) step.copy(ok = ok, elapsedMs = elapsedMs) else step
    }
}

/**
 * Marks every still-running step failed, for a turn that ended without resolving them.
 *
 * A stream can die between `tool_started` and `tool_finished`. Without this the
 * screen keeps a spinner turning for a call that will never report — a spinner
 * that lies is worse than an error that does not.
 */
fun failUnresolvedSteps(steps: List<ToolStep>): List<ToolStep> =
    steps.map { if (it.ok == null) it.copy(ok = false) else it }
```

Extend `ChatMessage`:

```kotlin
@Immutable
data class ChatMessage(
    val text: String,
    val fromUser: Boolean,
    val cards: List<ChatCard> = emptyList(),
    val steps: List<ToolStep> = emptyList(),
    /**
     * When this bubble was created, by the client's clock.
     *
     * Honest only because no history is loaded: every bubble in the list was
     * sent or received in this session. The day a history screen lands, this has
     * to come from the server or go away.
     */
    val at: Long = System.currentTimeMillis(),
)
```

- [ ] **Step 4: Wire the events in the ViewModel**

Signature:
```kotlin
class ChatViewModel(
    private val api: ChatApi,
    // Injected so a test can pin both the message stamp and a tool's elapsed
    // time; production always passes the real clock.
    private val now: () -> Long = System::currentTimeMillis,
) : ViewModel() {
```

Stamp the user's message in `send`: `ChatMessage(text.trim(), fromUser = true, at = now())`,
and in `ensureReplyBubble`: `ChatMessage("", fromUser = false, at = now())`.

Inside the collector, before the `else -> Unit` branch:

```kotlin
                        ChatEvent.Type.tool_started -> {
                            val tool = event.tool ?: return@collect
                            replyIndex = ensureReplyBubble(replyIndex)
                            // ponytail: one start time per tool name, so two
                            // overlapping calls to the SAME tool would collide.
                            // The agent loop calls tools one at a time
                            // (server/agent/loop.py), so today they cannot
                            // overlap; make this a per-call id if it ever runs
                            // them in parallel.
                            startedAt[tool] = now()
                            updateReply(replyIndex) { m -> m.copy(steps = m.steps + ToolStep(tool)) }
                        }
                        ChatEvent.Type.tool_finished -> {
                            val tool = event.tool ?: return@collect
                            if (replyIndex < 0) return@collect
                            val elapsed = startedAt.remove(tool)?.let { now() - it }
                            updateReply(replyIndex) { m ->
                                m.copy(steps = resolveStep(m.steps, tool, event.ok ?: false, elapsed))
                            }
                        }
```

Declare `val startedAt = mutableMapOf<String, Long>()` as a local beside
`var replyIndex = -1` — it belongs to the turn, not to the ViewModel.

In `finally`, close out anything left running:

```kotlin
            } finally {
                val unresolvedIn = replyIndex
                _state.update { current ->
                    current.copy(
                        streaming = false,
                        messages = if (unresolvedIn < 0) {
                            current.messages
                        } else {
                            current.messages.mapIndexed { i, m ->
                                if (i == unresolvedIn) m.copy(steps = failUnresolvedSteps(m.steps)) else m
                            }
                        },
                    )
                }
            }
```

Update the `else -> Unit` comment: it no longer covers the tool events, only
event types a future backend adds that this build does not know.

- [ ] **Step 5: Run the tests to verify they pass**

```bash
./gradlew :app:testDebugUnitTest --tests '*ChatViewModelTest*'
```
Expected: PASS — the six new tests and every pre-existing one.

- [ ] **Step 6: Review, gate, commit**

```bash
./gradlew ktlintFormat
./gradlew :app:assembleDebug :app:testDebugUnitTest
git add -A
git commit -m "feat(chat): surface the tool calls the stream was already sending

tool_started/tool_finished were dropped on the floor; they now become trace
steps on the reply, timed by the client's clock, and a turn that dies
mid-call marks its steps failed instead of spinning forever."
```

---

### Task 7: The Chat screen

**Files:**
- Modify: `app/src/main/kotlin/com/superin/app/ui/ChatScreen.kt`
- Modify: `app/src/main/kotlin/com/superin/app/MainActivity.kt` (one new argument)
- Modify: `app/src/main/kotlin/com/superin/app/ui/ChatMarkdown.kt` (previews only)
- Modify: `app/src/main/res/values/strings.xml`, `values-vi/strings.xml`

**Interfaces:**
- Consumes: `ToolStep`, `ChatMessage.steps`, `ChatMessage.at` (Task 6); `Spacing`;
  `superin_ic_{auto_awesome,send,open_in_new,check_circle,progress_activity,error}`
- Produces:
  - `ChatScreen(vm, entitledAppIds, bundledAppIds, apps: List<StoreAppOut>, onOpen)`
    — `apps` is **new**. The design's result card shows the mini-app's name and
    icon, and neither is on `ChatCard` (it carries `appId`, `title`, `subtitle`)
    nor derivable from `entitledAppIds`, which is a set of ids. The shell already
    holds the catalogue, so it passes it: `(storeState as? StoreUiState.Data)?.apps
    ?: emptyList()`. `entitledAppIds` stays as it is — it answers a different
    question (entitlement, with null meaning "not known yet") and `routeForCard`
    depends on that distinction.
  - `internal fun ChatBubble(message, entitledAppIds, bundledAppIds, apps, onOpen)`
    — the same new parameter, because `ChatMarkdown.kt`'s previews render it.
    Those previews pass `emptyList()`.
  - `MarkdownBubbleText` and the rest of `ChatMarkdown.kt` are untouched.

- [ ] **Step 1: Add the strings**

`values/strings.xml`:
```xml
    <string name="chat_title">SUPERIN Assistant</string>
    <string name="chat_status_ready">Ready to help</string>
    <string name="chat_date_divider">Today, %1$s</string>
    <string name="chat_tool_running">Calling %1$s…</string>
    <string name="chat_tool_done">Done</string>
    <string name="chat_tool_failed">Failed</string>
    <string name="chat_card_open">Open in %1$s</string>
    <string name="cd_send">Send message</string>
```
`values-vi/strings.xml`:
```xml
    <string name="chat_title">SUPERIN Trợ lý</string>
    <string name="chat_status_ready">Sẵn sàng trợ giúp</string>
    <string name="chat_date_divider">Hôm nay, %1$s</string>
    <string name="chat_tool_running">Đang gọi %1$s…</string>
    <string name="chat_tool_done">Xong</string>
    <string name="chat_tool_failed">Lỗi</string>
    <string name="chat_card_open">Mở trong %1$s</string>
    <string name="cd_send">Gửi tin nhắn</string>
```
`chat_thinking`, `chat_action_send`, `chat_input_placeholder`,
`chat_quota_exhausted` and the four `chat_error_*` keep their current text.
Change `chat_input_placeholder` in `values-vi` to `Nhắn tin cho SUPERIN...` to
match the mockup.

- [ ] **Step 2: Rewrite the screen (kta-compose-developer)**

> Rewrite `app/src/main/kotlin/com/superin/app/ui/ChatScreen.kt`. Keep
> **unchanged**: the signature; the `visible` filter and the comment explaining
> why an empty bubble is dropped; the `LaunchedEffect` that scrolls to the last
> visible item; `enabled = !state.streaming` on the input and the R-T9a comment;
> the inline quota and error rows above the composer; `SelectionContainer` and
> the call into `MarkdownBubbleText`.
>
> **Top bar.** A `TopAppBar` whose `title` slot is a `Row`: a 36dp circle in
> `primary` centring `superin_ic_auto_awesome` tinted `onPrimary`; then a
> `Column` with `R.string.chat_title` as `titleMedium` and, beneath it, a `Row`
> of an 8dp `tertiary` dot and `R.string.chat_status_ready` as `labelSmall` in
> `onSurfaceVariant`. No actions.
>
> **Date divider.** Above the first item, a centred pill:
> `surfaceContainerHigh`, `PillShape`, `labelSmall` in
> `onSurfaceVariant`, text
> `stringResource(R.string.chat_date_divider, timeOf(visible.first().at))`.
>
> **`timeOf`.** A private helper formatting a `Long` with
> `android.text.format.DateFormat.getTimeFormat(LocalContext.current)` so it
> follows the device's 12/24-hour setting. Remember it per composition.
>
> **User bubble.** `primaryContainer` / `onPrimaryContainer`,
> `RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp)`, padding `Spacing.base`, still
> literal text (never Markdown). Under it, right-aligned, the message's time as
> `labelSmall` in `onSurfaceVariant`.
>
> **Assistant block**, left-aligned, in this order:
> 1. Badge row: a 24dp `primary` circle with `superin_ic_auto_awesome`, then
>    `R.string.chat_title` as `labelMedium` in `primary`.
> 2. Trace card, when `message.steps` is not empty: a `Card` in
>    `surfaceContainerLow`, `shapes.medium`, padding `Spacing.md`, one row per
>    step, `Spacing.sm` apart:
>    - `ok == null` → `superin_ic_progress_activity` tinted `primary` rotating
>      via `rememberInfiniteTransition`, then
>      `stringResource(R.string.chat_tool_running, step.tool)` as `bodySmall`.
>    - `ok == true` → the row gets `tertiaryContainer` at `alpha = 0.2f` and
>      `shapes.small`; `superin_ic_check_circle` tinted `tertiary`; the tool name
>      as `bodySmall`; the elapsed time, when present, as `labelSmall` in
>      `onSurfaceVariant` at the end; and a trailing pill in `tertiaryContainer`
>      / `onTertiaryContainer` reading `R.string.chat_tool_done`.
>    - `ok == false` → the same row in `errorContainer` / `onErrorContainer` with
>      `superin_ic_error`, reading `R.string.chat_tool_failed`.
> 3. Reply bubble: `surfaceContainerLow` / `onSurface`,
>    `RoundedCornerShape(4.dp, 16.dp, 16.dp, 16.dp)`, padding `Spacing.base`,
>    `MarkdownBubbleText` inside `SelectionContainer` exactly as now.
> 4. Cards (below), then the message's time as `labelSmall` in
>    `onSurfaceVariant`.
>
> **`ChatCardItem`.** `Card` in `surfaceContainer`, `shapes.medium`, padding
> `Spacing.base`. Look the app up once:
> `val app = apps.firstOrNull { it.id == card.appId }`.
> A `Row`: when `app != null`, a 48dp `shapes.large` `primaryContainer` tile
> holding `Text(app.icon)`; when it is null, no tile — do not invent a glyph.
> Then a `Column`: `app?.name?.uppercase()` as `labelSmall` in `primary`, the
> whole line omitted when the app is unknown; `card.title` as `titleMedium`;
> `card.subtitle` as `bodySmall` in `onSurfaceVariant`. When `route != null`, an
> end-aligned pill button in `primaryFixed` / `onPrimaryFixed` with
> `superin_ic_open_in_new`, reading
> `stringResource(R.string.chat_card_open, app?.name.orEmpty())` when the app is
> known and `R.string.action_open` when it is not; when `route` is null, no
> button and the card is not clickable — the rule `routeForCard` already
> enforces, now made visible.
>
> **Composer.** A `Row` filling the width with `Spacing.screenMargin` padding: a
> `Surface` in `surfaceContainerHigh` with `shapes.extraLarge` and
> `heightIn(min = 56.dp)` holding a `TextField` whose colours are all
> `Color.Transparent` for the container and indicator; and a 44dp
> `FilledIconButton` in `primary` with `superin_ic_send`,
> `contentDescription = stringResource(R.string.cd_send)`, enabled on
> `!state.streaming && draft.isNotBlank()`.
>
> **`TypingIndicator`.** Keep it, restyled to the assistant bubble's container
> and shape.
>
> Do not add suggestion chips, a quota meter, a thumbs-up or a copy button — none
> of them has data or an endpoint (spec §9).

- [ ] **Step 3: Pass the catalogue from the shell**

In `MainActivity.kt`, the Chat destination needs the loaded catalogue. Task 2
already added `val storeState by storeViewModel.state.collectAsStateWithLifecycle()`
to `Shell` for the plugin route's title — **reuse it, do not add a second
collector**. (`entitledAppIds` is a different flow and stays as it is: it answers
an entitlement question in which null means "not known yet", and `routeForCard`
depends on that distinction.) Pass the catalogue down:

```kotlin
                composable("chat") {
                    ChatScreen(
                        viewModel { ChatViewModel(graph.chatApi) },
                        entitledAppIds = entitledAppIds,
                        bundledAppIds = entries.map { it.appId }.toSet(),
                        apps = (storeState as? StoreUiState.Data)?.apps.orEmpty(),
                    ) { route -> navController.navigate(route) }
                }
```

`storeState` is also what Task 2's plugin top bar feeds to `appTitleForRoute`, so
one collector serves both.

- [ ] **Step 4: Extend the previews**

`ChatMarkdown.kt`'s previews build `ChatMessage`s and render `ChatBubble`, so
`BubblePreview` gains the `apps` argument too — pass `emptyList()`, which
exercises the "app unknown" path of the card and is the honest thing for a
preview with no catalogue. Add one preview covering the new block — a message carrying one running step, one
succeeded step with an elapsed time and one failed step — so the trace card has a
visual check in both themes:

```kotlin
@Preview(name = "Tool trace", showBackground = true, widthDp = 360)
@Preview(name = "Tool trace, dark", showBackground = true, widthDp = 360, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun ToolTracePreview() = BubblePreview(
    ChatMessage(
        text = "Mình đã thêm **Mua sữa** vào danh sách.",
        fromUser = false,
        steps = listOf(
            ToolStep("todo_add", ok = true, elapsedMs = 120),
            ToolStep("todo_list", ok = false, elapsedMs = 40),
            ToolStep("todo_sync"),
        ),
    ),
)
```

- [ ] **Step 5: Run the tests and the gates**

```bash
./gradlew ktlintFormat
uv run python tools/lint/check_composable_strings.py
./gradlew :app:assembleDebug :app:testDebugUnitTest
```
Expected: green, including every existing `ChatViewModelTest` and
`ChatCardRoutingTest`.

- [ ] **Step 6: Review and commit**

```bash
git add -A
git commit -m "feat(ui): the Chat screen on the new design

Assistant identity in the top bar, asymmetric bubbles, the tool trace the
stream was already sending, deep-link cards that show whether they route,
and a pill composer."
```

---

### Task 8: The Todo mini-app screen

**Files:**
- Modify: `apps/todo/ui/src/main/kotlin/TodoScreen.kt`
- Modify: `apps/todo/ui/src/main/res/values/strings.xml`, `values-vi/strings.xml`
- Test: `apps/todo/ui/src/test/kotlin/TodoFilterTest.kt`

**Interfaces:**
- Consumes: `Spacing`, `SuperinTheme` (both from `:platform-sdk`, already on the
  plugin's classpath), `superin_ic_{send,delete}`
- Produces: `fun visibleTasks(tasks: List<TodoTaskOut>, filter: TodoFilter): List<TodoTaskOut>`
  and `enum class TodoFilter { ALL, OPEN, DONE }`, both in `TodoScreen.kt`

- [ ] **Step 1: Add the strings**

`apps/todo/ui/src/main/res/values/strings.xml` — add:
```xml
    <string name="todo_progress">%1$d / %2$d done</string>
    <string name="todo_progress_cd">%1$d of %2$d tasks done</string>
    <string name="todo_filter_all">All (%1$d)</string>
    <string name="todo_filter_open">To do (%1$d)</string>
    <string name="todo_filter_done">Done (%1$d)</string>
    <string name="todo_empty">Nothing here yet</string>
    <string name="todo_cd_delete">Delete %1$s</string>
    <string name="todo_cd_add">Add task</string>
```
`values-vi/strings.xml`:
```xml
    <string name="todo_progress">Đã xong %1$d / %2$d việc</string>
    <string name="todo_progress_cd">Đã xong %1$d trên %2$d việc</string>
    <string name="todo_filter_all">Tất cả (%1$d)</string>
    <string name="todo_filter_open">Cần làm (%1$d)</string>
    <string name="todo_filter_done">Đã xong (%1$d)</string>
    <string name="todo_empty">Chưa có việc nào</string>
    <string name="todo_cd_delete">Xoá %1$s</string>
    <string name="todo_cd_add">Thêm việc</string>
</resources>
```
`todo_title` is now unused — the shell titles the route from the catalogue
(Task 2) — so remove it from both files along with `todo_action_delete`, whose
`TextButton` becomes an icon.

- [ ] **Step 2: Write the failing test**

Create `apps/todo/ui/src/test/kotlin/TodoFilterTest.kt`:

```kotlin
package com.superin.apps.todo

import com.superin.apps.todo.generated.TodoTaskOut
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The chips partition the loaded list — every task shows under exactly one of
 * "to do" and "done", and both counts add up to "all". A filter that quietly
 * drops a task looks identical to a short list.
 */
class TodoFilterTest {

    // createdAt is required: the generated DTO is id/title/done/created_at.
    private fun task(id: String, title: String, done: Boolean) =
        TodoTaskOut(id = id, title = title, done = done, createdAt = "2026-09-06T09:00:00Z")

    private val tasks = listOf(
        task("1", "Mua sữa", done = false),
        task("2", "Gửi báo cáo", done = true),
        task("3", "Tập thể dục", done = false),
    )

    @Test
    fun `all keeps every task in order`() {
        assertEquals(listOf("1", "2", "3"), visibleTasks(tasks, TodoFilter.ALL).map { it.id })
    }

    @Test
    fun `open keeps only the unfinished ones`() {
        assertEquals(listOf("1", "3"), visibleTasks(tasks, TodoFilter.OPEN).map { it.id })
    }

    @Test
    fun `done keeps only the finished ones`() {
        assertEquals(listOf("2"), visibleTasks(tasks, TodoFilter.DONE).map { it.id })
    }

    @Test
    fun `the two halves partition the whole`() {
        val open = visibleTasks(tasks, TodoFilter.OPEN)
        val done = visibleTasks(tasks, TodoFilter.DONE)

        assertEquals(tasks.size, open.size + done.size)
        assertEquals(emptyList<TodoTaskOut>(), open.filter { it in done })
    }

    @Test
    fun `an empty list filters to empty rather than throwing`() {
        assertEquals(emptyList<TodoTaskOut>(), visibleTasks(emptyList(), TodoFilter.DONE))
    }
}
```

`TodoTaskOut` is `id`, `title`, `done`, `createdAt`, all required — it is
generated from the backend schema and must not be edited.

Note what `createdAt` does *not* give the screen: it says when a task was made,
not when it is due. The design's "Tổng quan hôm nay" and its `18:00 hôm nay`
deadline are about a due date, and there is no due-date field — so the progress
card counts the loaded tasks and drops the "hôm nay" framing, exactly as spec §9
concludes. Filtering on `createdAt` would answer a question nobody asked.

- [ ] **Step 3: Run it and watch it fail**

```bash
./gradlew :apps-todo-ui:testDebugUnitTest --tests '*TodoFilterTest*'
```
Expected: compilation failure — `Unresolved reference: visibleTasks`.

- [ ] **Step 4: Add the filter**

In `TodoScreen.kt`, above the composable:

```kotlin
enum class TodoFilter { ALL, OPEN, DONE }

/**
 * The tasks a chip shows.
 *
 * Client-side over what is already loaded, not a server query: the list endpoint
 * takes no `done` filter, and paging one in would mean the counts on the chips
 * described a different set from the list under them.
 */
fun visibleTasks(tasks: List<TodoTaskOut>, filter: TodoFilter): List<TodoTaskOut> = when (filter) {
    TodoFilter.ALL -> tasks
    TodoFilter.OPEN -> tasks.filter { !it.done }
    TodoFilter.DONE -> tasks.filter { it.done }
}
```

- [ ] **Step 5: Run the test to verify it passes**

```bash
./gradlew :apps-todo-ui:testDebugUnitTest --tests '*TodoFilterTest*'
```
Expected: PASS.

- [ ] **Step 6: Rewrite the screen (kta-compose-developer)**

> Rewrite `apps/todo/ui/src/main/kotlin/TodoScreen.kt`. Keep **unchanged**: the
> `LaunchedEffect(Unit) { vm.refresh() }`; the three `collectAsStateWithLifecycle`
> reads; the `vm.add(input.trim()) { input = "" }` call and the comment saying
> why the draft clears only on success; the error row; `loadMore` behind
> `hasMore`.
>
> Drop the screen's own title `Text` — the shell now titles this route.
>
> Layout, in a `Column` with `Spacing.screenMargin` horizontal padding:
> - **Progress card**, hidden when the list is empty: `Card` in
>   `surfaceContainerLow`, `shapes.large`, padding `Spacing.lg`. A `Row`: a
>   `Column` with `stringResource(R.string.todo_progress, doneCount, tasks.size)`
>   as `headlineMedium`; and a 56dp determinate
>   `CircularProgressIndicator(progress = { doneCount / tasks.size.toFloat() })`.
>   Beneath, a full-width determinate `LinearProgressIndicator` with the same
>   fraction. Put
>   `Modifier.semantics { contentDescription = context.getString(R.string.todo_progress_cd, doneCount, tasks.size) }`
>   on the card and `clearAndSetSemantics {}` on the two indicators, so TalkBack
>   says the numbers once.
> - **Chips**: a `Row` of three `FilterChip`s, `Spacing.sm` apart, over
>   `var filter by remember { mutableStateOf(TodoFilter.ALL) }`. Labels
>   `todo_filter_all` with `tasks.size`, `todo_filter_open` with the undone
>   count, `todo_filter_done` with the done count. Each gets
>   `Modifier.minimumInteractiveComponentSize()`.
> - **List**: a `LazyColumn` over `visibleTasks(tasks, filter)`, keyed by
>   `it.id`, items `Spacing.sm` apart. Each is a `Card` in `surfaceContainerLow`,
>   `shapes.large`, padding `Spacing.base`, whose `Row` is
>   `Modifier.toggleable(value = task.done, role = Role.Checkbox, onValueChange = { vm.toggle(task) })`
>   — the whole row toggles, so the target is the card and not a 24dp box. Inside:
>   a `Checkbox(checked = task.done, onCheckedChange = null)`; the title as
>   `titleSmall`, struck through
>   (`textDecoration = TextDecoration.LineThrough`) and in `onSurfaceVariant`
>   when done; an `IconButton` with `superin_ic_delete` calling `vm.remove(task)`
>   and `contentDescription = stringResource(R.string.todo_cd_delete, task.title)`.
> - When `tasks` is empty, `R.string.todo_empty` centred as `bodyLarge` in
>   `onSurfaceVariant`, instead of the card, chips and list.
> - **Composer**, pinned at the bottom, deliberately the same shape as the chat
>   composer: a `Surface` in `surfaceContainerHigh` with `shapes.extraLarge`,
>   `heightIn(min = 56.dp)`, holding the existing `TextField` with
>   `todo_input_placeholder` and transparent container/indicator colours, plus a
>   44dp `FilledIconButton` in `primary` with `superin_ic_send` and
>   `contentDescription = stringResource(R.string.todo_cd_add)`, enabled on
>   `input.isNotBlank()`.
> - `loadMore` stays a `TextButton` at the end of the list.
>
> Add a `@Preview` wrapping the screen's list section in `SuperinTheme` — the
> plugin module now has `compose-ui-tooling-preview` (Task 1).

- [ ] **Step 7: Run the gates**

```bash
./gradlew ktlintFormat
uv run python tools/lint/check_isolation.py
uv run python tools/lint/check_composable_strings.py
./gradlew :app:assembleDebug :apps-todo-ui:testDebugUnitTest
```
Expected: green. `check_isolation.py` matters here: the plugin must still reach
nothing but `:platform-sdk`.

- [ ] **Step 8: Review and commit**

```bash
git add -A
git commit -m "feat(todo): the mini-app on the new design

Progress card over the loaded tasks, All/To-do/Done chips, task cards whose
whole row toggles, and the same pill composer the chat screen uses."
```

---

### Task 9: Whole-app pass

The screens were built one at a time; insets, scroll behaviour and the tab bar
only interact once they are all in place.

**Files:**
- Modify: any of the above, as the checks below turn up

- [ ] **Step 1: Run every gate, together**

```bash
./gradlew ktlintFormat
uv run pytest -v
uv run python tools/lint/check_isolation.py
uv run python tools/lint/check_composable_strings.py
./gradlew :app:assembleDebug :app:testDebugUnitTest :platform-sdk:testDebugUnitTest :apps-todo-ui:testDebugUnitTest
```
Expected: all green. `pytest` is unaffected by this work and is the check that it
stayed that way.

- [ ] **Step 2: Check for dead resources**

```bash
grep -rn "tab_settings\|todo_action_delete\|todo_title" --include=*.kt --include=*.xml app apps platform
```
Expected: no hits outside a `values*/strings.xml`. Delete any string that survives
there — AGP lint flags an unused resource, and a stale Vietnamese string is worse
than none.

- [ ] **Step 3: Look at it on a device**

```bash
./gradlew :app:installDebug
```
Walk all four tabs plus the Todo route, in light and in dark, and check the five
things a unit test cannot see:
1. Nothing is hidden behind the status bar or the gesture handle on any screen
   (edge-to-edge with `contentWindowInsets = WindowInsets(0)` is the piece most
   likely to be wrong).
2. Vietnamese diacritics are not clipped at the top of any line — switch the
   language in Hồ sơ and re-check the chat and the task titles.
3. The bottom bar's selected pill and label match the mockups.
4. Dark mode: the assistant bubble, the trace card and the chips are all legible,
   and nothing renders as an M3 baseline purple (that would mean a role was
   missed in `Color.kt`).
5. The system font-size setting scales the text without breaking a layout.

- [ ] **Step 4: Commit anything the pass turned up**

```bash
git add -A
git commit -m "fix(ui): whole-app pass over insets, dark mode and dead strings"
```

---

## Self-Review

**Spec coverage.** §1 → Task 1 (files, icons, imports, convention plugin). §2 →
Task 1 (all four token files, contrast test). §3 → Task 2. §4 → Tasks 6 and 7
(§4.1 top bar, §4.2 bubbles and timestamps, §4.3 trace, §4.4 card, §4.5
composer). §5 → Task 4. §6 → Task 5. §7 → Task 3. §8 → Task 8. §9 → carried as
explicit "do not add" instructions in the Task 4, 5, 7 and 8 briefs. §10 →
touch targets and content descriptions specified in every screen brief;
`toggleable` in Task 8; progress semantics in Task 8; error-above-content
preserved in Tasks 4 and 7. §11 → gates in every task, plus Task 9.

**Deviation from the spec, flagged rather than hidden.** Spec §2.2 says dark
roles the prose names are copied verbatim. Task 1 does not copy
`primary #536DFE`: measured, it is 4.41:1 as text on the dark surface and cannot
reach 4.5:1 against any `onPrimary`, so copying it would break the AA the same
document claims and §2.2's own closing rule. The replacement is this palette's
existing `#BBC3FF`. If that trade is unwanted, the alternative is to keep
`#536DFE` and drop the dark half of `ColorSchemeContrastTest` — which is a
decision to ship a dark theme that fails AA, and should be taken deliberately.

**Type consistency.** `ToolStep(tool, ok, elapsedMs)`, `resolveStep`,
`failUnresolvedSteps`, `ChatMessage.steps`, `ChatMessage.at`, `ChatViewModel(api,
now)` are defined in Task 6 and used with the same names in Task 7.
`visibleTasks` / `TodoFilter` are defined and used inside Task 8.
`appTitleForRoute` is defined in Task 2 and used by Task 2's own shell brief.
`Spacing`'s members are fixed in Task 1 and only those names appear later.
`StoreScreen` grows its `onOpenApp` parameter in Task 4, and Task 4 also updates
the shell call site; `AppsScreen` grows `onBrowseStore` in Task 5, likewise;
`ChatScreen` and `ChatBubble` grow `apps` in Task 7, which updates both the shell
and `ChatMarkdown.kt`'s previews in the same task. Each of the three tasks that
changes a signature also changes every caller, so no task leaves the tree
uncompilable.
