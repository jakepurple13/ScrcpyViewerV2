# Feature Modules Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Split `:composeApp` into 18 Gradle modules (6 core, 11 feature, the app) with no behavior change.

**Architecture:** First, while the code is still one module, make every file belong wholly to one target module and
remove every wrong-way import, guarded by a checker script that reads a file-to-module map. Then add convention
plugins and extract modules bottom-up with `git mv`, packages unchanged, letting the compiler say which `internal`
declarations must become public. Last, CI, Gradle settings, measurements and `CLAUDE.md`.

**Tech Stack:** Gradle (Kotlin DSL, included build `build-logic`), Kotlin Multiplatform (`jvm()` only), Compose
Multiplatform, Koin 4.2.2 + koin-compiler 1.2.3, Wire, Nucleus, AboutLibraries, test-retry, GitHub Actions.

**Spec:** `docs/superpowers/specs/2026-12-04-feature-modules-design.md` (read it first; its module map, dependency
order and cycle-fix table are the source of truth).

## Global Constraints

- No package renames. Files move; `package` lines stay.
- No behavior, UI, settings-format or packaging change. Wide screenshot renders must match.
- Tests are never deleted, skipped or weakened to make something compile. Test count after = test count before.
- Only declarations used across a module edge become public. Never `internal` → public in bulk.
- Do not move code into a core module unless a lower module truly needs it.
- Every commit leaves `./gradlew jvmTest` green (all modules that exist at that commit).
- Gradle on this machine: `./gradlew -Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process …`.
  Run one Gradle build at a time; never run subagents in parallel.
- New worktrees need `local.properties` copied from `/Users/jacobrein/Desktop/scrcpy_viewer/local.properties`.
- Use `git mv` for every move so rename detection carries other branches' edits later.
- Commit messages end with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- Module directories and Gradle paths: `core/common` = `:core:common`, `feature/logcat` = `:feature:logcat`, etc.
  The app stays at `composeApp` = `:composeApp`.

## Review Focus

1. **Classpath resources that moved away from their reader** (`icon.png`, `tray/*`, `ai-skill/*`,
   `aboutlibraries.json`, test samples `sample.h264`, `sample.opus`, `jvmTest/resources/*`): the app and every test
   must still find them. Task 9 adds a smoke test that loads each runtime resource from the assembled app classpath.
2. **Koin bindings that only fail at runtime** once `@ComponentScan` sees one module: Task 11 adds
   `FullGraphTest` that starts the real app graph and resolves every definition and every `@KoinViewModel`.
3. **Same-package references across modules** (Kotlin needs no import within one package, so the checker cannot see
   them): caught only by compiling; every extraction task compiles all modules above it, not just the new one.
4. **Test-only system properties and task wiring** (`scrcpyviewer.bundledDir`, `copyCompanionApk`,
   `-Pscreenshots`, `-PdeviceTests`, `-PrealReport`, `-PtraceProcessor`, forkEvery, maxHeapSize, @Flaky retries)
   applied to every module's `jvmTest`: Task 7's convention plugin owns them; Task 7 checks `-Pscreenshots` still
   selects only `*ScreenshotTest`.
5. **The packaged app** (Nucleus bundles every module's jar and native libs; AboutLibraries lists every module's
   dependencies; `BuildInfo` values unchanged): Task 12 builds `packageDistributionForCurrentOS`, starts it, and
   diffs the licenses JSON and `BuildInfo.kt` against the baseline.

---

### Task 0: Branch, baseline, measurements

**Files:**
- Create: `docs/superpowers/plans/2026-12-04-feature-modules-measurements.md`

- [ ] **Step 1: Rebase the work onto traces.** In the worktree, `git fetch origin`, create branch `feat/modules` from
  `origin/feat/traces`, merge `origin/main` into it and resolve the conflicts (PR #150 reports one; keep both sides'
  behavior). Cherry-pick the spec commit `5ddc9f8a` and this plan's commit.
- [ ] **Step 2: Full suite green.** Run `./gradlew -Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process :composeApp:downloadBundledTools :composeApp:jvmTest`.
  Expected: BUILD SUCCESSFUL. If a test fails, stop and report; do not start the split on a red base.
- [ ] **Step 3: Record the baseline** in the measurements file:
  - Test count: sum of `tests=` attributes in `composeApp/build/test-results/jvmTest/*.xml`, and `skipped=`.
  - Incremental compile, private edit: warm build, then change a string literal inside a private function in
    `composeApp/src/jvmMain/kotlin/com/programmersbox/scrcpyviewer/logcat/` and time
    `./gradlew … :composeApp:jvmMainClasses` (wall clock from `time`). Revert.
  - Incremental compile, public edit: add `fun moduleProbe() = 1` to the same file, time the same task. Revert.
  - Peak memory, clean compile: `./gradlew --stop`, then run `./gradlew … clean :composeApp:jvmMainClasses` while a
    loop samples `ps -axo rss,command | grep -E 'GradleDaemon|KotlinCompileDaemon'` every 0.5 s; record the max RSS.
  - SHA-256 of `composeApp/build/generated/appVersion/kotlin/**/BuildInfo.kt` and a copy of the generated
    `aboutlibraries.json` saved to `/private/tmp/…/scratchpad/baseline-aboutlibraries.json` (not committed).
  - Wide screenshot baseline: `./gradlew … :composeApp:jvmTest -Pscreenshots`; copy the rendered PNG folder to the
    scratchpad.
- [ ] **Step 4: Commit** the measurements file: `docs: baseline measurements for the module split`.

### Task 1: Module map and wrong-way import checker

**Files:**
- Create: `scripts/modules/map.txt`, `scripts/modules/deps.txt`, `scripts/modules/check.py`,
  `scripts/modules/test_check.py`

**Interfaces:**
- Produces: `python3 -I scripts/modules/check.py` → exit 0 and `OK: <n> files, 0 wrong-way imports`, or exit 1 and
  one line per wrong-way import `<file> (<module>) -> <import> (<module>)`, plus `UNMAPPED <file>` lines.
  `python3 -I scripts/modules/check.py --module <name>` lists the files (main and test) mapped to that module, one
  repo-relative path per line (Task 8+ moves use it).
- `map.txt`: one rule per line, `<module> <pattern>`, where pattern is a package (`ui.mirror.logcat`, matches the
  package and its subpackages) or a file override `file:<path relative to kotlin/>` (wins over packages). Most
  specific rule wins. Module names: `core:common`, `core:device`, `core:ui`, `core:mirror-api`, `core:agent-api`,
  `core:testing`, `feature:bugreport`, `feature:traces`, `feature:network`, `feature:files`, `feature:logcat`,
  `feature:database`, `feature:shots`, `feature:actions`, `feature:devices`, `feature:mirror`, `feature:agent`, `app`.
- `deps.txt`: `<module>: <dep> <dep> …` direct allowed deps, exactly the spec's dependency order:
  `core:device: core:common`; `core:ui: core:device core:common`; `core:mirror-api: core:ui core:common`;
  `core:agent-api: core:common`; `core:testing: core:ui core:common`; `feature:logcat|files|database|traces: core:*`
  (files and shots may also use `core:mirror-api`); `feature:bugreport: feature:traces feature:logcat feature:files`
  + core; `feature:network: feature:database feature:files core:agent-api` + core; `feature:shots: feature:files
  core:mirror-api` + core; `feature:actions: core:agent-api core:mirror-api` + core; `feature:devices:
  feature:bugreport feature:traces core:mirror-api` + core; `feature:mirror`: every feature above + both api modules
  + core; `feature:agent: feature:mirror` + every feature below it + `core:agent-api` + core; `app`: everything.
  The checker allows the transitive closure.

- [ ] **Step 1: Write `test_check.py`** (plain `unittest`, temp dir fixture with three tiny `.kt` files):
  `test_allowed_import_passes` (feature → core: exit 0), `test_wrong_way_import_reported` (core → feature: exit 1,
  line names both files' modules), `test_file_override_beats_package`, `test_unmapped_file_reported`,
  `test_main_and_test_sources_both_checked` (a wrong-way import in `jvmTest` is reported too),
  `test_module_listing` (`--module` prints main and test paths).
- [ ] **Step 2: Run** `python3 -I -m unittest scripts/modules/test_check.py` → FAIL (no `check.py`).
- [ ] **Step 3: Implement `check.py`.** Reads every `.kt` under `composeApp/src/{jvmMain,jvmTest}/kotlin` (and, from
  Task 8 on, every module's `src/*/kotlin`), takes the `package` line, maps it, and checks each
  `import com.programmersbox.scrcpyviewer.…` (the imported package is the leading lowercase segments; a fully
  lowercase import is a top-level function, so drop its last segment). Test files map like main files; a test file
  may also import `core:testing`.
- [ ] **Step 4: Run** the unit tests → PASS.
- [ ] **Step 5: Write `map.txt`** from the spec's module map and run `check.py` on the real tree. Expected: exit 1
  with the wrong-way imports the spec's cycle table lists (and no `UNMAPPED`). Save the count in the measurements file.
- [ ] **Step 6: Commit** `build: module map and wrong-way import checker`.

### Task 2: Cycle fixes toward `core:common` and `core:device`

Make each listed symbol live in a file that maps wholly to the low module, then update `map.txt` overrides so the
file maps there. Moving a symbol out of a mixed file means a new file in the same package (same package, so callers
are unchanged).

**Files (expected; follow the checker):**
- Modify: `ui/theme/Theme.kt` (or wherever `AppTheme`, `ThemeMode`, `ThemePalette`, `ThemeStyle`, `CustomPalette`,
  `CustomNeon`, `DEFAULT_GLASS_OPACITY` live) → create `ui/theme/ThemeValues.kt` holding those types only.
- Create: `agent/AgentSettings.kt` if `AgentSettings` shares a file; `ui/devices/info/DetailTab.kt`;
  `ui/devices/DeviceNames.kt` (`deviceTitle`, `isEmulatorSerial`); `files/ShellQuote.kt`, `files/TransferCacheRoot.kt`
  (`shellQuote`, `transferCacheRoot`, `ensurePrivateDir`, `DRAG_SWEEP_MIN_AGE_MILLIS`);
  `capture/InstalledPackage.kt`; plus traces' `state.AppSettings` imports from `traces` (value types only).
- Modify: `scripts/modules/map.txt` (file overrides).

- [ ] **Step 1:** Run `check.py`; note the edges whose target is in this task's list.
- [ ] **Step 2:** Split the files and add the overrides (root utilities, `di.AppScope`, `di.DataDir`, `tools`,
  `state`, `options`, `telemetry`, `links`, `presets` → `core:common`; `adb`, `scrcpy`, `info`, `apps`, `media`
  engine, the helpers above → `core:device`). If `di.AppScope`/`di.DataDir` share `AppModule.kt`, move them to
  `di/Qualifiers.kt`.
- [ ] **Step 3:** `check.py` → none of this task's edges remain. `./gradlew … :composeApp:jvmTest` → green.
- [ ] **Step 4: Commit** `refactor: give core:common and core:device files of their own`.

### Task 3: Cycle fixes toward `core:ui`

**Symbols** (spec cycle table + traces list): `LogcatWrap`, `LocalLogcatWrap`, `isOpenReportKey`, settings sidebar
widths (`SidebarIconsWidth`, `SidebarNarrowestListWidth`, `settingsSidebarIcons`, `settingsSidebarWidth`),
`SHARED_AXIS_*` constants, `MainWindowRequests`, `IconBadge`, `PageDots`, `ErrorBanner`, `PresetFileDialogs`, mirror
window and drop helpers (`MirrorWindowHandle`, `TaoMirrorWindowHandle`, `LocalMirrorWindowHandle`,
`animateWindowBounds`, `usableScreenBounds`, `zoomTarget`, `showWindowAt`, `shrunkAroundCenter`, `WakeStage`,
`MIRROR_*`, `SCREEN_*`, `ScreenBoundsRef`, `screenBoundsOf`, `DropHint`, `DropOverlay`, `acceptAsCopy`,
`copyDropAction`, `dropPaths`, `readDragData`, `rootPosition`, `sourceActions`), the `ui.mirror.apps` picker
package, report frame helpers traces uses (`JobRing`, `FlashOutline`, `SectionLabel`, `ExpandingRows`,
`reportWindowBounds`, `reportWindowScreen`, `rememberSnackbarShareLauncher`, `ReflowGrid`, `WaitingText`,
`StartingText`, `TimedOutNote`, `PortBusyText`, `OpenedText`, `NoBrowserText`, `CardButtons`, `formatBytes`,
`formatDurationNs`), `ui.devices.info.TAB`, `AxisSwitch`, `transform`.

- [ ] **Step 1:** Split mixed files into new same-package files holding only these symbols; add `map.txt` overrides
  to `core:ui`. A helper that drags a feature dependency with it (a helper that reads `MirrorController`, say) does
  not go down: it goes to `core:mirror-api` in Task 5 instead; note it.
- [ ] **Step 2:** `check.py` → no edge into a feature from `core:ui` and none of this task's edges remain. Full
  `jvmTest` green.
- [ ] **Step 3: Commit** `refactor: give core:ui files of their own`.

### Task 4: Traces and bug reports untangled

- [ ] **Step 1:** Map `traces`, `traces.record`, `ui.traces`, `bugreport.trace` to `feature:traces`. Split the
  shared pieces the spec lists (`PerfettoOpen`, `PerfettoSite`, `PerfettoUiServer`, `ServeResult`, `ToolCardView`,
  `ToolCardActions`, `TraceToolCard`, `TraceTimelineModel`, `TraceTimelineView`, `TraceSummary`, `LabeledBar`,
  `barsStacked`, `rememberBarGrowth`, `TraceFile`, `traceFilesIn`, `traceExtensions`, `BugReportFile`, `ZipItem`,
  `BugReportCacheDir`, `BugReportSaveDir`) into same-package files mapped to `feature:traces`.
- [ ] **Step 2:** Split `composeApp/src/jvmMain/proto`: `tombstone.proto` → stays with bug reports;
  `trace_processor_rpc.proto` → traces (moved in Task 9; for now just confirm which Kotlin uses which generated
  classes).
- [ ] **Step 3:** `check.py` → no `feature:traces → feature:bugreport` edge. Full `jvmTest` green.
- [ ] **Step 4: Commit** `refactor: separate traces from bug reports`.

### Task 5: `core:mirror-api` and `core:agent-api`

**Interfaces:**
- Produces in `core:mirror-api` (same packages as today): the mirror state features use — `MirrorRequests`,
  `OpenMirrors`, `MirrorOrigins`, `mirrorOrigin`, `FileTransfers`, `QuickActionsMemory`, `DeviceQuickActions`,
  `VariablesDialog`, `isConnected`, `reportsSheetFocus`, `canOpenData`, `dataAccessReason`, `recordResultMessage`,
  plus anything Task 3 deferred.
- Produces in `core:agent-api`: `DeviceWindow`, `DeviceWindows`, `AgentLabels`, `AgentRecordingNote`,
  `SessionActivity`, `AgentConfigStatus`, `AgentToolConfigs`, `DatabaseRootRegistry`, `LogcatBufferRegistry`,
  `AgentSettings` if Task 2 left it there.
- Rule: move the declaration as is when everything it references is at or below the api module. Otherwise extract an
  interface with the members callers use (same simple name; rename the implementation `<Name>Impl` or
  `Mirror<Name>`), bind it in `di/AppModule.kt` (`single<Name> { get<Impl>() }` style, matching the file's DSL), and
  change callers' constructor parameters to the interface.

- [ ] **Step 1:** Map `ui.mirror.agent` to `feature:mirror`; do the moves/interfaces; overrides in `map.txt`.
- [ ] **Step 2:** `python3 -I scripts/modules/check.py` → `OK: … 0 wrong-way imports`. Full `jvmTest` green; test
  count equals the baseline.
- [ ] **Step 3: Commit** `refactor: mirror and agent api surfaces; no wrong-way imports left`.

### Task 6: Checkpoint review

- [ ] **Step 1:** Run `./gradlew … :composeApp:run -PdevLabel="Modules: cycle fixes (one module)"` for the user's
  hand check only if they ask; otherwise confirm the diff since Task 1 contains only file splits, moves, interfaces
  and Koin bindings (`git diff --stat`, spot-read every non-move hunk).
- [ ] **Step 2:** Wide screenshot renders (`-Pscreenshots`) match the Task 0 baseline byte-for-byte or by the
  existing screenshot comparison.

### Task 7: `build-logic` convention plugins and `:core:testing`

**Files:**
- Create: `build-logic/settings.gradle.kts`, `build-logic/build.gradle.kts`,
  `build-logic/src/main/kotlin/scrcpy.jvm.gradle.kts`, `scrcpy.compose.gradle.kts`, `scrcpy.koin.gradle.kts`,
  `build-logic/src/main/kotlin/FlakyRetries.kt` (`flakyClasses`, `checkFlakyRetries`, `FLAKY_MAX_RETRIES = 3`,
  `FLAKY_ANNOTATION`), `core/testing/build.gradle.kts`
- Modify: `settings.gradle.kts` (`includeBuild("build-logic")`, include `:core:testing`),
  `composeApp/build.gradle.kts` (apply the three plugins, delete the moved blocks)
- Move (`git mv`): `Flaky.kt`, `LeakedCoroutineReporter.kt`, `TestMainDispatcherFactory.kt`, `OsSupport.kt`,
  `jvmTest/resources/META-INF/services/*`, and `ui/SceneTestSupport.kt`, `ui/PanesSupport.kt`,
  `ui/ScreenshotSupport.kt` if the checker shows tests in several future modules use them → `core/testing/src/jvmMain/…`.
  `FakeAppKoin.kt` stays.

**Interfaces:**
- `scrcpy.jvm`: applies kotlinMultiplatform + test-retry, `jvm()`, `jvmToolchain(21)`, `jvmTest` deps
  (`kotlin-test`, `kotlinx-coroutines-test`, `kotlinx-coroutines-swing`, `project(":core:testing")` except in
  `:core:testing` itself), and the whole `tasks.matching { it.name == "jvmTest" }` block from
  `composeApp/build.gradle.kts` (filters, leaked-coroutine listener, @Flaky retry, CI forkEvery/maxHeapSize, the
  `realReport`/`traceProcessor`/`deviceTests` properties). `bundledDir` for tests is the root project's
  `composeApp/bundled`; `copyCompanionApk` dependency stays wired from `:composeApp` only for modules whose tests read
  `scrcpyviewer.bundledDir` (today: `capture`, `tools`, `agent` device tests).
- `scrcpy.compose`: composeCompiler + composeMultiplatform, `compose.desktop.currentOs`, material3, icons extended.
- `scrcpy.koin`: Koin BOM, core, annotations, compose, compose-viewmodel, koinCompiler plugin.

- [ ] **Step 1: Failing check:** add `build-logic/src/test/kotlin/FlakyRetriesTest.kt` (Gradle TestKit not needed;
  unit-test `checkFlakyRetries`' over-budget decision with a fake failure map and a stub annotation class) → FAIL.
- [ ] **Step 2:** Create build-logic and the plugins; move test support; switch `:composeApp` to the plugins.
- [ ] **Step 3:** `./gradlew -p build-logic test` → PASS. `./gradlew … jvmTest` → green, same test count.
  `./gradlew … jvmTest -Pscreenshots` runs only `*ScreenshotTest` classes (check the XML names).
- [ ] **Step 4: Commit** `build: convention plugins and :core:testing`.

### Task 8: Extract the core modules

**Files:**
- Create: `scripts/modules/move.py` — `move.py <module> <dir>`: `git mv` every file `check.py --module <module>`
  lists from `composeApp/src/{jvmMain,jvmTest}/kotlin/<path>` to `<dir>/src/{jvmMain,jvmTest}/kotlin/<path>`.
- Create: `core/common/build.gradle.kts`, `core/device/build.gradle.kts`, `core/ui/build.gradle.kts`,
  `core/mirror-api/build.gradle.kts`, `core/agent-api/build.gradle.kts`; Modify: `settings.gradle.kts`,
  `composeApp/build.gradle.kts`.

**Per module, in this order: common, device, ui, mirror-api, agent-api. One commit each.**

- [ ] **Step 1:** `move.py core:<name> core/<name>`; write its build file (plugins from Task 7; only the libraries
  its files import — FFmpeg/JavaCPP with `hostClassifier` only in `core:device`; `apk-parser` where `apps` lives;
  `nucleus-*` where window code lives). `:composeApp` and every not-yet-extracted module gets
  `implementation(project(":core:<name>"))`; use `api(...)` only for a dependency whose types appear in this
  module's public signatures.
- [ ] **Step 2 (`core:common` only):** move the `generateAppVersion` task, `buildInfo`, PostHog properties and
  `appVersion`/`companionVersionCode` there; make `APP_VERSION` and `BuildInfo` public. Move `icon.png` to
  `core/common/src/jvmMain/resources` if `AppIcon` stays in `core:common`.
- [ ] **Step 3:** Compile: `./gradlew … :composeApp:jvmMainClasses :composeApp:jvmTestClasses`. For each
  "cannot access … it is internal" error, make that declaration public (nothing else). Repeat until it compiles.
- [ ] **Step 4:** `./gradlew … jvmTest` → green; test count unchanged; `check.py` → OK.
- [ ] **Step 5: Commit** `build: extract :core:<name>`.

### Task 9: Extract leaf features: logcat, files, database, traces

Same steps as Task 8, one commit per module, in that order. Extras:
- `feature:traces` and later `feature:bugreport` each apply the Wire plugin with only their roots and prunes (copy the
  matching `root(...)`/`prune(...)` lines from `composeApp/build.gradle.kts`); move the proto file with `git mv`.
- [ ] **Resource smoke test:** in `:composeApp` add `ResourcesOnClasspathTest` asserting
  `Thread.currentThread().contextClassLoader.getResource(it) != null` for `icon.png`, every file under the old
  `composeApp/src/jvmMain/resources/tray` and `ai-skill`, and `aboutlibraries.json`. Write it in this task's first
  commit; it must pass at every later commit.

### Task 10: Extract bugreport, shots, network, actions, devices

Same steps as Task 8, one commit per module, in that order. `ai-skill` resources go with `feature:actions`. Each
Koin-annotated class (`@KoinViewModel` in `ui/actions`, `ui/presets`, `ui/devices/**`) needs its module to apply
`scrcpy.koin` and declare `@Module @ComponentScan("<its packages>") class <Feature>Module`; `di/AppModule.kt`
includes it where `@ComponentScan("com.programmersbox.scrcpyviewer.ui")` used to find it.

### Task 11: Extract mirror and agent; full Koin graph test

- [ ] **Step 1: Failing test first:** `composeApp/src/jvmTest/.../di/FullGraphTest.kt` — start the real app graph the
  way `Main.kt` does (through `startAppKoin` or its test twin `FakeAppKoin` with real modules), then for every
  definition in every loaded module call `koin.get` by its type (Koin's `verify()`/`checkModules` or iterate
  `koin.instanceRegistry.instances`), and resolve each `@KoinViewModel` class. Assert no exception. Temporarily drop
  one `includes(...)` to see it fail, then restore.
- [ ] **Step 2:** Extract `feature:mirror` then `feature:agent` as in Task 8 (MCP SDK, Ktor server only in agent).
- [ ] **Step 3:** `jvmTest` green, same count, `FullGraphTest` passes.
- [ ] **Step 4: Commit** per module.

### Task 12: App module cleanup and packaging

- [ ] **Step 1:** `:composeApp/build.gradle.kts` keeps only Nucleus packaging, run tasks, dev label,
  `downloadBundledTools`, `copyCompanionApk`, AboutLibraries, and its own deps (every module). AboutLibraries must
  collect from the runtime classpath, which now includes every module's dependencies.
- [ ] **Step 2:** `./gradlew … :composeApp:packageDistributionForCurrentOS`; install/open the built app; it starts.
  Diff the generated `aboutlibraries.json` and `BuildInfo.kt` with the Task 0 copies: identical apart from ordering.
- [ ] **Step 3:** `-Pscreenshots` renders match the Task 0 baseline.
- [ ] **Step 4: Commit** `build: composeApp keeps only the app`.

### Task 13: CI, Gradle settings, measurements

**Files:** Modify `.github/workflows/build.yml`, `gradle.properties`, the measurements file.

- [ ] **Step 1:** `build.yml` test job: add `gradle/actions/setup-gradle` (pinned major `v4`) with
  `cache-read-only: ${{ github.ref != 'refs/heads/main' }}`; run `./gradlew :composeApp:downloadBundledTools jvmTest`
  (keep `xvfb-run` and the in-process flag on Linux); upload `**/build/reports/tests/**` and
  `**/build/test-results/**`. Package job: task paths only. On tag runs (`refs/tags/v*`) the test step adds
  `--no-build-cache`, so every unit test runs fresh before a release (user decision 2026-12-04).
- [ ] **Step 2:** `gradle.properties`: `org.gradle.caching=true`. Measure a clean `jvmMainClasses` with
  `org.gradle.parallel=true` using the Task 0 RSS sampler; keep it on only if peak RSS ≤ the Task 0 baseline peak.
  Otherwise leave it off and pass `--parallel` in CI only.
- [ ] **Step 3:** Repeat Task 0's measurements against `:feature:logcat` (private and public edit) and the clean peak
  memory; write before/after in the measurements file.
- [ ] **Step 4: Commit** `ci: per-module tests with the Gradle build cache`.

### Task 14: CLAUDE.md, cleanup, PR

- [ ] **Step 1:** `CLAUDE.md`: new `## Modules` section — the module table (module, what it holds, may depend on),
  "find a class's module with `git ls-files '*/<Name>.kt'`", "test one module: `./gradlew :feature:logcat:jvmTest`",
  "a new feature gets its own `:feature:x` module applying `scrcpy.jvm` (+ `scrcpy.compose`, `scrcpy.koin`)", "never
  make a lower module depend on a higher one; add to `core:mirror-api`/`core:agent-api` instead". Update the paths in
  existing sections that name `composeApp/src/...` files (`ui/common/AdaptiveListDetail.kt` etc. now live in
  `core/ui`), and the Tests section's `ui/NarrowWidthsTest.kt` path.
- [ ] **Step 2:** Delete `scripts/modules/` (Gradle now enforces the edges). `check.py` is no longer needed.
- [ ] **Step 3:** Full `jvmTest` green; test count = baseline.
- [ ] **Step 4: Commit**, push `feat/modules`, open a PR into `main` with the measurements and the module table.
  Do not merge; the user decides (traces #150 must be in `main` first).
