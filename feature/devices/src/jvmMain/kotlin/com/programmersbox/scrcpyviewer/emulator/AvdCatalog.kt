package com.programmersbox.scrcpyviewer.emulator

import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.attribute.BasicFileAttributes
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.io.path.extension
import kotlin.io.path.nameWithoutExtension

enum class AvdKind { Phone, Tablet, Watch, Tv }

data class Avd(
    val id: String,
    val name: String,
    val api: Int?,
    val androidVersion: String?,
    val kind: AvdKind,
    val dir: Path,
    val ini: Path = dir.resolveSibling("$id.ini"),
    /** [api] with its minor level or extension: "36.1". */
    val apiLabel: String? = api?.toString(),
    /** `image.sysdir.1` with forward slashes and one trailing slash. */
    val sysdir: String? = null,
)

/** `key=value` or `key = value` lines; blank lines and `#` comments are ignored; the value keeps any later `=`. */
internal fun parseIni(text: String): Map<String, String> = buildMap {
    text.lineSequence().forEach { raw ->
        val line = raw.trim()
        if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) return@forEach
        val eq = line.indexOf('=')
        if (eq <= 0) return@forEach
        put(line.substring(0, eq).trim(), line.substring(eq + 1).trim())
    }
}

private val versions = mapOf(
    37 to "17", 36 to "16", 35 to "15", 34 to "14", 33 to "13", 32 to "12L", 31 to "12", 30 to "11", 29 to "10",
    28 to "9", 27 to "8.1", 26 to "8.0", 25 to "7.1", 24 to "7.0", 23 to "6.0", 22 to "5.1", 21 to "5.0",
)

internal fun androidVersion(api: Int): String? = versions[api]

internal fun avdKind(config: Map<String, String>): AvdKind {
    val tag = config["tag.id"].orEmpty().lowercase()
    if ("wear" in tag) return AvdKind.Watch
    if ("tv" in tag) return AvdKind.Tv
    val device = config["hw.device.name"].orEmpty().lowercase()
    if ("tablet" in device) return AvdKind.Tablet
    // Unfolded, a foldable is as wide as a tablet.
    if ("fold" in device) return AvdKind.Phone
    val w = config["hw.lcd.width"]?.toIntOrNull()
    val h = config["hw.lcd.height"]?.toIntOrNull()
    val density = config["hw.lcd.density"]?.toIntOrNull()
    if (w != null && h != null && density != null && density > 0 && minOf(w, h) * 160.0 / density >= 600) {
        return AvdKind.Tablet
    }
    return AvdKind.Phone
}

private val apiRegex = Regex("""android-(\d+)""")

/** Windows configs use backslashes. */
private fun sysdirOf(config: Map<String, String>): String? =
    config["image.sysdir.1"]?.replace('\\', '/')?.trimEnd('/')?.takeIf { it.isNotEmpty() }?.let { "$it/" }

/** The API level comes from `image.sysdir.1`; the outer ini's `target=` reads `android-0` for 36.1 images. */
private fun apiOf(sysdir: String?): Int? = apiRegex.find(sysdir.orEmpty())?.groupValues?.get(1)?.toIntOrNull()

/** Falls back to the major level for a folder that isn't a release (a beta). */
private fun apiLabelOf(sysdir: String?): String? =
    sysdir?.split('/')?.firstNotNullOfOrNull(::parseApiFolder)?.label ?: apiOf(sysdir)?.toString()

/** By name, ignoring case. */
internal val avdOrder: Comparator<Avd> = byName({ it.name }, { it.id })

/** By name ignoring case, then by id: [avdOrder] for anything that is shown with them. */
internal fun <T> byName(name: (T) -> String, id: (T) -> String): Comparator<T> =
    compareBy(String.CASE_INSENSITIVE_ORDER, name).thenBy(id)

/** The AVDs of [avdHome], in [avdOrder]. An `.ini` whose `.avd` folder is gone is skipped. */
internal fun readAvds(avdHome: Path): List<Avd> = readAvdsOrNull(avdHome).orEmpty()

/** [readAvds], or null when [avdHome] is there but can't be read, which doesn't say that there are none. */
internal fun readAvdsOrNull(avdHome: Path): List<Avd>? {
    if (Files.notExists(avdHome)) return emptyList()
    val inis = runCatching { Files.list(avdHome).use { s -> s.filter { it.extension == "ini" }.toList() } }
        .getOrNull() ?: return null
    return inis.mapNotNull { ini ->
        runCatching {
            val id = ini.nameWithoutExtension
            val dir = parseIni(Files.readString(ini))["path"]?.takeIf { it.isNotBlank() }?.let { Paths.get(it) }
                ?: return@runCatching null
            if (!Files.isDirectory(dir)) return@runCatching null
            val configFile = dir.resolve("config.ini")
            // An unreadable config.ini (not UTF-8, no permission) still lists the AVD, under its id.
            val config = if (Files.isRegularFile(configFile)) {
                runCatching { parseIni(Files.readString(configFile)) }.getOrDefault(emptyMap())
            } else {
                emptyMap()
            }
            val sysdir = sysdirOf(config)
            val api = apiOf(sysdir)
            Avd(
                id = id,
                name = config["avd.ini.displayname"]?.takeIf { it.isNotBlank() } ?: id,
                api = api,
                androidVersion = api?.let(::androidVersion),
                kind = avdKind(config),
                dir = dir,
                ini = ini,
                apiLabel = apiLabelOf(sysdir),
                sysdir = sysdir,
            )
        }.getOrNull()
    }.sortedWith(avdOrder)
}

/**
 * Size on disk of [dir]: `du -sk` on macOS and Linux, the sum of file sizes on Windows. Null when unreadable, or
 * when `du` takes longer than [timeoutMs] (it is then killed). [du] builds the command (tests swap in a slow one).
 */
internal fun avdSize(
    dir: Path,
    timeoutMs: Long = 30_000,
    du: (Path) -> List<String> = { listOf("du", "-sk", it.toString()) },
): Long? {
    if (!Files.isDirectory(dir)) return null
    return runCatching {
        if (OpenPlatform.current() == OpenPlatform.Windows) {
            Files.walk(dir).use { s -> s.filter { Files.isRegularFile(it) }.mapToLong { Files.size(it) }.sum() }
        } else {
            // Output to a file, so the wait below is what bounds the call (reading a pipe first would block on du).
            val out = Files.createTempFile("avd-size", ".txt")
            try {
                val p = ProcessBuilder(du(dir)).redirectErrorStream(true).redirectOutput(out.toFile()).start()
                val finished = try {
                    p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
                } catch (e: InterruptedException) {
                    // The caller was cancelled (runInterruptible): don't leave du running. Keep the interrupt for it.
                    p.destroyForcibly()
                    Thread.currentThread().interrupt()
                    throw e
                }
                if (!finished) {
                    p.destroyForcibly()
                    return@runCatching null
                }
                Files.readString(out).trim().substringBefore('\t').substringBefore(' ').toLongOrNull()?.times(1024)
            } finally {
                Files.deleteIfExists(out)
            }
        }
    }.getOrNull()
}

/**
 * A cheap stand-in for [avdSize]'s answer: the file count, total length and newest modified time under [dir]. It
 * only reads file attributes, so it is much faster than `du`; an unchanged one means the folder needs no new
 * measurement. Null when unreadable.
 */
internal fun avdFingerprint(dir: Path): List<Long>? = runCatching {
    var count = 0L
    var bytes = 0L
    var newest = Files.getLastModifiedTime(dir).toMillis()
    Files.walk(dir).use { s ->
        s.forEach { f ->
            val attrs = Files.readAttributes(f, BasicFileAttributes::class.java)
            count++
            if (attrs.isRegularFile) bytes += attrs.size()
            newest = maxOf(newest, attrs.lastModifiedTime().toMillis())
        }
    }
    listOf(count, bytes, newest)
}.getOrNull()

/** "8.2 GB" or "512.0 MB": one decimal, binary units. */
internal fun formatSize(bytes: Long): String {
    val gb = 1024.0 * 1024 * 1024
    return if (bytes >= gb) String.format(Locale.ROOT, "%.1f GB", bytes / gb)
    else String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024))
}
