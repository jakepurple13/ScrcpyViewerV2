# Scrcpy Vwr: project notes for Claude Code

## Modules

The app is split into Gradle modules (design: `docs/superpowers/specs/2026-12-04-feature-modules-design.md`).
Packages didn't change when files moved, so a class keeps its package whichever module holds it. Find a class's module
with `git ls-files '*/<Name>.kt'`.

| Module | What it holds | Depends on |
|---|---|---|
| `:core:common` | settings and their store, OS and data dir helpers, telemetry, the HTTP client, `BuildInfo` (generated) | nothing |
| `:core:device` | adb, the scrcpy session, video and audio decoding (FFmpeg), recording, installed apps, device files | common |
| `:core:ui` | theme and styles, the adaptive building blocks (`ui/common`), window chrome, motion | common, device |
| `:core:mirror-api` | what features know of mirror windows without `:feature:mirror` | common, device, ui |
| `:core:agent-api` | what features know of AI agents without `:feature:agent` | common |
| `:core:testing` | test-only: `@Flaky`, the scene and screenshot helpers, shared fakes | common, device, ui |
| `:feature:logcat` | logcat reading, filters, export, the Logcat tab and window | core |
| `:feature:files` | file transfer and the Files tab | core, mirror-api |
| `:feature:database` | app data and the database viewer | core |
| `:feature:traces` | Perfetto recording, trace_processor, the trace window | core, logcat |
| `:feature:bugreport` | bug report capture, the readers, the report window | core, logcat, files, traces |
| `:feature:shots` | screenshots and recordings | core, mirror-api, files |
| `:feature:network` | the capture tunnel, its CA, the Network tab | core, agent-api, files, database |
| `:feature:actions` | custom actions, the Actions screen, the AI skill | core, mirror-api, agent-api |
| `:feature:inspect` | the Inspect tab: layout inspector, accessibility check, performance overlay | core |
| `:feature:skins` | the skin editor window | core |
| `:feature:devices` | Devices and Presets screens, pairing, emulators, device info | core, mirror-api, traces, bugreport |
| `:feature:mirror` | the mirror window, its toolbar, side panel and quick actions | core, both apis, every feature but agent |
| `:feature:agent` | the MCP server, agent tools, permissions, the Agents screen | core, both apis, every other feature |
| `:composeApp` | the app: `Main.kt`, the Koin graph (`di/AppModule.kt`), Settings, tray, update, packaging | everything |

(`core` in that column means common, device and ui.) `:companion`, the Android capture app, and `:capture-protocol`,
which it shares with `:feature:network` and `:feature:agent`, sit outside the desktop app.

- Test one module: `./gradlew :feature:logcat:jvmTest`. `./gradlew jvmTest` runs every module's tests.
  CI splits them into `jvmTestUpper` and `jvmTestLower` (root `build.gradle.kts`); a new module joins the lower half
  by itself.
- A new feature gets its own `:feature:x` module that applies `id("scrcpy.jvm")` and, as it needs them,
  `id("scrcpy.compose")` and `id("scrcpy.koin")` (`build-logic/`). Add it to `settings.gradle.kts` and to
  `composeApp`'s dependencies.
- Never make a lower module depend on a higher one (Gradle refuses the cycle). When a lower module needs something
  from a higher one, add an interface to `:core:mirror-api` or `:core:agent-api` and bind it in `di/AppModule.kt`
  (for example `AgentGrants`, which `PermissionGate` implements).
- A feature with `@KoinViewModel`s declares `@Module @ComponentScan("<its packages>") class <Feature>Module`, and
  `AppModule` includes it. `FullGraphTest` fails for a view model whose module nothing includes. A type the app gives
  at Koin start (`DataDir`, `EmulatorEnvironment`) needs `@Provided` on the parameter in another module: the
  class-level `@Provided` isn't seen across modules.
- `internal` stops at the module. Make a declaration public only when another module uses it.
- A test fake that a higher module's tests reuse stays in its feature's tests, made public; the higher module adds
  `implementation(project(":feature:x", "testOutput"))` to its `jvmTest` dependencies; that jar brings `:feature:x`
  and its own `jvmTest` dependencies along, so don't repeat them. Test resources live in the module whose tests
  own them, and travel in the same jar. Only fakes that use nothing
  but the core modules go in `:core:testing`. Tests that start the app's Koin graph (`startAppKoin`) live in
  `composeApp`.

## UI must work at every window size

Every screen, tab, sheet and dialog must stay readable and animated from its window's minimum size up to full
screen. The design that set this up is `docs/superpowers/specs/2026-11-12-narrow-window-layouts-design.md`; read
it before building a new screen. Section 6c holds the user's decisions from hand testing.

When you add or change UI, check it at a 360 dp window, at 520, at 700, and at full size. Only the narrow layouts
may change; wide layouts stay as they are.

### Pick the screen pattern

- **Task screens** (Devices, Presets, Actions: the user does one thing at a time). Use `AdaptiveListDetail`
  (`ui/common/AdaptiveListDetail.kt` in `:core:ui`). It shows two panes only from an 840 dp window
  (`TwoPaneMinWindowWidth`). Narrower, it shows the list first, even with a remembered selection. Clicking an item
  calls `panes.push()`, and the detail slides over the list. Back is a "Back to list" arrow (`BackArrowRow`), Esc,
  or ⌘[ (Ctrl+[ on Windows and Linux).
- **Browse screens** (Settings: the user should see what can be changed while changing it). Keep the sidebar at
  every width. It narrows, then turns into an icon column with tooltips (`ui/settings/SettingsScreen.kt` in
  `composeApp`).

### Use the shared building blocks (`ui/common` in `:core:ui`)

- `AdaptiveRow`: a label beside its control, stacking the label above when the label would get less than
  `textMin`. Use it for setting rows and field + button rows.
- `AdaptiveSegmentedButtons` with `ControlSize` (`Full`, `Icons`, `Menu`): segmented choices that drop their
  labels, then become one menu button.
- `PriorityBar` with `BarItem(priority = …)`: toolbars that fold low-priority actions into a ⋮ menu. It composes
  each item twice; the measuring copy has `LocalBarProbe.current == true`. Never put effects, focus requesters,
  menus or position callbacks inside a bar item; keep menus outside the bar.
- `SelectionHighlight`: the sliding Material selection behind list rows. Other theme styles keep their own
  selected-row look.
- `glideOnFlip` / `LayoutFlips` (`FlipGlide.kt`): children glide only when a layout switches shape (columns,
  stacked or inline).

### Motion rules

- Every size or position change uses `layoutSpring()` (`ui/common/AdaptiveMotion.kt`). Fades and color changes
  keep short tweens.
- Read reduce motion from `LocalReduceMotion.current`. Never call `systemReducesMotion()` outside a window root.
  Every window root (`AppWindow`) provides `LocalReduceMotion`. Under reduce motion, changes snap or fade.
- Anything sized by the window follows a drag directly, in the same frame. Only discrete layout switches animate.
  Plain `animateBounds` or `animateContentSize` on window-sized content lags the drag; avoid it. Use
  `layoutFraction` or `layoutDp` (which snap in the same frame when not gliding), a custom `Layout` driven by a
  switch fraction (see `MorphRow` in `ui/mirror/links/LinksTab.kt` in `:feature:mirror`, or `AdaptiveRow`), and
  `resizing(width)` or `flipGliding(shape)` to turn lazy-list placement springs off while a drag resizes rows.
- Springs overshoot: clamp any animated size or padding to at least 0 (`coerceAtLeast(0)`).
- When content reflows, animate the container's height too, not only the children.

### Desktop gotchas

- Don't use the AWT move cursor (`Cursor.MOVE_CURSOR`). Nucleus Tao maps it to a private macOS selector that
  current macOS no longer has, and hovering it crashes the app. Use `PointerIcon.Hand`.
- Window minimum sizes are set through `AppWindow(minSize = …)`: main 360×480, mirror 344×360, logcat 360×360, database 360×360, network 360×360, report 360×400, raw 360×360, trace 360×400, repro 360×400.

### Tests

- Add narrow scene tests for new UI at 360, 520, 700 and 1000 dp. Add a new screen to `ui/NarrowWidthsTest.kt`
  (in `composeApp`): its primary action is shown and inside the window, and no text is squeezed under 40 px.
- `ImageComposeScene` doesn't update `LocalWindowInfo.containerSize` when the scene is resized. Build a new scene
  per width, or provide a test `WindowInfo` (see `SettingsNarrowTest`).
- To let a scene come to rest, prefer `SceneDriver.framesUntilStill(150)` over `frames(150)` when the test sets all the state
  itself: it skips frames that have nothing to draw. Pass `endlessAnimationsHeld` as the scene's `coroutineContext`
  when it shows an endless animation, or it is never still. Keep `frames` when work on another thread must arrive.
- CI on macOS and Windows reports reduce motion on. Always pass `motion` or `LocalReduceMotion` explicitly in tests.
  For animations, assert "strictly between old and new, then settled", not fixed tween fractions.
- Screenshot tests (`-Pscreenshots`) render about 3 frames, so animated layouts must start at their target. Compare
  wide renders before and after a change; they should match.

### Flaky tests

- A test is flaky when it fails, then passes on a rerun of the same code, and the change didn't touch what it tests.
  First look for the cause and fix it: usually a test waiting on the wrong signal, a timeout too short for a slow CI
  runner, or a coroutine leaking past its test. `LeakedCoroutineReporter` names the leaking test in the CI log.
- If you can't fix it now, mark it `@Flaky(reason = "...", retries = n)` (`Flaky.kt` in `:core:testing`). Say in
  `reason` what races, and which CI run failed (or link an issue). Keep `retries` at the fewest that cover it (1 to
  3, `FLAKY_MAX_RETRIES` in `build-logic/src/main/kotlin/FlakyRetries.kt`). Put the mark on the test, or on the
  class only when every test in it is flaky.
- `jvmTest` retries only marked tests. A test that passes on a retry is logged with its reason (a GitHub Actions
  warning on CI). The build still fails when a test needs more retries than it allows, or when an unmarked test in
  the same class passes only on a retry.
- `@Flaky` is temporary. When you fix the cause, remove the mark in the same change.

## Dev label

Gradle run tasks put an amber "DEV" chip in every window's title bar, with a label naming what the run tests
(`ui/window/DevLabel.kt` in `:core:ui`), so a dev run is never mistaken for the installed app. Packaged builds never
show it.

Whenever you launch the app for the user to hand-test something, pass a label: a short title (under 50 characters)
naming the change, for example `./gradlew :composeApp:run -PdevLabel="Network tab: MQTT newest-first"`. Without
`-PdevLabel` the chip shows the git branch.

## Releasing

Follow the "Releasing" section of `README.md`.
