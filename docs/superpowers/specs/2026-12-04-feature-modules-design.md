# Split `:composeApp` into core and feature modules

Date: 2026-12-04. Status: design, awaiting approval.

## Why

`:composeApp` is one Gradle module: about 127k lines of main code and 109k lines of tests in 1,036 files. Every edit
recompiles all of it, and every CI run tests all of it on three operating systems. The user wants the split for all of
these at once:

- **Faster builds.** An edit should recompile one module and the modules above it, not the whole app.
- **Less memory.** Whole-app Kotlin compiles are what OOM this machine (the in-process 6 GB heap workaround, and the
  one-agent-at-a-time rule). Smaller compile units lower the peak.
- **Faster work for Claude.** A change to Logcat should be checked with `:feature:logcat:jvmTest`, not the whole suite.
- **Better CI separation.** A PR that touches one feature should not retest every other feature.
- **Clean boundaries.** Module edges enforce which way dependencies point; today nothing stops an engine importing UI.

## Decisions already made (by the user)

- Approach A: shared core modules plus one module per feature (see Approaches).
- Agent/MCP gets its own module, `:feature:agent`.
- Do every module now, in one branch. Merge conflicts with open branches are dealt with afterwards.
- The traces viewer (`feat/traces`, PR #150) lands before this work, so this branch starts from `feat/traces` (merged
  with current `main`) and splits its code too. Remote access (`feat/remote-access`, #149) lands after this work and
  moves its code into the new modules then.
- Traces gets its own flat module, `:feature:traces`, not one nested under bug reports: bug reports uses traces, not
  the other way round, and traces works on its own (record from a phone, open a trace file).

## Goals

- Every module listed below exists, builds, and owns its main code and its tests.
- No import cycles between modules (Gradle would refuse them anyway).
- All existing tests still pass, run from the module that owns them. The full suite still runs with one command.
- The app behaves and looks exactly as it does now. Packaged builds (macOS, Windows, Linux) still work.
- CI skips tests whose module and dependencies did not change.
- `CLAUDE.md` says which module holds what and how to test one module.

## Non-goals

- No package renames. Classes keep their `com.programmersbox.scrcpyviewer.…` packages; only the files move. A package
  may be split across modules (fine on the JVM, no JPMS here).
- No api/impl split per feature (approach B). A feature can get one later if it becomes a rebuild hotspot.
- No behavior, UI or settings-format change. No new features.
- `:companion`, `:capture-protocol` and the wear module stay as they are.
- No DI framework change: Koin with its compiler plugin stays.

## Anti-goals (failure even if it builds)

- Tests deleted, skipped or weakened to make a module compile.
- Making every `internal` declaration public wholesale. Only declarations used across a module edge become public.
- A packaged app that differs from today's (missing resource, missing native library, wrong version string).
- Wide-layout screenshot renders that change.
- A `:core` module that quietly becomes a second monolith because moving code down was easier than fixing an edge.
  Move only what a lower module truly needs.

## Approaches

| | Approach | Trade-off | Verdict |
|---|---|---|---|
| A | Core modules + one module per feature, small shared "api" modules to break cycles | Editing a feature's public code recompiles the modules above it; still far less than today | **Picked** |
| B | Each feature split into `:api` and `:impl` | Best rebuild locality and cycles vanish by design, but about 28 modules, an interface per cross-feature call and more Koin wiring, in an already huge change | Rejected: doubles module count for a modest extra gain |
| C | Layers (`:data`, `:domain`, `:ui`) | A feature change touches all three, so builds, Claude's work and CI barely improve | Rejected |

## Module map

Paths are directories under the repo root; Gradle paths mirror them (`core/common` is `:core:common`).

| Module | Takes (packages under `com.programmersbox.scrcpyviewer`) |
|---|---|
| `:core:common` | root utilities (`Os`, `AppDataDir`, `closingOnCancel`, `AppIcon`, `AppTitle`, generated `BuildInfo` and `APP_VERSION`), `state`, `options`, `telemetry`, `links`, `presets`, `tools` (`BundledTools`), DI qualifiers (`di.AppScope`, `di.DataDir`), and the plain theme value types that `AppSettings` stores (`AppTheme`, `ThemeMode`, `ThemePalette`, `ThemeStyle`, `CustomPalette`, `CustomNeon`, `DEFAULT_GLASS_OPACITY`) |
| `:core:device` | `adb`, `scrcpy`, `info` and `apps` (both call `AdbClient`), the `media` engine (decoder, recorder; FFmpeg/JavaCPP deps), shared shell/transfer helpers (`files.shellQuote`, `files.transferCacheRoot`, `files.ensurePrivateDir`, `DRAG_SWEEP_MIN_AGE_MILLIS`), `isEmulatorSerial`, `deviceTitle` |
| `:core:ui` | `ui.common`, `ui.theme` (composables), `ui.window`, `ui.navigation` motion constants and `MainWindowRequests`, plus the shared pieces features borrow today (see Cycle fixes) |
| `:core:mirror-api` | What features need from the mirror host without depending on `:feature:mirror` (see Cycle fixes) |
| `:core:agent-api` | What features and the mirror need from the agent without depending on `:feature:agent` |
| `:core:testing` | Shared test support: `Flaky`, `LeakedCoroutineReporter`, `TestMainDispatcherFactory` + its `META-INF/services` entry, `OsSupport`, scene/window-info helpers used by several modules' tests |
| `:feature:traces` | `traces`, `traces.record`, `ui.traces`, the trace engine `bugreport.trace` with the Perfetto protos (Wire), and the pieces both viewers share: Perfetto tool cards and opener (`PerfettoOpen`, `PerfettoSite`, `PerfettoUiServer`, `ToolCardView`, `TraceToolCard`, …), the trace timeline (`TraceTimelineModel`, `TraceTimelineView`), the bar widgets (`LabeledBar`, `barsStacked`, `rememberBarGrowth`), trace file discovery (`TraceFile`, `traceFilesIn`, `traceExtensions`), and the bug report file types traces reads (`BugReportFile`, `ZipItem`, `BugReportCacheDir`, `BugReportSaveDir`, `ServeResult`) |
| `:feature:bugreport` | `bugreport`, `ui.bugreport`, the tombstone proto (Wire) |
| `:feature:network` | `capture`, `ui.mirror.network` |
| `:feature:files` | `files` (except what moved to `:core:device`), `ui.mirror.files` |
| `:feature:logcat` | `logcat`, `ui.mirror.logcat` |
| `:feature:database` | `database`, `ui.mirror.database` |
| `:feature:shots` | `ui.mirror.shots` (screenshots, GIF export, markup) |
| `:feature:actions` | `actions`, `ui.actions`, the `ai-skill` resources |
| `:feature:devices` | `ui.devices`, `emulator`, `ui.presets` |
| `:feature:mirror` | `ui.mirror` root, `follow`, `arrange`, `links`, `apps`*, `ui.mirror.agent` (the agent chip and strip are mirror UI) |
| `:feature:agent` | `agent`, `agent.tools`, `ui.agents` |
| `:composeApp` | `Main`, `AppShutdown`, `di` (Koin root), `ui.App`, `ui.tray`, `ui.settings`, `ui.onboarding`, `ui.update`, `update`, packaging (Nucleus), licenses (AboutLibraries), `icon.png` and `tray` resources, cross-screen tests (`NarrowWidthsTest`, app-level screenshot tests) |

\* `ui.mirror.apps` (the app picker, `InstalledApps`) is used by database and network, so it goes to `:core:ui`, not
`:feature:mirror`.

Dependency order, lowest first; a module may depend only on modules to its left or on its row's listed peers:

```
:core:common ← :core:device ← :core:ui ← :core:mirror-api, :core:agent-api
  ← :feature:logcat, :feature:files, :feature:database
  ← :feature:traces
  ← :feature:bugreport (→ traces, logcat, files), :feature:shots (→ files), :feature:network (→ database, files)
  ← :feature:actions, :feature:devices
  ← :feature:mirror (→ every feature tab above)
  ← :feature:agent (→ mirror and the features it drives)
  ← :composeApp (→ everything)
```

## Cycle fixes

An import scan with the map above finds one big cycle. These edges point the wrong way; each gets the fix shown. The
builder may pick a different fix for an edge as long as the result is acyclic and nothing goes against the anti-goals.

| Wrong-way edge | Fix |
|---|---|
| everything → root `Os`, `AppDataDir`, `closingOnCancel`, `AppIcon`, `BuildInfo`, `APP_VERSION`, `tools.BundledTools`, `di.AppScope`, `di.DataDir` | Move to `:core:common` |
| `scrcpy.ScrcpySession` → `media` engine | `media` engine joins `scrcpy` in `:core:device` |
| `state.AppSettings` → theme value types, `agent.AgentSettings`, `ui.devices.info.DetailTab` | Move those value types to `:core:common` |
| `telemetry.Connection` → `ui.devices.isEmulatorSerial`; bugreport → `ui.devices.deviceTitle` | Move both to `:core:device` |
| `ui.common.Share` → `files` cache helpers; database → `files.shellQuote` | Move helpers to `:core:device` |
| `ui.window.AppWindow` → `ui.mirror.logcat.LogcatWrap`, `LocalLogcatWrap` | Move to `:core:ui` |
| logcat, database, shots, network windows → `ui.bugreport.isOpenReportKey` | Move to `:core:ui` |
| bugreport → `ui.settings` sidebar widths; bugreport → `ui.navigation` motion constants, `MainWindowRequests` | Move to `:core:ui` |
| actions → `ui.onboarding.IconBadge`, `PageDots`; actions → `ui.presets.ErrorBanner`, `PresetFileDialogs` | Move to `:core:ui` |
| bugreport, files, shots → mirror window and drag-and-drop helpers (`MirrorWindowHandle`, `TaoMirrorWindowHandle`, `LocalMirrorWindowHandle`, `animateWindowBounds`, `usableScreenBounds`, `zoomTarget`, `showWindowAt`, `shrunkAroundCenter`, `WakeStage`, `MIRROR_*`/`SCREEN_*` timing constants, `ScreenBoundsRef`, `screenBoundsOf`, `DropHint`, `DropOverlay`, `acceptAsCopy`, `copyDropAction`, `dropPaths`, `readDragData`, `rootPosition`, `sourceActions`) | Move to `:core:ui` (they are window and desktop helpers, not mirror logic) |
| database, network → `ui.mirror.apps` picker; database → `capture.InstalledPackage` | Picker to `:core:ui`, `InstalledPackage` to `:core:device` (beside `apps`) |
| `ui.mirror.agent` (chip, strip) → `agent.AgentLabels`, `AgentRecordingNote` | Those two go to `:core:agent-api` |
| files, devices, emulator, actions, shots → mirror state (`MirrorRequests`, `OpenMirrors`, `MirrorOrigins`, `mirrorOrigin`, `FileTransfers`, `QuickActionsMemory`, `DeviceQuickActions`, `VariablesDialog`, `isConnected`, `reportsSheetFocus`, `canOpenData`, `dataAccessReason`, `recordResultMessage`) | `:core:mirror-api`: move the type when it has no mirror-only dependencies, otherwise put an interface there and bind the mirror's implementation in Koin |
| network → `agent.DeviceWindow(s)`, `AgentLabels`, `AgentRecordingNote`, `SessionActivity`; actions → `agent.AgentConfigStatus`, `AgentToolConfigs`; mirror → `agent.tools.DatabaseRootRegistry`, `LogcatBufferRegistry` | `:core:agent-api`, same rule (move, or interface + Koin binding) |
| mirror → `ui.mirror.agent` (chip, strip) | `ui.mirror.agent` lives in `:feature:mirror` |

Tests that sit in a package's test folder move with that package. A test that reaches across modules goes to the lowest
module that sees everything it needs, usually `:composeApp`.

## Build setup

- A `build-logic` included build with convention plugins, so each module's build file is a few lines:
  - `scrcpy.jvm`: Kotlin Multiplatform with `jvm()`, `jvmToolchain(21)`, the shared test config (JUnit, test-retry
    with the `@Flaky` filter and `checkFlakyRetries`, `FLAKY_MAX_RETRIES`, the `-Pscreenshots` switch, `jvmArgs`, the
    leaked-coroutine reporter), and a `jvmTest` dependency on `:core:testing`.
  - `scrcpy.compose`: Compose compiler, Compose Multiplatform, Material 3, icons.
  - `scrcpy.koin`: Koin BOM, core, annotations, compose, and the Koin compiler plugin.
- Each module declares only the libraries it uses (FFmpeg only in `:core:device`, Wire only in `:feature:traces` and `:feature:bugreport`,
  the MCP SDK and Ktor server only in `:feature:agent`, and so on).
- `BuildInfo`/`APP_VERSION` generation moves to `:core:common`, still fed by the root `gradle.properties`
  `appVersion`. `:composeApp` keeps packaging, `downloadBundledTools`, the run tasks, the dev label and AboutLibraries.
  The licenses export must still list every module's dependencies.
- Koin: each module with definitions gets its own `@Module` (today one `@ComponentScan("…ui")` in `AppModule` finds
  everything; a scan sees only its own compilation once split). `:composeApp`'s `di` includes them all. Each module
  keeps the compiler plugin's compile-time check of its own definitions. My call, since it is not confirmed that
  koin-compiler 1.2.3 checks across Gradle modules: `:composeApp` adds a test that starts the full app graph and
  resolves every definition, so a missing cross-module binding fails the build.
- `FakeAppKoin` stays in `:composeApp`'s tests (it calls `di.startAppKoin`), as do the tests that use it.
- `gradle.properties`: turn on `org.gradle.caching=true`. Turn on `org.gradle.parallel=true` only if a measured local
  build stays within memory; otherwise leave it on for CI only.

## CI

- Use `gradle/actions/setup-gradle` with the build cache: `main` writes the cache, PRs read it. Test tasks are
  cacheable, so a module whose code and dependencies did not change gets its test results from the cache. That is the
  "only test what changed" behavior, without a hand-written affected-modules script.
- The test job runs `./gradlew jvmTest` (every module) instead of `:composeApp:jvmTest`. Reports from every module are
  uploaded.
- The package job is unchanged apart from task paths.

## Success criteria

- All tests pass on all three CI runners; the count of tests run matches today's (about 5,070), not fewer.
- `./gradlew :composeApp:run` starts and every screen works by a hand check.
- Wide screenshot renders (`-Pscreenshots`) match before and after.
- Packaged builds from CI install and start.
- Measured and written in the PR: an incremental build after a one-line change inside `:feature:logcat`, before and
  after, and peak memory of a clean build.
- No module depends on a module above it.

## Order of work

One branch, one commit per step, each step leaving the build green:

0. Branch from `feat/traces` merged with current `main` (resolve that merge first; PR #150 reports a conflict).
1. `build-logic` and `:core:testing`.
2. Fix the cycle edges inside `:composeApp` first (moves and interfaces), while it is still one module, so each later
   extraction is a plain file move.
3. Extract modules bottom-up: core modules, then features in dependency order, then agent.
4. CI and `gradle.properties` changes, measurements, `CLAUDE.md` update.

Use `git mv` and keep packages unchanged, so git's rename detection can carry open branches' edits onto the moved
files when they are merged later.

## Left to the builder

- The exact fix for each cycle edge, within the rule above. This includes the traces ↔ bug reports edges: bug report
  pieces traces uses that are window frame helpers (`JobRing`, `FlashOutline`, `SectionLabel`, `ExpandingRows`,
  `reportWindowBounds`, `reportWindowScreen`, `rememberSnackbarShareLauncher`, `ReflowGrid`, the status texts) go to
  `:core:ui`; `ui.devices.info.TAB`, `AxisSwitch`, `transform` go to `:core:ui`; `deviceTitle` is already in
  `:core:device`.
- Which `internal` declarations become public (let the compiler say).
- Where each cross-module test lands.
- Whether the mirror-api and agent-api modules need interfaces or only moved types.
- The convention plugin names and internals.
