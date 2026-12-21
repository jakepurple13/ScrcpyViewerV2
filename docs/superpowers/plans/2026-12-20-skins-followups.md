# Skins follow-ups Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Fix the minor findings that were deferred while building custom and image skins (released in v1.34.0),
and the test that flaked on the v1.34.0 tag run.

**Architecture:** Small, independent fixes in the code that already exists. There are no new screens and no new formats.

**Tech Stack:** Kotlin, Compose Multiplatform desktop, JUnit scene tests.

**Spec:** `docs/superpowers/specs/2026-12-20-image-skins-design.md`, which still binds. Every item below comes from a
review ledger of image skins 1/4 to 4/4.

**Branch:** `fix/skins-followups` off `main` (c42c0d6e). The PR goes into `main`.

## Global Constraints

- Nothing user-visible changes beyond what each task states. Wide layouts stay as they are.
- UI must work at 360, 520, 700 and 1000 dp. Motion follows the repo's `CLAUDE.md` motion rules.
- No `java.awt`, `javax.swing` or `javax.imageio` in `jvmMain`.
- Tests that wait poll a condition with a cap, never a fixed sleep, and never assert on wall-clock time.
- `@Flaky` is a last resort, only with a reason that names what races, and only if the cause can't be fixed.

## Review Focus

1. A skins-inbox file that keeps throwing. Expected: it ends up in `rejected/` with a reason, and is not retried every
   second forever (Task 2).
2. A Winamp import whose name clashes. Expected: the clash is asked before the conversion runs, and the answer
   converts once (Task 3).
3. Holding an arrow key on a slice guide. Expected: one undo step per held key, not one per pixel (Task 4).

---

### Task 1: The flaky editor save test

`SkinEditorViewModelTest.secondSaveWhileOneRunsIsRefused` failed once on macOS CI (v1.34.0 tag run 50709426217) with a
bare `Expected value to be true.`. That message is either the `assertTrue(r.state().saving)` after `runCurrent()`, or
`assertTrue(first.await())`.

**Files:** `feature/skins/src/jvmTest/.../skins/editor/SkinEditorViewModelTest.kt`; the view model only if the cause
is there.

- [ ] **Step 1:** Use superpowers:systematic-debugging. Find out which assertion fails and why.
  - Candidates are suspension points in `save()` before `saving = true` (`checking?.join()`), work started by `open()`
    on real IO threads (staging), and the repository's file watcher rescanning on `backgroundScope`.
  - Reproduce by running the test in a loop, for example 200 runs of a copy of the test in one class.
  - Add a message to each `assertTrue`, so a future failure names itself.
- [ ] **Step 2:** Fix the cause.
  - If the code is fine and the test waits on the wrong signal, make the test wait for the real signal with a capped
    poll.
  - If the view model really can return early or fail, fix that, with a test.
- [ ] **Step 3:** Verify: the loop passes every time. Then run `:feature:skins:jvmTest`.
- [ ] **Step 4:** Commit `test(skins): …` or `fix(skins): …`, naming the cause.

### Task 2: Inbox robustness

**Files:** `core/common/.../skins/SkinInbox.kt`, `SkinRepository.kt` (`checkPackage`, `putPackageFromInbox`,
`sweepLeftovers`); tests in `SkinInboxTest` / `SkinInboxPackageTest` / `SkinPackageInboxTest`.

- [ ] **(a) A file whose processing throws is retried forever and logged every second.**
  - Count failures per file name and modified time.
  - After 3 throws, move the file to `rejected/` with `.error.txt` "Couldn't read this skin: <message>".
  - Test: a repository fake that throws, then after three polls the file is in `rejected/`.
- [ ] **(b) A clean package is unpacked twice.**
  - Let `putPackageFromInbox` install the folder that `checkPackage` already unpacked and checked. For example, add a
    `checkAndPutPackageFromInbox(source): Pair<SkinCheck, Result<Pair<SkinId, Boolean>>?>` that unpacks once, checks,
    and installs only when it is clean.
  - Keep the existing tests passing.
  - Test: one unpack per clean package, counted through a test seam.
- [ ] **(c) Extensions are matched case-sensitively.**
  - Accept `.VWRSKIN`, `.Json` and other cases in the inbox, the same as Import does.
  - Ignore `*.tmp` in any case.
  - Test.
- [ ] **(d) A crash mid-replace can leave two skins with the same name.**
  - In `sweepLeftovers`, restore a `.replaced-<uuid>-<name>` aside only when no skin with the aside's skin name
    (read from its `skin.json` or `.json`) is listed. Otherwise delete it.
  - Test: an aside named `oak.json` whose skin "Oak" now lives in `oak/` is deleted, not restored.
- [ ] **Commit** `fix(skins): inbox gives up on a file that keeps failing, unpacks once, any-case extensions`

### Task 3: Winamp import polish

**Files:** `core/common/.../skins/winamp/*`, `SkinRepository.kt` (`importWinamp`, `isWinamp`),
`composeApp/.../ui/settings/SettingsViewModel.kt` and `WinampImportDialog.kt`; their tests.

- [ ] **(a) The name clash is found only after the conversion.**
  - Check the file-derived name against the user skins before converting. Return `Clash` at once.
  - With Replace or Keep both, convert once.
  - Test: the clash comes back before any progress above 0, and the converter runs once per answered import.
- [ ] **(b) The zip is scanned twice** (`looksLikeWinamp`, then `read`).
  - Make one scan give both answers, for example `WinampZip.inspect(source): Result<WinampFiles?>`, where `null`
    means not Winamp.
  - Route `.zip` with it.
  - Test: one scan per import, through a test seam.
- [ ] **(c) No scrollbar without `genex.bmp`.**
  - When `genex.bmp` is missing and `pledit.bmp` is present, color the scrollbar from `pledit.bmp`:
    - the scroll handle (52, 53, 8, 18), average color, for the normal state
    - the selected handle (61, 53, 8, 18), average color, for hover
  - Add the row `Scrollbar` / `Thumb colors from pledit.bmp`.
  - Test.
- [ ] **(d) A second import while one converts is ignored silently.**
  - Show a snackbar message: `Finishing the import of <file> first`.
  - Test that the message is emitted.
- [ ] **(e) `pledit.txt` accepts a sign** (`Normal=-FFFFF`).
  - Accept only 6 hex digits, so a sign or other non-hex character means the line is skipped.
  - Test.
- [ ] **(f) The frame's flipped top edge is untested.**
  - Give `TestWinampSkin`'s bottom pieces a two-color pattern, with the top rows different from the bottom rows.
  - Assert that the frame's top edge is the flipped bottom edge.
- [ ] **Commit** `fix(skins): Winamp import asks about clashes first, reads the zip once, pledit scrollbar`

### Task 4: Slice editor polish

**Files:** `feature/skins/src/jvmMain/.../ui/skins/editor/inspector/SliceEditor.kt`, `SkinEditorViewModel.kt`
(`setSlice`, gestures); `SliceEditorTest` and the view-model tests.

- [ ] **(a) A held arrow key makes one undo step per pixel.**
  - Key repeats of the same edge and direction share one gesture until the key is released, or until another key or
    edge is used. The gesture key is the edge index while the key is down, cleared on key up.
  - Test: 10 repeated `KeyDown` events then a `KeyUp` give one undo step.
- [ ] **(b) The focused guide's cue is faint.**
  - Draw the focused guide at 2 dp in `colorScheme.primary`, with a 4 dp halo at 30% alpha. An unfocused guide keeps
    its current look.
  - Fade the cue in and out with a short tween (no motion under reduce motion).
  - Test: a scene test, where the focused guide's pixels differ from the unfocused render.
- [ ] **(c) Guides can cross.**
  - Clamp every edit so that `left + right <= width - 1` and `top + bottom <= height - 1`, in image px. This applies
    to drags, keys and number fields, and the clamp lives in the view model's `setSlice` so every path gets it.
  - Test: dragging the left guide past the right one stops one px short.
- [ ] **(d) A converting save flickers.** A loose skin becomes a folder on its first image save, and the preview
  blinks.
  - Find the frame where `looks` goes null or falls back during the id switch.
  - Keep the last looks until the new id's looks resolve.
  - Test: across the save, `state.looks` is never null.
- [ ] **Commit** `fix(skins): slice editor coalesces held keys, clearer focus, guides never cross, no flicker on converting save`

Each task ends with its module's tests, and the last task also runs the full `jvmTest`.
