# Custom style: user skins

Date: 2026-12-19. Mockups (agreed with the user): https://claude.ai/artifact/Hfvrb41YuMp1H5Yq93fNHS
(overview and file format), `/editor.html` (the skin editor window), `/flow.html` (Settings flows and where things
live). Copies of the three pages are in `2026-12-19-custom-style-skins/mockup/` next to this file, and the four sample
skins are in `2026-12-19-custom-style-skins/*.json`.

## Why

Users should be able to change the whole look of Scrcpy Vwr the way Winamp skins allowed, without the developer
shipping new looks. Today every look is Kotlin code: `ThemeStyle` is a closed enum (Material, Glass, Soft, Retro 95),
`Styles.kt` builds each style's colors and `StyledControls.kt` branches on the style to draw each control. Adding a
look means writing code. A skin moves the look into a data file that anyone can write, share and load.

## Goals

- A fifth style, **Custom**, beside the four built-in styles. The built-in styles stay exactly as they are.
- A skin is a JSON file. It sets every color, the fonts, corners, borders, shadows and pattern fills, and a recipe
  per control with a variant per state (hover, pressed, selected, checked, focus, disabled).
- A skin restyles every window: main, mirror (toolbar, side panel, quick actions), Logcat, Database, Network, Bug
  report, Raw text, Trace, Markup editor, GIF export, the tray popup and the launch and quit overlay. Never the
  phone's screen.
- A point-and-click **skin editor** in its own window, with a live preview, an inspector, and the file's JSON kept in
  step.
- Import and export of skin files. Four sample skins ship with the app.
- The file format leaves room for bitmap skins (9-slice images) later without breaking v1 files.

## Non-goals

- Bitmap skins (Winamp's 9-slice images). Planned later; v1 only reserves room in the format.
- Changing layout, sizes, spacing or positions. Every screen keeps its adaptive layouts from 360 dp to full screen.
- Changing motion. Springs, durations and reduce motion stay the app's.
- Code in skins. A skin is data only.
- A skin gallery, share links or online catalogue. v1 shares files.
- Restyling the built-in styles as skins.

## Anti-goals

- A skin must never lock the user out. The editor window's own chrome is never skinned, and there is always a way
  back to a built-in look (see Safety).
- A shared skin must never run anything or read anything outside its own file.
- A broken or half-saved file must never blank or crash a window: the last good look stays.
- Editing must never restyle open windows half-way: other windows change only on Save.

## Decisions (from the user)

1. The editor is its own window, one window per skin. Opening the editor for a skin that already has one focuses it.
2. Explicit Save. No autosave.
3. Editor preview: "All parts" (every control in every state) and "Devices screen" to start.
4. A skin with its own palette and no `dark` block keeps one look in light and dark.
5. v1 covers every control the app uses (list in Recipe slots).
6. Skins restyle every window.
7. Fonts: any font installed on the computer. A missing font falls back to the app's default font, with a warning.
8. Sharing is files, with Import and Export.
9. Pattern fills are in v1. The format is shaped for bitmaps later.
10. If a skin's file changes on disk while its editor has unsaved edits, ask: "Reload from disk" or "Keep my edits".
11. Sample skins ship inside the app, read only. "Duplicate to edit" copies one into the skins folder.
12. The first time the user picks Custom, the first sample skin (Equalizer) is picked.

## Approaches

The user picked the scope (levels 1 and 2 of three) in conversation:

1. **Token skins only:** colors, fonts, corner radius. Cheap, but every control keeps its built-in shape and border
   style, so skins can't change how a button or a row looks. Too little control.
2. **Tokens plus per-control recipes (picked):** a recipe per control and state sets fill, text color, border kind,
   corner, shadow, nudge, brightness and font. Close to full control of the look with drawn, resolution-independent
   controls.
3. **Plus bitmap skins:** 9-slice images per control and state, as Winamp did. Most control, but the costliest, and
   images don't scale or follow dark mode. Deferred; the format reserves room for it.

How it plugs into the code (my call, stated to the user):

- **Custom is a new branch, built-ins untouched (picked).** Add `ThemeStyle.Custom`. The styled controls get one more
  branch that draws from the resolved skin. The four built-in styles keep their code, so nothing they draw changes.
- Rewriting the four built-in styles as skin files was rejected: it risks visible changes to looks users already have,
  and the user asked for Custom on top of them.
- The Compose Styles API was rejected: it is Android-focused and experimental, and the app already has its own
  drop-in styled controls that every screen uses.

## The skin file (format 1)

One UTF-8 JSON object per file, at most 1 MB. Keys, in the order the app writes them:

```json
{
  "format": 1,
  "name": "Equalizer",
  "author": "Sample",
  "extends": "Material",
  "colors": { "primary": "#5dff86", "lcd": "#0a120c" },
  "dark": { "colors": { } },
  "type": { "font": "Chakra Petch", "display": "VT323", "titleWeight": 400, "scale": 1.0 },
  "shape": { "corner": 0 },
  "components": {
    "button": {
      "fill": { "gradient": ["#626a7e", "#3a3f4b"], "angle": 180 },
      "text": "#eef1f6",
      "corner": 0,
      "border": { "kind": "bevel" },
      "states": { "pressed": { "border": { "kind": "bevelIn" }, "offset": [1, 1] } }
    }
  }
}
```

- `format`: required. The app reads formats it knows. A higher number is refused with "made for a newer version of
  Scrcpy Vwr". Bitmap support will be format 2; format 1 files keep working.
- `name`: required, shown in lists. `author`: optional.
- `extends`: optional, the `name` of another skin (built-in sample, a file in the folder, or `"Material"`). Anything
  the skin leaves out comes from that skin, then from Material. A missing parent or a cycle is an error on the row.
  At most 4 levels.
- `colors`: the Material 3 color scheme roles the app uses (`primary`, `onPrimary`, `primaryContainer`,
  `secondaryContainer`, `surface`, `surfaceContainer…`, `onSurface`, `onSurfaceVariant`, `outline`, `error`, …), the
  bevel tones (`bevelHi`, `bevelLight`, `bevelShadow`, `bevelDark`), the soft shadow tones (`softLight`, `softDark`),
  and any extra names the author adds (such as `lcd`) for use in recipes. No role is required: a role the skin
  leaves out comes from its `extends` chain, then from Material, so a skin can be a handful of keys. The editor
  labels those roles "inherited".
- `dark.colors`: colors for dark mode, laid over `colors`.
- `type`: `font` (body), `display` (titles), `titleWeight` (100–900), `scale` (0.9–1.15; the only size a skin may
  change, clamped).
- `shape.corner`: default corner radius in dp for parts that don't set their own.
- `components`: a recipe per slot (below). Unknown slots and unknown keys are ignored and listed as a note in the
  editor; they are not errors, so files from newer versions still load.

### Values

- **Color:** `#RRGGBB`, `#RRGGBBAA`, `$token` (a name from `colors`), `$token/NN` (that color at NN% opacity), or
  `transparent`.
- **Fill:** a color; `{ "gradient": [color, color, …], "angle": deg }`; or a pattern
  `{ "pattern": "scanlines" | "dither" | "checker" | "dots" | "noise", "color": color, "on": color, "size": dp }`.
  Format 2 will add `{ "image": "file.png", "slice": [t, r, b, l] }`; format 1 rejects `image` as unknown and falls
  back.
- **Border:** `{ "kind": "none" | "outline" | "bevel" | "bevelIn" | "soft" | "softIn", "width": dp,
  "style": "solid" | "dashed" | "dotted" | "double", "color": color }`. Width, style and color apply to `outline`;
  the bevel kinds use the bevel tones, the soft kinds the soft tones.
- **Shadow:** one or a list of `{ "x", "y", "blur", "spread", "color", "inset" }`. An empty list means none.
- **corner:** dp; 999 or more means a pill.
- **offset:** `[x, y]` dp, drawn only (it never moves layout). Used for "press in" looks.
- **brightness:** a multiplier, 0.6–1.4.
- **font:** `"display"` or a font family name.

### Recipe slots

v1 covers every control the app draws: `window`, `titleBar`, `rail`, `railItem`, `panel`, `card`, `listRow`,
`button`, `outlinedButton`, `tonalButton`, `textButton`, `iconButton`, `chip`, `switchTrack`, `switchThumb`,
`checkbox`, `radio`, `slider`, `field`, `tab`, `segmented`, `menu`, `menuItem`, `dialog`, `tooltip`, `scrollbar`,
`progress`, `badge`, `snackbar`. The builder maps each to the styled controls and decor modifiers that exist
(`StyledControls.kt`, `StyleDecor.kt`) and adds any the audit finds missing.

States: `hover`, `pressed`, `selected`, `checked`, `focus`, `disabled`, each a partial recipe laid over the normal
one. A state a slot doesn't support is ignored (listed as a note, not an error), so adding one later is not a format
change. Supported states per slot (my call, from what each control can show today):

| Slots | States |
|---|---|
| `window`, `titleBar`, `rail`, `panel`, `card`, `dialog`, `tooltip`, `snackbar`, `badge` | none |
| `button`, `outlinedButton`, `tonalButton`, `textButton`, `iconButton` | hover, pressed, focus, disabled |
| `railItem`, `listRow`, `tab`, `segmented`, `menuItem` | hover, pressed, selected, focus, disabled |
| `chip` | hover, pressed, selected, focus, disabled |
| `switchTrack`, `switchThumb`, `checkbox`, `radio` | hover, checked, focus, disabled |
| `slider`, `progress`, `scrollbar` | hover, pressed, disabled |
| `field` | hover, focus, disabled |
| `menu` | none |

### Resolving a skin

1. Start from Material's recipes and colors, then lay each skin in the `extends` chain over it, then the skin itself.
2. Dark mode: if any skin in the chain has `dark.colors`, use those over `colors`. If no skin in the chain sets a
   palette of its own (it only extends Material and tweaks recipes or a few roles), use Material's dark colors plus
   its tweaks. Otherwise the skin has one look and dark mode changes nothing.
3. Pure black, Neon and the color palette don't apply under Custom.

## Rendering

- `ThemeStyle.Custom` joins the enum (persisted by name, as today). `AppSettings` gains `customSkin: String?`, the
  picked skin's id (`builtin:equalizer` or a file name such as `my-skin.json`).
- **Scoping** (my call): `currentStyle` already comes from a composition local (`LocalStyleTokens`), so a nested
  `ScrcpyViewerTheme` overrides it for its subtree. The editor window's root uses `ScrcpyViewerTheme` with the user's
  `AppTheme` but `style = Material`; the editor's preview nests `ScrcpyViewerTheme` with `style = Custom` and the
  draft skin, whatever the user's own Style is. The 31 call sites keep reading `currentStyle` and need no new
  parameter.
- `ScrcpyViewerTheme` resolves the picked skin into a `ResolvedSkin` (Compose colors, brushes, shapes, font families)
  and provides it through a new `LocalSkin`. The Material `ColorScheme` is built from the skin's colors so plain
  Material components and `MaterialTheme.colorScheme` reads stay consistent.
- Each styled control and decor modifier gains a Custom branch that draws its slot's recipe for its current state.
  Fill becomes a background brush; patterns are shader brushes (Retro's dither in `StyledControls.kt` already does
  this); bevel and soft borders reuse the Retro and Soft drawing; shadows are drawn, not elevation; offset and
  brightness use a graphics layer, so layout never changes. Recipes never set padding, size or minimum touch target.
- The 31 files that branch on `currentStyle` outside the theme package (screens, tray popup, title bar colors, launch
  policy) are audited: each Custom case reads the skin or falls back to Material's behavior. The builder lists them
  in the plan.
- Window title bars (`TitleBarColors.kt`) use the `titleBar` recipe where the window draws its own title bar.
- Switching skins uses the existing theme reveal (`ThemeReveal.kt`). State changes in recipes animate with the
  controls' existing color tweens and springs, and follow `LocalReduceMotion`.
- Fonts: installed families come from the system font list; the app uses `SystemFont` (already used in `Styles.kt`).
  A missing family falls back to the app's default font and shows a "Font missing" warning.

## Skins on disk

- User skins live in `<data dir>/skins/*.json` (`DataDir` from `:core:common`). The folder is created on first use.
- The four samples ship as read-only resources: **Equalizer**, **Brutal**, **Candy**, **Mainframe**, from
  `2026-12-19-custom-style-skins/*.json`. Each sets recipes for the mockup's 14 slots; the builder fills in the
  other slots in the same spirit. They list first, marked "Built in · read only". Material itself is not a list entry; it is a "Start
  from" choice and an `extends` target. (My call: a Material entry under Custom would duplicate the Material tile.)
- **Ids and names** (my call): a skin's id is `builtin:<name>` for a sample and its file name for a user skin;
  `customSkin` stores the id. Names must be unique. Sample names are reserved: importing or creating a skin with a
  sample's name gets " 2" added. If two files in the folder share a name (edited by hand), the one with the later
  file name shows an error tag ("Name already used by …") and can't be picked or extended until renamed. `extends`
  looks up built-ins first, then user skins, by name.
- A `SkinRepository` in `:core:common` lists built-ins and files, parses them, exposes a `StateFlow` of entries
  (each with its parsed skin or its error, its warnings), and watches the folder. A changed file is re-read after a
  short debounce. Writes are atomic (temp file, then move).
- The picked skin's file breaking keeps the last good resolved skin for the session, with an error on its row and a
  banner in Settings naming the line. A deleted file keeps its last look until the app restarts; after that the app
  draws Material, Style stays Custom, and Settings says the file is missing, so restoring the file brings it back.

## Settings › Appearance

- **Style** gains a fifth tile, Custom. Picking it opens, below the tiles:
  - **Skin list:** built-in samples first, then folder skins by name. Each row: five swatches, name, file name (or
    "Built in · read only"), "extends X", tags (contrast warning count, "Font missing", or an error), and ⋮. ⋮ on a
    user skin: Edit, Duplicate, Export…, Show in folder, Delete. ⋮ on a sample: Duplicate, Export….
  - **Edit skin** (for a sample: "Duplicate to edit"), **New skin…**, **Import…**, **Open skins folder**.
- Under the other four styles: **Save this look as a skin…**, which writes a skin that approximates the current look
  (Glass loses its blur) into the folder, picks it and opens it in the editor.
- While Custom is on, **Pure black**, **Neon** and **Color palette** fold away with a one-line note: the skin sets
  every color. Theme and Launch & quit animation stay.
- Dropping a `.json` file on the Settings window imports it.
- Settings search finds the Style row for "skin", "theme file", "custom look", "import skin".
- The first time Custom is picked (`customSkin` is null), Equalizer is picked.

### Flows

- **New skin…:** a dialog asks for a name and "Start from" (Material or any skin). It writes
  `<slug>.json` containing only `format`, `name`, `author` and `extends`, picks it, and opens its editor.
- **Import…:** the system open dialog. The app validates the file first. A `name` already in the list asks
  Replace / Keep both (Keep both adds " 2" to the name and "-2" to the file). A file that isn't a valid skin is
  refused with the reason and line; nothing changes. A valid one is copied into the folder and picked.
- **Export…:** the system save dialog. If the skin extends a skin that isn't built in, Export writes it flattened
  (parents merged in) so it works on another computer. (My call.)
- **Duplicate:** copies the file (or a sample) into the folder as "<name> copy".
- **Delete:** asks first. Deleting the picked skin switches to the first sample.

### Safety

- The editor window always draws in Material with the user's palette and theme mode, never the skin.
- The tray and menu bar menu gets "Use Material look" while Custom is on, so a skin with unreadable text in Settings
  can't trap the user. (My call.)
- Contrast is checked on load and in the editor: body text on panes, filled button text, selected row text, field
  text and title bar text, against WCAG ratios (4.5:1 for text, 3:1 for buttons and title bars). Problems warn; they
  never block.

## The skin editor window

A new `:feature:skins` module holds the editor window, its view model, the inspector, the preview and the code view.
`composeApp` opens it from Settings. It is an `AppWindow` with a minimum size of 360 × 480, one per skin (keyed by
skin id).

- **Title:** "Skin editor · <name>", with a dot while there are unsaved changes.
- **Toolbar** (`PriorityBar`): skin picker, Undo, Redo, Light/Dark (the preview's mode), preview (All parts / Devices
  screen), Code, Save, ⋮ (Duplicate, Export…, Show in folder, Revert to saved). Low-priority items fold into ⋮ as the
  window narrows.
- **Parts list:** "Colors & type" on top, then slots grouped (Window, Navigation, Content, Buttons, Inputs, Overlays),
  each with a swatch of its fill and a dot for a contrast warning. Selection uses `SelectionHighlight`.
- **Preview:** real app composables drawn with the draft skin (provided through `LocalSkin` inside the preview only).
  "All parts" shows every slot in every state at once; "Devices screen" shows a sample Devices screen with sample
  data. Hovering a part outlines it and names it; clicking picks its slot and state (clicking the Pressed button opens
  `button` › Pressed). Clicks in the preview never act. The preview can force a state on the picked slot so the
  author sees it without hovering or pressing.
- **Inspector**, for the picked slot and state: Fill (None, Color, Gradient, Pattern), Text, Border (kind, width,
  style, color), Corner (with Pill), Shadow, Nudge, Brightness, Font. Each color control offers the skin's tokens or a
  custom color, plus opacity. Values the skin doesn't set read "inherited" and come from its parent; set values get a
  Reset. The **Colors & type** page edits every color (light, or dark when previewing Dark; "Add dark colors" for a
  one-look skin), adds named colors, fills a palette from one hue, and sets fonts (installed families), title weight,
  scale and the default corner.
- **Code:** the file's JSON with syntax colors and the picked slot's block highlighted and scrolled to. Typing updates
  the preview and inspector after a short pause; invalid JSON keeps the last good preview and shows the error and
  line.
- **Undo/Redo:** ⌘Z / ⇧⌘Z (Ctrl on Windows and Linux); one step per slider drag.
- **Save** writes the file (pretty JSON, 2-space indent, key order above) and every window restyles. Built-in samples
  can't be saved; the editor offers Duplicate.
- **Close with unsaved edits:** Save / Don't save / Cancel.
- **File changed on disk:** with no unsaved edits, reload silently. With unsaved edits, a banner: "Reload from disk"
  or "Keep my edits".
- **Window sizes:** at 1100 dp and up, parts list | preview | inspector, with Code under the preview. From 840 to
  1099, the parts list folds into a Part dropdown in the inspector. Below 840, the inspector moves under the preview
  and an Inspect / Code switch replaces the Code button. Below 700, the toolbar folds Light/Dark and Code into ⋮.
  Layout switches glide with `layoutSpring()`; window-sized content follows a drag in the same frame (repo
  `CLAUDE.md`).

## Delivery (my call)

A `feat/custom-skins` branch with sub-PRs into it, each merging on green CI; the user hand-checks the whole branch
before it merges to `main`:

1. Format, parser, resolver, contrast checks and `SkinRepository` (no UI change).
2. `ThemeStyle.Custom`, `LocalSkin`, the Custom branch in the styled controls and decor for every slot, the sample
   skins, and the call-site audit.
3. Settings › Appearance: Custom tile, skin list, New/Import/Export/Duplicate/Delete, folding rows, the tray "Use
   Material look" item.
4. The skin editor window (`:feature:skins`).
5. "Save this look as a skin…" (may fold into 3 if small).
6. Last: an AI agent skill (like the Actions skill, installed from Settings › AI) that turns a plain request such as
   "make Scrcpy Vwr look vaporwave" into a full skin (palette, fonts, corners, recipes), adds it and picks it.
   (User's decision, 2026-12-19.) Built as: the existing Scrcpy Vwr skill gains a skins section and `skins.md`; the
   AI drops a skin into `<data dir>/skins-inbox`; the app adds it only when it has no errors or warnings, and picks it.

## Tests

- Parser: value grammar, every fill and border kind, `extends` chains, missing parents, cycles, unknown keys, `format`
  too new, size limit.
- Resolution: dark rules, inheritance per state, clamping (`scale`, `brightness`, corners at least 0).
- Contrast: ratio math and the five checks.
- Repository: folder listing, debounced reload, broken and deleted picked file, import clash, flattening on export,
  atomic writes.
- Rendering: screenshot tests of each sample skin on the Devices screen and the "All parts" sheet; wide renders of the
  four built-in styles unchanged before and after.
- Narrow: scene tests of the editor window and the Settings Custom section at 360, 520, 700 and 1000 dp; the editor
  added to `ui/NarrowWidthsTest.kt`.
- Koin: the skins view models covered by `FullGraphTest`.

## Left to the builder

- How the preview's "Devices screen" is built (real Devices composables fed sample data, or a purpose-built sample).
- The code view's text component and highlighter.
- The folder watcher (`java.nio.file.WatchService` or polling) and its debounce.
- How pattern brushes are drawn, and how many pattern kinds ship if one proves costly.
- How each of the 31 style-branching call sites handles Custom.
- Whether "Save this look as a skin…" ships in the first PR or a follow-up.
