package com.programmersbox.scrcpyviewer

/**
 * Marks a test (or every test in a class) whose failures are known to be timing, not the code under test. When it
 * fails, `jvmTest` runs it again, up to [retries] more times; if a run passes, the build passes and logs the test, its
 * failed runs and [reason] (a GitHub Actions warning on CI), so the flake stays visible. Unmarked tests are never
 * retried.
 *
 * A stopgap until the flake is fixed: say in [reason] what races (or link the issue), and remove the mark once the
 * test is stable. A real break fails every run, so retries don't hide it. [retries] is between 1 and
 * `FLAKY_MAX_RETRIES` in `build-logic/src/main/kotlin/FlakyRetries.kt`; a test that needs more failed runs than it allows fails the
 * build even if a later run passed.
 */
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
annotation class Flaky(val reason: String, val retries: Int = 1)
