# Custom skins sub-PR 4a: the skin editor window (code, preview, save) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A skin editor in its own window, one per skin. It shows a live "All parts" preview drawn with the draft skin, a parts list, and the skin's JSON as editable code. It has Undo and Redo, explicit Save that restyles every window, a prompt when closing with unsaved edits, and a prompt when the file changes on disk. Settings' Edit, New skin… and Duplicate to edit open it.

**Architecture:** A new `:feature:skins` module. `SkinEditorWindows` (a Koin single) lists the open editors, one per `SkinId`, the same way `TraceWindows` does. `Main.kt` hosts one `SkinEditorWindow` per entry. Each window owns a `SkinEditorViewModel`, which holds the draft text and parses it with `SkinParser`. It resolves the draft with `SkinResolver` and `SkinRepository.lookup()`, keeps the last good `SkinLooks` for the preview, keeps undo/redo stacks of texts, and saves through `SkinRepository.save`. The window's chrome draws in Material with the user's palette and mode. Only the preview nests `ScrcpyViewerTheme` with `style = Custom` and the draft looks.

**Split (my call):** the spec's editor is two sub-PRs. **4a (this plan)** is the window, toolbar, parts list, preview (All parts), code view, undo/redo, save, close and disk prompts, the adaptive layout, and the Settings wiring. **4b (next plan)** adds the inspector and the Colors & type page. It also adds the preview's hover outline, click-to-pick and forced state, the "Devices screen" preview, contrast dots in the parts list, and "one undo step per slider drag". 4a's layout leaves the inspector's place to 4b (see Task 6).

**Tech Stack:** Kotlin, Compose Multiplatform 1.13 desktop (Material 3), Koin (`@KoinViewModel`, `@Module @ComponentScan`), Nucleus 3.0.2 (`AppWindow`), kotlin.test with `ImageComposeScene` scene tests.

**Spec:** `docs/superpowers/specs/2026-12-19-custom-style-skins-design.md`: sections "The skin editor window", "Safety", "Anti-goals", "Decisions" 1, 2, 10 and 11, and "Tests". Mockup copy: `docs/superpowers/specs/2026-12-19-custom-style-skins/mockup/editor.html`.

Branch: `feat/custom-skins-4a`, cut from `feat/custom-skins` after PR #171 merges. The PR targets `feat/custom-skins`.

## Global Constraints

- Every Gradle run: `./gradlew -Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process …`. One Gradle run at a time.
- Built-in styles draw exactly as before. Wide renders under Material, Glass, Soft and Retro stay unchanged.
- Styled controls come from `com.programmersbox.scrcpyviewer.ui.theme`, never `androidx.compose.material3` (`StyledImportsTest`).
- No AWT in app code (`NoAwtToolkitTest` scans every module, `:feature:skins` included once it exists). Use `nativeFileDialogs()` for Export, and `revealInFolder` / `revealLabel` (`ui/common/OpenExternally.kt`) for Show in folder.
- Repo `CLAUDE.md` "UI must work at every window size": 360, 520, 700 and 1000 dp. Use `layoutSpring()` for size and position changes. Read `LocalReduceMotion` (the window root provides it). Window-sized content follows a drag in the same frame; only discrete layout switches glide. Clamp animated sizes to at least 0. In tests, pass motion explicitly.
- `PriorityBar` items hold no effects, focus requesters, menus or position callbacks. Menus sit outside the bar.
- The editor window: `AppWindow`, minimum size **360 × 480**, default size **1100 × 760** (less on a smaller screen), one per skin id. Opening an open skin's editor brings its window forward.
- Copy (verbatim):
  - Window title: `Skin editor · <name>`, plus ` •` while there are unsaved changes.
  - Toolbar: skin picker (the skin's name, a ▾ menu of every skin), `Undo`, `Redo`, `Light` / `Dark` (the preview's mode), `Code`, `Save`, ⋮ (`Duplicate`, `Export…`, `Show in folder` / `Show in Finder`, `Revert to saved`).
  - For a sample: no Save. In its place: `Duplicate to edit`. The code view is read only, with the note `Samples are read only. Duplicate to edit a copy.`
  - Parts list: first `Colors & type`, then these groups and slots:
    - **Window:** `window`, `titleBar`.
    - **Navigation:** `rail`, `railItem`, `tab`, `segmented`.
    - **Content:** `panel`, `card`, `listRow`, `badge`, `progress`, `scrollbar`.
    - **Buttons:** `button`, `outlinedButton`, `tonalButton`, `textButton`, `iconButton`, `chip`.
    - **Inputs:** `switchTrack`, `switchThumb`, `checkbox`, `radio`, `slider`, `field`.
    - **Overlays:** `menu`, `menuItem`, `dialog`, `tooltip`, `snackbar`.

    Each slot row shows its JSON name and a swatch of its resolved fill.
  - Code error: `Line <n>: <message>` (or `<message>` with no line), with `The preview shows the last version that worked.` under it.
  - Close prompt: title `Save changes to <name>?`, body `Your edits are lost if you don't save.`, buttons `Cancel` / `Don't save` / `Save`.
  - Disk banner (unsaved edits): `<file> changed on disk.` with buttons `Reload from disk` / `Keep my edits`. With no unsaved edits, the editor reloads silently.
  - Deleted banner: `<file> was deleted. Save writes it again.`
  - Save failed: snackbar `Couldn't save: <reason>`.
- Undo/Redo: ⌘Z / ⇧⌘Z on macOS, Ctrl+Z / Ctrl+Shift+Z elsewhere. They act on the editor's history, never the text field's own. Typing makes one step per pause.
- "A short pause": **300 ms** after the last keystroke, the draft re-parses and the preview updates.

## Review Focus

1. The editor is open with unsaved edits, and the file changes on disk (edited by hand, or Saved by another editor of the same file after a rename). The banner shows; `Keep my edits` keeps the draft, and the next Save overwrites the file. (Task 2 test `diskChangeWithEditsAsks`; `diskChangeWithoutEditsReloads`.)
2. Code that doesn't parse, or that parses but whose `extends` names a missing skin or a cycle. The preview keeps the last good look, the error line shows, and Save is refused with the error (`SkinRepository.save` already refuses unparsable text; a resolve error must be refused in the view model too). (Task 2 tests `unparsableDraftKeepsLastGood`, `missingParentDraftCannotSave`.)
3. The skin is renamed in code (its `name` changes) and saved. The window title follows. Settings' row follows after rescan. The open-editor registry still keys by file id, so opening it again focuses this window. (Task 1 `reopenSameIdFocuses`; Task 3 scene test `titleFollowsDraftName`.)
4. Window closes with unsaved edits. `Cancel` keeps the window. `Don't save` closes without writing. `Save` with a broken draft does not close and shows the error. (Task 3 scene tests.)
5. ⌘Z while the code field has focus undoes the editor's step, not just the field's last character. Typing a burst then pausing is one step. (Task 2 `typingBurstIsOneUndoStep`; Task 4 scene test `cmdZInCodeFieldUndoesEditorStep`.)

---

### Task 1: `:feature:skins` module, open-editor registry, Settings wiring

**Files:**
- Create: `feature/skins/build.gradle.kts` (plugins `scrcpy.jvm`, `scrcpy.compose`, `scrcpy.koin`; jvmMain deps `:core:common`, `:core:ui`, `libs.nucleus.application`, Koin compose, as `feature/traces/build.gradle.kts`).
- Modify: `settings.gradle.kts` (include `:feature:skins`); `composeApp/build.gradle.kts` (depend on it).
- Modify: the repo `CLAUDE.md` modules table: `:feature:skins` holds "the skin editor window". It depends on core. `:composeApp` already says "everything".
- Create: `feature/skins/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/editor/SkinEditorWindows.kt`
- Create: `feature/skins/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/editor/SkinsModule.kt` (`@Module @ComponentScan("com.programmersbox.scrcpyviewer.skins.editor") class SkinsModule`; `AppModule` includes it).
- Modify: `core/common/.../skins/SkinRepository.kt`: make the name lookup public as `fun lookup(): (String) -> SkinFile?` (the current `lookupIn(_entries.value)`).
- Modify: `composeApp/.../ui/settings/SettingsViewModel.kt`, `SettingsScreen.kt`, `di/AppModule.kt` (include `SkinsModule`; `SkinEditorWindows` is a `@Single` in it). `Main.kt` is untouched here: its host loop lands in Task 3, so until then `editors.open` only fills the list.
- Test: `feature/skins/src/jvmTest/.../skins/editor/SkinEditorWindowsTest.kt`; extend `composeApp/.../ui/settings/SettingsSkinsTest.kt`.

**Interfaces:**
- Produces: `data class OpenEditor(val id: SkinId, val cascade: Int)`. `class SkinEditorWindows` with `val open: StateFlow<List<OpenEditor>>`, `val focusRequests: SharedFlow<SkinId>`, and `fun open(id)`, `fun closing(id)`, `fun closed(editor: OpenEditor)`, `fun retarget(old: SkinId, new: SkinId)` (used in Task 5 when Duplicate to edit replaces a sample's window). Same semantics as `TraceWindows`: open-while-open → focus request; open-while-closing → new window.
- Produces: `SkinRepository.lookup(): (String) -> SkinFile?`.
- Produces: `SettingsViewModel(…, editors: SkinEditorWindows)`.
  - `newSkin` opens the new skin's editor after picking it.
  - `duplicateSkin(id, edit: Boolean = false)` opens the copy's editor when `edit`.
  - `editSkin(id: SkinId)` replaces `SettingsScreen`'s `openExternally` for `onEditSkin`. The ruling in the sub-PR 3 plan ends here.

- [ ] **Step 1: Failing tests.** In `SkinEditorWindowsTest`:
  - `openAddsOneEditor`: `open(SkinId("a.json"))`, so `open.value.map { it.id } == [a.json]`.
  - `reopenSameIdFocuses`: a second `open` leaves one entry and emits `a.json` on `focusRequests`.
  - `openWhileClosingMakesNewWindow`: `closing(a)` then `open(a)` replaces the entry with a higher `cascade`.
  - `closedRemovesOnlyThatWindow`.
  - `retargetSwapsIdKeepsCascade`.

  In `SettingsSkinsTest`:
  - `newSkinOpensEditor`: after `newSkin("Mine", "Material")` settles, `editors.open.value.single().id == SkinId("mine.json")`.
  - `duplicateToEditOpensCopy`.
  - `editSkinOpensEditor`.

  Every existing `SettingsViewModel(...)` construction in tests passes `SkinEditorWindows()`.
- [ ] **Step 2: Run them; they fail** (`./gradlew … :feature:skins:jvmTest :composeApp:jvmTest --tests '*SettingsSkinsTest*'`: unresolved `SkinEditorWindows`).
- [ ] **Step 3: Implement** the module, the registry (copy `TraceWindows`' locking), `lookup()`, the VM changes, and `SettingsScreen.onEditSkin = { viewModel.editSkin(SkinId(it)) }`. "Duplicate to edit" (`SkinList.kt`) calls `duplicateSkin(id, edit = true)`.
- [ ] **Step 4: Run** the two suites plus `*FullGraphTest*` and `*NoAwtToolkitTest*`: PASS. `NoAwtToolkitTest` now counts 19 roots.
- [ ] **Step 5: Commit** `feat(skins): editor windows registry and :feature:skins module; Settings opens editors`.

### Task 2: `SkinEditorViewModel`

**Files:**
- Create: `feature/skins/src/jvmMain/.../skins/editor/SkinEditorViewModel.kt`
- Test: `feature/skins/src/jvmTest/.../skins/editor/SkinEditorViewModelTest.kt` (a real `SkinRepository` over a temp dir, as `SettingsSkinsTest` does; pass a test `CoroutineScope` / `StandardTestDispatcher` with virtual time for the 300 ms pause).

**Interfaces:**
- Consumes: `SkinRepository` (`entries`, `lookup()`, `save`, `duplicate`, `export`, `skinsDir`), `SkinParser.parse`, `SkinResolver.resolve`, `SkinLooks`, `contrastWarnings` (not shown in 4a; 4b uses it).
- Produces: `@KoinViewModel class SkinEditorViewModel(skins: SkinRepository, scope: CoroutineScope = defaultViewModelScope())`. No other constructor parameter, so `FullGraphTest` resolves it. The window calls `fun open(id: SkinId)` once.
- Produces: `val state: StateFlow<SkinEditorState>` with these fields:
  - `id: SkinId?`, `name: String` (the draft's `name`, else the saved one), `fileName: String?`, `readOnly: Boolean` (sample).
  - `text: String` (what the code view shows), `savedText: String`, `dirty: Boolean` (`text != savedText`).
  - `looks: SkinLooks?` (the last good draft resolve, light and dark), `error: DraftError?` (`data class DraftError(val message: String, val line: Int?)`).
  - `canUndo`, `canRedo`, `previewDark: Boolean`, `showCode: Boolean`, `picked: SkinPart` (`sealed interface SkinPart { data object ColorsAndType; data class Slot(val slot: SkinSlot) }`).
  - `disk: DiskNotice?` (`enum class DiskNotice { Changed, Deleted }`), `saving: Boolean`.
- Produces functions:
  - `edit(text)` updates `text` at once. After 300 ms of quiet it re-parses and re-resolves, and it pushes one undo step for the burst.
  - `undo()`, `redo()`: they move whole texts and re-resolve at once.
  - `save(): Boolean`: refuses while `error != null` or `readOnly`. On success `savedText = text`.
  - `revert()`.
  - `reloadFromDisk()`, `keepMine()`.
  - `togglePreviewDark()`, `toggleCode()`, `pick(part)`.
  - `duplicate(): SkinId?`, `export(to: Path)`.
- Rules:
  - A sample opens with its built-in text and `readOnly = true`.
  - When an entry's `text` differs from `savedText`, and the difference is not the VM's own save, it is a disk change: with `!dirty` reload silently, else `disk = Changed`.
  - The id leaving `entries` while open sets `disk = Deleted` and keeps the draft. Save writes it again.
  - A draft that parses but doesn't resolve (missing parent, cycle, too deep) is an `error`, with `line = null` and the resolver's message.

- [ ] **Step 1: Failing tests.** All of these are in `SkinEditorViewModelTest`:
  - `opensWithSavedText`: `dirty == false`, `looks != null`.
  - `typingBurstIsOneUndoStep`: three `edit`s within 300 ms of virtual time, then `advanceTimeBy(301)`, then one `undo()`. `text == savedText` afterwards.
  - `unparsableDraftKeepsLastGood`: `edit("{")`, advance. `error.line == 1`, and `looks` is the same instance as before.
  - `missingParentDraftCannotSave`: a draft with `"extends": "Nope"`. `error != null`, `save() == false`, and the file is unchanged on disk.
  - `saveWritesAndClearsDirty`: `Files.readString(file) == state.text`, `dirty == false`.
  - `diskChangeWithoutEditsReloads`: write the file directly, then `skins.rescan()`. `text` equals the new text and `disk == null`.
  - `diskChangeWithEditsAsks`: `disk == Changed`. `keepMine()` clears `disk` and keeps the draft. `reloadFromDisk()` takes the disk text and clears dirty.
  - `ownSaveIsNotADiskChange`.
  - `deletedFileKeepsDraftAndSaveRecreates`.
  - `sampleIsReadOnly`: `open(SkinId("builtin:equalizer"))` gives `readOnly`, and `save() == false`.
  - `nameFollowsDraft`: editing `"name"` changes `state.name` after the pause.
  - `oneLookSkinSameInBothModes`: `looks.light.colors == looks.dark.colors` for a skin with its own palette and no `dark` block.
- [ ] **Step 2: Run; they fail** (`:feature:skins:jvmTest --tests '*SkinEditorViewModelTest*'`).
- [ ] **Step 3: Implement.** One `Job` for the pause, restarted per `edit`. Undo entries are texts, capped at 200. Watch `skins.entries` in `scope`. Do IO (`save`, `export`, `duplicate`) on `Dispatchers.IO`.
- [ ] **Step 4: Run: PASS.**
- [ ] **Step 5: Commit** `feat(skins): editor view model with draft, undo, save and disk changes`.

### Task 3: The window, its title, close prompt and Main hosting

**Files:**
- Create: `feature/skins/src/jvmMain/.../ui/skins/editor/SkinEditorWindow.kt` (window host) and `SkinEditorContent.kt`. `SkinEditorContent` is the window's inside, which scene tests render without a window. Tasks 4 to 6 fill in its toolbar, preview and code.
- Modify: `composeApp/.../Main.kt`: `for (e in editorsOpen) key(e.id, e.cascade) { SkinEditorWindow(e, appTheme, …) { editors.closed(e) } }`, beside the trace windows.
- Test: `feature/skins/src/jvmTest/.../ui/skins/editor/SkinEditorWindowTest.kt` (scene tests of `SkinEditorContent` plus the pure title function).

**Interfaces:**
- Consumes: `SkinEditorWindows`, `SkinEditorViewModel`, `rememberComposedViewModelStoreOwner()` (`:core:ui`, `ui/common/ViewModels.kt`). The VM lives exactly as long as the window.
- Produces:
  - `fun skinEditorTitle(name: String, dirty: Boolean): String`.
  - `@Composable fun SkinEditorWindow(open: OpenEditor, theme: AppTheme, windows: SkinEditorWindows = koinInject(), screenGeometry: ScreenGeometry = koinInject(), opener: () -> Rectangle? = { null }, onClose: () -> Unit)`.
  - `@Composable fun SkinEditorContent(vm: SkinEditorViewModel, onCloseConfirmed: () -> Unit, modifier: Modifier = Modifier)`. It is drawn under `theme.copy(style = ThemeStyle.Material, skin = null)`, so the chrome is never skinned.
- Window: modelled on `TraceWindow` (`feature/traces/.../ui/traces/TraceWindow.kt`): opener's screen, cascade, macOS grow and fade under motion, `focusRequests` brings it forward. `onCloseRequest` with `dirty` opens the close prompt instead of closing.

- [ ] **Step 1: Failing tests.**
  - `titleHasDotWhenDirty`: `skinEditorTitle("Mine", true) == "Skin editor · Mine •"`, and with `false` it is `"Skin editor · Mine"`.
  - `titleFollowsDraftName`.
  - `closeDirtyAsks`: a dirty VM plus a close request shows `Save changes to Mine?`.
  - `closeCancelKeepsOpen`.
  - `closeDontSaveClosesWithoutWriting`.
  - `closeSaveWithBrokenDraftStaysOpen`: the error shows, and `onCloseConfirmed` is not called.
  - `chromeIsMaterialWhileUserStyleIsCustom`: render with the user's theme `style = Custom` plus a skin whose `window` fill is `#ff00ff`. The toolbar background pixel isn't `#ff00ff`.
- [ ] **Step 2: Run; they fail.**
- [ ] **Step 3: Implement.** Scene tests render `SkinEditorContent` and drive the close prompt through a `closeRequests` hook (`var requestClose: () -> Unit` passed in, or a state holder). `SkinEditorWindow` routes `onCloseRequest` to the same hook.
- [ ] **Step 4: Run: PASS.** Then launch the app once (`./gradlew … :composeApp:run -PdevLabel="Skin editor window"`, background). Open Settings › Appearance › Custom › Edit skin on a user skin. Confirm a window titled `Skin editor · <name>` appears, then quit only that run.
- [ ] **Step 5: Commit** `feat(skins): skin editor window with unsaved-changes prompt`.

### Task 4: Toolbar and keyboard

**Files:**
- Create: `feature/skins/src/jvmMain/.../ui/skins/editor/EditorToolbar.kt`
- Test: `feature/skins/src/jvmTest/.../ui/skins/editor/EditorToolbarTest.kt`

**Interfaces:**
- Consumes: `SkinEditorState`, the VM functions, `SkinRepository.entries` (skin picker list), `SkinEditorWindows.open` (picking another skin opens its editor; this window stays), `nativeFileDialogs().save("Export skin", "<slug>.json", "json")`, `revealInFolder`.
- Produces: `@Composable fun EditorToolbar(state: SkinEditorState, skins: List<SkinEntry>, actions: EditorActions, modifier: Modifier = Modifier)`. `data class EditorActions(...)` has one lambda per button and menu item.
- `PriorityBar` priorities, highest kept longest: Save / Duplicate to edit (100), skin picker (90), Undo (80), Redo (79), ⋮ (always, outside the bar), Code (40), Light/Dark (30). Under 700 dp, Code and Light/Dark always sit in ⋮ (`forcedFolded`). Spec: "Below 700, the toolbar folds Light/Dark and Code into ⋮."
- Keyboard: the window root's `onPreviewKeyEvent` handles undo, redo and save (⌘S / Ctrl+S) before the code field does, and consumes the event.
- Duplicate to edit on a sample: `vm.duplicate()`, then `windows.retarget(sampleId, copyId)`. The window then edits the copy: `vm.open(copyId)`.

- [ ] **Step 1: Failing tests** (scenes at 360, 520, 700 and 1000 dp, `LocalReduceMotion` passed):
  - `saveShownAtEveryWidth`: the Save button node is within the window at all four widths.
  - `codeAndModeFoldUnder700`: at 520, `Code` is not in the bar; opening ⋮ shows `Code` and `Dark`.
  - `sampleShowsDuplicateToEditNotSave`.
  - `undoDisabledWithNoHistory`.
  - `cmdZInCodeFieldUndoesEditorStep`: focus the code field, type, advance past 300 ms, send ⌘Z (Ctrl+Z on non-mac CI). The text equals the saved text.
  - `pickingAnotherSkinOpensItsEditor`.
- [ ] **Step 2: Run; they fail.**
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run: PASS.**
- [ ] **Step 5: Commit** `feat(skins): editor toolbar with undo, redo, save and folding`.

### Task 5: Preview (All parts) and the parts list

**Files:**
- Create: `feature/skins/src/jvmMain/.../ui/skins/editor/AllPartsSheet.kt`. Move `allParts()` out of `composeApp/src/jvmTest/.../ui/StylesScreenshotTest.kt` as `@Composable fun AllPartsSheet(snackbar: SnackbarData, modifier: Modifier = Modifier)`. Keep its content identical. `StylesScreenshotTest` then calls it (its `allparts` renders must stay byte-identical).
- Create: `feature/skins/src/jvmMain/.../ui/skins/editor/SkinPreview.kt` and `PartsList.kt`.
- Test: `feature/skins/src/jvmTest/.../ui/skins/editor/SkinPreviewTest.kt`, `PartsListTest.kt`.

**Interfaces:**
- Produces: `@Composable fun SkinPreview(looks: SkinLooks?, dark: Boolean, userTheme: AppTheme, modifier: Modifier = Modifier)`. It nests `ScrcpyViewerTheme(userTheme.copy(style = ThemeStyle.Custom, skin = looks, mode = if (dark) ThemeMode.Dark else ThemeMode.Light))` around `AllPartsSheet`. With `looks == null` it draws Material.
  - A transparent overlay eats every pointer event, so clicks in the preview never act. 4b replaces the overlay with hover and pick.
  - The preview's open menu popup is clipped to the preview: it must not float over the editor chrome. Render the sheet's `DropdownMenu` inline in the preview's own box (a non-popup copy) when the sheet is in the preview. Pick the smallest way that keeps the screenshot test byte-identical, for example a `popups: Boolean = true` parameter on `AllPartsSheet`.
- Produces: `@Composable fun PartsList(picked: SkinPart, swatches: Map<SkinSlot, Color>, onPick: (SkinPart) -> Unit, modifier: Modifier = Modifier)`. It groups as in Global Constraints. The selection uses `SelectionHighlight` under Material.
  - `fun slotSwatches(spec: ResolvedSkinSpec): Map<SkinSlot, Color>` lives in the same file. It gives the solid fill's resolved color, a gradient's first color, or a pattern's `color`. A slot with no fill gets no swatch.
- 4a has no inspector. Picking a slot in the parts list scrolls the code view to that slot's block in `components` and highlights it (Task 6).

- [ ] **Step 1: Failing tests.**
  - `previewDrawsDraftSkin`: looks whose `button` fill is `#ff00ff` put a `#ff00ff` pixel in the preview.
  - `previewFollowsDarkToggle`: the same skin with a `dark` block gives a different `window` pixel.
  - `previewClicksNeverAct`: a click on the preview's Switch doesn't change anything. The sheet has no state to flip, so assert the overlay consumed the event: a test-only `onUnconsumedClick` counter stays 0.
  - `nullLooksDrawsMaterial`.
  - `partsListHasAllGroupsAndSlots`: 29 slot rows, plus `Colors & type`, under six group headers.
  - `slotSwatchesUsesGradientFirstColor`.
- [ ] **Step 2: Run; they fail.**
- [ ] **Step 3: Implement.** Run `:composeApp:jvmTest -Pscreenshots --tests '*StylesScreenshotTest*'` before and after the move. Every `styles-allparts-*.png` must be byte-identical (`cmp`).
- [ ] **Step 4: Run: PASS.**
- [ ] **Step 5: Commit** `feat(skins): live All parts preview and parts list in the editor`.

### Task 6: Code view and the adaptive layout

**Files:**
- Create: `feature/skins/src/jvmMain/.../ui/skins/editor/SkinCodeView.kt`, `EditorLayout.kt`.
- Test: `feature/skins/src/jvmTest/.../ui/skins/editor/SkinCodeViewTest.kt`, `EditorLayoutTest.kt`. Add an editor case to `composeApp/.../ui/NarrowWidthsTest.kt`: primary action `Save` shown and inside the window, and no text under 40 px.

**Interfaces:**
- Produces:
  - `@Composable fun SkinCodeView(text: String, readOnly: Boolean, error: DraftError?, highlight: IntRange?, onEdit: (String) -> Unit, modifier: Modifier = Modifier)`. It is a monospace `BasicTextField` with a `VisualTransformation` for JSON syntax colors: keys, strings, numbers, `true`/`false`/`null`, punctuation. It uses Material colors from the editor's chrome theme.
  - `highlight` tints the picked slot's lines and scrolls them into view (`BringIntoViewRequester`).
  - The error block shows the copy from Global Constraints.
  - The sample note shows when `readOnly`.
  - `fun slotRange(text: String, slot: SkinSlot): IntRange?` is the character range of `"<slot>": { … }` inside `"components"`, found by a brace-matching scan that skips strings. It returns null when the slot isn't in the file. `ColorsAndType` maps to the `colors` block.
  - `@Composable fun EditorLayout(width: Dp, showCode: Boolean, partsList: @Composable () -> Unit, preview: @Composable () -> Unit, code: @Composable () -> Unit)`. Three shapes, switched by the window's width:
    - **Wide, at least 1100 dp:** parts list (240 dp) | preview, with Code under the preview when `showCode`. 4b adds the inspector column on the right.
    - **Medium, 840 to 1099 dp:** the parts list folds into a `Part` dropdown above the preview, with Code under the preview.
    - **Narrow, under 840 dp:** the `Part` dropdown, then the preview, then Code under it. The toolbar's Code becomes an `Inspect / Code` switch in 4b. In 4a, under 840 the Code button stays and toggles Code under the preview.
  - The preview gets the remaining height, at least 200 dp. Code takes 40% of the height (at least 160 dp) when shown.
  - Shape switches glide with `glideOnFlip` / `LayoutFlips` and `layoutSpring()`. Code's show and hide animates its height with `layoutSpring()`, or fades only under reduce motion. Widths within a shape follow a drag in the same frame.

- [ ] **Step 1: Failing tests.**
  - `slotRangeFindsComponentBlock`: on the Equalizer sample text, `slotRange(text, SkinSlot.Button)` starts at the index of `"button"` and ends on its matching `}`.
  - `slotRangeIgnoresBracesInStrings`.
  - `slotRangeNullWhenAbsent`.
  - `highlightsKeysAndStrings`: the transformed `AnnotatedString` has a span with the key color over `"name"`.
  - `errorShowsLineAndNote`.
  - `readOnlyRefusesTyping`.
  - `layoutShapes`: the parts list is visible at 1100, the `Part` dropdown at 900 and 520, and Save is inside the window at 360.
  - `codeShowHideGlides`: mid-animation height is strictly between 0 and full, then settled, with motion on. Under reduce motion, no intermediate height.
  - `dragWithinShapeFollowsSameFrame`.
- [ ] **Step 2: Run; they fail.**
- [ ] **Step 3: Implement**, and wire `SkinEditorContent` together: toolbar, `EditorLayout`, the disk and deleted banners above the layout (`AnimatedVisibility`, `layoutSpring()`), and the save-failed snackbar.
- [ ] **Step 4: Run** `:feature:skins:jvmTest`, then `:composeApp:jvmTest --tests '*NarrowWidthsTest*'`: PASS.
- [ ] **Step 5: Commit** `feat(skins): editor code view and adaptive layout`.

### Task 7: Screenshots and the full run

**Files:**
- Modify: `composeApp/src/jvmTest/.../ui/StylesScreenshotTest.kt`: add `skin-editor-equalizer-{light,dark}` at 1280 × 800 and `skin-editor-equalizer-dark-520` at 520 × 760. Each renders `SkinEditorContent` for `builtin:equalizer` with the user style Material.

- [ ] **Step 1: Add the renders.** Run `:composeApp:jvmTest -Pscreenshots --tests '*StylesScreenshotTest*'`. Open each new PNG and check four things: the chrome is Material, the preview wears Equalizer, the parts list shows at 1280, and the `Part` dropdown shows at 520.
- [ ] **Step 2: Compare.** Compare every PNG with the renders from before this branch. Only the new `skin-editor-*` files may differ. Known noise files (`agent-access-*-on`, `mirror-logcat-paused-*`) are listed but not counted.
- [ ] **Step 3: Run the full suite.** Run `./gradlew … jvmTest`: BUILD SUCCESSFUL.
- [ ] **Step 4: Commit** `test(skins): editor screenshots`.
