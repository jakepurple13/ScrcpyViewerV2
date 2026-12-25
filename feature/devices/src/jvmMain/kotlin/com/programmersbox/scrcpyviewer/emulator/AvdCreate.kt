package com.programmersbox.scrcpyviewer.emulator

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.name
import kotlin.io.path.nameWithoutExtension

/** What the user chose for a new emulator. */
data class NewAvd(
    val name: String,
    val device: DeviceProfile,
    val image: SystemImage,
    val storageGb: Int = 6,
    val memoryMb: Int = 2048,
)

/** Names Windows keeps for itself, with or without an extension. */
private val windowsDeviceNames =
    setOf("con", "prn", "aux", "nul") + (1..9).flatMap { listOf("com$it", "lpt$it") }

private val unsafeIdChars = Regex("""[^A-Za-z0-9._-]+""")

/** File names stop at 255 characters, and the emulator adds its own endings to the id. */
private const val MAX_ID_LENGTH = 64
private val lineBreaks = Regex("""[\r\n]+""")

/** [name] as `config.ini` can hold it. */
internal fun onOneLine(name: String): String = name.replace(lineBreaks, " ")

/** A file name for [name] that every OS and `emulator -avd` accept, and that no [taken] id has, ignoring case. */
internal fun avdIdFor(name: String, taken: Set<String>): String {
    var base = name.replace(unsafeIdChars, "_").trim('_', '.', '-').take(MAX_ID_LENGTH).trimEnd('_', '.', '-').ifEmpty { "Emulator" }
    // "nul.backup" is as reserved as "nul", and a suffix after the dot would not change that.
    if (base.substringBefore('.').lowercase() in windowsDeviceNames) base = base.replace('.', '_')
    val used = taken.mapTo(mutableSetOf()) { it.lowercase() }
    used += windowsDeviceNames
    return (sequenceOf(base) + generateSequence(2) { it + 1 }.map { "${base}_$it" })
        .first { it.lowercase() !in used }
}

/** The text of `config.ini`. */
internal fun avdConfig(new: NewAvd, id: String, cores: Int): String {
    val device = new.device
    val image = new.image
    fun yesIf(condition: Boolean) = if (condition) "yes" else "no"
    return listOf(
        "AvdId" to id,
        "PlayStore.enabled" to (image.tag == "google_apis_playstore"),
        "abi.type" to image.abi,
        "avd.ini.displayname" to onOneLine(new.name),
        "avd.ini.encoding" to "UTF-8",
        "disk.dataPartition.size" to "${new.storageGb}G",
        "hw.accelerometer" to "yes",
        "hw.audioInput" to "yes",
        "hw.battery" to "yes",
        "hw.cpu.arch" to if (image.abi == "arm64-v8a") "arm64" else image.abi,
        "hw.cpu.ncore" to minOf(4, cores),
        "hw.dPad" to yesIf(device.kind == AvdKind.Tv),
        "hw.device.manufacturer" to device.manufacturer,
        "hw.device.name" to device.id,
        "hw.gps" to "yes",
        "hw.gpu.enabled" to "yes",
        "hw.gpu.mode" to "auto",
        "hw.keyboard" to "yes",
        "hw.lcd.density" to device.density,
        "hw.lcd.height" to device.height,
        "hw.lcd.width" to device.width,
        "hw.mainKeys" to yesIf(device.kind == AvdKind.Watch || device.kind == AvdKind.Tv),
        "hw.ramSize" to new.memoryMb,
        "hw.sdCard" to "no",
        "image.sysdir.1" to image.sysdir,
        "tag.display" to image.tagDisplay,
        "tag.id" to image.tag,
        "vm.heapSize" to device.heapMb,
    ).joinToString("") { (key, value) -> "$key=$value\n" }
}

/** Ids that an `.ini` file or `.avd` folder already uses, including the leftovers of half-deleted emulators. */
private fun takenIds(avdHome: Path): Set<String> = Files.list(avdHome).use { files ->
    files.filter { it.extension.lowercase() in setOf("ini", "avd") }.map { it.nameWithoutExtension }.toList().toSet()
}

/**
 * Writes the files of a new emulator into [avdHome]. The `.ini` comes last, because [readAvds] lists by it. A
 * failure removes what this call made and nothing else.
 */
internal fun createAvd(
    new: NewAvd,
    avdHome: Path,
    cores: Int = Runtime.getRuntime().availableProcessors(),
    write: (Path, String) -> Unit = { file, text -> Files.writeString(file, text) },
): Avd {
    Files.createDirectories(avdHome)
    val id = avdIdFor(new.name, takenIds(avdHome))
    val ini = avdHome.resolve("$id.ini")
    // Both creates fail on something that exists, so the clean-up below only ever removes our own.
    val dir = Files.createDirectory(avdHome.resolve("$id.avd"))
    var madeIni = false
    try {
        write(dir.resolve("config.ini"), avdConfig(new, id, cores))
        // Without it Android draws for a square screen. Google's tools write the same file.
        if (new.device.round) write(dir.resolve("boot.prop"), "ro.emulator.circular=true\n")
        Files.createFile(ini)
        madeIni = true
        write(
            ini,
            "avd.ini.encoding=UTF-8\n" +
                "path=${dir.toAbsolutePath()}\n" +
                "path.rel=avd/${dir.name}\n" +
                "target=${new.image.dir.parent.parent.name}\n",
        )
        return readAvds(avdHome).first { it.id == id }
    } catch (e: Throwable) {
        if (madeIni) runCatching { Files.deleteIfExists(ini) }
        runCatching { dir.toFile().deleteRecursively() }
        throw e
    }
}
