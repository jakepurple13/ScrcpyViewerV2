import org.gradle.api.GradleException
import org.gradle.api.tasks.testing.Test
import java.io.File
import java.net.URLClassLoader

/** The most retries a @Flaky test may ask for (the test-retry plugin's cap for every test). */
const val FLAKY_MAX_RETRIES = 3
const val FLAKY_ANNOTATION = "com.programmersbox.scrcpyviewer.Flaky"

/** A test's @Flaky mark: why it is flaky and how many failed runs it may have. */
data class FlakyMark(val reason: String, val retries: Int)

/** What [judgeRetries] found: one log line per retried test, and the tests that failed more than they may. */
data class RetryJudgement(val lines: List<String>, val overBudget: List<String>)

/**
 * Judges each test in [failures] (class and test name to its failed runs) against its @Flaky mark, which [markOf]
 * reads by class name and method name. A test fails the build when it failed more times than its retries allow
 * (capped at [FLAKY_MAX_RETRIES]), has no mark (a budget of 0), or has a blank reason.
 */
fun judgeRetries(
    failures: Map<Pair<String, String>, Int>,
    markOf: (className: String, method: String) -> FlakyMark?,
): RetryJudgement {
    val lines = mutableListOf<String>()
    val overBudget = mutableListOf<String>()
    for ((key, failed) in failures.toSortedMap(compareBy({ it.first }, { it.second }))) {
        val (className, testName) = key
        // Kotlin Multiplatform names a test "name[jvm]"; the JVM method keeps the backticked name with its spaces.
        val mark = markOf(className, testName.removeSuffix("[jvm]"))
        val reason = mark?.reason ?: "(no @Flaky found)"
        val retries = mark?.retries ?: 0
        lines += "Flaky test passed on retry: $className > $testName failed $failed time(s), " +
            "@Flaky allows $retries. Reason: $reason"
        if (failed > retries.coerceAtMost(FLAKY_MAX_RETRIES) || reason.isBlank()) overBudget += "$className > $testName"
    }
    return RetryJudgement(lines, overBudget)
}

/**
 * The compiled test classes that use @Flaky on the class or any method: their class files name its descriptor. The
 * test-retry plugin's own annotation filter reads class annotations only, so the retry filter takes these class names.
 */
fun flakyClasses(task: Test): List<String> {
    val descriptor = "L${FLAKY_ANNOTATION.replace('.', '/')};".toByteArray()
    fun ByteArray.contains(part: ByteArray): Boolean =
        (0..size - part.size).any { i -> part.indices.all { this[i + it] == part[it] } }
    return task.testClassesDirs.files.filter { it.isDirectory }.flatMap { dir ->
        dir.walkTopDown()
            .filter { it.isFile && it.extension == "class" && it.readBytes().contains(descriptor) }
            .map { it.relativeTo(dir).path.removeSuffix(".class").replace(File.separatorChar, '.') }
            .filter { it != FLAKY_ANNOTATION }
            .toList()
    }
}

/**
 * After a passing run: logs each test that failed and then passed on a retry, with its @Flaky reason (and a GitHub
 * Actions warning on CI), and fails the build when a test failed more times than its @Flaky(retries) allows. Retries
 * run per class, so an unmarked test in a class with a @Flaky test may be retried too: its budget is 0, and a pass on
 * retry still fails the build.
 */
fun checkFlakyRetries(task: Test, failures: Map<Pair<String, String>, Int>) {
    if (failures.isEmpty()) return
    val urls = (task.testClassesDirs.files + task.classpath.files).map { it.toURI().toURL() }.toTypedArray()
    URLClassLoader(urls, ClassLoader.getPlatformClassLoader()).use { loader ->
        @Suppress("UNCHECKED_CAST")
        val flaky = loader.loadClass(FLAKY_ANNOTATION) as Class<out Annotation>
        val judgement = judgeRetries(failures) { className, method ->
            val type = runCatching { Class.forName(className, false, loader) }.getOrNull()
            val mark = type?.let { t -> t.methods.firstOrNull { it.name == method }?.getAnnotation(flaky) ?: t.getAnnotation(flaky) }
            mark?.let {
                FlakyMark(
                    reason = it.javaClass.getMethod("reason").invoke(it) as String,
                    retries = it.javaClass.getMethod("retries").invoke(it) as Int,
                )
            }
        }
        for (line in judgement.lines) {
            task.logger.lifecycle(line)
            if (System.getenv("GITHUB_ACTIONS") == "true") println("::warning title=Flaky test::$line")
        }
        if (judgement.overBudget.isNotEmpty()) {
            throw GradleException(
                "These tests passed only on a retry they are not allowed: more failures than @Flaky(retries), no " +
                    "@Flaky on the test, or a blank reason: " +
                    judgement.overBudget.joinToString("; "),
            )
        }
    }
}
