# Module split: measurements

## Baseline (origin/main 1a577eb4, one module)

- `:composeApp:jvmTest`: 5456 tests, 28 skipped, 8 min 5 s wall clock (this machine, in-process compile, 6 GB heap).
- 2 tests failed on the base, both in the traces viewer that merged just before (#150), before any change of this
  branch:
  - `ui.traces.tabs.LogcatTabSceneTest`: `UncaughtExceptionsBeforeTest` (a coroutine leaked from an earlier test).
  - `ui.traces.tabs.SqlStateTest`: `AssertionError: the cap note`.
- Wrong-way imports at the start (checker, main and test sources): 642.

Incremental compile and peak memory: measured in Task 13, before and after, on clean checkouts of the base and the
branch.

## Before and after (Task 13, 2026-12-05, this machine)

Same commands on both sides: `-Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process`. The edits
are in logcat's `QuerySuggestions.kt` (`composeApp` before, `:feature:logcat` after): a string literal inside the
private `mineDescription`, then a new public `fun moduleProbe() = 1`. Each is timed as a warm
`:composeApp:jvmMainClasses`. Peak memory is the summed RSS of a `--no-daemon --no-build-cache clean
:composeApp:jvmMainClasses` process tree, sampled every 0.5 s.

| | main `1a577eb4` (one module) | `feat/modules` (18 modules) | `feat/modules`, `--parallel` |
|---|---|---|---|
| Private edit in logcat | 33.4 s | 9.1 s | 5.6 s |
| Public edit in logcat | 35.3 s | 8.0 s | 6.5 s |
| Clean compile | 53 s | 56 s | 53 s |
| Clean compile, peak memory | 3.59 GB | 3.48 GB | 3.57 GB |

Tests, all modules (`jvmTest`), `feat/modules` with `org.gradle.caching=true`:

- 5459 tests (main's 5456 plus `ResourcesOnClasspathTest` and `FullGraphTest`'s 2), 28 skipped, 0 failed. main's 2
  failing traces tests pass: the test JVM now has a 2 GB heap locally too.
- Every test again (`--rerun`): 7 min 15 s (main, `:composeApp:jvmTest`: 8 min 5 s).
- After a private edit in `:feature:network`: 3 min 28 s. Only network's tests and those of the modules above it
  (mirror, agent, app) run; the other 11 modules' results are up to date.
- Nothing changed: 13 s.

`org.gradle.parallel` stays off. Its peak (3.57 GB) sits within sampling noise of main's (3.59 GB) for 3 s on a clean
compile, and this machine and the Linux CI runner have both run out of memory before.
