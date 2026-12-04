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
