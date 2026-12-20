# Custom skins sub-PR 5: "Save this look as a skin…" Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Under the Material, Glass, Soft and Retro styles, Settings › Appearance shows **Save this look as a skin…**. It writes a skin that approximates the current look into the skins folder, switches the style to Custom with that skin picked, and opens the skin in the editor.

**Architecture:**
- A pure converter in `:core:ui` (`LookToSkin.kt`) turns an `AppTheme` into a `SkinFile`. It reads the same values the built-in styles draw with: `colorSchemeFor(...).styled(...)`, `styleTokens(...)` and `shapesFor(...)`.
  - Colors come from the light and dark schemes and the style's tokens.
  - The default corner comes from the style's shapes.
  - Recipes carry the style's character: Glass edges, Soft raised and pressed borders, Retro bevels and title gradient.
- `SkinRepository` gains `createFrom(file)`, which writes a full skin with a unique name and file.
- `SettingsViewModel.saveLookAsSkin()` wires it to the new row under the style tiles.

**Tech Stack:** Kotlin, Compose Multiplatform 1.13 desktop, kotlin.test with `ImageComposeScene`.

**Spec:** `docs/superpowers/specs/2026-12-19-custom-style-skins-design.md`, sections "Settings › Appearance" (the "Save this look as a skin…" bullet), "The skin file", "Recipe slots" and "Delivery" item 5. Built on 4b (PR #173).

Branch: `feat/custom-skins-5` from `feat/custom-skins` after #173 merges. The PR targets `feat/custom-skins`.

## Global Constraints

- **Build:** every Gradle run uses `./gradlew -Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process …`, one run at a time.
- **Imports:** styled controls are imported from `com.programmersbox.scrcpyviewer.ui.theme`.
- **Built-in styles unchanged:** they draw byte-identically. The converter only reads their values.
- **Copy (verbatim):**
  - Button: `Save this look as a skin…`. It shows under Material, Glass, Soft and Retro, never under Custom.
  - Note under it: `Writes a skin file you can edit. Glass blur isn't saved.`. Show the second sentence only under Glass.
  - Name: `My <Style label> look`, for example `My Retro 95 look` or `My Glass look`. On a clash the repository adds ` 2`, ` 3`.
  - Author: `You`.
  - Failure dialog: the existing `SkinDialog.Failed("Save look", <reason>)`.
- **After a successful write, in this order:**
  1. Style becomes Custom and `customSkin` becomes the new id, in ONE settings change, so the window restyles once.
  2. The editor opens for that skin.
- **The written file:**
  - `format` is 1 and `extends` is null.
  - It has a full `colors` block (every `MaterialBase.light` role) and a full `dark.colors` block.
  - `type`, `corner` and `components` are set as below.
  - It is written with `SkinJson.encode`, so it is canonical.
- **Fidelity rules:**
  - **Colors:** each Material role is the styled scheme's value for that mode, as `#RRGGBBAA` when alpha is below 1 (Glass panes).
    - Bevel and soft tones come from `styleTokens`. Material falls back to `MaterialBase`.
    - Pure black and Neon are already in the scheme, so they are carried over.
  - **Corner:** `shapesFor(style).medium` in dp. Material 12, Glass 14, Soft 16, Retro 0.
  - **Glass:** `panel`, `card`, `button`, `field`, `menu` and `dialog` get `border: { kind: outline, width: 1, color: <edge> }`. The blur and wallpaper are not saved.
  - **Soft:**
    - `button`, `tonalButton`, `card`, `chip` and `switchTrack` get `border.kind = soft`.
    - `field` and `switchTrack` Checked get `softIn`.
    - `button` Pressed gets `softIn`.
  - **Retro:**
    - `button`, `tonalButton`, `outlinedButton`, `iconButton`, `chip`, `tab` and `scrollbar` get `bevel`, with `bevelIn` for Pressed.
    - `field`, `checkbox` and `listRow` Selected get `bevelIn`.
    - `titleBar` gets `fill: gradient [titleStart, titleEnd] angle 90` and `text: onTitle`.
    - `type.font` is `Tahoma` when installed, else null.
  - **Material:** no components, so it draws like Material with the user's palette.
- **Adaptive:** the row is an `AdaptiveRow` (button plus note). It must fit at 360, 520, 700 and 1000 dp, and it glides in and out with the existing `AnimatedVisibility` + `layoutSpring()` pattern.

## Review Focus

1. **Round trip:** the written file parses with no notes and resolves. For Material, the resolved light and dark colors equal `colorSchemeFor(theme, dark)` role for role. (Task 1 `materialRoundTripsColors`.)
2. **Glass translucency:** glass panes keep their alpha. A role with alpha below 1 is written as 8-digit hex, and the parser reads it back with the same alpha. (Task 1 `glassKeepsAlpha`.)
3. **Name clash:** saving twice under the same style gives `My Glass look` and `My Glass look 2`, with two files and no overwrite. (Task 2 `saveTwiceKeepsBoth`.)
4. **Write failure:** a non-empty directory stands where the file would go, never permission bits. The failure dialog shows, and the style and `customSkin` don't change. (Task 3 `failedSaveChangesNothing`.)
5. **Retro font missing:** with no Tahoma installed, `type.font` is null, so no "Font missing" tag appears on the new skin. (Task 1 `retroFontOnlyWhenInstalled`.)

---

### Task 1: The look-to-skin converter

**Files:**
- Create: `core/ui/src/jvmMain/.../ui/theme/LookToSkin.kt`
- Test: `core/ui/src/jvmTest/.../ui/theme/LookToSkinTest.kt`

**Interfaces:**
- Produces: `fun skinFromLook(theme: AppTheme, name: String, fontInstalled: (String) -> Boolean = ::fontAvailable): SkinFile`.
  - It requires `theme.style != ThemeStyle.Custom`.
  - It reuses `colorSchemeFor`, `ColorScheme.styled`, `styleTokens`, `shapesFor` and `fontAvailable` from the same package; widen them to `internal` if they are private.
  - Role names map to `ColorScheme` properties the same way `paletteFromHue` (`:feature:skins` `SkinEdits.kt`) does. Move that role-to-property mapping into `:core:ui` as `internal fun ColorScheme.role(name: String): Color?`, and make `paletteFromHue` use it. `:feature:skins` already depends on `:core:ui`; make the function public if `:feature:skins` needs it.

- [ ] **Step 1: Write the failing tests.**
  - `materialRoundTripsColors`: for the Teal palette, light and dark, `SkinResolver` on the parsed `SkinJson.encode(skinFromLook(...))` gives colors equal to the scheme for every role.
  - `glassKeepsAlpha`.
  - `softHasRaisedAndPressedBorders`.
  - `retroHasBevelsAndTitleGradient`.
  - `retroFontOnlyWhenInstalled`: once with `{ true }` (font is `Tahoma`) and once with `{ false }` (font is null).
  - `cornerFollowsStyle`: 12, 14, 16, 0.
  - `pureBlackAndNeonCarry`: with pure black on, dark `background` is `#000000FF`.
  - `customStyleRefused`: `IllegalArgumentException`.
  - `parsesWithoutNotes`: for each of the four styles × 2 palettes.
- [ ] **Step 2: Run; they fail.** `:core:ui:jvmTest --tests '*LookToSkin*'`.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run.** These pass: `:core:ui:jvmTest`, plus `:feature:skins:jvmTest` (`paletteFromHue` still passes).
- [ ] **Step 5: Commit** `feat(skins): turn the current look into a skin file`.

### Task 2: Repository `createFrom`

**Files:**
- Modify: `core/common/src/jvmMain/.../skins/SkinRepository.kt`
- Test: `SkinRepositoryTest.kt`

**Interfaces:**
- Produces: `fun createFrom(file: SkinFile): Result<SkinId>`. It writes `SkinJson.encode(file.copy(name = uniqueName(file.name)))` to `uniqueFile(slug(uniqueName))` atomically, rescans, and returns the id. It shares `create`'s `writing {}` path.

- [ ] **Step 1: Write the failing tests.**
  - `createFromWritesCanonical`.
  - `saveTwiceKeepsBoth`.
  - `createFromSampleNameGetsNumber`: a file named `Equalizer` becomes `Equalizer 2`.
  - `createFromFailureLeavesFolder`: a non-empty directory at the target, then `isFailure`, and the folder is unchanged.
- [ ] **Step 2: Run; they fail.**
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run; they pass.** `:core:common:jvmTest`.
- [ ] **Step 5: Commit** `feat(skins): repository writes a full skin with a unique name`.

### Task 3: Settings action, row, and tests

**Files:**
- Modify: `composeApp/.../ui/settings/SettingsViewModel.kt` (`saveLookAsSkin()`), `SettingsActions`/`SettingsRegistry` (wire `onSaveLook`), `StylePicker.kt` (the row)
- Test: `SettingsViewModelTest.kt`, a new `SaveLookRowTest.kt` (scene tests at 360/520/700/1000), `NarrowWidthsTest.kt` if Settings › Appearance has a case
- Screenshots: add `styles-save-look-glass` at 1000×700 to `StylesScreenshotTest`: Settings › Appearance with Glass picked, so the row and note show.

**Interfaces:**
- Consumes: `skinFromLook(theme, name)` (Task 1), `skins.createFrom(file)` (Task 2), `editors.open(id)`.
- Produces: `fun saveLookAsSkin()`.
  - Off the main thread it builds `skinFromLook(currentTheme, "My ${style.label} look")` and calls `skins.createFrom`.
  - On success it makes ONE `themeChange { it.copy(themeStyle = Custom.name, customSkin = id.value) }`, then calls `editors.open(id)`.
  - On failure it sets `skinDialog = SkinDialog.Failed("Save look", reason)` and changes nothing else.
  - The theme reveal (`LocalThemeRevealOrigin`) starts from the button, like the style tiles do.

- [ ] **Step 1: Write the failing tests.**
  - `saveLookPicksAndOpens`: Retro gives style Custom, `customSkin` set, the editor opened with that id, and exactly one settings emission.
  - `failedSaveChangesNothing`.
  - `rowHiddenUnderCustom`.
  - `glassNoteMentionsBlur`: the note's second sentence shows only under Glass.
  - `rowFitsAt360`: the button is inside the window, with no text under 40 px.
- [ ] **Step 2: Run; they fail.**
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run.**
  - Run `:composeApp:jvmTest --tests '*Settings*' --tests '*NarrowWidths*'`.
  - Run the screenshot test. Every existing `styles-*` and `allparts-*` PNG must be `cmp`-identical to before; only the new one is added.
  - Run the full `jvmTest` once.
- [ ] **Step 5: Commit** `feat(skins): Save this look as a skin…`.
