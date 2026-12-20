# Custom skins, sub-PR 2a: drawing from skins — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Picking Style › Custom draws the whole app from the picked skin: colors, type, corners, and every control
the app already styles per style (buttons, switch, checkbox, text field, alert dialog, chips, panes, rows, rail, title
bar, window backdrop).

**Architecture:** `AppTheme` (in `:core:common`) gains the picked skin's resolved light and dark specs. `Main.kt`
fills them from `SkinRepository`. `ScrcpyViewerTheme` turns the spec into a `ResolvedSkin` (Compose types: colors,
brushes, shapes, fonts) provided through `LocalSkin`, builds the Material `ColorScheme`, `Typography` and `Shapes` from
it, and sets `LocalStyleTokens.style = Custom`. One drawing modifier, `Modifier.skinPart`, draws any slot's recipe for
a set of states; each styled control and decor modifier gets a `Custom` branch that calls it. Custom with no skin
(file gone after a restart) draws exactly as Material.

**Tech Stack:** Kotlin, Compose Multiplatform 1.13.0 (Material 3), Skia `SystemFont`, Koin, kotlin.test,
`ImageComposeScene` scene tests.

**Spec:** `docs/superpowers/specs/2026-12-19-custom-style-skins-design.md` (sections "Rendering", "Resolving a skin",
"Skins on disk").

## Scope split (ruling)

The spec's sub-PR 2 covers all 29 slots. Twelve slots have no styled control today and are plain Material components
used in hundreds of places (`IconButton` ~100 uses, `DropdownMenu` ~122, `Tab` ~61, `CircularProgressIndicator` 31
files, `TooltipArea` 39 files, `Snackbar` 22 files, raw `Dialog(` 43 files…). Wrapping those and moving the call
sites is its own reviewable change. This plan (2a) does the foundation plus every slot that already has a styled
control or decor modifier; **2b** adds styled `IconButton`, `RadioButton`, `Slider`, `Tab`/`TabRow`, segmented
buttons, `DropdownMenu`/`DropdownMenuItem`, tooltips, scrollbars, progress indicators, `Badge`, `Snackbar` and raw
dialogs, and moves the call sites. Until 2b, those parts take the skin's colors, corners and fonts through
`MaterialTheme` (so they already match the palette) but not its borders, fills or shadows.

## Global Constraints

- Branch `feat/custom-skins-2a` off `feat/custom-skins`; merges into `feat/custom-skins` on green CI.
- Gradle: `-Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process`; one Gradle run at a time.
- Under Custom, Pure black, Neon and the color palette don't apply (spec, "Resolving a skin" 3). No neon glow.
- Custom with `skin == null` behaves exactly as Material everywhere (`LocalStyleTokens.style` is `Material`, no
  `LocalSkin`). Every existing test that iterates `ThemeStyle.entries` therefore keeps passing for Custom.
- Recipes never set padding, size or minimum touch target. Offset and brightness are drawn in a graphics layer and
  never move layout.
- A recipe field that is null falls back to what the Material control draws for that part (its role colors, its
  shape from `MaterialTheme.shapes`). A slot with no recipe at all draws the Material control unchanged.
- State changes keep the controls' existing color tweens and springs, and follow `LocalReduceMotion`.
- Missing fonts fall back to the app's default font family (`FontFamily.Default`).
- UI rules in the repo `CLAUDE.md` apply (360/520/700/1000 dp, `LocalReduceMotion`, scene tests pass `motion`).
- Screenshot tests run with `-Pscreenshots` and render about 3 frames: skinned controls must start at their target.

## Review Focus

- A skin whose `text` is unreadable on its `fill` for a disabled button: the disabled state still dims (Material's
  disabled alpha applies when the recipe has no `disabled` state). Test in Task 4.
- A skin with a pill corner (999) on a 24 dp-tall chip and on a 300 dp-wide pane: both draw as a stadium, never a
  circle bigger than the part. Test in Task 3.
- Switching Material → Custom → Retro → Custom in one session: tokens, typography and shapes follow each switch (no
  stale `remember` keyed on `theme.style` alone). Test in Task 2.
- A Custom skin with `oneLook` in dark mode: light and dark draw the same colors, and the title bar stays opaque
  (`TitleBarStyleTest`'s guarantee). Test in Task 5.
- A `$token/NN` fill over a window backdrop that is itself transparent (the skin's `window` fill is `transparent`):
  the window falls back to `background`, never a see-through window. Test in Task 5.

---

### Task 1: Settings, enum and AppTheme (`:core:common`)

**Files:**
- Modify: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/theme/ThemeValues.kt` (enum, `AppTheme`)
- Modify: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/state/AppSettings.kt` (`customSkin`, `appTheme`)
- Modify: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/SkinModel.kt` (`forStates`)
- Create: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/SkinTheme.kt`
- Modify, to compile only (a `Custom` arm that does what `Material` does): every exhaustive `when` over
  `ThemeStyle` — `Styles.kt` (`styled`, `styleTokens`, `shapesFor`, `typographyFor`), `StyleDecor.kt`
  (`styleRaised`, `styleSunken`, `stylePane`, `selectedRow`), `ThemeReveal.kt:77` (`Custom -> Circle`),
  `composeApp/.../ui/App.kt:332,338`, `StylePicker.kt:209`, `SimpleDevicePane.kt:487`.
- Test: `core/common/src/jvmTest/.../state/AppSettingsTest.kt`, `core/common/src/jvmTest/.../skins/SkinModelTest.kt`,
  `core/common/src/jvmTest/.../skins/SkinThemeTest.kt`

**Interfaces:**
- Produces:
  - `ThemeStyle.Custom("Custom", "Your own look, from a skin file")`, last in the enum.
  - `Settings.customSkin: String? = null` (a `SkinId.value`).
  - `data class SkinLooks(val light: ResolvedSkinSpec, val dark: ResolvedSkinSpec)` in `SkinTheme.kt`.
  - `AppTheme.skin: SkinLooks? = null` (new last field; `Settings.appTheme` leaves it null).
  - `fun AppTheme.withSkin(skins: SkinRepository, id: String?): AppTheme` in `SkinTheme.kt` — `this` unless
    `style == Custom`; then `copy(skin = …)` from `skins.resolve(SkinId(id), false/true)`, null when either is null.
  - `fun Recipe.forStates(active: Set<SkinState>): Recipe` — `Disabled` in `active`: `forState(Disabled)` only.
    Otherwise the normal recipe with, in this order, `Selected`, `Checked`, `Hover`, `Focus`, `Pressed` laid over it
    for each one present; result has no `states`.

- [ ] **Step 1: Failing tests**
  - `AppSettingsTest`: `custom style and skin persist` — `update { it.copy(themeStyle = "Custom", customSkin = "builtin:equalizer") }`,
    reload, `ThemeStyle.fromName(themeStyle) == Custom` and `customSkin == "builtin:equalizer"`; a file without
    `customSkin` loads null.
  - `SkinModelTest`: `forStates layers selected under hover under pressed` — recipe with `selected` fill A,
    `hover` fill B, `pressed` offset (1,1): `forStates(setOf(Selected, Hover, Pressed))` has fill B and offset (1,1);
    `forStates(setOf(Selected))` fill A; `forStates(setOf(Disabled, Pressed))` equals `forState(Disabled)`.
  - `SkinThemeTest`: `withSkin fills Custom only` — repo in a temp dir, `AppTheme(style = Material).withSkin(repo, "builtin:candy").skin == null`;
    `AppTheme(style = Custom).withSkin(repo, "builtin:candy").skin!!.dark.colors["primary"] == 0xFFFF8AB8`;
    unknown id → `skin == null`.
- [ ] **Step 2: Run, expect compile failure.** `./gradlew :core:common:jvmTest --tests '*AppSettingsTest' --tests 'com.programmersbox.scrcpyviewer.skins.*'`
- [ ] **Step 3: Implement**, then add the `Custom` arms listed above so `./gradlew compileKotlinJvm` (all modules)
  passes.
- [ ] **Step 4: Run** the Step 2 command and `./gradlew :core:ui:jvmTest` (existing `ThemeStyle.entries` tests now
  include Custom and must pass unchanged). Expected: PASS.
- [ ] **Step 5: Commit** — `feat(skins): Custom style, customSkin setting, skin on AppTheme`

### Task 2: `ResolvedSkin` and the theme (`:core:ui`)

**Files:**
- Create: `core/ui/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/theme/skin/ResolvedSkin.kt`
- Create: `core/ui/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/theme/skin/SkinScheme.kt`
- Modify: `core/ui/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/theme/Theme.kt`, `Styles.kt`
- Modify (if the test below finds differences): `core/common/.../skins/MaterialBase.kt`
- Test: `core/ui/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/theme/skin/ResolvedSkinTest.kt`

**Interfaces:**
- Consumes: Task 1.
- Produces:
  - `class ResolvedSkin(val spec: ResolvedSkinSpec)` with
    `fun color(c: SkinColor): Color?`, `fun look(slot: SkinSlot, active: Set<SkinState>): PartLook?` (null when the
    skin has no recipe for `slot`; cached per `(slot, active)`), `val body: FontFamily`, `val display: FontFamily`,
    `val corner: Dp`.
  - `data class PartLook(val fill: Brush?, val text: Color?, val border: SkinBorder?, val borderColor: Color?, val corner: Dp?, val shadows: List<ResolvedShadow>, val offset: DpOffset, val brightness: Float, val font: FontFamily?)`
    and `data class ResolvedShadow(val offset: DpOffset, val blur: Dp, val spread: Dp, val color: Color, val inset: Boolean)`.
  - `val LocalSkin = staticCompositionLocalOf<ResolvedSkin?> { null }`.
  - `fun skinShape(corner: Dp): Shape` — `corner >= 999.dp` → `RoundedCornerShape(50)`; else `RoundedCornerShape(corner)`;
    0 → `RectangleShape`.
  - In `SkinScheme.kt`: `internal fun ColorScheme.fromSkin(spec: ResolvedSkinSpec): ColorScheme` (copies every
    `ColorScheme` role whose name is a key in `spec.colors`; `background` also sets `surfaceDim`/`surfaceBright` only
    when the skin doesn't), `internal fun skinTypography(skin: ResolvedSkin): Typography` (body font on body/label
    styles, display font and `titleWeight` on display/headline/title styles, every `fontSize` and `lineHeight` × `scale`),
    `internal fun skinShapes(corner: Dp): Shapes`, `internal fun skinTokens(skin: ResolvedSkin, scheme: ColorScheme, dark: Boolean): StyleTokens`
    (style `Custom`; `bevel` from `bevelHi/bevelLight/bevelShadow/bevelDark`; `softLight/softDark`; `edge` = `outline`;
    `titleStart/titleEnd/onTitle` from the `titleBar` recipe's fill and text, else `surfaceContainer`/`onSurface`).
- `ScrcpyViewerTheme`: when `theme.style == Custom && theme.skin != null`, pick `skin.dark` if `dark && !skin.dark.oneLook` else
  `skin.light`, build `ResolvedSkin`, provide `LocalSkin`, use `fromSkin` over `colorSchemeFor(theme.copy(style = Material, palette = Teal, pureBlack = false, neon = false), dark)`,
  `skinTypography`, `skinShapes`, `skinTokens`, no glow. Every `remember` keys on `theme` (not `theme.style`).
- Fonts: `SystemFont(family)` when `fontAvailable(family)`, else `FontFamily.Default`; cached per family name.

- [ ] **Step 1: Failing tests** (`ResolvedSkinTest`):
  - `MaterialBase matches the app's Teal scheme`: for each role in `MaterialBase.light` that is a `ColorScheme` role,
    `colorSchemeFor(AppTheme(), false)`'s color equals it; same for dark. On mismatch, change `MaterialBase` to the
    app's values (the app is the source of truth) and rerun Task 4 of sub-PR 1's contrast test.
  - `scheme takes the skin's roles`: Equalizer light → `primary == Color(0xFF5DFF86)`, `surface == Color(0xFF23252D)`,
    `error` == Teal's error.
  - `pill and square corners`: `skinShape(999.dp)` is `RoundedCornerShape(50)`; `skinShape(0.dp)` is `RectangleShape`.
  - `look merges states`: Equalizer `look(Button, setOf(Pressed))!!.offset == DpOffset(1.dp, 1.dp)` and
    `border!!.kind == BevelIn`; `look(Tooltip, emptySet()) == null`.
  - `typography scales and uses fonts`: Candy (`scale` 1.04) → `bodyMedium.fontSize == 14.sp * 1.04f`; with fonts
    unavailable the families are `FontFamily.Default`.
  - Scene test `theme follows style switches`: a scene whose `AppTheme` state goes Material → Custom(Equalizer) →
    Retro → Custom(Candy); after each, read `MaterialTheme.colorScheme.primary` and `currentStyle` and assert the
    expected value.
- [ ] **Step 2: Run, expect failure.** `./gradlew :core:ui:jvmTest --tests '*ResolvedSkinTest'`
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `./gradlew :core:ui:jvmTest`. Expected: PASS.
- [ ] **Step 5: Commit** — `feat(skins): resolve skins into the Compose theme`

### Task 3: Drawing a part

**Files:**
- Create: `core/ui/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/theme/skin/SkinDraw.kt`
- Create: `core/ui/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/theme/skin/SkinPatterns.kt`
- Modify: `StyleDecor.kt` (make `softLift`/`softInset` `internal`, taking colors instead of `StyleTokens`)
- Test: `core/ui/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/theme/skin/SkinDrawTest.kt`

**Interfaces:**
- Consumes: Task 2.
- Produces:
  - `@Composable fun Modifier.skinPart(look: PartLook, shape: Shape, defaultFill: Color?): Modifier` — order: graphics
    layer (`translationX/Y` from `offset`, brightness via a color-matrix `ColorFilter` on the layer), outer shadows
    (`dropShadow`), fill (`look.fill` or `defaultFill`) clipped to `shape`, inner shadows (`innerShadow`), border.
    Border kinds: `Outline` — `width` (default 1 dp), `color` (default `outline`), style `Solid`/`Dashed`/`Dotted`
    (path effect) or `Double` (two 1/3-width rings); `Bevel`/`BevelIn` — `drawBevel` with the skin's bevel tones;
    `Soft`/`SoftIn` — `softLift`/`softInset` with `softLight`/`softDark`; `None` — nothing.
  - `@Composable fun rememberPatternBrush(kind: PatternKind, color: Color, on: Color, size: Dp): ShaderBrush` — a
    repeating tile per kind: scanlines (1 px line every `size`), dither (2×2 checker of `color`/`on`, the existing
    `rememberDither` generalised), checker (`size`×`size` squares), dots (1 px dot every `size`), noise (16×16 seeded
    random tile, seed 7, so screenshots are stable). `ResolvedSkin` builds pattern brushes through a cache keyed on
    the pattern's values and the density.
  - `fun skinStates(enabled: Boolean, hovered: Boolean, pressed: Boolean, focused: Boolean, selected: Boolean = false, checked: Boolean = false): Set<SkinState>`.

- [ ] **Step 1: Failing tests** (`SkinDrawTest`, `ImageComposeScene` at density 1, 100×40 box):
  - `fill, gradient and pattern paint`: solid `#ff0000` → center pixel red; vertical gradient black→white → top row
    darker than bottom row; dither of black on white → two adjacent pixels differ.
  - `pill stays a stadium`: corner 999 on 100×24 → pixel (0,0) transparent and
    (12, 12) filled; on 300×200 → (0,0) transparent and (150, 100) filled.
  - `outline width and color`: 2 dp `#0000ff` outline → pixel (0, 20) blue, (3, 20) fill color.
  - `bevel reads the skin tones`: `Bevel` with `bevelHi` white and `bevelDark` black → top-left edge pixel white,
    bottom-right edge pixel black; `BevelIn` swaps them.
  - `offset and brightness never move layout`: a `skinPart` box with offset (5,5) inside a `Row` with a sibling —
    the sibling's bounds equal those without the offset.
  - `skinStates`: `skinStates(enabled = false, pressed = true, …) == setOf(Disabled)`; hovered+selected →
    `setOf(Hover, Selected)`.
- [ ] **Step 2: Run, expect failure.** `./gradlew :core:ui:jvmTest --tests '*SkinDrawTest'`
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `./gradlew :core:ui:jvmTest`. Expected: PASS (existing Soft and Retro tests unchanged).
- [ ] **Step 5: Commit** — `feat(skins): draw fills, patterns, borders and shadows`

### Task 4: Styled controls

**Files:**
- Modify: `core/ui/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/theme/StyledControls.kt`
- Test: `core/ui/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/theme/skin/SkinControlsTest.kt`

**Interfaces:**
- Consumes: Tasks 2–3.
- Custom branch per control, used only when `LocalSkin.current?.look(slot, …) != null`, else the Material branch:

| Control | Slot(s) | Default fill / text when the recipe leaves them out |
|---|---|---|
| `Button` | `button` | `primary` / `onPrimary` |
| `OutlinedButton` | `outlinedButton` | none / `primary` |
| `FilledTonalButton` | `tonalButton` | `secondaryContainer` / `onSecondaryContainer` |
| `TextButton` | `textButton` | none / `primary` |
| `Switch` | `switchTrack`, `switchThumb` | Material's track/thumb colors for the checked state |
| `Checkbox` | `checkbox` | Material's box colors |
| `OutlinedTextField` | `field` | `surface` / `onSurface` |
| `AlertDialog` | `dialog` | `surfaceContainerHigh` / `onSurface` |
| `FilterChip`, `AssistChip` | `chip` | Material's chip colors |

  States come from the control's `interactionSource` (`collectIsHoveredAsState`, `…Pressed…`, `…Focused…`),
  `enabled`, `selected`/`checked`, via `skinStates`. A recipe without a `disabled` state draws its normal look at
  Material's disabled alpha (0.38 content, 0.12 container). Text color goes through `LocalContentColor`; the part's
  `font` (or `"display"`) sets `LocalTextStyle`'s family. Shape: recipe corner → `skinShape`, else the control's
  `shape` parameter.

- [ ] **Step 1: Failing tests** (`SkinControlsTest`, scenes under `ScrcpyViewerTheme(AppTheme(style = Custom, skin = <Equalizer looks>))`, `LocalReduceMotion provides true`):
  - `button draws its recipe`: a `Button` → center pixel matches the gradient's middle (between `#626a7e` and
    `#3a3f4b`), text color `#eef1f6` read from `LocalContentColor` inside content.
  - `pressed button offsets without moving layout`: press via `interactionSource.emit(PressInteraction.Press)` →
    drawn content shifts 1 px; the button's layout bounds don't change.
  - `disabled without a disabled state dims`: a skin whose `button` has no `disabled` state; `enabled = false` →
    content color alpha 0.38.
  - `slot without a recipe draws Material`: a skin with no `checkbox` recipe → the checkbox's pixels equal those under
    `AppTheme(style = Material)` with the same scheme.
  - `switch checked uses switchThumb checked`: Equalizer, `checked = true` → thumb center near `#1f9a3c`…`#8dffa8`.
- [ ] **Step 2: Run, expect failure.** `./gradlew :core:ui:jvmTest --tests '*SkinControlsTest'`
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `./gradlew :core:ui:jvmTest`. Expected: PASS.
- [ ] **Step 5: Commit** — `feat(skins): skinned buttons, switch, checkbox, field, dialog and chips`

### Task 5: Decor, window, title bar and rail

**Files:**
- Modify: `core/ui/.../ui/theme/StyleDecor.kt`, `core/ui/.../ui/window/TitleBarColors.kt`, `core/ui/.../ui/window/AppWindow.kt`,
  `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/App.kt` (rail, ~320–365)
- Test: `core/ui/src/jvmTest/.../ui/theme/skin/SkinDecorTest.kt`; `core/ui/src/jvmTest/.../ui/window/TitleBarStyleTest.kt` (extend)

**Interfaces:**
- Consumes: Tasks 2–4.
- Custom branches:

| Modifier / place | Slot | Behavior |
|---|---|---|
| `styleRaised(shape, pressed)` | `card` | `skinPart(look(card, if (pressed) {Pressed} else {}))`; no recipe → nothing (as Material) |
| `styleSunken(shape)` | `field` | the `field` recipe's border and shadows only (no fill) |
| `stylePane(shape)` | `panel` | `skinPart(look(panel))` without fill when the recipe has none |
| `selectedRow(shape)` / `listRow(selected, shape)` | `listRow` | `listRow` recipe with `Selected` when selected; hover from a new optional `hovered: Boolean = false` param |
| `styleBackdrop(transparent)` | `window` | the `window` fill; a `transparent` or missing fill → `background` |
| `barColors(scheme, tokens, desktopBlur)` | `titleBar` | `background` = the recipe fill's first color (opaque: alpha forced to 1), `content` = text; the gradient itself is drawn by `AppWindow` behind the title bar |
| rail pill (`App.kt`) | `railItem` | `skinPart` with `Selected`/`Hover` states; no recipe → Material pill |
| rail background (`App.kt`) | `rail` | `skinPart(look(rail))` |

- [ ] **Step 1: Failing tests:**
  - `SkinDecorTest`: `selected row uses the selected recipe` (Equalizer → row fill `#0a120c`);
    `window falls back to background when transparent` (skin `window.fill = "transparent"` → backdrop pixel equals
    `background`); `pane without fill keeps the surface` (Equalizer panel → pixel equals the `Surface` color under it).
  - `TitleBarStyleTest`: add Custom with each sample skin and with Mainframe (`oneLook`) in dark — bar opaque, and
    Mainframe's light and dark bars equal.
- [ ] **Step 2: Run, expect failure.** `./gradlew :core:ui:jvmTest --tests '*SkinDecorTest' --tests '*TitleBarStyleTest'`
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `./gradlew :core:ui:jvmTest :composeApp:jvmTest`. Expected: PASS.
- [ ] **Step 5: Commit** — `feat(skins): skinned panes, rows, window, title bar and rail`

### Task 6: Call-site audit

**Files** (each gets the Custom decision below; no other change):

| File | Today | Under Custom (skin present) |
|---|---|---|
| `core/ui/.../ui/window/AppWindow.kt:137`, `ui/window/launch/LaunchPolicy.kt:84` | Glass desktop blur | no blur |
| `composeApp/.../ui/settings/AgentToolGroups.kt:440,482-493` | Soft sunken / Retro square / Material touch target | `checkbox` recipe corner; non-Material touch target |
| `composeApp/.../ui/settings/HelpDialog.kt:141-158`, `feature/devices/.../emulators/EmulatorSection.kt:809-819` | Retro square; non-Material `styleRaised` | `dialog` recipe via `skinPart`; else as Material |
| `composeApp/.../ui/tray/popup/TrayPopupWindow.kt:381,398`, `TrayPopupContent.kt:486`, `TrayPopupSections.kt:199` | `paneColor`, `material` flag | pane = `panel` fill or `surfaceContainer`; `material = false` |
| `feature/traces/.../TracesScreen.kt:394`; `feature/bugreport/.../ReportSidebar.kt:209,263`, `AppsScreen.kt:165`, `RawTextWindow.kt:843`, `AllServicesScreen.kt:192`; `feature/agent/.../AgentsScreen.kt:292,384`; `feature/devices/.../PresetsScreen.kt:309,339`, `DevicesScreen.kt:540,757` | `val material = currentStyle == Material` gates the Material highlight | `material = false` (rows draw through `listRow`/`selectedRow`, which Task 5 skins) |
| `feature/actions/.../ActionsScreen.kt:551,678` | `highlightContainer` only in Material | same as other non-Material styles |
| `feature/files/.../FileRow.kt:197-200,539` | Glass tint; Retro selection color | `listRow` `Selected` recipe fill, else `secondaryContainer` |
| `feature/logcat/.../LogcatTab.kt:221,313` | Soft colors; Retro branch | as Material |
| `feature/devices/.../SimpleDevicePane.kt:487-489`, `InfoCards.kt:487,597` | Material outline vs Retro sunken / radius | `styleSunken` (skins via Task 5); corner from `MaterialTheme.shapes` |
| `composeApp/.../Main.kt:503`, `SettingsViewModel.kt:432` | `fromName` | unchanged (telemetry reports `Custom`) |

- Test: one scene test per module touched isn't needed; instead extend `composeApp/.../ui/StylesScreenshotTest.kt`
  (Task 8) and run every module's tests.
- [ ] **Step 1: Write** the `NarrowWidthsTest` addition first: its `for (style in ThemeStyle.entries)` loop also runs
  Custom **with Equalizer** (an `AppTheme` built through `withSkin` on a repository in a temp dir). Run it — it
  passes or fails on today's code; record which.
- [ ] **Step 2: Change** each file per the table.
- [ ] **Step 3: Run** `./gradlew jvmTest`. Expected: PASS.
- [ ] **Step 4: Commit** — `feat(skins): Custom in every style-dependent screen`

### Task 7: Wiring

**Files:**
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/di/AppModule.kt` (`SkinRepository` singleton:
  `SkinRepository(dataDir.path.resolve("skins"), scope)`, `start()` called once at app start in `Main.kt`)
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/Main.kt` — collect `skins.entries`; one
  `val appTheme = remember(settings, skinEntries) { settings.appTheme.withSkin(skins, settings.customSkin) }`
  replacing every `settings.appTheme` there (lines 246, 301, 399, 410, 418, 425, 436, 446, 449).
- Modify: `composeApp/.../ui/settings/SettingsViewModel.kt` `setStyle` — choosing `Custom` while `customSkin == null`
  also sets `customSkin = BuiltinSkins.first.value` (spec decision 13).
- Modify: `StylePicker.kt` — the Custom tile's preview uses `theme.copy(style = Custom).withSkin(skins, customSkin ?: BuiltinSkins.first.value)`.
- Test: `composeApp/src/jvmTest/.../ui/settings/SettingsViewModelTest.kt` (or the existing VM test file), `FullGraphTest` (unchanged; must pass).

- [ ] **Step 1: Failing test:** `picking Custom the first time picks Equalizer` — `setStyle(Custom)` on fresh settings
  → `customSkin == "builtin:equalizer"`; set it to `"x.json"`, pick Retro then Custom → stays `"x.json"`.
- [ ] **Step 2: Run, expect failure.**
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `./gradlew :composeApp:jvmTest`. Expected: PASS, including `FullGraphTest`.
- [ ] **Step 5: Commit** — `feat(skins): load skins at start and pick Equalizer first`

### Task 8: Screenshots and hand check

**Files:**
- Modify: `composeApp/src/jvmTest/.../ui/StylesScreenshotTest.kt` — Devices screen and Settings › Appearance under each
  sample skin, light and dark (Mainframe once: one look), at 1000 dp; plus Equalizer at 360 dp.

- [ ] **Step 1: Add** the screenshot tests; run `./gradlew :composeApp:jvmTest -Pscreenshots --tests '*StylesScreenshotTest'`;
  read every new PNG; compare the existing wide renders before and after (they must match).
- [ ] **Step 2: Run** `./gradlew jvmTest`. Expected: PASS.
- [ ] **Step 3: Commit** — `test(skins): screenshots of the sample skins`
- [ ] **Step 4: Launch** for the user:
  `./gradlew :composeApp:run -PdevLabel="Custom skins 2a: drawing from skins"`, and list what to check (pick Custom,
  each sample, light/dark, Devices, Settings, a mirror window, Logcat).
- [ ] **Step 5: Open the sub-PR** into `feat/custom-skins`: `Custom skins 2a/5: drawing from skins`.
