# Image skins 1/4: format, packages and painter Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Skins can fill any part with a 9-slice image: format 2 image fills, skins stored as folders, `.vwrskin`
import and export, and the painter that draws them.

**Architecture:** `SkinFill.Image` joins the model in `:core:common`; the repository loads folder skins, checks their
images (header only, no decode) and stamps each image fill with its folder and file times so the resolved spec
changes when an image does. `SkinPackage` packs and unpacks `.vwrskin` zips with the spec's limits and path safety.
In `:core:ui`, `PartFill.Image` is decoded off the main thread by `SkinImageCache` and drawn by `drawNineSlice` from
`skinPart`.

**Tech Stack:** Kotlin, Compose Multiplatform desktop (Skia via Skiko), `javax.imageio` (headers, average color),
`java.util.zip`, kotlinx.serialization JSON, JUnit 4 scene tests.

**Spec:** `docs/superpowers/specs/2026-12-20-image-skins-design.md` (builds on
`docs/superpowers/specs/2026-12-19-custom-style-skins-design.md`).

**Branch:** `feat/image-skins-1` off `feat/image-skins`; PR into `feat/image-skins`, merge on green CI.

## Global Constraints

- Gradle: `./gradlew -Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process …`, one build at a
  time.
- Image fill keys, exactly: `image` (required), `slice` `[top, right, bottom, left]` in 1× image pixels (default
  `[0,0,0,0]`), `repeat` `"tile"` (default) or `"stretch"`, `pixelated` (default `false`), `dark` (optional path).
- Image paths are relative to the skin folder, under `images/`; allowed extensions `.png`, `.jpg`, `.jpeg`; names use
  letters, digits, `-`, `_`, `.`, and `/` for subfolders.
- Limits: 4096 × 4096 px and 8 MB per image; 128 images and 32 MB unpacked per package; `skin.json` at most 1 MB.
- A skin that uses an image fill anywhere is written as `"format": 2`; a skin without images is written as
  `"format": 1`.
- A loose `.json` with image fills is an error: `Images need a skin folder or a .vwrskin`.
- A folder skin's id is its folder name plus `/` (`oak-and-chrome/`).
- One image pixel at 1× is one dp. `name@2x.ext` beside `name.ext` is used at density ≥ 1.5. Corners never stretch.
- A missing, oversized or undecodable image is a warning on the row; the part draws the rest of its recipe.
- Unpacking refuses entries with `..`, absolute paths, drive letters, or links, and anything outside `skin.json` and
  `images/` (other files are skipped with a note).
- Contrast over an image fill uses the average color of the image's middle region (inside the slice).
- `internal` unless another module uses it. Commit trailer: `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

## Review Focus

1. A `.vwrskin` whose zip entry sizes lie (header says small, stream is huge): unpacking must stop at the limit while
   streaming, not trust the header. Test in Task 3.
2. A slice larger than the part (a 9 px frame on a 12 × 6 dp part): corners shrink to fit; nothing draws outside the
   part or with negative size. Test in Task 5.
3. Replacing an image file in a folder skin while the app runs: the next scan sees it and the part redraws with the
   new image. Test in Task 2 (stamp changes) and Task 5 (cache key).
4. Importing a `.vwrskin` named like an existing loose skin with Replace: the loose file is removed and the folder
   takes its place; the picked id moves to the new folder id. Test in Task 3.
5. The skins folder holding a temp unpack folder (`.import-…`) after a crash: scans skip names starting with `.`.
   Test in Task 2.

---

### Task 1: Image fill in the format

**Files:**
- Modify: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/SkinModel.kt`
- Modify: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/SkinParser.kt`
- Modify: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/SkinJson.kt`
- Test: `core/common/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/skins/SkinImageFillTest.kt`

**Interfaces:**
- Produces:
  - `enum class SliceRepeat(val json: String) { Tile("tile"), Stretch("stretch") }`
  - `data class SkinFill.Image(val path: String, val slice: List<Int> = listOf(0,0,0,0), val repeat: SliceRepeat = SliceRepeat.Tile, val pixelated: Boolean = false, val dark: String? = null, val base: String? = null, val stamp: Long = 0L) : SkinFill`
    — `base` (absolute folder path) and `stamp` (newest mtime of its files) are set by the repository, never read
    from or written to JSON.
  - `fun SkinFile.usesImages(): Boolean` (any slot or state has an image fill)
  - `fun SkinFile.imageFills(): List<SkinFill.Image>` and `fun SkinFile.mapImageFills(f: (SkinFill.Image) -> SkinFill?): SkinFile` (null removes the fill)
  - `SkinParser.FORMAT = 2`; `fun SkinParser.isImagePath(path: String): Boolean`

- [ ] **Step 1: Write the failing tests** in `SkinImageFillTest`:
  - `parsesFullImageFill`: format 2 file with `{"image":"images/oak.png","slice":[9,8,7,6],"repeat":"stretch","pixelated":true,"dark":"images/oak-dark.png"}` on `panel` → `SkinFill.Image("images/oak.png", listOf(9,8,7,6), SliceRepeat.Stretch, true, "images/oak-dark.png")`.
  - `imageFillDefaults`: `{"image":"images/a.png"}` → slice `[0,0,0,0]`, `Tile`, `pixelated == false`, `dark == null`.
  - `imageInStateParses`: `button.states.pressed.fill` image parses.
  - `refusesPathsOutsideImages`: each of `"oak.png"`, `"images/../x.png"`, `"/abs/images/a.png"`, `"images/a.gif"`, `"images//a.png"`, `"C:/images/a.png"` → `SkinParse.Failed` whose message contains `must be a .png or .jpg under images/`.
  - `negativeSliceRefused`: `"slice":[-1,0,0,0]` → Failed, message contains `slice`.
  - `formatOneImageIsNote`: format 1 file with an image fill → `Ok`, fill null, a note containing `image fill isn't supported`.
  - `format3Refused`: `"format": 3` → Failed `Made for a newer version of Scrcpy Vwr (format 3).`
  - `writerRoundTripsImageAndPicksFormat`: `SkinJson` of a file with an image fill writes `"format": 2` and the keys
    in order `image, slice, repeat, pixelated, dark`, omitting defaults; parsing it back gives an equal file. A file
    without images is written `"format": 1` even when `SkinFile.format == 2`.
  - `baseAndStampNeverWritten`: a fill with `base`/`stamp` set writes neither key.

- [ ] **Step 2: Run, expect FAIL** (unresolved `SkinFill.Image`).
  Run: `./gradlew -Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process :core:common:jvmTest --tests '*SkinImageFillTest*'`

- [ ] **Step 3: Implement.** Parser: an `"image"` key in a fill object is the image kind; only when the file's
  `format >= 2` (format 1 keeps the note). Path check: `^images/(?:[A-Za-z0-9_.-]+/)*[A-Za-z0-9_.-]+\.(?:png|jpe?g)$`
  case-insensitive on the extension, plus no segment equal to `..` or `.`. Writer: `format` written as
  `if (usesImages()) 2 else 1`. Every `when (fill)` over `SkinFill` in `:core:common` gets an `Image` branch (the
  compiler lists them; contrast is Task 4, so there return the "skip" color for now). `:core:ui` and
  `:feature:skins` `when`s get a temporary `is SkinFill.Image -> null` so the build stays green (Task 5 replaces the
  `:core:ui` one; sub-PR 2 the editor's).

- [ ] **Step 4: Run, expect PASS**, then `:core:common:jvmTest :core:ui:jvmTest :feature:skins:jvmTest` all green.

- [ ] **Step 5: Commit** `feat(skins): image fill in the skin format (format 2)`

### Task 2: Folder skins in the repository

**Files:**
- Create: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/SkinImageFiles.kt`
- Modify: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/SkinRepository.kt`
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/settings/SettingsViewModel.kt:149` (missing-skin name strips a trailing `/`)
- Test: `core/common/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/skins/SkinFolderTest.kt`

**Interfaces:**
- Consumes: Task 1's `SkinFill.Image`, `usesImages`, `mapImageFills`.
- Produces:
  - `object SkinImageFiles { const val MAX_PX = 4096; const val MAX_BYTES = 8L * 1024 * 1024; fun check(file: Path): String? }`
    — reads the header only (`ImageIO.getImageReaders` on an `ImageInputStream`), returns null when fine, otherwise
    one of: `missing`, `larger than 8 MB`, `larger than 4096 × 4096 px`, `not a PNG or JPEG image`.
  - `fun SkinImageFiles.hiDpi(file: Path): Path` (the `@2x` sibling path; may not exist)
  - `SkinRepository.pathOf(id: SkinId): Path` (`<dir>/<x>/skin.json` for folder ids, `<dir>/<file>` otherwise)
  - `SkinRepository.folderOf(id: SkinId): Path?` (null for loose and built-in skins)
  - `SkinEntry.fileName` is `"<folder>/"` for folder skins.
  - `SkinWarning.Note` lines for images: `Image images/x.png: <reason>`.

- [ ] **Step 1: Write the failing tests** in `SkinFolderTest` (temp dir; write PNGs with `ImageIO.write`):
  - `listsFolderBesideLooseFile`: `oak/skin.json` (format 2, panel image `images/p.png`, the PNG present) and
    `plain.json` → two entries, ids `oak/` and `plain.json`, no errors, no warnings.
  - `imageFillsGetBaseAndStamp`: `lookup()("Oak")` image fill has `base == dir.resolve("oak").toString()` and
    `stamp == ` the PNG's mtime (millis).
  - `changedImageChangesStamp`: set the PNG's mtime +5 s, `rescan()`, the resolved spec differs from before
    (`resolve(SkinId("oak/"), false) != old`).
  - `missingImageWarnsAndDropsFill`: no PNG → entry has no error, one `Note` warning `Image images/p.png: missing`,
    and the resolved panel recipe's fill is null.
  - `oversizedImageWarns`: a 4097 × 1 PNG → warning ending `larger than 4096 × 4096 px`; an 8 MB + 1 byte file
    (PNG header then padding) → `larger than 8 MB`.
  - `darkImageChecked`: missing `dark` file → warning names the dark path; the light image still draws (fill kept,
    `dark` null).
  - `looseJsonWithImagesIsError`: `bad.json` format 2 with an image fill → `SkinError.Parse("Images need a skin folder or a .vwrskin", null)`.
  - `folderWithoutSkinJsonIgnored` and `dotFoldersSkipped`: `junk/` (no `skin.json`) and `.import-1/skin.json` are
    not listed.
  - `saveWritesSkinJsonInFolder`: `save(SkinId("oak/"), text)` writes `oak/skin.json`.
  - `duplicateCopiesFolder`: `duplicate(SkinId("oak/"))` makes `oak-copy/` (or the next free slug) with `skin.json`
    and `images/p.png`, name `Oak copy`.
  - `deleteRemovesFolder`: `delete(SkinId("oak/"))` removes the whole folder.
  - `childInheritsParentImageFromParentFolder`: loose `kid.json` extends `Oak` → resolved panel fill `base` is the
    `oak` folder.

- [ ] **Step 2: Run, expect FAIL.**
  Run: `./gradlew -Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process :core:common:jvmTest --tests '*SkinFolderTest*'`

- [ ] **Step 3: Implement.** `userFiles()` returns loose `*.json` files and `<folder>/skin.json` for folders that
  hold one; names starting with `.` are skipped. `load` gives folder skins id `<folder>/`, then for each image fill
  (light and `dark`) runs `SkinImageFiles.check`; a failing light image drops the fill (`mapImageFills` → null), a
  failing dark image drops only `dark`; each failure adds a `Note` warning. Surviving fills get `base` and `stamp`
  (max mtime of the image, its dark image and their `@2x` siblings). A loose file with `usesImages()` is the parse
  error above. `fingerprint()` includes every file under each folder's `images/` (name, size, mtime). `save`,
  `export` (loose only until Task 3), `duplicate`, `delete` use `pathOf`/`folderOf`; folder copy and delete walk the
  tree (no links followed: `Files.walk` without `FOLLOW_LINKS`, skip `Files.isSymbolicLink`). Warnings from image
  checks join the existing `warnings(spec, notes)` list.

- [ ] **Step 4: Run, expect PASS**, then `:core:common:jvmTest` and `:composeApp:jvmTest --tests '*Settings*'` green.

- [ ] **Step 5: Commit** `feat(skins): skins can be folders with images`

### Task 3: `.vwrskin` packages: import and export

**Files:**
- Create: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/SkinPackage.kt`
- Modify: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/SkinRepository.kt` (`import`, `export`, new `exportExtension`)
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/settings/SettingsFileDialogs.kt:36-39`, `SettingsViewModel.kt:607`, `SkinFileDrop.kt:18`
- Modify: `feature/skins/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/skins/editor/SkinEditorContent.kt:240`
- Test: `core/common/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/skins/SkinPackageTest.kt`

**Interfaces:**
- Consumes: Task 2's `pathOf`, `folderOf`, `SkinImageFiles`.
- Produces:
  - `object SkinPackage { const val EXTENSION = "vwrskin"; const val MAX_IMAGES = 128; const val MAX_TOTAL = 32L * 1024 * 1024; fun unpack(zip: Path, into: Path): Result<List<String>>; fun pack(skinJson: String, images: Map<String, Path>, target: Path): Result<Unit> }`
    — `unpack` returns notes for skipped files; failures carry the reason as the exception message.
  - `SkinRepository.exportExtension(id: SkinId): String` — `"vwrskin"` when the flattened skin uses images, else `"json"`.
  - `SkinRepository.import(source: Path, onClash: ClashChoice?)` accepts `.json` and `.vwrskin` (by extension, case ignored).
  - `SettingsFileDialogs.chooseSkinExport(suggestedName: String, extension: String)`.

- [ ] **Step 1: Write the failing tests** in `SkinPackageTest` (build zips with `ZipOutputStream` in the test):
  - `roundTrip`: export folder skin `oak/` to `oak.vwrskin`, delete the folder, import it → `Imported(SkinId("oak/"))`,
    same `skin.json` text, same image bytes.
  - `refusesTraversal`: entries `../evil.png`, `/abs.png`, `C:/x.png`, `images/../../x.png` → each `unpack` fails
    with a message containing `outside the skin`; nothing is written outside `into`.
  - `skipsOtherFiles`: `readme.txt` and `__MACOSX/x` → unpacked, notes list both as skipped.
  - `limits`: 129 images → `more than 128 images`; total over 32 MB → `larger than 32 MB`; one image over 8 MB →
    `larger than 8 MB`; `skin.json` over 1 MB → `larger than 1 MB`.
  - `lyingEntrySizeStopsWhileStreaming`: an entry whose zip header size is 10 bytes but whose data is 9 MB (write
    with `ZipOutputStream` STORED and a patched header, or DEFLATED with a forged size) → fails with `larger than 8 MB`
    and the temp folder is gone.
  - `missingSkinJson`: zip without `skin.json` → `Invalid(Parse("The package has no skin.json.", null))`.
  - `replaceLooseWithPackage`: loose `oak.json` named `Oak`, import `Oak` package with `Replace` → `oak.json` gone,
    `Imported(SkinId("oak/"))`.
  - `keepBothRenames`: same with `KeepBoth` → name `Oak 2`, folder `oak-2/`.
  - `exportFlattensInheritedImages`: loose `kid.json` extends folder skin `Oak` → `exportExtension == "vwrskin"`;
    the exported package's `skin.json` has no `extends`, and its panel image is inside the package's `images/`
    (renamed `p-2.png` style on a clash) and loads after import.
  - `plainSkinExportsJson`: a loose skin without images → `exportExtension == "json"` and export writes JSON as today.
  - `tempFolderRemovedOnFailure`: after any failed import the skins folder has no `.import-*` entry.

- [ ] **Step 2: Run, expect FAIL.**
  Run: `./gradlew -Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process :core:common:jvmTest --tests '*SkinPackageTest*'`

- [ ] **Step 3: Implement.** `unpack` streams each entry through a counting copy that fails past the per-entry and
  total limits (never trusting `ZipEntry.size`); names are normalized with `/`, checked against the rules, and the
  resolved target must `startsWith(into)`. `import` of a package unpacks into `<dir>/.import-<uuid>/`, parses
  `skin.json`, runs the same clash logic as `.json`, then moves the folder to the unique folder for the slug
  (`uniqueFolder(slug)`: `slug`, `slug-2`, …, never clashing with a loose `slug.json` either); the temp folder is
  deleted in `finally`. `export` of an image skin flattens (as today), copies each image (and its `@2x`) from its
  fill's `base` into `images/`, rewriting paths on a name clash, then `pack`s. UI: the import dialog accepts
  `json` and `vwrskin`; drop accepts both; Export suggests `<slug>.<exportExtension(id)>` in Settings and the editor.

- [ ] **Step 4: Run, expect PASS**, then `:core:common:jvmTest :composeApp:jvmTest :feature:skins:jvmTest` green.

- [ ] **Step 5: Commit** `feat(skins): .vwrskin packages for import and export`

### Task 4: Contrast over images

**Files:**
- Modify: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/SkinResolver.kt` (`ResolvedSkinSpec.dark`)
- Modify: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/SkinContrast.kt`
- Modify: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/SkinImageFiles.kt` (`middleAverage`)
- Modify: `SkinRepository.kt` (`warnings` passes the averager)
- Test: `core/common/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/skins/SkinContrastImageTest.kt`

**Interfaces:**
- Produces:
  - `ResolvedSkinSpec.dark: Boolean = false` (set by `SkinResolver.resolve`)
  - `fun contrastWarnings(spec: ResolvedSkinSpec, imageColor: (SkinFill.Image) -> Long? = { null }): List<ContrastWarning>`
    — called with the dark image when `spec.dark` and the fill has `dark`; null means skip the check.
  - `fun SkinImageFiles.middleAverage(file: Path, slice: List<Int>): Long?` (opaque `0xFFRRGGBB`; null when the file
    can't be read; the whole image when the slice leaves no middle)

- [ ] **Step 1: Write the failing tests:**
  - `imagePaneUsesMiddleAverage`: panel image 20 × 20, a black 5 px frame around a white middle, slice `[5,5,5,5]`,
    text `#000000` → no PaneText warning (white middle); swap to white text → a PaneText warning.
  - `darkSpecUsesDarkImage`: light image white middle, dark image black middle, text `$onSurface` with light
    `#000000` and dark `#ffffff` → no warnings in either mode.
  - `unreadableImageSkipsCheck`: averager returns null → no PaneText warning and no crash.
  - `middleAverageWholeImageWhenSliceFillsIt`: slice `[10,10,10,10]` on 20 × 20 → average of the whole image.

- [ ] **Step 2: Run, expect FAIL.** `… :core:common:jvmTest --tests '*SkinContrastImageTest*'`

- [ ] **Step 3: Implement** the `Image` branch in `fillColor` via `imageColor`; the repository's averager resolves the
  path against `base` and caches by `(path, stamp)`.

- [ ] **Step 4: Run, expect PASS**, then `:core:common:jvmTest` green.

- [ ] **Step 5: Commit** `feat(skins): contrast checks read image fills`

### Task 5: The 9-slice painter

**Files:**
- Modify: `core/ui/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/theme/skin/ResolvedSkin.kt` (`PartFill.Image`)
- Create: `core/ui/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/theme/skin/SkinImages.kt` (cache, loader, `rememberSkinImage`)
- Create: `core/ui/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/theme/skin/NineSlice.kt` (`drawNineSlice`)
- Modify: `core/ui/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/theme/skin/SkinDraw.kt` (`skinPart`)
- Test: `core/ui/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/theme/skin/NineSliceTest.kt`, `SkinImagesTest.kt`

**Interfaces:**
- Consumes: Task 1's `SkinFill.Image` (with `base`, `stamp`), Task 2's `SkinImageFiles.check`/`hiDpi`, Task 4's
  `ResolvedSkinSpec.dark`.
- Produces:
  - `data class PartFill.Image(val file: Path, val stamp: Long, val slice: List<Int>, val repeat: SliceRepeat, val pixelated: Boolean) : PartFill`
    — `ResolvedSkin` picks `dark` when `spec.dark` and it is set, resolving against `base`; a fill with no `base`
    resolves to null (no image).
  - `class SkinBitmap(val image: ImageBitmap, val scale: Int)` (`scale` 2 for an `@2x` file)
  - `object SkinImageCache { suspend fun load(file: Path, stamp: Long, hiDpi: Boolean): SkinBitmap?; const val MAX_PIXELS = 64L * 1024 * 1024 }`
  - `@Composable fun rememberSkinImage(fill: PartFill.Image): SkinBitmap?`
  - `fun DrawScope.drawNineSlice(bitmap: SkinBitmap, slice: List<Int>, repeat: SliceRepeat, pixelated: Boolean)`

- [ ] **Step 1: Write the failing tests** (draw into an `ImageBitmap` with `CanvasDrawScope` at density 1, read
  pixels with `toPixelMap()`):
  - `cornersStayFixed`: 3 × 3 source (distinct color per cell), slice `[1,1,1,1]`, drawn at 9 × 9 → pixel (0,0) is
    the top-left color, (8,8) bottom-right, (4,0) top-edge color, (4,4) middle color.
  - `tileRepeatsStretchSmears`: 4 × 1 middle of alternating red, blue columns (slice 0), drawn 8 × 1 pixelated:
    Tile → columns red, blue, red, blue, red, blue, red, blue; Stretch → red, red, blue, blue, red, red, blue, blue.
  - `pixelatedKeepsHardEdges`: 2 × 2 black/white checker drawn at 16 × 16: pixelated → every pixel pure black or
    white; not pixelated → at least one pixel in between.
  - `sliceBiggerThanPartShrinksCorners`: slice `[9,9,9,9]` on a 10 × 10 source drawn at 12 × 6 → no exception;
    pixel (0,0) is the corner color and (11,5) the opposite corner color.
  - `hiDpiUsesSourceScale`: a `SkinBitmap` with `scale = 2` (6 × 6 source, each 2 × 2 block one color; slice
    `[1,1,1,1]` in 1× px) drawn at 9 × 9 dp at density 2 (18 × 18 px) → pixels (0,0) and (1,1) are the corner
    color, (2,2) is not.
  - `loadsHiDpiSibling` (SkinImagesTest): `a.png` 10 × 10 and `a@2x.png` 20 × 20 → `load(a, 0, hiDpi = true)` has
    `scale == 2` and width 20; `hiDpi = false` → `scale == 1`.
  - `cacheKeyedByStamp`: same path, new stamp → a new decode (the bitmap reflects the rewritten file).
  - `oversizedRefusedBeforeDecode`: a 4097 px PNG → `load` returns null.
  - `skinPartDrawsImage` (scene test, reduce motion on via `LocalReduceMotion`): a `Box` with `skinPart` whose look
    has an image fill of a solid red PNG → after the load settles, the box's center pixel is red; before the image
    loads, the box shows `defaultFill`.

- [ ] **Step 2: Run, expect FAIL.** `… :core:ui:jvmTest --tests '*NineSliceTest*' --tests '*SkinImagesTest*'`

- [ ] **Step 3: Implement.** Destination edges are `slice[i] * density` px (1 image px = 1 dp); source edges are
  `slice[i] * bitmap.scale`. When left + right (or top + bottom) dest edges exceed the part, scale both down by the
  same factor. Stretch draws each region once with `drawImage(srcOffset, srcSize, dstOffset, dstSize, filterQuality)`;
  Tile steps by the region's dest tile size and crops the last tile's source proportionally. `filterQuality` is
  `FilterQuality.None` when pixelated, else `Low`. `SkinImageCache` decodes on `Dispatchers.IO` with
  `org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap()` after `SkinImageFiles.check` passes, and
  keeps entries up to `MAX_PIXELS` decoded pixels in all (about 256 MB), dropping the least recently used. `skinPart`: an image fill draws in `drawBehind` clipped to the
  shape's outline, in the slot where `background(brush, shape)` sits today, with `defaultFill` underneath while
  loading or when loading fails.

- [ ] **Step 4: Run, expect PASS**, then `:core:ui:jvmTest` green.

- [ ] **Step 5: Commit** `feat(skins): draw image fills as 9-slices`

### Task 6: Screenshot and full suite

**Files:**
- Create: `composeApp/src/jvmTest/resources/skins/oak/skin.json` and `…/oak/images/*.png` (small committed images:
  a 24 × 24 wood-colored frame for `panel`, a 16 × 12 button for `button` normal and pressed; slices 6 and 4)
- Modify: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/StylesScreenshotTest.kt`

- [ ] **Step 1:** The test's repository folder gets a copy of `oak/`; add `oak/` to the Custom cases of the Devices
  screen and the All parts sheet. Screenshots render about 3 frames, so before composing, await
  `SkinImageCache.load` for every image of the skin (in `runBlocking`), so the first frame already has them.
  Run: `./gradlew -Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process :composeApp:jvmTest -Pscreenshots --tests '*StylesScreenshotTest*'`
  Expected: new `-oak` images written showing wood panels and the chrome button; the sample and built-in renders
  unchanged (compare before and after).
- [ ] **Step 2:** Run the whole suite: `./gradlew -Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process jvmTest`.
  Expected: 0 failures.
- [ ] **Step 3: Commit** `test(skins): screenshot an image skin`

## Rulings in this plan (my calls)

- `base` and `stamp` ride on `SkinFill.Image` so an inherited image keeps its folder and a changed image changes the
  resolved spec (which is what makes the theme redraw); they never appear in JSON.
- The image cache is a least-recently-used cache capped at 64 M decoded pixels (about 256 MB) instead of tracking
  which skins are live: simpler, and memory stays bounded whatever skins are open.
- Built-in samples stay loose JSON; no image sample ships (the user's decision: the app ships no textures).
- The skins inbox stays `.json` only until sub-PR 3.
