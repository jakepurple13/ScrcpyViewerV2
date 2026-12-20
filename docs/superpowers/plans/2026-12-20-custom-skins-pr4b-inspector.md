# Custom skins sub-PR 4b: inspector, Colors & type, preview picking, Devices screen Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Finish the skin editor so a skin can be made by pointing and clicking. This adds:
- an inspector for the picked part and state;
- a Colors & type page;
- hovering and clicking parts in the preview, plus forcing a state;
- a "Devices screen" preview;
- contrast dots in the parts list;
- one undo step per slider drag.

**Architecture:** The inspector never edits text. It edits a `SkinFile` through pure functions in `SkinEdits.kt`. The view model encodes the result with `SkinJson.encode`, so the code view and preview follow at once, and each drag is one undo step. Picking in the preview works through tags: every sample part in the preview carries a `Modifier.skinTag(slot, state)` that reports its bounds to a registry. The preview's existing pointer overlay hit-tests that registry to outline, name and pick. Forcing a state is a new composition local in `:core:ui` that the styled controls merge into their states, and it is provided only inside the preview.

**Tech Stack:** Kotlin, Compose Multiplatform 1.13 desktop (Material 3), Koin, kotlin.test with `ImageComposeScene`.

**Spec:** `docs/superpowers/specs/2026-12-19-custom-style-skins-design.md`, sections "The skin editor window" (Parts list, Preview, Inspector, Undo/Redo, Save, Window sizes), "The skin file", "Values", "Recipe slots" (states per slot) and "Safety". Mockup: `docs/superpowers/specs/2026-12-19-custom-style-skins/mockup/editor.html`. Built on sub-PR 4a (PR #172, merged as 7d2f1a15).

Branch: `feat/custom-skins-4b` from `feat/custom-skins` (7d2f1a15). The PR targets `feat/custom-skins`.

## Global Constraints

- **Build and imports:**
  - Every Gradle run uses `./gradlew -Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process …`, one run at a time.
  - Styled controls come from `com.programmersbox.scrcpyviewer.ui.theme` (`StyledImportsTest`). No AWT (`NoAwtToolkitTest`).
- **Built-in styles unchanged:**
  - Built-in styles draw exactly as before. Wide renders under Material, Glass, Soft and Retro stay byte-identical.
  - The new forced-state local defaults to null, so it changes nothing outside the preview.
- **Editor chrome stays Material:** the editor's chrome, inspector included, always draws in Material with the user's palette and mode. Only the preview wears the draft skin.
- **Repo `CLAUDE.md`, "UI must work at every window size":**
  - The editor must work at 360, 520, 700, 1000 and 1100 dp.
  - Size and position changes use `layoutSpring()`.
  - Read `LocalReduceMotion`, and pass motion explicitly in tests.
  - Window-sized content follows a drag in the same frame.
  - `PriorityBar` items hold no menus or effects.
- **Inspector copy (verbatim):**
  - Section labels: `Fill`, `Text`, `Border`, `Corner`, `Shadow`, `Nudge`, `Brightness`, `Font`.
  - Fill kinds: `None`, `Color`, `Gradient`, `Pattern`.
  - Border kinds: `None`, `Outline`, `Bevel`, `Bevel in`, `Soft`, `Soft in`.
  - Line styles: `Solid`, `Dashed`, `Dotted`, `Double`.
  - Pattern kinds: `Scanlines`, `Dither`, `Checker`, `Dots`, `Noise`.
  - Corner has a `Pill` switch (writes 999).
  - A value the skin doesn't set shows its inherited value dimmed, with the label `inherited`. A set value shows `Reset`.
  - The state row: `Normal` plus the slot's supported states (`SkinSlot.states`, in enum order): `Hover`, `Pressed`, `Selected`, `Checked`, `Focus`, `Disabled`.
  - The color control offers the skin's tokens (every name in the resolved `colors`) or `Custom` (hex `#RRGGBB`), plus `Opacity` 0–100 %. A token at less than 100 % writes `$name/NN`. A custom color at less than 100 % writes `#RRGGBBAA`.
- **Colors & type copy:**
  - Headings: `Colors`, `Type`.
  - When previewing Dark, colors edit `dark.colors`. A skin with no `dark` block shows `Add dark colors`, which copies the current colors into `dark.colors`.
  - `Add color` (name field, then a color).
  - `Palette from one hue` (a hue slider 0–360 and `Apply`).
  - Fonts: `Body font` and `Display font`, from installed families (`systemFontFamilies()`) plus `App default`.
  - `Title weight` 100–900 in steps of 100. `Scale` 0.90–1.15. `Default corner` 0–32 dp.
- **Preview hover label:** the slot's JSON name, plus ` · <State>` when the tag has a state. Clicking picks that slot and state.
- **Preview modes:** `All parts` and `Devices screen`, a toolbar segmented control. Below 700 dp it folds into ⋮ like Light/Dark.
- **Forced state:** under the inspector's state row, `Show in preview` (a switch, on by default) forces the picked slot and state in the preview.
- **Unknown entries note:** when the draft has parser notes (unknown keys or slots), the inspector shows `Changes here rewrite the file and drop <n> unknown entries. See Code.`. Inspector edits re-encode with `SkinJson.encode`.
- **Inspector off:** while `state.error != null` the inspector shows `Fix the code error to use the inspector.` and no controls. For a sample (`readOnly`) every control is disabled.
- **Undo:** one step per slider drag (`onValueChangeFinished` ends the gesture). Every other inspector change is one step. Typing in code keeps 4a's one step per pause.
- **Save:** writes `SkinJson.encode(file)` when the draft parses with no notes, and the text as typed otherwise (so unknown entries are never lost by saving). Ruling: the spec's "pretty JSON" holds whenever nothing would be lost.
- **Window sizes (spec):**
  - At 1100 dp and up: parts list | preview | inspector (320 dp), with Code under the preview.
  - 840–1099: preview | inspector, with the parts list folded into the inspector's own `Part` dropdown at its top. 4a's dropdown moves there.
  - Under 840: the inspector moves under the preview, and an `Inspect` / `Code` segmented switch replaces the toolbar's Code button.
  - Shape switches glide (4a's `LayoutFlips`).
- **Contrast dots:**
  - The parts list shows a small `error`-colored dot on a slot row when `contrastWarnings(spec)` holds a check for that slot (`ContrastCheck.slot`). Use the light spec, or the dark one when previewing Dark.
  - `Colors & type` gets a dot when any check fails.
  - The dot's tooltip is `<check label>: <ratio>:1, needs <needed>:1`.

## Review Focus

1. **Undo across a drag:** dragging Corner from 4 to 20 and pressing ⌘Z once returns to 4, not 19. (Task 1 `dragIsOneUndoStep`; Task 4 `cornerDragUndoesInOneStep`.)
2. **Reset on a state with nothing else:** a state variant whose only field is reset disappears from the file. The `states` entry goes, and an empty `components.<slot>` goes too. The file never keeps `"hover": {}`. (Task 1 `resetLastFieldRemovesEmptyState`, `resetLastFieldRemovesEmptySlot`.)
3. **Inspector edit with unknown entries:** the inspector edits a draft that has unknown keys. The note shows before the edit. After the edit the unknown key is gone from the text, but Save of an untouched draft with notes keeps it. (Task 1 `saveKeepsTextWhenNotes`; Task 4 `unknownEntriesNoteShows`.)
4. **Removing a color still in use:** a color token the inspector set (`$lcd`) is removed from Colors. The preview keeps drawing (an unknown token resolves to null, so the part falls back to inherited). The parts list and inspector don't crash. (Task 5 `removingUsedTokenKeepsPreview`.)
5. **Forced state reaching the main window:** the forced state must never leak out of the preview. A styled control outside the preview never sees `LocalForcedSkinState`. (Task 2 `forcedStateOnlyInsideProvider`.)

---

### Task 1: Structured edits and gesture undo in the view model

**Files:**
- Create: `feature/skins/src/jvmMain/.../skins/editor/SkinEdits.kt`
- Modify: `feature/skins/src/jvmMain/.../skins/editor/SkinEditorViewModel.kt`
- Test: `feature/skins/src/jvmTest/.../skins/editor/SkinEditsTest.kt`, plus additions to `SkinEditorViewModelTest.kt`

**Interfaces:**
- Produces, in `SkinEdits.kt` (pure functions):
  - `enum class RecipeField { Fill, Text, Border, Corner, Shadow, Offset, Brightness, Font }`
  - `fun SkinFile.recipeAt(slot: SkinSlot, state: SkinState?): Recipe` returns the skin's own layer only: `components[slot]`, or its `states[state]` when `state != null`. It is an empty `Recipe()` when unset.
  - `fun SkinFile.withRecipe(slot: SkinSlot, state: SkinState?, recipe: Recipe): SkinFile` drops an empty state and an empty slot (Review Focus 2).
  - `fun SkinFile.resetField(slot: SkinSlot, state: SkinState?, field: RecipeField): SkinFile`
  - `fun SkinFile.withColor(name: String, value: SkinColor?, dark: Boolean): SkinFile` (null removes it), `fun SkinFile.withDarkColorsAdded(): SkinFile`, `fun SkinFile.withType(type: SkinType): SkinFile`, `fun SkinFile.withCorner(corner: Float?): SkinFile`
  - `fun paletteFromHue(hue: Float, dark: Boolean): Map<String, SkinColor>` builds the Material roles from `generateScheme(PaletteSeed(hue, chroma = 0.12f, tertiaryHue = hue + 60f), dark)` (`:core:ui` `Palettes.kt`) as hex. It uses only the role names in `MaterialBase.light`.
  - `fun inheritedRecipe(file: SkinFile, slot: SkinSlot, state: SkinState?, dark: Boolean, lookup: (String) -> SkinFile?): Recipe?` gives what the slot would draw without the skin's own layer. Resolve `file.copy(components = file.components - slot)` with `SkinResolver` and take `recipes[slot]`, with `states[state]` overlaid. It returns null when that doesn't resolve.
- Produces, in the view model:
  - `val file: SkinFile?` in `SkinEditorState`: the last parsed draft. `val notes: List<String>` holds the parser notes.
  - `fun editFile(file: SkinFile, gesture: Any? = null)`. Each call re-encodes with `SkinJson.encode`, sets `text`, and resolves at once (no 300 ms pause). Calls with the same non-null `gesture` coalesce into one undo step until `endGesture()` or a call with a different gesture. A null gesture is one step per call. It is refused while `readOnly` or `error != null`.
  - `fun endGesture()`.
  - `pick(part)` stays as is. `SkinPart.Slot` gains `state: SkinState? = null`.
  - `val forcePreview: Boolean` (default true) and `fun toggleForcePreview()`.
  - `val previewMode: PreviewMode` (`enum class PreviewMode { AllParts, DevicesScreen }`) and `fun setPreviewMode(mode)`.
- Save rule: `save()` writes `SkinJson.encode(file)` when `notes.isEmpty()` and `file != null`. Otherwise it writes the text as is.

- [ ] **Step 1: Write the failing tests.**
  - `withRecipeSetsStateVariant`: setting `Recipe(corner = 8f)` at `Button`/`Hover` gives `components[Button].states[Hover].corner == 8f`.
  - `resetLastFieldRemovesEmptyState`.
  - `resetLastFieldRemovesEmptySlot`.
  - `withColorDarkCreatesDarkBlock`.
  - `withColorNullRemoves`.
  - `paletteFromHueHasEveryMaterialRole`: the keys equal `MaterialBase.light.keys`, and every value is a `SkinColor.Hex`.
  - `inheritedRecipeComesFromParent`: a child extends a parent whose `button` fill is `#112233`, and the child's own `button` fill is `#ff0000`. `inheritedRecipe(child, Button, null, …)?.fill` is the parent's.
  - `dragIsOneUndoStep`: `editFile(f1, "corner")`, `editFile(f2, "corner")`, `editFile(f3, "corner")`, `endGesture()`, then `undo()` gives the text from before f1.
  - `nullGestureEachStep`.
  - `editFileRefusedWhileError`.
  - `editFileRefusedReadOnly`.
  - `saveWritesCanonicalWhenNoNotes`: the saved file equals `SkinJson.encode(file)`.
  - `saveKeepsTextWhenNotes`: a draft with `"zzz": 1` saves byte-identical.
  - `editFileUpdatesLooksImmediately`: no virtual time is advanced.
- [ ] **Step 2: Run; they fail.** Run `:feature:skins:jvmTest --tests '*SkinEdits*' --tests '*SkinEditorViewModelTest*'`.
- [ ] **Step 3: Implement.** `:feature:skins` already depends on `:core:ui`, for `generateScheme`.
- [ ] **Step 4: Run; they pass.**
- [ ] **Step 5: Commit** `feat(skins): structured skin edits and one undo step per drag`.

### Task 2: Forced state, part tags and picking in the preview

**Files:**
- Modify: `core/ui/src/jvmMain/.../ui/theme/SkinControls.kt`. Add `val LocalForcedSkinState = staticCompositionLocalOf<Pair<SkinSlot, SkinState>?> { null }`. Merge it in `skinLook` and in every direct `skin.look(` call (`SkinControls.kt` switch track and thumb, scrollbar; `SkinScheme.kt` title bar). Find them all with `grep -rn "skin.look(\|\.look(" core/ui/src/jvmMain`.
  - When the pair's slot matches, the state joins the set. `Disabled` replaces the set, as `skinStates` does.
- Create: `feature/skins/src/jvmMain/.../ui/skins/editor/PartTags.kt`
- Modify: `AllPartsSheet.kt` (tag every sample part), `SkinPreview.kt` (hover outline and label, click to pick, provide the forced state).
- Test: `core/ui/src/jvmTest/.../ui/theme/ForcedSkinStateTest.kt`, `feature/skins/src/jvmTest/.../ui/skins/editor/PartTagsTest.kt`, plus additions to `SkinPreviewTest.kt`.

**Interfaces:**
- Produces:
  - `class PartTags`, a snapshot-state list of `PartTag(slot: SkinSlot, state: SkinState?, bounds: Rect)` in the preview's own coordinates.
  - `fun PartTags.at(point: Offset): PartTag?` returns the smallest-area tag containing the point.
  - `val LocalPartTags = staticCompositionLocalOf<PartTags?> { null }`.
  - `fun Modifier.skinTag(slot: SkinSlot, state: SkinState? = null): Modifier` reports bounds via `onGloballyPositioned` relative to the preview root, only when `LocalPartTags.current != null`, and removes itself on dispose. With no registry it is a no-op, which keeps the screenshot test byte-identical.
- `SkinPreview` gains parameters:
  - `picked: SkinPart`, `force: Boolean`, `onPick: (SkinPart.Slot) -> Unit`, `mode: PreviewMode`.
  - It provides `LocalPartTags` and, when `force` and `picked` is a slot with a state, `LocalForcedSkinState`.
  - The overlay (4a) now reads hover moves into a hovered tag. It draws a 2 dp `primary` outline (chrome color, drawn above the sheet) and a label chip with the hover label copy. A press picks `SkinPart.Slot(tag.slot, tag.state)`.
  - The picked tag keeps a 1 dp outline.
  - Scroll still passes through.
- `AllPartsSheet` tags every part with its slot, and with its state where the sample shows one. For example, the Disabled button gets `skinTag(Button, Disabled)`, the selected tab `skinTag(Tab, Selected)`, and an on switch `skinTag(SwitchTrack, Checked)`.

- [ ] **Step 1: Write the failing tests.**
  - `forcedStateAppliesToMatchingSlotOnly`: under `LocalForcedSkinState = Button to Hover`, a styled Button draws its hover fill. An OutlinedButton is unchanged.
  - `forcedStateOnlyInsideProvider`.
  - `nullForcedStateChangesNothing`: renders are pixel-equal with and without a provider of null.
  - `tagsSmallestWins`.
  - `hoverShowsLabel`: hovering the sheet's disabled button shows `button · Disabled`.
  - `clickPicksSlotAndState`.
  - `clicksStillNeverAct`: 4a's guard keeps passing.
  - `pickedStateIsForcedInPreview`.
- [ ] **Step 2: Run; they fail.** Run `:core:ui:jvmTest --tests '*ForcedSkinState*'` and `:feature:skins:jvmTest`.
- [ ] **Step 3: Implement.** Before and after, run `:composeApp:jvmTest -Pscreenshots --tests '*StylesScreenshotTest*'`. Every `styles-*` PNG must be `cmp`-identical.
- [ ] **Step 4: Run; they pass.**
- [ ] **Step 5: Commit** `feat(skins): hover, pick and force states in the editor preview`.

### Task 3: Color control and the inspector's building blocks

**Files:**
- Create: `feature/skins/src/jvmMain/.../ui/skins/editor/inspector/ColorField.kt` and `InspectorRows.kt`
- Test: `feature/skins/src/jvmTest/.../ui/skins/editor/inspector/ColorFieldTest.kt`

**Interfaces:**
- Produces:
  - `@Composable fun ColorField(value: SkinColor?, inherited: Long?, tokens: Map<String, Long>, enabled: Boolean, onChange: (SkinColor?) -> Unit, modifier: Modifier = Modifier)`.
    - It shows a swatch, then either the token name or the hex, then `Opacity`.
    - A ▾ menu lists the tokens (swatch and name), then `Custom`.
    - `Custom` shows a hex text field that accepts `#RRGGBB` on Enter or focus loss. Bad input stays red and isn't sent.
    - Null `value` shows the inherited swatch dimmed, with `inherited`.
    - `Reset` sends null.
  - `fun colorWithOpacity(color: SkinColor, percent: Int): SkinColor` returns a Token at `alphaPercent`, or a Hex with alpha. At 100 the alpha is dropped.
  - `@Composable fun InspectorRow(label: String, set: Boolean, onReset: () -> Unit, content: @Composable () -> Unit)` uses `AdaptiveRow` (`:core:ui`). `Reset` shows only when `set`; otherwise `inherited` shows.
  - `@Composable fun DpSlider(value: Float?, inherited: Float, range: ClosedFloatingPointRange<Float>, steps: Int, enabled: Boolean, onChange: (Float) -> Unit, onDone: () -> Unit)`. `onDone` maps to `onValueChangeFinished`, which ends the gesture.

- [ ] **Step 1: Write the failing tests.**
  - `colorWithOpacityToken`: `colorWithOpacity(Token("lcd"), 40) == Token("lcd", 40)`.
  - `colorWithOpacityHex`: `#112233` at 50 gives `Hex(0x80112233)`.
  - `fullOpacityDropsAlpha`.
  - `pickingTokenSendsToken`.
  - `badHexNotSent`.
  - `inheritedShowsLabel`.
  - `resetSendsNull`.
  - `disabledRefusesInput`.
- [ ] **Step 2: Run; they fail.**
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run; they pass.**
- [ ] **Step 5: Commit** `feat(skins): inspector color field and rows`.

### Task 4: The slot inspector

**Files:**
- Create: `feature/skins/src/jvmMain/.../ui/skins/editor/inspector/SlotInspector.kt`
- Test: `feature/skins/src/jvmTest/.../ui/skins/editor/inspector/SlotInspectorTest.kt`

**Interfaces:**
- Consumes: Task 1 (`recipeAt`, `withRecipe`, `resetField`, `inheritedRecipe`, `editFile`, `endGesture`, `SkinPart.Slot(slot, state)`) and Task 3 (`ColorField`, `InspectorRow`, `DpSlider`).
- Produces: `@Composable fun SlotInspector(state: SkinEditorState, lookup: (String) -> SkinFile?, onEdit: (SkinFile, Any?) -> Unit, onDone: () -> Unit, onPickState: (SkinState?) -> Unit, onToggleForce: () -> Unit, modifier: Modifier = Modifier)`.
- Layout, top to bottom:
  1. The state row (Global Constraints).
  2. `Show in preview`.
  3. The unknown-entries note, or the code-error notice.
  4. Then, one row each:
     - **Fill:** kind segmented control. Color shows a `ColorField`. Gradient shows two `ColorField`s plus an `Angle` slider 0–360. Pattern shows the kind, `ColorField` color, `ColorField` on, and `Size` 1–8 dp.
     - **Text:** `ColorField`.
     - **Border:** kind segmented control. Outline adds `Width` 0–8, the line style and a `ColorField`.
     - **Corner:** 0–32 plus `Pill`.
     - **Shadow:** one shadow: `X`, `Y`, `Blur` 0–24, `Spread` 0–12, `ColorField`, `Inset`. Plus `No shadow`, which writes an empty list.
     - **Nudge:** `X`, `Y` −4 to 4.
     - **Brightness:** 0.6–1.4.
     - **Font:** `App default`, `Display`, or an installed family.
- Each slider passes `gesture = "<slot>/<state>/<field>"` and calls `onDone` when it finishes.
- The column scrolls vertically.

- [ ] **Step 1: Write the failing tests.**
  - `showsOnlySupportedStates`: `Panel` shows only `Normal`, and `Button` shows Normal, Hover, Pressed, Focus, Disabled.
  - `settingFillWritesRecipe`.
  - `cornerDragUndoesInOneStep`.
  - `pillWrites999`.
  - `resetShowsInheritedFromParent`.
  - `noShadowWritesEmptyList`.
  - `unknownEntriesNoteShows`.
  - `errorHidesControls`.
  - `sampleControlsDisabled`.
  - `narrowRowsStack`: at 320 dp, the labels stack above their controls and no text is under 40 px.
- [ ] **Step 2: Run; they fail.**
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run; they pass.**
- [ ] **Step 5: Commit** `feat(skins): slot inspector with inherited values and reset`.

### Task 5: Colors & type page

**Files:**
- Create: `feature/skins/src/jvmMain/.../ui/skins/editor/inspector/ColorsAndTypePage.kt`
- Test: `feature/skins/src/jvmTest/.../ui/skins/editor/inspector/ColorsAndTypePageTest.kt`

**Interfaces:**
- Consumes: Task 1 (`withColor`, `withDarkColorsAdded`, `withType`, `withCorner`, `paletteFromHue`) and Task 3 (`ColorField`, `InspectorRow`, `DpSlider`), plus `systemFontFamilies()` (`:core:common`). Call `systemFontFamilies()` once per page and remember it.
- Produces: `@Composable fun ColorsAndTypePage(state: SkinEditorState, onEdit: (SkinFile, Any?) -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier)`.
- Content:
  - **Colors:** every role in `MaterialBase.light`, then the skin's extra names, then the bevel and soft tones. Each row is a `ColorField`, with the inherited value from the resolved spec. Extra names have a remove ✕.
  - `Add color`: a name must match `[A-Za-z][A-Za-z0-9_]*` and not already exist.
  - `Palette from one hue` writes all roles as one undo step.
  - **Type:** the font menus, `Title weight`, `Scale` and `Default corner`.
  - Dark previewing edits `dark.colors` (Global Constraints).

- [ ] **Step 1: Write the failing tests.**
  - `editsLightColorsInLight`.
  - `editsDarkColorsInDark`.
  - `addDarkColorsCopies`.
  - `addColorValidatesName`: `9x` and an existing name are refused, `lcd2` is accepted.
  - `paletteIsOneUndoStep`.
  - `removingUsedTokenKeepsPreview`: with the `button` fill at `$lcd`, removing `lcd` leaves `looks != null`.
  - `scaleClampsToRange`.
  - `fontMenuListsAppDefaultFirst`.
- [ ] **Step 2: Run; they fail.**
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run; they pass.**
- [ ] **Step 5: Commit** `feat(skins): Colors & type page`.

### Task 6: Devices screen preview

**Files:**
- Create: `feature/skins/src/jvmMain/.../ui/skins/editor/DevicesSample.kt`
- Modify: `SkinPreview.kt` (switch on `mode`), `EditorToolbar.kt` (`All parts` / `Devices screen` segmented control; folds into ⋮ under 700 dp, as Light/Dark does)
- Test: `feature/skins/src/jvmTest/.../ui/skins/editor/DevicesSampleTest.kt`, plus additions to `EditorToolbarTest.kt`

**Interfaces:**
- Produces: `@Composable fun DevicesSample(modifier: Modifier = Modifier)`. Ruling (the spec leaves it to the builder): a purpose-built sample, not the real Devices screen. The real screen needs view models, adb and Koin. The sample uses only styled controls and fixed sample data, tagged with `skinTag`.
- The sample's parts:
  - A title bar strip, tagged `titleBar`.
  - A rail of 4 items, one selected, tagged `rail` and `railItem`.
  - A toolbar with a search `field`, a `button` "Pair", a `tonalButton` "Emulators" and an `iconButton`.
  - A list of 3 `card` device rows: "Pixel 8 · USB", "Galaxy A15 · Wi-Fi", "Tablet · Not connected". The first is selected (`listRow` Selected). Each row has a `chip` badge and a `switchTrack` for "Stay awake".
  - A `snackbar` at the bottom.
- The sample fits from 360 dp up. The rail becomes a top row under 520 dp, switched by the preview's width, with no animation needed inside the preview.

- [ ] **Step 1: Write the failing tests.**
  - `sampleTagsEveryListedSlot`: the tags include `titleBar`, `rail`, `railItem`, `field`, `button`, `tonalButton`, `iconButton`, `card`, `listRow`, `chip`, `switchTrack` and `snackbar`.
  - `sampleFitsAt360`: no text is under 40 px.
  - `modeSwitchShowsDevices`.
  - `modeFoldsUnder700`.
- [ ] **Step 2: Run; they fail.**
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run; they pass.**
- [ ] **Step 5: Commit** `feat(skins): Devices screen preview`.

### Task 7: Layout with the inspector, the Inspect/Code switch and contrast dots

**Files:**
- Modify: `EditorLayout.kt`, `SkinEditorContent.kt`, `EditorToolbar.kt`, `PartsList.kt`
- Test: additions to `EditorLayoutTest.kt`, `PartsListTest.kt`, `EditorToolbarTest.kt`, and `composeApp/.../ui/NarrowWidthsTest.kt` (the editor case: at 360 dp with Inspect on, the inspector's first row is inside the window)

**Interfaces:**
- `EditorLayout` gains `inspector: @Composable () -> Unit` and `inspectOrCode: InspectOrCode` (`enum class InspectOrCode { Inspect, Code }`, VM state with a setter). Shapes follow Global Constraints:
  - **Wide:** the inspector column is 320 dp.
  - **Medium:** the `Part` dropdown moves from above the preview to the top of the inspector.
  - **Narrow:** the preview, then the inspector or the code (by `inspectOrCode`) under it.
- `EditorToolbar`: under 840 dp, the `Code` button becomes the `Inspect` / `Code` segmented control. Under 700 dp it folds into ⋮ as two menu items with a check.
- `SkinEditorContent` routes `SkinPart.ColorsAndType` to `ColorsAndTypePage` and `SkinPart.Slot` to `SlotInspector`. It passes `SkinRepository.lookup()` for inherited values.
- `PartsList` gains `warnings: List<ContrastWarning>` and draws the dots and tooltips (Global Constraints).

- [ ] **Step 1: Write the failing tests.**
  - `wideHasThreeColumns`: at 1200, the parts list, preview and inspector are side by side.
  - `mediumPutsPartInInspector`.
  - `narrowSwitchesInspectAndCode`.
  - `switchFoldsUnder700`.
  - `contrastDotOnFailingSlot`: a skin with `button` text equal to its fill shows a dot on `button`.
  - `contrastDotTooltipCopy`.
  - `shapeFlipGlides`: strictly between, then settled, with motion on.
  - The NarrowWidthsTest case.
- [ ] **Step 2: Run; they fail.**
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run; they pass.**
- [ ] **Step 5: Commit** `feat(skins): inspector in the editor layout, Inspect/Code switch, contrast dots`.

### Task 8: Screenshots and the full run

**Files:**
- Modify: `composeApp/src/jvmTest/.../ui/StylesScreenshotTest.kt`.
  - Update the three `skin-editor-*` renders. They now show the inspector, with `button` picked at 1280.
  - Add `skin-editor-equalizer-devices-dark` at 1280 × 800, with Devices screen mode.
  - Add `skin-editor-colors-light` at 1280 × 800, with Colors & type picked.

- [ ] **Step 1: Render and check.** Render, then open each new or changed PNG and check four things:
  - The chrome is Material.
  - The preview wears the skin.
  - The picked `button` has its outline.
  - At 520, the inspector is under the preview.
- [ ] **Step 2: Compare against the renders from before this branch.** Make the "before" renders in a temporary worktree at 7d2f1a15. Only `skin-editor-*` may differ, besides the known noise files (`agent-access-*-on`, `mirror-logcat-paused-*`).
- [ ] **Step 3: Run the full suite.** `./gradlew … jvmTest` must end in BUILD SUCCESSFUL. Read the result XML for any `@Flaky` retry.
- [ ] **Step 4: Commit** `test(skins): editor inspector screenshots`.
