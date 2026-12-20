# Scrcpy Vwr skins

A skin changes how every Scrcpy Vwr window looks: colors, fonts, corners, and how each part (buttons, cards, the
title bar...) is drawn. It never changes layout or the phone screen. A skin is one JSON file. You write it to the
skins inbox; the app checks it, adds it, and makes it the current look.

Skins inbox: {{SKIN_INBOX_DIR}}

Skins folder (read only): {{SKINS_DIR}}

## 1. Turn the request into a look

The user usually names a mood or an era ("vaporwave", "Game Boy", "cozy cabin", "hacker terminal"), not colors.
Decide the look first, then write it down:

1. **Colors.** Pick 3 to 5 key colors that say the mood, then fill the roles in section 3 with them. Write both a
   light set (`colors`) and a dark set (`dark.colors`) unless the look only makes sense one way (a green-on-black
   terminal). Without a `dark` block, a skin that sets `background` or `surface` looks the same in both modes; one
   that doesn't gets Material's dark colors under its own. With a `dark` block, any role you leave out of
   `dark.colors` keeps its light value, so when you use bevel or soft borders set the `bevel*` and `soft*` tones in
   `dark.colors` too.
2. **Readable text.** Every text color must stand out from what it sits on. The app rejects a skin when body text on
   panes, text field text or selected row text is under 4.5:1, or filled button text or title bar text is under 3:1,
   in light or dark. The rejection names the part and the ratio, so you can fix it. Text on a gradient counts against
   its first color, and text on a pattern counts against the pattern's color.
3. **Type.** `type.font` for body text, `type.display` for titles, and `type.titleWeight` (100 to 900). `type` is
   optional; leave a font out to keep the app's. A font that isn't installed is rejected, so pick installed ones: on
   macOS and Windows, Arial, Verdana, Tahoma, Trebuchet MS, Georgia, Times New Roman, Courier New and Impact are; on
   Linux, list the installed families with `fc-list : family` and pick from those.
4. **Shape.** One `shape.corner` in dp for every part (0 for boxy, 999 for pills). A part can set its own.
5. **Parts.** Give recipes at least to `titleBar`, `button`, `card`, `panel` and `field`, and to `listRow` and
   `railItem` with their `selected` state. Use gradients, patterns (scanlines, dither...), bevels, glows (shadows with
   a colored blur) and press offsets to carry the era. Leave the rest to Material.
6. **Name.** Name the skin after the mood ("Vaporwave") and set `author` to your tool's name.

To start from a sample and change only some of it, set `"extends"` to its name. The samples are {{SAMPLES}}.
`"extends": "Material"` starts from the plain look. The samples use fonts many computers don't have ({{SAMPLE_FONTS}}); when you extend one, set `type.font` and `type.display` to installed fonts, or the skin is
rejected.

## 2. The file

```
{
  "format": 1,                       required: 1, or 2 when the skin uses images (section 7)
  "name": "Vaporwave",               required, shown in Settings
  "author": "Claude",                optional
  "extends": "Material",             optional: a sample's or another skin's name
  "colors": { "<role>": "<hex>" },   light colors (and every color when there is no "dark")
  "dark": { "colors": { ... } },     optional: colors for dark mode, laid over "colors"
  "type": { "font": "...", "display": "...", "titleWeight": 400, "scale": 1 },   scale: 0.9 to 1.15
  "shape": { "corner": 8 },
  "components": { "<part>": { recipe } }
}
```

Any other key is rejected.

Values:
- In `colors`: `#RRGGBB`, `#RRGGBBAA` (alpha last), or `transparent`.
- In recipes, a color is one of those, or `$role` (a color from `colors`, so it follows light and dark), or
  `$role/NN` (that color at NN percent opacity).
- You can add your own color names in `colors` (like `"neon": "#FF71CE"`) and use them as `$neon`. Set them in
  `dark.colors` too when they should change with the mode.

A recipe has these keys, all optional:
- `fill`: a color; `{ "gradient": [c1, c2, ...], "angle": 180 }` (degrees, 180 runs top to bottom, 90 left to
  right); or `{ "pattern": "<pattern>", "color": c, "on": c, "size": 2 }` (`color` is required; `on` is the color
  under the pattern).
- `text`: a color.
- `border`: `{ "kind": "<kind>", "width": 1, "style": "solid", "color": c }`. `kind` is required. `width`, `style` and `color` only apply
  to `outline`; bevels and soft borders use the `bevel*` and `soft*` colors. Line styles: solid, dashed, dotted,
  double.
- `corner`: dp, or 999 for a pill.
- `shadow`: `{ "x": 0, "y": 4, "blur": 12, "spread": 0, "color": c, "inset": false }`, or a list of them; `[]` for no
  shadow.
- `offset`: `[x, y]` in dp. It is drawn only and never moves layout; good for a pressed button that sinks.
- `brightness`: 0.6 to 1.4.
- `font`: `"display"` or a font name.
- `states`: `{ "<state>": { partial recipe } }`, laid over the normal recipe. A state can't hold `states`.

Border kinds: {{BORDERS}}.

Patterns: {{PATTERNS}}.

## 3. Color roles

The app reads these roles; any you leave out come from Material: {{ROLES}}.

What they color:
- `background`: the window.
- `surface` / `surfaceContainer` / `surfaceContainerHigh`: panes, cards and raised areas, from low to high.
- `onSurface` / `onSurfaceVariant`: text and secondary text.
- `primary` / `onPrimary`: filled buttons, switches and the accent.
- `secondaryContainer` / `onSecondaryContainer`: selected rows and chips.
- `outline`: borders and dividers.
- `bevelHi`, `bevelLight`, `bevelShadow`, `bevelDark`: bevel tones. `softLight`, `softDark`: soft border shadows.

Other Material role names (`secondary`, `tertiary`, `surfaceContainerLowest`, `errorContainer`...) can be set in
`colors` too. In recipes, use `$name` only for the roles above or names you set in `colors`; any other `$name` is
rejected, because it would draw nothing.

## 4. Parts and their states

Each part, then the states it can have (none means it has no states):

{{SLOTS}}

## 5. Example

```json
{
  "format": 1,
  "name": "Vaporwave",
  "author": "Claude",
  "colors": {
    "background": "#FFF0FA",
    "surface": "#FFF5FC",
    "surfaceContainer": "#F9E1F4",
    "surfaceContainerHigh": "#F3D3EE",
    "onSurface": "#2A1240",
    "onSurfaceVariant": "#5B3F73",
    "primary": "#B0127F",
    "onPrimary": "#FFFFFF",
    "primaryContainer": "#FFD6F0",
    "onPrimaryContainer": "#3D0029",
    "secondaryContainer": "#C9F1FF",
    "onSecondaryContainer": "#00303F",
    "outline": "#8A6FA0",
    "sun": "#FF71CE",
    "sea": "#01CDFE",
    "haze": "#B967FF"
  },
  "dark": {
    "colors": {
      "background": "#1A0B2E",
      "surface": "#221038",
      "surfaceContainer": "#2D1748",
      "surfaceContainerHigh": "#3A1F5C",
      "onSurface": "#F6E8FF",
      "onSurfaceVariant": "#CDB6E6",
      "primary": "#FF71CE",
      "onPrimary": "#2A0020",
      "primaryContainer": "#5A1A6B",
      "onPrimaryContainer": "#FFD6F5",
      "secondaryContainer": "#01CDFE",
      "onSecondaryContainer": "#00222D",
      "outline": "#8E6BB3"
    }
  },
  "type": { "font": "Trebuchet MS", "display": "Impact", "titleWeight": 400 },
  "shape": { "corner": 6 },
  "components": {
    "window": { "fill": { "pattern": "scanlines", "color": "$haze/10", "on": "$background", "size": 3 } },
    "titleBar": { "fill": { "gradient": ["$sun", "$sea"], "angle": 90 }, "text": "#1A0B2E", "font": "display" },
    "panel": { "border": { "kind": "outline", "width": 1, "color": "$haze/40" } },
    "card": {
      "border": { "kind": "outline", "width": 1, "color": "$sun/50" },
      "shadow": { "y": 4, "blur": 16, "color": "$sun/30" }
    },
    "button": {
      "fill": "$primary",
      "text": "$onPrimary",
      "shadow": { "blur": 12, "color": "$sun/50" },
      "states": { "pressed": { "offset": [0, 1], "shadow": [] } }
    },
    "field": { "border": { "kind": "outline", "width": 1, "color": "$outline" } },
    "listRow": { "states": { "selected": { "fill": "$secondaryContainer", "text": "$onSecondaryContainer" } } },
    "railItem": { "states": { "selected": { "fill": "$primaryContainer", "text": "$onPrimaryContainer" } } }
  }
}
```

## 6. Add or change a skin through the inbox

Never write into the skins folder. The app owns it.

1. You can only add or change skins. To switch to a skin that already exists, ask the user to pick it in Scrcpy Vwr
   (Settings › Appearance › Style › Custom); don't write it again.
2. To change an existing skin, read it from the skins folder, change what the user asked for, and keep its `name`
   exactly. A skin you send with the name of one of the user's skins replaces that skin. A skin named like a sample
   is added as a new skin with a number ("Equalizer 2"); samples never change. Samples aren't in the skins folder:
   to change one, write a skin that `extends` it. A skin that has a folder in the skins folder is an image skin;
   section 7 says how to change it.
3. For a new skin, use a name that isn't in the skins folder, unless the user asked you to replace that skin.
4. Write the JSON to `<slug>.json.tmp` in the skins inbox, then rename it to `<slug>.json`. The app reads only
   `*.json`, so the rename keeps it from reading a half-written file. Quote the folder path; it may contain spaces:
   `cd "{{SKIN_INBOX_DIR}}"; mv <slug>.json.tmp <slug>.json`
5. Wait about 5 seconds, then check:
   - The file is gone: the app added the skin and switched to it. The user sees "✦ <author> made the skin <name>".
   - The file is in the `rejected` folder in the inbox: read `rejected/<slug>.json.error.txt`. It lists every
     problem, one per line; lines starting `Dark: ` are about dark mode only. Fix them all and write the file again.
   - The file is still there: wait once more. If it is still there, the app isn't running. It adds the skin the next
     time the user opens it.

The inbox is outside the project, so your tool may ask the user to approve writing there. Tell the user why.

You can't delete skins. To remove one, the user deletes it in Scrcpy Vwr (Settings › Appearance › Style › Custom).
To go back to a built-in look, the user picks another style there.

## 7. Image skins

Use images only when the user gives you some (wood, metal, paper...) or asks for a textured look and supplies the
texture. Never download images. Without an image from the user, make a drawn skin as in sections 1 to 5, and tell the
user a textured look needs an image they provide.

**The package.** An image skin is a folder with this layout, zipped as one `.vwrskin` file:

```
skin.json          "format": 2
images/            PNG or JPEG files
```

- Copy the user's files into `images/` and rename them to `[a-z0-9_.-]`. Never point at them in place.
- Build the package in a work folder of your own, outside the inbox and the skins folder.
- An optional `@2x` file sits beside the 1× file (`wood.png` and `wood@2x.png`) at twice the size, and is used on
  sharp screens. Never name it in the JSON. The `[a-z0-9_.-]` rule is for the base name.

**Change an existing image skin.** An image skin is the folder `<slug>/` in the skins folder, with `skin.json` and
`images/` inside. Read it; never write there.
- To change only colors or recipes, send its `skin.json` (with the same `name`) as `<slug>.json` through section 6.
  The images stay. Any image the JSON names must already be in the folder.
- To add or swap images, build a new package. A package replaces the whole skin, so copy ALL of its images from
  that folder into your work folder, add or swap the new ones, and send the package with the same `name`.

**The image fill.** In a recipe, `fill` can be an image:

`{ "image": "images/wood.png", "slice": [12, 12, 12, 12], "repeat": "tile", "pixelated": false, "dark": "images/wood-dark.png" }`

- `image`: the path, always starting with `images/` in lowercase. It is required.
- `slice`: `[top, right, bottom, left]` in image pixels.
- `repeat`: `tile` (the default) or `stretch`.
- `pixelated`: `true` keeps hard pixels when the image is scaled. Use it for pixel art.
- `dark`: another image for dark mode. Leave it out to use `image` in both.
- It works for any part and any state, and it replaces `fill`.
- Set `border: { "kind": "none" }` on a part an image draws, since the image draws the frame.

**Choose the slice edges.**
- Measure the frame or bevel thickness in the image. The four corners stay fixed. The edges and the middle tile or
  stretch.
- Use `tile` for textures (wood, stone). Use `stretch` for gradients and glossy buttons.
- Keep the middle even in tone. The app checks text contrast against the middle's average color, so pick text colors
  that read on it.

**Limits.** 4096 × 4096 px and 8 MB per image, 128 images and 32 MB per package, and 64 M pixels for all the
images of one skin together (`@2x` files count). PNG or JPEG only. A `.json` that uses images, and has no folder
skin of its name to take them from, is rejected: send a package.

**Edit images.** You may crop, resize or tint the copies in `images/` with tools you have, such as `sips` on macOS or
ImageMagick. Never change the user's originals.

```json
{
  "format": 2,
  "name": "Workshop",
  "author": "Claude",
  "colors": {
    "background": "#E9DCC8",
    "surface": "#E9DCC8",
    "onSurface": "#000000",
    "onSurfaceVariant": "#1A1A1A",
    "primary": "#2B2B2B",
    "onPrimary": "#FFFFFF",
    "outline": "#5A4630"
  },
  "components": {
    "panel": {
      "fill": { "image": "images/wood.png", "slice": [12, 12, 12, 12], "repeat": "tile" },
      "text": "$onSurface",
      "border": { "kind": "none" }
    },
    "button": {
      "fill": { "image": "images/chrome.png", "slice": [6, 6, 6, 6], "repeat": "stretch" },
      "text": "#000000",
      "border": { "kind": "none" },
      "states": {
        "pressed": {
          "fill": { "image": "images/chrome-pressed.png", "slice": [6, 6, 6, 6], "repeat": "stretch" },
          "offset": [0, 1]
        }
      }
    }
  }
}
```

**Zip and send.**
1. Zip from inside your work folder, so `skin.json` is at the top, and write to the inbox with a `.tmp` name:
   - macOS and Linux: `cd "<folder>" && rm -f "{{SKIN_INBOX_DIR}}/<slug>.vwrskin.tmp" && zip -r "{{SKIN_INBOX_DIR}}/<slug>.vwrskin.tmp" skin.json images`
   - Linux without `zip`: `cd "<folder>" && rm -f "{{SKIN_INBOX_DIR}}/<slug>.vwrskin.tmp" && python3 -m zipfile -c "{{SKIN_INBOX_DIR}}/<slug>.vwrskin.tmp" skin.json images/`
   - Windows (PowerShell): `cd "<folder>"; tar --format zip -c -f "{{SKIN_INBOX_DIR}}\<slug>.vwrskin.tmp" skin.json images`.
     It makes a zip like `tar -a -c -f x.zip`, which only picks zip for a `.zip` name.
2. Rename it to `<slug>.vwrskin`. The app reads only `*.vwrskin`, so the rename keeps it from reading a half-written
   file.
   - macOS and Linux: `mv "{{SKIN_INBOX_DIR}}/<slug>.vwrskin.tmp" "{{SKIN_INBOX_DIR}}/<slug>.vwrskin"`
   - Windows (PowerShell): `Remove-Item "{{SKIN_INBOX_DIR}}\<slug>.vwrskin" -ErrorAction SilentlyContinue; Rename-Item "{{SKIN_INBOX_DIR}}\<slug>.vwrskin.tmp" "<slug>.vwrskin"`
3. The rest is as in section 6: the file disappears when the app adds the skin, or the reasons are in
   `rejected/<slug>.vwrskin.error.txt`. Fix them all and send it again.

## 8. Check before you finish

- `format` is 1 (2 when the skin uses images), `name` is set, and there are no keys outside sections 2 and 7.
- Every `$role` you use is a role in section 3 or a name you added in `colors`.
- Text colors pass the contrast rules in section 1 in light and dark. Over an image, they read on its middle.
- Fonts are common ones.
- You wrote only to the skins inbox and your work folder, and the file was accepted, or you fixed everything in its `.error.txt`.
- Tell the user what the look is (colors, fonts, the parts you styled) and that they can fine-tune it in
  Settings › Appearance with **Edit skin**.
