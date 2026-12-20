# Image skins 2/4: the editor's image section — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** In the skin editor, any part can be drawn with an image: pick the file, set the stretch edges on a slicer,
tile or stretch, pixelated, a dark image. Saving a loose skin that now uses images turns it into a folder skin, and
saving drops images the skin no longer uses.

**Architecture:** Each open editor gets a private staging folder `<skins>/.edit-<uuid>/images/`, seeded with the
skin's own images. Picked files are copied there, and the draft's image fills resolve against it, so the preview
draws them before anything is saved. Save hands the draft text and the staging folder to
`SkinRepository.saveWithImages`. It writes the folder skin, copies only the images the text uses, converts a loose
skin, and returns the skin's id, which may be new. The UI is a new image section in the slot inspector plus a slicer
composable.

**Tech Stack:** Kotlin, Compose Multiplatform desktop, Skia via `SkinImageCache` (`:core:ui`), Koin, JUnit scene tests.

**Spec:** `docs/superpowers/specs/2026-12-20-image-skins-design.md`: "The skin editor", "Motion", "Skins on disk"
and Delivery item 2. Mockup: `docs/superpowers/specs/2026-12-20-image-skins/mockup/index.html`.

**Branch:** `feat/image-skins-2` off `feat/image-skins`, created after PR #177 merges. PR into `feat/image-skins`.

## Global Constraints

- **Gradle:** every run is `./gradlew -Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process …`.
  Only one Gradle build runs at a time.
- **No AWT image code in app sources:** no `javax.imageio` or `java.awt` in `jvmMain` (`NoAwtToolkitTest`). Read
  image sizes with `SkinImageFiles.size`. Decode with `SkinImageCache` (Skia). Tests may use ImageIO to make PNGs.
- **Image limits** are those of `SkinImageFiles.check`: 4096 × 4096 px, 8 MB, PNG or JPEG only. The skin budget is
  `SkinImageFiles.MAX_SKIN_PIXELS`. Image paths match the parser: `images/…` with the lowercase `images/` prefix.
- **Never follow links** when copying or deleting skin files. Never write outside the skins folder.
- **Window sizes:** every new UI works at 360, 520, 700 and 1000 dp. Wide layouts stay as they are today.
- **Motion** (repo CLAUDE.md, `AdaptiveMotion.kt`):
  - Every size or position change uses `layoutSpring()`.
  - The dark image row expands with a spring height and a fade.
  - Switching Recipe / Image fades the image section.
  - Slice guides follow the pointer in the same frame, with no animation.
  - Under `LocalReduceMotion` the expand snaps.
  - Tests pass motion or `LocalReduceMotion` explicitly.
- **Copy** (exact strings, from the spec):
  - "Draw with", "Recipe", "Image", "Image for", "Same as normal", "Replace…", "Stretch edges", "Middle and edges",
    "Stretch", "Tile", "Pixelated", "Keep hard pixel edges (for pixel art)", "Dark mode", "Same image", "Own image".
  - Note under the section: "Text and its colors come from the skin's colors."
  - Parts list sub-label: "image".
- **Commits:** end with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

## Decisions made here (the spec leaves them to the builder)

- **Staging folder:**
  - Its name is `.edit-<uuid>`. The repository already ignores names that start with `.`.
  - It is deleted when the editor closes. Stale ones are swept at `start()`, like `.import-*`.
  - Within an editor session it is only ever added to, so undo and redo back to an earlier image still draw it.
- **Replace never overwrites.**
  - The picked file is copied as `images/<stem>.<ext>`. The stem is the source name reduced to `[A-Za-z0-9_.-]`, and
    the extension is lowercase.
  - On a clash ignoring case, `-2`, `-3`… is added.
  - An `@2x` sibling is copied beside it as `<stem>@2x.<ext>` if it passes `check`.
- **A file that fails `check` is refused.** Nothing changes, and the editor shows the failure
  "Couldn't use that image: <reason>".
- **Choosing "Image" with no image yet** opens the file dialog straight away. Cancel leaves the part on Recipe.
- **A new image's fill:**
  - `slice` is `[q, q, q, q]` with `q = min(w, h) / 4`, using integer division.
  - `repeat` is the format default, Tile. `pixelated` is false.
  - Replacing the file of an existing fill keeps its slice, repeat, pixelated and dark, with the slice clamped to the
    new size.
- **Recipe → Image** sets `border` to `SkinBorder(kind = BorderKind.None)` and remembers the part's previous fill and
  border for the session. Image → Recipe restores both, or clears both when nothing was remembered.
- **Save of a skin with images:**
  - A loose skin becomes `<skins>/<slug(name)>/`, given a unique folder name the way `duplicate` does it. Its old
    `.json` is deleted only after the folder is complete.
  - A loose skin with no images stays loose and saves as today.
  - When the id changes, the editor's window follows it (`SkinEditorWindows.retarget`), and so does
    `AppSettings.customSkin` when it named the old id.

## Review Focus

1. **Undo after a Replace** brings back the earlier image, and the preview still draws it. The staging folder must not
   have dropped it. Test in Task 2.
2. **Saving a loose skin that is the picked style** converts it to a folder, and the app keeps showing that skin. It
   must not fall back to Material because `customSkin` still names the old `.json`. Test in Task 2.
3. **Picking a bad file** (a `.png` that is really text, a 5000 px image, a 9 MB JPEG) changes nothing and says why.
   Test in Task 2.
4. **Two picked files named `wood.png`** from different folders both stay, as `wood.png` and `wood-2.png`. The first
   must never be overwritten. Test in Task 1.
5. **Closing without saving** leaves no staging folder behind, and a crash's leftover `.edit-*` folder is gone after
   the next start. Tests in Tasks 1 and 2.

---

### Task 1: Staging and saving images in `SkinRepository`

**Files:**
- Modify: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/SkinRepository.kt`
- Test: `core/common/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/skins/SkinEditImagesTest.kt`

**Interfaces:**
- Produces (all public on `SkinRepository`):
  - `fun stageImages(id: SkinId): Path`: creates `<dir>/.edit-<uuid>/images/` and copies the folder skin's `images/`
    into it, following no links. A loose skin or a sample gets it empty. Returns the `.edit-<uuid>` folder.
  - `fun addImage(staging: Path, source: Path): Result<String>`: refuses a source that fails
    `SkinImageFiles.check(source)`, with that reason as the message. Otherwise copies the source, plus its `@2x`
    sibling when that passes `check`, under the name rules above. Returns `"images/<name>"`.
  - `fun draftImages(file: SkinFile, staging: Path): Pair<SkinFile, List<String>>`: `checkImages(file, staging)` made
    public under this name. Fills get `base = staging` and their stamps; bad ones drop, with notes.
  - `fun saveWithImages(id: SkinId, text: String, staging: Path): Result<SkinId>`: see Step 3.
  - `fun discardStaging(staging: Path)`: deletes the staging tree, best-effort. It refuses a path that is not a direct
    child of `dir` whose name starts with `.edit-`.
- `sweepLeftovers()` also deletes `.edit-*`.

- [ ] **Step 1: Write the failing tests** in `SkinEditImagesTest`, using a temp skins dir and PNGs from ImageIO:
  - `stageCopiesFolderImages`: a folder skin with `images/a.png` stages it. A loose skin stages an empty `images/`.
  - `addImageNeverOverwrites`: adding `x/wood.png`, then `y/WOOD.png`, returns `images/wood.png`, then
    `images/wood-2.png`. Both files exist with their own bytes.
  - `addImageCopiesHiDpiSibling`: with `src/a.png` and `src/a@2x.png`, both `a.png` and `a@2x.png` land in staging.
  - `addImageRefusesBadFiles`: a text file named `b.png` and a 4097 × 1 PNG both fail. The message equals
    `SkinImageFiles.check`'s reason, and staging is unchanged.
  - `addImageSanitizesName`: `my wood (1).PNG` becomes `images/my-wood--1-.png`. The name parses as an image path.
  - `saveConvertsLooseSkin`:
    - Saving the loose `oak.json` with text using `images/a.png` returns `SkinId("oak/")`.
    - `oak/skin.json` holds the text, `oak/images/a.png` exists, and `oak.json` is gone.
    - The entry loads with no error.
  - `saveConvertsToUniqueFolder`: when a folder `oak/` already exists, the result is `oak-2/`.
  - `saveKeepsLooseWithoutImages`: a loose skin whose text has no image fills stays `oak.json`, with the same id.
  - `savePrunesUnusedImages`: a folder skin with `a.png`, `b.png` and `b@2x.png`, saved with text using only
    `b.png`, keeps `b.png` and `b@2x.png`, and `a.png` is gone.
  - `saveFailureLeavesSkinAsItWas`: make the staging folder lack an image the text uses. The save fails, and the old
    folder's `skin.json` and `images/` are byte-identical.
  - `discardAndSweep`: `discardStaging` removes the folder, and refuses `dir` itself and `dir/oak/`. A stale
    `.edit-x/` is gone after `start()`.

- [ ] **Step 2: Run them and watch them fail**

Run: `./gradlew -Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process :core:common:jvmTest --tests '*SkinEditImagesTest*'`
Expected: compile failure on the new API.

- [ ] **Step 3: Implement** under the `writing { }` lock, reusing `copyTree`, `deleteTree`, `uniqueFolder`,
  `writeAtomic` and `inside`. `saveWithImages` does this:
  1. Parse the text, and refuse a failed parse. If the file has no image fills and the skin is loose, call `save`.
  2. The target is `folderOf(id)`, or a new `uniqueFolder(slug(name))` for a loose skin.
  3. Build `<target>/.images-new-<uuid>/` holding only the used paths (`path` and `dark` of every fill) and their
     `@2x` siblings, copied from the staging folder. A used path that is missing from staging fails the save.
  4. Swap the folders:
     - Move the old `images/` to `.images-old-<uuid>`.
     - Move the new folder to `images/`.
     - Write `skin.json` with `writeAtomic`.
     - Delete the old folder.
  5. On any failure, restore the old `images/`, or delete the new target folder when it was a conversion, then
     rethrow.
  6. For a conversion, delete the loose `.json` last. Then `rescan()` and return the folder id.

- [ ] **Step 4: Run the tests and watch them pass.** Also run `:core:common:jvmTest --tests '*Skin*'`.
  Expected: PASS.

- [ ] **Step 5: Commit** `feat(skins): stage and save editor images`.

### Task 2: Image edits in the view model

**Files:**
- Modify: `feature/skins/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/editor/SkinEdits.kt`
- Modify: `feature/skins/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/editor/SkinEditorViewModel.kt`
- Modify: `feature/skins/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/skins/editor/SkinEditorContent.kt`
  (calls `onDuplicated(old, new)` when `state.id` changes after a save, and runs the picker for images)
- Test: `feature/skins/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/skins/editor/SkinEditorImagesTest.kt`
  and `SkinEditsTest.kt`

**Interfaces:**
- Consumes everything Task 1 produces.
- Produces, in `SkinEdits.kt`:
  - `fun SkinFile.imageAt(slot: SkinSlot, state: SkinState?): SkinFill.Image?`: the part's own image fill.
  - `fun SkinFile.withImage(slot: SkinSlot, state: SkinState?, image: SkinFill.Image?): SkinFile`: sets the image
    fill.
- Produces, on `SkinEditorViewModel`:
  - A constructor parameter `settings: AppSettings`, placed after `skins`.
  - `val staging: Path?` in `SkinEditorState`.
  - `fun useImage(slot: SkinSlot, state: SkinState?, source: Path)`
  - `fun useDarkImage(slot: SkinSlot, state: SkinState?, source: Path?)` (null means "Same image")
  - `fun useRecipe(slot: SkinSlot, state: SkinState?)`
  - `fun setSlice(slot: SkinSlot, state: SkinState?, slice: List<Int>, gesture: Any?)`
  - `fun setRepeat(slot: SkinSlot, state: SkinState?, repeat: SliceRepeat)`
  - `fun setPixelated(slot: SkinSlot, state: SkinState?, on: Boolean)`
  - `fun imageFile(path: String): Path?`: the staged file for a draft path, or null.

- [ ] **Step 1: Write the failing tests** in `SkinEditorImagesTest`, with a real `SkinRepository` on a temp dir and a
  fake `AppSettings`:
  - `previewDrawsStagedImage`: after `useImage(Button, null, png)`, the light spec's Button recipe has an image fill
    whose `base` is the staging folder and whose `stamp` is not 0.
  - `useImageSetsBorderNoneAndRecipeRestores`:
    - A Button with a solid fill and an outline border gets the image fill and `BorderKind.None` after `useImage`.
    - After `useRecipe`, the solid fill and the outline border are back.
    - Each step is one undo step.
  - `undoAfterReplaceStillDraws`:
    - Use `a.png`, then Replace with `b.png`, then `undo()`.
    - The fill path is `images/a.png` again, and the file still exists in staging.
  - `badFileChangesNothing`:
    - A text file named `x.png` is refused.
    - The text is unchanged, and `failure` is `"Couldn't use that image: not a PNG or JPEG image"`.
    - Use the exact reason `check` gives.
  - `sliceDragIsOneUndoStep`: three `setSlice` calls with one gesture, then `endGesture()`, then `undo()`, give back
    the slice from before the drag.
  - `sliceClampsToImage`: on a 40 × 20 image, `setSlice([15, 30, 15, 30])` stores slices that fit:
    - `top + bottom ≤ 20` and `left + right ≤ 40`, keeping each pair's ratio.
    - Negative values become 0.
  - `saveConvertsAndFollows`:
    - Start from a loose `oak.json` that `AppSettings.customSkin` names. Add an image, then `save()`.
    - `state.id` becomes `SkinId("oak/")`, and `customSkin` becomes `"oak/"`.
    - `canUndo` is unchanged.
  - `saveLeavesOtherPickedSkinAlone`: when `customSkin` names another skin, it is unchanged.
  - `stagingRemovedOnClear`: after the view model is cleared, the staging folder is gone.
  - In `SkinEditsTest`: `withImage` on a state writes the state recipe's fill, and `withImage(…, null)` removes only
    the fill.

- [ ] **Step 2: Run them and watch them fail.**
  Run: `… :feature:skins:jvmTest --tests '*SkinEditorImagesTest*' --tests '*SkinEditsTest*'`
  Expected: compile failure.

- [ ] **Step 3: Implement.**
  - `open(id)` calls `stageImages(id)` on `Dispatchers.IO`. Opening another id discards the old staging first.
  - `onCleared` calls `discardStaging`.
  - `reparse()` resolves `draftImages(parsed.file, staging)` instead of the bare file. Its notes join `notes`; this
    is how the preview finds draft images.
  - The remembered Recipe fills and borders are a map keyed by `"slot/state"` in the view model, and are not undone.
  - `save()` calls `saveWithImages` when the draft uses images or the skin is a folder skin, and `save` otherwise.
    On a new id:
    - Set `state.id` without resetting history.
    - Update `customSkin` with `settings.update { if (it.customSkin == old.value) it.copy(customSkin = new.value) else it }`.
  - `SkinEditorContent`:
    - Watch `state.id`. When it changes from one non-null value to another without `open`, call
      `onDuplicated(old, new)`.
    - Image pickers use `dialogsOf().open("Choose an image", listOf("png", "jpg", "jpeg"), multiple = false)` on
      `onPickerThread`.

- [ ] **Step 4: Run the tests and watch them pass.** Also run `:feature:skins:jvmTest` and
  `:composeApp:jvmTest --tests '*FullGraphTest*'`; the new view model parameter must resolve in Koin.
  Expected: PASS.

- [ ] **Step 5: Commit** `feat(skins): image edits in the skin editor view model`.

### Task 3: The image section in the inspector

**Files:**
- Create: `feature/skins/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/skins/editor/inspector/ImageSection.kt`
- Modify: `…/inspector/SlotInspector.kt`
  - Add a "Draw with" row above the Fill rows.
  - In Image mode, the Fill and Border rows are hidden and `ImageSection` is shown. Text, corner, shadow, nudge,
    brightness and font rows stay.
- Test: `feature/skins/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/skins/editor/inspector/ImageSectionTest.kt`

**Interfaces:**
- Consumes the view model functions from Task 2, which `SlotInspector` receives as lambdas the way it gets `onEdit`.
- Produces `@Composable internal fun ImageSection(image: SkinFill.Image, slot: SkinSlot, state: SkinState?, file: SkinFile, imageFile: (String) -> Path?, enabled: Boolean, actions: ImageActions, modifier: Modifier = Modifier)`.
  `ImageActions` is an internal class holding the lambdas: replace, replaceDark, sameDark, slice, sliceDone, repeat,
  pixelated, pickState.
- The slicer slot is `SliceEditor`, from Task 4. Until Task 4 lands it is four number fields with the labels "Top",
  "Right", "Bottom" and "Left".

- [ ] **Step 1: Write the failing scene tests** in `ImageSectionTest`, with `LocalReduceMotion` provided:
  - `drawWithSwitches`:
    - "Draw with" shows "Recipe" and "Image".
    - Picking Image calls the replace action. Picking Recipe calls `useRecipe`.
    - In Image mode, no "Fill" or "Border" label is shown.
  - `fileRowShowsNameSizeAndHiDpi`: a 48 × 24 `wood.png` with a `wood@2x.png` sibling shows "wood.png",
    "48 × 24 px" and "@2x", and a "Replace…" button.
  - `stateThumbnails`:
    - A Button image shows one thumbnail for Normal and one for each of its states.
    - A state with no own image shows "Same as normal".
    - Clicking a thumbnail calls `pickState`.
  - `repeatAndPixelated`:
    - "Middle and edges" shows "Stretch" and "Tile", and picks call `repeat`.
    - The "Pixelated" checkbox shows "Keep hard pixel edges (for pixel art)" and toggles.
  - `darkOwnImageRowExpands`:
    - "Same image" shows one file row.
    - Choosing "Own image" calls replaceDark. With a dark path set, a second file row is shown.
    - With motion on, after one frame its height is strictly between 0 and its full height; once settled, it is
      full.
    - Under reduce motion, it is full on the first frame.
  - `noteShown`: "Text and its colors come from the skin's colors." is present.
  - `narrowWidths`: at 360, 520, 700 and 1000 dp inspector widths:
    - Every label above is inside the bounds.
    - No text is squeezed under 40 px, as in `NarrowWidthsTest`'s check.

- [ ] **Step 2: Run them and watch them fail.** Run: `… :feature:skins:jvmTest --tests '*ImageSectionTest*'`

- [ ] **Step 3: Implement.**
  - Reuse `ChoiceRow`, `SubRow` and `AdaptiveRow`.
  - Thumbnails decode with `SkinImageCache.load(file, SkinImageFiles.stamp(listOf(file)), hiDpi = false)` in a
    `produceState`, starting from `SkinImageCache.peek`. They are drawn fitted into a 48 dp box on a checkerboard.
  - The dark row uses `AnimatedVisibility` with `expandVertically(layoutSpring())` and `fadeIn`, snapping under
    reduce motion.
  - The section fades in and out with Recipe / Image through `AnimatedContent` or `Crossfade`, with a short tween.

- [ ] **Step 4: Run the tests and watch them pass.** Also run `:feature:skins:jvmTest`.

- [ ] **Step 5: Commit** `feat(skins): image section in the skin editor inspector`.

### Task 4: The stretch-edge slicer

**Files:**
- Create: `feature/skins/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/skins/editor/inspector/SliceEditor.kt`
- Modify: `…/inspector/ImageSection.kt` (use it)
- Test: `feature/skins/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/skins/editor/inspector/SliceEditorTest.kt`

**Interfaces:**
- Produces `@Composable internal fun SliceEditor(bitmap: SkinBitmap?, size: Pair<Int, Int>, slice: List<Int>, pixelated: Boolean, enabled: Boolean, onSlice: (List<Int>) -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier)`.
- Produces `internal fun dragSlice(slice: List<Int>, edge: Int, deltaImagePx: Float, size: Pair<Int, Int>): List<Int>`.
  `edge` is 0 = top, 1 = right, 2 = bottom, 3 = left. The result rounds to whole pixels, clamps to
  `0..(extent - opposite)`, and leaves the other edges as they were.

- [ ] **Step 1: Write the failing tests:**
  - `dragSliceClamps`: on 40 × 20, dragging top by +100 gives `top = 20 - bottom`, and dragging left by -5 from 2
    gives 0.
  - `guidesFollowPointer`:
    - In a scene 300 dp wide with a 30 × 30 image, the scale is 10 dp per image px.
    - Pressing on the left guide and moving 20 dp calls `onSlice` with left + 2 in that same frame, with no waiting
      for an animation.
    - Release calls `onDone` once.
  - `arrowKeysNudge`: a focused top guide pressed with ↓ gives top + 1, and with ↑ at 0 stays 0. Each key press calls
    `onSlice`, then `onDone`.
  - `numberFieldsEdit`: typing 7 in "Bottom" calls `onSlice` with bottom = 7, clamped.
  - `guideLabels`: each guide shows its value, for example "8 px".
  - `scalesToWidth`: at 200 and 520 dp widths the drawn image fills the width, keeping its aspect ratio. At a 360 dp
    window with the inspector under the preview, it keeps the full inspector width.
  - `pixelatedDrawsHardEdges`: a 2 × 2 checker image with pixelated on, scaled ×50, has a single-color center pixel
    in each quarter.

- [ ] **Step 2: Run them and watch them fail.**

- [ ] **Step 3: Implement.**
  - The image is drawn fitted to the width over a checkerboard, with four dashed guides and value labels.
  - The pointer uses `Modifier.pointerInput` with `detectDragGestures`, picking the nearest guide within 8 dp. Use no
    move cursor; `PointerIcon.Hand` is allowed (repo gotcha).
  - Guides are focusable, with `onKeyEvent` for the arrows.
  - The number fields are an `AdaptiveRow` of four small `OutlinedTextField`s.
  - The `ImageSection` drag gesture is `"<slot>/<state>/slice"`, so a drag is one undo step.

- [ ] **Step 4: Run the tests and watch them pass.** Also run `:feature:skins:jvmTest`.

- [ ] **Step 5: Commit** `feat(skins): stretch-edge slicer`.

### Task 5: Parts list label, screenshots and the full suite

**Files:**
- Modify: `feature/skins/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/skins/editor/PartsList.kt`
  (a sub-label "image" under parts whose own or inherited fill is an image)
- Modify: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/StylesScreenshotTest.kt`, or the editor's
  screenshot test if one exists. Add editor renders with the `oak` test skin picked on Button, light, at 1000 and
  360 dp.
- Test: `PartsListTest.kt`

- [ ] **Step 1: Write the failing test** `imagePartsSayImage`: with the `oak` skin, the Button row shows "image" and
  the Switch row does not.
- [ ] **Step 2: Run it and watch it fail. Step 3: Implement. Step 4: Watch it pass.**
- [ ] **Step 5:** Run `-Pscreenshots` before and after:
  - Existing renders must be byte-identical; report any that differ.
  - Copy the new editor renders to the scratchpad for the controller.
- [ ] **Step 6:** Run the full suite `… jvmTest`, with the output to a file. Report the totals from the test-results
  XML.
- [ ] **Step 7: Commit** `feat(skins): mark image parts, editor screenshots`.
