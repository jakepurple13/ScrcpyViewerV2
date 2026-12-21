# Custom style: image skins (level 3)

Date: 2026-12-20. Mockup (agreed with the user): https://claude.ai/artifact/QUiPPG2ik5ouy8AjhGVdfG. A copy is in
`2026-12-20-image-skins/mockup/` next to this file.

Builds on `2026-12-19-custom-style-skins-design.md` (levels 1 and 2: JSON skins, recipes, patterns, the editor, the AI
skill). Everything that spec delivers stays as it is; this spec adds images. Work starts after `feat/custom-skins`
merges to `main`.

## Why

Users want looks that drawn shapes can't make: wood, brushed chrome, leather, a real Winamp skin. Those need texture
images. The images come from people and their AI: the user brings or draws them, or hands a texture to an AI agent
("here's wood.png, make Scrcpy Vwr wooden"). Classic Winamp skins (`.wsz`) should also load, converted once into the
app's own image format.

## Goals

- **Image fills.** Any part's fill, in any state, can be an image drawn as a 9-slice: four edges that set what stays
  fixed (corners) and what tiles or stretches (edges and middle).
- Everything level 1 and 2 support keeps working, and mixes freely with images: an image panel with drawn text
  colors, a drawn border, a shadow.
- **Skin packages.** A skin with images is a folder; it travels as one `.vwrskin` file (a zip).
- **Editor image section** (mockup): Recipe or Image per part, an image per state, a picker, draggable slice guides
  with number fields, Tile or Stretch, a separate dark image.
- **AI skill:** the agent can build an image skin from images the user gives it and drop it in the skins inbox.
- **Winamp import:** Import accepts `.wsz`. The app converts it into an ordinary image skin and shows a summary of
  what it converted and what it skipped (user's decision).

## Non-goals

- The app ships no textures and no texture library. (User's decision: the art comes from people and their AI.)
- Winamp 3 and 5 "modern" skins (`.wal`, XML and scripts). Only classic `.wsz` / `.zip` bitmap skins.
- Winamp's player parts: play, pause, stop, eject, volume, balance, position bar, EQ, visualizer, bitmap number and
  text fonts. Scrcpy Vwr has no matching parts; the import summary lists them as skipped.
- Text drawn from images. Text is always a font, so it stays readable and the contrast checks still work.
- Changing layout, sizes or motion (same as level 1).
- Animated images (GIF, APNG), SVG, WebP.
- An online gallery or share links.

## Anti-goals

- A shared skin must never read anything outside its own folder, and never run anything. A package can't escape
  its folder when unpacked (no `..`, no absolute paths, no links).
- A huge or broken image must never hang or crash a window. Limits are checked before decoding, and a part whose
  image can't be drawn falls back to its recipe (or Material).
- Plain JSON skins must not get heavier or change: a skin without images stays one `.json` file, format 1.
- Importing a Winamp skin must never touch the user's other skins or change their pick until they say "Use it".

## Decisions (from the user)

1. Support both our own image format and Winamp skins. Winamp skins come in through an importer that converts them
   once into our format; the app draws only one kind of image skin.
2. The art comes from users and their AI (options A and C); no built-in materials library.
3. Approach A: an image is a fourth kind of fill, beside solid, gradient and pattern (below).
4. The Winamp import shows a summary of what it converted and what it skipped, with **Use it** and **Open in
   editor**.
5. The mockup's editor section and import flow are agreed as shown.
6. Pixel art: any image fill can set `"pixelated": true` to scale with hard pixel edges instead of smoothing. The
   Winamp importer turns it on and scales its pieces 2×. (Chosen over an importer-only fix so hand-made and AI-made
   pixel-art skins stay crisp too.)

## Approaches

- **A. Image as a fill kind (chosen).** `fill` gains `{ "image": … }`. Every slot and state gets images through the
  existing recipe and state layering; text, border, shadow, offset and brightness keep working on top. One new
  rendering path.
- **B. A separate image layer.** A top-level map from slot and state to image that overrides the recipe. Simpler to
  explain, but it duplicates the state logic and needs special rules for mixing an image with a drawn border.
  Rejected.
- **Materials drawn in code** (wood, metal… as procedural shaders). Rejected by the user: the art comes from people.

## The skin package

- A skin with images is a **folder** in `<data dir>/skins/`: `<slug>/skin.json` plus `<slug>/images/…`. A skin
  without images stays a loose `<slug>.json` (unchanged).
- A folder skin's id is its folder name plus `/` (for example `oak-and-chrome/`), so it can't clash with a loose
  file's id. `customSkin` stores it as before.
- **`.vwrskin`** is a zip of the folder's contents (`skin.json` at the root, `images/…`). It is what Export writes
  for an image skin, what Import and the skins inbox accept, and what the AI produces.
- Image paths in `skin.json` are relative to the folder and must stay under `images/`. Allowed: `.png`, `.jpg`,
  `.jpeg`. Names: letters, digits, `-`, `_`, `.`, and `/` for subfolders.
- **Limits** (my call): at most 4096 × 4096 px and 8 MB per image, at most 128 images and 32 MB unpacked per
  package, `skin.json` at most 1 MB (as today). Checked from the zip entry sizes and image headers before anything
  is decoded. A package over a limit is refused with the reason.
- Unpacking refuses entries with `..`, absolute paths, drive letters, or links, and anything outside `skin.json` and
  `images/`. Unknown extra files are skipped with a note.
- **Converting:** when a loose `.json` skin gets its first image in the editor, Save moves it to a folder
  (`<slug>.json` → `<slug>/skin.json`) and updates `customSkin` if it's the picked skin. (My call: no prompt; the
  user sees no difference.)
- **Unused images:** Save deletes files under `images/` that no recipe uses. (My call.)
- `extends` works across kinds: a folder skin can extend a plain skin and the other way round. An image a skin
  inherits is read from its parent's folder. Export flattens (as today) and copies inherited images into the package.

## The image fill (format 2)

```json
"panel": {
  "fill": {
    "image": "images/oak-panel.png",
    "slice": [9, 9, 9, 9],
    "repeat": "tile",
    "pixelated": false,
    "dark": "images/oak-panel-dark.png"
  },
  "border": { "kind": "none" },
  "text": "$onSurface"
}
```

- `image`: required, a path under `images/`.
- `slice`: `[top, right, bottom, left]` in image pixels at 1×. Optional; default `[0, 0, 0, 0]` (the whole image
  tiles or stretches). Each edge at least 0; top + bottom and left + right less than the image's size, otherwise
  clamped with a warning.
- `repeat`: `"tile"` (default) or `"stretch"`, for the edges and the middle. Corners never stretch. (Tile is the
  default because wood grain and brushed metal smear when stretched.)
- `pixelated`: optional, default `false`. When `true`, the image is scaled with nearest-neighbour sampling (hard
  pixel edges), at any density and for tiled or stretched regions alike. When `false`, scaling is filtered.
- `dark`: optional image for dark mode, using the same `slice`. Without it the same image is used in both modes.
- **Sharp screens:** `oak-panel@2x.png` next to `oak-panel.png` is used automatically on screens at 1.5× density and
  up. `slice` stays in 1× pixels. Without an `@2x` file the 1× image is scaled with filtering.
- **Size:** one image pixel at 1× is one dp. A part is drawn at its own size, as today; the image never sets size or
  layout.
- States override the fill like any other key: `"states": { "pressed": { "fill": { "image":
  "images/chrome-pressed.png", "slice": [8,8,8,8] } } }`. A state with no image of its own uses the normal image.
- Corner clipping, `brightness` and `offset` apply to image fills as to other fills. `border`, `shadow` and `text`
  draw as usual; the editor's "Image" mode sets `border` to `none` because the image usually holds its own frame.
- **Format numbers:** a skin that uses an image fill anywhere is `"format": 2`. The app writes format 1 for skins
  without images, so they still load in older versions. A format 1 file with an `image` fill keeps today's behavior
  (unknown, falls back). A loose `.json` with image fills is an error: "Images need a skin folder or a .vwrskin".
- **Errors and warnings:** a missing image, an image over the limits or one that won't decode is a warning on the
  row and the part falls back to the rest of its recipe (or Material); the skin still loads.
- **Contrast:** for a part whose fill is an image, contrast checks use the average color of the image's middle
  region (the area inside the slice) as the background. (My call.)

## Rendering

- `SkinFill.Image(path, slice, repeat, darkPath)` joins the model in `:core:common`; the resolver turns it into
  `PartFill.Image` in `:core:ui` with decoded images. The resolver flattens the `extends` chain, so it records each
  image fill's source folder (the skin that set it) in `:core:common`; that is how an inherited image is read from
  its parent's folder. (My call.)
- One **9-slice painter** in `:core:ui` draws a `PartFill.Image` into a part's bounds: nine source rects to nine
  destination rects, edges and middle tiled (an image shader with repeat, or a loop) or stretched, at the window's
  density.
- **Loading:** images decode off the main thread when a skin resolves and are cached per skin version (keyed by
  file and modified time). While a skin's images load, the parts draw their recipe without the image; the switch
  uses the existing theme reveal. Memory: the cache holds only the picked skin's images and the editor drafts'.
- A changed image file reloads like a changed `skin.json` (the folder watcher sees the whole folder).

## Skins on disk, inbox and import

- `SkinRepository` lists loose `*.json` files and folders that contain a `skin.json`. Duplicate, Delete and Show in
  folder handle folders. Changing a folder skin's name (in the editor) keeps its folder name and id, as a loose
  file's name change keeps its file name today. (My call.)
- **Import…** accepts `.json`, `.vwrskin` and `.wsz` (and `.zip`, read as Winamp if it holds Winamp's files,
  otherwise as `.vwrskin`). Dropping any of these on Settings imports it. Name clashes ask Replace / Keep both, as
  today.
- **Export…** writes `.json` for a plain skin and `.vwrskin` for an image skin.
- **Skins inbox** (`<data dir>/skins-inbox`, from level 2): also accepts `*.vwrskin`. Same rules as `.json`: the app
  checks it, adds it only with no errors or warnings, picks it, and moves a bad one to `rejected/` with a
  `.error.txt`.

## Winamp import

Classic Winamp skins are zips of BMP images plus a few text files. The importer, in `:core:common`, reads them with
`javax.imageio` (BMP in, PNG out) and writes an ordinary image skin folder. File names in the zip are matched
ignoring case, and a single top-level folder inside the zip is looked through.

| Winamp file | Becomes |
|---|---|
| `gen.bmp` (general window frame, Winamp 2.9+) | `titleBar` (active title pieces), `window`, `panel`, `dialog`, `menu` frames, sliced at Winamp's fixed piece sizes |
| `genex.bmp` (general buttons and scrollbar) | `button` and the other button slots: normal and pressed images; `scrollbar` thumb and track, normal and pressed; its color pixels become `colors` roles |
| `pledit.txt` (playlist colors) | `onSurface` (Normal), `primary` (Current), `surface` / `surfaceContainer…` (NormalBG), `secondaryContainer` (SelectedBG); `Font` becomes `type.font` if installed |
| `pledit.bmp` (playlist frame and scrollbar) | Used for frames and scrollbar when `gen.bmp` or `genex.bmp` is missing (older skins) |
| `main.bmp` | Its average color fills `colors` roles the text files leave out; the image itself is not used |
| Everything else (`cbuttons`, `playpaus`, `posbar`, `volume`, `balance`, `shufrep`, `monoster`, `numbers`, `text`, `eq*`, `viscolor.txt`, `region.txt`) | Skipped and listed |

- **Size:** every image the importer writes is the Winamp piece scaled 2× with nearest-neighbour (slices doubled to
  match), with `"pixelated": true`, so pieces are sized like the app's own parts and stay crisp on any screen. No
  `@2x` files are written. (User's decision 6.)
- Hover states: Winamp has none; the importer sets `brightness: 1.08` on hover for the button slots. (My call.)
- Parts with no Winamp source keep Material recipes recolored by the imported colors.
- The new skin is named from the file (`Bronze Age.wsz` → "Bronze Age"), author "Imported from Winamp".
- Contrast warnings from the imported colors are listed in the summary; they don't block (unlike the AI inbox).
- **Summary dialog** (mockup): a progress bar while converting, a small preview of the skin's main image, then rows
  of what became what (✓) and what was skipped (–) with a one-line reason each. Buttons: **Use it** (picks the skin)
  and **Open in editor** (adds it, opens the editor, doesn't pick). Closing the dialog keeps the skin added but not
  picked. The skin row appears in the list with a pop-in.

## The skin editor

In the inspector, for the picked slot and state (mockup):

- **Draw with: Recipe / Image.** Image keeps the rest of the recipe (text, shadow, font…) and sets `border` to
  `none`; switching back to Recipe restores the fill the part had before, within the editor session.
- **Image for:** for slots with states, a row of thumbnails, one per supported state; a state without its own image
  shows the normal one dimmed with "Same as normal".
- **File row:** thumbnail, file name, size in px and whether an `@2x` file is present; **Replace…** opens the system
  file dialog (PNG or JPEG). The picked file is copied into the skin's `images/` folder (an `@2x` sibling comes
  along if present), never referenced where it is.
- **Stretch edges:** the image drawn large on a checkerboard, with four draggable guides labeled with their values,
  and four number fields. Guides follow the pointer in the same frame; arrow keys move a focused guide by 1 px.
  Each drag is one undo step.
- **Middle and edges: Stretch / Tile.**
- **Pixelated** checkbox: "Keep hard pixel edges (for pixel art)".
- **Dark mode: Same image / Own image.** Own image slides in a second file row (spring height, fade) for the dark
  image.
- A note under the section: text and its colors come from the skin's colors.
- The preview updates live as guides move. The picked part is outlined in the preview; for state images the preview
  forces that state, as it does today.
- The Code view shows the image fills like any other JSON.
- Parts list: a part with an image fill shows "image" under its name.
- **Window sizes:** the image section is a column in the inspector; the slicer scales to the inspector's width.
  At narrow widths (inspector under the preview) the slicer keeps its full width. Checked at 360, 520, 700 and
  1000 dp per the repo rules.

## The AI skill

- `skins.md` gains an "Image skins" part: the package layout, the image fill keys, the limits, how to choose slice
  edges for a frame image, and how to zip a package on each OS (`zip -r` on macOS and Linux, `tar -a -c -f x.zip`
  on Windows).
- The agent works from images the user gives it (copies them into `images/`, never references them in place). It
  may also crop or tint them with tools it has. If the user gives no image, it makes a drawn skin as today and says
  images would need a texture.
- The agent writes `<name>.vwrskin` to the skins inbox. `AiSkill.VERSION` goes up so Settings offers the update.

## Motion

- Slice guides follow the pointer directly (no animation); the preview follows in the same frame.
- The dark image row expands with `layoutSpring()` and fades; Recipe / Image fades the image section.
- Import summary: progress bar fills smoothly, rows stagger in with a short rise and fade, the new skin row pops in.
- Under reduce motion: rows appear at once, no pop, the expand snaps.

## Delivery (my call)

A `feat/image-skins` branch off `main`, started only after `feat/custom-skins` merges to `main` (user's decision:
"We will plan that after this gets merged in"); the plan is written against `main` at that point, with sub-PRs into it, each merging on green
CI; the user hand-checks the whole branch before it merges to `main`:

1. Format 2 image fill, folder skins and `.vwrskin` packages in `SkinRepository` (list, import, export, duplicate,
   delete, limits, unpack safety), the 9-slice painter and image loading, contrast over images.
2. The editor's image section, converting a loose skin to a folder on Save, pruning unused images.
3. The skins inbox accepting `.vwrskin` and the AI skill's image part.
4. The Winamp importer and its summary dialog.

## Tests

- Parser: the image fill keys, defaults, slice clamping, format 1 vs 2, loose `.json` with images refused, paths
  outside `images/` refused.
- Packages: unpack refuses `..`, absolute paths and links; every limit (image px, image bytes, count, total);
  round trip export → import; flattening copies inherited images.
- Painter: a 9-slice image drawn at several sizes (corners unchanged, edges tiled or stretched), `@2x` picked at 2×,
  `pixelated` keeps hard edges (no in-between colors) while filtered scaling blends them,
  missing image falls back to the recipe.
- Contrast over an image uses the middle region's average.
- Repository: folder listing beside loose files, conversion on first image, pruning, a changed image reloads.
- Editor: scene tests of the image section at 360, 520, 700 and 1000 dp; dragging a guide updates the slice and is
  one undo step.
- Inbox: a valid `.vwrskin` is added and picked; a bad one is rejected with a reason.
- Winamp: a small test skin built by the test itself (BMPs written with `ImageIO`, not a real Winamp skin): the
  mapping table, a skin without `gen.bmp` falling back to `pledit.bmp`, a nested folder in the zip, case-insensitive
  names, the skipped list. The app and the tests ship no third-party Winamp skins.
- Screenshot tests: one image skin on the Devices screen and the "All parts" sheet.

## Left to the builder

- How the 9-slice painter tiles (image shader per region or a loop of draws).
- Winamp's exact piece rectangles in `gen.bmp`, `genex.bmp` and `pledit.bmp`, and which roles `genex.bmp`'s color
  pixels map to.
- The image cache's structure and when it frees images.
- How the summary dialog is built (Material dialog or a sheet), within the mockup's look.
