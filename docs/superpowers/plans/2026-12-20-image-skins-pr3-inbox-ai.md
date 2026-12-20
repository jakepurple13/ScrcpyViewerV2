# Image skins 3/4: the inbox takes `.vwrskin`, and the AI skill makes image skins — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** An AI agent can turn the user's own textures into an image skin. It writes a `.vwrskin` package to the
skins inbox, and the app checks it, adds it and switches to it, or rejects it with the reasons in an
`.error.txt`. That is the same flow as `.json` skins today.

**Architecture:**
- `SkinRepository` gains a package check and an inbox install, built on the package import from 1/4.
- `SkinInbox` reads `*.vwrskin` beside `*.json`.
- `SkinPackage.unpack` accepts a package whose files all sit under one top folder. That is what Finder's Compress
  and many zip tools produce.
- The AI skill's `skins.md` gains an "Image skins" part, and `AiSkill.VERSION` goes up so Settings offers the update.

**Tech Stack:** Kotlin, `java.util.zip`, Koin, JUnit. No UI changes.

**Spec:** `docs/superpowers/specs/2026-12-20-image-skins-design.md`: "Skins on disk, inbox and import" (the inbox
bullet), "The AI skill", "Tests" (Inbox), and Delivery item 3.

**Branch:** `feat/image-skins-3` off `feat/image-skins`, created after PR #178 merges. The PR goes into
`feat/image-skins`.

## Global Constraints

- **Gradle:** every run is `./gradlew -Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process …`,
  one build at a time.
- **No AWT image code:** no `javax.imageio` or `java.awt` in `jvmMain` (`NoAwtToolkitTest`). Tests may use ImageIO
  to make PNGs.
- **Package limits are 1/4's:**
  - `SkinPackage` allows 128 images, 32 MB in total and 512 files.
  - `SkinImageFiles.check` allows 4096 × 4096 px and 8 MB per image, PNG or JPEG only.
  - `MAX_SKIN_PIXELS` is the per-skin budget.
  - Unpacking refuses `..`, absolute paths and links.
- **The inbox rules are the spec's:**
  - A `.vwrskin` is added only with no errors or warnings. It is then picked.
  - A bad one moves to `rejected/` with `<file name>.error.txt`, one problem per line. Dark-only lines start with
    `Dark: `.
  - A name that matches a user skin replaces that skin. A name that matches a sample is added with a number.
- **Spec copy for the skill:**
  - The zip commands are `zip -r` on macOS and Linux, and `tar -a -c -f x.zip` on Windows.
  - The agent copies the user's images into `images/` and never references them in place.
  - With no image from the user, it makes a drawn skin as today and says images would need a texture.
- **Commits:** end with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

## Decisions made here (the spec leaves them to the builder)

- **One top folder is unwrapped.**
  - When a package has no `skin.json` at its root and every file sits under one top folder, that folder is treated
    as the root.
  - Import, drop and the inbox all accept such a package.
  - Folders that macOS adds (`__MACOSX/`, `.DS_Store`) are already skipped. They don't count as a second top folder.
- **Skipped files don't reject an inbox package.** Notes about skipped files, such as `readme.txt`, are not
  warnings. A skipped file isn't part of the skin.
- **Half-written packages:**
  - The skill writes `<slug>.vwrskin.tmp`, then renames it, as it does for `.json`.
  - A `.vwrskin` that fails to unpack within 2 s of its last change is left for the next poll. This is
    `RETRY_WINDOW_MS`, the same as for `.json`.
- **The inbox message** is the same as for `.json`: "✦ <author> made the skin <name>" or "✦ <author> updated the skin
  <name>".

## Review Focus

1. **A zip made by Finder's Compress** (one top folder plus `__MACOSX/`) is accepted by the inbox and by Import. Test
   in Task 1.
2. **A package still being written** (a truncated zip that is under 2 s old) is not rejected; the next poll adds it.
   Test in Task 2.
3. **A package that replaces the user's skin of the same name:**
   - The old skin's folder or `.json` is gone, the new skin is picked, and the message says "updated".
   - A failure mid-install leaves the old skin as it was.
   - Test in Task 2.
4. **A package with an image over a limit**, or with contrast warnings over its image, goes to `rejected/`. The
   `.error.txt` names the image or the warning. Test in Task 2.
5. **The image example in `skins.md`, packed with generated PNGs, passes the inbox check clean.** This keeps the doc
   honest. Test in Task 3.

---

### Task 1: Package check and inbox install in the repository

**Files:**
- Modify: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/SkinPackage.kt` (unwrap one top
  folder)
- Modify: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/SkinRepository.kt`
- Test: `core/common/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/skins/SkinPackageInboxTest.kt`

**Interfaces:**
- Produces on `SkinRepository`:
  - `fun checkPackage(source: Path): SkinCheck` returns the same lines `check(text)` gives, for the package's
    `skin.json` resolved with its images. It unpacks to a `.import-<uuid>` temp folder, deletes it afterwards, and
    resolves image fills with `draftImages(file, temp)`, so contrast is checked over the images.
    - An unpack failure, a missing `skin.json`, a parse error or `packageImageProblem` gives `SkinCheck(null,
      listOf(<reason>))`.
    - Notes about skipped files are not in the lines.
  - `fun putPackageFromInbox(source: Path): Result<Pair<SkinId, Boolean>>` installs the package. A name that matches
    a user skin replaces that skin (`ClashChoice.Replace`); a name that matches a sample gets a number. The result
    is the new id, plus `true` when a skin was replaced. Reuse `importPackage`.
- `SkinPackage.unpack` keeps its signature.

- [ ] **Step 1: Write the failing tests:**
  - `unwrapsOneTopFolder`: a zip with `oak/skin.json`, `oak/images/a.png` and `__MACOSX/oak/._a.png` unpacks to
    `skin.json` and `images/a.png`.
  - `twoTopFoldersAreNotUnwrapped`: a zip with `a/skin.json` and `b/x.png` fails with "The package has no
    skin.json.". Test this through `checkPackage`.
  - `checkPackageCleanForGoodSkin`: a package whose middle color contrasts with its text gives `problems` equal to
    empty.
  - `checkPackageWarnsOverImage`: on a pale image with near-white text, `problems` holds a contrast line naming the
    part.
  - `checkPackageNamesBadImage`: a 4097 × 1 PNG under `images/` gives one line starting `images/big.png: `.
  - `checkPackageLeavesNoTemp`: after any check, there is no `.import-*` in the skins folder.
  - `putPackageReplacesSameName`:
    - Start from a user folder skin "Oak". A package named "Oak" returns `(SkinId("oak/"), true)`.
    - The images are the package's, and no `.replaced-*` is left.
  - `putPackageNumbersSampleName`: a package named like a sample gets a new entry, "<sample> 2", and returns
    `false`.

- [ ] **Step 2: Run them and watch them fail.**
  Run: `… :core:common:jvmTest --tests '*SkinPackageInboxTest*'`
  Expected: compile failure on the new API, and a runtime failure for `unwrapsOneTopFolder`.

- [ ] **Step 3: Implement.**
  - **Unwrap:** after the limit checks, when no entry is exactly `skin.json` and every kept entry shares one first
    segment, strip that segment.
    - Decide this up front: read the zip's central directory with `ZipFile` names first, or make two passes over a
      `ZipInputStream`.
    - The counting limits still apply to every entry.
  - **`checkPackage`:** share `importPackage`'s unpack, parse and image checks through one private helper, not a
    copy of them.

- [ ] **Step 4: Run the tests and watch them pass.** Also run `:core:common:jvmTest --tests '*Skin*'`.

- [ ] **Step 5: Commit** `feat(skins): check and install packages from the inbox`.

### Task 2: The inbox reads `.vwrskin`

**Files:**
- Modify: `core/common/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/skins/SkinInbox.kt`
- Test: `core/common/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/skins/SkinInboxPackageTest.kt` (or extend
  the existing inbox test class)

**Interfaces:**
- Consumes `checkPackage` and `putPackageFromInbox` from Task 1.
- `processOnce()` lists `*.json` and `*.vwrskin`, oldest first, as today. Each file goes to `processFile` or to the
  new `processPackage`.

- [ ] **Step 1: Write the failing tests**, with a real `SkinRepository` and `AppSettings` on temp dirs and a fixed
  `clock`:
  - `addsAndPicksPackage`: a clean `wood.vwrskin` is gone after `processOnce()`.
    - `customSkin` is its folder id, and `themeStyle` is `Custom`.
    - `messages` gets "✦ Claude made the skin Wood".
  - `replacesSameNamePackage`: with a user skin "Wood" present, the message is "✦ Claude updated the skin Wood". Only
    one "Wood" entry exists.
  - `rejectsBadPackage`: a package with a 4097 px PNG moves to `rejected/wood.vwrskin`.
    `rejected/wood.vwrskin.error.txt` holds the `images/…: …` line.
  - `rejectsContrastWarning`: a package with a contrast warning is rejected, and the line is in `.error.txt`.
  - `waitsForHalfWrittenPackage`:
    - A truncated zip whose mtime is under `RETRY_WINDOW_MS` old stays in the inbox, untouched.
    - With the clock advanced past the window, it is rejected.
  - `ignoresTmp`: `wood.vwrskin.tmp` is not touched.
  - `oldestFirstAcrossKinds`: `a.json` (older) and `b.vwrskin` (newer) are both added, and the picked skin is b's.

- [ ] **Step 2: Run them and watch them fail.**

- [ ] **Step 3: Implement `processPackage(file, modified)`.**
  - Run `checkPackage`.
  - With `file == null`: if within the retry window, return; otherwise reject with the problems.
  - With any problem: reject.
  - Otherwise: `putPackageFromInbox`, then pick it in settings, delete the file and emit the message.
  - Reuse `reject` and the message code.
  - Update the class KDoc to name `*.vwrskin`.

- [ ] **Step 4: Run the tests and watch them pass.** Also run `:core:common:jvmTest --tests '*Skin*'`.

- [ ] **Step 5: Commit** `feat(skins): the skins inbox takes .vwrskin packages`.

### Task 3: The AI skill's "Image skins" part

**Files:**
- Modify: `feature/actions/src/jvmMain/resources/ai-skill/skins.md`
- Modify: `feature/actions/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/actions/AiSkill.kt` (`VERSION` from 7
  to 8)
- Modify, if it names a look request that images would fit: `feature/actions/src/jvmMain/resources/ai-skill/SKILL.md`
  ("wooden", "chrome": point to `skins.md` "Image skins").
- Test: `feature/actions/src/jvmTest/kotlin/com/programmersbox/scrcpyviewer/actions/AiSkillTest.kt`

**Content of the new section** (number it after section 6, and renumber "Check before you finish"):
- **When:** the user gives images (wood, metal, paper…) or asks for a textured look and supplies the texture.
  Without an image from the user, make a drawn skin as today. Say that a textured look needs an image they provide.
  Never download images.
- **Package layout:**
  - `skin.json` with `"format": 2`, plus `images/` holding PNG or JPEG.
  - An optional `<name>@2x.<ext>` at twice the size is used on sharp screens.
  - Copy the user's files into `images/`, renamed to `[a-z0-9_.-]`. Never point at them in place.
- **The image fill:**
  - Keys: `image`, `slice: [top, right, bottom, left]` in image px, `repeat` (`tile` default, or `stretch`),
    `pixelated`, and `dark`.
  - It can be used for any part and any state, and it replaces `fill`.
  - Set `border: { "kind": "none" }`, since the image draws the frame.
- **Choosing slice edges:**
  - Measure the frame or bevel thickness in the image. The corners stay fixed, and the edges and middle tile or
    stretch.
  - Use `tile` for textures (wood, stone) and `stretch` for gradients or glossy buttons.
  - Keep the middle even in tone. The app checks text contrast against the middle's average color.
- **Limits:** 4096 × 4096 px and 8 MB per image, 128 images, 32 MB per package, and PNG or JPEG only.
- **Editing images:** the agent may crop, resize or tint with tools it has, such as `sips` on macOS or ImageMagick.
  It works on the copies in `images/`, never on the user's originals.
- **Zip and send:**
  - From inside the skin's folder, so `skin.json` is at the top:
    - macOS and Linux: `cd "<folder>" && zip -r "{{SKIN_INBOX_DIR}}/<slug>.vwrskin.tmp" skin.json images`
    - Windows: `tar -a -c -f "<inbox>\<slug>.zip" skin.json images`, then rename it to `<slug>.vwrskin.tmp`.
  - Then rename it to `<slug>.vwrskin`.
  - The rest is as in section 6: the file disappears, or the reasons are in `rejected/<slug>.vwrskin.error.txt`.
- **An example:** a ```json block with a format 2 skin. It has a wood `panel` (tile, slice 12 on each side) and a
  chrome `button` with a `pressed` state image (stretch, slice 6), and it uses `$role` text colors.

- [ ] **Step 1: Write the failing tests** in `AiSkillTest`:
  - `skinsDocHasImageSkinsSection`:
    - The rendered `skins.md` has "## " plus a heading containing "Image skins".
    - It contains `zip -r`, `tar -a -c -f`, `.vwrskin.tmp`, `"format": 2`, `"slice"`, `"pixelated"`, `"repeat"`,
      `4096` and `8 MB`.
  - `imageExamplePacksClean`:
    - Take the `json` block that contains `"image"`. Write it as `skin.json` in a temp folder, with each image path
      it names made as a 48 × 48 PNG of a mid-tone color by ImageIO in the test.
    - Zip the folder and run `SkinRepository.checkPackage`.
    - `problems` is empty.
  - `skinsDocExamplesAreClean` keeps passing. It runs `check(text)` on every json block, and image fills in text
    resolve without a base.
  - `versionBumped`: `AiSkill.VERSION == 8`.
- [ ] **Step 2: Run them and watch them fail.** Run: `… :feature:actions:jvmTest --tests '*AiSkill*'`
- [ ] **Step 3: Write the section and bump `VERSION`.** Keep the doc's voice: short imperative sentences,
  second person.
- [ ] **Step 4: Run the tests and watch them pass.** Also run `:feature:actions:jvmTest` and `:composeApp:jvmTest
  --tests '*AiSkill*'`, since the Settings tests read the version.
- [ ] **Step 5: Run the full suite** `… jvmTest` with the output to a file, and report the totals from the XML.
- [ ] **Step 6: Commit** `feat(skins): AI skill makes image skins`.
