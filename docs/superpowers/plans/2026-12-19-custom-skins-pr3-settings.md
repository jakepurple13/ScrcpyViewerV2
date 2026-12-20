# Custom skins sub-PR 3: Settings › Appearance Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Under the Custom style tile, Settings lists the skins and lets the user pick, create, import, export, duplicate and delete them. It folds away the color rows a skin overrides, gives the tray a way back to Material, and imports a `.json` dropped on the Settings window.

**Architecture:** `SkinRepository` (`:core:common`, sub-PR 1) already does every file operation and exposes `entries: StateFlow<List<SkinEntry>>`. This PR adds only UI and wiring. `SettingsViewModel` gets the repository, puts the entries in `SettingsUiState`, and turns each user action into a repository call plus a `customSkin` setting change. A new `ui/settings/SkinList.kt` draws the section under the style tiles. The tray menu gets one conditional row. The main window's existing drop target gets one more `OtherFilesDrop`.

**Tech Stack:** Kotlin, Compose Multiplatform 1.13 desktop (Material 3), Koin, Nucleus 3.0.2 (Tao windows, tray), kotlin.test with `ImageComposeScene` scene tests.

**Spec:** `docs/superpowers/specs/2026-12-19-custom-style-skins-design.md` (sections "Skins on disk", "Settings › Appearance", "Flows", "Safety", "Tests"). Mockup copy: `docs/superpowers/specs/2026-12-19-custom-style-skins/mockup/flow.html`.

Branch: `feat/custom-skins-3`, cut from `feat/custom-skins` after PR #170 merges. The PR targets `feat/custom-skins`.

## Global Constraints

- Every Gradle run: `./gradlew -Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process …`. One Gradle run at a time.
- Built-in styles (Material, Glass, Soft, Retro 95) must draw exactly as before. Wide renders of Settings under those styles stay unchanged.
- Styled controls: import `Button`, `IconButton`, `DropdownMenu`, `AlertDialog`, etc. from `com.programmersbox.scrcpyviewer.ui.theme`, never `androidx.compose.material3` (`StyledImportsTest` enforces this).
- No AWT anywhere in app code (Task 1 widens the guard). Use `nativeFileDialogs()` (`:core:ui`) for open and save dialogs, and `revealInFolder` / `openExternally` (`ui/common/OpenExternally.kt`) for the file manager.
- UI must work at 360, 520, 700 and 1000 dp (repo `CLAUDE.md`). Size changes use `layoutSpring()`. Read reduce motion from `LocalReduceMotion.current`. Pass `motion` / `LocalReduceMotion` explicitly in tests.
- A skin id is `builtin:<slug>` for a sample and the file name for a user skin. `Settings.customSkin` stores the id. `BuiltinSkins.first` is Equalizer.
- Row text and dialog copy (verbatim from spec and mockup):
  - Sample row subtitle: `Built in · read only`. User row subtitle: the file name, plus ` · extends <Parent>` when it extends.
  - Tags: `<n> contrast` (count of `SkinWarning.Contrast`), `Font missing: <family>` (first `SkinWarning.FontMissing`), or the error text.
  - ⋮ on a user skin: `Edit`, `Duplicate`, `Export…`, `Show in folder` (macOS: `Show in Finder`, via `revealLabel`), `Delete`. ⋮ on a sample: `Duplicate`, `Export…`.
  - Buttons: `Edit skin` (for a sample: `Duplicate to edit`), `New skin…`, `Import…`, `Open skins folder`.
  - New skin dialog: title `New skin`, fields `Name` (default `My skin`) and `Start from` (Material, then every skin without an error), helper `Creates <slug>.json with "extends": "<Start from>".`, buttons `Cancel` / `Create`.
  - Clash dialog: title `Replace <name>?`, body `A skin named <name> is already in your skins folder.`, buttons `Cancel` / `Keep both` / `Replace`.
  - Import refused: title `Can't import <file name>`, body `<reason>. Nothing was changed.` (with `Line <n>: ` before the reason when the error has a line), button `OK`.
  - Delete dialog: title `Delete <name>?`, body `<file name> is removed from the skins folder.`, buttons `Cancel` / `Delete`.
  - Folded-rows note: `Pure black, Neon and Color palette are hidden while Custom is on: the skin sets every color.`
  - Picked-skin banners: `<file> has an error on line <n>. Showing its last good version.` and `<file> is gone. Using its last look until Scrcpy Vwr restarts, then Material.`
  - Tray row: `Use Material look`.
- Swatches: five colors, in this order: `window` recipe fill, `panel` recipe fill, `primary`, `secondaryContainer`, `onSurface`. A recipe fill that isn't a plain color falls back to `background` (window) and `surface` (panel).
- Ruling (until sub-PR 4 adds the editor window): `Edit` and `Edit skin` open the skin's file in the computer's default app for `.json` (`openExternally`). `New skin…` creates the file and picks it, without opening anything. `Duplicate to edit` duplicates the sample and picks the copy. Sub-PR 4 points all of these at the editor window.

## Review Focus

1. The picked skin is deleted from Settings → `customSkin` becomes `BuiltinSkins.first`, Style stays Custom, and no window flashes Material. (Task 2 test `deletingPickedSkinPicksFirstSample`.)
2. Importing a skin whose name matches a sample (`Equalizer`) → it imports as `Equalizer 2` with no clash dialog, because sample names are reserved. (Task 2 test `importWithSampleNameAddsSuffix`.)
3. A user skin that other skins extend is deleted → its children show `MissingParent` errors and can't be picked. Settings must not crash, and the picked child shows the error banner. (Task 3 scene test `childOfDeletedParentShowsErrorBanner`.)
4. A drop of several files, or a `.json` that isn't a skin, on Settings → one file is required. A non-skin `.json` shows the refusal dialog. Two files aren't taken, so the Run on many and report drops still work. (Task 6 tests.)
5. Cancelling a native file dialog → nothing changes and no message shows. (Task 2 tests `cancelledImportChangesNothing`, `cancelledExportChangesNothing`.)

---

### Task 1: The no-AWT guard covers every module

Today's missing-window bug came from AWT in `:core:common` (`systemFontFamilies`, fixed in `b0ac5fcc`). `NoAwtToolkitTest` still scans only `composeApp/src/jvmMain/kotlin` because it predates the module split.

**Files:**
- Modify: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/NoAwtToolkitTest.kt`

**Interfaces:**
- Produces: nothing later tasks call.

- [ ] **Step 1:** Change `sources` to every `src/jvmMain/kotlin` directory under `composeApp`, `core/*` and `feature/*` (resolve from `File("..")`, since the test runs in `composeApp`). Key `ALLOWED_IN_FILE` by repo-relative path (`core/ui/src/jvmMain/kotlin/...`), and update the existing keys to match. Add an assertion that at least 15 source roots were found, so a path mistake can't pass silently.
- [ ] **Step 2:** Add a check to the self-test: `assertTrue(bannedIn("GraphicsEnvironment.getLocalGraphicsEnvironment()").isNotEmpty())`. Add `GraphicsEnvironment` to `BANNED_WORDS` if the qualified-name rule doesn't catch it unqualified.
- [ ] **Step 3:** Run `./gradlew … :composeApp:jvmTest --tests '*NoAwtToolkitTest*'`. For each new offender, allow it in `ALLOWED_IN_FILE` with a comment only if it never starts the toolkit (data classes like `java.awt.Rectangle`, `java.awt.event.KeyEvent` constants). Otherwise fix it the way `b0ac5fcc` did, and list it in the report.
- [ ] **Step 4:** Revert `systemFontFamilies` to `GraphicsEnvironment` locally. Confirm the test fails, naming `core/common/.../SkinRepository.kt`. Restore it. Expected: PASS.
- [ ] **Step 5:** Commit `test: no-AWT guard scans every module`.

### Task 2: Settings view model owns the skin actions

**Files:**
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/settings/SettingsViewModel.kt` (constructor, `SettingsUiState`, new functions)
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/settings/SettingsFileDialogs.kt`
- Create: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/SkinSwatches.kt`
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/settings/SettingsSkinsTest.kt`, `core/common/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/skins/SkinSwatchesTest.kt`

**Interfaces:**
- Consumes: `SkinRepository.create/import/export/duplicate/delete/entries/resolve`, `ImportResult`, `ClashChoice`, `BuiltinSkins.first`.
- Produces:
  - `fun skinSwatches(spec: ResolvedSkinSpec): List<Long>` (5 ARGB values, order in Global Constraints).
  - `SettingsUiState.skins: List<SkinRow>`, where `data class SkinRow(val entry: SkinEntry, val swatches: List<Long>, val extends: String?)`. Swatches come from the light resolve, or are empty for an errored entry.
  - `SettingsUiState.skinDialog: SkinDialog?`, where `sealed interface SkinDialog { data class Clash(val source: Path, val name: String); data class Refused(val fileName: String, val error: SkinError?, val message: String?); data class ConfirmDelete(val id: SkinId, val name: String, val fileName: String) }`.
  - On `SettingsViewModel`: `pickSkin(id: SkinId)`, `newSkin(name: String, startFrom: String)`, `importSkin(source: Path)`, `resolveClash(choice: ClashChoice?)` (null = Cancel), `exportSkin(id: SkinId)`, `duplicateSkin(id: SkinId)`, `askDeleteSkin(id: SkinId)`, `confirmDeleteSkin()`, `dismissSkinDialog()`, `importSkinFromDialog()`.
  - On `SettingsFileDialogs`: `suspend fun chooseSkinFile(): Path?` (title `Import skin`, extension `json`) and `suspend fun chooseSkinExport(suggestedName: String): Path?` (title `Export skin`, extension `json`).
  - The skins folder path for `Open skins folder`: add `val skinsDir: Path` to `SkinRepository` if it isn't public yet.

- [ ] **Step 1: Write the failing tests** in `SettingsSkinsTest`. Use a `SkinRepository` on a temp dir, a fake `SettingsFileDialogs`, and the existing `SettingsViewModelTest` fixtures:
  - `pickSkinSetsCustomSkin`: `pickSkin(id)` → `settings.customSkin == id.value`.
  - `newSkinCreatesFileAndPicksIt`: `newSkin("Pixel Noir", "Equalizer")` → `pixel-noir.json` exists with `"extends": "Equalizer"`, and `customSkin == "pixel-noir.json"`.
  - `importWithSampleNameAddsSuffix`: import a valid file named `Equalizer` → the entry is named `Equalizer 2`, and `skinDialog == null`.
  - `importClashAsksThenKeepBoth`: import a name that matches a user skin → `skinDialog is SkinDialog.Clash`. Then `resolveClash(ClashChoice.KeepBoth)` → two entries, and the new one is picked.
  - `importInvalidIsRefused`: import `{` → `skinDialog is SkinDialog.Refused` with a line, and the folder is unchanged.
  - `cancelledImportChangesNothing`, `cancelledExportChangesNothing`: the dialog returns null → entries, settings and `skinDialog` are unchanged.
  - `deletingPickedSkinPicksFirstSample`: `askDeleteSkin` then `confirmDeleteSkin` on the picked user skin → the file is gone, `customSkin == BuiltinSkins.first.value`, and the style is still Custom.
  - `samplesCantBeDeleted`: `askDeleteSkin(BuiltinSkins.first)` leaves `skinDialog` null.
  - `SkinSwatchesTest.equalizerSwatches`: Equalizer light → 5 values. Element 2 equals its `primary`.
- [ ] **Step 2:** Run `./gradlew … :composeApp:jvmTest --tests '*SettingsSkinsTest*' :core:common:jvmTest --tests '*SkinSwatchesTest*'`. Expected: FAIL (unresolved references).
- [ ] **Step 3:** Implement. Repository writes run on `Dispatchers.IO`. Add `SkinRepository` as a constructor parameter with no default (Koin). Then update `SettingsScreen`, `FullGraphTest` and every test that builds `SettingsViewModel`.
- [ ] **Step 4:** Run the same command, plus `:composeApp:jvmTest --tests '*FullGraphTest*'`. Expected: PASS.
- [ ] **Step 5:** Commit `feat(skins): Settings view model skin actions`.

### Task 3: The skin list under the Custom tile

**Files:**
- Create: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/settings/SkinList.kt` (section, rows, ⋮ menu, button row, banners)
- Create: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/settings/SkinDialogs.kt` (New skin, Clash, Refused, Delete)
- Modify: `StylePicker.kt` (show the section under the tiles when `theme.style == ThemeStyle.Custom`, in the same `AnimatedVisibility` pattern as the Retro block), `SettingsRegistry.kt` and `SettingsScreen.kt` (bindings for the Task 2 actions)
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/settings/SkinListSceneTest.kt`

**Interfaces:**
- Consumes: Task 2's `SkinRow`, `SkinDialog` and view model functions, passed through `SettingsBindings` as `b.state.skins`, `b.state.skinDialog` and `b.actions.onPickSkin` etc.
- Produces: `@Composable internal fun SkinSection(b: SettingsBindings)`.

Layout: rows are a `Column`, not a lazy list (there are at most a few dozen skins). Each row is selectable (`Modifier.selectable`, role RadioButton) and uses `SelectionHighlight` behind it. The swatch strip is 5 × (10 × 28 dp) with a 6 dp corner. Name and subtitle use `maxLines = 1` with ellipsis. Tags sit at the row's end and wrap under the name below 520 dp. An errored row can't be selected: it is drawn dimmed and its click does nothing. ⋮ opens a styled `DropdownMenu`, placed outside any `PriorityBar`. The four buttons sit in a `FlowRow`. The banner shows above the list only when the picked entry has an error or `SkinError.Missing`.

- [ ] **Step 1: Write the failing scene tests**, one scene per width at 360, 520, 700 and 1000 dp, with reduce motion passed explicitly:
  - `customShowsSamplesFirst`: rows read Equalizer, Brutal, Candy, Mainframe, then user skins by name.
  - `sampleMenuHasDuplicateAndExportOnly` / `userMenuHasFiveItems`: open ⋮ and assert the labels from Global Constraints.
  - `noTextSqueezed`: no text node under 40 px wide at 360 dp (reuse the `NarrowWidthsTest` helper).
  - `childOfDeletedParentShowsErrorBanner`: the picked skin extends a missing parent → the banner text appears and the row is not selectable.
  - `hiddenUnderOtherStyles`: Material is picked → no skin rows.
- [ ] **Step 2:** Run `./gradlew … :composeApp:jvmTest --tests '*SkinListSceneTest*'`. Expected: FAIL.
- [ ] **Step 3:** Implement `SkinSection` and the four dialogs, with the copy from Global Constraints. The New skin dialog's `Create` is disabled while the name is blank.
- [ ] **Step 4:** Run the tests. Expected: PASS. Then run `./gradlew … :composeApp:jvmTest -Pscreenshots --tests '*SettingsScreenshot*'` (or the existing Settings screenshot test). Wide renders of Material, Glass, Soft and Retro must match the base.
- [ ] **Step 5:** Commit `feat(skins): skin list in Settings`.

### Task 4: Fold the color rows, and search finds skins

**Files:**
- Modify: `SettingsRegistry.kt` (`SettingEntry` gains `val shown: (SettingsBindings) -> Boolean = { true }`; `pure-black`, `neon` and `palette` set `shown = { it.state.settings.appTheme.style != ThemeStyle.Custom }`; the `style` entry's keywords gain `"skin", "skins", "theme file", "custom look", "import skin"`), `SettingsDetailPane.kt` (an entry with `shown == false` collapses with `AnimatedVisibility(expandVertically(layoutSpring()) + fadeIn(), shrinkVertically(layoutSpring()) + fadeOut())`), `SkinList.kt` (the folded-rows note sits first in the section, one line, `bodySmall`)
- Modify: `SettingsSearch.kt` only if search reads entries directly: hidden entries don't match.
- Test: `SettingsSearchTest.kt` (`skinKeywordsFindStyle`: queries "skin", "import skin", "custom look" each return the `style` entry), `SkinListSceneTest.kt` (`customHidesColorRows`: under Custom there's no "Pure black" / "Neon" / "Color palette" text, and the note is shown; `materialShowsColorRows`)

- [ ] **Step 1:** Write the three tests. **Step 2:** Run them; they FAIL. **Step 3:** Implement. **Step 4:** Run `SettingsSearchTest`, `SkinListSceneTest` and `SettingsNarrowTest`. Expected: PASS. **Step 5:** Commit `feat(skins): Custom folds the color rows; search finds skins`.

### Task 5: Tray "Use Material look"

**Files:**
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/tray/TrayMenuModel.kt` (`TrayAction.UseMaterialLook`; `fixedTrayMenu(linux: Boolean = Os.isLinux, customLook: Boolean = false)` adds `TrayRow.Command("Use Material look", TrayAction.UseMaterialLook)` right after `Settings…` when `customLook`)
- Modify: `ScrcpyTray.kt` (takes `customLook: Boolean` and rebuilds the native menu when it changes; `TrayCommands` handles `UseMaterialLook` by setting the style to Material and keeping `customSkin`), `Main.kt` (passes `settings.appTheme.style == ThemeStyle.Custom`)
- Test: the existing tray menu test file (`git ls-files '*TrayMenu*Test.kt'`): `customLookAddsUseMaterialRow`, `noUseMaterialRowOtherwise`, and a `TrayCommands` test `useMaterialLookKeepsCustomSkin`.

- [ ] **Step 1:** Write the tests. **Step 2:** Run them; they FAIL. **Step 3:** Implement. **Step 4:** Run `./gradlew … :composeApp:jvmTest --tests '*Tray*'`. Expected: PASS. **Step 5:** Commit `feat(skins): tray offers Use Material look under Custom`.

### Task 6: Drop a skin on Settings

**Files:**
- Create: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/settings/SkinFileDrop.kt`: `class SkinFileDrop(active: () -> Boolean, onDrop: (Path) -> Unit) : OtherFilesDrop`. It takes exactly one path ending in `.json` (case ignored) while `active()` is true.
- Create in the same file: `fun firstTaking(vararg drops: OtherFilesDrop): OtherFilesDrop`. `track` and `drop` go to the first drop that takes the files, and `clear` goes to all of them.
- Modify: `App.kt`: `active = { navigator.current == TopLevelRoute.Settings }`, `onDrop = settingsViewModel::importSkin` (the same path as `Import…`, so clashes and refusals show the same dialogs). Pass `firstTaking(runManyDrop, skinDrop)` where `runManyDrop` is passed today.
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/settings/SkinFileDropTest.kt`:
  - `takesOneJsonOnSettings`.
  - `ignoresWhenNotOnSettings`.
  - `ignoresTwoFiles`.
  - `ignoresNonJson`.
  - `firstTakingFallsThroughToSecond`.
  - `firstTakingClearsAll`.
  - In `SettingsSkinsTest`: `droppedNonSkinJsonIsRefused` (`importSkin` on `{"a":1}` → `SkinDialog.Refused`).

- [ ] **Step 1:** Write the tests. **Step 2:** Run them; they FAIL. **Step 3:** Implement. **Step 4:** Run `./gradlew … :composeApp:jvmTest --tests '*SkinFileDrop*' --tests '*RunManyDrop*' --tests '*SettingsSkinsTest*'`. Expected: PASS. **Step 5:** Commit `feat(skins): drop a skin file on Settings to import it`.

### Task 7: Narrow-width coverage and the full run

**Files:**
- Modify: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/NarrowWidthsTest.kt`: add Settings › Appearance with Custom picked. Its primary action is `New skin…`, and it must be shown and inside the window at 360 dp.

- [ ] **Step 1:** Add the case. **Step 2:** Run `./gradlew … jvmTest`. Expected: every module PASS. **Step 3:** Run `./gradlew … :composeApp:jvmTest -Pscreenshots`. Compare the wide Settings renders under the four built-in styles with `feat/custom-skins`: no changes. **Step 4:** Commit `test(skins): Settings Custom section at narrow widths`.
