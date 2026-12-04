package com.programmersbox.scrcpyviewer.apps

import com.programmersbox.scrcpyviewer.adb.AdbClient
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** An app on the device: its label and system flag from scrcpy's app list, its version from `dumpsys package`. */
data class DeviceApp(
    val packageName: String,
    val label: String,
    val system: Boolean,
    /** Null when `dumpsys package` did not report it. */
    val versionName: String?,
    val versionCode: Long?,
    /** A debug build (`DEBUGGABLE` in `dumpsys package`'s pkgFlags): `run-as` reaches its data. */
    val debuggable: Boolean = false,
)

/** Which apps the Apps tab shows. */
enum class AppFilter { All, User, System, Debuggable }

/** The apps whose label or package name contains [query] (trimmed, any case) and that [filter] keeps, in order. */
fun List<DeviceApp>.matching(query: String, filter: AppFilter): List<DeviceApp> {
    val q = query.trim()
    return filter { app ->
        val kind = when (filter) {
            AppFilter.All -> true
            AppFilter.User -> !app.system
            AppFilter.System -> app.system
            AppFilter.Debuggable -> app.debuggable
        }
        kind && (q.isEmpty() || app.label.contains(q, ignoreCase = true) || app.packageName.contains(q, ignoreCase = true))
    }
}

/** One line of scrcpy's `list_apps` output. */
data class ListedApp(val packageName: String, val label: String, val system: Boolean)

data class AppVersion(val name: String?, val code: Long?, val debuggable: Boolean = false)

object AppListParser {
    // " * Camera      com.gabb.camera": `*` marks a system app, `-` a user one; the label is padded with spaces.
    private val APP_LINE = Regex("""^ ([*-]) (.+?)\s+(\S+)\s*$""")
    private val PACKAGE_LINE = Regex("""^\s*Package \[([^\]]+)]""")
    private val VERSION_CODE = Regex("""\bversionCode=(\d+)""")
    private val VERSION_NAME = Regex("""^\s*versionName=(.*)$""")
    private val PKG_FLAGS = Regex("""^\s*pkgFlags=\[(.*)]""")

    /** The apps in the output of the scrcpy server run with `list_apps=true`. */
    fun listApps(output: String): List<ListedApp> = output.lineSequence().mapNotNull { line ->
        APP_LINE.find(line.trimEnd('\r'))?.destructured?.let { (mark, label, pkg) -> ListedApp(pkg, label.trim(), mark == "*") }
    }.toList()

    /**
     * Each package's version from `dumpsys package packages` lines. A package listed twice (an updated system app also
     * appears under "Hidden system packages") keeps its first, active entry.
     */
    fun versions(output: String): Map<String, AppVersion> {
        val result = LinkedHashMap<String, AppVersion>()
        var current: String? = null
        var name: String? = null
        var code: Long? = null
        var debuggable = false
        fun flush() {
            current?.let { if (it !in result) result[it] = AppVersion(name, code, debuggable) }
        }
        output.lineSequence().forEach { raw ->
            val line = raw.trimEnd('\r')
            val pkg = PACKAGE_LINE.find(line)?.groupValues?.get(1)
            if (pkg != null) {
                flush()
                current = pkg
                name = null
                code = null
                debuggable = false
                return@forEach
            }
            VERSION_CODE.find(line)?.let { code = it.groupValues[1].toLongOrNull() }
            VERSION_NAME.find(line)?.let { name = it.groupValues[1].trim().ifEmpty { null } }
            PKG_FLAGS.find(line)?.let { debuggable = "DEBUGGABLE" in it.groupValues[1].split(' ') }
        }
        flush()
        return result
    }
}

/**
 * The Apps tab's device side for [serial]: the launchable apps (labels come from the scrcpy server's `list_apps`, run
 * from its own copy of the jar so it never touches a mirror's), launching, force stopping, uninstalling and pulling
 * their APKs.
 */
open class DeviceApps(
    private val adb: AdbClient,
    private val serial: String,
    /** The bundled scrcpy server jar; null when it is missing. */
    private val serverJar: () -> Path?,
    private val serverVersion: String,
    private val listTimeoutMs: Long = LIST_TIMEOUT_MS,
    /** Bound of the `adb push` of the jar: on a wedged link it never returns. */
    private val pushTimeoutMs: Long = PUSH_TIMEOUT_MS,
) {
    /** The device's launchable apps with their versions, sorted by label. */
    open suspend fun list(): List<DeviceApp> {
        val jar = serverJar() ?: throw IOException("The scrcpy server is missing")
        val push = adb.execWithTimeout(pushTimeoutMs, "-s", serial, "push", jar.toString(), JAR_PATH)
            ?: throw IOException("adb push timed out")
        if (push.exitCode != 0) throw IOException("adb push failed: ${(push.stderr + push.stdout).trim()}")
        val out = StringBuilder()
        try {
            // The server deletes its jar when it exits, so every listing pushes it again.
            withTimeout(listTimeoutMs) {
                adb.shellStream(serial, "CLASSPATH=$JAR_PATH app_process / $SERVER_CLASS $serverVersion list_apps=true 2>&1")
                    .collect { out.append(it) }
            }
        } catch (e: TimeoutCancellationException) {
            throw IOException("Listing the apps timed out")
        }
        val listed = AppListParser.listApps(out.toString())
        if (listed.isEmpty()) {
            throw IOException(out.lineSequence().lastOrNull { it.isNotBlank() }?.trim() ?: "The device listed no apps")
        }
        val versions = runCatching { AppListParser.versions(adb.shell(serial, VERSIONS_COMMAND)) }.getOrDefault(emptyMap())
        return listed.map { app ->
            val v = versions[app.packageName]
            DeviceApp(app.packageName, app.label, app.system, v?.name, v?.code, v?.debuggable == true)
        }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it: DeviceApp -> it.label }.thenBy { it.packageName })
    }

    /** Starts [packageName]'s launcher activity. */
    open suspend fun launch(packageName: String) {
        val out = runChecked("monkey -p ${quote(packageName)} -c android.intent.category.LAUNCHER 1")
        if ("No activities found" in out || "monkey aborted" in out) throw IOException("No activities found to run")
    }

    open suspend fun forceStop(packageName: String) {
        runChecked("am force-stop ${quote(packageName)}")
    }

    /** Uninstalls [packageName]; a [system] app is removed for the current user only (it stays on the system image). */
    open suspend fun uninstall(packageName: String, system: Boolean) {
        val user = if (system) "--user current " else ""
        val out = runChecked("pm uninstall $user${quote(packageName)}")
        if (!out.lineSequence().any { it.trim() == "Success" }) {
            throw IOException(out.lineSequence().lastOrNull { it.isNotBlank() }?.trim() ?: "Uninstall failed")
        }
    }

    /** [packageName]'s APK files on the device (`pm path`) and their sizes (`stat`; 0 where it fails). */
    open suspend fun apkInfo(packageName: String): ApkInfo {
        val paths = ApkPaths.parse(runChecked("pm path ${quote(packageName)}"))
        if (paths.isEmpty()) throw IOException("The device reported no APK for $packageName")
        val sizes = runCatching { ApkPaths.sizes(runChecked("stat -c %s ${paths.joinToString(" ") { quote(it) }}"), paths.size) }
            .getOrElse { List(paths.size) { 0L } }
        return ApkInfo(paths, sizes)
    }

    /**
     * Copies [info]'s files to [target]: the one APK as that file, or a split app's files into that folder under their
     * device names. They land in a `.part` file or folder beside [target] first, moved to [target] once all are
     * copied; a failure or cancel deletes it. [onProgress] gets the bytes copied so far, about every 150 ms.
     */
    open suspend fun pullApk(info: ApkInfo, target: Path, onProgress: (Long) -> Unit) {
        val part = target.resolveSibling(target.fileName.toString() + ".part")
        try {
            withContext(Dispatchers.IO) {
                Files.createDirectories(target.parent)
                if (info.split) Files.createDirectories(part)
            }
            var before = 0L
            info.paths.forEachIndexed { i, path ->
                val dest = if (info.split) part.resolve(info.names[i]) else part
                pullOne(path, dest) { onProgress(before + it) }
                before += info.sizes[i]
                onProgress(before)
            }
            withContext(Dispatchers.IO) { Files.move(part, target) }
        } catch (e: Throwable) {
            withContext(NonCancellable + Dispatchers.IO) { runCatching { deleteTree(part) } }
            throw e
        }
    }

    /** `adb pull` of one file, reporting [dest]'s size as it grows; the adb process dies with a cancel. */
    private suspend fun pullOne(path: String, dest: Path, onBytes: (Long) -> Unit) {
        val output = withContext(Dispatchers.IO) { Files.createTempFile("adb-pull-apk", ".txt") }
        var process: Process? = null
        try {
            process = withContext(Dispatchers.IO) { adb.startProcess(output, "-s", serial, "pull", path, dest.toString()) }
            while (process.isAlive) {
                delay(PULL_POLL_MS)
                withContext(Dispatchers.IO) { runCatching { Files.size(dest) }.getOrNull() }?.let(onBytes)
            }
            if (process.exitValue() != 0) {
                val reason = withContext(Dispatchers.IO) { runCatching { Files.readString(output) }.getOrDefault("") }
                    .lines().lastOrNull { it.isNotBlank() }?.trim()
                throw IOException(reason ?: "adb pull exited with code ${process.exitValue()}")
            }
        } finally {
            process?.takeIf { it.isAlive }?.destroyForcibly()
            withContext(NonCancellable + Dispatchers.IO) { runCatching { Files.deleteIfExists(output) } }
        }
    }

    private fun deleteTree(path: Path) {
        if (!Files.exists(path)) return
        Files.walk(path).use { s -> s.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) } }
    }

    /** Runs [cmd] and returns its output; the legacy shell service drops the exit code, so it is echoed after it. */
    private suspend fun runChecked(cmd: String): String {
        val out = adb.shell(serial, "$cmd; echo $EXIT_MARKER$?")
        val text = out.substringBeforeLast(EXIT_MARKER).trim()
        val code = out.substringAfterLast(EXIT_MARKER, "").trim().toIntOrNull()
        if (code != 0) throw IOException(text.lineSequence().lastOrNull { it.isNotBlank() }?.trim() ?: "exit code ${code ?: "unknown"}")
        return text
    }

    companion object {
        /** Not the mirror's jar path: a listing must never delete the jar a starting mirror is about to run. */
        const val JAR_PATH = "/data/local/tmp/scrcpy-viewer-apps.jar"
        private const val SERVER_CLASS = "com.genymobile.scrcpy.Server"
        private const val LIST_TIMEOUT_MS = 60_000L
        private const val PUSH_TIMEOUT_MS = 30_000L
        private const val PULL_POLL_MS = 150L
        private const val EXIT_MARKER = "__scrcpyviewer_exit="
        private const val VERSIONS_COMMAND =
            "dumpsys package packages | grep -E '^  Package \\[|versionName=|versionCode=|pkgFlags='"

        /** Only each package's flags, for [AppListParser.versions]' `debuggable` of every installed package. */
        const val FLAGS_COMMAND = "dumpsys package packages | grep -E '^  Package \\[|pkgFlags='"

        /** [value] in single quotes for the device shell. */
        fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
    }
}
