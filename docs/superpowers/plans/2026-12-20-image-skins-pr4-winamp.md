# Image skins 4/4: Winamp import Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Import accepts a classic Winamp skin (`.wsz`, or a `.zip` holding Winamp's files). The app converts it once into
an ordinary image skin and shows a summary of what it converted and skipped, with **Use it** and **Open in editor**.

**Architecture:** A new package `skins/winamp/` in `:core:common`.
- `Bmp` decodes BMPs into `Pixels` in pure Kotlin, and `Png` encodes them.
- `WinampZip` reads the zip's known files into memory.
- `WinampConverter` builds a `SkinFile` and its PNG pieces in a folder, plus summary rows.

`SkinRepository.import` routes Winamp files through the converter, then through the same install step `.vwrskin`
packages use. Settings shows a summary dialog and picks the skin only on **Use it**.

**Tech Stack:** Kotlin; `java.util.zip` (`ZipInputStream`, `Deflater`, `CRC32`); Compose Material 3 for the dialog;
Skia (`org.jetbrains.skia.Image.makeFromEncoded`) for the preview. No AWT, Swing or ImageIO in app sources.

**Spec:** `docs/superpowers/specs/2026-12-20-image-skins-design.md` (sections "Winamp import", "Skins on disk, inbox
and import", "Motion", "Tests"). Mockup: `docs/superpowers/specs/2026-12-20-image-skins/mockup/index.html`
("Import a Winamp skin").

**Branch:** `feat/image-skins-4` off `feat/image-skins` after #179 merges. The PR goes into `feat/image-skins`.

## Global Constraints

- Only classic `.wsz` / `.zip` bitmap skins. Winamp 3/5 modern skins (`.wal`, XML and scripts) are not supported.
- File names in the zip are matched ignoring case, and one top-level folder in the zip is looked through. `__MACOSX/`
  and `.DS_Store` are ignored.
- Every image the importer writes is the Winamp piece scaled 2× with nearest-neighbour, with slices doubled to match
  and `"pixelated": true`. No `@2x` files are written.
- Hover: Winamp has none, so the button slots get `brightness: 1.08` on hover.
- Parts with no Winamp source keep Material recipes, recolored by the imported colors.
- The new skin is named from the file (`Bronze Age.wsz` → "Bronze Age"), with author "Imported from Winamp".
- Contrast warnings from the imported colors are listed in the summary. They don't block the import.
- The import never touches the user's other skins and never changes their pick until they press **Use it**.
  **Open in editor** adds the skin and opens the editor without picking it. Closing the dialog keeps the skin added
  but not picked.
- Name clashes ask Replace / Keep both, as for every import. A sample's name gets a number without asking.
- Package limits (1/4) bind the Winamp zip too: 512 entries, 32 MB inflated in total, 8 MB per file. Every
  image is at most 4096 × 4096 px, checked from the BMP header before any pixel buffer is allocated.
- No `java.awt`, `javax.swing` or `javax.imageio` in any `jvmMain` source (`NoAwtToolkitTest`). Tests may use
  ImageIO to write BMPs.
- The app and its tests ship no third-party Winamp skins. Tests build their own BMPs.
- Motion:
  - The progress bar fills smoothly.
  - Summary rows stagger in, each with a short rise and fade.
  - The new skin row pops in.
  - Under reduce motion, rows appear at once and nothing pops.
- UI must work at 360, 520, 700 and 1000 dp windows (repo `CLAUDE.md`).

## Decisions made here (rulings against the spec)

1. **No ImageIO.** The spec says the importer reads BMPs with `javax.imageio`, but `NoAwtToolkitTest` bans it in
   app sources because it can start AWT. A pure-Kotlin BMP decoder and PNG encoder replace it.
2. **Scrollbar gets colors, not images.** The app's scrollbar draws only colors (`skinScrollbarStyle` reads the
   fill's first color). The summary row says "Thumb colors from genex.bmp".
3. **Frames are composed.** Winamp splits a frame into pieces, and our 9-slice needs one image per part. The
   converter pastes the pieces into one small image per frame kind, with slices at the piece edges (Task 3's layout).
4. **The importer writes no `dark` block.** Winamp skins have one look.
5. **Only colors from `genex.bmp`'s pixels, not its scrollbar art.** Of `genex.bmp`'s art, only the button pieces
   are cut.

## Review Focus

1. A real-world BMP variant: 4-bit or 1-bit palette, RLE8, a top-down image (negative height), or a BITMAPV5 header.
   Expected: it decodes, or that file is skipped with a reason row. Never a crash, and never a failed import of the
   whole skin. (Task 1 tests each variant; Task 4 tests the skip row.)
2. `gen.bmp` smaller than Winamp's layout (cropped skins). Expected: that group is skipped with "smaller than
   Winamp's layout", and the rest still converts (Task 3 test).
3. A `.zip` that is really a `.vwrskin`. Expected: it is still imported as a package, not misread as Winamp
   (Task 4 test).
4. A `pledit.txt` with odd formatting: `#rrggbb` without `#`, lowercase keys, CRLF line endings, a BOM, or junk lines.
   Expected: the colors it can read are used, and the rest is ignored (Task 2 test).
5. The import dialog at a 360 dp window with many rows. Expected: the rows scroll, and both buttons stay visible
   (Task 5 test).

---

### Task 1: BMP decoder, PNG encoder, pixel ops

**Files:**
- Create: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/winamp/Pixels.kt`
- Create: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/winamp/Bmp.kt`
- Create: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/winamp/Png.kt`
- Test: `core/common/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/skins/winamp/BmpTest.kt`
- Test: `core/common/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/skins/winamp/PngTest.kt`

**Interfaces:**
- Produces:
  - `class Pixels(val width: Int, val height: Int, val argb: IntArray)`, with:
    - `operator fun get(x: Int, y: Int): Int`
    - `fun crop(x: Int, y: Int, w: Int, h: Int): Pixels`, which throws `IllegalArgumentException` when the rectangle
      is out of bounds
    - `fun scale2x(): Pixels` (nearest)
    - `fun flipVertical(): Pixels`
    - `fun average(): Int` (opaque ARGB mean of R, G and B)
    - `companion fun blank(w: Int, h: Int, argb: Int): Pixels`
    - `fun paste(src: Pixels, x: Int, y: Int)` (mutates in place)
  - `object Bmp { const val MAX_SIDE = 4096; fun decode(bytes: ByteArray): Result<Pixels> }`
  - `object Png { fun encode(p: Pixels): ByteArray }`

- [ ] **Step 1: Write failing tests.** BmpTest writes each variant and checks the decoded pixels exactly:
  - The test writes 24-bit and 8-bit indexed BMPs with `ImageIO`, using `BufferedImage.TYPE_INT_RGB` and
    `TYPE_BYTE_INDEXED`.
  - It writes the other variants by hand with a small test-only writer: 4-bit, 1-bit, 32-bit BI_RGB, 16-bit 555,
    32-bit BI_BITFIELDS, RLE8, RLE4, top-down (negative height), BITMAPV5HEADER (124), OS/2 core header (12),
    and rows padded to 4 bytes with an odd width (e.g. 3 px).
  - Tests:
    - `decodesEveryVariant`: a 3×2 image with 6 distinct colors in each variant decodes to the same `argb`, alpha
      `0xFF`.
    - `refusesHugeBeforeAllocating`: a 54-byte header claiming 100000 × 100000 fails with a message containing
      "larger than 4096". Pass the header bytes only; the test must not need gigabytes.
    - `truncatedFailsCleanly`: the first half of a valid BMP gives `Result.failure`, not an exception.
    - `unknownCompressionFails`: compression 4 (JPEG) fails with a message containing "unsupported".
    - `notABmpFails`: a PNG's bytes fail.
  - PngTest:
    - `roundTrip`: `Png.encode(p)` read back with `ImageIO.read` gives the same ARGB.
    - `passesSkinImageCheck`: write the encoded PNG to a temp file; `SkinImageFiles.check(path)` reports no problem.
    - `scale2xIsNearest`: each source pixel becomes a 2×2 block of the same color.
    - `averageOfTwoColors`: black and white give `0xFF7F7F7F` or `0xFF808080`.
- [ ] **Step 2: Run** `./gradlew -Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process :core:common:jvmTest --tests '*skins.winamp*'`
  Expected: FAIL to compile (no `Bmp`).
- [ ] **Step 3: Implement.**
  - `Bmp.decode` reads the `BM` file header, then an info header of 12, 40, 52, 56, 108 or 124 bytes.
  - It supports:
    - BI_RGB at 1, 4, 8, 16 (555), 24 and 32 bits
    - BI_BITFIELDS at 16 and 32 bits
    - RLE8 and RLE4
  - It handles bottom-up and top-down images, and treats alpha as opaque.
  - It reads with bounds checks and turns any index error into `Result.failure` ("The BMP is damaged.").
  - It checks width and height against `MAX_SIDE` before allocating.
  - `Png.encode` writes RGBA 8-bit with filter 0, one IDAT through `Deflater`, and `CRC32` per chunk.
- [ ] **Step 4: Run** the same command. Expected: PASS. Then run `:composeApp:jvmTest --tests '*NoAwtToolkitTest*'`.
  Expected: PASS.
- [ ] **Step 5: Commit** `feat(skins): BMP decoder and PNG encoder for the Winamp importer`

### Task 2: Reading a Winamp zip, and its colors

**Files:**
- Create: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/winamp/WinampZip.kt`
- Create: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/winamp/WinampColors.kt`
- Test: `core/common/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/skins/winamp/WinampZipTest.kt`
- Test: `core/common/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/skins/winamp/WinampColorsTest.kt`
- Test helper: `core/common/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/skins/winamp/TestWinampSkin.kt`. It
  builds `gen.bmp`, `genex.bmp`, `pledit.bmp`, `pledit.txt` and `main.bmp` with chosen colors at Task 3's
  rectangles, and zips them, with or without a top folder and with mixed-case names. Tasks 3 and 4 reuse it.

**Interfaces:**
- Consumes: `Pixels`, `Bmp` (Task 1).
- Produces:
  - `object WinampZip`:
    - `fun looksLikeWinamp(source: Path): Boolean`: true when, after the one-top-folder rule, the zip holds no
      `skin.json` and at least one of `main.bmp`, `gen.bmp`, `genex.bmp`, `pledit.bmp`, `pledit.txt`.
    - `fun read(source: Path): Result<Map<String, ByteArray>>`: keys are lowercased base file names. It keeps the
      `.bmp` and `.txt` files it knows (below), and lists other names only.
    - `val KNOWN = setOf("main.bmp", "gen.bmp", "genex.bmp", "pledit.bmp", "pledit.txt")`
    - `val PLAYER = setOf("cbuttons.bmp", "playpaus.bmp", "posbar.bmp", "volume.bmp", "balance.bmp",
      "shufrep.bmp", "monoster.bmp", "titlebar.bmp", "eqmain.bmp", "eq_ex.bmp", "eqmain_ex.bmp", "video.bmp",
      "mb.bmp", "avs.bmp")`
    - `val FONTS = setOf("numbers.bmp", "nums_ex.bmp", "text.bmp")`
    - `val OTHER = setOf("viscolor.txt", "region.txt")`
    - `read` also returns the names it found in `PLAYER`, `FONTS` and `OTHER`, through
      `data class WinampFiles(val known: Map<String, ByteArray>, val player: Set<String>, val fonts: Set<String>, val other: Set<String>)`.
      So the signature is `fun read(source: Path): Result<WinampFiles>`.
  - `object WinampColors`:
    - `fun pledit(text: String): Map<String, Int>`: keys are lowercase `normal`, `current`, `normalbg`,
      `selectedbg` and `font` (as a string, through a separate `fun pleditFont(text: String): String?`). Values
      are opaque ARGB.
    - `fun genex(p: Pixels): Map<String, Int>`: reads the pixel at `(x, 0)` for `x` in the table below.
    - `fun roles(pledit: Map<String, Int>, genex: Map<String, Int>, mainAverage: Int?): Map<String, Int>`

The `genex.bmp` color pixels are in row `y = 0`:

| x | Key |
|---|---|
| 48 | `itemBg` |
| 50 | `itemFg` |
| 52 | `windowBg` |
| 54 | `buttonText` |
| 56 | `windowText` |
| 58 | `divider` |
| 74 | `scrollFg` |
| 76 | `scrollBg` |
| 78 | `scrollFgInverse` |
| 84 | `selText` |
| 86 | `selBg` |

`roles` sets each color role from the first source in its list that has the key. A role left unset falls back to
Material.

| Role | Source, first that has it |
|---|---|
| `onSurface`, `onSurfaceVariant` | pledit `normal`, genex `windowText` |
| `primary` | pledit `current`, genex `selBg` |
| `surface`, `background`, `surfaceContainer`, `surfaceContainerHigh` | pledit `normalbg`, genex `windowBg`, `mainAverage` |
| `secondaryContainer` | pledit `selectedbg`, genex `selBg` |
| `onSecondaryContainer` | genex `selText` |
| `outline`, `outlineVariant` | genex `divider` |

- `onPrimary` is black or white, whichever has more contrast against `primary`.
- `onSecondaryContainer` is chosen the same way when genex gives none.

- [ ] **Step 1: Write failing tests.**
  - `readsCaseInsensitiveInTopFolder`: a zip holding `Bronze/GEN.BMP` and `Bronze/PlEdit.txt` gives keys
    `gen.bmp` and `pledit.txt`.
  - `listsPlayerFontAndOtherFiles`: a zip with `cbuttons.bmp`, `numbers.bmp` and `viscolor.txt` puts each in the
    right set.
  - `looksLikeWinamp`:
    - true for a zip with `main.bmp` only
    - false for a `.vwrskin` (has `skin.json`)
    - false for a zip of `readme.txt`
  - `respectsLimits`: a zip over 32 MB inflated fails with "larger than 32 MB". Use a 100 MB zero entry, and
    assert the result, not timing.
  - `pleditParsing`: `"\uFEFF[Text]\r\nnormal=00FF00\r\nCurrent=#FFFFFF\r\nNormalBG=#000000\r\nSelectedBG=#0000FF\r\nFont=Arial\r\njunk"`
    gives the four colors and the font `Arial`.
  - `genexPixels`: a 96-px-wide BMP with a distinct color at each table x gives the table keys.
  - `rolesPrecedence`:
    - pledit wins over genex.
    - `mainAverage` fills `surface` only when neither text source has it.
    - `onPrimary` is `0xFF000000` for `primary = 0xFFFFFFFF`.
- [ ] **Step 2: Run** `:core:common:jvmTest --tests '*skins.winamp*'`. Expected: FAIL.
- [ ] **Step 3: Implement.**
  - `WinampZip` streams with `ZipInputStream` and counts inflated bytes for every entry, directories included, the
    way `SkinPackage.unpackChecked` does.
  - It reuses `SkinPackage`'s constants: `MAX_ENTRIES`, `MAX_TOTAL`, and the per-file 8 MB limit from
    `SkinImageFiles`.
  - It never writes to disk.
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(skins): read Winamp zips and their colors`

### Task 3: Converting the images

**Files:**
- Create: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/winamp/WinampLayout.kt` (the
  rectangles below)
- Create: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/winamp/WinampConverter.kt`
- Test: `core/common/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/skins/winamp/WinampConverterTest.kt`

**Interfaces:**
- Consumes: `WinampFiles`, `WinampColors` (Task 2); `Pixels`, `Bmp`, `Png` (Task 1); `SkinFile`, `Recipe`,
  `SkinFill.Image`, `SkinFill.Solid`, `SkinColor.Hex`, `SkinSlot`, `SkinState`, `SkinType` (existing).
- Produces:
  - `object WinampConverter`:
    - `fun convert(files: WinampFiles, name: String, installedFonts: Set<String>, out: Path, progress: (Float) -> Unit = {}): Result<WinampConversion>`
    - It writes `out/skin.json` and `out/images/*.png`, and calls `progress` from 0 to 1 as files are done.
  - `data class WinampConversion(val file: SkinFile, val rows: List<WinampRow>, val preview: ByteArray?)`
    - `preview` holds PNG bytes: `main.bmp` at 1×, or else the title bar image.
  - `data class WinampRow(val kind: Kind, val title: String, val detail: String) { enum class Kind { Converted, Skipped, Warning } }`

**Rectangles** (x, y, w, h in Winamp pixels):

From `gen.bmp` (active title row at y = 0):

| Piece | Rectangle |
|---|---|
| `TOP_LEFT` | (0, 0, 25, 20) |
| `TOP_FILL` | (104, 0, 25, 20) |
| `TOP_RIGHT` | (130, 0, 25, 20) |
| `SIDE_LEFT` | (127, 42, 11, 29) |
| `SIDE_RIGHT` | (139, 42, 8, 29) |
| `BOTTOM_LEFT` | (0, 42, 125, 14) |
| `BOTTOM_RIGHT` | (0, 57, 125, 14) |
| `BOTTOM_FILL` | (127, 72, 25, 14) |

From `genex.bmp`:

| Piece | Rectangle |
|---|---|
| `BUTTON` | (0, 0, 47, 15) |
| `BUTTON_PRESSED` | (0, 16, 47, 15) |

From `pledit.bmp`, the fallback when `gen.bmp` is missing or can't be used:

| Piece | Rectangle |
|---|---|
| `P_TOP_LEFT` | (0, 0, 25, 20) |
| `P_TOP_FILL` | (127, 0, 25, 20) |
| `P_TOP_RIGHT` | (153, 0, 25, 20) |
| `P_SIDE_LEFT` | (0, 42, 12, 29) |
| `P_SIDE_RIGHT` | (31, 42, 20, 29) |
| `P_BOTTOM_LEFT` | (0, 72, 125, 38) |
| `P_BOTTOM_RIGHT` | (126, 72, 150, 38) |
| `P_BOTTOM_FILL` | (179, 0, 25, 38) |

These values come from webamp's `skinSprites` and Winamp's `genex` template. Check them against those sources when
hand-testing with a real skin. They are constants in `WinampLayout`, so a correction is one line.

**Composition.** All sizes are in Winamp px before the 2× scale. Every image is written with `scale2x()`, and its
slice is doubled.

- **`images/title.png`** (slot `titleBar`):
  - Pieces `TOP_LEFT | TOP_FILL | TOP_RIGHT`, side by side, 75 × 20.
  - Slice `[0, 25, 0, 25]`, repeat tile.
- **`images/frame.png`** (slots `window`, `panel`, `dialog`, `menu`):
  - Width is `SIDE_LEFT.w + 25 + SIDE_RIGHT.w`.
  - Rows, top to bottom:
    - the bottom row flipped vertically
    - the sides, with the middle filled with role `surface`
    - the bottom row
  - The bottom row is the left `SIDE_LEFT.w` columns of `BOTTOM_LEFT`, then `BOTTOM_FILL` cropped to 25 wide,
    then the right `SIDE_RIGHT.w` columns of `BOTTOM_RIGHT`.
  - Slice `[14, SIDE_RIGHT.w, 14, SIDE_LEFT.w]`, repeat tile.
  - The pledit fallback is the same shape with the `P_` pieces: bottom height 38, sides 12 and 20.
- **`images/button.png`** and **`images/button-pressed.png`** (slots `button`, `outlinedButton`,
  `tonalButton`):
  - The genex pieces, slice `[4, 4, 4, 4]`, repeat stretch.
  - State `hover` has `brightness 1.08`, and state `pressed` uses the pressed image.
  - Text color is genex `buttonText` when present.
- **`scrollbar`:**
  - Fill is `Solid(genex scrollFg)`.
  - State `hover` is `Solid(genex scrollFgInverse)`.
  - Without `genex.bmp`, it is left out.
- **`field`:** fill is `Solid(genex itemBg)` when present.
- **Every image fill:** `pixelated = true`. Every part drawn by an image has `border = none`.
- **`type.font`:** set to the pledit font when `installedFonts` contains it, ignoring case.
- **The file:** `format 2`, `name` = the given name, `author "Imported from Winamp"`, colors = `roles` as
  `SkinColor.Hex`.

**Rows.** Kind ✓ means `Converted` and – means `Skipped`. The titles and details are exact strings.

| Kind | Title | Detail | When |
|---|---|---|---|
| ✓ | `Title bar and window frames` | `From gen.bmp, sliced at Winamp's own edges` (or `From pledit.bmp` when falling back) | frames converted |
| ✓ | `Buttons` | `Normal and pressed images from genex.bmp` | buttons converted |
| ✓ | `Scrollbar` | `Thumb colors from genex.bmp` | scrollbar colors set |
| ✓ | `Text colors` | `<n> colors from pledit.txt` (or `from genex.bmp`) | `n` > 0 |
| ✓ | `Fields and lists` | `Background and selection colors` | field or `secondaryContainer` set |
| – | `Play, pause, stop, eject, volume, balance, EQ` | `Skipped: Scrcpy Vwr has no matching part` | any `PLAYER` file is present |
| – | `Bitmap fonts` | `Skipped: text always uses a font, so it stays readable` | any `FONTS` file is present |
| – | `Visualizer colors and window shape` | `Skipped: Scrcpy Vwr has no matching part` | any `OTHER` file is present |
| – | `Buttons` | `No genex.bmp: buttons keep their drawn look in the skin's colors` | `genex.bmp` is missing |
| – | `<file>` | `<reason>` | a known file fails to decode, or `gen.bmp` / `pledit.bmp` is smaller than its layout (reason `smaller than Winamp's layout`) |
| – | `Font <name>` | `Not installed, so the default font is used` | the pledit font is not installed |

- When neither `gen.bmp` nor `pledit.bmp` gives frames, and no colors were found, `convert` returns
  `Result.failure("This isn't a classic Winamp skin.")`.

- [ ] **Step 1: Write failing tests.** Use `TestWinampSkin`, with distinct colors painted into each rectangle.
  - `framesFromGen`:
    - `title.png` decodes to 150 × 40.
    - Its top-left 50 × 40 is `TOP_LEFT`'s color.
    - The `titleBar` fill is an image with slice `[0, 50, 0, 50]`, pixelated.
    - `window`, `panel`, `dialog` and `menu` use `images/frame.png` with slice `[28, 16, 28, 22]`.
  - `framesFallBackToPledit`: with no `gen.bmp`, the frame rows say `From pledit.bmp` and the frame slice is
    `[76, 40, 76, 24]`.
  - `buttonsWithStates`:
    - `button.png` is 94 × 30.
    - The `button` recipe has pressed = `button-pressed.png` and hover brightness `1.08`.
    - `outlinedButton` and `tonalButton` use the same images.
    - Button text is genex `buttonText`.
  - `scrollbarColors`: the fill is `Solid(Hex(scrollFg))` and hover is `Solid(Hex(scrollFgInverse))`.
  - `skippedRows`: a skin with `cbuttons.bmp`, `text.bmp` and `region.txt` gives the three skipped rows, with the
    exact strings.
  - `smallGenIsSkipped`: a 50 × 50 `gen.bmp` gives a `gen.bmp` row `smaller than Winamp's layout`, and the
    `pledit.bmp` fallback is used.
  - `badBmpIsSkipped`: `genex.bmp` holding junk bytes gives a `genex.bmp` row with the reason, and the rest
    converts.
  - `fontInstalledOrNot`: `Arial` in the installed set (any case) sets `type.font`; otherwise a `Font Arial` row
    appears.
  - `nothingUsableFails`: a skin with only `cbuttons.bmp` fails with "This isn't a classic Winamp skin."
  - `writesParsableSkin`:
    - `SkinParser.parse(out/skin.json)` is `Ok`.
    - Every image path it names exists, and `SkinImageFiles.check` accepts it.
  - `progressReachesOne`: the progress values are nondecreasing and the last is `1f`.
- [ ] **Step 2: Run** `:core:common:jvmTest --tests '*skins.winamp*'`. Expected: FAIL.
- [ ] **Step 3: Implement** `WinampLayout` and `WinampConverter` as above. Write `skin.json` with
  `SkinJson.encode`.
- [ ] **Step 4: Run.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(skins): convert Winamp art into an image skin`

### Task 4: Import routing in the repository

**Files:**
- Modify: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/SkinRepository.kt`
  (`ImportResult.Imported`, `import`, `importPackage`)
- Test: `core/common/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/skins/winamp/WinampImportTest.kt`

**Interfaces:**
- Consumes: `WinampZip`, `WinampConverter`, `WinampConversion`, `WinampRow` (Tasks 2–3).
- Produces:
  - `ImportResult.Imported(val id: SkinId, val notes: List<String> = emptyList(), val winamp: WinampConversion? = null)`
  - `fun import(source: Path, onClash: ClashChoice? = null, progress: (Float) -> Unit = {}): ImportResult`
  - `fun isWinamp(source: Path): Boolean`: true for `.wsz`, and for a `.zip` that `WinampZip.looksLikeWinamp`
    accepts.

**Routing:**
- `.wsz` → Winamp.
- `.zip` → Winamp if `looksLikeWinamp`, otherwise a package.
- `.vwrskin` → a package, as today.
- `.json` → as today.
- The inbox doesn't change (it stays `.json` and `.vwrskin` only).

**Winamp path:**
1. Convert into `.import-<uuid>/`.
2. Hand the folder to the same clash, resolve, aside and install step `importPackage` uses. Extract that step into
   `private fun installPrepared(temp: Path, file: SkinFile, notes: List<String>, onClash: ClashChoice?, onReplace: () -> Unit): ImportResult`
   so both paths share it.
3. Run the contrast lines from the shared check (`checkParsed`, with the temp folder as image base). Each line
   becomes a `WinampRow(Warning, "Contrast", <line>)`, appended to the conversion's rows. Warnings never refuse the
   import.
- The skin name is the file name without its extension.
- A failed conversion gives `ImportResult.Invalid(SkinError.Parse(<message>, null))`.

- [ ] **Step 1: Write failing tests.**
  - `wszImportsAsFolderSkin`:
    - Importing `Bronze Age.wsz` gives `Imported` with `winamp != null`.
    - The entry is named "Bronze Age", author "Imported from Winamp", and its id ends in `/`.
    - `settings.customSkin` is unchanged (the import doesn't pick).
  - `zipRouting`:
    - A Winamp `.zip` gets `winamp != null`.
    - A `.vwrskin` renamed to `.zip` is imported as a package, with `winamp == null`.
  - `clashAsksThenReplaces`:
    - A second import of the same `.wsz` gives `Clash("Bronze Age")`.
    - With `Replace`, there is one "Bronze Age".
    - With `KeepBoth`, there is "Bronze Age 2" (or whatever `uniqueName` gives).
  - `sampleNameGetsNumber`: a `.wsz` named like a sample skin is added with a number, without asking.
  - `contrastWarningsListedNotBlocking`: pledit `normal` = `normalbg` = `#808080` gives `Imported`, with at least
    one `Warning` row.
  - `otherSkinsUntouched`: the bytes of an existing user skin folder are identical after the import.
  - `failedConversionLeavesNoTemp`: a `.wsz` holding only `readme.txt` is `Invalid`, and no `.import-*` is left.
  - `progressCallback`: the `import` progress reaches `1f`.
- [ ] **Step 2: Run** `:core:common:jvmTest --tests '*Skin*'`. Expected: the new tests FAIL.
- [ ] **Step 3: Implement** as above. Existing import tests must still pass unchanged.
- [ ] **Step 4: Run** `:core:common:jvmTest`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(skins): Import takes Winamp skins`

### Task 5: Settings import flow and the summary dialog

**Files:**
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/settings/SettingsViewModel.kt`
  (`SkinDialog`, `importWith`)
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/settings/SettingsFileDialogs.kt`: the
  chooser offers `json`, `vwrskin`, `wsz` and `zip`.
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/settings/SkinFileDrop.kt`: accepts the
  same four extensions.
- Create: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/settings/WinampImportDialog.kt`
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/settings/SkinDialogs.kt` (show it)
- Modify: `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/ui/settings/SkinList.kt`: the new skin's
  row pops in. Use `Modifier.animateItem` if the list is lazy; otherwise a scale-and-fade entrance keyed on the
  skin's id. Nothing pops under reduce motion.
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/settings/WinampImportTest.kt` (VM)
- Test: `composeApp/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/ui/settings/WinampImportDialogSceneTest.kt`

**Interfaces:**
- Consumes: `SkinRepository.import(source, onClash, progress)`, `isWinamp`, `ImportResult.Imported.winamp`
  (Task 4).
- Produces:
  - `SkinDialog.Winamp(val fileName: String, val progress: Float, val result: WinampDone?)`
  - `data class WinampDone(val id: SkinId, val name: String, val rows: List<WinampRow>, val preview: ByteArray?)`
  - On `SettingsViewModel`:
    - `fun useImportedSkin()`: picks the skin and closes the dialog.
    - `fun openImportedSkin()`: calls `editSkin(id)` and closes, without picking.
    - `fun closeImport()`: closes and keeps the skin.

**Flow:**
1. `importWith` on a Winamp source first shows `SkinDialog.Winamp(fileName, 0f, null)`.
2. Progress updates that dialog's `progress`.
3. On `Imported` with `winamp`, it sets `result` and does **not** call `pickSkin`.
4. A `Clash` replaces the dialog with the existing Clash dialog. `resolveClash` re-runs and shows the Winamp dialog
   again.
5. `Invalid` and `Failed` show `Refused`, as today.
6. Non-Winamp imports behave exactly as today.

**Dialog (mockup):**
- Title: `Importing <fileName>`.
- A `LinearProgressIndicator` with `progress = animateFloatAsState(progress, tween(300))`.
- A preview of up to 120 × 60 dp. The PNG bytes are decoded once with `remember(preview)` through
  `Image.makeFromEncoded(...).toComposeImageBitmap()`, drawn with `FilterQuality.None`.
- A status line under the preview, the same row as the preview:
  - `Reading the skin's images…` while converting
  - then `Converted <n> groups of parts` plus ` · skipped player controls` when that row exists
- Rows in a scrollable column. Each row shows:
  - a mark: `✓` Converted, `–` Skipped, `!` Warning (Warning uses `colorScheme.error`)
  - the title, with the detail below it in `bodySmall`
- Each row enters with a rise of 8 dp and a fade, staggered 60 ms × index, using `layoutSpring()` for the offset
  and a short tween for alpha.
- Buttons, which appear when `result != null`: `Open in editor` (outlined), then `Use it` (filled), end-aligned.
- Dismissing (Esc or a click outside) calls `closeImport()`.
- Under `LocalReduceMotion`, the progress bar and rows snap, and there is no stagger.
- At a 360 dp window, the rows scroll and the buttons stay inside the window.

- [ ] **Step 1: Write failing tests.**
  - VM (`WinampImportTest`, with a real `SkinRepository` on a temp dir and the Task 2 test skin):
    - `importShowsSummaryWithoutPicking`: after importing a `.wsz`, the dialog is `Winamp` with `result != null`,
      and `customSkin` is unchanged.
    - `useItPicks`: `useImportedSkin()` sets `customSkin` to the new id, and the dialog is null.
    - `openInEditorDoesNotPick`: `openImportedSkin()` calls a fake `SkinEditorWindows.open` with the id. The pick
      is unchanged and the dialog is null.
    - `closeKeepsSkin`: after `closeImport()`, the skin is in `entries` and is not picked.
    - `clashThenSummary`: a second import gives a Clash; `resolveClash(KeepBoth)` gives the Winamp dialog with a
      result.
    - `jsonImportUnchanged`: importing a `.json` still picks at once.
  - Scene (`WinampImportDialogSceneTest`):
    - Run at 360, 520, 700 and 1000 dp, with `LocalReduceMotion` set explicitly.
    - With 12 rows: `Use it` and `Open in editor` are shown and inside the window, and no text is squeezed under
      40 px.
    - With motion on, mid-stagger, row 0's alpha is strictly between 0 and 1, then it settles at 1.
    - With reduce motion, every row is at alpha 1 on the first frame.
- [ ] **Step 2: Run** `./gradlew -Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process :composeApp:jvmTest --tests '*Winamp*'`
  Expected: FAIL.
- [ ] **Step 3: Implement** as above.
- [ ] **Step 4: Run** `:composeApp:jvmTest --tests '*Winamp*' --tests '*SettingsSkins*' --tests '*SkinFileDrop*' --tests '*NoAwtToolkitTest*'`.
  Expected: PASS. Then run the full `jvmTest`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(skins): Winamp import summary in Settings`
