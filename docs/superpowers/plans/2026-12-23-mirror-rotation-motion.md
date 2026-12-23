# Mirror Rotation Motion Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** When the phone rotates, the mirror window reshapes around its middle while the picture turns inside it, as one 450 ms movement.

**Architecture:** `Stage` detects the turn and asks the window to reshape through a small shared object, `RotationTurn`. The window animates its bounds (AppKit on macOS, per frame elsewhere). The picture's angle and size are computed at draw time from the stage's real size, so it can't drift from the window. A copy of the old frame covers the live video while Android plays its own rotation.

**Tech Stack:** Kotlin, Compose Desktop, Nucleus (Tao), Skia; kotlin.test with `ImageComposeScene`.

**Spec:** `docs/superpowers/specs/2026-12-23-mirror-rotation-motion-design.md`

## Global Constraints

- Turn: 450 ms, curve (0.2, 0, 0, 1). Old copy: opaque for the first 300 ms, then fades over 150 ms.
- Lean: 3 degrees and scale 0.97 over 180 ms; back after 1000 ms without a new shape.
- Reduce motion: window snaps, new frame fades in over 150 ms, no turn, no lean. Read `LocalReduceMotion.current`.
- macOS window motion only through `animateWindowBounds` / `animateMacFrame`. Never set bounds per frame there.
- Bounds are window units; stage sizes are px. Convert with `density.density`.
- Taps keep mapping through `InputMapper` unchanged: the motion only changes drawing.
- Animations are read in draw or layer blocks, never in composition.
- Tests pass `motion` / `LocalReduceMotion` explicitly.
- All files are in `feature/mirror/src/{jvmMain,jvmTest}/kotlin/com/programmersbox/scrcpyviewer/ui/mirror/`.
- Test command: `./gradlew :feature:mirror:jvmTest --tests '<Class>'`. If Kotlin runs out of memory add `-Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process`.

## Review Focus

1. The window's minimum size (344 x 360) stops it short of its target: the picture must still end upright (Task 1).
2. A second rotation mid-turn: starts from what is on screen, and the first copy is freed (Task 2).
3. The phone disconnects mid-turn: the turn finishes and the old copy never stays over the Disconnected card (Task 2).
4. A window at a screen edge: the landscape window stays in the work area, and turning back doesn't lose its height (Task 1).
5. Rotating while the quick actions sheet opens or the window is being arranged: no reshape fights that animation (Task 3).

---

### Task 1: Turn geometry

**Files:** Create `RotationTurn.kt`; test `RotationTurnTest.kt`.

**Interfaces (produces):**
```kotlin
const val ROTATION_MILLIS = 450
const val OLD_FRAME_HOLD_MILLIS = 300
const val OLD_FRAME_FADE_MILLIS = 150

/** [window] resized to [width] x [height] around its middle, then moved only as far as [workArea] needs. */
fun turnedBounds(window: Rectangle, width: Int, height: Int, workArea: Rectangle): Rectangle

/** A reshape's stage sizes, px. */
data class StageReshape(val from: IntSize, val to: IntSize)

/** 0..1 from the stage's real size; [clock] (0..1, eased) without a reshape; always 1 once [clock] is 1. */
fun turnProgress(stage: Size, reshape: StageReshape?, clock: Float): Float

/** How the turned picture is drawn: [size] is the new frame's, before turning by [degrees] about the stage's middle. */
data class TurnedPicture(val size: Size, val degrees: Float)

/** [from] degrees and [oldImage] at 0; upright and [newImage] at 1. Its turned corners always fit [stage]. */
fun turnedPicture(oldImage: Size, newImage: Size, stage: Size, from: Float, progress: Float): TurnedPicture

/** The old copy's opacity at [elapsedMillis]: 1 to 300, 0 from 450, linear between. */
fun oldFrameAlpha(elapsedMillis: Float): Float
```

- [ ] **Step 1: Write the failing tests**
  - `turns around its middle`: `turnedBounds(Rectangle(400, 100, 416, 820), 836, 400, Rectangle(0, 25, 1920, 1000)) == Rectangle(190, 310, 836, 400)`.
  - `stays in the work area`: the same window at x = 0 gives x = 0; at x = 1504 gives `x + width == 1920`; one larger than the work area starts at the area's top-left.
  - `progress follows the stage`: reshape (360x780 to 780x360): 0f at 360x780, 0.5f at 570x570, 1f at 780x360, clamped outside; 0.4f for clock 0.4f with a null reshape.
  - `a window stopped by its minimum size still finishes`: stage 500x500, clock 1f gives 1f.
  - `equal stage sizes use the clock`: from == to gives the clock (no division by zero).
  - `starts exactly over the old picture`: old 360x780, new 780x360, from 90, progress 0: size (780, 360), degrees 90.
  - `corners stay inside`: for progress 0..1 in steps of 0.05, both directions, stage lerped between the two shapes: the turned bounding box is at most the stage + 0.5 px; at 1 the size is `newImage` and degrees 0.
  - `old frame alpha`: 1f at 0 and 300, 0.5f at 375, 0f at 450.
- [ ] **Step 2:** Run `RotationTurnTest`. Expected: compile failure, unresolved names.
- [ ] **Step 3:** Implement. `turnedPicture` lerps from the old image with width and height swapped to `newImage`, then multiplies by the existing `turnFitScale(size, stage, degrees)`. Progress uses whichever stage side changes more.
- [ ] **Step 4:** Run `RotationTurnTest`. Expected: PASS.
- [ ] **Step 5:** Commit `Mirror: geometry of the rotation turn`.

### Task 2: The picture turns, the old frame covers

**Files:** Modify `StageMotion.kt`, `MirrorStage.kt`, `MirrorContent.kt` (passes the object through); test `StageMotionTest.kt`, create `StageTurnSceneTest.kt`.

**Interfaces:**
- Consumes: Task 1.
- Produces:
```kotlin
/** Shared by the window and its stage. A plain class; its state is read at draw time. */
@Stable class RotationTurn {
    /** Set while the window reshapes for this turn; null when the window keeps its size. */
    var reshape: StageReshape? by mutableStateOf(null)
    /** Set by the window: reshapes it for a frame that turned. Returns once the bounds are final. */
    var reshapeWindow: suspend (oldFrame: IntSize, newFrame: IntSize, animate: Boolean) -> Unit = { _, _, _ -> }
}
```
  `Stage` and `MirrorContent` gain `rotation: RotationTurn = remember { RotationTurn() }`. `StageMotion` gains `internal var oldFrame: ImageBitmap?` and `val clock: Animatable<Float, AnimationVector1D>` (elapsed ms), replacing `turn` and `turnOldImage`.

- [ ] **Step 1: Write the failing scene tests** in `StageTurnSceneTest` (frames from `VideoFrame.of`, solid red portrait and solid blue landscape, scene 400x400, `rotation` with no window). Read pixels at the middle:
  - `the old picture covers the new one, then gives way`: red at 200 ms, neither pure red nor pure blue at 375 ms, blue at 500 ms.
  - `the picture turns`: at 100 ms the covered area's bounding box is strictly between the portrait and the landscape rectangle; at 500 ms it equals the landscape one.
  - `reduce motion never turns`: with `LocalReduceMotion` true the bounding box is only ever the landscape rectangle once the new frame is in; blue by 200 ms.
  - `a second rotation mid-turn starts where it is`: rotate back at 200 ms; the next frame's bounding box differs from the last by under 40 px; `oldFrame` is null 500 ms later.
  - `disconnecting mid-turn frees the old frame`: `oldFrame` is null within 500 ms.
  - `the window is asked once per rotation`: a fake `reshapeWindow` records (portrait, landscape, true) once; with reduce motion `animate` is false; a new size of the same shape records nothing.
- [ ] **Step 2:** Run `StageTurnSceneTest`. Expected: compile failure, `RotationTurn` unresolved.
- [ ] **Step 3:** Implement in `rememberStageMotion`:
  - When `frameSize` changes shape, copy the old frame with `Screenshot.copy` before waiting for the new one. Skip the copy if the latest frame already has the new shape.
  - Keep the existing `TURN_WAIT_FRAMES` wait. Then run `reshapeWindow(old, new, !reduceMotion)` and the clock (linear, 0 to `ROTATION_MILLIS`) side by side, and call `reshapeWindow` even when nothing is revealed yet, with `animate = false`.
  - Interrupted: the new turn's start angle and size are those last drawn. Free `oldFrame` and clear `reshape` in `finally`.
  - Draw: the layer no longer rotates for a turn. The canvas draws the live frame and then the old copy (alpha `oldFrameAlpha`), both with `turnedPicture`; the old copy is turned a further quarter back so it starts upright. The curve is applied to the clock only when `reshape` is null.
  - Reduce motion: no copy; the new frame's alpha goes 0 to 1 over 150 ms.
  - Remove `turnStartScale` and `TURN_MILLIS` with their tests.
- [ ] **Step 4:** Run `StageTurnSceneTest`, `StageMotionTest`, `StageInputTest`. Expected: PASS.
- [ ] **Step 5:** Commit `Mirror: the old screen turns into the new one`.

### Task 3: The window reshapes with it

**Files:** Modify `MirrorWindow.kt` (sizing effect and live aspect lock, about lines 855-970); create `RotationReshape.kt`; test `RotationReshapeTest.kt`.

**Interfaces:**
- Consumes: `RotationTurn`, `turnedBounds`, `StageReshape`, `aspectLockedStage`, `aspectMaxHeight`, `animateWindowBounds`.
- Produces:
```kotlin
data class ReshapeTarget(val bounds: Rectangle, val stage: StageReshape)

/** Null when the window keeps its size: not floating, held, Fit or the aspect lock off, or already the right shape (within 2 px). */
fun reshapeTarget(
    window: Rectangle, stage: IntSize, oldFrame: IntSize, newFrame: IntSize, workArea: Rectangle, density: Float,
    floating: Boolean, held: Boolean, fit: Boolean, aspectLock: Boolean,
): ReshapeTarget?
```
  `animateWindowBounds` in `:core:ui` gains `curve: FloatArray = if (grow) ZOOM_IN_CURVE else ZOOM_OUT_CURVE`; the turn passes (0.2, 0, 0, 1).

- [ ] **Step 1: Write the failing tests** in `RotationReshapeTest`:
  - `portrait to landscape keeps the long side and the middle`: window (400, 100, 416, 820), stage 360x780, frame 1080x2340 to 2340x1080, density 1, work area (0, 25, 1920, 1000): bounds (190, 310, 836, 400), stage 360x780 to 780x360.
  - `there and back returns to the same bounds`: applying it twice gives (400, 100, 416, 820).
  - `density 2 converts only the stage`: stage 720x1560 gives the same bounds.
  - `taller than the screen is held to the work area`: landscape stage 1400 px wide turning to portrait in the same work area has height at most 1000 and keeps the frame's aspect within 1 px.
  - `keeps its size`: null for each of floating = false, held = true, fit = false, aspectLock = false.
- [ ] **Step 2:** Run `RotationReshapeTest`. Expected: compile failure.
- [ ] **Step 3:** Implement `reshapeTarget`. Maximum stage height is the work area's height less the chrome.
- [ ] **Step 4:** Wire it in `MirrorWindow.kt`:
  - Remember one `RotationTurn`, pass it to `MirrorContent`, and set `reshapeWindow`.
  - The sizing effect returns at once, before its delay, for a frame that turned after `autoSized`; the turn owns it. Its other cases stay as they are.
  - `reshapeWindow` first waits for `pinnedStage == null`. Then it sets `appResizing`, calls `handle.lockAspect(null)`, sets `rotation.reshape`, and runs `animateWindowBounds` for `ROTATION_MILLIS` (or sets `handle.bounds` when `animate` is false).
  - Whether it reshapes or not, it finishes by updating `lastFrame`, `lastStage` and `lastWindowSize`, so the sizing effect doesn't correct again. `appResizing` clears after `APP_RESIZE_HOLD_MS`.
  - The live aspect lock effect's `wanted` also requires `rotation.reshape == null`.
- [ ] **Step 5:** Run `RotationReshapeTest`, `AspectLockTest`, `WindowArrangerTest`, `MirrorWindowMotionTest`. Expected: PASS.
- [ ] **Step 6:** Commit `Mirror: the window reshapes with the rotation`.

### Task 4: React on press

**Files:** Modify `StageMotion.kt`, `MirrorStage.kt`, `MirrorSideToolbar.kt`, `MirrorWindow.kt` (its `onAction`); extend `StageTurnSceneTest.kt`.

**Interfaces:** `RotationTurn` gains `fun pressed()` and `val presses: Int` (snapshot state). `SideToolbar` gains `rotatePresses: Int = 0`.

- [ ] **Step 1: Write the failing tests**
  - `a press leans the picture`: 200 ms after `pressed()` the picture's bounding box is wider than at rest and inside the stage.
  - `no answer puts it back`: 1500 ms after the press the pixels equal the resting ones.
  - `the turn starts from the lean`: a new shape 200 ms after the press; the next frame's bounding box differs by under 40 px.
  - `reduce motion does not lean`: pixels unchanged 200 ms after the press.
- [ ] **Step 2:** Run `StageTurnSceneTest`. Expected: the four new tests fail.
- [ ] **Step 3:** Implement. `onAction` calls `pressed()` for `MirrorAction.Rotate` only; followed windows and agents don't. The lean goes the way `turnStartDegrees` says the turn will go, scaled by `turnFitScale`. The Rotate icon turns 360 degrees over 500 ms per press through `graphicsLayer`, not under reduce motion.
- [ ] **Step 4:** Run `StageTurnSceneTest` and `StageMotionTest`. Expected: PASS.
- [ ] **Step 5:** Commit `Mirror: Rotate answers the press at once`.

### Task 5: Check it for real

- [ ] **Step 1:** Run in one call, side by side where the machine allows: `./gradlew :feature:mirror:jvmTest :core:ui:jvmTest :feature:shots:jvmTest :composeApp:jvmTest`. Expected: BUILD SUCCESSFUL.
- [ ] **Step 2:** Run the stage screenshots (`-Pscreenshots`, `StageScreenshotTest`, updated for the new turn). Still stages match the ones from `main`.
- [ ] **Step 3:** Boot `civit_ci_repro` (`-no-window -read-only -no-snapshot`), set its three animation scales to 1 (they are 0 on that AVD), and run `./gradlew :composeApp:run -PdevLabel="Mirror: smoother rotation"`.
- [ ] **Step 4:** Check: rotate both ways from the button and with `cmd window user-rotation lock 1` / `lock 0`; animation scales 0; twice quickly; maximized; arranged; zoomed; sheet open; near a screen edge; an app locked to portrait; the first rotation after launch (the spike's first resize began 3 s late).
- [ ] **Step 5:** Hand check by the user on macOS, and on Windows, before merging to `main`.
