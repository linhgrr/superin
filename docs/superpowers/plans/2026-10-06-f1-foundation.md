# F1 Foundation (SDK) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Land the flat-frosted design system in `:platform-sdk`: the Inter type scale,
the remapped colour scheme plus `SuperinColors`, 8 per-app hues, shapes, new icons, the
chrome kit, and restyled SDK components. Every plugin keeps building, and the app shows the
new font and colours on the old layout.

**Architecture:** Material 3 stays the base. The theme remaps every `ColorScheme` role so
that stock components render on the new palette. Roles M3 lacks live in an immutable
`SuperinColors`, provided through a `staticCompositionLocalOf` and read as
`SuperinTheme.colors`. The chrome kit is a small set of composables in one new file,
`ui/FloatingChrome.kt`. Shared components are restyled in place.

**Tech Stack:** Kotlin 2.4.10, Compose BOM 2026.08.00 (material3 1.4.0), AGP 9.4.0,
Robolectric 4.16.1, JUnit4, and optionally Roborazzi.

**Spec:** `docs/superpowers/specs/2026-10-06-flat-frosted-design.md`. Read §1, §2 and §5
before any task. The numbers in this plan are copied from the spec, and the spec wins if
the two disagree.

## Global Constraints

- Versions fixed: Kotlin 2.4.10, AGP 9.4.0, Gradle 9.7.1, `minSdk 26`, `compileSdk/targetSdk 37`, `jvmTarget 17` on JDK 21. Never bump incidentally.
- Dependency versions only in `gradle/libs.versions.toml`.
- Screens take tokens only from `:platform-sdk` `ui.theme`. No raw `Color(0x…)` outside `ui/theme/`. No bare `dp` literal for a gap: use `Spacing`. Component sizes such as 44 dp or 48 dp are allowed as named private constants.
- Every user-visible string is a resource in both `values/` (English) and `values-vi/` (Vietnamese). SDK strings are prefixed `superin_`. No literal in `Text(`.
- Kotlin goes through the `kta-*` skills: `kta-compose-developer` for `@Composable`, `kta-unit-test` for tests.
- Run `./gradlew ktlintFormat` (through the lock script) before every commit.
- Use conventional commits and end every message with the attribution line from your own session instructions.
- Stage explicit paths only. Check `git diff --cached --stat` before committing. Other agents may share this machine.
- **Gradle runs only as `cd /c/dev/superin-flat && bash /c/dev/gradle-locked.sh <args>`**. Every `/c/dev/gradle-locked.sh …` in this plan means exactly that. The script serializes builds across checkouts and sets JDK 21. Never run two Gradle builds at once.
- Never SF Pro or SF Symbols. Never a blur library or `RenderEffect`.
- Worktree: `C:\dev\superin-flat`, branch `feat/flat-frosted`.

## Deviations from the spec, recorded

- **Chat cards read the plugin's shared constant, not `entry.accent`.** Each chat card reads its plugin's `X_ACCENT` constant, the same one its `AppEntry.accent` returns. The spec says `entry.accent`. The two are equivalent, and this way a card does not need the entry instance.
- **`SettingsRow` lands in F2.** Its restyle (horizontal padding and a trailing value for inset groups) arrives in F2 with the first inset-group screen. F1 does not touch it.
- **Light `outline` is `#8E8E93` (iOS systemGray), not `#949498`.** It measures 3.26:1 on card, which leaves margin over the 3:1 floor. The spec has been updated to match.

## File map

| File | Responsibility | Task |
|---|---|---|
| `gradle/libs.versions.toml`, `platform/android/sdk/build.gradle.kts` | Roborazzi deps (only if the spike passes) | 1 |
| `tools/assets/fetch_design_assets.py` | Inter font, new icons | 2, 5 |
| `platform/android/sdk/src/main/res/font/superin_inter_variable.ttf` (new), `…/assets/licenses/Inter-OFL.txt` (new) | the font | 2 |
| `…/sdk/ui/theme/Type.kt` | Inter type scale | 2 |
| `…/sdk/ui/theme/Color.kt` | both `ColorScheme`s, `SuperinColors`, the hues | 3 |
| `…/sdk/ui/theme/Theme.kt` | provides `LocalSuperinColors`; `object SuperinTheme` accessor | 3 |
| `…/sdk/ui/theme/Shape.kt` | new shapes, `AppIconShape` | 5 |
| `…/sdk/AppEntry.kt`, `…/sdk/ui/AppIdentity.kt` | 8-hue `AppAccent`, `colors()`, `AppTile` | 4, 8 |
| `apps/*/ui/src/main/kotlin/*AppEntry.kt`, `*ChatCard.kt`, `apps/journal/ui/…/Mood.kt` | hue per plugin, declared once | 4 |
| `tools/new_app.py` | stamps a hue | 4 |
| `…/sdk/ui/FloatingChrome.kt` (new) | the chrome kit | 6, 7 |
| `…/sdk/ui/Components.kt`, `ActionCard.kt`, `MonthSwitcher.kt`, `ScreenContent.kt`, `EditorSheet.kt` | restyles | 7, 8 |
| tests under `platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/…` | one test file per unit | each |

Paths shortened as `…/sdk/` mean `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/`.

---

### Task 1: Roborazzi spike (time-boxed to half a day)

**Files:**
- Modify: `gradle/libs.versions.toml`, `platform/android/sdk/build.gradle.kts`
- Create: `platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/PreviewScreenshotTest.kt`

**Interfaces:**
- Produces: the Gradle task `:platform-sdk:recordRoborazziDebug`, which writes PNGs to
  `platform/android/sdk/build/outputs/roborazzi/`. Later tasks only run it; nothing
  depends on it compiling.

**The exit criterion is from the spec.** `recordRoborazziDebug` on `:platform-sdk` must
succeed with `org.gradle.configuration-cache=true` (already on) and `@GraphicsMode(NATIVE)`,
and must produce a correct PNG of an SDK preview. If it does not within the time box,
**revert every change in this task**, record "Roborazzi dropped: <reason>" in the phase
report, and continue with Task 2.

- [ ] **Step 1: Find current versions.** Look up the latest `io.github.takahirom.roborazzi`
  release at https://github.com/takahirom/roborazzi/releases. Look up
  `io.github.sergio-sastre.ComposablePreviewScanner:android` at
  https://github.com/sergio-sastre/ComposablePreviewScanner/releases. Pick versions that
  list Gradle 9 support.

- [ ] **Step 2: Add the catalogue entries.** In `gradle/libs.versions.toml`, using the
  versions found in Step 1:

```toml
# [versions]
roborazzi = "<latest from step 1>"
composablePreviewScanner = "<latest from step 1>"
# [libraries]
roborazzi = { module = "io.github.takahirom.roborazzi:roborazzi", version.ref = "roborazzi" }
roborazzi-compose = { module = "io.github.takahirom.roborazzi:roborazzi-compose", version.ref = "roborazzi" }
roborazzi-previewscanner = { module = "io.github.takahirom.roborazzi:roborazzi-compose-preview-scanner-support", version.ref = "roborazzi" }
composable-preview-scanner = { module = "io.github.sergio-sastre.ComposablePreviewScanner:android", version.ref = "composablePreviewScanner" }
# [plugins]
roborazzi = { id = "io.github.takahirom.roborazzi", version.ref = "roborazzi" }
```

- [ ] **Step 3: Apply to `:platform-sdk` only.** In `platform/android/sdk/build.gradle.kts`,
  add `alias(libs.plugins.roborazzi)` to `plugins {}` after the compose plugin. Add these
  dependencies:

```kotlin
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.previewscanner)
    testImplementation(libs.composable.preview.scanner)
```

  **Prefer Roborazzi's generated preview tests.** They apply each preview's `uiMode` and
  device qualifiers, so a dark preview renders dark. Add this to the same build file:

```kotlin
roborazzi {
    generateComposePreviewRobolectricTests {
        enable = true
        packages = listOf("com.superin.platform.sdk")
        includePrivatePreviews = true
    }
}
```

  `src/test/resources/robolectric.properties` already pins `sdk=36`, and the generated
  tests inherit it. If the Gradle 9 input race appears ("Cannot access input property
  'roborazziImageInput'"), set the experimental `separateOutputDirs` option that the
  release notes name. **Use the hand-written test in Step 4 only if the generator is
  unavailable or broken on AGP 9.4.**

- [ ] **Step 4 (fallback only): Write the preview test by hand.**

```kotlin
package com.superin.platform.sdk.ui

import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import sergio.sastre.composable.preview.scanner.android.AndroidComposablePreviewScanner
import sergio.sastre.composable.preview.scanner.android.AndroidPreviewInfo
import sergio.sastre.composable.preview.scanner.core.preview.ComposablePreview

/** Every SDK @Preview as a PNG: a review artefact through F1-F5, a regression gate after F5 (spec §5). */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class, qualifiers = "w360dp-h800dp-xxhdpi")
class PreviewScreenshotTest(private val preview: ComposablePreview<AndroidPreviewInfo>) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun previews(): List<ComposablePreview<AndroidPreviewInfo>> =
            AndroidComposablePreviewScanner()
                .scanPackageTrees("com.superin.platform.sdk")
                .includePrivatePreviews()
                .getPreviews()
    }

    @Test
    fun snapshot() {
        captureRoboImage("build/outputs/roborazzi/${preview.methodName}.png") { preview() }
    }
}
```

- [ ] **Step 5: Run the record task.**

  Run: `/c/dev/gradle-locked.sh :platform-sdk:recordRoborazziDebug`

  Expected: BUILD SUCCESSFUL, and PNGs such as `ComponentsLight.png` and
  `SuperinSkeletonPreviewDark.png` under `platform/android/sdk/build/outputs/roborazzi/`.
  Open one with the Read tool and confirm it shows the composable, not a blank image.

- [ ] **Step 6: Run the normal unit tests**, so the new test does not break the gate.

  Run: `/c/dev/gradle-locked.sh :platform-sdk:testDebugUnitTest`

  Expected: BUILD SUCCESSFUL. Plain `test` runs only compare, and with no goldens present
  they must pass. If `testDebugUnitTest` fails because no golden exists, add
  `roborazzi.test.verify=false` and `roborazzi.test.compare=false` to
  `gradle.properties`. Those are Roborazzi's documented defaults, so record-only stays the
  mode until F5.

- [ ] **Step 7: Commit, or revert.**

```bash
git add gradle/libs.versions.toml platform/android/sdk/build.gradle.kts platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/PreviewScreenshotTest.kt gradle.properties
git commit -m "test(sdk): Roborazzi records every SDK preview (record-only until F5)"
```

  On failure, run `git checkout -- gradle/libs.versions.toml platform/android/sdk/build.gradle.kts gradle.properties`,
  delete the test file, and report the failure.

---

### Task 2: Inter replaces Be Vietnam Pro

**Files:**
- Modify: `tools/assets/fetch_design_assets.py` (`FONT_URL`, `LICENSE_URL`, `WEIGHTS`, `fetch_fonts`, module docstring)
- Create: `platform/android/sdk/src/main/res/font/superin_inter_variable.ttf`, `platform/android/sdk/src/main/assets/licenses/Inter-OFL.txt`
- Delete: `platform/android/sdk/src/main/res/font/superin_bevietnampro_{regular,medium,semibold}.ttf`, `platform/android/sdk/src/main/assets/licenses/BeVietnamPro-OFL.txt`
- Modify: `…/sdk/ui/theme/Type.kt`
- Test: `platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/theme/TypographyTest.kt`

**Interfaces:**
- Produces: `internal val SuperinTypography: Typography`. The name is unchanged, and so is
  the consumer, `Theme.kt`.

- [ ] **Step 1: Write the failing test.**

```kotlin
package com.superin.platform.sdk.ui.theme

import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/** The iOS Dynamic Type scale of spec §1 Type, slot by slot where the screens lean on it. */
class TypographyTest {
    private val t = SuperinTypography

    @Test fun `large title is 34 on 41 bold, tight tracking`() {
        assertEquals(34.sp, t.displaySmall.fontSize)
        assertEquals(41.sp, t.displaySmall.lineHeight)
        assertEquals(FontWeight.Bold, t.displaySmall.fontWeight)
        assertEquals((-0.035).em, t.displaySmall.letterSpacing)
    }

    @Test fun `body and headline are 17 on 22`() {
        assertEquals(17.sp, t.bodyLarge.fontSize)
        assertEquals(22.sp, t.bodyLarge.lineHeight)
        assertEquals(FontWeight.Normal, t.bodyLarge.fontWeight)
        assertEquals(17.sp, t.titleMedium.fontSize)
        assertEquals(FontWeight.SemiBold, t.titleMedium.fontWeight)
    }

    @Test fun `section title, card title, footnote, tab label`() {
        assertEquals(22.sp, t.headlineMedium.fontSize)
        assertEquals(20.sp, t.titleLarge.fontSize)
        assertEquals(13.sp, t.bodySmall.fontSize)
        assertEquals(11.sp, t.labelSmall.fontSize)
        assertEquals(0f.em, t.labelSmall.letterSpacing)
    }

    @Test fun `every slot is Inter with room for diacritics`() {
        listOf(
            t.displayLarge, t.displayMedium, t.displaySmall, t.headlineLarge, t.headlineMedium,
            t.headlineSmall, t.titleLarge, t.titleMedium, t.titleSmall, t.bodyLarge, t.bodyMedium,
            t.bodySmall, t.labelLarge, t.labelMedium, t.labelSmall,
        ).forEach {
            assertNotNull(it.fontFamily)
            assertEquals(Diacritics, it.lineHeightStyle)
        }
    }
}
```

  `Diacritics` becomes `internal` in Step 4 so the test can read it.

- [ ] **Step 2: Run it and watch it fail.**

  Run: `/c/dev/gradle-locked.sh :platform-sdk:testDebugUnitTest --tests "*TypographyTest*"`

  Expected: FAIL. `displaySmall` is 36, and `Diacritics` is private, which is a compile
  error.

- [ ] **Step 3: Update the fetch script.** In `tools/assets/fetch_design_assets.py`:
  - Replace the Be Vietnam Pro constants and `fetch_fonts`.
  - In the docstring, change "Be Vietnam Pro" to "Inter".
  - Delete `WEIGHTS`.

```python
FONT_URL = "https://raw.githubusercontent.com/google/fonts/main/ofl/inter/Inter%5Bopsz,wght%5D.ttf"
LICENSE_URL = "https://raw.githubusercontent.com/google/fonts/main/ofl/inter/OFL.txt"


def fetch_fonts() -> None:
    # One variable file, every weight and optical size: Type.kt picks wght and opsz per slot.
    # Renamed on the way in: "Inter[opsz,wght].ttf" is not a legal Android resource name.
    out = SDK / "res/font"
    out.mkdir(parents=True, exist_ok=True)
    (out / "superin_inter_variable.ttf").write_bytes(get(FONT_URL))
    print("font  superin_inter_variable.ttf")
    licences = SDK / "assets/licenses"
    licences.mkdir(parents=True, exist_ok=True)
    (licences / "Inter-OFL.txt").write_bytes(get(LICENSE_URL))
    print("font  Inter-OFL.txt")
```

  Then run it and delete the old files:

```bash
uv run --no-project python tools/assets/fetch_design_assets.py
git rm platform/android/sdk/src/main/res/font/superin_bevietnampro_regular.ttf platform/android/sdk/src/main/res/font/superin_bevietnampro_medium.ttf platform/android/sdk/src/main/res/font/superin_bevietnampro_semibold.ttf platform/android/sdk/src/main/assets/licenses/BeVietnamPro-OFL.txt
```

  The script also rewrites every icon. Check `git status`. Icon files must come out
  byte-identical, apart from upstream drift. If an icon changed, keep the change only if it
  is an upstream glyph update, and say so in the commit body.
  
  Then grep for `bevietnampro` and `Be Vietnam` across the repo. Fix any remaining
  reference. Licence screens and AGENTS.md mention only "fonts", but verify.

- [ ] **Step 4: Rewrite `Type.kt`.**

```kotlin
package com.superin.platform.sdk.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.superin.platform.sdk.R

/**
 * Centre the extra leading instead of stacking it above the line, and never trim it:
 * Vietnamese stacked tone marks (`ệ`, `ở`, `ứ`) need room above the glyph.
 */
internal val Diacritics = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.None,
)

private val Weights = listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold)

/**
 * Inter at one optical size, in every weight a slot or inline Markdown bold can ask for.
 *
 * One family per opsz (`FontVariation.opticalSizing` exists but resolves against the font scale; the raw `opsz` setting with a clamp is what the mock rendered) because a [Font]'s variation settings are fixed: the slot's size picks
 * its family, the slot's weight picks the font inside it. opsz follows the size, clamped to
 * the font's 14..32 axis, which is what the approved mocks' CSS optical sizing rendered.
 */
private fun inter(opsz: Float) = FontFamily(
    Weights.map { weight ->
        Font(
            R.font.superin_inter_variable,
            weight,
            variationSettings = FontVariation.Settings(
                FontVariation.weight(weight.weight),
                FontVariation.Setting("opsz", opsz),
            ),
        )
    },
)

// No cache: Font and FontFamily have value equality, so Compose's font cache dedupes equal families.
private fun tier(size: Int, lineHeight: Int, weight: FontWeight, trackingEm: Float) = TextStyle(
    fontFamily = inter(size.toFloat().coerceIn(14f, 32f)),
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = trackingEm.em,
    lineHeightStyle = Diacritics,
)

/** iOS's default Dynamic Type scale on M3's 15 slots (spec §1 Type). */
internal val SuperinTypography = Typography(
    displayLarge = tier(57, 64, FontWeight.Bold, -0.035f),
    displayMedium = tier(45, 52, FontWeight.Bold, -0.035f),
    displaySmall = tier(34, 41, FontWeight.Bold, -0.035f),
    headlineLarge = tier(28, 34, FontWeight.Bold, -0.03f),
    headlineMedium = tier(22, 28, FontWeight.Bold, -0.03f),
    headlineSmall = tier(20, 25, FontWeight.SemiBold, -0.03f),
    titleLarge = tier(20, 25, FontWeight.SemiBold, -0.03f),
    titleMedium = tier(17, 22, FontWeight.SemiBold, -0.025f),
    titleSmall = tier(15, 20, FontWeight.SemiBold, -0.02f),
    bodyLarge = tier(17, 22, FontWeight.Normal, -0.025f),
    bodyMedium = tier(15, 20, FontWeight.Normal, -0.02f),
    bodySmall = tier(13, 18, FontWeight.Normal, -0.01f),
    labelLarge = tier(15, 20, FontWeight.SemiBold, -0.02f),
    labelMedium = tier(13, 18, FontWeight.Medium, -0.01f),
    labelSmall = tier(11, 13, FontWeight.SemiBold, 0f),
)
```

  **Fallback, used only if the variable font
  renders wrong on a device:** have the script instance four static weights with
  `fontTools.varLib.instancer` (opsz 17) into
  `superin_inter_{regular,medium,semibold,bold}.ttf`, and use one plain `FontFamily`.
  Record the reason in the commit.

- [ ] **Step 5: Run the test and see it pass.**

  Run: `/c/dev/gradle-locked.sh :platform-sdk:testDebugUnitTest --tests "*TypographyTest*"`

  Expected: PASS.

- [ ] **Step 6: Run the whole SDK module.** Some tests assert heights.

  Run: `/c/dev/gradle-locked.sh :platform-sdk:testDebugUnitTest`

  Expected: PASS. A failing size assertion (`assertHeightIsAtLeast(48.dp)`) means a touch
  target shrank. Fix the component, never the test.

- [ ] **Step 7: Commit.**

```bash
/c/dev/gradle-locked.sh ktlintFormat
git add tools/assets/fetch_design_assets.py platform/android/sdk/src/main/res/font/superin_inter_variable.ttf platform/android/sdk/src/main/assets/licenses/Inter-OFL.txt platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/theme/Type.kt platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/theme/TypographyTest.kt
git commit -m "feat(theme): Inter on the iOS type scale replaces Be Vietnam Pro"
```

---

### Task 3: Colour remap + `SuperinColors` + hues + contrast test

**Files:**
- Modify: `…/sdk/ui/theme/Color.kt` (full rewrite)
- Modify: `…/sdk/ui/theme/Theme.kt`
- Modify: `platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/theme/ColorSchemeContrastTest.kt` (full rewrite)

**Interfaces:**
- Produces:
  - `@Immutable data class SuperinColors(...)`, with every field listed below.
  - `internal val LightSuperinColors` and `internal val DarkSuperinColors`.
  - `val LocalSuperinColors`.
  - `object SuperinTheme { val colors: SuperinColors }`. This is a `@Composable @ReadOnlyComposable` getter.
  - `const val FrostedAlphaFloor = 0.94f`.
  - `internal val Hues: Map<String, Color>`, keyed by hue name ("Iris", "Teal", …) and consumed by Task 4.
  - `SuperinLightColors` and `SuperinDarkColors` keep their names.

- [ ] **Step 1: Write the failing contrast test** (full replacement).

```kotlin
package com.superin.platform.sdk.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

/**
 * Every pair the screens draw clears WCAG AA in both themes (spec §1 Colour): 4.5:1 for text,
 * 3:1 for a graphic (the white glyph on a hue, the unchecked ring). A translucent colour is
 * composited over the surface it actually sits on before measuring -- iOS-style fills read
 * differently on a card and on the background, and both are checked.
 */
class ColorSchemeContrastTest {
    private fun contrast(a: Color, b: Color): Double {
        val la = a.luminance().toDouble()
        val lb = b.luminance().toDouble()
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    private data class Pair(val label: String, val fg: Color, val bg: Color, val over: Color, val min: Double = 4.5)

    private fun pairs(s: ColorScheme, c: SuperinColors, worstUnderChrome: Color) = listOf(
        Pair("onPrimary/primary", s.onPrimary, s.primary, c.card),
        Pair("onPrimaryContainer/primaryContainer (sent bubble)", s.onPrimaryContainer, s.primaryContainer, c.card),
        Pair("onSecondaryContainer/secondaryContainer on card", s.onSecondaryContainer, s.secondaryContainer, c.card),
        Pair("onSecondaryContainer/secondaryContainer on background", s.onSecondaryContainer, s.secondaryContainer, s.background),
        Pair("onError/error", s.onError, s.error, c.card),
        Pair("onErrorContainer/errorContainer on card", s.onErrorContainer, s.errorContainer, c.card),
        Pair("onBackground/background", s.onBackground, s.background, s.background),
        Pair("onSurface/surface", s.onSurface, s.surface, s.surface),
        Pair("onSurfaceVariant/background", s.onSurfaceVariant, s.background, s.background),
        Pair("onSurfaceVariant/card", s.onSurfaceVariant, c.card, c.card),
        Pair("onSurfaceVariant/sheetSurface", s.onSurfaceVariant, c.sheetSurface, c.sheetSurface),
        Pair("onSurfaceVariant/elevatedCard", s.onSurfaceVariant, c.elevatedCard, c.elevatedCard),
        Pair("onSurfaceVariant/receivedBubble", s.onSurfaceVariant, c.receivedBubble, c.receivedBubble),
        Pair("onSurfaceVariant/dialog", s.onSurfaceVariant, s.surfaceContainerHigh, s.surfaceContainerHigh),
        Pair("onSurface/receivedBubble", s.onSurface, s.surfaceContainer, s.surfaceContainer),
        Pair("onSurface/surfaceContainerHighest", s.onSurface, s.surfaceContainerHighest, s.surfaceContainerHighest),
        Pair("onPrimaryFixed/primaryFixed", s.onPrimaryFixed, s.primaryFixed, s.primaryFixed),
        Pair("inverseOnSurface/inverseSurface (snackbar)", s.inverseOnSurface, s.inverseSurface, s.inverseSurface),
        Pair("primary/background", s.primary, s.background, s.background),
        Pair("primary/card", s.primary, c.card, c.card),
        Pair("error/background", s.error, s.background, s.background),
        Pair("error/card", s.error, c.card, c.card),
        Pair("tint/grayFill on card", c.tint, c.grayFill, c.card),
        Pair("label/grayFill on background", c.label, c.grayFill, s.background),
        Pair("label/segmentThumb", c.label, c.segmentThumb, c.segmentThumb),
        Pair("label/frosted over worst content", c.label, c.frosted.copy(alpha = FrostedAlphaFloor), worstUnderChrome),
        Pair("tint/frosted over worst content", c.tint, c.frosted.copy(alpha = FrostedAlphaFloor), worstUnderChrome),
        Pair("label2/frosted over worst content (placeholder)", c.label2, c.frosted.copy(alpha = FrostedAlphaFloor), worstUnderChrome),
        Pair("outline/card (ring, non-text)", c.outline, c.card, c.card, 3.0),
    )

    private fun hueGlyphs() = Hues.map { (name, hue) -> Pair("white glyph/$name", Color.White, hue, hue, 3.0) }

    private fun assertAllPass(name: String, s: ColorScheme, c: SuperinColors, worst: Color) {
        val failures = (pairs(s, c, worst) + hueGlyphs()).mapNotNull { p ->
            val bg = p.bg.compositeOver(p.over)
            val ratio = contrast(p.fg.compositeOver(bg), bg)
            if (ratio < p.min) "  %s: %.2f:1 (needs %.1f)".format(p.label, ratio, p.min) else null
        }
        assertTrue("$name below WCAG AA:\n${failures.joinToString("\n")}", failures.isEmpty())
    }

    @Test fun `light clears AA everywhere`() =
        assertAllPass("light", SuperinLightColors, LightSuperinColors, worst = Color.Black)

    @Test fun `dark clears AA everywhere`() =
        assertAllPass("dark", SuperinDarkColors, DarkSuperinColors, worst = Color.White)

    @Test fun `frosted never drops below its floor`() {
        assertTrue(LightSuperinColors.frosted.alpha >= FrostedAlphaFloor - 0.001f)
        assertTrue(DarkSuperinColors.frosted.alpha >= FrostedAlphaFloor - 0.001f)
    }

    @Test fun `the selected segment is visible on its track in dark`() {
        val track = DarkSuperinColors.grayFill.compositeOver(SuperinDarkColors.background)
        assertTrue(contrast(DarkSuperinColors.segmentThumb, track) > 1.5)
    }
}
```

- [ ] **Step 2: Run it and watch it fail.**

  Run: `/c/dev/gradle-locked.sh :platform-sdk:testDebugUnitTest --tests "*ColorSchemeContrastTest*"`

  Expected: compile FAIL, because `SuperinColors`, `Hues` and `FrostedAlphaFloor` do not
  exist.

- [ ] **Step 3: Rewrite `Color.kt`.** The values come from spec §1. The numbers were
  pre-checked, and every pair above passes.

```kotlin
package com.superin.platform.sdk.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * The flat-frosted palette (spec §1 Colour): iOS 26's neutrals and an iris tint, tuned until
 * every pair the screens draw clears WCAG AA. Every M3 role is set on purpose so a stock
 * component never falls back to M3's baseline purple; the roles M3 has no slot for are in
 * [SuperinColors]. Fills are translucent like iOS fills, so one value reads on a card and on
 * the background alike; text colours are opaque.
 */
private val Iris = Color(0xFF3150F5)
private val IrisDark = Color(0xFF8C9BFF)
private val RedLight = Color(0xFFC8251C)
private val RedDark = Color(0xFFFF6961)

/** At or above this, text on the frosted chrome survives any content scrolling beneath it. */
const val FrostedAlphaFloor = 0.94f

/** Roles M3 has no slot for, read as `SuperinTheme.colors`. */
@Immutable
data class SuperinColors(
    val groupedBackground: Color,
    val card: Color,
    val sheetSurface: Color,
    val elevatedCard: Color,
    val label: Color,
    val label2: Color,
    val outline: Color,
    val hairline: Color,
    val tint: Color,
    val tintSoft: Color,
    val grayFill: Color,
    val segmentThumb: Color,
    val sentBubble: Color,
    val receivedBubble: Color,
    val red: Color,
    val redSoft: Color,
    val frosted: Color,
    val activeDot: Color,
)

internal val LightSuperinColors = SuperinColors(
    groupedBackground = Color(0xFFF4F5FA),
    card = Color(0xFFFFFFFF),
    sheetSurface = Color(0xFFF4F5FA),
    elevatedCard = Color(0xFFFFFFFF),
    label = Color(0xFF0A0A0F),
    label2 = Color(0xFF636368),
    outline = Color(0xFF8E8E93),
    hairline = Color(0x14000000),
    tint = Iris,
    tintSoft = Color(0x1A3150F5),
    grayFill = Color(0x1F767680),
    segmentThumb = Color(0xFFFFFFFF),
    sentBubble = Iris,
    receivedBubble = Color(0xFFE9E9EF),
    red = RedLight,
    redSoft = Color(0x1AC8251C),
    frosted = Color(0xF0FAFAFD),
    activeDot = Color(0xFF16A34A),
)

internal val DarkSuperinColors = SuperinColors(
    groupedBackground = Color(0xFF000000),
    card = Color(0xFF1C1C1F),
    sheetSurface = Color(0xFF1C1C1F),
    elevatedCard = Color(0xFF2A2A2F),
    label = Color(0xFFFFFFFF),
    label2 = Color(0xFF9C9CA4),
    outline = Color(0xFF6F6F75),
    hairline = Color(0x1FFFFFFF),
    tint = IrisDark,
    tintSoft = Color(0x297C8DFF),
    grayFill = Color(0x3D767680),
    segmentThumb = Color(0xFF5A5A60),
    sentBubble = Color(0xFF3D5AFE),
    receivedBubble = Color(0xFF2A2A2F),
    red = RedDark,
    redSoft = Color(0x29FF6961),
    frosted = Color(0xF01E1E22),
    activeDot = Color(0xFF16A34A),
)

/**
 * The per-app hues (spec §1): white glyph on each, the same in light and dark, decorative
 * identity only -- never a text colour. Teal, Green, Sky and Orange are the -600 shades of the
 * mock's hues: the mock's own values put a white glyph under WCAG 1.4.11's 3:1.
 */
internal val Hues: Map<String, Color> = linkedMapOf(
    "Iris" to Iris,
    "Teal" to Color(0xFF0D9488),
    "Green" to Color(0xFF16A34A),
    "Violet" to Color(0xFF8B5CF6),
    "Sky" to Color(0xFF0284C7),
    "Orange" to Color(0xFFEA580C),
    "Pink" to Color(0xFFEC4899),
    "Indigo" to Color(0xFF6366F1),
)

private val TintSoftSolidLight = Color(0xFFEAEDFE)
private val TintSoftSolidDark = Color(0xFF2B2E43)

internal val SuperinLightColors = lightColorScheme(
    primary = Iris,
    onPrimary = Color.White,
    primaryContainer = Iris,
    onPrimaryContainer = Color.White,
    inversePrimary = IrisDark,
    secondary = Iris,
    onSecondary = Color.White,
    secondaryContainer = LightSuperinColors.tintSoft,
    onSecondaryContainer = Iris,
    tertiary = Iris,
    onTertiary = Color.White,
    tertiaryContainer = LightSuperinColors.tintSoft,
    onTertiaryContainer = Iris,
    error = RedLight,
    onError = Color.White,
    errorContainer = LightSuperinColors.redSoft,
    onErrorContainer = RedLight,
    background = LightSuperinColors.groupedBackground,
    onBackground = LightSuperinColors.label,
    surface = LightSuperinColors.groupedBackground,
    onSurface = LightSuperinColors.label,
    surfaceVariant = Color(0xFFE3E3E9),
    onSurfaceVariant = LightSuperinColors.label2,
    surfaceDim = LightSuperinColors.groupedBackground,
    surfaceBright = LightSuperinColors.card,
    surfaceContainerLowest = LightSuperinColors.card,
    surfaceContainerLow = LightSuperinColors.sheetSurface,
    surfaceContainer = LightSuperinColors.receivedBubble,
    surfaceContainerHigh = Color(0xFFFFFFFF),
    surfaceContainerHighest = Color(0xFFE3E3E9),
    surfaceTint = Iris,
    outline = LightSuperinColors.outline,
    outlineVariant = LightSuperinColors.hairline,
    inverseSurface = Color(0xFF1C1C1F),
    inverseOnSurface = Color(0xFFF4F5FA),
    scrim = Color.Black,
    primaryFixed = TintSoftSolidLight,
    primaryFixedDim = TintSoftSolidLight,
    onPrimaryFixed = Iris,
    onPrimaryFixedVariant = Iris,
    secondaryFixed = TintSoftSolidLight,
    secondaryFixedDim = TintSoftSolidLight,
    onSecondaryFixed = Iris,
    onSecondaryFixedVariant = Iris,
    tertiaryFixed = TintSoftSolidLight,
    tertiaryFixedDim = TintSoftSolidLight,
    onTertiaryFixed = Iris,
    onTertiaryFixedVariant = Iris,
)

internal val SuperinDarkColors = darkColorScheme(
    primary = IrisDark,
    onPrimary = Color.Black,
    primaryContainer = DarkSuperinColors.sentBubble,
    onPrimaryContainer = Color.White,
    inversePrimary = Iris,
    secondary = IrisDark,
    onSecondary = Color.Black,
    secondaryContainer = DarkSuperinColors.tintSoft,
    onSecondaryContainer = IrisDark,
    tertiary = IrisDark,
    onTertiary = Color.Black,
    tertiaryContainer = DarkSuperinColors.tintSoft,
    onTertiaryContainer = IrisDark,
    error = RedDark,
    onError = Color.Black,
    errorContainer = DarkSuperinColors.redSoft,
    onErrorContainer = RedDark,
    background = DarkSuperinColors.groupedBackground,
    onBackground = DarkSuperinColors.label,
    surface = DarkSuperinColors.groupedBackground,
    onSurface = DarkSuperinColors.label,
    surfaceVariant = Color(0xFF3A3A3F),
    onSurfaceVariant = DarkSuperinColors.label2,
    surfaceDim = DarkSuperinColors.groupedBackground,
    surfaceBright = DarkSuperinColors.card,
    surfaceContainerLowest = DarkSuperinColors.card,
    surfaceContainerLow = DarkSuperinColors.sheetSurface,
    surfaceContainer = DarkSuperinColors.receivedBubble,
    surfaceContainerHigh = Color(0xFF2C2C30),
    surfaceContainerHighest = Color(0xFF3A3A3F),
    surfaceTint = IrisDark,
    outline = DarkSuperinColors.outline,
    outlineVariant = DarkSuperinColors.hairline,
    inverseSurface = Color(0xFFF4F5FA),
    inverseOnSurface = Color(0xFF1C1C1F),
    scrim = Color.Black,
    primaryFixed = TintSoftSolidDark,
    primaryFixedDim = TintSoftSolidDark,
    onPrimaryFixed = IrisDark,
    onPrimaryFixedVariant = IrisDark,
    secondaryFixed = TintSoftSolidDark,
    secondaryFixedDim = TintSoftSolidDark,
    onSecondaryFixed = IrisDark,
    onSecondaryFixedVariant = IrisDark,
    tertiaryFixed = TintSoftSolidDark,
    tertiaryFixedDim = TintSoftSolidDark,
    onTertiaryFixed = IrisDark,
    onTertiaryFixedVariant = IrisDark,
)
```

  If `lightColorScheme` in material3 1.4.0 has no `*Fixed` parameters, the current file
  passes them, so it does. If a parameter name differs, follow the current file's spelling.

- [ ] **Step 4: Update `Theme.kt`.** Provide the local and add the accessor object next to
  the function. Kotlin allows a function and an object to share a name, as
  `MaterialTheme` does.

```kotlin
package com.superin.platform.sdk.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf

/** Light by default so a composable outside SuperinTheme (a bare test) still resolves. */
val LocalSuperinColors = staticCompositionLocalOf { LightSuperinColors }

/** (keep the existing KDoc paragraph about :platform-sdk and dynamic colour here) */
@Composable
fun SuperinTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalSuperinColors provides if (darkTheme) DarkSuperinColors else LightSuperinColors) {
        MaterialTheme(
            colorScheme = if (darkTheme) SuperinDarkColors else SuperinLightColors,
            typography = SuperinTypography,
            shapes = SuperinShapes,
            content = content,
        )
    }
}

/** `SuperinTheme.colors` -- the roles M3 has no slot for (spec §1). */
object SuperinTheme {
    val colors: SuperinColors
        @Composable @ReadOnlyComposable
        get() = LocalSuperinColors.current
}
```

- [ ] **Step 5: Run the test and see it pass.**

  Run: `/c/dev/gradle-locked.sh :platform-sdk:testDebugUnitTest --tests "*ColorSchemeContrastTest*"`

  Expected: PASS, 4 tests.

- [ ] **Step 6: Compile the whole app.** Nothing else should break yet, because role names
  are unchanged.

  Run: `/c/dev/gradle-locked.sh :app:assembleDebug`

  Expected: BUILD SUCCESSFUL.

- [ ] **Step 7: Commit.**

```bash
/c/dev/gradle-locked.sh ktlintFormat
git add platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/theme/Color.kt platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/theme/Theme.kt platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/theme/ColorSchemeContrastTest.kt
git commit -m "feat(theme): flat-frosted palette, SuperinColors and the per-app hues, all AA-pinned"
```

---

### Task 4: `AppAccent` becomes 8 hues; every plugin declares its hue once

**Files:**
- Modify: `…/sdk/AppEntry.kt:19-26` (the enum and its KDoc), `:101` (default `Iris`)
- Modify: `…/sdk/ui/AppIdentity.kt` (`AccentColors` KDoc, `colors()`, `accentOf`)
- Modify, per plugin (`<A>` is its accent constant):
  - `apps/todo/ui/src/main/kotlin/TodoAppEntry.kt` and `TodoChatCard.kt:122`: `TODO_ACCENT = AppAccent.Green`
  - `apps/reminders/ui/src/main/kotlin/RemindersAppEntry.kt` and `RemindersChatCard.kt:157`: `REMINDERS_ACCENT = AppAccent.Teal`
  - `apps/notes/ui/src/main/kotlin/NotesAppEntry.kt` and `NotesChatCard.kt:40`: `NOTES_ACCENT = AppAccent.Violet`
  - `apps/expenses/ui/src/main/kotlin/ExpensesAppEntry.kt` and `ExpensesChatCard.kt:144`: `EXPENSES_ACCENT = AppAccent.Sky`
  - `apps/habits/ui/src/main/kotlin/HabitsAppEntry.kt` and `HabitsChatCard.kt:151`: `HABITS_ACCENT = AppAccent.Orange`
  - `apps/shopping/ui/src/main/kotlin/ShoppingAppEntry.kt` and `ShoppingChatCard.kt:151`: `SHOPPING_ACCENT = AppAccent.Pink`
  - `apps/journal/ui/src/main/kotlin/JournalChatCard.kt:31` (`JOURNAL_ACCENT = AppAccent.Indigo`), plus `Mood.kt:80-95`
- Modify: `tools/new_app.py:303`, so the stamped accent compiles
- Modify tests: `platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/AccentOfTest.kt`, `ActionCardTest.kt`, `app/src/test/kotlin/com/superin/app/store/InstallMomentTest.kt`, `app/src/test/kotlin/com/superin/app/AppEntryConformanceTest.kt`
- Modify SDK previews that name `AppAccent.Primary`/`Secondary`: `ActionCard.kt:163-174`

**Interfaces:**
- Consumes: `Hues` from Task 3.
- Produces:
  - `enum class AppAccent { Iris, Teal, Green, Violet, Sky, Orange, Pink, Indigo }`.
  - `fun AppAccent.colors(): AccentColors`. It is **no longer `@Composable`**.
  - `AccentColors(container = hue, onContainer = Color.White)`.
  - `accentOf(...)` defaults to `AppAccent.Iris`.

- [ ] **Step 1: Write the failing tests.**

  First, update `AccentOfTest.kt`: replace `AppAccent.Tertiary` with `AppAccent.Green` and
  `AppAccent.Primary` with `AppAccent.Iris`, then add:

```kotlin
    @Test fun `every hue is drawn white on its own colour`() {
        AppAccent.entries.forEach { accent ->
            val c = accent.colors()
            assertEquals(Color.White, c.onContainer)
            assertEquals(Hues.getValue(accent.name), c.container)
        }
    }
```

  This needs the imports `androidx.compose.ui.graphics.Color` and
  `com.superin.platform.sdk.ui.theme.Hues`. `Hues` is `internal`, and the test is in the
  same module.

  Then, in `AppEntryConformanceTest.kt`, add:

```kotlin
    @Test
    fun `no two bundled plugins share a hue`() {
        // Spec §1: the hue is an app's identity on every tile and card; two alike would
        // read as one app.
        val accents = AppRegistry.load().map { it.appId to it.accent }
        val clashes = accents.groupBy({ it.second }, { it.first }).filterValues { it.size > 1 }
        assertTrue("plugins sharing a hue: $clashes", clashes.isEmpty())
    }
```

- [ ] **Step 2: Run it and watch it fail.**

  Run: `/c/dev/gradle-locked.sh :platform-sdk:testDebugUnitTest --tests "*AccentOfTest*"`

  Expected: compile FAIL, because `AppAccent.Green` does not exist.

- [ ] **Step 3: Change the enum.** In `AppEntry.kt`, replace the KDoc and the enum:

```kotlin
/**
 * An app's hue (spec §1): its tile, its chat-card glyph and its suggestion chips, drawn as a
 * white glyph on the hue in both themes. Eight named hues, each checked at 3:1 for the glyph
 * by `ColorSchemeContrastTest`; no two bundled plugins share one (AppEntryConformanceTest).
 */
enum class AppAccent { Iris, Teal, Green, Violet, Sky, Orange, Pink, Indigo }
```

  At line 101, change the default to `val accent: AppAccent get() = AppAccent.Iris`.

- [ ] **Step 4: Change `AppIdentity.kt`.** Replace the `AccentColors` KDoc, `colors()` and
  `accentOf`:

```kotlin
/** A tile's fill and the glyph colour on it. */
@Immutable
data class AccentColors(val container: Color, val onContainer: Color)

/** The hue an [AppAccent] names, with its white glyph (spec §1). Plain, not composable: a hue does not change with the theme. */
fun AppAccent.colors(): AccentColors = AccentColors(Hues.getValue(name), Color.White)

/**
 * The accent an app wears: the one its [AppEntry] declares, or [AppAccent.Iris] for a
 * catalogue app this build does not bundle. Pure, so every tile asks the same question.
 */
fun accentOf(appId: String, bundled: Map<String, AppEntry>): AppAccent = bundled[appId]?.accent ?: AppAccent.Iris
```

  Add `import com.superin.platform.sdk.ui.theme.Hues`. Remove the now-unused
  `MaterialTheme` import only if nothing else in the file uses it, which `AppTile` does.

- [ ] **Step 5: Declare each plugin's hue once.** For each plugin, add a top-level constant
  in its `*AppEntry.kt` file (`internal val TODO_ACCENT = AppAccent.Green`). Set
  `override val accent = TODO_ACCENT` and change the chat card's `accent = AppAccent.X` to
  `accent = TODO_ACCENT`.
  
  Todo:

```kotlin
/** Todo's hue (spec §1), one value for the AppEntry and its card so the two cannot drift apart. */
internal val TODO_ACCENT = AppAccent.Green
```

  The values are Reminders Teal, Notes Violet, Expenses Sky, Habits Orange and Shopping
  Pink. For Journal, change only `JOURNAL_ACCENT` to `AppAccent.Indigo`, since it already
  follows the pattern.

- [ ] **Step 6: Mood on hues.** In `apps/journal/ui/src/main/kotlin/Mood.kt`, replace the
  KDoc and the function:

```kotlin
/**
 * A mood's tile colours: two hues for the good end, the neutral container for Okay, a hue and
 * the error red for the bad end. Each hue is checked at 3:1 for its white glyph by the SDK's
 * contrast test; Okay is the onSurface/surfaceContainerHighest pair, also checked.
 */
@Composable
internal fun Mood.colors(): AccentColors {
    val scheme = MaterialTheme.colorScheme
    return when (this) {
        Mood.Great -> AppAccent.Green.colors()
        Mood.Good -> AppAccent.Sky.colors()
        Mood.Okay -> AccentColors(scheme.surfaceContainerHighest, scheme.onSurface)
        Mood.Low -> AppAccent.Orange.colors()
        Mood.Bad -> AccentColors(scheme.error, scheme.onError)
    }
}
```

  Add the imports `com.superin.platform.sdk.AppAccent` and
  `com.superin.platform.sdk.ui.colors`.

- [ ] **Step 7: Fix the remaining references.**
  - `ActionCard.kt` previews: `AppAccent.Secondary` becomes `AppAccent.Teal`, and
    `AppAccent.Primary` becomes `AppAccent.Green`.
  - `ActionCardTest.kt` and `InstallMomentTest.kt`: `AppAccent.Primary` becomes
    `AppAccent.Iris`, and `AppAccent.Tertiary` becomes `AppAccent.Green`.
  - `tools/new_app.py:303`: stamp `override val accent = AppAccent.Iris` and add the comment
    `# pick an unused hue: AppEntryConformanceTest rejects two plugins sharing one`.
  - `app/…/chat/ChatChrome.kt:278` and `app/…/store/InstallMoment.kt:79` call `.colors()`
    inside composition, and a plain function still works there. No change is needed beyond
    compiling.
  
  Then:

  Run: `grep -rn "AppAccent\.\(Primary\|Secondary\|Tertiary\)" --include=*.kt --include=*.py .`

  Expected: no output.

- [ ] **Step 8: Run every affected module.**

  Run: `/c/dev/gradle-locked.sh :platform-sdk:testDebugUnitTest :app:testDebugUnitTest :apps-journal-ui:testDebugUnitTest :apps-todo-ui:testDebugUnitTest --continue`

  Expected: PASS. If `uv run python tools/new_app.py` has a test, run it too:
  `uv run pytest tools -q -k new_app`.

- [ ] **Step 9: Commit.**

```bash
/c/dev/gradle-locked.sh ktlintFormat
git add -- platform/android/sdk apps/*/ui/src app/src tools/new_app.py
git diff --cached --stat
git commit -m "feat(sdk): eight per-app hues; each plugin declares its hue once"
```

---

### Task 5: Shapes, hairlines, new icons

**Files:**
- Modify: `…/sdk/ui/theme/Shape.kt`
- Modify: `tools/assets/fetch_design_assets.py` (`ICONS`)
- Create: `platform/android/sdk/src/main/res/drawable/superin_ic_{search,mic,close,more_horiz,add_circle,notifications_off,check}.xml`
- Test: `platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/theme/ShapeTest.kt`

**Interfaces:**
- Produces:
  - `SuperinShapes`: extraSmall 8, small a capsule, medium 16, large 24, extraLarge 28.
  - `val AppIconShape = RoundedCornerShape(percent = 23)`.
  - `PillShape` is unchanged.
  - The drawables `superin_ic_search`, `superin_ic_mic`, `superin_ic_close`,
    `superin_ic_more_horiz`, `superin_ic_add_circle`, `superin_ic_notifications_off` and
    `superin_ic_check`.

- [ ] **Step 1: Write the failing test.**

```kotlin
package com.superin.platform.sdk.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

/** Spec §1 Shape: 24 for cards and groups, 28 for sheets, a capsule for chips. */
class ShapeTest {
    @Test fun `cards, sheets and chips`() {
        assertEquals(RoundedCornerShape(24.dp), SuperinShapes.large)
        assertEquals(RoundedCornerShape(28.dp), SuperinShapes.extraLarge)
        assertEquals(PillShape, SuperinShapes.small)
        assertEquals(RoundedCornerShape(percent = 23), AppIconShape)
    }
}
```

- [ ] **Step 2: Run it and watch it fail.**

  Run: `/c/dev/gradle-locked.sh :platform-sdk:testDebugUnitTest --tests "*ShapeTest*"`

  Expected: FAIL. `AppIconShape` is unresolved.

- [ ] **Step 3: Write `Shape.kt`.**

```kotlin
package com.superin.platform.sdk.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * The design's capsule: every button, chip, composer and the floating tab bar. Declared first
 * because [SuperinShapes.small] is it -- that slot is what every M3 chip reads, so chips become
 * capsules through the token rather than per call site (spec §1 Shape).
 */
val PillShape = RoundedCornerShape(percent = 50)

/** An app icon's squircle: a 23% corner reads as iOS's continuous corner at icon sizes. */
val AppIconShape = RoundedCornerShape(percent = 23)

internal val SuperinShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = PillShape,
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)
```

- [ ] **Step 4: Fetch the icons.** Append these names to `ICONS` in
  `fetch_design_assets.py`:

```python
    "search",
    "mic",
    "close",
    "more_horiz",
    "add_circle",
    "notifications_off",
    "check",
```

  Then run `uv run --no-project python tools/assets/fetch_design_assets.py`. Expected: 7
  new `superin_ic_*.xml` files. Every other file must be unchanged; check with
  `git status --short`.

- [ ] **Step 5: Run the test and see it pass. Then check uses of `shapes.small`.** Any
  non-chip use now becomes a capsule.

  Run: `grep -rn "shapes.small" --include=*.kt app apps platform`

  For each hit that is not a chip, such as the skeleton bars, decide whether a capsule
  reads correctly. Skeleton bars are fine as capsules. A rectangular thing that must stay
  rectangular switches to `shapes.extraSmall`. List each decision in the commit body.

  Run: `/c/dev/gradle-locked.sh :platform-sdk:testDebugUnitTest --tests "*ShapeTest*"`

  Expected: PASS.

- [ ] **Step 6: Commit.**

```bash
/c/dev/gradle-locked.sh ktlintFormat
git add tools/assets/fetch_design_assets.py platform/android/sdk/src/main/res/drawable platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/theme/Shape.kt platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/theme/ShapeTest.kt
git commit -m "feat(theme): 24/28 corners, capsule chips, app-icon squircle, chrome icons"
```

---

### Task 6: Chrome kit A — frosted, circle button, large title, segmented control, inset groups

**Files:**
- Create: `…/sdk/ui/FloatingChrome.kt`
- Modify: `…/sdk/ui/Components.kt` (`SectionHeader` restyle)
- Test: `platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/FloatingChromeTest.kt`
- Modify tests (uppercase header text). Add `ignoreCase = true` to every lookup of a section-header string:
  - `app/src/test/kotlin/com/superin/app/chat/ChatScreenTest.kt` lines 669, 730, 893 and 931;
  - `app/src/test/kotlin/com/superin/app/ProfileScreenTest.kt` lines 191, 208 and 209;
  - `app/src/test/kotlin/com/superin/app/ShellNavigationTest.kt` line 493;
  - `app/src/test/kotlin/com/superin/app/store/AppsScreenTest.kt` lines 541 and 776;
  - `app/src/test/kotlin/com/superin/app/store/StoreScreenTest.kt` lines 264, 268 and 286;
  - `platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/ComponentsTest.kt` line 105.

  Use the `onNodeWithText(x, ignoreCase = true)`, `onAllNodesWithText(x, ignoreCase = true)` and `hasText(x, ignoreCase = true)` forms. Some lookups assert absence (`assertDoesNotExist` / `assertCountEquals(0)`), and without `ignoreCase` they would pass vacuously. Line numbers are as of 7b3ed7f. Re-grep each file for the header strings rather than trusting the numbers blindly.

**Interfaces:**
- Consumes: `SuperinTheme.colors`, `PillShape`, `Spacing`.
- Produces (all public, in package `com.superin.platform.sdk.ui`):
  - `fun Modifier.frosted(shape: Shape): Modifier`
  - `@Composable fun FloatingCircleButton(@DrawableRes icon: Int, contentDescription: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true)`
  - `@Composable fun FloatingCircle(onClick: () -> Unit, contentDescription: String, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable () -> Unit)`. This is the general form. Chat and plugin routes put the avatar in it.
  - `@Composable fun LargeTitle(text: String, modifier: Modifier = Modifier)`
  - `@Composable fun CapsuleSegmentedControl(options: List<String>, selectedIndex: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier)`
  - `fun Modifier.insetGroupItem(index: Int, count: Int): Modifier`. It applies the background and corner shape. The separator comes from `InsetSeparator`.
  - `@Composable fun InsetSeparator(startIndent: Dp = Spacing.base)`
  - `@Composable fun InsetGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit)`. This is for non-lazy groups and puts a separator between children.

- [ ] **Step 1: Write the failing tests.**

```kotlin
package com.superin.platform.sdk.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.superin.platform.sdk.R
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class FloatingChromeTest {
    @get:Rule val rule = createComposeRule()

    @Test fun `a circle button is a 48dp button that clicks`() {
        var clicks = 0
        rule.setContent {
            SuperinTheme { FloatingCircleButton(R.drawable.superin_ic_search, "Search", onClick = { clicks++ }) }
        }
        rule.onNodeWithContentDescription("Search")
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, clicks)
    }

    @Test fun `a disabled circle button does not click`() {
        var clicks = 0
        rule.setContent {
            SuperinTheme { FloatingCircleButton(R.drawable.superin_ic_search, "Search", onClick = { clicks++ }, enabled = false) }
        }
        rule.onNodeWithContentDescription("Search").performClick()
        assertEquals(0, clicks)
    }

    @Test fun `the large title is a heading`() {
        rule.setContent { SuperinTheme { LargeTitle("Store") } }
        rule.onNodeWithText("Store").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    }

    @Test fun `segments are tabs in one selectable group, and select`() {
        rule.setContent {
            SuperinTheme {
                var selected by remember { mutableIntStateOf(0) }
                CapsuleSegmentedControl(listOf("All", "Installed"), selected, onSelect = { selected = it })
            }
        }
        rule.onNodeWithText("All").assertIsSelected()
        rule.onNodeWithText("Installed").assertIsNotSelected().assertHeightIsAtLeast(48.dp).performClick()
        rule.onNodeWithText("Installed").assertIsSelected()
        rule.onNodeWithText("All").assertIsNotSelected()
    }

    @Test fun `segments carry the Tab role`() {
        rule.setContent { SuperinTheme { CapsuleSegmentedControl(listOf("All", "Installed"), 0, onSelect = {}) } }
        rule.onNodeWithText("All").assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
    }

    @Test fun `inset group corners round only the ends`() {
        assertEquals(RoundedCornerShape(24.dp), insetGroupShape(0, 1))
        assertEquals(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = 0.dp, bottomEnd = 0.dp), insetGroupShape(0, 3))
        assertEquals(RoundedCornerShape(0.dp), insetGroupShape(1, 3))
        assertEquals(RoundedCornerShape(topStart = 0.dp, topEnd = 0.dp, bottomStart = 24.dp, bottomEnd = 24.dp), insetGroupShape(2, 3))
    }

    @Test fun `an inset group shows every row`() {
        rule.setContent {
            SuperinTheme { InsetGroup { Text("Privacy policy"); Text("Terms of use") } }
        }
        rule.onNodeWithText("Privacy policy").assertExists()
        rule.onNodeWithText("Terms of use").assertExists()
    }
}
```

- [ ] **Step 2: Run them and watch them fail.**

  Run: `/c/dev/gradle-locked.sh :platform-sdk:testDebugUnitTest --tests "*FloatingChromeTest*"`

  Expected: compile FAIL.

- [ ] **Step 3: Write `FloatingChrome.kt` (part A).** Dispatch `kta-compose-developer` with
  this code as the contract:

```kotlin
package com.superin.platform.sdk.ui

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import com.superin.platform.sdk.R
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme

private val CircleSize = 44.dp
private val GroupCorner = 24.dp
private val SegmentInset = 2.dp

/**
 * The floating chrome's surface (spec §1/§2): near-opaque frosted fill, a 1 px hairline, and in
 * light only a barely-there shadow. No blur: the same on every API level.
 */
@Composable
fun Modifier.frosted(shape: Shape): Modifier {
    val c = SuperinTheme.colors
    val light = c.groupedBackground.luminance() > 0.5f
    return this
        .then(if (light) Modifier.shadow(1.dp, shape) else Modifier)
        .background(c.frosted, shape)
        .border(Dp.Hairline, c.hairline, shape)
}

/** A 44 dp frosted circle in a 48 dp touch target, holding anything (an icon, the avatar). */
@Composable
fun FloatingCircle(
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    Box(
        modifier
            .minimumInteractiveComponentSize()
            .semantics { this.contentDescription = contentDescription }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(CircleSize).frosted(CircleShape).clip(CircleShape), contentAlignment = Alignment.Center) {
            content()
        }
    }
}

/** [FloatingCircle] with a 24 dp icon; the icon dims to 38% when disabled, as M3 icon buttons do. */
@Composable
fun FloatingCircleButton(
    @DrawableRes icon: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    FloatingCircle(onClick, contentDescription, modifier, enabled) {
        val tint = SuperinTheme.colors.label
        Icon(painterResource(icon), contentDescription = null, tint = if (enabled) tint else tint.copy(alpha = 0.38f))
    }
}

/** The 34 sp large title: the first item of a screen's list, scrolling away with it. */
@Composable
fun LargeTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.fillMaxWidth().padding(horizontal = Spacing.lg).padding(top = Spacing.xs, bottom = Spacing.sm).semantics { heading() },
        style = MaterialTheme.typography.displaySmall,
        color = SuperinTheme.colors.label,
    )
}

/**
 * iOS's segmented control: a gray capsule track, the selected segment a raised thumb. Each
 * segment is a Tab in one selectable group, 48 dp tall for touch; the 34 dp visual is drawn inside.
 */
@Composable
fun CapsuleSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = SuperinTheme.colors
    // The 34 dp track is drawn behind, inset 7 dp top and bottom, so each segment's own
    // selectable box can span the full 48 dp touch height.
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .drawBehind {
                val inset = 7.dp.toPx()
                val h = size.height - 2 * inset
                drawRoundRect(c.grayFill, topLeft = Offset(0f, inset), size = Size(size.width, h), cornerRadius = CornerRadius(h / 2))
            }
            .padding(horizontal = SegmentInset)
            .selectableGroup(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(index) }),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(30.dp)
                        .then(if (selected) Modifier.background(c.segmentThumb, PillShape).border(Dp.Hairline, c.hairline, PillShape) else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(label, style = MaterialTheme.typography.labelLarge, color = c.label, textAlign = TextAlign.Center, maxLines = 1)
                }
            }
        }
    }
}
```

  This needs the extra imports `androidx.compose.ui.draw.drawBehind`,
  `androidx.compose.ui.geometry.{Offset, Size, CornerRadius}` and
  `androidx.compose.foundation.layout.height`.

  Then add the inset group pieces to the same file:

```kotlin
/**
 * One row of an inset group inside a LazyColumn (spec §2): card fill, 24 dp corners on the
 * group's first and last row, inset 16 dp from the screen edge. Pair with [InsetSeparator]
 * before every row but the first.
 */
@Composable
fun Modifier.insetGroupItem(index: Int, count: Int): Modifier {
    val shape = insetGroupShape(index, count)
    return this.padding(horizontal = Spacing.screenMargin).background(SuperinTheme.colors.card, shape).clip(shape)
}

/** 24 dp on the group's first and last row, square between; a lone row is a full card. */
internal fun insetGroupShape(index: Int, count: Int): RoundedCornerShape {
    val top = if (index == 0) GroupCorner else 0.dp
    val bottom = if (index == count - 1) GroupCorner else 0.dp
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

/** The hairline between two rows of a group, inset from the leading edge (iOS's inset separator). */
@Composable
fun InsetSeparator(startIndent: Dp = Spacing.base) {
    HorizontalDivider(Modifier.padding(start = startIndent), thickness = Dp.Hairline, color = SuperinTheme.colors.hairline)
}

/** A non-lazy inset group: a card with separators between its children (Profile, sheets). */
@Composable
fun InsetGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.screenMargin)
            .background(SuperinTheme.colors.card, RoundedCornerShape(GroupCorner))
            .clip(RoundedCornerShape(GroupCorner)),
        content = content,
    )
}
```

  **Separators inside `InsetGroup`.** A `ColumnScope` slot cannot interleave its children,
  so callers put `InsetSeparator()` between rows themselves. Write that in the KDoc and
  show it in the preview. Add a light and dark `@Preview` for the whole kit with
  `widthDp = 360` and a groupedBackground backdrop. Show the circle, the large title, the
  segmented control and a 3-row group, both lazy and non-lazy.

- [ ] **Step 4: Restyle `SectionHeader`** in `Components.kt`. It becomes an uppercase label2
  caption, inset to align with a group's text:

```kotlin
/** A group's label above an inset group (spec §4): uppercase footnote in label2; announced as a heading. */
@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    Text(
        text.uppercase(locale),
        modifier
            .padding(start = Spacing.screenMargin + Spacing.base, top = Spacing.lg, bottom = Spacing.sm)
            .semantics { heading() },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
```

  Move the import to the top of the file. Apply the `ignoreCase = true` test edits listed
  under Files.

- [ ] **Step 5: Run the tests and see them pass.**

  Run: `/c/dev/gradle-locked.sh :platform-sdk:testDebugUnitTest :app:testDebugUnitTest :apps-expenses-ui:testDebugUnitTest :apps-shopping-ui:testDebugUnitTest --continue`

  Expected: PASS, including `FloatingChromeTest` (7 tests), `ComponentsTest` and every
  `:app` test listed under Files. Expenses and Shopping render `SectionHeader`, so grep
  their tests for header strings too and apply the same `ignoreCase` fix.

- [ ] **Step 6: Commit.**

```bash
/c/dev/gradle-locked.sh ktlintFormat
git add platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/FloatingChrome.kt platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/Components.kt platform/android/sdk/src/test app/src/test apps/*/ui/src/test
git diff --cached --stat
git commit -m "feat(sdk): chrome kit — frosted circle, large title, segmented control, inset groups"
```

---

### Task 7: Chrome kit B — `LocalChromeInsets`, `SuperinScaffold`, bottom accessory, `SuperinSheet`

**Files:**
- Modify: `…/sdk/ui/FloatingChrome.kt` (append)
- Modify: `…/sdk/ui/EditorSheet.kt` (build on `SuperinSheet`)
- Create strings, if needed: none. The accessory and field take caller strings.
- Test: `platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/ScaffoldAccessoryTest.kt`

**Interfaces:**
- Consumes: Task 6's `frosted`, `FloatingCircleButton`.
- Produces:
  - `val LocalChromeInsets: ProvidableCompositionLocal<WindowInsets>`. The default is
    `WindowInsets(0)`, and the shell provides the real value in F2.
  - `@Composable fun SuperinScaffold(modifier: Modifier = Modifier, snackbarHostState: SnackbarHostState? = null, accessory: (@Composable () -> Unit)? = null, content: @Composable (PaddingValues) -> Unit)`
  - `@Composable fun AccessoryButton(@DrawableRes icon: Int, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true)`
  - `@Composable fun AccessoryField(value: TextFieldValue, onValueChange: (TextFieldValue) -> Unit, placeholder: String, modifier: Modifier = Modifier, fieldModifier: Modifier = Modifier, enabled: Boolean = true, leading: (@Composable () -> Unit)? = null, trailing: (@Composable () -> Unit)? = null, keyboardOptions: KeyboardOptions = KeyboardOptions.Default, keyboardActions: KeyboardActions = KeyboardActions.Default)`
  - `@Composable fun SuperinSheet(onDismissRequest: () -> Unit, modifier: Modifier = Modifier, sheetState: SheetState = rememberModalBottomSheetState(), content: @Composable ColumnScope.() -> Unit)`
  - `SuperinEditorSheet`'s signature is unchanged.

- [ ] **Step 1: Write the failing tests.**

```kotlin
package com.superin.platform.sdk.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.superin.platform.sdk.R
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class ScaffoldAccessoryTest {
    @get:Rule val rule = createComposeRule()

    @Test fun `the accessory button clicks and is a 48dp target`() {
        var clicks = 0
        rule.setContent { SuperinTheme { AccessoryButton(R.drawable.superin_ic_add_circle, "Add expense", onClick = { clicks++ }) } }
        rule.onNodeWithText("Add expense").assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, clicks)
    }

    @Test fun `the accessory field takes text and shows its placeholder`() {
        rule.setContent {
            SuperinTheme {
                var v by remember { mutableStateOf(TextFieldValue("")) }
                AccessoryField(v, { v = it }, placeholder = "Add a task…", fieldModifier = Modifier.testTag("field"))
            }
        }
        rule.onNodeWithText("Add a task…").assertExists()
        rule.onNodeWithTag("field").performTextInput("Buy milk")
        rule.onNodeWithText("Buy milk").assertExists()
    }

    @Test fun `the last list item scrolls clear of the accessory`() {
        rule.setContent {
            SuperinTheme {
                SuperinScaffold(accessory = { AccessoryButton(R.drawable.superin_ic_add_circle, "Add", onClick = {}, modifier = Modifier.testTag("acc")) }) { padding ->
                    LazyColumn(Modifier.testTag("list"), contentPadding = padding) {
                        items(40) { Text("Row $it", Modifier.testTag("row$it").padding(8.dp)) }
                    }
                }
            }
        }
        rule.onNodeWithTag("list").performScrollToIndex(39)
        val last = rule.onNodeWithTag("row39").getBoundsInRoot()
        val accessory = rule.onNodeWithTag("acc").getBoundsInRoot()
        assertTrue("last row ${last.bottom} overlaps accessory ${accessory.top}", last.bottom <= accessory.top)
    }

    @Test fun `with chrome insets the accessory sits above the tab bar and the list clears it`() {
        rule.setContent {
            SuperinTheme {
                CompositionLocalProvider(LocalChromeInsets provides WindowInsets(0.dp, 0.dp, 0.dp, 80.dp)) {
                    SuperinScaffold(accessory = { AccessoryButton(R.drawable.superin_ic_add_circle, "Add", onClick = {}, modifier = Modifier.testTag("acc")) }) { padding ->
                        LazyColumn(Modifier.testTag("list"), contentPadding = padding) {
                            items(40) { Text("Row $it", Modifier.testTag("row$it").padding(8.dp)) }
                        }
                    }
                }
            }
        }
        rule.onNodeWithTag("list").performScrollToIndex(39)
        val root = rule.onRoot().getBoundsInRoot()
        val last = rule.onNodeWithTag("row39").getBoundsInRoot()
        val accessory = rule.onNodeWithTag("acc").getBoundsInRoot()
        assertTrue("accessory ${accessory.bottom} not above the 80dp chrome", accessory.bottom <= root.bottom - 80.dp)
        assertTrue("last row ${last.bottom} overlaps accessory ${accessory.top}", last.bottom <= accessory.top)
    }

    @Test fun `a scaffold snackbar shows`() {
        rule.setContent {
            SuperinTheme {
                val host = remember { SnackbarHostState() }
                LaunchedEffect(Unit) { host.showSnackbar("Saved") }
                SuperinScaffold(snackbarHostState = host) { Box(Modifier.fillMaxSize()) }
            }
        }
        rule.onNodeWithText("Saved").assertExists()
    }
}
```

  Add the imports `androidx.compose.runtime.LaunchedEffect`, `androidx.compose.runtime.CompositionLocalProvider`, `androidx.compose.foundation.layout.WindowInsets` and `androidx.compose.ui.test.onRoot`. Unused imports from this
  listing, such as `rememberCoroutineScope` and `getBoundsInRoot`, are removed by
  ktlint/IDE.

- [ ] **Step 2: Run them and watch them fail.**

  Run: `/c/dev/gradle-locked.sh :platform-sdk:testDebugUnitTest --tests "*ScaffoldAccessoryTest*"`

  Expected: compile FAIL.

- [ ] **Step 3: Append the kit to `FloatingChrome.kt`.** Dispatch `kta-compose-developer`
  with this contract:

```kotlin
/**
 * What the floating chrome covers, provided by the shell (spec §2): top = status bar + the
 * floating-controls row, bottom = navigation bar + tab-bar clearance. A WindowInsets, not
 * PaddingValues, so the accessory can take `ime.union(...)` -- the larger of keyboard and tab
 * bar, never their sum. Zero by default: previews and tests have no shell.
 */
val LocalChromeInsets = staticCompositionLocalOf { WindowInsets(0, 0, 0, 0) }

/**
 * A screen on the grouped background under floating chrome (spec §2). The [accessory] is the
 * inner Scaffold's bottomBar, so content padding includes it and the snackbar lands above it;
 * it rides above the keyboard by the union rule. Edge fades sit under the top and bottom chrome
 * so scrolled content dissolves instead of cutting.
 *
 * A migrated screen drops its own root `imePadding()`: the accessory already handles the IME,
 * and both would float it a tab bar's height above the keyboard.
 */
@Composable
fun SuperinScaffold(
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState? = null,
    accessory: (@Composable () -> Unit)? = null,
    content: @Composable (PaddingValues) -> Unit,
) {
    val c = SuperinTheme.colors
    val chrome = LocalChromeInsets.current
    Scaffold(
        modifier,
        containerColor = c.groupedBackground,
        contentWindowInsets = chrome,
        bottomBar = {
            if (accessory != null) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.ime.union(chrome.only(WindowInsetsSides.Bottom)))
                        .padding(horizontal = Spacing.screenMargin, vertical = Spacing.sm),
                ) { accessory() }
            }
        },
        snackbarHost = {
            if (snackbarHostState != null) {
                SnackbarHost(snackbarHostState) { data -> Snackbar(data, shape = PillShape) }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize()) {
            content(padding)
            val fade = c.groupedBackground
            Box(
                Modifier.fillMaxWidth().height(padding.calculateTopPadding())
                    .background(Brush.verticalGradient(listOf(fade.copy(alpha = 0.985f), fade.copy(alpha = 0f)))),
            )
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(padding.calculateBottomPadding())
                    .background(Brush.verticalGradient(listOf(fade.copy(alpha = 0f), fade.copy(alpha = 0.985f)))),
            )
        }
    }
}

/** The bottom accessory as one action: "⊕ Add expense" in a frosted capsule, tint text, 48 dp tall. */
@Composable
fun AccessoryButton(
    @DrawableRes icon: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val tint = SuperinTheme.colors.tint
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .frosted(PillShape)
            .clip(PillShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = Spacing.base + Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = tint)
        Text(label, style = MaterialTheme.typography.titleMedium, color = tint)
    }
}

/**
 * The bottom accessory as a field (spec §2): an optional [leading] circle outside the capsule
 * (Chat's "+"), the capsule field growing to six lines, and a [trailing] slot riding its last
 * line (mic or send). The caller owns the text, focus and key handling through [fieldModifier].
 */
@Composable
fun AccessoryField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    fieldModifier: Modifier = Modifier,
    enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val c = SuperinTheme.colors
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        leading?.invoke()
        Row(
            Modifier.weight(1f).heightIn(min = 48.dp).frosted(MaterialTheme.shapes.large),
            verticalAlignment = Alignment.Bottom,
        ) {
            TextField(
                value = value,
                onValueChange = onValueChange,
                modifier = fieldModifier.weight(1f),
                enabled = enabled,
                placeholder = { Text(placeholder, color = c.label2) },
                maxLines = 6,
                keyboardOptions = keyboardOptions,
                keyboardActions = keyboardActions,
                textStyle = MaterialTheme.typography.bodyLarge,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    disabledContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent,
                ),
            )
            if (trailing != null) Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) { trailing() }
        }
    }
}

/**
 * Every bottom sheet (spec §2): sheetSurface, 28 dp top corners, and an elevated card colour
 * for what sits inside -- in dark the sheet and a card would otherwise be the same #1C1C1F.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SuperinSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberModalBottomSheetState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = SuperinTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState,
        // Shape left to BottomSheetDefaults.ExpandedShape: shapes.extraLarge, top corners only (28 dp).
        containerColor = c.sheetSurface,
    ) {
        CompositionLocalProvider(LocalSuperinColors provides c.copy(card = c.elevatedCard)) { content() }
    }
}
```

  Fix the imports with the IDE or compiler. They are `WindowInsets`, `WindowInsetsSides`,
  `only`, `union`, `ime`, `windowInsetsPadding`, `Scaffold`, `SnackbarHost`, `Snackbar`,
  `Brush`, `TextField`, `TextFieldDefaults`, `KeyboardOptions`, `KeyboardActions`,
  `CornerSize`, `ModalBottomSheet`, `SheetState`, `rememberModalBottomSheetState`,
  `ExperimentalMaterial3Api`, `CompositionLocalProvider`, `staticCompositionLocalOf`,
  `LocalSuperinColors` and `Arrangement`.

  Add previews:
  - a scaffold with a 20-row list, an `AccessoryButton` and a large title, in light and dark;
  - an `AccessoryField` with a "+" leading circle and a send `trailing`, both empty and with
    two lines of text.

- [ ] **Step 4: Build `SuperinEditorSheet` on `SuperinSheet`.** In `EditorSheet.kt`, change
  only the `ModalBottomSheet(` call to `SuperinSheet(`, keeping `onDismissRequest` and
  `sheetState`. Delete the now-unused `ModalBottomSheet` import. The three dismissal guards
  stay exactly as they are.

- [ ] **Step 5: Run the tests and see them pass.**

  Run: `/c/dev/gradle-locked.sh :platform-sdk:testDebugUnitTest`

  Expected: PASS. That includes `ScaffoldAccessoryTest` and the unchanged
  `EditorSheetTest`, which proves the guards survived.

- [ ] **Step 6: Commit.**

```bash
/c/dev/gradle-locked.sh ktlintFormat
git add platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/FloatingChrome.kt platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/EditorSheet.kt platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/ScaffoldAccessoryTest.kt
git commit -m "feat(sdk): SuperinScaffold with a bottom accessory, LocalChromeInsets, SuperinSheet"
```

---

### Task 8: Restyle the shared SDK components

**Files:**
- Modify: `…/sdk/ui/Components.kt` (`RaisedCard`, `StatusPill`, `SuggestionCard`, `IllustratedState` title style)
- Modify: `…/sdk/ui/ActionCard.kt` (`ActionCard`)
- Modify: `…/sdk/ui/AppIdentity.kt` (`AppTile`)
- Modify: `…/sdk/ui/MonthSwitcher.kt`
- Modify: `…/sdk/ui/ScreenContent.kt` (`SuperinSkeleton`, `SkeletonCard`)
- Test: the existing `ComponentsTest`, `ActionCardTest`, `MonthSwitcherTest`, `ScreenContentTest` and `AppIconTest`, plus one new assertion per change below

**Interfaces:**
- Consumes: `SuperinTheme.colors`, `AppIconShape`, `PillShape`, `insetGroupItem`.
- Produces: no signature changes. Every public parameter list stays the same, so callers in
  `:app` and in the plugins compile untouched.

- [ ] **Step 1: Write the failing assertions.** Add these to `ComponentsTest.kt`:

```kotlin
    @Test fun `status pill tones keep their text`() {
        rule.setContent {
            SuperinTheme {
                Column {
                    StatusPill("Active", StatusTone.Positive)
                    StatusPill("Premium ended", StatusTone.Attention)
                    StatusPill("Not installed", StatusTone.Neutral)
                }
            }
        }
        listOf("Active", "Premium ended", "Not installed").forEach { rule.onNodeWithText(it).assertExists() }
    }
```

  `ActionCardTest`'s existing `the header names the app and what happened` already pins
  the header. Add nothing there.

  Add this to `MonthSwitcherTest.kt`: next is still disabled when `canGoNext = false`, and
  previous is still clickable. If the existing tests already cover this, keep them and add
  nothing.

- [ ] **Step 2: Run them.**

  Run: `/c/dev/gradle-locked.sh :platform-sdk:testDebugUnitTest --tests "*ComponentsTest*" --tests "*ActionCardTest*"`

  Expected: the new tests PASS against the old code. They pin behaviour that the restyle
  must keep. If a new test fails here, the test is wrong. Fix it before restyling.

- [ ] **Step 3: Restyle.** Dispatch `kta-compose-developer`. Each change is visual only.

  - **`RaisedCard`.** Switch from `OutlinedCard` with a border to `Card` /
    `Card(onClick, …)`. Use `shape = MaterialTheme.shapes.large` (24),
    `colors = CardDefaults.cardColors(containerColor = containerColor)`, no border, and
    `elevation = CardDefaults.cardElevation(0.dp)`. The KDoc becomes "flat raised content:
    card fill on the grouped background, 24 dp corners, no border, no shadow (spec §2)".
  - **`StatusPill`.** Keep the capsule, `labelSmall` and padding. The tones become:
    - Neutral: `grayFill` with `label`. label2 on grayFill measures 4.13:1, which fails.
    - Positive: `tintSoft` with `tint`.
    - Attention: `redSoft` with `red`.
    
    All of these come from `SuperinTheme.colors`.
  - **`SuggestionCard`.** Change `Surface(onClick, shape = shapes.large, color = SuperinTheme.colors.card)`
    and remove the border.
  - **`IllustratedState`.** Change the title style from `titleMedium` to `headlineSmall`
    (Title 3) and keep everything else.
  - **`ActionCard`.**
    - Use `Card`/`Card(onClick)` with card colours, `shapes.large` and no border.
    - Set padding to `Spacing.base` horizontally and `Spacing.md` vertically.
    - The header row has `AppTile(icon, accent, 26.dp)`, then the app name in
      `labelMedium` with `fontWeight = SemiBold` and colour label2, then a `Spacer(weight 1f)`,
      then the event pushed to the end as `superin_ic_check` (14 dp, label2) plus the event
      text in `labelMedium` label2.
    - The content follows. Actions stay right-aligned, `spacedBy(Spacing.sm, End)`.
  - **`AppTile`.** Change to `.background(colors.container, AppIconShape)`. Keep the glyph
    at 60% and tint it `colors.onContainer`, which is now white.
  - **`MonthSwitcher`.** Use a `Row` with `background(SuperinTheme.colors.grayFill, PillShape)`
    and a 36 dp visual height inside a `heightIn(min = 48.dp)` wrapper. Keep the
    `IconButton`s with chevrons, which keeps their 48 dp touch targets and content
    descriptions. The label becomes `titleSmall` and stays a heading, centred. Keep the
    existing behaviour exactly.
  - **`SuperinSkeleton` / `SkeletonCard`.**
    - Draw each placeholder row inside `Modifier.insetGroupItem(index, SKELETON_CARDS)`,
      with an `InsetSeparator(startIndent = 80.dp)` between rows. The bar fills stay
      `brush`.
    - The tile placeholder uses `AppIconShape`.
    - The button placeholder becomes a 68×30 capsule at the row's end, in the same `Row`,
      instead of below it.
    - Keep the `clearAndSetSemantics` block unchanged.

- [ ] **Step 4: Run the whole SDK suite, then the modules that render these components.**

  Run: `/c/dev/gradle-locked.sh :platform-sdk:testDebugUnitTest :app:testDebugUnitTest :apps-todo-ui:testDebugUnitTest :apps-reminders-ui:testDebugUnitTest :apps-notes-ui:testDebugUnitTest :apps-expenses-ui:testDebugUnitTest :apps-habits-ui:testDebugUnitTest :apps-journal-ui:testDebugUnitTest :apps-shopping-ui:testDebugUnitTest --continue`

  Expected: PASS. A failing node lookup by border or shape does not exist in these
  semantic tests. If a test asserted the old visual structure, update it to assert the
  behaviour, and list it in the commit body.

- [ ] **Step 5: Commit.**

```bash
/c/dev/gradle-locked.sh ktlintFormat
git add platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui
git diff --cached --stat
git commit -m "feat(sdk): flat cards, hue squircles, capsule month switcher, inset-row skeleton"
```

---

### Task 9: Phase gate, device check, merge

**Files:** none new. Screenshots go to `C:\dev\superin\.superpowers\screens\flat-frosted\f1\`,
which is the main checkout's ignored `.superpowers/`.

- [ ] **Step 1: Run the full gate set in the worktree,** with the emulator closed. The
  memory note `superin-local-gate-env` covers RAM. Use a private Mongo for pytest:

```bash
docker run -d --rm --name superin-flat-mongo -p 27021:27017 mongo:7
cd /c/dev/superin-flat
SUPERIN_MONGODB_URI=mongodb://localhost:27021 uv run pytest -q
uv run python tools/lint/check_isolation.py
uv run python tools/lint/check_composable_strings.py
/c/dev/gradle-locked.sh ktlintCheck :app:assembleDebug :app:testDebugUnitTest :platform-sdk:testDebugUnitTest :apps-todo-ui:testDebugUnitTest :apps-reminders-ui:testDebugUnitTest :apps-notes-ui:testDebugUnitTest :apps-expenses-ui:testDebugUnitTest :apps-habits-ui:testDebugUnitTest :apps-journal-ui:testDebugUnitTest :apps-shopping-ui:testDebugUnitTest :app:lintDebug :app:assembleRelease :app:assembleDebugAndroidTest --continue
docker stop superin-flat-mongo
```

  Expected: everything green. If Task 1 passed, also run
  `/c/dev/gradle-locked.sh :platform-sdk:recordRoborazziDebug` and keep the PNGs as
  review material.

- [ ] **Step 2: Check on the device, light and dark.** Boot the headless emulator, install
  the debug build against prod, and capture these screens in both appearances:
  - Chat with a card;
  - Store;
  - My apps;
  - one plugin screen, Expenses;
  - Profile;
  - the Journal mood tiles.
  
  Save them as `f1-<screen>-<light|dark>.png`. What to check:
  - Inter renders, including Vietnamese diacritics. Switch the app language to VI once.
  - Every tile shows its hue with a white glyph.
  - No text is unreadable.
  - Nothing renders in M3 baseline purple.

- [ ] **Step 3: Review.** Dispatch the final code reviewer (`kta-code-review`) over
  `git diff master...HEAD`, and fix any Critical or Important findings.

- [ ] **Step 4: Merge and push** (spec decision 2):

```bash
cd /c/dev/superin
git merge --no-ff feat/flat-frosted -m "Merge branch 'feat/flat-frosted': F1 foundation — Inter, flat-frosted palette, hues, chrome kit"
git push origin master
cd /c/dev/superin-flat && git merge --ff-only master
```

  The push changes no server path, so deploy-server does not run. Confirm with
  `gh run list --limit 3`.
