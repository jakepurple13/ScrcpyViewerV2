package com.programmersbox.scrcpyviewer.apps

import java.nio.file.Files
import java.nio.file.Path

/**
 * An installed app's APK files on the device: one for a plain install, a base plus splits for an app bundle install.
 * [sizes] lines up with [paths]; a size the device did not report is 0.
 */
data class ApkInfo(val paths: List<String>, val sizes: List<Long>) {
    init {
        require(paths.isNotEmpty()) { "An app has at least one APK" }
        require(sizes.size == paths.size) { "One size per path" }
    }

    val totalBytes: Long get() = sizes.sum()

    /** More than one file: it saves as a folder. */
    val split: Boolean get() = paths.size > 1

    /** Each file's name on the device (`base.apk`, `split_config.arm64_v8a.apk`...). */
    val names: List<String> get() = paths.map { it.substringAfterLast('/') }
}

/** An APK pull in progress: [done] of [total] bytes copied. */
data class ApkProgress(val done: Long, val total: Long) {
    /** 0..1; 0 while the total is unknown. */
    val fraction: Float get() = if (total <= 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)
}

internal object ApkPaths {
    /** The paths in `pm path` output (`package:/data/app/.../base.apk` lines), base first, each once. */
    fun parse(output: String): List<String> {
        val paths = output.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("package:") }
            .map { it.removePrefix("package:").trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()
        val base = paths.filter { it.substringAfterLast('/') == "base.apk" }
        return base + (paths - base.toSet())
    }

    /** One size per path from `stat -c %s` output, 0 where a line is missing or not a number. */
    fun sizes(output: String, count: Int): List<Long> {
        val numbers = output.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.map { it.toLongOrNull() ?: 0L }.toList()
        return List(count) { numbers.getOrElse(it) { 0L } }
    }
}

/** Characters no file name on macOS, Windows or Linux may hold. */
private val UNSAFE_CHARS = Regex("""[\\/:*?"<>|\u0000-\u001F\u007F]""")

/**
 * The name an APK pull saves under: the app's label and version, like `Gabb Messenger 3.12.0.apk`, or a folder of
 * that name without `.apk` for a split app. Characters a file name can't hold become `_`; a label that cleans to
 * nothing falls back to the package name.
 */
fun apkSaveName(app: DeviceApp, split: Boolean): String {
    fun clean(s: String) = s.replace(UNSAFE_CHARS, "_").trim().trimEnd('.', ' ')
    val label = clean(app.label).ifEmpty { clean(app.packageName) }.ifEmpty { "app" }
    val version = app.versionName?.let(::clean)?.takeIf { it.isNotEmpty() }
    val base = if (version == null) label else "$label $version"
    return if (split) base else "$base.apk"
}

/**
 * [name] in [dir], or `name (2)`, `name (3)`... when it, or its `.part` file, is taken. The `(n)` goes before the
 * `.apk` of a file name; a folder name gets it at the end (its version's dots are not an extension).
 */
fun freeApkTarget(dir: Path, name: String): Path {
    fun taken(p: Path) = Files.exists(p) || Files.exists(p.resolveSibling(p.fileName.toString() + ".part"))
    val first = dir.resolve(name)
    if (!taken(first)) return first
    val apk = name.endsWith(".apk", ignoreCase = true)
    val stem = if (apk) name.dropLast(4) else name
    val ext = if (apk) name.takeLast(4) else ""
    return generateSequence(2) { it + 1 }.map { dir.resolve("$stem ($it)$ext") }.first { !taken(it) }
}
