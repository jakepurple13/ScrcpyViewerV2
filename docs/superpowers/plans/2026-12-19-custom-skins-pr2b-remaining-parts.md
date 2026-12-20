# Custom skins, sub-PR 2b: the remaining parts — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Under Style › Custom, the twelve slots 2a left on plain Material (`iconButton`, `radio`, `slider`, `tab`,
`segmented`, `menu`, `menuItem`, `tooltip`, `scrollbar`, `progress`, `badge`, `snackbar`) draw from the skin, raw
dialogs draw the `dialog` recipe, and surfaces under a `card`/`panel` recipe stop painting over its fill.

**Architecture:** Same as 2a: each part gets a drop-in replacement in `com.programmersbox.scrcpyviewer.ui.theme`
(`StyledControls.kt` pattern: same name and parameters as the Material control, so a call site only swaps its import).
The replacement draws the Material control unchanged unless `currentStyle == Custom && skinHas(slot)`; then it draws
through the 2a helpers (`skinLook`, `animatedLook`, `skinStates`, `Modifier.skinPart`, `skinFocusRing`,
`skinSlotModifier`). Scrollbars need no call-site change: the theme provides `LocalScrollbarStyle` from the skin.
The four sample skins gain recipes for every new slot so the change is visible.

**Tech Stack:** Kotlin, Compose Multiplatform 1.13.0 (Material 3), kotlin.test, `ImageComposeScene` scene tests.

**Spec:** `docs/superpowers/specs/2026-12-19-custom-style-skins-design.md` ("Recipe slots", "Rendering"). Previous
plan, for the helpers named here: `docs/superpowers/plans/2026-12-19-custom-skins-pr2-drawing.md`.

## Global Constraints

- Branch `feat/custom-skins-2b` off `feat/custom-skins` (at `f1f0e5af`, 2a merged); PR `Custom skins 2b/5: the remaining parts`
  into `feat/custom-skins`, merged on green CI.
- Gradle: `-Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process`; one Gradle run at a time.
- In Material, Glass, Soft and Retro every new replacement is exactly today's Material control (or today's code at
  that call site). Wide screenshot renders of the four built-in styles match before and after.
- Custom with no skin, or a skin without the slot's recipe, draws the Material control unchanged.
- States per slot (spec table): `iconButton` hover/pressed/focus/disabled; `tab`, `segmented`, `menuItem`
  hover/pressed/selected/focus/disabled; `radio` hover/checked/focus/disabled; `slider`, `progress`, `scrollbar`
  hover/pressed/disabled; `menu`, `tooltip`, `snackbar`, `badge`, `dialog` none.
- Recipes never set padding, size or touch target; offset and brightness never move layout (2a's `skinPart`).
- A recipe without a `disabled` state draws its normal look at 0.38 content / 0.12 container alpha (2a's `skinLook`
  `dimmed` flag).
- State changes animate as 2a's controls do (`animatedLook`, 200 ms fade); under `LocalReduceMotion` they snap.
- Repo `CLAUDE.md` UI rules apply: scene tests pass `motion`/`LocalReduceMotion` explicitly; 360/520/700/1000 dp.
- No `@Flaky` marks added.

## Slot meaning for parts that are not one box

The spec names the slots but not how a recipe maps onto multi-piece controls. Rulings:

| Slot | Recipe draws | `text` means | Nothing set → |
|---|---|---|---|
| `slider` | the thumb (fill, border, shadow, corner) | active track color | thumb `primary`, active `primary`, inactive `surfaceContainerHighest` |
| `progress` | the track (fill, border, corner; linear only) | indicator color | Material's colors |
| `scrollbar` | thumb: first color of `fill` (a gradient's first stop, a pattern's `color`), `corner` | — | `LocalScrollbarStyle` default; `hover` state's fill → `hoverColor` |
| `radio` | the outer ring box (fill, border, corner; default corner 999) | the inner dot color | Material's colors |
| `tab` | each tab; `selected` state is the current tab | label color | Material's tab; the indicator line is hidden when the recipe has a `selected` fill or border |
| `segmented` | each segment; `selected` state is the chosen one | label color | Material's segment |
| `menu` | the popup body | — | `surfaceContainer` |
| `menuItem` | each item; hover/pressed/selected | label color | Material's item |
| `tooltip`, `badge`, `snackbar` | the body | label color | `inverseSurface`/`inverseOnSurface`, `error`/`onError`, `inverseSurface`/`inverseOnSurface` |

## Review Focus

- An `IconButton` with caller colors (a red delete icon) under a skin with an `iconButton` recipe: the icon keeps the
  caller's content color; only the recipe's fill, border and shadow apply. Test in Task 1.
- A `menu` recipe with square corners and a shadow: no Material rounded surface, tonal tint or elevation shadow shows
  behind it (container transparent, `shadowElevation` 0, `tonalElevation` 0). Test in Task 4.
- Logcat, Bug report logcat and the mirror stage copy `LocalScrollbarStyle.current` and change only thickness: under a
  skin they keep the skin's colors and shape. Test in Task 5.
- A call site left on the Material import after this PR silently skips the skin. A test fails on any
  `import androidx.compose.material3.<moved control>` outside `core/ui/.../ui/theme/`. Test in Task 7.
- A tooltip shown while the skin changes on disk: the open tooltip re-reads `LocalSkin` and doesn't crash on a slot
  that just went away (recipe removed → Material look). Test in Task 4.

---

### Task 1: Icon buttons

**Files:**
- Modify: `core/ui/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/theme/StyledControls.kt` (add `IconButton`,
  `IconToggleButton`, `FilledIconButton`)
- Modify: `core/ui/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/theme/SkinControls.kt` (add `SkinnedIconButton`)
- Modify (import swap only): every file with `import androidx.compose.material3.IconButton`, `.IconToggleButton` or
  `.FilledIconButton` (48 files; list with `git grep -l -E '^import androidx\.compose\.material3\.(IconButton|IconToggleButton|FilledIconButton)$'`)
- Test: `core/ui/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/theme/skin/SkinIconButtonTest.kt`

**Interfaces:**
- Consumes (2a, `SkinControls.kt`): `skinHas(slot)`, `skinLook(slot, states): Pair<PartLook, Boolean>`,
  `animatedLook(look)`, `Modifier.skinFocusRing(slot, focused, shape)`, `skinStates(...)`, `Modifier.skinPart(look, shape, defaultFill)`,
  `skinShape(corner)`; `SkinTestSupport.kt` helpers for building a skinned theme in tests.
- Produces:
  - `fun IconButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, colors: IconButtonColors = IconButtonDefaults.iconButtonColors(), interactionSource: MutableInteractionSource? = null, shape: Shape = IconButtonDefaults.standardShape, content: @Composable () -> Unit)`
  - `fun IconToggleButton(checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier, enabled, colors: IconToggleButtonColors, interactionSource, shape, content)` — `checked` draws the `pressed` look
    (`iconButton` supports no `selected`/`checked` state; the parser drops them, so a held-down look is the only one).
  - `fun FilledIconButton(...)` — Material signature; Custom draws `iconButton` with default fill `primary`, text `onPrimary`.
  - `internal fun SkinnedIconButton(onClick, modifier, enabled, shape, source, defaultFill: Color?, defaultText: Color, callerContent: Color?, states: Set<SkinState> = emptySet(), content)` — 40 dp box (Material's
    `IconButtonDefaults` size), `skinPart` + `skinFocusRing`, `LocalContentColor` = caller's content color when given,
    else look `text` ?: `defaultText`.
- Parameter lists match the Material 3 version on the classpath: copy them from the Material source, don't guess.

- [ ] **Step 1: Failing tests** (`SkinIconButtonTest`, density 1, `LocalReduceMotion provides true`):
  - `icon button draws its recipe`: skin with `iconButton: {fill: "#ff0000", corner: 0}` → pixel (2, 2) of the
    40×40 button is red.
  - `no recipe draws Material`: skin without `iconButton` → pixels equal the same button under `AppTheme(style = Material)` with the same scheme.
  - `caller content color wins`: `colors = IconButtonDefaults.iconButtonColors(contentColor = Color.Red)`, recipe
    `text: "#00ff00"` → `LocalContentColor.current` read inside content is red.
  - `disabled without a disabled state dims`: `enabled = false` → content alpha 0.38.
  - `pressed offset keeps layout`: recipe `states.pressed.offset [2,2]`; press via `interactionSource.emit` → bounds unchanged.
  - `toggle checked uses pressed`: `IconToggleButton(checked = true)` with `states.pressed.fill "#0000ff"`, not pressed → center blue.
- [ ] **Step 2: Run, expect compile failure.** `./gradlew :core:ui:jvmTest --tests '*SkinIconButtonTest'`
- [ ] **Step 3: Implement** the three functions and `SkinnedIconButton`.
- [ ] **Step 4: Swap imports** in the 48 files (`androidx.compose.material3.X` → `com.programmersbox.scrcpyviewer.ui.theme.X`);
  files already in package `...ui.theme` need no import. Run `./gradlew compileKotlinJvm`.
- [ ] **Step 5: Run** `./gradlew :core:ui:jvmTest`. Expected: PASS.
- [ ] **Step 6: Commit** — `feat(skins): skinned icon buttons`

### Task 2: Radio and slider

**Files:**
- Modify: `StyledControls.kt` (add `RadioButton`, `Slider`), `SkinControls.kt` (add `SkinnedRadio`, `skinSliderColors`)
- Modify (import swap): the 1 `RadioButton` file and 2 `Slider` files (`git grep -l -E '^import androidx\.compose\.material3\.(RadioButton|Slider)$'`)
- Test: `core/ui/src/jvmTest/.../ui/theme/skin/SkinRadioSliderTest.kt`

**Interfaces:**
- Produces:
  - `fun RadioButton(selected: Boolean, onClick: (() -> Unit)?, modifier, enabled, colors: RadioButtonColors, interactionSource)` —
    Custom: a 20 dp ring box drawn by `skinPart` (default corner 999 → circle) in a 40 dp touch box (as Material),
    inner 10 dp dot in look `text` ?: `primary` when selected; dot scales 0→1 with `layoutSpring()`, snaps under reduce motion.
  - `fun Slider(value: Float, onValueChange: (Float) -> Unit, modifier, enabled, valueRange, steps, onValueChangeFinished, colors: SliderColors, interactionSource)` —
    Custom: Material `Slider` with `thumb = { Box(Modifier.size(20.dp).skinPart(look, …)) }` and colors from
    `skinSliderColors(look)`: active track = look `text` ?: `primary`, inactive `surfaceContainerHighest`. Hover and
    pressed from `interactionSource` (`collectIsDraggedAsState` counts as pressed).
- [ ] **Step 1: Failing tests:**
  - `radio ring draws recipe and dot`: recipe `{fill: "#ffffff", border: {kind: outline, color: "#000000", width: 2}, text: "#ff0000"}`,
    `selected = true` → ring edge pixel black, center red; `selected = false` → center white.
  - `radio without recipe is Material`: pixel-equal to the Material render.
  - `slider thumb and track`: recipe `{fill: "#00ff00", corner: 0, text: "#0000ff"}`, `value = 0.5f`, 200 dp wide →
    a pixel at 25 % width on the track line is blue; the thumb center is green; thumb corner pixel is filled (square).
  - `slider drag uses pressed`: `states.pressed.fill "#ff00ff"`, emit `DragInteraction.Start` → thumb center magenta.
- [ ] **Step 2: Run, expect failure.** `./gradlew :core:ui:jvmTest --tests '*SkinRadioSliderTest'`
- [ ] **Step 3: Implement; swap imports.**
- [ ] **Step 4: Run** `./gradlew :core:ui:jvmTest`. Expected: PASS.
- [ ] **Step 5: Commit** — `feat(skins): skinned radio buttons and sliders`

### Task 3: Tabs and segmented buttons

**Files:**
- Modify: `StyledControls.kt` (add `Tab`, `PrimaryTabRow`, `SegmentedButton`, `SingleChoiceSegmentedButtonRow`)
- Modify: `core/ui/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/common/AdaptiveSegmented.kt` if it imports
  the Material segmented controls (swap its imports)
- Modify (import swap): the `Tab`/`PrimaryTabRow` file and the 6 `SegmentedButton` / 5 `SingleChoiceSegmentedButtonRow` files
- Test: `core/ui/src/jvmTest/.../ui/theme/skin/SkinTabSegmentedTest.kt`

**Interfaces:**
- Produces:
  - `fun Tab(selected: Boolean, onClick: () -> Unit, modifier, enabled, text: (@Composable () -> Unit)?, icon: (@Composable () -> Unit)?, selectedContentColor, unselectedContentColor, interactionSource)` —
    Custom: Material `Tab` with `modifier.then(skinSlotModifier(Tab, skinStates(…, selected = selected), RectangleShape) ?: Modifier)`
    and content colors = look `text` when the recipe sets it.
  - `fun PrimaryTabRow(selectedTabIndex: Int, modifier, containerColor, contentColor, indicator, divider, tabs)` —
    Custom with a `tab` recipe whose `selected` state sets `fill` or `border`: `indicator = {}`, `containerColor = Color.Transparent`;
    otherwise passes through.
  - `fun SingleChoiceSegmentedButtonRow(modifier, space, content: @Composable SingleChoiceSegmentedButtonRowScope.() -> Unit)` — passthrough
    (kept so call sites import one package).
  - `fun SingleChoiceSegmentedButtonRowScope.SegmentedButton(selected, onClick, shape, modifier, enabled, colors, border, interactionSource, icon, label)` —
    Custom: Material `SegmentedButton` with `colors` all `Color.Transparent` containers, `border = BorderStroke(0.dp, Color.Transparent)`,
    `modifier.skinPart(look, shape)` where `shape` = the caller's `shape` (Material's position-aware
    `SegmentedButtonDefaults.itemShape`) unless the recipe sets `corner`, then `skinShape(corner)` for every segment;
    label color = look `text`. Hide the check icon only if the recipe has a `selected` state (`icon = {}`).
- [ ] **Step 1: Failing tests:**
  - `selected tab draws selected recipe and hides indicator`: 3 tabs, recipe `{states: {selected: {fill: "#ff0000"}}}` →
    tab 0 center red, tab 1 center not red, bottom 3 px of tab 0 contain no `primary` pixel.
  - `tab without selected fill keeps the indicator`: recipe `{text: "#00ff00"}` → indicator `primary` pixels present.
  - `segments keep position shapes`: 3 segments, recipe `{fill: "#0000ff"}` no corner → segment 0's top-left corner pixel
    transparent, its top-right corner pixel blue; recipe `corner: 0` → every corner pixel blue.
  - `segmented selected label color`: `states.selected.text "#ff00ff"` → `LocalContentColor` in selected label is magenta.
- [ ] **Step 2: Run, expect failure.** `./gradlew :core:ui:jvmTest --tests '*SkinTabSegmentedTest'`
- [ ] **Step 3: Implement; swap imports.**
- [ ] **Step 4: Run** `./gradlew :core:ui:jvmTest`, then the `AdaptiveSegmented` narrow tests. Expected: PASS.
- [ ] **Step 5: Commit** — `feat(skins): skinned tabs and segmented buttons`

### Task 4: Menus and tooltips

**Files:**
- Modify: `StyledControls.kt` (add `DropdownMenu`, `DropdownMenuItem`)
- Modify: `core/ui/.../ui/common/AdaptiveSegmented.kt` (`LabelTooltip` draws the `tooltip` recipe)
- Modify (import swap): the 36 `DropdownMenu`/`DropdownMenuItem` files
- Modify: inline tooltip bodies — every `TooltipArea(tooltip = { Surface(...) { Text(<one string>, ...) } })` becomes
  `tooltip = { LabelTooltip(<string>) }` (keep a caller's fixed shape by passing `shape`). Tooltips whose body is
  more than one text (rich tooltips) keep their code and wrap their `Surface` in `Modifier.then(skinSlotModifier(Tooltip, emptySet(), shape) ?: Modifier)`
  with `color = Color.Transparent` when it isn't null. Find them with `git grep -n -A3 'TooltipArea('`.
- Test: `core/ui/src/jvmTest/.../ui/theme/skin/SkinMenuTooltipTest.kt`

**Interfaces:**
- Produces:
  - `fun DropdownMenu(expanded: Boolean, onDismissRequest: () -> Unit, modifier, offset: DpOffset, scrollState, properties: PopupProperties, shape: Shape, containerColor: Color, tonalElevation: Dp, shadowElevation: Dp, border: BorderStroke?, content: @Composable ColumnScope.() -> Unit)` —
    Custom with a `menu` recipe: `containerColor = Color.Transparent`, `tonalElevation = 0.dp`, `shadowElevation = 0.dp`,
    `border = null`, `shape = skinShape(corner)` (else `MaterialTheme.shapes.extraSmall`), and
    `modifier = skinPart(look, shape, surfaceContainer).then(modifier)`. The recipe's own `shadow` draws instead.
  - `fun DropdownMenuItem(text, onClick, modifier, leadingIcon, trailingIcon, enabled, colors: MenuItemColors, contentPadding, interactionSource)` —
    Custom with a `menuItem` recipe: `skinSlotModifier(MenuItem, states)` on the item; text and icon colors = look `text`.
    Hover from `interactionSource`.
  - `LabelTooltip(label, shape)`: Custom with a `tooltip` recipe → `Box(Modifier.skinPart(look, shape, inverseSurface))`
    with text color look `text` ?: `inverseOnSurface`; else today's Surface.
- [ ] **Step 1: Failing tests:**
  - `menu draws recipe without Material surface`: recipe `menu {fill: "#ff0000", corner: 0}`, `expanded = true` in a
    scene → popup corner pixel (0,0) red (no rounded transparent corner), no grey shadow pixels outside its bounds.
  - `menu item hover`: `menuItem {states: {hover: {fill: "#0000ff"}}}`, emit `HoverInteraction.Enter` → item center blue.
  - `menu without recipe is Material`: pixel-equal to the Material render.
  - `tooltip draws recipe`: `tooltip {fill: "#00ff00", text: "#000000"}` → `LabelTooltip("Hi")` center pixel green,
    text color black.
  - `tooltip follows a skin swap`: a scene whose skin state drops the `tooltip` recipe after one frame → next frame
    draws `inverseSurface`, no exception.
- [ ] **Step 2: Run, expect failure.** `./gradlew :core:ui:jvmTest --tests '*SkinMenuTooltipTest'`
- [ ] **Step 3: Implement; swap imports; convert inline tooltip bodies.**
- [ ] **Step 4: Run** `./gradlew jvmTest`. Expected: PASS (wide renders unchanged; `LabelTooltip` in Material is the same Surface).
- [ ] **Step 5: Commit** — `feat(skins): skinned menus and tooltips`

### Task 5: Progress, scrollbars, badges, snackbars

**Files:**
- Modify: `StyledControls.kt` (add `CircularProgressIndicator` (determinate and indeterminate overloads),
  `LinearProgressIndicator` (both overloads), `Badge`, `SnackbarHost`)
- Modify: `core/ui/.../ui/theme/Theme.kt` — provide `LocalScrollbarStyle` under Custom with a `scrollbar` recipe
- Modify (import swap): 31 `CircularProgressIndicator`, 11 `LinearProgressIndicator`, 2 `Badge`, 8 `SnackbarHost` files
- Modify: `composeApp/.../ui/update/UpdateDialog.kt` `DownloadProgressBar` if it draws its own bar (use the styled one)
- Test: `core/ui/src/jvmTest/.../ui/theme/skin/SkinFeedbackTest.kt`

**Interfaces:**
- Produces:
  - Progress overloads with Material's parameters. Custom with a `progress` recipe: linear → track box drawn by
    `skinPart(look, shape)` (corner from recipe, else Material's) and indicator in look `text` ?: `primary`,
    `trackColor = Color.Transparent`; circular → `color` = look `text`, `trackColor` = first fill color (or Material's).
    Indeterminate keeps Material's animation; under reduce motion Material's own behavior stands (no change).
  - `fun Badge(modifier, containerColor, contentColor, content: (@Composable RowScope.() -> Unit)?)` — Custom with a
    `badge` recipe: Material `Badge` with transparent container, `modifier.skinPart(look, skinShape(corner ?: 999.dp), error)`,
    content color look `text` ?: `onError`. `BadgedBox` stays Material (it only places the badge).
  - `fun SnackbarHost(hostState: SnackbarHostState, modifier, snackbar: @Composable (SnackbarData) -> Unit = { SkinnedSnackbar(it) })` —
    `SkinnedSnackbar(data)` = Material `Snackbar(data)` under no recipe; with a `snackbar` recipe:
    `containerColor = Color.Transparent`, `modifier.skinPart(look, shape, inverseSurface)`, `contentColor` look `text`.
    Call sites that pass their own `snackbar` lambda keep it.
  - `internal fun skinScrollbarStyle(skin: ResolvedSkin, base: ScrollbarStyle): ScrollbarStyle?` — null without a
    `scrollbar` recipe; else `base.copy(unhoverColor = <normal fill first color>, hoverColor = <hover fill first color, else normal at full alpha>, shape = skinShape(corner) ?: base.shape)`.
    `ScrcpyViewerTheme` provides it through `LocalScrollbarStyle`. Thickness and durations stay `base`'s.
- [ ] **Step 1: Failing tests:**
  - `linear progress track and indicator`: recipe `{fill: "#000000", text: "#00ff00", corner: 0}`, `progress = { 0.5f }`,
    200×8 → pixel (50, 4) green, (150, 4) black, (0, 0) black (square).
  - `circular progress uses text`: recipe `{text: "#ff0000"}`, `progress = { 1f }` → a pixel on the ring is red.
  - `scrollbar style from skin`: `skinScrollbarStyle` for `{fill: {gradient: ["#ff0000", "#0000ff"]}, corner: 0, states: {hover: {fill: "#00ff00"}}}` →
    `unhoverColor == Color.Red`, `hoverColor == Color.Green`, `shape == RectangleShape`; no recipe → null.
  - `scrollbar copy keeps skin colors`: inside the skinned theme, `LocalScrollbarStyle.current.copy(thickness = 12.dp).unhoverColor == Color.Red`
    (the Logcat/mirror-stage pattern).
  - `badge and snackbar draw recipe`: `badge {fill: "#0000ff"}` → badge center blue; `snackbar {fill: "#ff00ff"}` with
    one shown message → snackbar center magenta.
- [ ] **Step 2: Run, expect failure.** `./gradlew :core:ui:jvmTest --tests '*SkinFeedbackTest'`
- [ ] **Step 3: Implement; swap imports.**
- [ ] **Step 4: Run** `./gradlew jvmTest`. Expected: PASS.
- [ ] **Step 5: Commit** — `feat(skins): skinned progress, scrollbars, badges and snackbars`

### Task 6: Dialog surfaces and card/panel fills

**Files:**
- Modify: `StyledControls.kt` — add `DialogSurface`, factored from `HelpDialog.kt:141-165` / `EmulatorSection.kt:809-826`
  (the `skinDialog` pattern), and `skinFillOr`.
- Modify: `HelpDialog.kt`, `EmulatorSection.kt` (use `DialogSurface`); the other 8 raw-`Dialog` files
  (`OnboardingDialog.kt`, `PrivacyPromptDialog.kt`, `UpdateDialog.kt`, `ActionsIntroDialog.kt`, `TemplatePicker.kt`,
  `TakeReportDialog.kt`, `PairingDialogMotion.kt`, `RecordTraceDialog.kt`): their outer `Surface` becomes `DialogSurface`.
- Modify: the `Surface`s carrying `stylePane`/`styleRaised` — `SettingsDetailPane.kt:41`, `TrayPopupContent.kt:225`,
  `TrayPopupWindow.kt:382`, `InfoCards.kt:484`, `StylePicker.kt:208,226`: `color = skinFillOr(slot, <today's color>)`.
- Test: `core/ui/src/jvmTest/.../ui/theme/skin/SkinSurfacesTest.kt`

**Interfaces:**
- Produces:
  - `fun DialogSurface(modifier: Modifier = Modifier, shape: Shape = styledCorner(28.dp), content: @Composable () -> Unit)` —
    exactly HelpDialog's current behavior: skin `dialog` recipe via `skinSlotModifier(Dialog, emptySet(), shape, surfaceContainerHigh)`
    with a transparent Surface; else Material (tonal elevation 6 dp) or `styleRaised` in Glass/Soft/Retro. Each dialog
    passes the shape it uses today, so built-in styles render the same.
  - `@Composable fun skinFillOr(slot: SkinSlot, color: Color): Color` — `Color.Transparent` when Custom, the skin has a
    `slot` recipe, and that recipe's normal look has a `fill`; else `color`.
- [ ] **Step 1: Failing tests:**
  - `dialog surface draws recipe`: `dialog {fill: "#ff0000", corner: 0}` → center red, corner (0,0) red.
  - `dialog surface in Retro unchanged`: pixel-equal to today's HelpDialog surface in Retro (render the old inline
    code in the test as the reference).
  - `skinFillOr`: card recipe with fill → `Transparent`; card recipe without fill (border only) → the given color;
    Material → the given color.
  - `pane recipe fill shows through`: `Surface(Modifier.stylePane(shape), color = skinFillOr(Panel, Color.White))` with
    `panel {fill: "#0000ff"}` → center blue.
- [ ] **Step 2: Run, expect failure.** `./gradlew :core:ui:jvmTest --tests '*SkinSurfacesTest'`
- [ ] **Step 3: Implement; convert the files listed.**
- [ ] **Step 4: Run** `./gradlew jvmTest`. Expected: PASS.
- [ ] **Step 5: Commit** — `feat(skins): skinned dialog surfaces and card/panel fills`

### Task 7: Import guard and sample skin recipes

**Files:**
- Create: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/StyledImportsTest.kt`
- Modify: `core/common/src/jvmMain/resources/skins/builtin/{equalizer,brutal,candy,mainframe}.json` and the copies in
  `docs/superpowers/specs/2026-12-19-custom-style-skins/` (keep them identical)
- Test: `core/common/src/jvmTest/.../skins/SkinContrastTest.kt` (existing; must pass for the new recipes)

**Interfaces:**
- `StyledImportsTest`: walks every `*/src/jvmMain/**/*.kt` from the repo root (`File("..")` from `composeApp`), and
  fails listing `file:line` for any `import androidx.compose.material3.(IconButton|IconToggleButton|FilledIconButton|RadioButton|Slider|Tab|PrimaryTabRow|SegmentedButton|SingleChoiceSegmentedButtonRow|DropdownMenu|DropdownMenuItem|CircularProgressIndicator|LinearProgressIndicator|Badge|SnackbarHost|Button|OutlinedButton|FilledTonalButton|TextButton|Switch|Checkbox|OutlinedTextField|AlertDialog|FilterChip|AssistChip)`
  outside `core/ui/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/theme/`. (Fully qualified
  `androidx.compose.material3.X(` calls inside `ui/theme` are the wrappers themselves and are allowed.)
- Sample recipes — each built from the skin's existing look (same tokens, borders and corners), so the parts match:

| Skin | iconButton | menu / menuItem | tab, segmented | slider / progress / scrollbar | tooltip, snackbar, badge, radio |
|---|---|---|---|---|---|
| Equalizer | `textButton`-like: no fill, `hover` fill `$surfaceContainerHigh`, `pressed` `bevelIn` + offset [1,1] | `panel` fill + `bevel`, corner 0; item `hover`/`selected` = `listRow`'s | its `chip` recipe | thumb = `button`'s gradient + `bevel`, text `$primary`; progress fill `$lcd` + `bevelIn`, text `$primary`; scrollbar `$surfaceContainerHigh`, hover `$primary`, corner 0 | `$lcd` + `bevelIn`, text `$primary`, corner 0; radio `$lcd` + `bevelIn`, text `$primary` |
| Brutal | 2 px outline, `hover` offset [-1,-1] + shadow 3,3 like `button` | fill `$surface`, 2 px outline, shadow 4,4 `$outline`, corner 0; item `hover` fill `$secondaryContainer` | its `chip` recipe | thumb `$primary` square 2 px outline; progress 2 px outline fill `$surface` text `$primary`; scrollbar `$onSurface` corner 0 | fill `$onSurface`, text `$surface`, 2 px outline, corner 0 |
| Candy | `soft`, corner 999, `pressed` `softIn` | `$surface`, `soft`, corner 18; item `hover` `softIn`, text `$primary` | its `chip` recipe | thumb `button`'s gradient corner 999; progress `softIn` text `$primary`; scrollbar `$primary/60`, hover `$primary` | `$surface` + `soft`, corner 999, text `$primary` |
| Mainframe | no fill, `hover` fill `$surfaceContainerHigh`, `pressed` fill `#ffffff` | fill `#000000`, outline `$outline`, corner 0; item `hover` fill `$primary` text `$onPrimary` | its `chip` recipe | thumb `$primary` square; progress outline `$outline` text `$primary`; scrollbar `$primary` corner 0 | fill `#000000`, outline `$primary`, text `$primary`, corner 0 |

- [ ] **Step 1: Write `StyledImportsTest`; run it.** `./gradlew :composeApp:jvmTest --tests '*StyledImportsTest'`.
  Expected: PASS (Tasks 1–6 moved every site). A failure names a missed file: swap its import.
- [ ] **Step 2: Add the recipes;** run `./gradlew :core:common:jvmTest --tests 'com.programmersbox.scrcpyviewer.skins.*'`.
  Expected: PASS, including contrast checks (fix a failing color in the recipe, never the check).
- [ ] **Step 3: Commit** — `feat(skins): sample skins draw every part; guard Material imports`

### Task 8: "All parts" screenshots, narrow check, hand check, PR

**Files:**
- Modify: `composeApp/src/jvmTest/.../ui/StylesScreenshotTest.kt` — an "All parts" sheet (one of each control from
  Tasks 1–6 and 2a, normal + selected/checked + disabled, an open menu, a tooltip, a snackbar, determinate progress)
  under each sample skin, light and dark (Mainframe once), at 1000 dp and at 360 dp.
- Modify: `composeApp/src/jvmTest/.../ui/NarrowWidthsTest.kt` — no new screen; confirm the Custom/Equalizer pass still
  holds with the new recipes.

- [ ] **Step 1: Add** the screenshot tests; run `./gradlew :composeApp:jvmTest -Pscreenshots --tests '*StylesScreenshotTest'`;
  read every new PNG; compare the four built-in styles' existing wide renders before and after (must match).
- [ ] **Step 2: Run** `./gradlew jvmTest`. Expected: PASS.
- [ ] **Step 3: Commit** — `test(skins): All parts screenshots`
- [ ] **Step 4: Launch** for the user: `./gradlew :composeApp:run -PdevLabel="Custom skins 2b: remaining parts"`. Check
  list: each sample skin; ⋮ menus on Devices; tooltips on rail and toolbar; Settings tabs/segmented rows and sliders;
  Logcat scrollbar; a mirror window's side panel; Update/Onboarding dialogs; a snackbar (copy a path in Files).
- [ ] **Step 5: Open the sub-PR** into `feat/custom-skins`: `Custom skins 2b/5: the remaining parts`.

## Not in this PR

- The 2a "deferred minors" named in project notes were never written down; none are planned here. Add any the user
  names as a task before Task 8.
- Settings skin picker (3), editor window (4), Save this look (5).
