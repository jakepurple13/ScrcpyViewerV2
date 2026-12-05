import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.tasks.testing.Test
import org.gradle.api.tasks.testing.TestDescriptor
import org.gradle.api.tasks.testing.TestListener
import org.gradle.api.tasks.testing.TestOutputEvent
import org.gradle.api.tasks.testing.TestOutputListener
import org.gradle.api.tasks.testing.TestResult
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.getByType
import org.gradle.testretry.TestRetryTaskExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import java.util.concurrent.ConcurrentHashMap

/** The root version catalog. */
internal val Project.libs: VersionCatalog get() = extensions.getByType<VersionCatalogsExtension>().named("libs")

internal fun VersionCatalog.lib(alias: String) = findLibrary(alias).get()

/**
 * Every module of the app: Kotlin Multiplatform with one jvm() target on JDK 21, the test libraries, :core:testing
 * (the @Flaky mark, the test main dispatcher, the leaked-coroutine reporter) and the jvmTest setup: test filters by
 * Gradle property, leaked-coroutine lines, @Flaky retries, CI heap and forks, local probe properties.
 */
class ScrcpyJvmPlugin : Plugin<Project> {
    override fun apply(project: Project) = with(project) {
        pluginManager.apply("org.jetbrains.kotlin.multiplatform")
        pluginManager.apply("org.gradle.test-retry")
        extensions.configure<KotlinMultiplatformExtension> {
            jvmToolchain(21)
            jvm()
            sourceSets.getByName("jvmTest").dependencies {
                implementation(libs.lib("kotlin-test"))
                implementation(libs.lib("kotlinx-coroutines-test"))
                // Tests run scenes on the Swing thread; see TestMainDispatcherFactory. The app itself has no Swing.
                implementation(libs.lib("kotlinx-coroutines-swing"))
                if (path != ":core:testing") implementation(project(":core:testing"))
            }
        }
        tasks.matching { it.name == "jvmTest" }.configureEach { configureJvmTest(this as Test) }
        exposeTestOutput()
    }
}

/**
 * The module's compiled tests as a jar in the `testOutput` configuration, for the fakes and builders a higher module's
 * tests reuse (`implementation(project(":feature:x", "testOutput"))` in its jvmTest). Gradle runs only a module's own
 * test classes, so the reused ones never run twice. A reused helper must be public: `internal` stops at the module.
 * The jar brings what the tests were built with: the module itself and its jvmTest dependencies (other modules'
 * testOutput, test libraries such as sqlite-jdbc), so a consumer needs no copy of them.
 */
private fun Project.exposeTestOutput() {
    val kotlin = extensions.getByType<KotlinMultiplatformExtension>()
    val testJar = tasks.register("jvmTestJar", org.gradle.api.tasks.bundling.Jar::class.java) {
        archiveClassifier.set("tests")
        from(kotlin.jvm().compilations.getByName("test").output.allOutputs)
    }
    configurations.create("testOutput") {
        isCanBeConsumed = true
        isCanBeResolved = false
        extendsFrom(configurations.getByName("jvmTestImplementation"), configurations.getByName("jvmTestRuntimeOnly"))
    }
    dependencies.add("testOutput", project)
    artifacts.add("testOutput", testJar)
}

// Offscreen screenshot tests are slow; run them only with -Pscreenshots.
// Real-device tests (*DeviceTest, *EndToEndTest) need attached devices; run them only with -PdeviceTests.
// The macOS cursor smoke (*MacSmokeTest) moves the real pointer; run it only with -PmacCursorSmoke.
// Frame-time benchmarks (*PerfTest) take minutes; run them only with -PperfTests.
private fun Project.configureJvmTest(test: Test) {
    val screenshots = hasProperty("screenshots")
    val deviceTests = hasProperty("deviceTests")
    val macCursorSmoke = hasProperty("macCursorSmoke")
    val perfTests = hasProperty("perfTests")
    test.filter {
        if (screenshots) includeTestsMatching("*ScreenshotTest")
        if (deviceTests) {
            includeTestsMatching("*DeviceTest")
            includeTestsMatching("*EndToEndTest")
        }
        if (macCursorSmoke) includeTestsMatching("*MacSmokeTest")
        if (perfTests) includeTestsMatching("*PerfTest")
        if (!screenshots) excludeTestsMatching("*ScreenshotTest")
        if (!deviceTests) {
            excludeTestsMatching("*DeviceTest")
            excludeTestsMatching("*EndToEndTest")
        }
        if (!macCursorSmoke) excludeTestsMatching("*MacSmokeTest")
        if (!perfTests) excludeTestsMatching("*PerfTest")
        // A module may have no test of the kind asked for (-Pscreenshots in a module without screenshots).
        isFailOnNoMatchingTests = false
    }
    // LeakedCoroutineReporter (:core:testing) writes each coroutine exception that escaped its test to stderr, tagged.
    // Print those in the build log with the test that was running: runTest later fails some other test with
    // UncaughtExceptionsBeforeTest, and without this line nothing names the test that leaked.
    test.addTestOutputListener(object : TestOutputListener {
        override fun onOutput(descriptor: TestDescriptor, event: TestOutputEvent) {
            // One event per line; the reporter tags each line of the trace.
            if ("[leaked-coroutine-exception]" in event.message) {
                logger.lifecycle("Leaked coroutine exception while running ${descriptor.className ?: "-"} > ${descriptor.name}: ${event.message.trimEnd()}")
            }
        }
    })
    // @Flaky tests that fail run again (the test-retry plugin, limited in doFirst to the classes that use the mark).
    // The plugin's retry count is one cap for all, so the listener below holds each test to its own @Flaky(retries),
    // and checkFlakyRetries logs every test that needed one.
    val retry = test.extensions.getByType<TestRetryTaskExtension>()
    // Many failures at once is a broken build, not flakes: don't spend time retrying it.
    retry.maxFailures.set(10)
    val flakyFailures = ConcurrentHashMap<Pair<String, String>, Int>()
    test.addTestListener(object : TestListener {
        override fun beforeSuite(suite: TestDescriptor) {}
        override fun afterSuite(suite: TestDescriptor, result: TestResult) {}
        override fun beforeTest(testDescriptor: TestDescriptor) {}
        override fun afterTest(descriptor: TestDescriptor, result: TestResult) {
            val className = descriptor.className ?: return
            if (result.resultType == TestResult.ResultType.FAILURE) flakyFailures.merge(className to descriptor.name, 1) { a, b -> a + b }
        }
    })
    test.doFirst {
        flakyFailures.clear()
        // Read once the test classes are compiled. With no @Flaky test, nothing is retried (an empty filter would
        // let the plugin retry every class).
        val marked = flakyClasses(test)
        retry.maxRetries.set(if (marked.isEmpty()) 0 else FLAKY_MAX_RETRIES)
        retry.filter.includeClasses.set(marked)
    }
    // Runs only when every test passed in the end, so each test counted here failed and then passed on a retry.
    test.doLast { checkFlakyRetries(test, flakyFailures) }
    // The same heap locally as on CI: Gradle's 512 MB default ran out in LogcatTabSceneTest and hung the whole run.
    test.maxHeapSize = "2g"
    // On CI, log each test as it starts: when a job hangs and times out, the last STARTED line names the test.
    if (System.getenv("CI") == "true") {
        test.testLogging { events("started", "failed", "skipped") }
        // A fixed heap instead of a quarter of the runner's memory (the 2g above): with Gradle, xvfb, native Skia
        // surfaces and FFmpeg processes alongside, an uncapped test JVM ran the Linux runner out of memory.
        // The heap cap doesn't bound native memory (Skia surfaces, FFmpeg): one test JVM grew to 13 GB resident on
        // the 16 GB Linux runner and the runner died mid-step. A fresh JVM every 25 test classes (of about 220)
        // releases it. Most of that was tests not closing the images ImageComposeScene.render() returns (fixed in
        // SceneDriver); a fork of 25 classes now peaks near 1.4 GB, so this is a safety margin.
        test.forkEvery = 25
    }
    // RealReportProbeTest runs every bug report reader over a real report zip; local only, never on CI.
    findProperty("realReport")?.let {
        test.systemProperty("scrcpyviewer.realReport", it.toString())
        // The probe deletes the extracted (personal) text after the run unless -PrealReportKeep is set.
        if (hasProperty("realReportKeep")) test.systemProperty("scrcpyviewer.realReportKeep", "true")
        test.testLogging { showStandardStreams = true }
        test.outputs.upToDateWhen { false }
    }
    // TraceProcessorSessionIntegrationTest runs a downloaded trace_processor_shell; local only, never on CI.
    // -PtraceProcessorTrace optionally names a real .pftrace for it to load as well.
    findProperty("traceProcessor")?.let {
        test.systemProperty("scrcpyviewer.traceProcessor", it.toString())
        findProperty("traceProcessorTrace")?.let { trace -> test.systemProperty("scrcpyviewer.traceProcessorTrace", trace.toString()) }
        // MemoryRealTest reads a Memory-preset trace (process stats and meminfo) when given.
        findProperty("traceProcessorMemoryTrace")?.let { test.systemProperty("scrcpyviewer.traceProcessorMemoryTrace", it.toString()) }
        // PowerRealTest reads a Battery-preset trace (battery counters, power rails when the phone has them) when given.
        findProperty("traceProcessorPowerTrace")?.let { test.systemProperty("scrcpyviewer.traceProcessorPowerTrace", it.toString()) }
        // TraceFactsRealTest also checks a sched + freq only trace (a bug report's) when given.
        findProperty("traceProcessorSchedTrace")?.let { test.systemProperty("scrcpyviewer.traceProcessorSchedTrace", it.toString()) }
        // TraceTimelineRealTest saves its rendering here (else to the temp folder).
        findProperty("timelinePng")?.let { test.systemProperty("scrcpyviewer.timelinePng", it.toString()) }
        test.testLogging { showStandardStreams = true }
        test.outputs.upToDateWhen { false }
    }
    if (deviceTests) {
        // Device tests in any module install the companion APK and push scrcpy-server from composeApp/bundled.
        test.dependsOn(":composeApp:downloadBundledTools", ":composeApp:copyCompanionApk")
        test.systemProperty("scrcpyviewer.deviceTests", "true")
        // The bundled tools live in the app module, whichever module's tests drive the device.
        test.systemProperty("scrcpyviewer.bundledDir", rootProject.layout.projectDirectory.dir("composeApp/bundled").asFile.absolutePath)
        findProperty("deviceSerials")?.let { test.systemProperty("scrcpyviewer.deviceSerials", it.toString()) }
        findProperty("audioSeconds")?.let { test.systemProperty("scrcpyviewer.audioSeconds", it.toString()) }
        findProperty("debugPackage")?.let { test.systemProperty("scrcpyviewer.debugPackage", it.toString()) }
        findProperty("probeDir")?.let { test.systemProperty("scrcpyviewer.probeDir", it.toString()) }
        test.testLogging { showStandardStreams = true }
        test.outputs.upToDateWhen { false }
    }
}
